package io.github.fernsehheft.pyroclast.harness.mixin;

import io.github.fernsehheft.pyroclast.harness.LivePicture;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class LivePictureMixin {
    @Inject(method = "runTick", at = @At("TAIL"))
    private void harness$livePicture(boolean tick, CallbackInfo ci) {
        LivePicture.frame((Minecraft) (Object) this);
    }
}
