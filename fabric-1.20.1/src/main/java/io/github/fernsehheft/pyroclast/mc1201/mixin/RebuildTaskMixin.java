package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.TerrainRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The finished mesh of a section becomes the current one, on a worker thread. */
@Mixin(targets = "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher$RenderChunk$RebuildTask")
abstract class RebuildTaskMixin {
	@Inject(method = "method_23619", at = @At(value = "INVOKE",
		target = "Ljava/util/concurrent/atomic/AtomicReference;set(Ljava/lang/Object;)V", shift = At.Shift.AFTER, remap = false))
	private void pyroclast$compiled(CallbackInfoReturnable<?> cir) {
		TerrainRenderer.invalidate();
	}
}
