package io.github.fernsehheft.pyroclast.mc1201.entity;

/** A vertex buffer that can double its size when it is full. The game adds at least 2 MB, which is too much for many small ones. */
public interface CompactBuffer {
	void pyroclast$growSlowly();

	int pyroclast$capacity();

	/** How many bytes have been written since it began. */
	int pyroclast$used();

	/** Gives the memory back. The buffer cannot be used any more. */
	void pyroclast$free();
}
