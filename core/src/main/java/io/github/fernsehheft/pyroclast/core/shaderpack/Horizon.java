package io.github.fernsehheft.pyroclast.core.shaderpack;

/**
 * A shape around the camera that is drawn before the sky. The game leaves a gap between its sky and the ground, which
 * only shows the fog color, but packs compute the sky for every pixel that something is drawn to.
 */
public final class Horizon {
    /** Vertices of each half. */
    public static final int VERTICES = 10;
    private static final float SIZE = 16;

    public interface Consumer {
        void vertex(float x, float y, float z);
    }

    private Horizon() {}

    /** A cone as a triangle fan that is visible from inside. */
    public static void build(boolean top, Consumer out) {
        float side = top ? SIZE : -SIZE;
        out.vertex(0, side, 0);
        for (int i = -4; i <= 4; i++) {
            double angle = i * Math.PI / 4;
            out.vertex(side * (float) Math.cos(angle), 0, SIZE * (float) Math.sin(angle));
        }
    }
}
