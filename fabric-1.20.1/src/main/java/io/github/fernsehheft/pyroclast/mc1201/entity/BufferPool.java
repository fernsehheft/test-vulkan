package io.github.fernsehheft.pyroclast.mc1201.entity;

import com.mojang.blaze3d.vertex.BufferBuilder;
import java.util.ArrayDeque;

/**
 * Keeps buffers for the next frame, but only as much memory as {@link #LIMIT} for each of the two sizes. Buffers never
 * shrink. If small and big contents shared the same ones, every buffer would get as big as the biggest contents.
 */
final class BufferPool {
	/** From this many bytes on, a buffer is a big one. */
	private static final int BIG = 64 << 10;
	private static final long LIMIT = 48L << 20;

	// The one used last comes first, because it is most likely still in the cache of the processor.
	private final ArrayDeque<BufferBuilder> small = new ArrayDeque<>();
	private final ArrayDeque<BufferBuilder> big = new ArrayDeque<>();
	private long smallBytes;
	private long bigBytes;

	BufferBuilder take(boolean forMuch) {
		BufferBuilder builder = (forMuch ? big : small).poll();
		if (builder == null) {
			builder = new BufferBuilder(1024);
			((CompactBuffer) builder).pyroclast$growSlowly();
			return builder;
		}
		int bytes = ((CompactBuffer) builder).pyroclast$capacity();
		if (forMuch) bigBytes -= bytes;
		else smallBytes -= bytes;
		return builder;
	}

	/** The contents must have been drawn. */
	void give(BufferBuilder builder) {
		int bytes = ((CompactBuffer) builder).pyroclast$capacity();
		boolean isBig = bytes >= BIG;
		if ((isBig ? bigBytes : smallBytes) + bytes > LIMIT) {
			((CompactBuffer) builder).pyroclast$free();
			return;
		}
		if (isBig) bigBytes += bytes;
		else smallBytes += bytes;
		(isBig ? big : small).push(builder);
	}

	static boolean isMuch(BufferBuilder builder) {
		return ((CompactBuffer) builder).pyroclast$used() >= BIG / 2;
	}

	long bytes() {
		return smallBytes + bigBytes;
	}
}
