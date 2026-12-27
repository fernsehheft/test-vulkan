package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.debug.DebugDisplay;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Part;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells {@link FrameParts} about ticks, the FPS limit and the end of a frame. Applied late, so that code of other mods counts for the tick. */
@Mixin(value = Minecraft.class, priority = 2000)
abstract class DebugFrameMixin {
	@Inject(method = "tick", at = @At("HEAD"))
	private void pyroclast$tickBegins(CallbackInfo ci) {
		FrameParts.push(Part.TICK);
	}

	@Inject(method = "tick", at = @At("RETURN"))
	private void pyroclast$tickEnds(CallbackInfo ci) {
		FrameParts.pop();
	}

	@Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;updateDisplay()V", shift = At.Shift.AFTER))
	private void pyroclast$frameShown(CallbackInfo ci) {
		DebugDisplay.afterFrame();
	}

	@Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;limitDisplayFPS(I)V"), require = 0)
	private void pyroclast$limitBegins(CallbackInfo ci) {
		FrameParts.push(Part.LIMIT);
	}

	@Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;limitDisplayFPS(I)V", shift = At.Shift.AFTER), require = 0)
	private void pyroclast$limitEnds(CallbackInfo ci) {
		FrameParts.pop();
	}
}
