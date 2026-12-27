package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.fernsehheft.pyroclast.mc1201.entity.FastSorting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Water and glass of a section are sorted again when the player moves. */
@Mixin(targets = "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher$RenderChunk$ResortTransparencyTask")
abstract class ResortTaskMixin {
	@WrapOperation(method = "doTask", require = 0, at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexSorting;byDistance(FFF)Lcom/mojang/blaze3d/vertex/VertexSorting;"))
	private VertexSorting pyroclast$sortFaster(float x, float y, float z, Operation<VertexSorting> original) {
		VertexSorting fast = FastSorting.from(x, y, z);
		return fast != null ? fast : original.call(x, y, z);
	}
}
