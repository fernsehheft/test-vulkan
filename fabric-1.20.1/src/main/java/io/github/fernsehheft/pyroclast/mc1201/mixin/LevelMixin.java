package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Part;
import io.github.fernsehheft.pyroclast.mc1201.entity.DistantMachines;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
abstract class LevelMixin {
	@Shadow
	@Final
	public boolean isClientSide;
	@Shadow
	@Final
	protected List<TickingBlockEntity> blockEntityTickers;

	@Inject(method = "tickBlockEntities", at = @At("HEAD"))
	private void pyroclast$finishWaiting(CallbackInfo ci) {
		if (!isClientSide) return;
		FrameParts.push(Part.BLOCK_TICKS);
		DistantMachines.work((Level) (Object) this, 1);
		DistantMachines.beginTick(blockEntityTickers, (Level) (Object) this);
	}

	@Inject(method = "tickBlockEntities", at = @At("RETURN"))
	private void pyroclast$ticked(CallbackInfo ci) {
		if (!isClientSide) return;
		DistantMachines.endTick();
		FrameParts.pop();
	}

	@ModifyReturnValue(method = "getGameTime", at = @At("RETURN"))
	private long pyroclast$timeOfStep(long time) {
		return isClientSide ? DistantMachines.timeSeen(time) : time;
	}

	@Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"))
	private void pyroclast$changed(BlockPos pos, BlockState state, int flags, int depth, CallbackInfoReturnable<Boolean> cir) {
		if (isClientSide) DistantMachines.hasEffect();
	}
}
