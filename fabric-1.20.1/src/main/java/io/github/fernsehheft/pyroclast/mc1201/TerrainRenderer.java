package io.github.fernsehheft.pyroclast.mc1201;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import io.github.fernsehheft.pyroclast.core.gl.IndirectBatch;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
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
	/** What throws shadows with a shader pack, for the whole surroundings. */
	private static final Map<RenderType, Layer> SHADOW_LAYERS = new IdentityHashMap<>();
	/** The sections to draw instead of the visible ones, or null. */
	private static List<ChunkRenderDispatcher.RenderChunk> shadowSections;

	/** Raised by any thread whenever the visible sections or their meshes change. */
	private static volatile int version;
	/** Raised by any thread whenever a section has to be built again. */
	private static volatile int dirtyVersion;

	private static final ObjectArrayList<LevelRenderer.RenderChunkInfo> WITH_BLOCK_ENTITIES = new ObjectArrayList<>();
	private static int blockEntityVersion = -1;

	private static final ObjectArrayList<LevelRenderer.RenderChunkInfo> DIRTY = new ObjectArrayList<>();
	private static int dirtyViewVersion = -1;
	private static int dirtySeen = -1;

	private static final class Layer {
		final IndirectBatch.MeshList meshes = new IndirectBatch.MeshList();
		int vertexArray;
		int version;
	}

	private TerrainRenderer() {}

	public static synchronized void invalidate() {
		version++;
	}

	/** Until this is called with null, layers consist of these sections. */
	public static void drawInstead(List<ChunkRenderDispatcher.RenderChunk> sections) {
		shadowSections = sections;
		SHADOW_LAYERS.clear();
	}

	public static synchronized void sectionDirty() {
		dirtyVersion++;
	}

	/** The visible sections that have block entities to draw. */
	public static ObjectArrayList<LevelRenderer.RenderChunkInfo> withBlockEntities(ObjectArrayList<LevelRenderer.RenderChunkInfo> sections) {
		int current = version;
		if (blockEntityVersion != current) {
			WITH_BLOCK_ENTITIES.clear();
			for (int i = 0; i < sections.size(); i++) {
				LevelRenderer.RenderChunkInfo section = sections.get(i);
				if (!section.chunk.getCompiledChunk().getRenderableBlockEntities().isEmpty()) WITH_BLOCK_ENTITIES.add(section);
			}
			blockEntityVersion = current;
		}
		return WITH_BLOCK_ENTITIES;
	}

	/** The visible sections that have to be built again. */
	public static ObjectArrayList<LevelRenderer.RenderChunkInfo> dirty(ObjectArrayList<LevelRenderer.RenderChunkInfo> sections) {
		int view = version;
		int current = dirtyVersion;
		// Sections that are still dirty wait for their light, so they have to be looked at again.
		if (!DIRTY.isEmpty() || dirtyViewVersion != view || dirtySeen != current) {
			DIRTY.clear();
			for (int i = 0; i < sections.size(); i++) {
				LevelRenderer.RenderChunkInfo section = sections.get(i);
				if (section.chunk.isDirty()) DIRTY.add(section);
			}
			dirtyViewVersion = view;
			dirtySeen = current;
		}
		return DIRTY;
	}

	public static void drawLayer(List<LevelRenderer.RenderChunkInfo> sections, RenderType type, double x, double y, double z) {
		if (shadowSections != null) {
			Layer layer = SHADOW_LAYERS.computeIfAbsent(type, t -> new Layer());
			for (ChunkRenderDispatcher.RenderChunk section : shadowSections) add(layer, section, type);
			if (layer.meshes.size() > 0) IndirectBatch.draw(layer.vertexArray, layer.meshes, x, y, z);
			return;
		}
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
			add(layer, sections.get(reverse ? size - 1 - i : i).chunk, type);
		}
	}

	private static void add(Layer layer, ChunkRenderDispatcher.RenderChunk section, RenderType type) {
		if (section.getCompiledChunk().isEmpty(type)) return;
		VertexBuffer mesh = section.getBuffer(type);
		if (mesh.getFormat() == null) return;
		layer.vertexArray = mesh.arrayObjectId;
		RenderSystem.AutoStorageIndexBuffer shared = mesh.sequentialIndices;
		BlockPos origin = section.getOrigin();
		layer.meshes.add(mesh.vertexBufferId, shared != null ? shared.name : mesh.indexBufferId, mesh.getIndexType().bytes, mesh.indexCount,
			origin.getX(), origin.getY(), origin.getZ());
	}
}
