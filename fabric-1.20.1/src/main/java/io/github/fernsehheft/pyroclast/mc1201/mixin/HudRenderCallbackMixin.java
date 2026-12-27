package io.github.fernsehheft.pyroclast.mc1201.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Marks the event of Fabric API that {@code HudWeaver} changes. */
@Pseudo
@Mixin(targets = "net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback", remap = false)
interface HudRenderCallbackMixin {}
