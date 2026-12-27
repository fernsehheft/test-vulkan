package io.github.fernsehheft.pyroclast.mc1201.entity;

/** Tells if drawing with a render type can wait until other entities have been drawn. */
public interface GroupedType {
	enum Grouping {
		/** It comes from a mod and may depend on when it draws. */
		NONE,
		/** It blends with what is behind it, or does not follow the usual depth test. */
		IN_ORDER,
		/** The depth test alone decides what is visible. */
		ANY_ORDER
	}

	Grouping pyroclast$grouping();

	/** Whether there was much to draw with it the last time. */
	boolean pyroclast$isMuch();

	void pyroclast$setMuch(boolean much);
}
