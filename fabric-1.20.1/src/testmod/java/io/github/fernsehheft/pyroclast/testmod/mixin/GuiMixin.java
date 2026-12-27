package io.github.fernsehheft.pyroclast.testmod.mixin;

import io.github.fernsehheft.pyroclast.testmod.HudScenes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
abstract class GuiMixin {
	@Inject(method = "render", at = @At("RETURN"))
	private void testmod$label(GuiGraphics graphics, float partialTick, CallbackInfo ci) {
		HudScenes.label(Minecraft.getInstance(), graphics);
	}
}
