package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.entity.DistantMachines;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells {@link DistantMachines} when something is moved. */
@Mixin(Entity.class)
abstract class EntityMixin {
	@Shadow
	private Level level;

	@Inject(method = "setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"))
	private void pyroclast$pushed(Vec3 speed, CallbackInfo ci) {
		pyroclast$moved();
	}

	@Inject(method = "setPosRaw", at = @At("HEAD"))
	private void pyroclast$placed(double x, double y, double z, CallbackInfo ci) {
		pyroclast$moved();
	}

	@Unique
	private void pyroclast$moved() {
		if (level != null && level.isClientSide) DistantMachines.hasEffect();
	}
}
