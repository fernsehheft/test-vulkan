package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.fernsehheft.pyroclast.mc1201.SectionMeshes;
import io.github.fernsehheft.pyroclast.mc1201.TerrainRenderer;
import io.github.fernsehheft.pyroclast.mc1201.entity.FastSorting;
import io.github.fernsehheft.pyroclast.mc1201.shaders.BlockIdConsumer;
import io.github.fernsehheft.pyroclast.mc1201.shaders.BlockIds;
import java.util.Map;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The finished mesh of a section becomes the current one, on a worker thread. */
@Mixin(targets = "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher$RenderChunk$RebuildTask")
abstract class RebuildTaskMixin {
	@WrapOperation(method = "compile", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/BlockRenderDispatcher;renderLiquid(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/BlockAndTintGetter;Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)V"))
	private void pyroclast$markLiquid(BlockRenderDispatcher renderer, BlockPos pos, BlockAndTintGetter level, VertexConsumer buffer, BlockState state,
			FluidState fluid, Operation<Void> original) {
		// Water in a block such as seagrass still counts as water.
		if (buffer instanceof BlockIdConsumer ids) ids.pyroclast$setLightBits(BlockIds.lightBits(fluid.createLegacyBlock()));
		original.call(renderer, pos, level, buffer, state, fluid);
		pyroclast$unmark(buffer);
	}

	@WrapOperation(method = "compile", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/BlockRenderDispatcher;renderBatched(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/BlockAndTintGetter;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;ZLnet/minecraft/util/RandomSource;)V"))
	private void pyroclast$markBlock(BlockRenderDispatcher renderer, BlockState state, BlockPos pos, BlockAndTintGetter level, PoseStack pose,
			VertexConsumer buffer, boolean cull, RandomSource random, Operation<Void> original) {
		if (buffer instanceof BlockIdConsumer ids) ids.pyroclast$setLightBits(BlockIds.lightBits(state));
		original.call(renderer, state, pos, level, pose, buffer, cull, random);
		pyroclast$unmark(buffer);
	}

	/** The buffers are used for other things too. */
	@Unique
	private static void pyroclast$unmark(VertexConsumer buffer) {
		if (buffer instanceof BlockIdConsumer ids) ids.pyroclast$setLightBits(0);
	}

	@WrapOperation(method = "compile", require = 0, at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", remap = false))
	private Object pyroclast$sortSides(Map<?, ?> meshes, Object type, Object mesh, Operation<Object> original) {
		if (type instanceof RenderType layer && mesh instanceof BufferBuilder.RenderedBuffer buffer) SectionMeshes.sortSides(layer, buffer);
		return original.call(meshes, type, mesh);
	}

	@WrapOperation(method = "compile", require = 0, at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexSorting;byDistance(FFF)Lcom/mojang/blaze3d/vertex/VertexSorting;"))
	private VertexSorting pyroclast$sortFaster(float x, float y, float z, Operation<VertexSorting> original) {
		VertexSorting fast = FastSorting.from(x, y, z);
		return fast != null ? fast : original.call(x, y, z);
	}

	/** The section that this task belongs to. */
	@Shadow(remap = false)
	@Final
	ChunkRenderDispatcher.RenderChunk field_20839;

	@Inject(method = "method_23619", at = @At(value = "INVOKE",
		target = "Ljava/util/concurrent/atomic/AtomicReference;set(Ljava/lang/Object;)V", shift = At.Shift.AFTER, remap = false))
	private void pyroclast$compiled(CallbackInfoReturnable<?> cir) {
		((SectionMeshes.Owner) field_20839).pyroclast$meshes().changed();
		TerrainRenderer.meshChanged();
	}
}
