package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.core.entity.QuadWriter;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mc1201.entity.QuadMemory;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SingleQuadParticle.class)
abstract class SingleQuadParticleMixin extends Particle {
	private SingleQuadParticleMixin(ClientLevel level, double x, double y, double z) {
		super(level, x, y, z);
	}

	@Shadow
	public abstract float getQuadSize(float partialTick);

	@Shadow
	protected abstract float getU0();

	@Shadow
	protected abstract float getU1();

	@Shadow
	protected abstract float getV0();

	@Shadow
	protected abstract float getV1();

	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void pyroclast$drawFast(VertexConsumer consumer, Camera camera, float partialTick, CallbackInfo ci) {
		if (!Shortcut.FAST_PARTICLES.isEnabled() || !(consumer instanceof QuadMemory memory)) return;
		int light = getLightColor(partialTick);
		long to = memory.pyroclast$reserveQuads(1, DefaultVertexFormat.PARTICLE);
		if (to == 0) return;
		Vec3 eye = camera.getPosition();
		Quaternionf rotation = camera.rotation();
		if (roll != 0) rotation = new Quaternionf(rotation).rotateZ(Mth.lerp(partialTick, oRoll, roll));
		float size = getQuadSize(partialTick);
		QuadWriter.particle(to, (float) (Mth.lerp(partialTick, xo, x) - eye.x), (float) (Mth.lerp(partialTick, yo, y) - eye.y),
			(float) (Mth.lerp(partialTick, zo, z) - eye.z), rotation, -size, size, getU0(), getU1(), getV0(), getV1(),
			QuadWriter.packColor(rCol, gCol, bCol, alpha), light | memory.pyroclast$lightBits());
		ci.cancel();
	}
}
