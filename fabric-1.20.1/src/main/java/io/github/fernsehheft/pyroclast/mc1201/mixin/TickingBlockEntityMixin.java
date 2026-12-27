package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mc1201.entity.BlockWork;
import io.github.fernsehheft.pyroclast.mc1201.entity.DistantMachines;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Looking up the state of every ticking block in its chunk is slow with thousands of them, because it is hardly ever in
 * the cache of the processor. The block entity knows the state too. The server keeps the game's own way.
 */
@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity")
abstract class TickingBlockEntityMixin implements BlockWork {
	@Shadow
	@Final
	private BlockEntity blockEntity;

	/** What is known about its kind, or null as long as that is not clear. Never set on the server. */
	@Unique
	private DistantMachines.Kind pyroclast$kind;
	/** Whether it works like in the original game. */
	@Unique
	private boolean pyroclast$plain;
	@Unique
	private byte pyroclast$missed;
	/** The time of the last step it did or missed. */
	@Unique
	private long pyroclast$last;
	// Kept here, because reading them from the block entity is what takes so long.
	@Unique
	private BlockPos pyroclast$pos;
	@Unique
	private Level pyroclast$level;

	@Shadow
	public abstract void tick();

	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void pyroclast$wait(CallbackInfo ci) {
		if (pyroclast$plain) return;
		if (pyroclast$kind == null) {
			Level level = blockEntity.getLevel();
			if (level == null) return;
			if (!level.isClientSide) {
				pyroclast$plain = true;
				return;
			}
			pyroclast$kind = DistantMachines.kind(blockEntity);
			pyroclast$pos = blockEntity.getBlockPos();
			pyroclast$level = level;
		}
		ci.cancel();
		if (DistantMachines.isWorking()) {
			pyroclast$work(true);
			return;
		}
		DistantMachines.tickedOne();
		long time = pyroclast$level.getGameTime();
		int interval = Shortcut.FAST_MACHINES.isEnabled() ? DistantMachines.interval(pyroclast$kind, pyroclast$pos, time) : 0;
		DistantMachines.decided(pyroclast$kind, interval);
		pyroclast$missed++;
		pyroclast$last = time;
		if (interval <= 1) pyroclast$work(interval == 1);
		else if (DistantMachines.isTurn(pyroclast$pos, time, interval)) DistantMachines.later((TickingBlockEntity) this, pyroclast$level);
	}

	@Override
	public Object pyroclast$worksNow() {
		if (pyroclast$plain) return null;
		DistantMachines.Kind kind = pyroclast$kind;
		BlockPos pos = pyroclast$pos;
		return kind == null || pos == null || DistantMachines.worksNow(kind, pos) ? blockEntity : null;
	}

	@Override
	public Object pyroclast$blockEntity() {
		return blockEntity;
	}

	@Unique
	private void pyroclast$work(boolean watch) {
		int steps = pyroclast$missed;
		pyroclast$missed = 0;
		int before = DistantMachines.effects();
		pyroclast$plain = true;
		try {
			long late = steps == 0 ? 0 : pyroclast$level.getGameTime() - pyroclast$last;
			for (int left = steps - 1; left >= 0; left--) {
				DistantMachines.setLateness(late + left);
				tick();
			}
		} finally {
			DistantMachines.setLateness(0);
			pyroclast$plain = false;
		}
		if (watch) DistantMachines.watched(pyroclast$kind, before);
	}

	@WrapOperation(method = "tick", require = 0, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/chunk/LevelChunk;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState pyroclast$knownState(LevelChunk chunk, BlockPos pos, Operation<BlockState> original) {
		Level level = blockEntity.getLevel();
		// A mod may change the chunk without telling the block entity, so the chunk is still asked once per second.
		if (level == null || !level.isClientSide || !Shortcut.FAST_MACHINES.isEnabled() || (level.getGameTime() + pos.hashCode()) % 20 == 0) {
			return original.call(chunk, pos);
		}
		return blockEntity.getBlockState();
	}
}
