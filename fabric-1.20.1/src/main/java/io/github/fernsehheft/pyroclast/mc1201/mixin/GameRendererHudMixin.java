package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.fernsehheft.pyroclast.mc1201.debug.DebugDisplay;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Part;
import io.github.fernsehheft.pyroclast.mc1201.hud.HudParts;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Applied late, so that it surrounds what other mods do around the HUD. */
@Mixin(value = GameRenderer.class, priority = 2000)
abstract class GameRendererHudMixin {
	@WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;render(Lnet/minecraft/client/gui/GuiGraphics;F)V"))
	private void pyroclast$reuseHud(Gui gui, GuiGraphics graphics, float partialTick, Operation<Void> original) {
		FrameParts.push(Part.HUD);
		HudParts.frame(graphics, () -> {
			original.call(gui, graphics, partialTick);
			DebugDisplay.draw(graphics);
		});
		FrameParts.pop();
	}
}
