package io.github.fernsehheft.pyroclast.mc1201;

import com.mojang.blaze3d.systems.RenderSystem;
import io.github.fernsehheft.pyroclast.core.BlockSides;
import io.github.fernsehheft.pyroclast.core.gl.IndirectBatch;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;

/**
 * Draws all visible sections of a terrain layer with a handful of indirect draw
 * calls. Which meshes a layer consists of is kept from frame to frame until the
 * view or a mesh changes, because looking it up means visiting objects all over
 * the heap for every section and layer.
 */
public final class TerrainRenderer {
	private static final Layers VISIBLE = new Layers();
	/** What throws shadows with a shader pack, for the whole surroundings. */
	private static final Layers SHADOW = new Layers();
	/** {@link #SHADOW} while the shadow map is drawn, otherwise null. */
	private static Layers shadow;

	/** Raised by any thread whenever the visible sections or their meshes change. */
	private static volatile int version;
	/** Raised by any thread whenever a section has to be built again. */
	private static volatile int dirtyVersion;
	/** The same for meshes only. */
	private static volatile int meshVersion;

	private static final ObjectArrayList<LevelRenderer.RenderChunkInfo> DIRTY = new ObjectArrayList<>();
	private static int dirtyViewVersion = -1;
	private static int dirtySeen = -1;

	/** The meshes of some sections, by layer. */
	private static final class Layers {
		private IndirectBatch.MeshList[] meshes = {};
		/** Of any section, since all have the same vertex format. */
		private int vertexArray;
		private int version = -1;
		/** Shows everything until it is moved, which only happens for what the camera sees. */
		private final BlockSides.Viewer viewer = new BlockSides.Viewer();

		void clear() {
			List<RenderType> types = RenderType.chunkBufferLayers();
			if (meshes.length != types.size()) {
				meshes = new IndirectBatch.MeshList[types.size()];
				// Only what is translucent has to be drawn in the order of its distance.
				for (int i = 0; i < meshes.length; i++) meshes[i] = new IndirectBatch.MeshList(types.get(i) == RenderType.translucent());
			}
			for (IndirectBatch.MeshList list : meshes) list.clear();
		}

		void add(SectionMeshes section) {
			if (section.addTo(meshes, viewer)) vertexArray = section.vertexArray;
		}

		void draw(RenderType type, double x, double y, double z) {
			int index = RenderType.chunkBufferLayers().indexOf(type);
			if (index < 0 || index >= meshes.length || meshes[index].size() == 0) return;
			RenderSystem.AutoStorageIndexBuffer shared = RenderSystem.getSequentialBuffer(type.mode());
			IndirectBatch.draw(vertexArray, meshes[index], shared.name, shared.type().bytes, x, y, z);
		}
	}

	private static final ObjectArrayList<LevelRenderer.RenderChunkInfo> WITH_BLOCK_ENTITIES = new ObjectArrayList<>();

	private TerrainRenderer() {}

	public static synchronized void invalidate() {
		version++;
	}

	/** A section has another mesh or moved. */
	public static synchronized void meshChanged() {
		meshVersion++;
		version++;
	}

	public static int meshVersion() {
		return meshVersion;
	}

	/**
	 * Until this is called with null, layers consist of these sections.
	 *
	 * @param changed whether the sections or their meshes differ from the last time
	 */
	public static void drawInstead(List<ChunkRenderDispatcher.RenderChunk> sections, boolean changed) {
		shadow = sections == null ? null : SHADOW;
		if (!changed) return;
		SHADOW.clear();
		for (ChunkRenderDispatcher.RenderChunk section : sections) SHADOW.add(SectionMeshes.of(section));
	}

	public static synchronized void sectionDirty() {
		dirtyVersion++;
	}

	/** The visible sections that have block entities to draw. */
	public static ObjectArrayList<LevelRenderer.RenderChunkInfo> withBlockEntities(ObjectArrayList<LevelRenderer.RenderChunkInfo> sections) {
		refresh(sections);
		return WITH_BLOCK_ENTITIES;
	}

	/** Goes through the visible sections if anything has changed. They are sorted from near to far. */
	private static void refresh(List<LevelRenderer.RenderChunkInfo> sections) {
		// Read before collecting: a change during that causes another pass next time.
		int current = version;
		if (VISIBLE.version == current) return;
		VISIBLE.clear();
		WITH_BLOCK_ENTITIES.clear();
		List<SectionMeshes> known = SectionSet.meshesOf(sections);
		for (int i = 0, n = sections.size(); i < n; i++) {
			SectionMeshes meshes = known != null ? known.get(i).refresh(sections.get(i)) : SectionMeshes.of(sections.get(i).chunk);
			VISIBLE.add(meshes);
			if (meshes.hasBlockEntities()) WITH_BLOCK_ENTITIES.add(sections.get(i));
		}
		VISIBLE.version = current;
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
		if (shadow != null) {
			shadow.draw(type, x, y, z);
			return;
		}
		if (EngineOptions.skipHiddenSides ? VISIBLE.viewer.move(x, y, z) : VISIBLE.viewer.showEverything()) VISIBLE.version = -1;
		refresh(sections);
		VISIBLE.draw(type, x, y, z);
	}
}
