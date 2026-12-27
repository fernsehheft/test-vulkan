package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.core.entity.QuadWriter;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.entity.QuadMemory;
import net.minecraft.client.renderer.state.QuadParticleRenderState;
import net.minecraft.util.ARGB;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(QuadParticleRenderState.class)
abstract class QuadParticleRenderStateMixin {
    @Inject(method = "renderRotatedQuad", at = @At("HEAD"), cancellable = true)
    private void pyroclast$drawFast(VertexConsumer consumer, float x, float y, float z, float rotationX, float rotationY, float rotationZ, float rotationW,
            float size, float u0, float u1, float v0, float v1, int color, int light, CallbackInfo ci) {
        if (!Shortcut.FAST_PARTICLES.isEnabled() || !(consumer instanceof QuadMemory memory)) return;
        long to = memory.pyroclast$reserveQuads(1, DefaultVertexFormat.PARTICLE);
        if (to == 0) return;
        QuadWriter.particle(to, x, y, z, new Quaternionf(rotationX, rotationY, rotationZ, rotationW), size, size, u0, u1, v0, v1,
                ARGB.toABGR(color), light | memory.pyroclast$lightBits());
        ci.cancel();
    }
}
