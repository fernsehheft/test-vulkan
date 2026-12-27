package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.settings.VideoScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
    /** Shows Pyroclast's video settings in place of the game's, wherever they are opened from. */
    @ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private Screen pyroclast$replaceVideoSettings(Screen screen) {
        return screen != null && screen.getClass() == VideoSettingsScreen.class ? new VideoScreen(((OptionsSubScreenAccessor) screen).pyroclast$lastScreen()) : screen;
    }
}
