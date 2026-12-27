package io.github.fernsehheft.pyroclast.mc1201.entity;

/** Source of vertex buffers that can collect what entities draw. */
public interface GroupingSource {
	EntityGroups pyroclast$groups();

	/** Whether there are vertices that were not drawn yet. */
	boolean pyroclast$hasWaiting();
}
