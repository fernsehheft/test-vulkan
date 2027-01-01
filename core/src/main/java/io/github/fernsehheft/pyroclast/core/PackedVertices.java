package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryUtil.*;

/**
 * Terrain vertices in half the memory, because the GPU spends much of its time on fetching them: the position as three
 * 16-bit numbers, one byte each for block and sky light, the color, and the texture position as two 16-bit numbers.
 */
public final class PackedVertices {
    /** Bytes per vertex as the game writes them: position, color, texture, light and normal. */
    public static final int GAME_SIZE = 32;
    public static final int SIZE = 16;
    /** Models may reach out of their section by this much. */
    public static final int REACH = 8;
    /** Steps per block. Coordinates of models are mostly multiples of 1/16 or 1/32 and stay exact. */
    public static final int STEPS = 2048;
    private static final float HIGHEST = 65535f / STEPS - REACH;

    private PackedVertices() {}

    /**
     * Packs quads in place. Leaves everything as it is and returns false if a value does not fit.
     *
     * @param vertices address of the vertices, whose position is relative to the section
     */
    public static boolean pack(long vertices, int count) {
        for (long v = vertices, end = vertices + (long) count * GAME_SIZE; v < end; v += GAME_SIZE) {
            if (!(fits(memGetFloat(v)) && fits(memGetFloat(v + 4)) && fits(memGetFloat(v + 8)))) return false;
            float u = memGetFloat(v + 16), w = memGetFloat(v + 20);
            if (!(u >= 0 && u <= 1 && w >= 0 && w <= 1)) return false;
            if ((memGetInt(v + 24) & 0xff00ff00) != 0) return false;
        }
        long to = vertices;
        for (long quad = vertices, end = vertices + (long) count * GAME_SIZE; quad < end; quad += 4 * GAME_SIZE) {
            float middleU = 0, middleV = 0;
            for (int i = 0; i < 4; i++) {
                middleU += memGetFloat(quad + i * GAME_SIZE + 16) / 4;
                middleV += memGetFloat(quad + i * GAME_SIZE + 20) / 4;
            }
            for (int i = 0; i < 4; i++) {
                long from = quad + i * GAME_SIZE;
                int x = position(memGetFloat(from)), y = position(memGetFloat(from + 4)), z = position(memGetFloat(from + 8));
                int color = memGetInt(from + 12);
                int u = texture(memGetFloat(from + 16), middleU), v = texture(memGetFloat(from + 20), middleV);
                int light = memGetInt(from + 24);
                memPutInt(to, x | y << 16);
                memPutInt(to + 4, z | (light & 0xff) << 16 | (light >>> 16) << 24);
                memPutInt(to + 8, color);
                memPutInt(to + 12, u | v << 16);
                to += SIZE;
            }
        }
        return true;
    }

    private static boolean fits(float position) {
        return position >= -REACH && position <= HIGHEST;
    }

    private static int position(float position) {
        return (int) ((position + REACH) * STEPS + 0.5f);
    }

    /** Rounds towards the middle of the quad, so that nothing of the neighboring texture gets in. */
    private static int texture(float position, float middle) {
        float steps = position * 65536;
        return Math.min(65535, (int) (position < middle ? Math.ceil(steps) : steps));
    }
}
