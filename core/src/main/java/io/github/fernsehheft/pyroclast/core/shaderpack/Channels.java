package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.lwjgl.vulkan.VK10.*;

/** What the parts of a pixel in a Vulkan format look like. */
final class Channels {
    enum Kind { FLOAT, UNORM, SNORM, INTEGER }

    private Channels() {}

    static boolean isPacked(int format) {
        return format == VK_FORMAT_A2B10G10R10_UNORM_PACK32 || format == VK_FORMAT_B10G11R11_UFLOAT_PACK32;
    }

    static int count(int format) {
        return switch (format) {
            case VK_FORMAT_R8_UNORM, VK_FORMAT_R8_SNORM, VK_FORMAT_R8_SINT, VK_FORMAT_R8_UINT, VK_FORMAT_R16_UNORM, VK_FORMAT_R16_SNORM, VK_FORMAT_R16_SFLOAT,
                    VK_FORMAT_R16_SINT, VK_FORMAT_R16_UINT, VK_FORMAT_R32_SFLOAT, VK_FORMAT_R32_SINT, VK_FORMAT_R32_UINT -> 1;
            case VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R16G16_UNORM, VK_FORMAT_R16G16_SNORM,
                    VK_FORMAT_R16G16_SFLOAT, VK_FORMAT_R16G16_SINT, VK_FORMAT_R16G16_UINT, VK_FORMAT_R32G32_SFLOAT, VK_FORMAT_R32G32_SINT,
                    VK_FORMAT_R32G32_UINT -> 2;
            default -> 4;
        };
    }

    static Kind kind(int format) {
        return switch (format) {
            case VK_FORMAT_R16_SFLOAT, VK_FORMAT_R16G16_SFLOAT, VK_FORMAT_R16G16B16A16_SFLOAT, VK_FORMAT_R32_SFLOAT, VK_FORMAT_R32G32_SFLOAT,
                    VK_FORMAT_R32G32B32A32_SFLOAT -> Kind.FLOAT;
            case VK_FORMAT_R8_UNORM, VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R16_UNORM, VK_FORMAT_R16G16_UNORM,
                    VK_FORMAT_R16G16B16A16_UNORM -> Kind.UNORM;
            case VK_FORMAT_R8_SNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8B8A8_SNORM, VK_FORMAT_R16_SNORM, VK_FORMAT_R16G16_SNORM,
                    VK_FORMAT_R16G16B16A16_SNORM -> Kind.SNORM;
            default -> Kind.INTEGER;
        };
    }

    static int pack(int format, double[] v) {
        if (format == VK_FORMAT_A2B10G10R10_UNORM_PACK32) {
            return unorm(v[0], 1023) | unorm(v[1], 1023) << 10 | unorm(v[2], 1023) << 20 | unorm(v[3], 3) << 30;
        }
        // Unsigned floats with 11 and 10 bits are halves without a sign and with a shorter mantissa.
        return small(v[0]) >> 4 | small(v[1]) >> 4 << 11 | small(v[2]) >> 5 << 22;
    }

    private static int unorm(double value, int max) {
        return (int) Math.round(Math.max(0, Math.min(1, value)) * max);
    }

    private static int small(double value) {
        return Half.fromFloat((float) Math.max(0, value)) & 0x7FFF;
    }
}
