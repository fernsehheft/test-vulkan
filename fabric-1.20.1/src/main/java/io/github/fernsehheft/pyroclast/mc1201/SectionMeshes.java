package io.github.fernsehheft.pyroclast.mc1201;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.fernsehheft.pyroclast.core.BlockSides;
import io.github.fernsehheft.pyroclast.core.gl.IndirectBatch;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import java.util.List;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.core.BlockPos;
import org.lwjgl.system.MemoryUtil;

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

		/** Of the current contents, null if they are not sorted. */
		int[] pyroclast$sides();
	}

	/** Implemented by the finished meshes of the game before they are uploaded. */
	public interface Sided {
		/** Where each group of quads starts, see {@link BlockSides}. */
		void pyroclast$setSides(int[] sides);

		int[] pyroclast$sides();
	}

	/** Set by any thread when the section has changed. */
	private volatile boolean stale = true;
	private IndirectBatch.Mesh[] layers = {};
	/** For each layer, null if its quads are not sorted by {@link BlockSides}. */
	private int[][] sides = {};
	private int stride;
	private int x;
	private int y;
	private int z;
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

	/**
	 * Adds what the section draws to the list of each layer. Returns whether that is anything.
	 *
	 * @param viewer decides which sides of blocks are left out
	 */
	boolean addTo(IndirectBatch.MeshList[] lists, BlockSides.Viewer viewer) {
		boolean any = false;
		int groups = 0;
		for (int i = 0; i < lists.length; i++) {
			IndirectBatch.Mesh mesh = layers[i];
			if (mesh == null) continue;
			any = true;
			if (sides[i] == null) {
				lists[i].add(mesh);
				continue;
			}
			if (groups == 0) groups = viewer.visible(x, y, z);
			lists[i].add(mesh, sides[i], stride, groups);
		}
		return any;
	}

	/**
	 * Sorts the quads of a new mesh by the side they face, if their order does not matter. Runs on worker threads.
	 */
	public static void sortSides(RenderType type, BufferBuilder.RenderedBuffer mesh) {
		if (!EngineOptions.skipHiddenSides || type != RenderType.solid() && type != RenderType.cutout() && type != RenderType.cutoutMipped()) return;
		BufferBuilder.DrawState state = mesh.drawState();
		if (state.mode() != VertexFormat.Mode.QUADS || !state.sequentialIndex() || state.indexOnly() || state.format() != DefaultVertexFormat.BLOCK) return;
		((Sided) mesh).pyroclast$setSides(BlockSides.sort(MemoryUtil.memAddress(mesh.vertexBuffer()), state.vertexCount() / 4, state.format().getVertexSize()));
	}

	boolean hasBlockEntities() {
		return blockEntities;
	}

	private void read(ChunkRenderDispatcher.RenderChunk section) {
		// First, so that a change from now on is not missed.
		stale = false;
		List<RenderType> types = RenderType.chunkBufferLayers();
		if (layers.length != types.size()) {
			layers = new IndirectBatch.Mesh[types.size()];
			sides = new int[types.size()][];
		}
		ChunkRenderDispatcher.CompiledChunk compiled = section.getCompiledChunk();
		blockEntities = !compiled.getRenderableBlockEntities().isEmpty();
		BlockPos origin = section.getOrigin();
		x = origin.getX() >> 4;
		y = origin.getY() >> 4;
		z = origin.getZ() >> 4;
		for (int i = 0; i < layers.length; i++) {
			layers[i] = null;
			if (compiled.isEmpty(types.get(i))) continue;
			VertexBuffer mesh = section.getBuffer(types.get(i));
			if (mesh.getFormat() == null) continue;
			vertexArray = mesh.arrayObjectId;
			stride = mesh.getFormat().getVertexSize();
			boolean shared = mesh.sequentialIndices != null;
			layers[i] = IndirectBatch.Mesh.of(mesh.vertexBufferId, shared ? 0 : mesh.indexBufferId, shared ? 0 : mesh.getIndexType().bytes, mesh.indexCount,
				origin.getX(), origin.getY(), origin.getZ());
			sides[i] = shared ? ((Buffer) mesh).pyroclast$sides() : null;
		}
	}
}
