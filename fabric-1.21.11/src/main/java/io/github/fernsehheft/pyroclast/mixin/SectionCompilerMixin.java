package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.fernsehheft.pyroclast.backend.LeafMap;
import io.github.fernsehheft.pyroclast.backend.SectionDraws;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import io.github.fernsehheft.pyroclast.shaders.BlockIdConsumer;
import io.github.fernsehheft.pyroclast.shaders.BlockIds;
import java.util.List;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SectionCompiler.class)
abstract class SectionCompilerMixin {
    @Inject(method = "compile", at = @At("RETURN"))
    private void pyroclast$groupSides(SectionPos section, RenderSectionRegion region, VertexSorting sorting, SectionBufferBuilderPack buffers,
            CallbackInfoReturnable<SectionCompiler.Results> cir) {
        if (EngineOptions.skipHiddenSides) {
            LeafMap leaves = new LeafMap(region, section);
            cir.getReturnValue().renderedLayers.forEach((layer, mesh) -> SectionDraws.groupSides(layer, mesh, leaves));
        }
        cir.getReturnValue().renderedLayers.values().forEach(SectionDraws::pack);
    }

    @WrapOperation(method = "compile", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/BlockRenderDispatcher;renderLiquid(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/BlockAndTintGetter;Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)V"))
    private void pyroclast$markLiquid(BlockRenderDispatcher renderer, BlockPos pos, BlockAndTintGetter level, VertexConsumer buffer, BlockState state,
            FluidState fluid, Operation<Void> original) {
        // Water in a block such as seagrass still counts as water.
        if (buffer instanceof BlockIdConsumer ids) ids.pyroclast$setLightBits(BlockIds.lightBits(fluid.createLegacyBlock()));
        original.call(renderer, pos, level, buffer, state, fluid);
    }

    @WrapOperation(method = "compile", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/BlockRenderDispatcher;renderBatched(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/BlockAndTintGetter;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;ZLjava/util/List;)V"))
    private void pyroclast$markBlock(BlockRenderDispatcher renderer, BlockState state, BlockPos pos, BlockAndTintGetter level, PoseStack pose,
            VertexConsumer buffer, boolean cull, List<BlockModelPart> parts, Operation<Void> original) {
        if (buffer instanceof BlockIdConsumer ids) ids.pyroclast$setLightBits(BlockIds.lightBits(state));
        original.call(renderer, state, pos, level, pose, buffer, cull, parts);
    }
}
