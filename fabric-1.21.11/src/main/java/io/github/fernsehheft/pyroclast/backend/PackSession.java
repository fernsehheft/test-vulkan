package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.vulkan.VK10.*;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.PolygonMode;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import io.github.fernsehheft.pyroclast.core.shaderpack.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

/**
 * Draws the world with a shader pack. While {@link #isDrawing}, everything the game draws to its main target goes to the
 * programs of the pack instead of the game's own.
 */
public final class PackSession {
    private enum Stage { WORLD, SHADOW, HAND }

    private record Draw(GpuProgram program, GpuProgram.State state, float alphaReference, boolean pulls, int stage) {}

    /** Everything that belongs to one dimension. */
    private final class World {
        final PackRenderer renderer;
        @SuppressWarnings("unchecked")
        final Map<RenderPipeline, Optional<Draw>>[] draws = new Map[Stage.values().length * 2];

        World(String dimension) {
            renderer = new PackRenderer(device.context, device.commands, device.shaders, device.pipelineCache.handle, pack, dimension, values, PackSession.this::gameTexture);
            for (int i = 0; i < draws.length; i++) draws[i] = new IdentityHashMap<>();
        }
    }

    private static final float[] NO_ENTITY_COLOR = new float[4];

    public final ShaderPack pack;
    public final UniformValues values = new UniformValues();
    private final VulkanDevice device;
    private final Map<String, World> worlds = new HashMap<>();
    private final TerrainRenderer shadowTerrain;
    private final int[] ids = new int[4];
    private final PassBinder binder = new PassBinder();
    private @Nullable World world;
    private Stage stage = Stage.WORLD;

    PackSession(VulkanDevice device, ShaderPack pack) {
        this.device = device;
        this.pack = pack;
        this.shadowTerrain = new TerrainRenderer(device, true);
    }

    private World world(String dimension) {
        return worlds.computeIfAbsent(dimension, World::new);
    }

    /** Compiles the passes for a dimension, which throws a {@link ShaderPackException} if the pack does not work. */
    void prepare(String dimension) {
        world(dimension).renderer.compilePasses();
    }

    private GpuProgram.@Nullable Sampled gameTexture(String id) {
        if (id.startsWith("minecraft:dynamic/lightmap") || id.startsWith("minecraft:dynamic/light_map")) return sampled(lightmap(), true);
        Identifier location = Identifier.tryParse(id);
        if (location == null) return null;
        AbstractTexture texture = Minecraft.getInstance().getTextureManager().getTexture(location);
        return sampled(texture.getTextureView(), false);
    }

    private static GpuTextureView lightmap() {
        return Minecraft.getInstance().gameRenderer.lightTexture().getTextureView();
    }

    private GpuProgram.Sampled sampled(GpuTextureView view, boolean linear) {
        VulkanTextureView v = (VulkanTextureView) view;
        v.texture.usedSerial = device.commands.currentSerial();
        VulkanSampler sampler = (VulkanSampler) RenderSystem.getSamplerCache().getClampToEdge(linear ? FilterMode.LINEAR : FilterMode.NEAREST);
        return new GpuProgram.Sampled(v.handle, sampler.handle, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    }

    // ---- frame ----

    /** True between {@link #begin} and {@link #finish}. */
    public boolean isDrawing() {
        return world != null;
    }

    /** Whether a render pass with these targets draws a part of the world. */
    boolean captures(GpuTextureView color, @Nullable GpuTextureView depth) {
        if (world == null || depth == null || !world.renderer.isDrawing()) return false;
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        return color.texture() == main.getColorTexture() && depth.texture() == main.getDepthTexture();
    }

    /** Starts a frame. The game's values and matrices are set in {@link #values}. */
    public void begin(String dimension, Upscaling upscaling, double seconds, float skyAngle, Vector4f fogColor) {
        World next = world(dimension);
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        device.encoder.leaveScope();
        stage = Stage.WORLD;
        next.renderer.begin(main.width, main.height, upscaling, seconds, skyAngle, new float[] {fogColor.x, fogColor.y, fogColor.z, 1});
        world = next;
    }

    /** The renderer, ready for the next step of the frame: the game may have rendering of its own open. */
    private PackRenderer step() {
        device.encoder.leaveScope();
        return world.renderer;
    }

    public boolean hasShadow() {
        return world.renderer.hasShadow();
    }

    /**
     * Draws the shadow map.
     *
     * @param sections all sections, visible or not
     * @param entities draws everything that is not terrain
     */
    public void drawShadow(RenderSection[] sections, double x, double y, double z, Runnable entities) {
        List<RenderSection> near = inShadow(sections, x, y, z);
        GpuBufferSlice projection = RenderSystem.getProjectionMatrixBuffer();
        ProjectionType type = RenderSystem.getProjectionType();
        stage = Stage.SHADOW;
        step().beginShadow();
        RenderSystem.setProjectionMatrix(matrix(values.shadowProjection), ProjectionType.ORTHOGRAPHIC);
        RenderSystem.getModelViewStack().pushMatrix().set(values.shadowModelView);
        try {
            ChunkSectionsToRender terrain = shadowTerrain.prepare(near, values.shadowModelView, x, y, z);
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            if (terrain != null) shadowTerrain.draw(terrain, ChunkSectionLayerGroup.OPAQUE, sampler);
            entities.run();
            step().splitShadow();
            if (terrain != null) shadowTerrain.draw(terrain, ChunkSectionLayerGroup.TRANSLUCENT, sampler);
        } finally {
            RenderSystem.getModelViewStack().popMatrix();
            RenderSystem.setProjectionMatrix(projection, type);
            stage = Stage.WORLD;
            step().endShadow();
        }
    }

    private GpuBufferSlice matrix(Matrix4fc value) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var data = stack.malloc(64);
            value.get(data);
            int alignment = device.getUniformOffsetAlignment();
            var memory = device.commands.allocate(64, alignment);
            org.lwjgl.system.MemoryUtil.memCopy(org.lwjgl.system.MemoryUtil.memAddress(data), memory.address(), 64);
            return new VulkanGpuBuffer(device, GpuBuffer.USAGE_UNIFORM, 64, memory.buffer(), memory.offset(), false).slice();
        }
    }

    /** The sections with a mesh that can throw a shadow into the map, from near to far. */
    private List<RenderSection> inShadow(RenderSection[] sections, double x, double y, double z) {
        Matrix4f toMap = new Matrix4f(values.shadowProjection).mul(values.shadowModelView);
        float distance = world.renderer.shadowDistance();
        // Half the diagonal of a section in units of the map.
        float margin = 13.9f / distance;
        List<RenderSection> result = new ArrayList<>();
        Vector4f p = new Vector4f();
        for (RenderSection section : sections) {
            if (section == null || !section.getSectionMesh().hasRenderableLayers()) continue;
            BlockPos origin = section.getRenderOrigin();
            toMap.transform(p.set((float) (origin.getX() + 8 - x), (float) (origin.getY() + 8 - y), (float) (origin.getZ() + 8 - z), 1));
            if (Math.abs(p.x) <= 1 + margin && Math.abs(p.y) <= 1 + margin) result.add(section);
        }
        return result;
    }

    public void beginWorld() {
        step().beginGeometry();
    }

    /** Draws the hand before anything translucent, because packs light it together with the world. */
    public void beforeTranslucent(Runnable hand) {
        step().beforeHand();
        stage = Stage.HAND;
        world.renderer.hand(true);
        try {
            hand.run();
        } finally {
            stage = Stage.WORLD;
            world.renderer.hand(false);
        }
        step().beforeTranslucent();
    }

    /** Runs the last passes and puts the picture where the game expects it. */
    public void finish() {
        World current = world;
        world = null;
        VulkanTexture target = (VulkanTexture) Minecraft.getInstance().getMainRenderTarget().getColorTexture();
        device.encoder.leaveScope();
        current.renderer.finish(target.image, target.attachmentView(0));
        device.encoder.changedOutside(target);
    }

    /** Gives up in the middle of a frame. */
    void abort() {
        if (world != null) world.renderer.endScope();
        world = null;
        device.encoder.invalidateState();
    }

    void endScope() {
        if (world != null) world.renderer.endScope();
    }

    void close() {
        abort();
        worlds.values().forEach(w -> w.renderer.close());
        worlds.clear();
    }

    // ---- draws ----

    /**
     * Binds the pack's version of a pipeline.
     *
     * @param batched  whether the draw covers many sections
     * @param vertices the vertex buffer
     * @param base     where the first vertex starts
     * @return false if the pack does not draw this
     */
    boolean bind(VulkanRenderPass pass, RenderPipeline info, boolean batched, long vertices, long base) {
        Map<RenderPipeline, Optional<Draw>> known = world.draws[stage.ordinal() * 2 + (batched ? 1 : 0)];
        Optional<Draw> found = known.get(info);
        if (found == null) known.put(info, found = Optional.ofNullable(create(info, batched)));
        if (found.isEmpty()) return false;
        Draw draw = found.get();
        binder.pass = pass;
        binder.info = info;
        binder.vertices = vertices;
        device.encoder.resume();
        world.renderer.use(draw.program, draw.state, binder);
        ids[0] = -1;
        ids[1] = -1;
        ids[2] = -1;
        ids[3] = draw.stage;
        draw.program.push(world.renderer.cmd(), NO_ENTITY_COLOR, ids, draw.alphaReference, (int) (base / 4));
        return true;
    }

    private @Nullable Draw create(RenderPipeline info, boolean batched) {
        String path = info.getLocation().getPath();
        String name = programName(info, path.substring(path.lastIndexOf('/') + 1));
        if (name == null) return null;
        boolean ownLines = world.renderer.dimension.exact("gbuffers_line") != null;
        PackGlue.Result glue = PackGlue.create(info, batched, !ownLines);
        GpuProgram program = world.renderer.geometry(name, glue.glue());
        BlendFunction blend = info.getBlendFunction().orElse(null);
        String cutout = info.getShaderDefines().values().get("ALPHA_CUTOUT");
        float alpha = cutout != null ? Float.parseFloat(cutout) : blend == null ? -1 : 0;
        if (program.alphaReference != null) alpha = program.alphaReference;
        int mask = (info.isWriteColor() ? 7 : 0) | (info.isWriteAlpha() ? 8 : 0);
        GpuProgram.State state = new GpuProgram.State(glue.input(), VulkanConst.topology(info.getVertexFormatMode()), info.isCull(),
                info.getDepthTestFunction() != DepthTestFunction.NO_DEPTH_TEST, info.isWriteDepth(), VulkanConst.compareOp(info.getDepthTestFunction()),
                info.getDepthBiasConstant(), info.getDepthBiasScaleFactor(), blend == null ? null
                        : new GpuProgram.Blend(VulkanConst.blendFactor(blend.sourceColor()), VulkanConst.blendFactor(blend.destColor()),
                                VulkanConst.blendFactor(blend.sourceAlpha()), VulkanConst.blendFactor(blend.destAlpha())),
                mask, info.getPolygonMode() == PolygonMode.WIREFRAME);
        return new Draw(program, state, alpha, glue.pulls(), PackMacros.stage(stageName(name)));
    }

    private static String stageName(String program) {
        return switch (program) {
            case "gbuffers_terrain_solid" -> "TERRAIN_SOLID";
            case "gbuffers_terrain_cutout" -> "TERRAIN_CUTOUT";
            case "gbuffers_water" -> "TERRAIN_TRANSLUCENT";
            case "gbuffers_skybasic", "gbuffers_skytextured" -> "SKY";
            case "gbuffers_clouds" -> "CLOUDS";
            case "gbuffers_weather" -> "RAIN_SNOW";
            case "gbuffers_hand" -> "HAND_SOLID";
            case "gbuffers_block" -> "BLOCK_ENTITIES";
            case "gbuffers_line" -> "OUTLINE";
            case "gbuffers_damagedblock" -> "DESTROY";
            default -> program.startsWith("gbuffers_particles") ? "PARTICLES" : program.startsWith("gbuffers_entities") ? "ENTITIES" : "NONE";
        };
    }

    /** Which program of a pack draws what this pipeline is for. Null for things that are left out. */
    private @Nullable String programName(RenderPipeline info, String name) {
        boolean blends = info.getBlendFunction().isPresent();
        List<String> vertex = info.getVertexFormat().getElementAttributeNames();
        if (stage == Stage.SHADOW) {
            return switch (name) {
                case "solid_terrain" -> "shadow_solid";
                case "cutout_terrain" -> "shadow_cutout";
                case "translucent_terrain", "tripwire_terrain" -> "shadow_water";
                case "solid_block", "cutout_block", "translucent_moving_block", "end_portal", "end_gateway" -> "shadow_block";
                default -> vertex.contains("UV1") && info.isWriteDepth() && info.getDepthTestFunction() != DepthTestFunction.EQUAL_DEPTH_TEST ? "shadow_entities" : null;
            };
        }
        String result = switch (name) {
            case "solid_terrain" -> "gbuffers_terrain_solid";
            case "cutout_terrain" -> "gbuffers_terrain_cutout";
            case "translucent_terrain", "tripwire_terrain" -> "gbuffers_water";
            case "solid_block", "cutout_block", "end_portal", "end_gateway" -> "gbuffers_block";
            case "tripwire_block", "translucent_moving_block" -> "gbuffers_block_translucent";
            case "eyes", "energy_swirl" -> "gbuffers_spidereyes";
            case "beacon_beam_opaque", "beacon_beam_translucent" -> "gbuffers_beaconbeam";
            case "glint" -> "gbuffers_armor_glint";
            case "crumbling" -> "gbuffers_damagedblock";
            case "lightning", "dragon_rays" -> "gbuffers_lightning";
            case "clouds", "flat_clouds" -> "off".equals(world.renderer.properties().get("clouds")) ? null : "gbuffers_clouds";
            case "world_border" -> "gbuffers_textured";
            case "opaque_particle" -> "gbuffers_particles";
            case "translucent_particle" -> "gbuffers_particles_translucent";
            case "weather_depth_write", "weather_no_depth_write" -> "gbuffers_weather";
            case "sky", "sunrise_sunset", "stars" -> "gbuffers_skybasic";
            case "end_sky", "celestial" -> "gbuffers_skytextured";
            // Real shadows replace the dark spots under entities.
            case "entity_shadow" -> world.renderer.hasShadow() ? null : "gbuffers_entities_translucent";
            default -> vertex.contains("LineWidth") ? "gbuffers_line"
                    : vertex.contains("UV1") || name.startsWith("text") && vertex.contains("UV0") ? blends ? "gbuffers_entities_translucent" : "gbuffers_entities"
                    : !vertex.contains("UV0") ? "gbuffers_basic" : vertex.contains("UV2") ? "gbuffers_textured_lit" : "gbuffers_textured";
        };
        boolean solid = result != null && (result.startsWith("gbuffers_entities") || result.startsWith("gbuffers_block"));
        return stage == Stage.HAND && solid ? "gbuffers_hand" : result;
    }

    /** Hands the game's buffers and textures to a program. */
    private final class PassBinder implements GpuProgram.Binder {
        VulkanRenderPass pass;
        RenderPipeline info;
        long vertices;

        @Override
        public void buffer(GlslTransformer.Resource resource, VkWriteDescriptorSet write, MemoryStack stack) {
            if (resource.name().equals(GameGlue.VERTICES)) {
                write.pBufferInfo(VkDescriptorBufferInfo.calloc(1, stack).buffer(vertices).range(VK_WHOLE_SIZE));
                return;
            }
            GpuBufferSlice slice = pass.uniform(resource.name());
            if (resource.kind() == GlslTransformer.Kind.TEXEL_BUFFER) {
                VulkanGpuBuffer buffer = (VulkanGpuBuffer) slice.buffer();
                TextureFormat format = TextureFormat.RED8I;
                for (RenderPipeline.UniformDescription uniform : info.getUniforms()) {
                    if (uniform.name().equals(resource.name()) && uniform.textureFormat() != null) format = uniform.textureFormat();
                }
                buffer.usedSerial = device.commands.currentSerial();
                write.pTexelBufferView(stack.longs(buffer.texelView(format)));
                return;
            }
            write.pBufferInfo(pass.bufferInfo(stack, slice));
        }

        @Override
        public GpuProgram.@Nullable Sampled texture(String name) {
            return switch (name) {
                case "gtexture", "texture", "tex", "gtex", "u_MainSampler" -> {
                    GpuProgram.Sampled bound = pass.sampled("Sampler0");
                    // The game's terrain shader needs a linear sampler because it filters the texture on its own.
                    if (bound == null || !TerrainRenderer.handles(info)) yield bound;
                    long sampler = world.renderer.blockSampler();
                    if (sampler == 0) sampler = ((VulkanSampler) RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true)).handle;
                    yield new GpuProgram.Sampled(bound.view(), sampler, bound.layout());
                }
                case "lightmap" -> {
                    GpuProgram.Sampled bound = pass.sampled("Sampler2");
                    yield bound == null ? PackSession.this.sampled(lightmap(), true) : bound;
                }
                case "Sampler1", "iris_overlay" -> pass.sampled("Sampler1");
                default -> null;
            };
        }
    }

    /** The size of the texture with all blocks. */
    static int[] atlasSize() {
        GpuTextureView atlas = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
        return new int[] {atlas.getWidth(0), atlas.getHeight(0)};
    }
}
