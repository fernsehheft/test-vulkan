package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryUtil.*;

/**
 * Groups the quads of a chunk section by the direction they face, so that the sides that point away from the camera
 * do not have to be drawn. The GPU would throw them away too, but only after it has processed all their corners.
 *
 * <p>The groups are ordered so that those seen from one place mostly follow each other and need few draws.
 */
public final class BlockSides {
    private static final int NORTH = 0, WEST = 1, UP = 2, OTHER = 3, EAST = 4, SOUTH = 5, DOWN = 6;
    public static final int GROUPS = 7;
    private static final int ALL = (1 << GROUPS) - 1;
    /** Views from slightly beside the camera position, such as bobbing, must not show gaps. */
    private static final double MARGIN = 1;

    private BlockSides() {}

    /**
     * Sorts the quads in place and keeps the order within a group, because later quads may lie on earlier ones.
     *
     * @param vertices address of the vertices, which start with their position as three floats relative to the section
     * @return the first quad of each group, and the number of quads as the last entry
     */
    public static int[] sort(long vertices, int quads, int stride) {
        int[] starts = new int[GROUPS + 1];
        byte[] groups = new byte[quads];
        long quadSize = 4L * stride;
        boolean sorted = true;
        for (int i = 0; i < quads; i++) {
            int group = group(vertices + i * quadSize, stride);
            groups[i] = (byte) group;
            starts[group + 1]++;
            if (i > 0 && groups[i - 1] > group) sorted = false;
        }
        for (int g = 0; g < GROUPS; g++) starts[g + 1] += starts[g];
        if (sorted) return starts;
        int[] next = starts.clone();
        long copy = nmemAllocChecked(quads * quadSize);
        try {
            memCopy(vertices, copy, quads * quadSize);
            for (int i = 0; i < quads; i++) memCopy(copy + i * quadSize, vertices + next[groups[i]]++ * quadSize, quadSize);
        } finally {
            nmemFree(copy);
        }
        return starts;
    }

    private static int group(long a, int stride) {
        long b = a + stride, c = b + stride, d = c + stride;
        for (int axis = 0; axis < 3; axis++) {
            float at = memGetFloat(a + axis * 4);
            if (memGetFloat(b + axis * 4) != at || memGetFloat(c + axis * 4) != at || memGetFloat(d + axis * 4) != at) continue;
            // Models may reach out of their section.
            if (!(at >= 0 && at <= 16)) return OTHER;
            int u = (axis + 1) % 3 * 4, v = (axis + 2) % 3 * 4;
            float first = area(a, b, c, u, v), second = area(c, d, a, u, v);
            boolean front = first >= 0 && second >= 0 && first + second > 0;
            boolean back = first <= 0 && second <= 0 && first + second < 0;
            if (!front && !back) return OTHER;
            return switch (axis) {
                case 0 -> front ? EAST : WEST;
                case 1 -> front ? UP : DOWN;
                default -> front ? SOUTH : NORTH;
            };
        }
        return OTHER;
    }

    /** Positive if the triangle is seen counterclockwise from the positive end of the axis. */
    private static float area(long a, long b, long c, int u, int v) {
        float au = memGetFloat(a + u), av = memGetFloat(a + v);
        return (memGetFloat(b + u) - au) * (memGetFloat(c + v) - av) - (memGetFloat(b + v) - av) * (memGetFloat(c + u) - au);
    }

    /** Where the camera is, as far as it matters for the visible sides. */
    public static final class Viewer {
        private int lowX, lowY, lowZ, highX, highY, highZ;
        private boolean everything = true;

        /** Returns true if other sides may be visible than before. */
        public boolean move(double x, double y, double z) {
            int lx = cell(x - MARGIN), ly = cell(y - MARGIN), lz = cell(z - MARGIN);
            int hx = cell(x + MARGIN), hy = cell(y + MARGIN), hz = cell(z + MARGIN);
            if (!everything && lx == lowX && ly == lowY && lz == lowZ && hx == highX && hy == highY && hz == highZ) return false;
            everything = false;
            lowX = lx;
            lowY = ly;
            lowZ = lz;
            highX = hx;
            highY = hy;
            highZ = hz;
            return true;
        }

        /** Shows all sides, for views that are not from one place. Returns true if that is new. */
        public boolean showEverything() {
            boolean changed = !everything;
            everything = true;
            return changed;
        }

        private static int cell(double at) {
            return (int) Math.floor(at / 16);
        }

        /** The groups to draw of a section, one bit for each. The position is in sections. */
        public int visible(int x, int y, int z) {
            if (everything) return ALL;
            int groups = 1 << OTHER;
            if (highX >= x) groups |= 1 << EAST;
            if (lowX <= x) groups |= 1 << WEST;
            if (highY >= y) groups |= 1 << UP;
            if (lowY <= y) groups |= 1 << DOWN;
            if (highZ >= z) groups |= 1 << SOUTH;
            if (lowZ <= z) groups |= 1 << NORTH;
            return groups;
        }
    }
}
