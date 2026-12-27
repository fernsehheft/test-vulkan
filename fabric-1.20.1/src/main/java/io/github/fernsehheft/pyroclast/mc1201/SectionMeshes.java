package io.github.fernsehheft.pyroclast.mc1201;

import com.mojang.blaze3d.vertex.VertexBuffer;
import io.github.fernsehheft.pyroclast.core.gl.IndirectBatch;
import java.util.List;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.core.BlockPos;

/**
 * What a chunk section draws, kept in one place. The game spreads it over a set, a map and a buffer for each layer,
 * which is too slow to visit for every section whenever the camera turns.
 */
public final class SectionMeshes {
	/** Implemented by the sections of the game. */
	public interface Owner {
		SectionMeshes pyroclast$meshes();
	}

	/** Implemented by the vertex buffers of the game. */
	public interface Buffer {
		void pyroclast$belongsTo(SectionMeshes meshes);
	}

	/** Set by any thread when the section has changed. */
	private volatile boolean stale = true;
	private IndirectBatch.Mesh[] layers = {};
	private boolean blockEntities;
	int vertexArray;

	public void changed() {
		stale = true;
	}

	static SectionMeshes of(ChunkRenderDispatcher.RenderChunk section) {
		SectionMeshes meshes = ((Owner) section).pyroclast$meshes();
		if (meshes.stale) meshes.read(section);
		return meshes;
	}

	SectionMeshes refresh(LevelRenderer.RenderChunkInfo section) {
		if (stale) read(section.chunk);
		return this;
	}

	/** Null if the section has nothing in this layer. */
	IndirectBatch.Mesh layer(int index) {
		return layers[index];
	}

	boolean hasBlockEntities() {
		return blockEntities;
	}

	private void read(ChunkRenderDispatcher.RenderChunk section) {
		// First, so that a change from now on is not missed.
		stale = false;
		List<RenderType> types = RenderType.chunkBufferLayers();
		if (layers.length != types.size()) layers = new IndirectBatch.Mesh[types.size()];
		ChunkRenderDispatcher.CompiledChunk compiled = section.getCompiledChunk();
		blockEntities = !compiled.getRenderableBlockEntities().isEmpty();
		BlockPos origin = section.getOrigin();
		for (int i = 0; i < layers.length; i++) {
			layers[i] = null;
			if (compiled.isEmpty(types.get(i))) continue;
			VertexBuffer mesh = section.getBuffer(types.get(i));
			if (mesh.getFormat() == null) continue;
			vertexArray = mesh.arrayObjectId;
			boolean shared = mesh.sequentialIndices != null;
			layers[i] = IndirectBatch.Mesh.of(mesh.vertexBufferId, shared ? 0 : mesh.indexBufferId, shared ? 0 : mesh.getIndexType().bytes, mesh.indexCount,
				origin.getX(), origin.getY(), origin.getZ());
		}
	}
}
