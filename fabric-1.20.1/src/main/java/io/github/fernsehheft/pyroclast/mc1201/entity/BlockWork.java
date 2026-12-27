package io.github.fernsehheft.pyroclast.mc1201.entity;

import net.minecraft.core.BlockPos;

/** An entry in the list of blocks that work all the time. The methods only read, because other threads call them. */
public interface BlockWork {
	Object pyroclast$blockEntity();

	/** What is known about its kind, or null if it can't wait. */
	DistantMachines.Kind pyroclast$kind();

	/** Where it is, or null as long as its kind is not known. */
	BlockPos pyroclast$pos();
}
