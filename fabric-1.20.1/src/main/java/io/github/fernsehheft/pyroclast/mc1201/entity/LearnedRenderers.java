package io.github.fernsehheft.pyroclast.mc1201.entity;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Finds out by watching which renderers of mods only fill buffers, like those of the game. What they draw can then be
 * collected too. One that ever draws at once is not trusted again.
 */
final class LearnedRenderers {
	/** How often a renderer has to behave before it is trusted. */
	private static final int TRIALS = 20;
	private static final int DISTRUSTED = -1;
	/** Renderers are created again with all resources, so old ones must not stay forever. */
	private static final int MOST = 4096;

	private final Map<Object, int[]> trials = new IdentityHashMap<>();

	boolean isTrusted(Object renderer) {
		int[] count = trials.get(renderer);
		return count != null && count[0] >= TRIALS;
	}

	/** @param drew whether it drew something at once */
	void watched(Object renderer, boolean drew) {
		int[] count = trials.get(renderer);
		if (count == null) {
			if (trials.size() >= MOST) trials.clear();
			trials.put(renderer, count = new int[1]);
		}
		if (drew) count[0] = DISTRUSTED;
		else if (count[0] != DISTRUSTED && count[0] < TRIALS) count[0]++;
	}
}
