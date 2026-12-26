package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import io.github.fernsehheft.pyroclast.mc1201.gl.VkGl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RenderTarget.class)
abstract class RenderTargetMixin {
	@Shadow
	public int viewWidth;
	@Shadow
	public int viewHeight;
	@Shadow
	protected int colorTextureId;

	/** Presents the image directly instead of first drawing it to a window framebuffer. */
	@Inject(method = "_blitToScreen", at = @At("HEAD"), cancellable = true)
	private void pyroclast$present(int width, int height, boolean disableBlend, CallbackInfo ci) {
		if (disableBlend && VkGl.isDefaultFramebufferBound()) {
			VkGl.setPresentSource(colorTextureId, viewWidth, viewHeight);
			ci.cancel();
		}
	}
}
