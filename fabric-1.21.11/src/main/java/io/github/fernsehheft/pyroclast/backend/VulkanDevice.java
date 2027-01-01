package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.vulkan.VK10.*;

import com.mojang.blaze3d.GpuOutOfMemoryException;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.opengl.GlProgram;
import com.mojang.blaze3d.opengl.GlRenderPipeline;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.preprocessor.GlslPreprocessor;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import io.github.fernsehheft.pyroclast.core.*;
import io.github.fernsehheft.pyroclast.core.PackedVertices;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import io.github.fernsehheft.pyroclast.core.shaderpack.ShaderPack;
import io.github.fernsehheft.pyroclast.core.shaderpack.ShaderPackException;
import io.github.fernsehheft.pyroclast.core.shaderpack.UniformValues;
import java.util.function.Consumer;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.function.Supplier;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Vulkan implementation of the game's GPU interface.
 *
 * <p>It extends the OpenGL device, as textures and buffers do, only because other mods cast to these classes to call
 * OpenGL themselves. Nothing of the OpenGL device is used for the game's own rendering.
 */
public final class VulkanDevice extends GlDevice {
    private record ShaderKey(Identifier id, ShaderType type, ShaderDefines defines) {}

    static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
    private static final int FRAMES_IN_FLIGHT = 2;
    /** Also the size of a terrain vertex, so that every slice starts at a whole vertex. */
    static final int ARENA_ALIGNMENT = 32;
    private static final long ARENA_BLOCK_SIZE = 64L << 20;

    private static @Nullable VulkanDevice instance;
    private static VulkanEngine engine;
    private static boolean vsync;

    final VulkanContext context;
    final Commands commands;
    final ShaderCompiler shaders;
    final PipelineCache pipelineCache;
    final VulkanCommandEncoder encoder;
    final VulkanTextureView missingTexture;
    final VulkanSampler missingSampler;
    private final Swapchain swapchain;
    private final ShaderSource shaderSource;
    private final Map<RenderPipeline, VulkanPipeline> pipelines = new IdentityHashMap<>();
    private final Map<RenderPipeline, VulkanPipeline> batchedPipelines = new IdentityHashMap<>();
    private final Map<RenderPipeline, VulkanPipeline> packedPipelines = new IdentityHashMap<>();
    /** The same with {@link ShaderTranslator#withPlainTextures}. */
    private final Map<RenderPipeline, VulkanPipeline> plainPipelines = new IdentityHashMap<>();
    /** Read by the threads that build meshes. */
    private static volatile boolean packsTerrain;
    private final Map<RenderPipeline, VulkanPipeline> particlePipelines = new IdentityHashMap<>();
    private final BufferArena vertexArena;
    private final BufferArena indexArena;
    final TerrainRenderer terrain;
    /** The shader pack in use, or null. */
    @Nullable PackSession packs;
    /**
     * Shader sources stay available to later pipelines, even if those are compiled with a source that lacks them. The
     * loading screen relies on this: its logo uses a shader that was only preloaded for another pipeline.
     */
    private final Map<ShaderKey, String> shaderSources = new HashMap<>();
    private final long[] frameSerials = new long[FRAMES_IN_FLIGHT];
    private int frameIndex;

    public static VulkanDevice create(long window, ShaderSource shaderSource) {
        engine = VulkanEngine.create(window);
        OpenGlBridge.install(engine);
        return new VulkanDevice(window, shaderSource);
    }

    private VulkanDevice(long window, ShaderSource shaderSource) {
        super(window, 0, false, shaderSource, false);
        this.shaderSource = shaderSource;
        this.context = engine.context();
        this.commands = engine.commands();
        this.swapchain = new Swapchain(context, commands);
        this.swapchain.setVsync(vsync);
        this.shaders = engine.shaders();
        this.pipelineCache = engine.pipelineCache();
        this.vertexArena = new BufferArena(context, VulkanConst.bufferUsage(GpuBuffer.USAGE_VERTEX), ARENA_BLOCK_SIZE);
        this.indexArena = new BufferArena(context, VulkanConst.bufferUsage(GpuBuffer.USAGE_INDEX), ARENA_BLOCK_SIZE / 4);
        this.encoder = new VulkanCommandEncoder(this);
        this.terrain = new TerrainRenderer(this, false);
        GLFW.glfwSetWindowSizeLimits(window, -1, -1, context.maxTextureSize, context.maxTextureSize);
        VulkanTexture missing = (VulkanTexture) createTexture("Missing", GpuTexture.USAGE_TEXTURE_BINDING, TextureFormat.RGBA8, 1, 1, 1, 1);
        this.missingTexture = new VulkanTextureView(this, missing, 0, 1);
        this.missingSampler = new VulkanSampler(this, AddressMode.REPEAT, AddressMode.REPEAT, FilterMode.NEAREST, FilterMode.NEAREST, 1, OptionalDouble.empty());
        OpenGlBridge.connect(encoder);
        instance = this;
    }

    static @Nullable VulkanDevice current() {
        return instance;
    }

    /** The renderer for sections, or null before the game has created its window. */
    public static @Nullable TerrainRenderer terrain() {
        return instance == null ? null : instance.terrain;
    }

    /** The shader pack in use, or null. */
    public static @Nullable PackSession packs() {
        return instance == null ? null : instance.packs;
    }

    /**
     * Switches to another shader pack.
     *
     * @param pack      null for the game's own look
     * @param dimension where the player is, or null outside of a world
     * @throws ShaderPackException if the pack does not work; the game then draws without one
     */
    public static void usePack(@Nullable ShaderPack pack, @Nullable String dimension) {
        usePack(pack, dimension, values -> {});
    }

    /** @param constants adds the names that expressions of the pack can use */
    public static void usePack(@Nullable ShaderPack pack, @Nullable String dimension, Consumer<UniformValues> constants) {
        VulkanDevice device = instance;
        device.encoder.endRendering();
        PackSession old = device.packs;
        device.packs = null;
        device.choosePacking();
        if (old != null) old.close();
        if (pack == null) return;
        PackSession session = new PackSession(device, pack);
        constants.accept(session.values);
        try {
            if (dimension != null) session.prepare(dimension);
        } catch (RuntimeException e) {
            session.close();
            throw e;
        }
        device.packs = session;
        device.choosePacking();
    }

    public static VulkanContext context() {
        return instance.context;
    }

    public static void setVsync(boolean enabled) {
        vsync = enabled;
        if (instance != null) instance.swapchain.setVsync(enabled);
    }

    /** Called where the game would swap the OpenGL buffers. */
    public static void endFrame() {
        if (instance != null) instance.finishFrame();
    }

    private void finishFrame() {
        encoder.resume();
        encoder.endRendering();
        long serial = swapchain.submitAndPresent();
        encoder.onSubmitted();
        // Limit how far the CPU runs ahead, so input stays responsive.
        commands.await(frameSerials[frameIndex], -1L);
        frameSerials[frameIndex] = serial;
        frameIndex = (frameIndex + 1) % FRAMES_IN_FLIGHT;
        encoder.endFrame();
    }

    void present(VulkanTexture texture, int width, int height) {
        swapchain.blit(texture.image, width, height, true);
    }

    /** Uploads data that is drawn once in this frame, without interrupting the current pass. */
    public static GpuBuffer transientBuffer(ByteBuffer data, int usage) {
        VulkanDevice device = instance;
        int size = data.remaining();
        Commands.Transient memory = device.commands.allocate(size, 16);
        MemoryUtil.memCopy(MemoryUtil.memAddress(data), memory.address(), size);
        return new VulkanGpuBuffer(device, usage, size, memory.buffer(), memory.offset(), false);
    }

    @Override
    public CommandEncoder createCommandEncoder() {
        return encoder;
    }

    @Override
    public GpuSampler createSampler(AddressMode u, AddressMode v, FilterMode min, FilterMode mag, int anisotropy, OptionalDouble maxLod) {
        if (anisotropy < 1 || anisotropy > getMaxSupportedAnisotropy()) {
            throw new IllegalArgumentException("maxAnisotropy must be between 1 and " + getMaxSupportedAnisotropy() + ", but was " + anisotropy);
        }
        return new VulkanSampler(this, u, v, min, mag, anisotropy, maxLod);
    }

    @Override
    public GpuTexture createTexture(@Nullable Supplier<String> label, int usage, TextureFormat format, int width, int height, int layers, int mips) {
        return createTexture(label == null ? null : label.get(), usage, format, width, height, layers, mips);
    }

    @Override
    public GpuTexture createTexture(@Nullable String label, int usage, TextureFormat format, int width, int height, int layers, int mips) {
        if (mips < 1) throw new IllegalArgumentException("mipLevels must be at least 1");
        if (layers < 1) throw new IllegalArgumentException("depthOrLayers must be at least 1");
        boolean cube = (usage & GpuTexture.USAGE_CUBEMAP_COMPATIBLE) != 0;
        if (cube && (width != height || layers != 6)) {
            throw new IllegalArgumentException("Cubemap textures must be square with 6 layers, but was " + width + "x" + height + "x" + layers);
        }
        if (!cube && layers > 1) throw new UnsupportedOperationException("Array or 3D textures are not yet supported");
        try {
            VulkanTexture texture = new VulkanTexture(this, usage, label == null ? "Unnamed" : label, format, width, height, layers, mips);
            encoder.initialize(texture);
            return texture;
        } catch (VulkanException e) {
            throw translate(e, "texture of " + width + "x" + height + " for " + label);
        }
    }

    private static RuntimeException translate(VulkanException e, String what) {
        if (e.result == VK_ERROR_OUT_OF_DEVICE_MEMORY || e.result == VK_ERROR_OUT_OF_HOST_MEMORY) {
            return new GpuOutOfMemoryException("Could not allocate " + what);
        }
        return e;
    }

    @Override
    public GpuTextureView createTextureView(GpuTexture texture) {
        return createTextureView(texture, 0, texture.getMipLevels());
    }

    @Override
    public GpuTextureView createTextureView(GpuTexture texture, int baseMip, int mips) {
        if (texture.isClosed()) throw new IllegalArgumentException("Can't create texture view with closed texture");
        if (baseMip < 0 || baseMip + mips > texture.getMipLevels()) {
            throw new IllegalArgumentException(mips + " mip levels starting from " + baseMip + " are out of range for a texture with "
                    + texture.getMipLevels() + " mip levels");
        }
        return new VulkanTextureView(this, (VulkanTexture) texture, baseMip, mips);
    }

    @Override
    public GpuBuffer createBuffer(@Nullable Supplier<String> label, int usage, long size) {
        if (size <= 0) throw new IllegalArgumentException("Buffer size must be greater than zero");
        BufferArena arena = switch (usage) {
            case GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST -> vertexArena;
            case GpuBuffer.USAGE_INDEX | GpuBuffer.USAGE_COPY_DST -> indexArena;
            default -> null;
        };
        VulkanBuffer.Memory memory;
        if ((usage & GpuBuffer.USAGE_MAP_READ) != 0) memory = VulkanBuffer.Memory.READBACK;
        else if ((usage & GpuBuffer.USAGE_MAP_WRITE) != 0) memory = VulkanBuffer.Memory.UPLOAD;
        else memory = VulkanBuffer.Memory.DEVICE_MAPPED_IF_POSSIBLE;
        try {
            if (arena != null && size <= arena.maxSliceSize()) {
                return new VulkanGpuBuffer(this, usage, size, arena, arena.allocate(size, ARENA_ALIGNMENT));
            }
            return new VulkanGpuBuffer(this, usage, size, new VulkanBuffer(context, size, VulkanConst.bufferUsage(usage), memory));
        } catch (VulkanException e) {
            throw translate(e, "buffer of " + size + " bytes for " + (label == null ? null : label.get()));
        }
    }

    @Override
    public GpuBuffer createBuffer(@Nullable Supplier<String> label, int usage, ByteBuffer data) {
        if (!data.hasRemaining()) throw new IllegalArgumentException("Buffer source must not be empty");
        VulkanGpuBuffer buffer = (VulkanGpuBuffer) createBuffer(label, usage, data.remaining());
        encoder.write(buffer, 0, data);
        return buffer;
    }

    VulkanPipeline pipeline(RenderPipeline pipeline) {
        VulkanPipeline compiled = pipelines.get(pipeline);
        return compiled != null ? compiled : compile(pipeline, shaderSource);
    }

    @Override
    public GlRenderPipeline precompilePipeline(RenderPipeline pipeline, @Nullable ShaderSource source) {
        // The superclass wants this type, but callers only look at whether the pipeline is valid.
        return new GlRenderPipeline(pipeline, precompile(pipeline, source).isValid() ? null : GlProgram.INVALID_PROGRAM);
    }

    private VulkanPipeline precompile(RenderPipeline pipeline, @Nullable ShaderSource source) {
        VulkanPipeline compiled = pipelines.get(pipeline);
        if (compiled != null) return compiled;
        compiled = compile(pipeline, source == null ? shaderSource : source);
        if (compiled.isValid()) {
            if (TerrainRenderer.handles(pipeline)) {
                VulkanPipeline batched = compileBatched(pipeline, source == null ? shaderSource : source);
                if (batched.isValid()) batched.variant(VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_D32_SFLOAT);
                VulkanPipeline packed = compilePacked(pipeline, source == null ? shaderSource : source);
                if (packed.isValid()) packed.variant(VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_D32_SFLOAT);
                choosePacking();
            }
            // The usual attachments; other combinations are created when first used.
            compiled.variant(VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_D32_SFLOAT);
            if (!pipeline.wantsDepthTexture()) compiled.variant(VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_UNDEFINED);
        }
        return compiled;
    }

    private VulkanPipeline compile(RenderPipeline pipeline, ShaderSource source) {
        VulkanPipeline result;
        try {
            String vertex = source(pipeline, pipeline.getVertexShader(), ShaderType.VERTEX, source);
            String fragment = source(pipeline, pipeline.getFragmentShader(), ShaderType.FRAGMENT, source);
            ShaderTranslator.Result translated = ShaderTranslator.translate(vertex, fragment, pipeline.getVertexFormat());
            result = link(pipeline, translated);
        } catch (VulkanException e) {
            LOGGER.error("Couldn't compile pipeline {}: {}", pipeline.getLocation(), e.getMessage());
            result = new VulkanPipeline(this, pipeline);
        }
        pipelines.put(pipeline, result);
        return result;
    }

    /** A version of a terrain pipeline that draws many sections per call, or an invalid one if that is not possible. */
    VulkanPipeline batchedPipeline(RenderPipeline pipeline) {
        VulkanPipeline compiled = batchedPipelines.get(pipeline);
        return compiled != null ? compiled : compileBatched(pipeline, shaderSource);
    }

    private VulkanPipeline compileBatched(RenderPipeline pipeline, ShaderSource source) {
        VulkanPipeline result = null;
        try {
            ShaderTranslator.Result translated = pipeline.getVertexFormat().getVertexSize() != ARENA_ALIGNMENT ? null
                    : ShaderTranslator.translateBatched(source(pipeline, pipeline.getVertexShader(), ShaderType.VERTEX, source),
                            source(pipeline, pipeline.getFragmentShader(), ShaderType.FRAGMENT, source), pipeline.getVertexFormat());
            if (translated != null) result = link(pipeline, translated);
        } catch (VulkanException e) {
            LOGGER.warn("Drawing {} section by section: {}", pipeline.getLocation(), e.getMessage());
        }
        if (result == null) result = new VulkanPipeline(this, pipeline);
        batchedPipelines.put(pipeline, result);
        return result;
    }

    /** The same for {@link PackedVertices}. */
    VulkanPipeline packedPipeline(RenderPipeline pipeline) {
        VulkanPipeline compiled = packedPipelines.get(pipeline);
        return compiled != null ? compiled : compilePacked(pipeline, shaderSource);
    }

    /** @param plainTextures whether texture filtering is off */
    VulkanPipeline packedPipeline(RenderPipeline pipeline, boolean plainTextures) {
        VulkanPipeline compiled = plainTextures ? plainPipelines.get(pipeline) : null;
        if (compiled != null) return compiled;
        VulkanPipeline usual = packedPipeline(pipeline);
        if (!plainTextures || !usual.isValid()) return usual;
        try {
            String fragment = ShaderTranslator.withPlainTextures(source(pipeline, pipeline.getFragmentShader(), ShaderType.FRAGMENT, shaderSource));
            compiled = fragment == null ? usual : link(pipeline, ShaderTranslator.translatePacked(
                    source(pipeline, pipeline.getVertexShader(), ShaderType.VERTEX, shaderSource), fragment, pipeline.getVertexFormat()), VulkanPipeline.Input.PACKED);
        } catch (VulkanException e) {
            LOGGER.warn("Reading the textures of {} the usual way: {}", pipeline.getLocation(), e.getMessage());
            compiled = usual;
        }
        plainPipelines.put(pipeline, compiled);
        return compiled;
    }

    private VulkanPipeline compilePacked(RenderPipeline pipeline, ShaderSource source) {
        VulkanPipeline result = null;
        try {
            ShaderTranslator.Result translated = pipeline.getVertexFormat() != DefaultVertexFormat.BLOCK ? null
                    : ShaderTranslator.translatePacked(source(pipeline, pipeline.getVertexShader(), ShaderType.VERTEX, source),
                            source(pipeline, pipeline.getFragmentShader(), ShaderType.FRAGMENT, source), pipeline.getVertexFormat());
            if (translated != null) result = link(pipeline, translated, VulkanPipeline.Input.PACKED);
        } catch (VulkanException e) {
            LOGGER.warn("Not packing the vertices of {}: {}", pipeline.getLocation(), e.getMessage());
        }
        if (result == null) result = new VulkanPipeline(this, pipeline);
        packedPipelines.put(pipeline, result);
        return result;
    }

    /** Whether new terrain should use {@link PackedVertices}. */
    static boolean packsTerrain() {
        return packsTerrain && EngineOptions.packTerrain;
    }

    /** Shader packs and the game itself can only draw the usual vertices. */
    private void choosePacking() {
        boolean possible = packs == null;
        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            VulkanPipeline batched = batchedPipelines.get(layer.pipeline()), packed = packedPipelines.get(layer.pipeline());
            possible &= batched != null && batched.isValid() && packed != null && packed.isValid();
        }
        packsTerrain = possible;
    }

    /** A version of a particle pipeline that computes the corners itself, or an invalid one if that is not possible. */
    VulkanPipeline particlePipeline(RenderPipeline pipeline) {
        VulkanPipeline compiled = particlePipelines.get(pipeline);
        if (compiled != null) return compiled;
        VulkanPipeline result = null;
        try {
            ShaderTranslator.Result translated = ShaderTranslator.translateParticles(source(pipeline, pipeline.getVertexShader(), ShaderType.VERTEX, shaderSource),
                    source(pipeline, pipeline.getFragmentShader(), ShaderType.FRAGMENT, shaderSource), pipeline.getVertexFormat());
            if (translated != null) result = link(pipeline, translated, VulkanPipeline.Input.NONE);
        } catch (VulkanException e) {
            LOGGER.warn("Computing {} on the processor: {}", pipeline.getLocation(), e.getMessage());
        }
        if (result == null) result = new VulkanPipeline(this, pipeline);
        particlePipelines.put(pipeline, result);
        return result;
    }

    private VulkanPipeline link(RenderPipeline pipeline, ShaderTranslator.Result translated) {
        return link(pipeline, translated, VulkanPipeline.Input.GAME);
    }

    private VulkanPipeline link(RenderPipeline pipeline, ShaderTranslator.Result translated, VulkanPipeline.Input input) {
        long vs = shaders.compile(translated.vertex(), ShaderCompiler.Stage.VERTEX, pipeline.getVertexShader().toString());
        long fs = shaders.compile(translated.fragment(), ShaderCompiler.Stage.FRAGMENT, pipeline.getFragmentShader().toString());
        return new VulkanPipeline(this, pipeline, vs, fs, translated.resources(), input);
    }

    private String source(RenderPipeline pipeline, Identifier id, ShaderType type, ShaderSource source) {
        ShaderKey key = new ShaderKey(id, type, pipeline.getShaderDefines());
        String cached = shaderSources.get(key);
        if (cached != null) return cached;
        String text = source.get(id, type);
        if (text == null) throw new VulkanException("Couldn't find source for " + type.getName() + " shader " + id);
        String processed = shaders.preprocess(GlslPreprocessor.injectDefines(text, pipeline.getShaderDefines()),
                type == ShaderType.VERTEX ? ShaderCompiler.Stage.VERTEX : ShaderCompiler.Stage.FRAGMENT, id.toString());
        shaderSources.put(key, processed);
        return processed;
    }

    @Override
    public void clearPipelineCache() {
        List<VulkanPipeline> old = new ArrayList<>(pipelines.values());
        old.addAll(batchedPipelines.values());
        batchedPipelines.clear();
        old.addAll(packedPipelines.values());
        packedPipelines.clear();
        for (VulkanPipeline plain : plainPipelines.values()) if (!old.contains(plain)) old.add(plain);
        plainPipelines.clear();
        packsTerrain = false;
        old.addAll(particlePipelines.values());
        particlePipelines.clear();
        pipelines.clear();
        shaderSources.clear();
        encoder.invalidateState();
        commands.defer(() -> old.forEach(VulkanPipeline::destroy));
    }

    // Other mods ask for these while the constructor of the superclass is still running, so they must not use fields.
    @Override public String getImplementationInformation() { return gpu().deviceName + " Vulkan " + gpu().apiVersion + ", driver " + gpu().driverVersion; }
    @Override public List<String> getLastDebugMessages() { return gpu().lastDebugMessages(); }
    @Override public boolean isDebuggingEnabled() { return gpu().debug; }
    @Override public String getVendor() { return gpu().vendorName; }
    @Override public String getBackendName() { return "Vulkan"; }
    @Override public String getVersion() { return gpu().apiVersion + " (driver " + gpu().driverVersion + ")"; }
    @Override public String getRenderer() { return gpu().deviceName; }
    @Override public int getMaxTextureSize() { return gpu().maxTextureSize; }
    @Override public int getUniformOffsetAlignment() { return Math.max(16, gpu().uniformAlignment); }
    @Override public List<String> getEnabledExtensions() { return List.of("VK_KHR_swapchain", "VK_KHR_push_descriptor"); }
    @Override public int getMaxSupportedAnisotropy() { return Math.max(1, (int) gpu().maxAnisotropy); }

    private static VulkanContext gpu() {
        return engine.context();
    }

    @Override
    public void close() {
        // The game exits after this and does not release all of its own textures and buffers.
        instance = null;
        swapchain.close();
        pipelineCache.save();
        context.abandon();
    }
}
