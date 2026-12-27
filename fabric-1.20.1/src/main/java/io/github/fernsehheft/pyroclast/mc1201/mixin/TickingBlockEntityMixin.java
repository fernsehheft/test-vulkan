package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Looking up the state of every ticking block in its chunk is slow with thousands of them, because it is hardly ever in
 * the cache of the processor. The block entity knows the state too. The server keeps the game's own way.
 */
@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity")
abstract class TickingBlockEntityMixin {
	@Shadow
	@Final
	private BlockEntity blockEntity;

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
