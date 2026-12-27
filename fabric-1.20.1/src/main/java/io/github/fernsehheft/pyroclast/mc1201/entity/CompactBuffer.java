package io.github.fernsehheft.pyroclast.mc1201.entity;

/** A vertex buffer that can double its size when it is full. The game adds at least 2 MB, which is too much for many small ones. */
public interface CompactBuffer {
	void pyroclast$growSlowly();
}
