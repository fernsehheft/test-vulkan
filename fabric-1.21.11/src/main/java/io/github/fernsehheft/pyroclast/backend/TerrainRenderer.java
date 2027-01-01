package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.system.MemoryUtil.memIntBuffer;
import static org.lwjgl.vulkan.VK10.VK_INDEX_TYPE_UINT16;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import io.github.fernsehheft.pyroclast.core.BlockSides;
import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Util;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkDrawIndexedIndirectCommand;

/**
 * Draws the terrain. The game draws every section on its own; here, sections whose meshes share a large buffer are
 * drawn by a single indirect call, and what differs between them is read from an array in the shader.
 */
public final class TerrainRenderer {
    private static final ChunkSectionLayer[] LAYERS = ChunkSectionLayer.values();
    private static final int SECTION_SIZE = 16;
    private static final int COMMAND_SIZE = VkDrawIndexedIndirectCommand.SIZEOF;

    /** What fits into 16-bit indices, which are faster to fetch than the larger ones that the game switches to. */
    private static final int MOST_QUADS = 65536 / 4;

    /** Draws that share their buffers. Without an index buffer they use the shared quad indices. */
    private record Batch(VulkanBuffer vertices, @Nullable VulkanBuffer indices, int indexType, boolean packed, int start, int count) {}

    /** The visible meshes of one layer. */
    private static final class Layer {
        static final int PACKED = 1 << 31;
        VulkanBuffer[] vertices = new VulkanBuffer[1024];
        /** An entry is null if the mesh uses the shared quad indices. */
        @Nullable VulkanBuffer[] indices = new VulkanBuffer[1024];
        /** Five numbers per mesh: index count, first index, first vertex, section, and the index type with {@link #PACKED}. */
        int[] data = new int[5 * 1024];
        int count;
        /** One indirect command per mesh, in drawing order. */
        int[] commands = new int[COMMAND_SIZE / 4 * 1024];
        int written;
        final List<Batch> batches = new ArrayList<>();

        /** @param groups the sides that can be seen, see {@link BlockSides} */
        void add(SectionDraws.Part part, int section, int groups) {
            int[] sides = part.sides();
            if (sides == null) {
                add(part, section, 0, part.indexCount());
                return;
            }
            int start = -1;
            for (int g = 0; g < sides.length - 1; g++) {
                if ((groups >> g & 1) != 0) {
                    if (start < 0) start = sides[g];
                } else if (start >= 0) {
                    if (sides[g] > start) add(part, section, start * 4, (sides[g] - start) * 6);
                    start = -1;
                }
            }
            int end = sides[sides.length - 1];
            if (start >= 0 && end > start) add(part, section, start * 4, (end - start) * 6);
        }

        private void add(SectionDraws.Part part, int section, int skippedVertices, int indexCount) {
            while (part.indices() == null && indexCount > MOST_QUADS * 6) {
                add(part, section, skippedVertices, MOST_QUADS * 6);
                skippedVertices += MOST_QUADS * 4;
                indexCount -= MOST_QUADS * 6;
            }
            if (count == vertices.length) {
                vertices = Arrays.copyOf(vertices, count * 2);
                indices = Arrays.copyOf(indices, count * 2);
                data = Arrays.copyOf(data, count * 10);
                commands = Arrays.copyOf(commands, commands.length * 2);
            }
            vertices[count] = part.vertices();
            indices[count] = part.indices();
            int at = count++ * 5;
            data[at] = indexCount;
            data[at + 1] = part.firstIndex();
            data[at + 2] = part.firstVertex() + skippedVertices;
            data[at + 3] = section;
            data[at + 4] = part.packed() ? part.indexType() | PACKED : part.indexType();
        }

        void clear() {
            batches.clear();
            count = 0;
            written = 0;
        }

        void write(int i) {
            int from = i * 5;
            int at = written++ * (COMMAND_SIZE / 4);
            commands[at] = data[from];
            commands[at + 1] = 1;
            commands[at + 2] = data[from + 1];
            commands[at + 3] = data[from + 2];
            commands[at + 4] = data[from + 3];
        }

        void endBatch(int first, int start) {
            if (written > start) {
                int type = data[first * 5 + 4];
                batches.add(new Batch(vertices[first], indices[first], type & ~PACKED, (type & PACKED) != 0, start, written - start));
            }
        }

        boolean sameBuffers(int a, int b) {
            return vertices[a] == vertices[b] && indices[a] == indices[b] && data[a * 5 + 4] == data[b * 5 + 4];
        }

        /** Blending needs the exact order, so a call ends whenever the next mesh is in another buffer. */
        void orderFarToNear() {
            int start = 0;
            int first = count - 1;
            for (int i = count - 1; i >= 0; i--) {
                if (!sameBuffers(i, first)) {
                    endBatch(first, start);
                    start = written;
                    first = i;
                }
                write(i);
            }
            if (count > 0) endBatch(first, start);
        }

        /** Opaque meshes are grouped by buffer and stay ordered from near to far within a group. */
        void orderByBuffer(VulkanBuffer[] seen, int[] types) {
            int buffers = 0;
            for (int i = 0; i < count; i++) {
                int b = 0;
                while (b < buffers && (seen[b] != vertices[i] || types[b] != data[i * 5 + 4])) b++;
                if (b < buffers && indices[i] == null) continue;
                if (buffers == seen.length || indices[i] != null) {
                    orderFarToNear();
                    return;
                }
                types[buffers] = data[i * 5 + 4];
                seen[buffers++] = vertices[i];
            }
            for (int b = 0; b < buffers; b++) {
                int start = written;
                int first = -1;
                for (int i = 0; i < count; i++) {
                    if (vertices[i] != seen[b] || types[b] != data[i * 5 + 4]) continue;
                    if (first < 0) first = i;
                    write(i);
                }
                endBatch(first, start);
            }
        }
    }

    private final VulkanDevice device;
    private final boolean shadow;
    private final VisibleSections.Tracker tracker;
    private final Layer[] layers = new Layer[LAYERS.length];
    private final VulkanBuffer[] seenBuffers = new VulkanBuffer[32];
    private final int[] seenTypes = new int[32];
    /** Four numbers per section: its position, and how far it has faded in. */
    private int[] sections = new int[4 * 4096];
    private int sectionCount;
    private final List<RenderSection> fading = new ArrayList<>();
    private int[] fadingIndex = new int[256];
    private final BlockSides.Viewer viewer = new BlockSides.Viewer();
    private int listVersion = -1;
    private boolean solidQuads;
    private int meshVersion;
    private SectionDraws.Use use = new SectionDraws.Use();
    private @Nullable GpuBufferSlice sharedSection;
    private @Nullable ChunkSectionsToRender current;
    private @Nullable VulkanGpuBuffer sectionBuffer;
    private @Nullable VulkanGpuBuffer quadIndices;
    private long sectionSerial;

    /** @param shadow whether this one draws the sections around the player that throw shadows, instead of what the camera sees */
    TerrainRenderer(VulkanDevice device, boolean shadow) {
        this.device = device;
        this.shadow = shadow;
        this.tracker = shadow ? new VisibleSections.Tracker() : VisibleSections.camera;
        for (int i = 0; i < layers.length; i++) layers[i] = new Layer();
    }

    static boolean handles(RenderPipeline pipeline) {
        for (ChunkSectionLayer layer : LAYERS) {
            if (layer.pipeline() == pipeline) return true;
        }
        return false;
    }

    /** Collects what to draw in this frame. Returns null if the game has to draw the terrain itself. */
    public @Nullable ChunkSectionsToRender prepare(List<RenderSection> visible, Matrix4fc modelView, double x, double y, double z) {
        for (ChunkSectionLayer layer : LAYERS) {
            if (!device.batchedPipeline(layer.pipeline()).isValid()) return null;
        }
        int list = tracker.version(visible);
        // Read before the meshes, so that a change in the meantime is noticed in the next frame.
        int meshes = VisibleSections.meshVersion();
        // Light for shadows comes from everywhere on one side, so nothing is left out there.
        boolean moved = shadow || !EngineOptions.skipHiddenSides ? viewer.showEverything() : viewer.move(x, y, z);
        if (list == listVersion && meshes == meshVersion && !moved && solidQuads == (VulkanDevice.packs() == null)) fadeIn();
        else collect(visible);
        listVersion = list;
        meshVersion = meshes;
        sectionBuffer = null;
        use.serial = device.commands.currentSerial();

        GpuTextureView atlas = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
        // Only the values that all sections have in common are read from this one.
        sharedSection = sectionCount == 0 ? null : RenderSystem.getDynamicUniforms().writeChunkSections(new DynamicUniforms.ChunkSectionInfo(
                new Matrix4f(modelView), sections[0], sections[1], sections[2], 1, atlas.getWidth(0), atlas.getHeight(0)))[0];
        EnumMap<ChunkSectionLayer, List<RenderPass.Draw<GpuBufferSlice[]>>> none = new EnumMap<>(ChunkSectionLayer.class);
        for (ChunkSectionLayer layer : LAYERS) none.put(layer, List.of());
        return current = new ChunkSectionsToRender(atlas, none, 0, new GpuBufferSlice[0]);
    }

    private void collect(List<RenderSection> visible) {
        for (Layer layer : layers) layer.clear();
        fading.clear();
        sectionCount = 0;
        if (sections.length < visible.size() * 4) sections = new int[visible.size() * 6];
        // Buffers that are no longer visible keep the old object with the last submission that used them.
        use = new SectionDraws.Use();
        long now = Util.getMillis();
        // A shader pack may treat the layers differently.
        solidQuads = VulkanDevice.packs() == null;
        SectionDraws[] known = shadow ? null : VisibleSections.draws(visible);
        for (int i = 0, n = visible.size(); i < n; i++) {
            SectionDraws draws = known == null ? SectionDraws.of(visible.get(i).getSectionMesh()) : known[i];
            if (draws == null || draws.first == null) continue;
            RenderSection section = visible.get(i);
            if (shadow) draws.shadow = use;
            else draws.camera = use;
            long position = section.getSectionNode();
            int x = SectionPos.x(position), y = SectionPos.y(position), z = SectionPos.z(position);
            int groups = viewer.visibleLayered(x, y, z);
            for (SectionDraws.Part part = draws.first; part != null; part = part.next()) {
                boolean split = solidQuads && part.sides() != null && part.sides().length > BlockSides.LAYERED;
                if (split) layers[ChunkSectionLayer.SOLID.ordinal()].add(part, sectionCount, groups & BlockSides.WITHOUT_HOLES);
                layers[part.layer()].add(part, sectionCount, split ? groups & ~BlockSides.WITHOUT_HOLES : groups);
            }
            float visibility = section.getVisibility(now);
            if (visibility < 1) {
                if (fading.size() == fadingIndex.length) fadingIndex = Arrays.copyOf(fadingIndex, fadingIndex.length * 2);
                fadingIndex[fading.size()] = sectionCount;
                fading.add(section);
            }
            int at = sectionCount++ * 4;
            sections[at] = x << 4;
            sections[at + 1] = y << 4;
            sections[at + 2] = z << 4;
            sections[at + 3] = Float.floatToRawIntBits(visibility);
        }
        for (ChunkSectionLayer layer : LAYERS) {
            if (layer == ChunkSectionLayer.TRANSLUCENT) layers[layer.ordinal()].orderFarToNear();
            else layers[layer.ordinal()].orderByBuffer(seenBuffers, seenTypes);
        }
        Arrays.fill(seenBuffers, null);
    }

    private void fadeIn() {
        if (fading.isEmpty()) return;
        long now = Util.getMillis();
        int left = 0;
        for (int i = 0; i < fading.size(); i++) {
            RenderSection section = fading.get(i);
            float visibility = section.getVisibility(now);
            sections[fadingIndex[i] * 4 + 3] = Float.floatToRawIntBits(visibility);
            if (visibility < 1) {
                fadingIndex[left] = fadingIndex[i];
                fading.set(left++, section);
            }
        }
        fading.subList(left, fading.size()).clear();
    }

    /** Draws a group of layers if {@code terrain} came from {@link #prepare}. */
    public boolean draw(ChunkSectionsToRender terrain, ChunkSectionLayerGroup group, GpuSampler sampler) {
        if (terrain != current) return false;
        int draws = 0;
        for (ChunkSectionLayer layer : group.layers()) draws += layers[layer.ordinal()].count;
        if (draws == 0) return true;
        if (quadIndices == null) quadIndices = createQuadIndices();

        boolean plainTextures = Minecraft.getInstance().options.textureFiltering().get() == TextureFilteringMethod.NONE;
        RenderTarget target = group.outputTarget();
        try (VulkanRenderPass pass = (VulkanRenderPass) device.encoder.createRenderPass(() -> "Terrain " + group.label(), target.getColorTextureView(),
                OptionalInt.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
            uploadSections();
            RenderSystem.bindDefaultUniforms(pass);
            pass.bindTexture("Sampler0", terrain.textureView(), sampler);
            pass.bindTexture("Sampler2", Minecraft.getInstance().gameRenderer.lightTexture().getTextureView(),
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.setUniform("ChunkSection", sharedSection);
            pass.setUniform(ShaderTranslator.SECTIONS, sectionBuffer);
            quadIndices.usedSerial = sectionSerial;
            for (ChunkSectionLayer layer : group.layers()) {
                Layer meshes = layers[layer.ordinal()];
                if (meshes.count == 0) continue;
                VulkanPipeline usual = device.batchedPipeline(layer.pipeline());
                VulkanPipeline packed = device.packedPipeline(layer.pipeline(), plainTextures);
                Commands.Transient memory = device.commands.allocate((long) meshes.written * COMMAND_SIZE, 4);
                memIntBuffer(memory.address(), meshes.written * (COMMAND_SIZE / 4)).put(meshes.commands, 0, meshes.written * (COMMAND_SIZE / 4));
                for (Batch batch : meshes.batches) {
                    VulkanPipeline pipeline = batch.packed ? packed : usual;
                    // Meshes from before a shader pack was chosen are about to be replaced.
                    if (batch.packed && (!packed.isValid() || VulkanDevice.packs() != null)) continue;
                    long offset = (long) batch.start * COMMAND_SIZE;
                    boolean own = batch.indices != null;
                    pass.drawIndirect(pipeline, batch.vertices.handle, own ? batch.indices.handle : quadIndices.memory.handle, own ? 0 : quadIndices.base,
                            own ? batch.indexType : VK_INDEX_TYPE_UINT16, memory.buffer(), memory.offset() + offset, memory.address() + offset, batch.count);
                }
            }
        }
        return true;
    }

    private VulkanGpuBuffer createQuadIndices() {
        ByteBuffer data = MemoryUtil.memAlloc(MOST_QUADS * 6 * 2);
        try {
            for (int v = 0; v < MOST_QUADS * 4; v += 4) {
                data.putShort((short) v).putShort((short) (v + 1)).putShort((short) (v + 2));
                data.putShort((short) (v + 2)).putShort((short) (v + 3)).putShort((short) v);
            }
            return (VulkanGpuBuffer) device.createBuffer(() -> "Terrain quad indices", GpuBuffer.USAGE_INDEX | GpuBuffer.USAGE_COPY_DST, data.flip());
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    /** The array lives in memory of the current submission, so it is written again if the game submitted in between. */
    private void uploadSections() {
        long serial = device.commands.currentSerial();
        if (sectionBuffer != null && sectionSerial == serial) return;
        int size = sectionCount * SECTION_SIZE;
        Commands.Transient memory = device.commands.allocate(size, device.context.storageAlignment);
        memIntBuffer(memory.address(), sectionCount * 4).put(sections, 0, sectionCount * 4);
        sectionBuffer = new VulkanGpuBuffer(device, GpuBuffer.USAGE_UNIFORM, size, memory.buffer(), memory.offset(), false);
        sectionSerial = serial;
        use.serial = serial;
    }
}
