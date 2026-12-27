package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.util.shaderc.Shaderc.*;

import io.github.fernsehheft.pyroclast.core.ShaderCompiler;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UpscalerTest {
    @Test
    void shadersCompile() {
        long compiler = shaderc_compiler_initialize();
        long options = shaderc_compile_options_initialize();
        shaderc_compile_options_set_target_env(options, shaderc_target_env_vulkan, shaderc_env_version_vulkan_1_2);
        try {
            check(compiler, options, Upscaler.VERTEX, shaderc_glsl_vertex_shader);
            check(compiler, options, Upscaler.enlargeSource(), shaderc_glsl_fragment_shader);
            check(compiler, options, Upscaler.sharpenSource(), shaderc_glsl_fragment_shader);
        } finally {
            shaderc_compile_options_release(options);
            shaderc_compiler_release(compiler);
        }
    }

    private static void check(long compiler, long options, String source, int kind) {
        long result = ShaderCompiler.toSpirv(compiler, source, kind, "test", options);
        String message = shaderc_result_get_error_message(result);
        int status = shaderc_result_get_compilation_status(result);
        shaderc_result_release(result);
        assertEquals(shaderc_compilation_status_success, status, message);
    }

    @Test
    void choiceIsKept(@TempDir Path folder) {
        PackLibrary library = new PackLibrary(folder);
        assertEquals(Upscaling.OFF, library.upscaling());
        library.select("pack.zip", true);
        library.setUpscaling(Upscaling.QUALITY);
        library.select("other.zip", false);
        PackLibrary again = new PackLibrary(folder);
        assertEquals(Upscaling.QUALITY, again.upscaling());
        assertEquals("other.zip", again.selected());
        assertFalse(again.isEnabled());
    }

    @Test
    void sizes() {
        assertEquals(1920, Upscaling.OFF.scale(1920));
        assertEquals(1280, Upscaling.QUALITY.scale(1920));
        assertEquals(540, Upscaling.PERFORMANCE.scale(1080));
        assertEquals(1, Upscaling.PERFORMANCE.scale(1));
    }
}
