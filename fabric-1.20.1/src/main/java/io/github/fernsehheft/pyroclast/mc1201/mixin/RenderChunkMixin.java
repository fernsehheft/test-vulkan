package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.TerrainRenderer;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A section moved to another place and has no mesh for now, or has to be built again. */
@Mixin(ChunkRenderDispatcher.RenderChunk.class)
abstract class RenderChunkMixin {
	@Inject(method = "reset", at = @At("TAIL"))
	private void pyroclast$sectionReset(CallbackInfo ci) {
		TerrainRenderer.invalidate();
	}

	@Inject(method = "setDirty", at = @At("TAIL"))
	private void pyroclast$sectionDirty(CallbackInfo ci) {
		TerrainRenderer.sectionDirty();
	}
}
