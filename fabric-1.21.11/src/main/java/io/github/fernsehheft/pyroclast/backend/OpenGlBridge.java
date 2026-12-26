package io.github.fernsehheft.pyroclast.backend;

import io.github.fernsehheft.pyroclast.core.gl.GlApi;
import io.github.fernsehheft.pyroclast.core.gl.GlFunctionTable;
import io.github.fernsehheft.pyroclast.core.gl.Gpu;
import io.github.fernsehheft.pyroclast.core.gl.VkGl;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Lets other mods keep calling OpenGL. Their calls are recorded into the same command buffer as the game's own
 * commands, so both appear in the right order. Only one side can have a render pass open: before OpenGL records, the
 * game's pass ends, and before the game records again, OpenGL's does.
 */
final class OpenGlBridge {
    /** Null until the device is complete. OpenGL records nothing before that. */
    private static @Nullable VulkanCommandEncoder encoder;
    /** The game's textures that a mod has asked an OpenGL name for. */
    private static final List<VulkanTexture> ADOPTED = new ArrayList<>();

    private OpenGlBridge() {}

    /** Has to run before the device is created, because the game's part of it already calls OpenGL. */
    static void install(VulkanEngine engine) {
        Gpu.attach(engine.context(), engine.commands(), engine.shaders(), engine.pipelineCache());
        VkGl.setExternalScope(() -> {
            if (encoder != null) encoder.yieldToOpenGl();
        });
        GlFunctionTable.install(GlApi.class);
    }

    static void connect(VulkanCommandEncoder target) {
        encoder = target;
    }

    static int adopt(VulkanTexture texture) {
        ADOPTED.add(texture);
        return VkGl.adoptTexture(texture.image);
    }

    static void release(VulkanTexture texture, int name) {
        ADOPTED.remove(texture);
        VkGl.releaseTexture(name);
    }

    /** Ends OpenGL's turn. Returns the textures it may have used. */
    static List<VulkanTexture> suspend() {
        VkGl.suspend();
        return ADOPTED;
    }
}
