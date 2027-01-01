package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.fernsehheft.pyroclast.entity.ParticleBatch;
import java.util.Queue;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.QuadParticleGroup;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.QuadParticleRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(QuadParticleGroup.class)
abstract class QuadParticleGroupMixin {
    @Shadow @Final QuadParticleRenderState particleTypeRenderState;
    @Unique private final ParticleBatch pyroclast$batch = new ParticleBatch();

    @ModifyExpressionValue(method = "extractRenderState",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/particle/QuadParticleGroup;particles:Ljava/util/Queue;"))
    private Queue<SingleQuadParticle> pyroclast$takePlainOnes(Queue<SingleQuadParticle> all, @Local(argsOnly = true) Camera camera,
            @Local(argsOnly = true) float partialTick) {
        Queue<SingleQuadParticle> others = pyroclast$batch.prepare(all, camera, partialTick);
        ((ParticleBatch.Holder) particleTypeRenderState).pyroclast$setBatch(pyroclast$batch.count == 0 ? null : pyroclast$batch);
        return others;
    }
}
