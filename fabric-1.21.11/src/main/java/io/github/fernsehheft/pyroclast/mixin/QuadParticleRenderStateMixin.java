package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.core.entity.QuadWriter;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.backend.ParticleRenderer;
import io.github.fernsehheft.pyroclast.entity.ParticleBatch;
import io.github.fernsehheft.pyroclast.entity.QuadMemory;
import java.util.Map;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.ParticleFeatureRenderer;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.client.renderer.state.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ARGB;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(QuadParticleRenderState.class)
abstract class QuadParticleRenderStateMixin implements ParticleBatch.Holder {
    @Shadow private int particleCount;
    @Unique private @Nullable ParticleBatch pyroclast$batch;
    @Unique private ParticleRenderer.@Nullable Frame pyroclast$frame;

    @Override
    public void pyroclast$setBatch(@Nullable ParticleBatch batch) {
        pyroclast$batch = batch;
    }

    @Inject(method = "clear", at = @At("HEAD"))
    private void pyroclast$clearBatch(CallbackInfo ci) {
        pyroclast$batch = null;
        pyroclast$frame = null;
    }

    @Inject(method = "submit", at = @At("HEAD"))
    private void pyroclast$submitBatch(SubmitNodeCollector collector, CameraRenderState camera, CallbackInfo ci) {
        // The game leaves out groups without particles of its own.
        if (particleCount == 0 && pyroclast$batch != null) collector.submitParticleGroup((QuadParticleRenderState) (Object) this);
    }

    @ModifyReturnValue(method = "prepare", at = @At("RETURN"))
    private QuadParticleRenderState.@Nullable PreparedBuffers pyroclast$prepareBatch(QuadParticleRenderState.@Nullable PreparedBuffers prepared) {
        if (pyroclast$batch == null) return prepared;
        pyroclast$frame = ParticleRenderer.prepare(pyroclast$batch);
        return prepared != null ? prepared : new QuadParticleRenderState.PreparedBuffers(0, pyroclast$frame.transforms(), Map.of());
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void pyroclast$drawBatch(QuadParticleRenderState.PreparedBuffers prepared, ParticleFeatureRenderer.ParticleBufferCache cache, RenderPass pass,
            TextureManager textures, boolean translucent, CallbackInfo ci) {
        if (pyroclast$batch != null && pyroclast$frame != null) ParticleRenderer.draw(pyroclast$batch, pyroclast$frame, pass, textures, translucent);
        if (prepared.indexCount() == 0) ci.cancel();
    }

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
