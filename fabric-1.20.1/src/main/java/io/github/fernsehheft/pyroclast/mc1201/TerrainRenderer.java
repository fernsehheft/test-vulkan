package io.github.fernsehheft.pyroclast.mc1201;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import io.github.fernsehheft.pyroclast.mc1201.gl.IndirectBatch;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.core.BlockPos;

/**
 * Draws all visible sections of a terrain layer with a handful of indirect draw
 * calls. Which meshes a layer consists of is kept from frame to frame until the
 * view or a mesh changes, because looking it up means visiting objects all over
 * the heap for every section and layer.
 */
public final class TerrainRenderer {
	private static final Map<RenderType, Layer> LAYERS = new IdentityHashMap<>();

	/** Raised by any thread whenever the visible sections or their meshes change. */
	private static volatile int version;

	private static final class Layer {
		final IndirectBatch.MeshList meshes = new IndirectBatch.MeshList();
		int vertexArray;
		int version;
	}

	private TerrainRenderer() {}

	public static synchronized void invalidate() {
		version++;
	}

	public static void drawLayer(List<LevelRenderer.RenderChunkInfo> sections, RenderType type, double x, double y, double z) {
		Layer layer = LAYERS.get(type);
		// Read before collecting: a change during that causes another rebuild next frame.
		int current = version;
		if (layer == null || layer.version != current) {
			if (layer == null) LAYERS.put(type, layer = new Layer());
			collect(layer, sections, type);
			layer.version = current;
		}
		if (layer.meshes.size() > 0) IndirectBatch.draw(layer.vertexArray, layer.meshes, x, y, z);
	}

	private static void collect(Layer layer, List<LevelRenderer.RenderChunkInfo> sections, RenderType type) {
		layer.meshes.clear();
		int size = sections.size();
		// The list is sorted front to back, which suits every layer but the translucent one.
		boolean reverse = type == RenderType.translucent();
		for (int i = 0; i < size; i++) {
			ChunkRenderDispatcher.RenderChunk section = sections.get(reverse ? size - 1 - i : i).chunk;
			if (section.getCompiledChunk().isEmpty(type)) continue;
			VertexBuffer mesh = section.getBuffer(type);
			if (mesh.getFormat() == null) continue;
			layer.vertexArray = mesh.arrayObjectId;
			RenderSystem.AutoStorageIndexBuffer shared = mesh.sequentialIndices;
			BlockPos origin = section.getOrigin();
			layer.meshes.add(mesh.vertexBufferId, shared != null ? shared.name : mesh.indexBufferId, mesh.getIndexType().bytes, mesh.indexCount,
				origin.getX(), origin.getY(), origin.getZ());
		}
	}
}
