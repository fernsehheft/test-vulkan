package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.settings.VideoScreen;
import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.VideoSettingsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	/** Shader packs replace the best graphics mode, which draws to several targets. */
	@Inject(method = "useShaderTransparency", at = @At("HEAD"), cancellable = true)
	private static void pyroclast$drawToOneTarget(CallbackInfoReturnable<Boolean> cir) {
		if (Shaders.isActive()) cir.setReturnValue(false);
	}

	/** Shows Pyroclast's video settings in place of the game's, wherever they are opened from. */
	@ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
	private Screen pyroclast$replaceVideoSettings(Screen screen) {
		return screen != null && screen.getClass() == VideoSettingsScreen.class ? new VideoScreen(((OptionsSubScreenAccessor) screen).pyroclast$lastScreen()) : screen;
	}
}
