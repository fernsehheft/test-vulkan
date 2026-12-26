package io.github.fernsehheft.pyroclast.core.gl;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;

class GlFunctionTableTest {
    private static final List<String> CALLS = new ArrayList<>();
    private static final long VERSION = MemoryUtil.memAddress(MemoryUtil.memUTF8("3.2.0 Test"));

    /** What the mods would call; only a few functions. */
    public static final class Api {
        public static int glGetError() {
            return 0;
        }

        public static long glGetString(int name) {
            return name == GL11.GL_VERSION ? VERSION : 0;
        }

        public static void glGetIntegerv(int name, long values) {
            int value = switch (name) {
                case 0x821B -> 3; // GL_MAJOR_VERSION
                case 0x821C -> 2; // GL_MINOR_VERSION
                default -> 0;
            };
            MemoryUtil.memPutInt(values, value);
        }

        public static void glEnable(int capability) {
            CALLS.add("enable " + capability);
        }

        public static void glClearColor(float r, float g, float b, float a) {
            CALLS.add("color " + r + " " + g + " " + b + " " + a);
        }

        public static void glClearDepth(double depth) {
            CALLS.add("depth " + depth);
        }

        public static void glColorMask(boolean r, boolean g, boolean b, boolean a) {
            CALLS.add("mask " + r + " " + g + " " + b + " " + a);
        }

        public static boolean glIsTexture(int texture) {
            return texture == 7;
        }

        public static void glBufferData(int target, long size, long data, int usage) {
            CALLS.add("data " + target + " " + size + " " + MemoryUtil.memGetByte(data) + " " + usage);
        }

        public static int glCreateProgram() {
            throw new UnsupportedOperationException("not today");
        }
    }

    private static GLCapabilities capabilities;

    @BeforeAll
    static void install() {
        capabilities = GlFunctionTable.install(Api.class);
    }

    @BeforeEach
    void clear() {
        CALLS.clear();
    }

    @Test
    void passesParametersOfEveryKind() {
        GL11.glEnable(3042);
        GL11C.glClearColor(0.25f, 0.5f, 0.75f, 1);
        GL11.glClearDepth(0.125);
        GL11.glColorMask(true, false, true, false);
        var data = MemoryUtil.memAlloc(3).put(0, (byte) 42);
        GL15.glBufferData(34962, data, 35044);
        MemoryUtil.memFree(data);
        assertEquals(List.of("enable 3042", "color 0.25 0.5 0.75 1.0", "depth 0.125", "mask true false true false", "data 34962 3 42 35044"), CALLS);
    }

    @Test
    void returnsValues() {
        assertTrue(GL11.glIsTexture(7));
        assertFalse(GL11.glIsTexture(8));
        assertEquals("3.2.0 Test", GL11.glGetString(GL11.GL_VERSION));
    }

    @Test
    void reportsOnlyTheRealVersion() {
        assertTrue(capabilities.OpenGL32);
        assertFalse(capabilities.OpenGL33);
        assertSame(capabilities, GL.getCapabilities());
    }

    @Test
    void ignoresUnsupportedCalls() {
        assertEquals(0, GL11.glGenTextures());
        GL32.glDrawElementsBaseVertex(4, 6, 5123, 0L, 12);
        // Newer than the reported version.
        GL43.glDispatchCompute(1, 2, 3);
        assertEquals(0, GL45.glCreateBuffers());
        assertNull(GL11.glGetString(GL11.GL_VENDOR));
        assertEquals(List.of(), CALLS);
    }

    @Test
    void ignoresFailingCalls() {
        assertEquals(0, GL20.glCreateProgram());
        assertEquals(0, GL20.glCreateProgram());
    }
}
