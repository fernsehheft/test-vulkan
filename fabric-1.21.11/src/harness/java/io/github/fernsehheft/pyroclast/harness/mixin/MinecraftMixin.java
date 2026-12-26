package io.github.fernsehheft.pyroclast.harness.mixin;

import io.github.fernsehheft.pyroclast.harness.Harness;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void harness$tick(CallbackInfo ci) {
        Harness.tick((Minecraft) (Object) this);
    }

    @Inject(method = "runTick", at = @At("HEAD"))
    private void harness$frame(boolean tick, CallbackInfo ci) {
        Harness.frame((Minecraft) (Object) this);
    }
}
