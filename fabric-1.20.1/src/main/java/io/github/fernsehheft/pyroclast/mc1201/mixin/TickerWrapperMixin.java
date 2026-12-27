package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.entity.BlockWork;
import io.github.fernsehheft.pyroclast.mc1201.entity.DistantMachines;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$RebindableTickingBlockEntityWrapper")
abstract class TickerWrapperMixin implements BlockWork {
	@Shadow
	private TickingBlockEntity ticker;

	@Override
	public Object pyroclast$blockEntity() {
		return ticker instanceof BlockWork work ? work.pyroclast$blockEntity() : null;
	}

	@Override
	public DistantMachines.Kind pyroclast$kind() {
		return ticker instanceof BlockWork work ? work.pyroclast$kind() : null;
	}

	@Override
	public BlockPos pyroclast$pos() {
		return ticker instanceof BlockWork work ? work.pyroclast$pos() : null;
	}
}
