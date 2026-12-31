package io.github.fernsehheft.pyroclast.testmod.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.GlStateManager;
import io.github.fernsehheft.pyroclast.testmod.HudScenes;
import io.github.fernsehheft.pyroclast.testmod.TestDriver;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Applied after the mixins of others, so that the time includes what they do around the HUD. */
@Mixin(value = GameRenderer.class, priority = 5000)
abstract class GameRendererMixin {
	/** Leaves the screen's own framebuffer bound at the start of a world, as some mods do. */
	@Inject(method = "renderLevel", at = @At("HEAD"))
	private void testmod$unbind(CallbackInfo ci) {
		if (TestDriver.unbindFrames <= 0) return;
		TestDriver.unbindFrames--;
		GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
	}

	@WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;render(Lnet/minecraft/client/gui/GuiGraphics;F)V"))
	private void testmod$measureHud(Gui gui, GuiGraphics graphics, float partialTick, Operation<Void> original) {
		if (HudScenes.compare != null) {
			HudScenes.compare(Minecraft.getInstance(), () -> original.call(gui, graphics, partialTick));
			return;
		}
		HudScenes.before(Minecraft.getInstance());
		original.call(gui, graphics, partialTick);
		HudScenes.after();
	}
}
