package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.shaders.BlockIds;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RenderChunkRegion.class)
abstract class RenderChunkRegionMixin {
	/** Most shader packs light the sides of blocks themselves. */
	@Inject(method = "getShade", at = @At("HEAD"), cancellable = true)
	private void pyroclast$leaveShadeToPack(Direction direction, boolean shade, CallbackInfoReturnable<Float> cir) {
		if (BlockIds.isFlatLight()) cir.setReturnValue(1f);
	}
}
