package io.github.fernsehheft.pyroclast.mc1201.shaders;

import net.minecraft.client.Camera;

/** Draws the hand earlier than the game does. */
public interface HandRenderer {
	void pyroclast$drawHand(Camera camera, float partialTick);
}
