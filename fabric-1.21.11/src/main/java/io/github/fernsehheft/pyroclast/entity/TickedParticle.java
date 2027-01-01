package io.github.fernsehheft.pyroclast.entity;

import net.minecraft.client.particle.SingleQuadParticle;

/** A particle that is a plain square turned to the camera, whose look only changes with each tick. */
public interface TickedParticle {
    /** Whether the game would draw it in the usual way. Other ones need their own code in every frame. */
    boolean pyroclast$isPlain();

    SingleQuadParticle.Layer pyroclast$layer();

    /** Writes the state at the previous and at the latest tick, see {@link ParticleBatch}. */
    void pyroclast$write(long to, double originX, double originY, double originZ);
}
