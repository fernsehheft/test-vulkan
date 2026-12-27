package io.github.fernsehheft.pyroclast.mc1201.entity;

import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.fernsehheft.pyroclast.core.entity.QuadSorter;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import org.joml.Vector3f;

/**
 * Does what the sortings of the game do, see {@link QuadSorter}.
 *
 * @param eye where to measure the distance from, or null to sort by depth
 */
public record FastSorting(Vector3f eye) implements VertexSorting {
	private static final FastSorting TO_ORIGIN = new FastSorting(new Vector3f());
	private static final FastSorting BY_DEPTH = new FastSorting(null);

	/** The same sorting, faster if it is known. */
	public static VertexSorting of(VertexSorting sorting) {
		if (!Shortcut.FAST_MODELS.isEnabled()) return sorting;
		return sorting == VertexSorting.DISTANCE_TO_ORIGIN ? TO_ORIGIN : sorting == VertexSorting.ORTHOGRAPHIC_Z ? BY_DEPTH : sorting;
	}

	/** @return null if the game should do it */
	public static VertexSorting from(float x, float y, float z) {
		return Shortcut.FAST_MODELS.isEnabled() ? new FastSorting(new Vector3f(x, y, z)) : null;
	}

	@Override
	public int[] sort(Vector3f[] points) {
		float[] distances = new float[points.length];
		for (int i = 0; i < points.length; i++) distances[i] = eye == null ? -points[i].z : eye.distanceSquared(points[i]);
		return QuadSorter.order(distances);
	}
}
