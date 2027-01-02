package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.SamplerCache;
import io.github.fernsehheft.pyroclast.backend.VulkanDevice;
import net.minecraft.client.renderer.DynamicUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RenderSystem.class)
abstract class RenderSystemMixin {
    @Shadow private static GpuDevice DEVICE;
    @Shadow private static String apiDescription;
    @Shadow private static DynamicUniforms dynamicUniforms;
    @Shadow private static SamplerCache samplerCache;
    @Unique private static long pyroclast$lastPoll = System.nanoTime() - 1_000_000;

    /** Creates the Vulkan device instead of the OpenGL one. */
    @Inject(method = "initRenderer", at = @At("HEAD"), cancellable = true)
    private static void pyroclast$initVulkan(long window, int debugVerbosity, boolean synchronous, ShaderSource shaders, boolean labels, CallbackInfo ci) {
        DEVICE = VulkanDevice.create(window, shaders);
        apiDescription = DEVICE.getImplementationInformation();
        dynamicUniforms = new DynamicUniforms();
        samplerCache.initialize();
        ci.cancel();
    }

    /** The game asks the system for input twice per frame. At more than 1000 frames per second, once per millisecond is enough. */
    @Inject(method = "pollEvents", at = @At("HEAD"), cancellable = true)
    private static void pyroclast$pollLess(CallbackInfo ci) {
        long now = System.nanoTime();
        if (now - pyroclast$lastPoll < 1_000_000) ci.cancel();
        else pyroclast$lastPoll = now;
    }

    @WrapOperation(method = "flipFrame", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwSwapBuffers(J)V", remap = false))
    private static void pyroclast$present(long window, Operation<Void> original) {
        VulkanDevice.endFrame();
    }
}
