package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.platform.GLX;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import org.spongepowered.asm.mixin.Mixin;

/** Marks the classes whose OpenGL calls {@code GlCallRedirector} rewrites. */
@Mixin(value = {GlStateManager.class, GLX.class, Window.class, RenderSystem.class},
	targets = "com.mojang.blaze3d.platform.GlStateManager$BooleanState")
abstract class GlCallersMixin {}
