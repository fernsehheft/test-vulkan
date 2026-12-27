package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.VertexBuffer;
import io.github.fernsehheft.pyroclast.mc1201.SectionMeshes;
import io.github.fernsehheft.pyroclast.mc1201.SectionSet;
import io.github.fernsehheft.pyroclast.mc1201.TerrainRenderer;
import java.util.Map;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChunkRenderDispatcher.RenderChunk.class)
abstract class RenderChunkMixin implements SectionMeshes.Owner {
	@Shadow
	@Final
	private Map<RenderType, VertexBuffer> buffers;

	/** Created when first asked for, which the constructor already does. */
	@Unique
	private SectionMeshes pyroclast$meshes;

	@Override
	public SectionMeshes pyroclast$meshes() {
		if (pyroclast$meshes == null) pyroclast$meshes = new SectionMeshes();
		return pyroclast$meshes;
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void pyroclast$connect(CallbackInfo ci) {
		for (VertexBuffer buffer : buffers.values()) ((SectionMeshes.Buffer) buffer).pyroclast$belongsTo(pyroclast$meshes());
	}

	/** The section moved to another place and has no mesh for now. */
	@Inject(method = "reset", at = @At("TAIL"))
	private void pyroclast$sectionReset(CallbackInfo ci) {
		pyroclast$meshes().changed();
		TerrainRenderer.meshChanged();
	}

	/** This gives it the new place, after the reset. */
	@Inject(method = "setOrigin", at = @At("RETURN"))
	private void pyroclast$moved(CallbackInfo ci) {
		pyroclast$meshes().changed();
		SectionSet.sectionMoved();
	}

	@Inject(method = "setDirty", at = @At("TAIL"))
	private void pyroclast$sectionDirty(CallbackInfo ci) {
		TerrainRenderer.sectionDirty();
	}
}
