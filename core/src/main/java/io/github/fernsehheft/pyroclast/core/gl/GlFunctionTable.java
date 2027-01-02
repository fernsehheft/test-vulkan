package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.system.MemoryUtil.*;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.APIUtil;
import org.lwjgl.system.CallbackI;
import org.lwjgl.system.Configuration;
import org.lwjgl.system.FunctionProvider;
import org.lwjgl.system.libffi.FFICIF;
import org.lwjgl.system.libffi.FFIType;
import org.lwjgl.system.libffi.LibFFI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the OpenGL calls of other mods to our own code.
 *
 * <p>LWJGL calls every OpenGL function through an address that it normally gets from the driver. Here, each address
 * leads to a Java method instead, so it does not matter which class calls OpenGL or how. Functions that nobody
 * implements do nothing and return 0. Without this, such a call would end the whole process.
 */
public final class GlFunctionTable {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
    private static final Map<List<Class<?>>, FFICIF> SIGNATURES = new HashMap<>();
    // Native code keeps the addresses, so these must never be collected.
    private static final Map<String, Long> ADDRESSES = new HashMap<>();
    private static final List<Object> ALIVE = new ArrayList<>();
    private static GLCapabilities capabilities;
    /** How many calls of each function are logged with their parameters, to find out what a mod does. */
    private static final int TRACED = Integer.getInteger("pyroclast.traceGl", 0);

    private GlFunctionTable() {}

    /**
     * Makes OpenGL available on the current thread, which has to be the render thread.
     *
     * @param api its public static methods are the implementation, found by name. They have the parameters of the C
     *            functions, with every pointer and size as a long. It has to implement at least glGetError, glGetString
     *            and glGetIntegerv, because LWJGL reads the version with them.
     */
    public static GLCapabilities install(Class<?> api) {
        if (capabilities == null) {
            for (Method method : api.getMethods()) {
                if (Modifier.isStatic(method.getModifiers()) && method.getName().startsWith("gl")) {
                    if (ADDRESSES.put(method.getName(), new Implemented(method).address()) != null) {
                        throw new IllegalArgumentException("More than one method for " + method.getName());
                    }
                }
            }
            // Keeps LWJGL from loading the driver's OpenGL library, unless some other code already made it do so.
            Configuration.OPENGL_EXPLICIT_INIT.set(true);
            if (GL.getFunctionProvider() != null) GL.destroy();
            GL.create(new Provider());
            capabilities = GL.createCapabilities(GlFunctionTable::allFunctions);
            check(capabilities);
        } else {
            GL.setCapabilities(capabilities);
        }
        return capabilities;
    }

    private static final class Provider implements FunctionProvider {
        @Override
        public long getFunctionAddress(ByteBuffer name) {
            // The name ends with a zero byte.
            String text = memASCII(memAddress(name));
            // Not for WGL and GLX, which would need a real context.
            return text.startsWith("gl") && !text.startsWith("glX") ? addressOf(text) : NULL;
        }
    }

    private static long addressOf(String name) {
        return ADDRESSES.computeIfAbsent(name, n -> new Unsupported(n).address());
    }

    /**
     * Fills the whole table before LWJGL does. It would leave out the functions of newer versions than ours, and
     * calling one of those ends the process.
     */
    private static PointerBuffer allFunctions(int size) {
        PointerBuffer table = PointerBuffer.allocateDirect(size);
        ALIVE.add(table);
        int index = 0;
        for (Field field : GLCapabilities.class.getDeclaredFields()) {
            // LWJGL numbers the functions in the order of these fields.
            if (isFunction(field)) table.put(index++, addressOf(field.getName()));
        }
        long unknown = addressOf("(unknown function)");
        while (index < size) table.put(index++, unknown);
        return table;
    }

    private static boolean isFunction(Field field) {
        return field.getType() == long.class && !Modifier.isStatic(field.getModifiers()) && field.getName().startsWith("gl");
    }

    private static void check(GLCapabilities created) {
        try {
            for (Field field : GLCapabilities.class.getDeclaredFields()) {
                if (isFunction(field) && field.getLong(created) != addressOf(field.getName())) {
                    throw new IllegalStateException("Unexpected order of OpenGL functions at " + field.getName());
                }
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static FFICIF signature(Class<?> result, Class<?>... parameters) {
        List<Class<?>> key = new ArrayList<>(List.of(parameters));
        key.add(result);
        return SIGNATURES.computeIfAbsent(key, k -> {
            FFIType[] types = new FFIType[parameters.length];
            for (int i = 0; i < types.length; i++) types[i] = type(parameters[i]);
            return APIUtil.apiCreateCIF(LibFFI.FFI_DEFAULT_ABI, type(result), types);
        });
    }

    private static FFIType type(Class<?> type) {
        if (type == void.class) return LibFFI.ffi_type_void;
        if (type == boolean.class) return LibFFI.ffi_type_uint8;
        if (type == byte.class) return LibFFI.ffi_type_sint8;
        if (type == short.class) return LibFFI.ffi_type_sint16;
        if (type == int.class) return LibFFI.ffi_type_sint32;
        if (type == long.class) return LibFFI.ffi_type_pointer;
        if (type == float.class) return LibFFI.ffi_type_float;
        if (type == double.class) return LibFFI.ffi_type_double;
        throw new IllegalArgumentException("Not a type of an OpenGL function: " + type);
    }

    /** Calls a Java method. Nothing it throws may reach the native code. */
    private static final class Implemented implements CallbackI {
        private final String name;
        private final Class<?>[] parameters;
        private final Class<?> result;
        private final MethodHandle target;
        private boolean reported;

        private int calls;

        Implemented(Method method) {
            name = method.getName();
            parameters = method.getParameterTypes();
            result = method.getReturnType();
            try {
                target = MethodHandles.publicLookup().unreflect(method)
                        .asType(MethodType.genericMethodType(parameters.length))
                        .asSpreader(Object[].class, parameters.length);
            } catch (IllegalAccessException e) {
                throw new IllegalArgumentException("Not accessible: " + method, e);
            }
        }

        @Override
        public FFICIF getCallInterface() {
            return signature(result, parameters);
        }

        @Override
        public void callback(long ret, long args) {
            Object value = null;
            try {
                Object[] values = new Object[parameters.length];
                for (int i = 0; i < values.length; i++) {
                    values[i] = read(parameters[i], memGetAddress(args + (long) i * POINTER_SIZE));
                }
                value = target.invokeExact(values);
                if (calls < TRACED) {
                    calls++;
                    LOGGER.info("[OpenGL] {}{} = {}", name, Arrays.toString(values), value);
                }
            } catch (Throwable e) {
                if (!reported) {
                    reported = true;
                    LOGGER.error("The OpenGL call {} of a mod failed and is ignored", name, e);
                }
            }
            if (result == void.class) return;
            // Small integers are returned in a whole register.
            if (result == float.class) memPutFloat(ret, value instanceof Float f ? f : 0);
            else if (result == double.class) memPutDouble(ret, value instanceof Double d ? d : 0);
            else if (value instanceof Boolean b) memPutLong(ret, b ? 1 : 0);
            else memPutLong(ret, value instanceof Number n ? n.longValue() : 0);
        }

        private static Object read(Class<?> type, long address) {
            if (type == int.class) return memGetInt(address);
            if (type == long.class) return memGetAddress(address);
            if (type == float.class) return memGetFloat(address);
            if (type == double.class) return memGetDouble(address);
            if (type == boolean.class) return memGetByte(address) != 0;
            if (type == short.class) return memGetShort(address);
            return memGetByte(address);
        }
    }

    /** Ignores its parameters, which works for every signature because the caller cleans up. */
    private static final class Unsupported implements CallbackI {
        private final String name;
        private boolean reported;

        Unsupported(String name) {
            this.name = name;
        }

        @Override
        public FFICIF getCallInterface() {
            return signature(long.class);
        }

        @Override
        public void callback(long ret, long args) {
            memPutLong(ret, 0);
            if (reported) return;
            reported = true;
            LOGGER.warn("A mod calls {}, which Pyroclast does not support. The call is ignored.", name);
        }
    }
}
