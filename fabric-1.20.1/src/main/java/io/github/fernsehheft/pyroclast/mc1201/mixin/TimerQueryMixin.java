package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.systems.TimerQuery;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "com.mojang.blaze3d.systems.TimerQuery$TimerQueryLazyLoader")
abstract class TimerQueryMixin {
	/** Reports timer queries as unsupported, which hides the GPU usage line on the debug screen. */
	@Inject(method = "instantiate", at = @At("HEAD"), cancellable = true)
	private static void pyroclast$unsupported(CallbackInfoReturnable<TimerQuery> cir) {
		cir.setReturnValue(null);
	}
}
