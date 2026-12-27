package io.github.fernsehheft.pyroclast.mc1201.mixin;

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

	@Inject(method = {"upload", "close"}, at = @At("RETURN"))
	private void pyroclast$changed(CallbackInfo ci) {
		if (pyroclast$owner != null) pyroclast$owner.changed();
	}
}
