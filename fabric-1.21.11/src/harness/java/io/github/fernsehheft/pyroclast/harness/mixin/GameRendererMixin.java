package io.github.fernsehheft.pyroclast.harness.mixin;

import io.github.fernsehheft.pyroclast.harness.OpenGlMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    @Inject(method = "renderLevel", at = @At("TAIL"))
    private void harness$afterWorld(CallbackInfo ci) {
        OpenGlMod.afterWorld(Minecraft.getInstance());
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void harness$afterFrame(CallbackInfo ci) {
        OpenGlMod.afterFrame(Minecraft.getInstance());
    }
}
