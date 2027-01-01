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
    /** Where the texture position is in a vertex. */
    private static final int TEXTURE = 16;
    private static final int ALL = (1 << GROUPS) - 1;
    /**
     * Layers whose textures have holes use three times the groups, each time in the same order: first the quads without
     * holes, then the others, then inner leaves.
     */
    public static final int LAYERED = 3 * GROUPS;
    /** The groups of quads without holes in such a layer, one bit for each. They can be drawn like solid blocks. */
    public static final int WITHOUT_HOLES = ALL;
    private static final int ALL_LAYERED = (1 << LAYERED) - 1;
    /** Inner leaves are drawn up to this many sections away. */
    private static final int INNER_DISTANCE = 3;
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
        return sort(vertices, quads, stride, GROUPS, null, null);
    }

    /** Which textures have no holes. */
    public interface Textures {
        boolean isWhole(float u, float v);
    }

    /** Which blocks of a section and around it are leaves. */
    public interface Leaves {
        /** @param x from -2 to 17, like the others */
        boolean at(int x, int y, int z);
    }

    /**
     * Sorts into {@link #LAYERED} groups.
     *
     * <p>Quads without holes come first: they lie below those with holes, such as the colored edge of grass blocks.
     *
     * <p>Sides deep inside of leaves come last. There are many of them, and from far away they can hardly be seen. The
     * first ones behind the surface do not count, as otherwise the sky would shine through the holes in the surface.
     *
     * @param textures null if all quads may have holes
     * @param leaves   null if there are no inner leaves
     */
    public static int[] sortLayered(long vertices, int quads, int stride, Textures textures, Leaves leaves) {
        return sort(vertices, quads, stride, LAYERED, textures, leaves);
    }

    private static int[] sort(long vertices, int quads, int stride, int all, Textures textures, Leaves leaves) {
        int[] starts = new int[all + 1];
        byte[] groups = new byte[quads];
        long quadSize = 4L * stride;
        boolean sorted = true;
        for (int i = 0; i < quads; i++) {
            long quad = vertices + i * quadSize;
            int group = group(quad, stride);
            if (all == LAYERED && (textures == null || !isWhole(quad, stride, textures))) {
                group += leaves != null && group != OTHER && isDeep(quad, stride, group, leaves) ? 2 * GROUPS : GROUPS;
            }
            groups[i] = (byte) group;
            starts[group + 1]++;
            if (i > 0 && groups[i - 1] > group) sorted = false;
        }
        for (int g = 0; g < all; g++) starts[g + 1] += starts[g];
        if (sorted) return starts;
        int[] target = starts.clone();
        long copy = nmemAllocChecked(quads * quadSize);
        try {
            memCopy(vertices, copy, quads * quadSize);
            for (int i = 0; i < quads; i++) memCopy(copy + i * quadSize, vertices + target[groups[i]]++ * quadSize, quadSize);
        } finally {
            nmemFree(copy);
        }
        return starts;
    }

    private static boolean isWhole(long quad, int stride, Textures textures) {
        float u = 0, v = 0;
        for (int i = 0; i < 4; i++) {
            u += memGetFloat(quad + (long) i * stride + TEXTURE) / 4;
            v += memGetFloat(quad + (long) i * stride + TEXTURE + 4) / 4;
        }
        return textures.isWhole(u, v);
    }

    private static boolean isDeep(long quad, int stride, int group, Leaves leaves) {
        int axis = group == EAST || group == WEST ? 0 : group == UP || group == DOWN ? 1 : 2;
        // The middle of two corners that are not beside each other.
        float x = (memGetFloat(quad) + memGetFloat(quad + 2L * stride)) / 2, y = (memGetFloat(quad + 4) + memGetFloat(quad + 2L * stride + 4)) / 2,
                z = (memGetFloat(quad + 8) + memGetFloat(quad + 2L * stride + 8)) / 2;
        float edge = axis == 0 ? x : axis == 1 ? y : z;
        // Leaves of resource packs may have sides inside or outside of the block, too.
        if (edge != (int) edge || !(x >= 0 && x <= 16 && y >= 0 && y <= 16 && z >= 0 && z <= 16)) return false;
        int bx = (int) x, by = (int) y, bz = (int) z;
        // One block behind the side, and two in front of it.
        for (int i = group == EAST || group == UP || group == SOUTH ? -1 : -2, end = i + 3; i < end; i++) {
            if (!leaves.at(axis == 0 ? bx + i : bx, axis == 1 ? by + i : by, axis == 2 ? bz + i : bz)) return false;
        }
        return true;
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

        /** The same for {@link #sortLayered}. For others the additional bits do no harm. */
        public int visibleLayered(int x, int y, int z) {
            if (everything) return ALL_LAYERED;
            int groups = visible(x, y, z);
            boolean near = x >= lowX - INNER_DISTANCE && x <= highX + INNER_DISTANCE && y >= lowY - INNER_DISTANCE && y <= highY + INNER_DISTANCE
                    && z >= lowZ - INNER_DISTANCE && z <= highZ + INNER_DISTANCE;
            int drawn = groups | groups << GROUPS;
            return near ? drawn | groups << 2 * GROUPS : drawn;
        }
    }
}
