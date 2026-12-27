package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.TerrainRenderer;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Meshes are replaced here, one queued upload at a time. */
@Mixin(ChunkRenderDispatcher.class)
abstract class ChunkRenderDispatcherMixin {
	@Inject(method = "uploadAllPendingUploads", at = @At(value = "INVOKE", target = "Ljava/lang/Runnable;run()V", shift = At.Shift.AFTER))
	private void pyroclast$meshChanged(CallbackInfo ci) {
		TerrainRenderer.meshChanged();
	}
}
