package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.util.shaderc.Shaderc.*;
import static org.lwjgl.vulkan.VK10.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Compiles Vulkan GLSL to SPIR-V and keeps the results on disk between starts. */
public final class ShaderCompiler implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
    private static final int SPIRV_MAGIC = 0x07230203;
    /** Increase when compiler options change, so old cache files are ignored. */
    private static final String CACHE_VERSION = "1";

    public enum Stage {
        VERTEX(shaderc_glsl_vertex_shader),
        FRAGMENT(shaderc_glsl_fragment_shader),
        GEOMETRY(shaderc_glsl_geometry_shader),
        COMPUTE(shaderc_glsl_compute_shader);

        final int kind;

        Stage(int kind) {
            this.kind = kind;
        }
    }

    private final VulkanContext ctx;
    private final Path cache;
    private final long compiler;
    private final long options;

    /** @param cache directory for compiled shaders, or null to disable caching */
    public ShaderCompiler(VulkanContext ctx, Path cache) {
        this.ctx = ctx;
        this.cache = cache;
        this.compiler = shaderc_compiler_initialize();
        this.options = shaderc_compile_options_initialize();
        shaderc_compile_options_set_target_env(options, shaderc_target_env_vulkan, shaderc_env_version_vulkan_1_2);
        shaderc_compile_options_set_optimization_level(options, shaderc_optimization_level_performance);
    }

    /** Resolves #ifdef and #define, leaving plain declarations that can be rewritten. */
    public String preprocess(String source, Stage stage, String name) {
        long result = shaderc_compile_into_preprocessed_text(compiler, source, stage.kind, name, "main", options);
        try {
            checkResult(result, name);
            ByteBuffer bytes = shaderc_result_get_bytes(result);
            return bytes == null ? "" : StandardCharsets.UTF_8.decode(bytes).toString();
        } finally {
            shaderc_result_release(result);
        }
    }

    /** Programs of shader packs can be larger than the stack that LWJGL puts texts on. */
    public static long toSpirv(long compiler, String source, int kind, String name, long options) {
        ByteBuffer text = MemoryUtil.memUTF8(source, false);
        try (MemoryStack stack = stackPush()) {
            return shaderc_compile_into_spv(compiler, text, kind, stack.UTF8(name), stack.UTF8("main"), options);
        } finally {
            MemoryUtil.memFree(text);
        }
    }

    /** Compiles to a VkShaderModule owned by the caller. */
    public long compile(String source, Stage stage, String name) {
        Path file = cache == null ? null : cache.resolve(key(source, stage) + ".spv");
        ByteBuffer cached = file == null ? null : readCached(file);
        if (cached != null) {
            try {
                return createModule(cached);
            } finally {
                MemoryUtil.memFree(cached);
            }
        }
        long result = toSpirv(compiler, source, stage.kind, name, options);
        try {
            checkResult(result, name);
            ByteBuffer spirv = shaderc_result_get_bytes(result);
            if (file != null) writeCached(file, spirv);
            return createModule(spirv);
        } finally {
            shaderc_result_release(result);
        }
    }

    private static void checkResult(long result, String name) {
        if (shaderc_result_get_compilation_status(result) != shaderc_compilation_status_success) {
            throw new VulkanException("Could not compile shader " + name + ":\n" + shaderc_result_get_error_message(result));
        }
    }

    private long createModule(ByteBuffer spirv) {
        try (MemoryStack stack = stackPush()) {
            LongBuffer module = stack.mallocLong(1);
            VulkanException.check(vkCreateShaderModule(ctx.device,
                    VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(spirv), null, module), "vkCreateShaderModule");
            return module.get(0);
        }
    }

    private static String key(String source, Stage stage) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((CACHE_VERSION + stage + "\n").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest(source.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static ByteBuffer readCached(Path file) {
        try {
            if (!Files.isRegularFile(file)) return null;
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length < 20 || bytes.length % 4 != 0) return null;
            ByteBuffer buffer = MemoryUtil.memAlloc(bytes.length).put(bytes).flip();
            if (buffer.getInt(0) != SPIRV_MAGIC) {
                MemoryUtil.memFree(buffer);
                return null;
            }
            return buffer;
        } catch (IOException e) {
            LOGGER.warn("Could not read cached shader {}", file, e);
            return null;
        }
    }

    private static void writeCached(Path file, ByteBuffer spirv) {
        byte[] bytes = new byte[spirv.remaining()];
        spirv.duplicate().get(bytes);
        try {
            Files.createDirectories(file.getParent());
            // Write to the side first, so a crash cannot leave half a file.
            Path temp = Files.createTempFile(file.getParent(), "shader", ".tmp");
            Files.write(temp, bytes);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LOGGER.warn("Could not cache shader {}", file, e);
        }
    }

    @Override
    public void close() {
        shaderc_compile_options_release(options);
        shaderc_compiler_release(compiler);
    }
}
