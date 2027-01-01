package io.github.fernsehheft.pyroclast.core.world;

/**
 * The noise that the landscape is made of. Gives the same numbers as the game to the last bit, so worlds stay the same.
 * The directions are in one array of doubles, where the game looks up eight small arrays and converts their numbers.
 */
public final class GradientNoise {
	/** Three numbers and a gap for each of the 16 directions. */
	private static final double[] DIRECTIONS = {
		1, 1, 0, 0, -1, 1, 0, 0, 1, -1, 0, 0, -1, -1, 0, 0,
		1, 0, 1, 0, -1, 0, 1, 0, 1, 0, -1, 0, -1, 0, -1, 0,
		0, 1, 1, 0, 0, -1, 1, 0, 0, 1, -1, 0, 0, -1, -1, 0,
		1, 1, 0, 0, 0, -1, 1, 0, -1, 1, 0, 0, 0, -1, -1, 0
	};

	private GradientNoise() {}

	/**
	 * @param order 256 numbers in random order
	 * @param x the corner of the cell, like {@code y} and {@code z}
	 * @param dx where in the cell, like {@code dy} and {@code dz}
	 * @param fadeY usually {@code dy}
	 */
	public static double sample(byte[] order, int x, int y, int z, double dx, double dy, double dz, double fadeY) {
		int low = order[x & 255] + y, high = order[x + 1 & 255] + y;
		int a = order[low & 255] + z, b = order[low + 1 & 255] + z, c = order[high & 255] + z, d = order[high + 1 & 255] + z;
		double ex = dx - 1, ey = dy - 1, ez = dz - 1;
		double u = fade(dx), v = fade(fadeY), w = fade(dz);
		double front = mix(v, mix(u, dot(order[a & 255], dx, dy, dz), dot(order[c & 255], ex, dy, dz)),
			mix(u, dot(order[b & 255], dx, ey, dz), dot(order[d & 255], ex, ey, dz)));
		double back = mix(v, mix(u, dot(order[a + 1 & 255], dx, dy, ez), dot(order[c + 1 & 255], ex, dy, ez)),
			mix(u, dot(order[b + 1 & 255], dx, ey, ez), dot(order[d + 1 & 255], ex, ey, ez)));
		return mix(w, front, back);
	}

	private static double dot(int direction, double x, double y, double z) {
		int at = (direction & 15) << 2;
		return DIRECTIONS[at] * x + DIRECTIONS[at + 1] * y + DIRECTIONS[at + 2] * z;
	}

	private static double fade(double t) {
		return t * t * t * (t * (t * 6 - 15) + 10);
	}

	private static double mix(double at, double from, double to) {
		return from + at * (to - from);
	}
}
