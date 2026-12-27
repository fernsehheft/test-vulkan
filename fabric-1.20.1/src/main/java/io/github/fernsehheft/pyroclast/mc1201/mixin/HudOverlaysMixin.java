package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.fernsehheft.pyroclast.mc1201.hud.HudParts;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.SubtitleOverlay;
import org.spongepowered.asm.mixin.Mixin;

/** The parts of the HUD that have a class of their own. */
@Mixin({BossHealthOverlay.class, DebugScreenOverlay.class, SubtitleOverlay.class})
abstract class HudOverlaysMixin {
	@WrapMethod(method = "render(Lnet/minecraft/client/gui/GuiGraphics;)V")
	private void pyroclast$reuse(GuiGraphics graphics, Operation<Void> original) {
		String name = getClass().getName();
		if (!HudParts.begin(name)) return;
		original.call(graphics);
		HudParts.end(name);
	}
}
