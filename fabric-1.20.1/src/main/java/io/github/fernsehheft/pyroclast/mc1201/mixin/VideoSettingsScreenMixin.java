package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.shaders.ShaderScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.VideoSettingsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VideoSettingsScreen.class)
abstract class VideoSettingsScreenMixin extends Screen {
	private VideoSettingsScreenMixin() {
		super(null);
	}

	@Inject(method = "init", at = @At("TAIL"))
	private void pyroclast$addShaderPacks(CallbackInfo ci) {
		Button button = Button.builder(Component.literal("Shader Packs..."), b -> minecraft.setScreen(new ShaderScreen(this))).bounds(width - 105, 6, 100, 20).build();
		addRenderableWidget(button);
	}
}
