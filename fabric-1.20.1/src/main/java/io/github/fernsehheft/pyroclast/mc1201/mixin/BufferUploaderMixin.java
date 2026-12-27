package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.VertexBuffer;
import io.github.fernsehheft.pyroclast.core.gl.VkGl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BufferUploader.class)
abstract class BufferUploaderMixin {
	/** These vertices are drawn once, right after this, so they need no lasting memory. */
	@WrapOperation(method = "upload", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;upload(Lcom/mojang/blaze3d/vertex/BufferBuilder$RenderedBuffer;)V"))
	private static void pyroclast$streamVertices(VertexBuffer buffer, BufferBuilder.RenderedBuffer data, Operation<Void> original) {
		VkGl.setImmediateUpload(true);
		try {
			original.call(buffer, data);
		} finally {
			VkGl.setImmediateUpload(false);
		}
	}
}
