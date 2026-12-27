package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.fernsehheft.pyroclast.mc1201.hud.HudParts;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(PlayerTabOverlay.class)
abstract class PlayerTabOverlayMixin {
	@WrapMethod(method = "render")
	private void pyroclast$reuse(GuiGraphics graphics, int width, Scoreboard scoreboard, Objective objective, Operation<Void> original) {
		if (!HudParts.begin("players")) return;
		original.call(graphics, width, scoreboard, objective);
		HudParts.end("players");
	}
}
