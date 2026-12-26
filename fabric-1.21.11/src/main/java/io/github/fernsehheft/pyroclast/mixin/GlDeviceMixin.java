package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.opengl.GlDevice;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The OpenGL device only remains for other mods; there is no OpenGL context. */
@Mixin(GlDevice.class)
abstract class GlDeviceMixin {
    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwMakeContextCurrent(J)V", remap = false))
    private void pyroclast$skipContext(long window) {}

    @Redirect(method = "<init>", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/opengl/GL;createCapabilities()Lorg/lwjgl/opengl/GLCapabilities;", remap = false))
    private GLCapabilities pyroclast$capabilities() {
        return GL.getCapabilities();
    }
}
