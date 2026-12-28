package io.github.fernsehheft.pyroclast.core.entity;

import static org.lwjgl.system.MemoryUtil.memPutFloat;
import static org.lwjgl.system.MemoryUtil.memPutInt;

import org.joml.Math;
import org.joml.Matrix3fc;
import org.joml.Matrix4fc;
import org.joml.Quaternionfc;
import org.joml.Vector3f;

/**
 * Writes the corners of quads in the vertex formats that both games use for
 * entities and particles. Positions must be the same as the game's to the last
 * bit: layers such as armor glint are only drawn where their depth is equal to
 * that of the layer below, and other code may still write one of the two.
 */
public final class QuadWriter {
	/** Position, color, texture, overlay, light, normal. */
	public static final int ENTITY_VERTEX = 36;
	/** Position, texture, color, light. */
	public static final int PARTICLE_VERTEX = 28;
	/** Numbers per quad in the array for {@link #entity}: x, y, z, u, v for each corner. */
	public static final int QUAD = 20;

	private QuadWriter() {}

	/**
	 * @param u where the sprite of the texture starts, and {@code width} how large it is; 0 and 1 for a whole texture
	 * @param normal see {@link #packNormal}
	 */
	public static void entity(long to, Matrix4fc pose, float[] quads, int at, float u, float width, float v, float height, int abgr, int overlay, int light,
			int normal) {
		float m00 = pose.m00(), m01 = pose.m01(), m02 = pose.m02();
		float m10 = pose.m10(), m11 = pose.m11(), m12 = pose.m12();
		float m20 = pose.m20(), m21 = pose.m21(), m22 = pose.m22();
		float m30 = pose.m30(), m31 = pose.m31(), m32 = pose.m32();
		for (int end = at + QUAD; at < end; at += 5, to += ENTITY_VERTEX) {
			float x = quads[at], y = quads[at + 1], z = quads[at + 2];
			memPutFloat(to, Math.fma(m00, x, Math.fma(m10, y, Math.fma(m20, z, m30))));
			memPutFloat(to + 4, Math.fma(m01, x, Math.fma(m11, y, Math.fma(m21, z, m31))));
			memPutFloat(to + 8, Math.fma(m02, x, Math.fma(m12, y, Math.fma(m22, z, m32))));
			memPutInt(to + 12, abgr);
			memPutFloat(to + 16, u + width * quads[at + 3]);
			memPutFloat(to + 20, v + height * quads[at + 4]);
			memPutInt(to + 24, overlay);
			memPutInt(to + 28, light);
			memPutInt(to + 32, normal);
		}
	}

	/**
	 * A quad of a block model, in the format of blocks (32 bytes per vertex) or, with {@code overlays}, of entities.
	 *
	 * @param corners eight numbers each: x, y, z, color, u, v, and two that do not matter here
	 * @param brightness for each corner, like {@code lights}
	 * @param lightBits to add to all lights
	 * @param ownColors whether the colors of the corners count
	 */
	public static void block(long to, boolean overlays, Matrix4fc pose, Matrix3fc normals, int[] corners, float sideX, float sideY, float sideZ, float[] brightness,
			float red, float green, float blue, int[] lights, int overlay, int lightBits, boolean ownColors) {
		float m00 = pose.m00(), m01 = pose.m01(), m02 = pose.m02();
		float m10 = pose.m10(), m11 = pose.m11(), m12 = pose.m12();
		float m20 = pose.m20(), m21 = pose.m21(), m22 = pose.m22();
		float m30 = pose.m30(), m31 = pose.m31(), m32 = pose.m32();
		int normal = packNormal(Math.fma(normals.m00(), sideX, Math.fma(normals.m10(), sideY, normals.m20() * sideZ)),
			Math.fma(normals.m01(), sideX, Math.fma(normals.m11(), sideY, normals.m21() * sideZ)),
			Math.fma(normals.m02(), sideX, Math.fma(normals.m12(), sideY, normals.m22() * sideZ)));
		for (int i = 0; i < 4; i++) {
			int at = i * 8;
			float x = Float.intBitsToFloat(corners[at]), y = Float.intBitsToFloat(corners[at + 1]), z = Float.intBitsToFloat(corners[at + 2]);
			memPutFloat(to, Math.fma(m00, x, Math.fma(m10, y, Math.fma(m20, z, m30))));
			memPutFloat(to + 4, Math.fma(m01, x, Math.fma(m11, y, Math.fma(m21, z, m31))));
			memPutFloat(to + 8, Math.fma(m02, x, Math.fma(m12, y, Math.fma(m22, z, m32))));
			float bright = brightness[i];
			int color = corners[at + 3];
			memPutInt(to + 12, ownColors
				? packColor((color & 0xff) / 255F * bright * red, (color >> 8 & 0xff) / 255F * bright * green, (color >> 16 & 0xff) / 255F * bright * blue, 1)
				: packColor(bright * red, bright * green, bright * blue, 1));
			memPutInt(to + 16, corners[at + 4]);
			memPutInt(to + 20, corners[at + 5]);
			to += 24;
			if (overlays) {
				memPutInt(to, overlay);
				to += 4;
			}
			memPutInt(to, lights[i] | lightBits);
			memPutInt(to + 4, normal);
			to += 8;
		}
	}

	/**
	 * A square around a point.
	 *
	 * @param width negative to mirror the square but not its texture
	 */
	public static void particle(long to, float x, float y, float z, Quaternionfc rotation, float width, float height, float u0, float u1, float v0, float v1,
			int abgr, int light) {
		Vector3f right = rotation.transform(width, 0, 0, new Vector3f());
		Vector3f up = rotation.transform(0, height, 0, new Vector3f());
		corner(to, x + right.x - up.x, y + right.y - up.y, z + right.z - up.z, u1, v1, abgr, light);
		corner(to + PARTICLE_VERTEX, x + right.x + up.x, y + right.y + up.y, z + right.z + up.z, u1, v0, abgr, light);
		corner(to + 2 * PARTICLE_VERTEX, x - right.x + up.x, y - right.y + up.y, z - right.z + up.z, u0, v0, abgr, light);
		corner(to + 3 * PARTICLE_VERTEX, x - right.x - up.x, y - right.y - up.y, z - right.z - up.z, u0, v1, abgr, light);
	}

	private static void corner(long to, float x, float y, float z, float u, float v, int abgr, int light) {
		memPutFloat(to, x);
		memPutFloat(to + 4, y);
		memPutFloat(to + 8, z);
		memPutFloat(to + 12, u);
		memPutFloat(to + 16, v);
		memPutInt(to + 20, abgr);
		memPutInt(to + 24, light);
	}

	public static int packNormal(float x, float y, float z) {
		return packAxis(x) | packAxis(y) << 8 | packAxis(z) << 16;
	}

	public static int packColor(float red, float green, float blue, float alpha) {
		return (int) (red * 255) & 0xff | ((int) (green * 255) & 0xff) << 8 | ((int) (blue * 255) & 0xff) << 16 | ((int) (alpha * 255) & 0xff) << 24;
	}

	private static int packAxis(float f) {
		return (int) ((f < -1 ? -1 : java.lang.Math.min(f, 1)) * 127) & 0xff;
	}
}
