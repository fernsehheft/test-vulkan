package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.entity.FastModels;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.entity.ItemRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Writes the sides of items at once. Does nothing if another mod replaces that part of the game. */
@Mixin(ItemRenderer.class)
abstract class ItemRendererMixin {
    @WrapOperation(method = "renderQuadList", require = 0, at = @At(value = "INVOKE",
        target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;FFFFII)V"))
    private static void pyroclast$drawFast(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, float red, float green, float blue, float alpha, int light, int overlay,
            Operation<Void> original) {
        if (!FastModels.draw(quad, pose, consumer, red, green, blue, alpha, light, overlay)) original.call(consumer, pose, quad, red, green, blue, alpha, light, overlay);
    }
}
