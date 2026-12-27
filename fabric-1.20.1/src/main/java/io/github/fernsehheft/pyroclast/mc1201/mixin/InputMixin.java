package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.hud.HudParts;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells the HUD about keys and buttons. */
@Mixin({KeyboardHandler.class, MouseHandler.class})
abstract class InputMixin {
	@Inject(method = {"keyPress", "onPress", "onScroll"}, at = @At("HEAD"), require = 0)
	private void pyroclast$noteInput(CallbackInfo ci) {
		HudParts.inputHappened();
	}
}
