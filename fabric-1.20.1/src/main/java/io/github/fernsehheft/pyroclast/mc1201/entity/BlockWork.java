package io.github.fernsehheft.pyroclast.mc1201.entity;

/** An entry in the list of blocks that work all the time. Both methods only read, because other threads call them. */
public interface BlockWork {
	/** The block entity if it works in the current tick, or null if it waits or is unknown. */
	Object pyroclast$worksNow();

	Object pyroclast$blockEntity();
}
