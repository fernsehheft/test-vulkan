package io.github.fernsehheft.pyroclast.harness.mixin;

import io.github.fernsehheft.pyroclast.harness.Harness;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
    @Unique private long began;

    @Inject(method = "tickEntities", at = @At("HEAD"))
    private void begin(CallbackInfo ci) {
        began = System.nanoTime();
    }

    @Inject(method = "tickEntities", at = @At("RETURN"))
    private void end(CallbackInfo ci) {
        Harness.entitiesTicked(System.nanoTime() - began);
    }
}
