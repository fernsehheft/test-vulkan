package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.shaders.ShaderScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VideoSettingsScreen.class)
abstract class VideoSettingsScreenMixin extends OptionsSubScreen {
    private VideoSettingsScreenMixin() {
        super(null, null, null);
    }

    @Inject(method = "addOptions", at = @At("TAIL"))
    private void pyroclast$addShaderPacks(CallbackInfo ci) {
        Button button = Button.builder(Component.literal("Shader Packs..."), b -> minecraft.setScreen(new ShaderScreen(this))).build();
        list.addSmall(button, null);
    }
}
