package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.fernsehheft.pyroclast.backend.LeafMap;
import io.github.fernsehheft.pyroclast.backend.SectionDraws;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import io.github.fernsehheft.pyroclast.entity.QuadMemory;
import io.github.fernsehheft.pyroclast.shaders.BlockIdConsumer;
import io.github.fernsehheft.pyroclast.shaders.BlockIdMarker;
import io.github.fernsehheft.pyroclast.shaders.BlockIds;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SectionCompiler.class)
abstract class SectionCompilerMixin {
    /** For the section that the thread builds, or null without a shader pack. */
    @Unique private static final ThreadLocal<BlockIdMarker> PYROCLAST$MARKER = new ThreadLocal<>();

    @Inject(method = "compile", at = @At("RETURN"))
    private void pyroclast$groupSides(SectionPos section, RenderSectionRegion region, VertexSorting sorting, SectionBufferBuilderPack buffers,
            CallbackInfoReturnable<SectionCompiler.Results> cir) {
        if (EngineOptions.skipHiddenSides) {
            LeafMap leaves = new LeafMap(region, section);
            cir.getReturnValue().renderedLayers.forEach((layer, mesh) -> SectionDraws.groupSides(layer, mesh, leaves));
        }
        cir.getReturnValue().renderedLayers.values().forEach(SectionDraws::pack);
    }

    // Fabric's renderer draws the blocks itself, so the number is set for every block and every layer, whoever draws next.

    @Inject(method = "compile", at = @At("HEAD"))
    private void pyroclast$startMarking(SectionPos section, RenderSectionRegion region, VertexSorting sorting, SectionBufferBuilderPack buffers,
            CallbackInfoReturnable<SectionCompiler.Results> cir) {
        PYROCLAST$MARKER.set(BlockIds.isActive() ? new BlockIdMarker() : null);
    }

    @ModifyExpressionValue(method = "compile", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/RenderSectionRegion;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState pyroclast$markBlock(BlockState state) {
        BlockIdMarker marker = PYROCLAST$MARKER.get();
        if (marker != null) marker.block(BlockIds.lightBits(state));
        return state;
    }

    @ModifyReturnValue(method = "getOrBeginLayer", at = @At("RETURN"))
    private BufferBuilder pyroclast$markLayer(BufferBuilder buffer) {
        BlockIdMarker marker = PYROCLAST$MARKER.get();
        if (marker != null) marker.layer((BlockIdConsumer) buffer);
        return buffer;
    }

    @WrapOperation(method = "compile", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/BlockRenderDispatcher;renderLiquid(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/BlockAndTintGetter;Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)V"))
    private void pyroclast$markLiquid(BlockRenderDispatcher renderer, BlockPos pos, BlockAndTintGetter level, VertexConsumer buffer, BlockState state,
            FluidState fluid, Operation<Void> original) {
        // Water in a block such as seagrass still counts as water.
        if (!(buffer instanceof BlockIdConsumer ids)) {
            original.call(renderer, pos, level, buffer, state, fluid);
            return;
        }
        int block = ((QuadMemory) buffer).pyroclast$lightBits();
        ids.pyroclast$setLightBits(BlockIds.lightBits(fluid.createLegacyBlock()));
        original.call(renderer, pos, level, buffer, state, fluid);
        ids.pyroclast$setLightBits(block);
    }
}
