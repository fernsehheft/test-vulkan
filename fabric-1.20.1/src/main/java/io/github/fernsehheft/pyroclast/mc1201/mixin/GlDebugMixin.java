package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.platform.GlDebug;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GlDebug.class)
abstract class GlDebugMixin {
	/** There is no OpenGL context to debug. Vulkan has its own validation, see -Dpyroclast.debug. */
	@Inject(method = "enableDebugCallback", at = @At("HEAD"), cancellable = true)
	private static void pyroclast$noDebugCallback(int verbosity, boolean synchronous, CallbackInfo ci) {
		ci.cancel();
	}
}
