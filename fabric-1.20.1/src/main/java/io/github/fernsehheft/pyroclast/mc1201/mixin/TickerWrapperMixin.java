package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.entity.BlockWork;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$RebindableTickingBlockEntityWrapper")
abstract class TickerWrapperMixin implements BlockWork {
	@Shadow
	private TickingBlockEntity ticker;

	@Override
	public Object pyroclast$worksNow() {
		return ticker instanceof BlockWork work ? work.pyroclast$worksNow() : null;
	}

	@Override
	public Object pyroclast$blockEntity() {
		return ticker instanceof BlockWork work ? work.pyroclast$blockEntity() : null;
	}
}
