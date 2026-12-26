package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.lwjgl.system.MemoryUtil.memAlloc;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Converts raw pixels from the layouts OpenGL accepts to that of a Vulkan format. */
final class PixelReader {
    private PixelReader() {}

    /** Returns memory that the caller has to free with memFree. */
    static ByteBuffer convert(byte[] data, String pixelFormat, String pixelType, PackFormat format, int pixels) {
        String order = pixelFormat.replace("_INTEGER", "");
        int[] source = switch (order) {
            case "RED" -> new int[] {0};
            case "RG" -> new int[] {0, 1};
            case "RGB" -> new int[] {0, 1, 2};
            case "BGR" -> new int[] {2, 1, 0};
            case "BGRA" -> new int[] {2, 1, 0, 3};
            case "RGBA" -> new int[] {0, 1, 2, 3};
            default -> throw new ShaderPackException("Unsupported pixel format " + pixelFormat);
        };
        int size = switch (pixelType) {
            case "UNSIGNED_BYTE", "BYTE" -> 1;
            case "UNSIGNED_SHORT", "SHORT", "HALF_FLOAT" -> 2;
            case "UNSIGNED_INT", "INT", "FLOAT" -> 4;
            default -> throw new ShaderPackException("Unsupported pixel type " + pixelType);
        };
        if ((long) pixels * source.length * size > data.length) throw new ShaderPackException("A raw texture has fewer pixels than its size says");
        int channels = Channels.count(format.vulkan());
        int width = format.size() / channels;
        ByteBuffer in = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer out = memAlloc(pixels * format.size());
        double[] values = new double[4];
        for (int p = 0; p < pixels; p++) {
            values[0] = values[1] = values[2] = 0;
            values[3] = 1;
            for (int c = 0; c < source.length; c++) values[source[c]] = read(in, pixelType, format.integer());
            if (Channels.isPacked(format.vulkan())) {
                out.putInt(Channels.pack(format.vulkan(), values));
                continue;
            }
            for (int c = 0; c < channels; c++) write(out, values[c], width, format.vulkan());
        }
        return out.flip();
    }

    private static double read(ByteBuffer in, String type, boolean integer) {
        return switch (type) {
            case "UNSIGNED_BYTE" -> (in.get() & 0xFF) / (integer ? 1.0 : 255.0);
            case "BYTE" -> integer ? in.get() : Math.max(-1, in.get() / 127.0);
            case "UNSIGNED_SHORT" -> (in.getShort() & 0xFFFF) / (integer ? 1.0 : 65535.0);
            case "SHORT" -> integer ? in.getShort() : Math.max(-1, in.getShort() / 32767.0);
            case "HALF_FLOAT" -> Half.toFloat(in.getShort());
            case "UNSIGNED_INT" -> (in.getInt() & 0xFFFFFFFFL) / (integer ? 1.0 : 4294967295.0);
            case "INT" -> integer ? in.getInt() : Math.max(-1, in.getInt() / 2147483647.0);
            default -> in.getFloat();
        };
    }

    private static void write(ByteBuffer out, double value, int width, int format) {
        switch (Channels.kind(format)) {
            case FLOAT -> {
                if (width == 2) out.putShort(Half.fromFloat((float) value));
                else out.putFloat((float) value);
            }
            case UNORM -> putInteger(out, Math.round(Math.max(0, Math.min(1, value)) * ((1L << width * 8) - 1)), width);
            case SNORM -> putInteger(out, Math.round(Math.max(-1, Math.min(1, value)) * ((1L << width * 8 - 1) - 1)), width);
            default -> putInteger(out, (long) value, width);
        }
    }

    private static void putInteger(ByteBuffer out, long value, int width) {
        if (width == 1) out.put((byte) value);
        else if (width == 2) out.putShort((short) value);
        else out.putInt((int) value);
    }
}
