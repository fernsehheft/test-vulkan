package io.github.fernsehheft.pyroclast.backend;

import io.github.fernsehheft.pyroclast.core.gl.GlApi;
import io.github.fernsehheft.pyroclast.core.gl.GlFunctionTable;
import io.github.fernsehheft.pyroclast.core.gl.Gpu;
import io.github.fernsehheft.pyroclast.core.gl.VkGl;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    private static final Map<Integer, VulkanTexture> BY_NAME = new HashMap<>();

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
        int name = VkGl.adoptTexture(texture.image);
        BY_NAME.put(name, texture);
        return name;
    }

    static void release(VulkanTexture texture, int name) {
        ADOPTED.remove(texture);
        BY_NAME.remove(name);
        VkGl.releaseTexture(name);
    }

    /** The texture of the game that OpenGL has bound to a unit, or null. */
    static @Nullable VulkanTexture bound(int unit) {
        int name = VkGl.textureName(unit);
        return name == 0 ? null : BY_NAME.get(name);
    }

    /** Ends OpenGL's turn. Returns the textures it may have used. */
    static List<VulkanTexture> suspend() {
        VkGl.suspend();
        return ADOPTED;
    }
}
