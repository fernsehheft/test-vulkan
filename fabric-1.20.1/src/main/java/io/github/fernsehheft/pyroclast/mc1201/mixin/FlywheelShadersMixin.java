package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Flywheel, the library that draws the moving parts of Create, has shader programs of its own, which a pack cannot
 * replace. It gives way to the normal renderers of the blocks when it hears that a pack is in use, but it only asks
 * Iris and OptiFine. The first name is that of Flywheel 1, the second that of 0.6.
 */
@Pseudo
@Mixin(targets = {"dev.engine_room.flywheel.lib.util.ShadersModHelper", "com.jozufozu.flywheel.backend.ShadersModHandler"}, remap = false)
abstract class FlywheelShadersMixin {
	/** Flywheel asks again whenever all terrain is rebuilt, which is also what happens when the pack changes. */
	@Inject(method = "isShaderPackInUse", at = @At("HEAD"), cancellable = true, require = 0)
	private static void pyroclast$packInUse(CallbackInfoReturnable<Boolean> cir) {
		if (Shaders.isActive()) cir.setReturnValue(true);
	}

	@Inject(method = "isRenderingShadowPass", at = @At("HEAD"), cancellable = true, require = 0)
	private static void pyroclast$shadowPass(CallbackInfoReturnable<Boolean> cir) {
		if (Shaders.stage == Shaders.Stage.SHADOW) cir.setReturnValue(true);
	}
}
