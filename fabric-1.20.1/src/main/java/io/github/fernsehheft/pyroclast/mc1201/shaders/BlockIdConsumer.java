package io.github.fernsehheft.pyroclast.mc1201.shaders;

/** A vertex buffer that can mark its vertices with the number of a block. */
public interface BlockIdConsumer {
	/** @param bits see {@link BlockIds#lightBits} */
	void pyroclast$setLightBits(int bits);
}
