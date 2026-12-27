package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.fernsehheft.pyroclast.mc1201.entity.EntityGroups;
import io.github.fernsehheft.pyroclast.mc1201.entity.KnownRenderers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BlockEntityRenderDispatcher.class)
abstract class BlockEntityRenderDispatcherMixin {
	@WrapOperation(method = "setupAndRender", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;render(Lnet/minecraft/world/level/block/entity/BlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V"))
	private static void pyroclast$group(BlockEntityRenderer<?> renderer, BlockEntity entity, float partialTick, PoseStack pose, MultiBufferSource buffers, int light,
			int overlay, Operation<Void> original) {
		EntityGroups groups = EntityGroups.ofWorld();
		if (groups == null) {
			original.call(renderer, entity, partialTick, pose, buffers, light, overlay);
			return;
		}
		boolean known = KnownRenderers.isKnown(renderer);
		groups.beginEntity(known);
		try {
			original.call(renderer, entity, partialTick, pose, buffers, light, overlay);
		} finally {
			groups.endEntity(known);
		}
	}
}
