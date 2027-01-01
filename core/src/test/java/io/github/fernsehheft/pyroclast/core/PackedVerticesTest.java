package io.github.fernsehheft.pyroclast.core;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.system.MemoryUtil.*;

import java.util.Random;
import org.junit.jupiter.api.Test;

class PackedVerticesTest {
    private static void vertex(long at, float x, float y, float z, int color, float u, float v, int block, int sky) {
        memPutFloat(at, x);
        memPutFloat(at + 4, y);
        memPutFloat(at + 8, z);
        memPutInt(at + 12, color);
        memPutFloat(at + 16, u);
        memPutFloat(at + 20, v);
        memPutInt(at + 24, block | sky << 16);
        memPutInt(at + 28, 0x7f);
    }

    @Test
    void keepsValues() {
        Random random = new Random(1);
        int count = 4000;
        long memory = nmemAlloc(count * 32L), copy = nmemAlloc(count * 32L);
        try {
            for (int i = 0; i < count; i++) {
                vertex(memory + i * 32L, random.nextFloat() * 31 - 8, random.nextInt(257) / 16f, random.nextFloat() * 16, random.nextInt(),
                        random.nextInt(1025) / 1024f, random.nextFloat(), random.nextInt(241), random.nextInt(241));
            }
            memCopy(memory, copy, count * 32L);
            assertTrue(PackedVertices.pack(memory, count));
            for (int i = 0; i < count; i++) {
                long p = memory + i * 16L, o = copy + i * 32L;
                for (int axis = 0; axis < 3; axis++) {
                    float unpacked = (memGetShort(p + axis * 2) & 0xffff) / 2048f - 8;
                    assertEquals(memGetFloat(o + axis * 4), unpacked, axis == 1 ? 0 : 1 / 4000f);
                }
                assertEquals(memGetInt(o + 24), memGetByte(p + 6) & 0xff | (memGetByte(p + 7) & 0xff) << 16);
                assertEquals(memGetInt(o + 12), memGetInt(p + 8));
                float u = memGetFloat(o + 16);
                assertEquals(u, (memGetShort(p + 12) & 0xffff) / 65536f, u == 1 ? 1 / 65536f : 0);
                assertEquals(memGetFloat(o + 20), (memGetShort(p + 14) & 0xffff) / 65536f, 1 / 65536f);
            }
        } finally {
            nmemFree(memory);
            nmemFree(copy);
        }
    }

    @Test
    void textureStaysInsideItsQuad() {
        float low = 0.3000001f, high = 0.3499999f;
        long memory = nmemAlloc(128);
        try {
            for (int i = 0; i < 4; i++) vertex(memory + i * 32L, 0, 0, 0, 0, i < 2 ? low : high, i % 2 == 0 ? high : low, 0, 0);
            assertTrue(PackedVertices.pack(memory, 4));
            for (int i = 0; i < 8; i++) {
                float value = (memGetShort(memory + i / 2 * 16L + 12 + i % 2 * 2) & 0xffff) / 65536f;
                assertTrue(value >= low && value <= high);
            }
        } finally {
            nmemFree(memory);
        }
    }

    @Test
    void refusesWhatDoesNotFit() {
        long memory = nmemAlloc(128), copy = nmemAlloc(128);
        try {
            for (int bad = 0; bad < 5; bad++) {
                for (int i = 0; i < 4; i++) vertex(memory + i * 32L, 1, 2, 3, 4, 0.5f, 0.5f, 240, 240);
                long last = memory + 96;
                if (bad == 0) memPutFloat(last, 24);
                if (bad == 1) memPutFloat(last + 4, -8.1f);
                if (bad == 2) memPutFloat(last + 8, Float.NaN);
                if (bad == 3) memPutFloat(last + 16, 1.5f);
                // The number of a block for a shader pack.
                if (bad == 4) memPutInt(last + 24, 240 | 0x1000);
                memCopy(memory, copy, 128);
                assertFalse(PackedVertices.pack(memory, 4));
                for (int i = 0; i < 128; i += 4) assertEquals(memGetInt(copy + i), memGetInt(memory + i));
            }
        } finally {
            nmemFree(memory);
            nmemFree(copy);
        }
    }
}
