package io.github.fernsehheft.pyroclast.core.shaderpack;

/** Floats with 16 bits. Java 20 has this built in. */
final class Half {
    private Half() {}

    static float toFloat(short bits) {
        int sign = (bits & 0x8000) << 16;
        int exponent = bits >> 10 & 0x1F;
        int mantissa = bits & 0x3FF;
        if (exponent == 0) return (sign == 0 ? 1 : -1) * mantissa * 0x1p-24f;
        if (exponent == 31) return Float.intBitsToFloat(sign | 0x7F800000 | mantissa << 13);
        return Float.intBitsToFloat(sign | exponent + 112 << 23 | mantissa << 13);
    }

    static short fromFloat(float value) {
        int sign = Float.floatToRawIntBits(value) >>> 16 & 0x8000;
        float size = Math.abs(value);
        if (Float.isNaN(value)) return (short) (sign | 0x7E00);
        if (size >= 65520) return (short) (sign | 0x7C00);
        if (size < 0x1p-14f) return (short) (sign | Math.round(size * 0x1p24f));
        // Rounding may carry into the exponent, which is right.
        int bits = Float.floatToRawIntBits(size) - (112 << 23);
        return (short) (sign | bits + 0x1000 >> 13);
    }
}
