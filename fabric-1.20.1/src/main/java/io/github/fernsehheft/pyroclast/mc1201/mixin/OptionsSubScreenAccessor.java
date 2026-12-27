package io.github.fernsehheft.pyroclast.mc1201.mixin;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.OptionsSubScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(OptionsSubScreen.class)
public interface OptionsSubScreenAccessor {
	@Accessor("lastScreen")
	Screen pyroclast$lastScreen();
}
