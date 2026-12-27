package io.github.fernsehheft.pyroclast.core;

/**
 * Counts how much the render thread reads from memory that is made for writing. On real graphics cards this can be very
 * slow, while software drivers use normal memory, so tests there do not show it in any other way.
 */
public final class UploadReads {
    private static long bytes;

    private UploadReads() {}

    /** Has to be called wherever such memory is read. */
    public static void add(long length) {
        bytes += length;
    }

    /** All of it since the start of the game. */
    public static long bytes() {
        return bytes;
    }
}
