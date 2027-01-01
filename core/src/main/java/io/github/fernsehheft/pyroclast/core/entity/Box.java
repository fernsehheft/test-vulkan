package io.github.fernsehheft.pyroclast.core.entity;

import static org.lwjgl.system.MemoryUtil.memPutFloat;
import static org.lwjgl.system.MemoryUtil.memPutInt;
import static org.lwjgl.system.MemoryUtil.memPutLong;

import java.util.Arrays;
import org.joml.Math;
import org.joml.Matrix4fc;

/**
 * A box of a model. Its sides share their corners, so each corner is transformed only once. Writes the same as
 * {@link QuadWriter#entity} to the last bit.
 */
public final class Box {
	private static final int MOST_CORNERS = 24;
	/** Transformed corners. Only for the render thread. */
	private static final float[] MOVED = new float[MOST_CORNERS * 3];

	/** x, y and z of each different corner. */
	private final float[] corners;
	/** For each corner of each side where it is in {@link #corners}. */
	private final byte[] order;
	/** u in the lower half, v in the upper one. */
	private final long[] textures;
	private final byte[] sides;
	private final int axes;

	private Box(float[] corners, byte[] order, long[] textures, byte[] sides, int axes) {
		this.corners = corners;
		this.order = order;
		this.textures = textures;
		this.sides = sides;
		this.axes = axes;
	}

	/**
	 * @param quads see {@link QuadWriter#QUAD}
	 * @param normals three numbers for each quad
	 * @return null if it is not a box along the axes
	 */
	public static Box of(float[] quads, float[] normals) {
		int count = normals.length / 3;
		if (count > MOST_CORNERS / 4) return null;
		float[] corners = new float[count * 12];
		byte[] order = new byte[count * 4], sides = new byte[count];
		long[] textures = new long[count * 4];
		int used = 0, axes = 0;
		for (int i = 0; i < count; i++) {
			int axis = -1;
			for (int j = 0; j < 3; j++) {
				float along = normals[i * 3 + j];
				if (along == 0) continue;
				if (axis >= 0 || java.lang.Math.abs(along) != 1) return null;
				axis = j;
				sides[i] = (byte) (along > 0 ? j : j + 3);
			}
			if (axis < 0) return null;
			axes |= 1 << axis;
		}
		for (int i = 0; i < order.length; i++) {
			int at = i * 5, same = 0;
			while (same < used && Arrays.mismatch(corners, same * 3, same * 3 + 3, quads, at, at + 3) >= 0) same++;
			if (same == used) System.arraycopy(quads, at, corners, used++ * 3, 3);
			order[i] = (byte) same;
			textures[i] = pair(quads[at + 3], quads[at + 4]);
		}
		return new Box(Arrays.copyOf(corners, used * 3), order, textures, sides, axes);
	}

	private static long pair(float low, float high) {
		return Float.floatToRawIntBits(low) & 0xffffffffL | (long) Float.floatToRawIntBits(high) << 32;
	}

	public int quads() {
		return sides.length;
	}

	/** The directions for which {@link #write} needs normals, one bit each for x, y and z. */
	public int axes() {
		return axes;
	}

	/** @param normals packed, for x, y, z and then the opposite directions. For the others see {@link QuadWriter#entity} */
	public void write(long to, Matrix4fc pose, int[] normals, float u, float width, float v, float height, int abgr, int overlay, int light) {
		float m00 = pose.m00(), m01 = pose.m01(), m02 = pose.m02();
		float m10 = pose.m10(), m11 = pose.m11(), m12 = pose.m12();
		float m20 = pose.m20(), m21 = pose.m21(), m22 = pose.m22();
		float m30 = pose.m30(), m31 = pose.m31(), m32 = pose.m32();
		float[] corners = this.corners, moved = MOVED;
		for (int i = 0; i < corners.length; i += 3) {
			float x = corners[i], y = corners[i + 1], z = corners[i + 2];
			moved[i] = Math.fma(m00, x, Math.fma(m10, y, Math.fma(m20, z, m30)));
			moved[i + 1] = Math.fma(m01, x, Math.fma(m11, y, Math.fma(m21, z, m31)));
			moved[i + 2] = Math.fma(m02, x, Math.fma(m12, y, Math.fma(m22, z, m32)));
		}
		boolean whole = u == 0 && width == 1 && v == 0 && height == 1;
		long both = overlay & 0xffffffffL | (long) light << 32;
		for (int i = 0; i < order.length; i++, to += QuadWriter.ENTITY_VERTEX) {
			int at = order[i] * 3;
			memPutFloat(to, moved[at]);
			memPutFloat(to + 4, moved[at + 1]);
			memPutFloat(to + 8, moved[at + 2]);
			memPutInt(to + 12, abgr);
			long texture = textures[i];
			memPutLong(to + 16, whole ? texture
				: pair(u + width * Float.intBitsToFloat((int) texture), v + height * Float.intBitsToFloat((int) (texture >>> 32))));
			memPutLong(to + 24, both);
			memPutInt(to + 32, normals[sides[i >> 2]]);
		}
	}
}
