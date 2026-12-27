package io.github.fernsehheft.pyroclast.mc1201;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import org.joml.Vector4f;

/**
 * The sections that the game found by walking from the camera, which are tested against the view whenever the camera
 * turns. The game spends most of that time loading the box of each section from somewhere in the heap. Here, the
 * positions are next to each other.
 */
public final class SectionSet extends LinkedHashSet<LevelRenderer.RenderChunkInfo> {
	private static final long serialVersionUID = 1;
	private static final int SIZE = 16;
	private static final int PLANES = 6;

	/** Raised by any thread when a section moves to another place. */
	private static volatile int moves;
	/** What the sections of the last result draw, in the same order. */
	private static final ObjectArrayList<SectionMeshes> IN_VIEW = new ObjectArrayList<>();

	private transient LevelRenderer.RenderChunkInfo[] sections;
	private transient SectionMeshes[] meshes;
	/** x, y and z of each section. */
	private transient int[] origins;
	private transient int count;
	private transient int seenMoves = moves;

	public SectionSet(int capacity) {
		super(capacity);
		allocate(1024);
	}

	public static synchronized void sectionMoved() {
		moves++;
	}

	private void allocate(int size) {
		sections = sections == null ? new LevelRenderer.RenderChunkInfo[size] : Arrays.copyOf(sections, size);
		meshes = meshes == null ? new SectionMeshes[size] : Arrays.copyOf(meshes, size);
		origins = origins == null ? new int[size * 3] : Arrays.copyOf(origins, size * 3);
	}

	@Override
	public boolean add(LevelRenderer.RenderChunkInfo section) {
		if (!super.add(section)) return false;
		append(section);
		return true;
	}

	private void append(LevelRenderer.RenderChunkInfo section) {
		if (count == sections.length) allocate(count * 2);
		sections[count] = section;
		meshes[count] = ((SectionMeshes.Owner) section.chunk).pyroclast$meshes();
		locate(count++);
	}

	private void locate(int i) {
		BlockPos origin = sections[i].chunk.getOrigin();
		origins[3 * i] = origin.getX();
		origins[3 * i + 1] = origin.getY();
		origins[3 * i + 2] = origin.getZ();
	}

	/** Adds the sections in view to the result, in the order in which they were found. */
	public void collect(Frustum frustum, ObjectArrayList<LevelRenderer.RenderChunkInfo> result) {
		int current = moves;
		if (count != size()) {
			// Something was removed, which the game itself never does.
			Arrays.fill(sections, null);
			count = 0;
			for (LevelRenderer.RenderChunkInfo section : this) append(section);
		} else if (seenMoves != current) {
			for (int i = 0; i < count; i++) locate(i);
		}
		seenMoves = current;

		float[] planes = new float[PLANES * 4];
		Vector4f plane = new Vector4f();
		for (int i = 0; i < PLANES; i++) {
			frustum.matrix.frustumPlane(i, plane);
			planes[4 * i] = plane.x;
			planes[4 * i + 1] = plane.y;
			planes[4 * i + 2] = plane.z;
			// From the origin of a section to its corner that is furthest inside.
			planes[4 * i + 3] = plane.w + SIZE * (Math.max(plane.x, 0) + Math.max(plane.y, 0) + Math.max(plane.z, 0));
		}
		double cameraX = frustum.camX;
		double cameraY = frustum.camY;
		double cameraZ = frustum.camZ;
		int[] at = origins;
		IN_VIEW.clear();
		for (int i = 0, n = count; i < n; i++) {
			float x = (float) (at[3 * i] - cameraX);
			float y = (float) (at[3 * i + 1] - cameraY);
			float z = (float) (at[3 * i + 2] - cameraZ);
			if (!inside(planes, x, y, z)) continue;
			result.add(sections[i]);
			IN_VIEW.add(meshes[i]);
		}
	}

	private static boolean inside(float[] planes, float x, float y, float z) {
		for (int p = 0; p < PLANES * 4; p += 4) {
			if (planes[p] * x + planes[p + 1] * y + planes[p + 2] * z + planes[p + 3] < 0) return false;
		}
		return true;
	}

	/** What each of these sections draws, or null if they are not the last result. */
	static ObjectArrayList<SectionMeshes> meshesOf(List<LevelRenderer.RenderChunkInfo> sections) {
		return sections.size() == IN_VIEW.size() ? IN_VIEW : null;
	}
}
