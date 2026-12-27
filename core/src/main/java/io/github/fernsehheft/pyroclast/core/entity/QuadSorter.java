package io.github.fernsehheft.pyroclast.core.entity;

import static org.lwjgl.system.MemoryUtil.*;

import java.util.Arrays;

/**
 * Brings translucent quads in order. The game compares two of them at a time through several calls, and has a call for
 * every single index. Here, distance and number of a quad are one long, and longs are sorted directly. The order is
 * exactly the same.
 */
public final class QuadSorter {
	private QuadSorter() {}

	/** The numbers of the quads, the farthest first. Those with the same distance stay in order. */
	public static int[] order(float[] distances) {
		int count = distances.length;
		long[] keys = new long[count];
		for (int i = 0; i < count; i++) {
			int bits = Float.floatToIntBits(distances[i]);
			// Negative numbers have the opposite order as bits. Now it is the one of Float.compare.
			bits ^= bits >> 31 & 0x7FFFFFFF;
			keys[i] = (long) ~bits << 32 | i;
		}
		Arrays.sort(keys);
		int[] order = new int[count];
		for (int i = 0; i < count; i++) order[i] = (int) keys[i];
		return order;
	}

	/** Writes two triangles for each quad. */
	public static void writeIndices(int[] order, long address, boolean asInts) {
		if (asInts) {
			for (int quad : order) {
				int first = quad * 4;
				memPutInt(address, first);
				memPutInt(address + 4, first + 1);
				memPutInt(address + 8, first + 2);
				memPutInt(address + 12, first + 2);
				memPutInt(address + 16, first + 3);
				memPutInt(address + 20, first);
				address += 24;
			}
		} else {
			for (int quad : order) {
				int first = quad * 4;
				memPutShort(address, (short) first);
				memPutShort(address + 2, (short) (first + 1));
				memPutShort(address + 4, (short) (first + 2));
				memPutShort(address + 6, (short) (first + 2));
				memPutShort(address + 8, (short) (first + 3));
				memPutShort(address + 10, (short) first);
				address += 12;
			}
		}
	}
}
