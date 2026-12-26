package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.system.MemoryUtil.memIntBuffer;
import static org.lwjgl.system.MemoryUtil.memPutInt;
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
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.SectionBuffers;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Util;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.vulkan.VkDrawIndexedIndirectCommand;

/**
 * Draws the terrain. The game draws every section on its own; here, sections whose meshes share a large buffer are
 * drawn by a single indirect call, and what differs between them is read from an array in the shader.
 */
public final class TerrainRenderer {
    private static final ChunkSectionLayer[] LAYERS = ChunkSectionLayer.values();
    private static final int SECTION_SIZE = 16;
    private static final int COMMAND_SIZE = VkDrawIndexedIndirectCommand.SIZEOF;

    /** The visible meshes of one layer, from near to far. */
    private static final class Layer {
        VulkanGpuBuffer[] vertices = new VulkanGpuBuffer[1024];
        /** An entry is null if the mesh uses the shared quad indices. */
        @Nullable VulkanGpuBuffer[] indices = new VulkanGpuBuffer[1024];
        /** Three numbers per mesh: section, index count, index type. */
        int[] data = new int[3 * 1024];
        int count;
        int maxSharedIndices;

        void add(VulkanGpuBuffer vertex, @Nullable VulkanGpuBuffer index, int section, int indexCount, int indexType) {
            if (count == vertices.length) {
                vertices = Arrays.copyOf(vertices, count * 2);
                indices = Arrays.copyOf(indices, count * 2);
                data = Arrays.copyOf(data, count * 6);
            }
            vertices[count] = vertex;
            indices[count] = index;
            data[count * 3] = section;
            data[count * 3 + 1] = indexCount;
            data[count * 3 + 2] = indexType;
            if (index == null) maxSharedIndices = Math.max(maxSharedIndices, indexCount);
            count++;
        }

        void clear() {
            // Meshes may be unloaded before the arrays are filled again.
            Arrays.fill(vertices, 0, count, null);
            Arrays.fill(indices, 0, count, null);
            count = 0;
            maxSharedIndices = 0;
        }
    }

    private final VulkanDevice device;
    private final Layer[] layers = new Layer[LAYERS.length];
    private final VulkanBuffer[] seenBuffers = new VulkanBuffer[32];
    private int[] sections = new int[4 * 4096];
    private int sectionCount;
    private @Nullable GpuBufferSlice sharedSection;
    private @Nullable ChunkSectionsToRender current;
    private @Nullable VulkanGpuBuffer sectionBuffer;
    private long sectionSerial;

    TerrainRenderer(VulkanDevice device) {
        this.device = device;
        for (int i = 0; i < layers.length; i++) layers[i] = new Layer();
    }

    static boolean handles(RenderPipeline pipeline) {
        for (ChunkSectionLayer layer : LAYERS) {
            if (layer.pipeline() == pipeline) return true;
        }
        return false;
    }

    /** Collects what to draw in this frame. Returns null if the game has to draw the terrain itself. */
    public @Nullable ChunkSectionsToRender prepare(List<RenderSection> visible, Matrix4fc modelView) {
        for (ChunkSectionLayer layer : LAYERS) {
            if (!device.batchedPipeline(layer.pipeline()).isValid()) return null;
        }
        for (Layer layer : layers) layer.clear();
        sectionCount = 0;
        sectionBuffer = null;
        if (sections.length < visible.size() * 4) sections = new int[visible.size() * 6];
        long now = Util.getMillis();
        long serial = device.commands.currentSerial();
        for (int i = 0, n = visible.size(); i < n; i++) {
            RenderSection section = visible.get(i);
            SectionMesh mesh = section.getSectionMesh();
            boolean used = false;
            for (int l = 0; l < LAYERS.length; l++) {
                SectionBuffers buffers = mesh.getBuffers(LAYERS[l]);
                if (buffers == null) continue;
                VulkanGpuBuffer vertex = (VulkanGpuBuffer) buffers.getVertexBuffer();
                VulkanGpuBuffer index = (VulkanGpuBuffer) buffers.getIndexBuffer();
                vertex.usedSerial = serial;
                if (index != null) index.usedSerial = serial;
                layers[l].add(vertex, index, sectionCount, buffers.getIndexCount(), index == null ? 0 : VulkanConst.indexType(buffers.getIndexType()));
                used = true;
            }
            if (used) {
                BlockPos origin = section.getRenderOrigin();
                int at = sectionCount++ * 4;
                sections[at] = origin.getX();
                sections[at + 1] = origin.getY();
                sections[at + 2] = origin.getZ();
                sections[at + 3] = Float.floatToRawIntBits(section.getVisibility(now));
            }
        }

        GpuTextureView atlas = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
        // Only the values that all sections have in common are read from this one.
        sharedSection = sectionCount == 0 ? null : RenderSystem.getDynamicUniforms().writeChunkSections(new DynamicUniforms.ChunkSectionInfo(
                new Matrix4f(modelView), sections[0], sections[1], sections[2], 1, atlas.getWidth(0), atlas.getHeight(0)))[0];
        EnumMap<ChunkSectionLayer, List<RenderPass.Draw<GpuBufferSlice[]>>> none = new EnumMap<>(ChunkSectionLayer.class);
        for (ChunkSectionLayer layer : LAYERS) none.put(layer, List.of());
        return current = new ChunkSectionsToRender(atlas, none, 0, new GpuBufferSlice[0]);
    }

    /** Draws a group of layers if {@code terrain} came from {@link #prepare}. */
    public boolean draw(ChunkSectionsToRender terrain, ChunkSectionLayerGroup group, GpuSampler sampler) {
        if (terrain != current) return false;
        int shared = 0;
        int draws = 0;
        for (ChunkSectionLayer layer : group.layers()) {
            shared = Math.max(shared, layers[layer.ordinal()].maxSharedIndices);
            draws += layers[layer.ordinal()].count;
        }
        if (draws == 0) return true;
        RenderSystem.AutoStorageIndexBuffer quads = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
        VulkanGpuBuffer quadIndices = shared == 0 ? null : (VulkanGpuBuffer) quads.getBuffer(shared);
        int quadType = shared == 0 ? 0 : VulkanConst.indexType(quads.type());

        RenderTarget target = group.outputTarget();
        try (VulkanRenderPass pass = (VulkanRenderPass) device.encoder.createRenderPass(() -> "Terrain", target.getColorTextureView(),
                OptionalInt.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
            uploadSections();
            RenderSystem.bindDefaultUniforms(pass);
            pass.bindTexture("Sampler0", terrain.textureView(), sampler);
            pass.bindTexture("Sampler2", Minecraft.getInstance().gameRenderer.lightTexture().getTextureView(),
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.setUniform("ChunkSection", sharedSection);
            pass.setUniform(ShaderTranslator.SECTIONS, sectionBuffer);
            if (quadIndices != null) quadIndices.usedSerial = sectionSerial;
            for (ChunkSectionLayer layer : group.layers()) {
                Layer meshes = layers[layer.ordinal()];
                if (meshes.count == 0) continue;
                VulkanPipeline pipeline = device.batchedPipeline(layer.pipeline());
                if (layer == ChunkSectionLayer.TRANSLUCENT) drawFarToNear(pass, pipeline, meshes, quadIndices, quadType);
                else drawByBuffer(pass, pipeline, meshes, quadIndices, quadType);
            }
        }
        return true;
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
        for (Layer layer : layers) {
            for (int i = 0; i < layer.count; i++) {
                layer.vertices[i].usedSerial = serial;
                if (layer.indices[i] != null) layer.indices[i].usedSerial = serial;
            }
        }
    }

    /** Blending needs the exact order, so a call ends whenever the next mesh is in another buffer. */
    private void drawFarToNear(VulkanRenderPass pass, VulkanPipeline pipeline, Layer meshes, @Nullable VulkanGpuBuffer quads, int quadType) {
        Commands.Transient memory = device.commands.allocate((long) meshes.count * COMMAND_SIZE, 4);
        int written = 0;
        int start = 0;
        int first = meshes.count - 1;
        for (int i = meshes.count - 1; i >= 0; i--) {
            if (!sameBuffers(meshes, i, first)) {
                flush(pass, pipeline, meshes, first, quads, quadType, memory, start, written);
                start = written;
                first = i;
            }
            writeCommand(memory.address() + (long) written++ * COMMAND_SIZE, meshes, i);
        }
        flush(pass, pipeline, meshes, first, quads, quadType, memory, start, written);
    }

    /** Opaque meshes are grouped by buffer and stay ordered from near to far within a group. */
    private void drawByBuffer(VulkanRenderPass pass, VulkanPipeline pipeline, Layer meshes, @Nullable VulkanGpuBuffer quads, int quadType) {
        int buffers = 0;
        for (int i = 0; i < meshes.count; i++) {
            VulkanBuffer buffer = meshes.vertices[i].memory;
            int b = 0;
            while (b < buffers && seenBuffers[b] != buffer) b++;
            if (b < buffers) continue;
            if (buffers == seenBuffers.length || meshes.indices[i] != null) {
                drawFarToNear(pass, pipeline, meshes, quads, quadType);
                return;
            }
            seenBuffers[buffers++] = buffer;
        }
        for (int b = 0; b < buffers; b++) {
            Commands.Transient memory = device.commands.allocate((long) meshes.count * COMMAND_SIZE, 4);
            int written = 0;
            int first = -1;
            for (int i = 0; i < meshes.count; i++) {
                if (meshes.vertices[i].memory != seenBuffers[b]) continue;
                if (first >= 0 && !sameBuffers(meshes, i, first)) {
                    // Rare: a mesh with its own indices.
                    flush(pass, pipeline, meshes, first, quads, quadType, memory, 0, written);
                    memory = device.commands.allocate((long) meshes.count * COMMAND_SIZE, 4);
                    written = 0;
                    first = -1;
                }
                if (first < 0) first = i;
                writeCommand(memory.address() + (long) written++ * COMMAND_SIZE, meshes, i);
            }
            flush(pass, pipeline, meshes, first, quads, quadType, memory, 0, written);
        }
        Arrays.fill(seenBuffers, 0, buffers, null);
    }

    private static boolean sameBuffers(Layer meshes, int a, int b) {
        VulkanGpuBuffer indexA = meshes.indices[a];
        VulkanGpuBuffer indexB = meshes.indices[b];
        return meshes.vertices[a].memory == meshes.vertices[b].memory
                && (indexA == null ? indexB == null : indexB != null && indexA.memory == indexB.memory)
                && meshes.data[a * 3 + 2] == meshes.data[b * 3 + 2];
    }

    private static void writeCommand(long address, Layer meshes, int i) {
        VulkanGpuBuffer index = meshes.indices[i];
        int firstIndex = index == null ? 0 : (int) (index.base / (meshes.data[i * 3 + 2] == VK_INDEX_TYPE_UINT16 ? 2 : 4));
        memPutInt(address, meshes.data[i * 3 + 1]);
        memPutInt(address + 4, 1);
        memPutInt(address + 8, firstIndex);
        memPutInt(address + 12, (int) (meshes.vertices[i].base / VulkanDevice.ARENA_ALIGNMENT));
        memPutInt(address + 16, meshes.data[i * 3]);
    }

    private void flush(VulkanRenderPass pass, VulkanPipeline pipeline, Layer meshes, int first, @Nullable VulkanGpuBuffer quads, int quadType,
            Commands.Transient memory, int start, int end) {
        VulkanGpuBuffer index = meshes.indices[first];
        long offset = (long) start * COMMAND_SIZE;
        pass.drawIndirect(pipeline, meshes.vertices[first].memory.handle, index == null ? quads.memory.handle : index.memory.handle,
                index == null ? quads.base : 0, index == null ? quadType : meshes.data[first * 3 + 2],
                memory.buffer(), memory.offset() + offset, memory.address() + offset, end - start);
    }
}
