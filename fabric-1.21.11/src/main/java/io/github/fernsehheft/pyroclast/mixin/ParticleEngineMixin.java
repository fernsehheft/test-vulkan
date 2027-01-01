package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.entity.ParticleBatch;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleEngine.class)
abstract class ParticleEngineMixin {
    @Inject(method = {"tick", "clearParticles"}, at = @At("HEAD"))
    private void pyroclast$noticeChange(CallbackInfo ci) {
        ParticleBatch.changed();
    }
}
