package io.github.fernsehheft.pyroclast.mc1201;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import io.github.fernsehheft.pyroclast.mc1201.gl.IndirectBatch;
import java.util.List;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.core.BlockPos;

/** Draws all visible sections of a terrain layer with a handful of indirect draw calls. */
public final class TerrainRenderer {
	private TerrainRenderer() {}

	public static void drawLayer(List<LevelRenderer.RenderChunkInfo> sections, RenderType type, double x, double y, double z) {
		int size = sections.size();
		// The list is sorted front to back, which suits every layer but the translucent one.
		boolean reverse = type == RenderType.translucent();
		boolean started = false;
		for (int i = 0; i < size; i++) {
			ChunkRenderDispatcher.RenderChunk section = sections.get(reverse ? size - 1 - i : i).chunk;
			if (section.getCompiledChunk().isEmpty(type)) continue;
			VertexBuffer mesh = section.getBuffer(type);
			if (mesh.getFormat() == null) continue;
			if (!started) {
				if (!IndirectBatch.begin(mesh.arrayObjectId, size - i)) return;
				started = true;
			}
			RenderSystem.AutoStorageIndexBuffer shared = mesh.sequentialIndices;
			BlockPos origin = section.getOrigin();
			IndirectBatch.add(mesh.vertexBufferId, shared != null ? shared.name : mesh.indexBufferId, mesh.getIndexType().bytes, mesh.indexCount,
				(float) (origin.getX() - x), (float) (origin.getY() - y), (float) (origin.getZ() - z));
		}
		if (started) IndirectBatch.end();
	}
}
