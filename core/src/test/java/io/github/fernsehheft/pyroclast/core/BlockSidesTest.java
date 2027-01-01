package io.github.fernsehheft.pyroclast.core;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

class BlockSidesTest {
    private static final int STRIDE = 32;

    /** Every quad that faces the camera must be in a visible group, and no quad may get lost or change its order. */
    @Test
    void keepsEverythingThatCanBeSeen() {
        Random random = new Random(5);
        int skipped = 0, total = 0;
        for (int round = 0; round < 300; round++) {
            int quads = random.nextInt(200);
            ByteBuffer data = ByteBuffer.allocateDirect(Math.max(1, quads * 4 * STRIDE)).order(ByteOrder.nativeOrder());
            for (int q = 0; q < quads; q++) {
                float[][] corners = quad(random);
                for (int v = 0; v < 4; v++) {
                    int at = (q * 4 + v) * STRIDE;
                    for (int i = 0; i < 3; i++) data.putFloat(at + i * 4, corners[v][i]);
                    data.putInt(at + 12, q);
                    data.putInt(at + 16, v);
                }
            }
            int[] starts = BlockSides.sort(MemoryUtil.memAddress(data), quads, STRIDE);
            assertEquals(0, starts[0]);
            assertEquals(quads, starts[BlockSides.GROUPS]);
            boolean[] seen = new boolean[quads];
            BlockSides.Viewer viewer = new BlockSides.Viewer();
            double x = random.nextDouble() * 80 - 40, y = random.nextDouble() * 80 - 40, z = random.nextDouble() * 80 - 40;
            assertTrue(viewer.move(x, y, z));
            assertFalse(viewer.move(x, y, z));
            int visible = viewer.visible(0, 0, 0);
            for (int g = 0; g < BlockSides.GROUPS; g++) {
                int last = -1;
                for (int q = starts[g]; q < starts[g + 1]; q++) {
                    int id = data.getInt(q * 4 * STRIDE + 12);
                    assertTrue(id > last);
                    last = id;
                    assertFalse(seen[id]);
                    seen[id] = true;
                    for (int v = 0; v < 4; v++) {
                        assertEquals(id, data.getInt((q * 4 + v) * STRIDE + 12));
                        assertEquals(v, data.getInt((q * 4 + v) * STRIDE + 16));
                    }
                    total++;
                    if ((visible >> g & 1) == 0) {
                        skipped++;
                        assertFalse(faces(data, q, x, y, z, 0, 1, 2) || faces(data, q, x, y, z, 2, 3, 0));
                    }
                }
            }
            for (boolean s : seen) assertTrue(s);
            assertTrue(viewer.showEverything());
            assertEquals(127, viewer.visible(0, 0, 0));
        }
        assertTrue(skipped > total / 4, skipped + " of " + total);
    }

    /** Sides deep in leaves must come last, and only near the camera all groups may be drawn. */
    @Test
    void sortsInnerLeavesToTheEnd() {
        // The blocks from 1 to 3 are leaves, so the side at 2 is deep in them. The one at 1.5 is inside a block.
        ByteBuffer data = ByteBuffer.allocateDirect(4 * 4 * STRIDE).order(ByteOrder.nativeOrder());
        float[] x = {1, 2, 3, 1.5f};
        for (int q = 0; q < 4; q++) {
            for (int v = 0; v < 4; v++) {
                int at = (q * 4 + v) * STRIDE;
                data.putFloat(at, x[q]);
                data.putFloat(at + 4, v == 1 || v == 2 ? 1 : 0);
                data.putFloat(at + 8, v >= 2 ? 1 : 0);
                data.putInt(at + 12, q);
            }
        }
        BlockSides.Leaves leaves = (bx, by, bz) -> bx >= 1 && bx <= 3 && by == 0 && bz == 0;
        int[] starts = BlockSides.sortLayered(MemoryUtil.memAddress(data), 4, STRIDE, null, leaves);
        assertEquals(BlockSides.LAYERED + 1, starts.length);
        assertEquals(0, starts[BlockSides.GROUPS]);
        assertEquals(3, starts[2 * BlockSides.GROUPS]);
        assertEquals(4, starts[BlockSides.LAYERED]);
        int[] order = {0, 2, 3, 1};
        for (int q = 0; q < 4; q++) assertEquals(order[q], data.getInt(q * 4 * STRIDE + 12));
        BlockSides.Viewer viewer = new BlockSides.Viewer();
        assertEquals((1 << BlockSides.LAYERED) - 1, viewer.visibleLayered(0, 0, 0));
        viewer.move(8, 8, 8);
        int twice = 1 | 1 << BlockSides.GROUPS;
        assertEquals(viewer.visible(3, 0, 0) * (twice | 1 << 2 * BlockSides.GROUPS), viewer.visibleLayered(3, 0, 0));
        assertEquals(viewer.visible(4, 0, 0) * twice, viewer.visibleLayered(4, 0, 0));
    }

    @Test
    void putsQuadsWithoutHolesFirst() {
        ByteBuffer data = ByteBuffer.allocateDirect(4 * 4 * STRIDE).order(ByteOrder.nativeOrder());
        float[] middles = {0.25f, 0.75f, 0.25f, 0.75f};
        for (int q = 0; q < 4; q++) {
            for (int v = 0; v < 4; v++) {
                int at = (q * 4 + v) * STRIDE;
                data.putFloat(at, 1);
                data.putFloat(at + 4, v == 1 || v == 2 ? 1 : 0);
                data.putFloat(at + 8, v >= 2 ? 1 : 0);
                data.putInt(at + 12, q);
                data.putFloat(at + 16, middles[q] + (v >= 2 ? 0.01f : -0.01f));
                data.putFloat(at + 20, 0.5f);
            }
        }
        int[] starts = BlockSides.sortLayered(MemoryUtil.memAddress(data), 4, STRIDE, (u, v) -> u > 0.745f && u < 0.755f, null);
        assertEquals(2, starts[BlockSides.GROUPS]);
        assertEquals(4, starts[2 * BlockSides.GROUPS]);
        int[] order = {1, 3, 0, 2};
        for (int q = 0; q < 4; q++) assertEquals(order[q], data.getInt(q * 4 * STRIDE + 12));
    }

    private static boolean faces(ByteBuffer data, int quad, double x, double y, double z, int a, int b, int c) {
        double[][] p = new double[3][3];
        int[] corners = {a, b, c};
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) p[i][j] = data.getFloat((quad * 4 + corners[i]) * STRIDE + j * 4);
        double[] u = {p[1][0] - p[0][0], p[1][1] - p[0][1], p[1][2] - p[0][2]}, v = {p[2][0] - p[0][0], p[2][1] - p[0][1], p[2][2] - p[0][2]};
        double nx = u[1] * v[2] - u[2] * v[1], ny = u[2] * v[0] - u[0] * v[2], nz = u[0] * v[1] - u[1] * v[0];
        return nx * (x - p[0][0]) + ny * (y - p[0][1]) + nz * (z - p[0][2]) > 0;
    }

    /** Mostly sides of blocks, sometimes crossed plants, bent quads, or ones that stick out of the section. */
    private static float[][] quad(Random random) {
        float[] at = {random.nextInt(16), random.nextInt(16), random.nextInt(16)};
        int axis = random.nextInt(3), u = (axis + 1) % 3, v = (axis + 2) % 3;
        if (random.nextInt(10) == 0) at[axis] -= random.nextInt(30);
        at[axis] += random.nextInt(2);
        float[][] corners = new float[4][];
        for (int i = 0; i < 4; i++) {
            corners[i] = at.clone();
            if (i == 1 || i == 2) corners[i][u] += 1;
            if (i >= 2) corners[i][v] += 1;
        }
        if (random.nextInt(8) == 0) corners[2][axis] += 0.5f;
        if (random.nextInt(20) == 0) corners[1] = corners[3].clone();
        if (random.nextInt(20) == 0) {
            float[] swap = corners[1];
            corners[1] = corners[2];
            corners[2] = swap;
        }
        if (random.nextBoolean()) {
            float[] swap = corners[1];
            corners[1] = corners[3];
            corners[3] = swap;
        }
        return corners;
    }
}
