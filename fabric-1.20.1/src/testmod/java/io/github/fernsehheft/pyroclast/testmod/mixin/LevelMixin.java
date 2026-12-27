package io.github.fernsehheft.pyroclast.testmod.mixin;

import io.github.fernsehheft.pyroclast.testmod.TestDriver;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Level.class)
abstract class LevelMixin {
	@Shadow
	@Final
	public boolean isClientSide;
	@Unique
	private long testmod$start;

	@Inject(method = "tickBlockEntities", at = @At("HEAD"))
	private void testmod$start(CallbackInfo ci) {
		if (isClientSide) testmod$start = System.nanoTime();
	}

	@Inject(method = "tickBlockEntities", at = @At("RETURN"))
	private void testmod$end(CallbackInfo ci) {
		if (isClientSide) TestDriver.blocksTicked(System.nanoTime() - testmod$start);
	}
}
