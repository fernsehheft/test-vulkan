package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.platform.Window;
import io.github.fernsehheft.pyroclast.backend.VulkanDevice;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Window.class)
abstract class WindowMixin {
    /** Creates the window without an OpenGL context. */
    @Redirect(method = "<init>", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J", remap = false))
    private long pyroclast$createWindow(int width, int height, CharSequence title, long monitor, long share) {
        GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
        return GLFW.glfwCreateWindow(width, height, title, monitor, share);
    }

    @Redirect(method = "updateVsync", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwSwapInterval(I)V", remap = false))
    private void pyroclast$setVsync(int interval) {
        VulkanDevice.setVsync(interval != 0);
    }
}
