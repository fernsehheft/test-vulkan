package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.debug.DebugDisplay;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(KeyboardHandler.class)
abstract class DebugKeysMixin {
	@Inject(method = "handleDebugKeys", at = @At("HEAD"), cancellable = true)
	private void pyroclast$handleKey(int key, CallbackInfoReturnable<Boolean> cir) {
		if (DebugDisplay.key(key)) cir.setReturnValue(true);
	}
}
