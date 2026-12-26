package io.github.fernsehheft.pyroclast.shaders;

import org.joml.Matrix4fc;

/** Draws the hand earlier than the game does. */
public interface HandRenderer {
    void pyroclast$drawHand(Matrix4fc modelView);
}
