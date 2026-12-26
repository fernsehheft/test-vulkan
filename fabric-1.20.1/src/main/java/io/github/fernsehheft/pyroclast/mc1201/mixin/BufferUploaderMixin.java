package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.VertexBuffer;
import io.github.fernsehheft.pyroclast.mc1201.gl.VkGl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(BufferUploader.class)
abstract class BufferUploaderMixin {
	/** These vertices are drawn once, right after this, so they need no lasting memory. */
	@Redirect(method = "upload", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;upload(Lcom/mojang/blaze3d/vertex/BufferBuilder$RenderedBuffer;)V"))
	private static void pyroclast$streamVertices(VertexBuffer buffer, BufferBuilder.RenderedBuffer data) {
		VkGl.setImmediateUpload(true);
		try {
			buffer.upload(data);
		} finally {
			VkGl.setImmediateUpload(false);
		}
	}
}
