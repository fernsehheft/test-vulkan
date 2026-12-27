package io.github.fernsehheft.pyroclast.core;

/** Adds up how long the render thread waits for the graphics card or the window. */
public final class GpuWait {
    private static long nanos;

    private GpuWait() {}

    static void since(long start) {
        nanos += System.nanoTime() - start;
    }

    /** All waiting since the start of the game. */
    public static long nanos() {
        return nanos;
    }
}
