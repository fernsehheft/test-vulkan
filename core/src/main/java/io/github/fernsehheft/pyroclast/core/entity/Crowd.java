package io.github.fernsehheft.pyroclast.core.entity;

import java.util.Arrays;

/**
 * Counts how many things of the same kind are in one spot, to leave out those that are buried in the others anyway.
 * A spot is a quarter of a block wide, which is the size of a dropped block. Only for the render thread.
 */
public final class Crowd {
	/** How many of one kind are drawn in one spot. Each of them can be a stack that shows up to five copies. */
	public static final int LIMIT = 4;

	private static final int BITS = 12, MASK = (1 << BITS) - 1;

	/** 0 where nothing is. */
	private long[] keys = new long[1 << 10];
	private byte[] counts = new byte[keys.length];
	private int used;

	/** Forgets everything, for a new frame. */
	public void clear() {
		if (used == 0) return;
		Arrays.fill(keys, 0);
		used = 0;
	}

	/**
	 * @param kind less than 2^27. Spots are only told apart within 1024 blocks, and farther away no item is drawn.
	 * @return false if there are enough of this kind in this spot already
	 */
	public boolean add(double x, double y, double z, int kind) {
		long key = (spot(x) | spot(y) << BITS | spot(z) << 2 * BITS | (long) kind << 3 * BITS) << 1 | 1;
		int at = find(key);
		if (keys[at] == 0) {
			keys[at] = key;
			counts[at] = 1;
			if (++used > keys.length / 2) grow();
			return true;
		}
		if (counts[at] >= LIMIT) return false;
		counts[at]++;
		return true;
	}

	private static long spot(double at) {
		return (long) Math.floor(at * 4) & MASK;
	}

	private int find(long key) {
		long hash = key * 0x9E3779B97F4A7C15L;
		int at = (int) (hash >>> 32) & keys.length - 1;
		while (keys[at] != 0 && keys[at] != key) at = at + 1 & keys.length - 1;
		return at;
	}

	private void grow() {
		long[] oldKeys = keys;
		byte[] oldCounts = counts;
		keys = new long[oldKeys.length * 2];
		counts = new byte[keys.length];
		for (int i = 0; i < oldKeys.length; i++) {
			if (oldKeys[i] == 0) continue;
			int at = find(oldKeys[i]);
			keys[at] = oldKeys[i];
			counts[at] = oldCounts[i];
		}
	}
}
