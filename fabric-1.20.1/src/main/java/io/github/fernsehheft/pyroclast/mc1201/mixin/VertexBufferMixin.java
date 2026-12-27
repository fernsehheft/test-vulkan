package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import io.github.fernsehheft.pyroclast.mc1201.SectionMeshes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells the chunk section that a buffer belongs to about new contents. */
@Mixin(VertexBuffer.class)
abstract class VertexBufferMixin implements SectionMeshes.Buffer {
	@Unique
	private SectionMeshes pyroclast$owner;

	@Override
	public void pyroclast$belongsTo(SectionMeshes meshes) {
		pyroclast$owner = meshes;
	}

	@Unique
	private int[] pyroclast$sides;

	@Override
	public int[] pyroclast$sides() {
		return pyroclast$sides;
	}

	@Inject(method = "upload", at = @At("RETURN"))
	private void pyroclast$uploaded(BufferBuilder.RenderedBuffer mesh, CallbackInfo ci) {
		pyroclast$sides = ((SectionMeshes.Sided) mesh).pyroclast$sides();
		if (pyroclast$owner != null) pyroclast$owner.changed();
	}

	@Inject(method = "close", at = @At("RETURN"))
	private void pyroclast$closed(CallbackInfo ci) {
		if (pyroclast$owner != null) pyroclast$owner.changed();
	}
}
