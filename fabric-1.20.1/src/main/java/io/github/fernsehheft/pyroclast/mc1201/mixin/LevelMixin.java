package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Part;
import io.github.fernsehheft.pyroclast.mc1201.entity.DistantMachines;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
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
		if (!pyroclast$isShown()) return;
		FrameParts.push(Part.BLOCK_TICKS);
		DistantMachines.work((Level) (Object) this, 1);
		DistantMachines.beginTick((Level) (Object) this);
	}

	/** Leaves out the blocks that wait. Without this, each of them would find out for itself. */
	@WrapOperation(method = "tickBlockEntities", require = 0, at = @At(value = "INVOKE", target = "Ljava/util/List;iterator()Ljava/util/Iterator;"))
	private Iterator<TickingBlockEntity> pyroclast$onlyWorking(List<TickingBlockEntity> blocks, Operation<Iterator<TickingBlockEntity>> original) {
		Iterator<TickingBlockEntity> working = pyroclast$isShown() && blocks == blockEntityTickers ? DistantMachines.working(blocks) : null;
		return working == null ? original.call(blocks) : working;
	}

	@Inject(method = "tickBlockEntities", at = @At("RETURN"))
	private void pyroclast$ticked(CallbackInfo ci) {
		if (!pyroclast$isShown()) return;
		DistantMachines.endTick(blockEntityTickers.size());
		FrameParts.pop();
	}

	/** Some mods have small worlds of their own on the client. */
	@Unique
	private boolean pyroclast$isShown() {
		return isClientSide && (Object) this == Minecraft.getInstance().level;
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
