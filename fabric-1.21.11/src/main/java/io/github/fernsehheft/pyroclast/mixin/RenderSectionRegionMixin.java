package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.shaders.BlockIds;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RenderSectionRegion.class)
abstract class RenderSectionRegionMixin {
    /** Most shader packs light the sides of blocks themselves. */
    @Inject(method = "getShade", at = @At("HEAD"), cancellable = true)
    private void pyroclast$leaveShadeToPack(Direction direction, boolean shade, CallbackInfoReturnable<Float> cir) {
        if (BlockIds.isFlatLight()) cir.setReturnValue(1f);
    }
}
