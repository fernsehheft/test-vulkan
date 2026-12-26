package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.*;

import java.util.Map;

/**
 * An OpenGL buffer format as a pack names it.
 *
 * @param opaque whether the OpenGL format has no alpha, so that reading it gives 1
 */
record PackFormat(int vulkan, boolean opaque, boolean integer) {
    private static final Map<String, Integer> FORMATS = Map.ofEntries(
            Map.entry("R8", VK_FORMAT_R8_UNORM), Map.entry("RG8", VK_FORMAT_R8G8_UNORM), Map.entry("RGB8", VK_FORMAT_R8G8B8A8_UNORM), Map.entry("RGBA8", VK_FORMAT_R8G8B8A8_UNORM),
            Map.entry("R8_SNORM", VK_FORMAT_R8_SNORM), Map.entry("RG8_SNORM", VK_FORMAT_R8G8_SNORM), Map.entry("RGB8_SNORM", VK_FORMAT_R8G8B8A8_SNORM), Map.entry("RGBA8_SNORM", VK_FORMAT_R8G8B8A8_SNORM),
            Map.entry("R16", VK_FORMAT_R16_UNORM), Map.entry("RG16", VK_FORMAT_R16G16_UNORM), Map.entry("RGB16", VK_FORMAT_R16G16B16A16_UNORM), Map.entry("RGBA16", VK_FORMAT_R16G16B16A16_UNORM),
            Map.entry("R16_SNORM", VK_FORMAT_R16_SNORM), Map.entry("RG16_SNORM", VK_FORMAT_R16G16_SNORM), Map.entry("RGB16_SNORM", VK_FORMAT_R16G16B16A16_SNORM), Map.entry("RGBA16_SNORM", VK_FORMAT_R16G16B16A16_SNORM),
            Map.entry("R16F", VK_FORMAT_R16_SFLOAT), Map.entry("RG16F", VK_FORMAT_R16G16_SFLOAT), Map.entry("RGB16F", VK_FORMAT_R16G16B16A16_SFLOAT), Map.entry("RGBA16F", VK_FORMAT_R16G16B16A16_SFLOAT),
            Map.entry("R32F", VK_FORMAT_R32_SFLOAT), Map.entry("RG32F", VK_FORMAT_R32G32_SFLOAT), Map.entry("RGB32F", VK_FORMAT_R32G32B32A32_SFLOAT), Map.entry("RGBA32F", VK_FORMAT_R32G32B32A32_SFLOAT),
            Map.entry("R3_G3_B2", VK_FORMAT_R8G8B8A8_UNORM), Map.entry("RGB5_A1", VK_FORMAT_R8G8B8A8_UNORM), Map.entry("RGBA2", VK_FORMAT_R8G8B8A8_UNORM), Map.entry("RGBA4", VK_FORMAT_R8G8B8A8_UNORM),
            Map.entry("RGB10_A2", VK_FORMAT_A2B10G10R10_UNORM_PACK32), Map.entry("R11F_G11F_B10F", VK_FORMAT_B10G11R11_UFLOAT_PACK32), Map.entry("RGB9_E5", VK_FORMAT_R16G16B16A16_SFLOAT),
            Map.entry("R8I", VK_FORMAT_R8_SINT), Map.entry("RG8I", VK_FORMAT_R8G8_SINT), Map.entry("RGBA8I", VK_FORMAT_R8G8B8A8_SINT),
            Map.entry("R8UI", VK_FORMAT_R8_UINT), Map.entry("RG8UI", VK_FORMAT_R8G8_UINT), Map.entry("RGBA8UI", VK_FORMAT_R8G8B8A8_UINT),
            Map.entry("R16I", VK_FORMAT_R16_SINT), Map.entry("RG16I", VK_FORMAT_R16G16_SINT), Map.entry("RGBA16I", VK_FORMAT_R16G16B16A16_SINT),
            Map.entry("R16UI", VK_FORMAT_R16_UINT), Map.entry("RG16UI", VK_FORMAT_R16G16_UINT), Map.entry("RGBA16UI", VK_FORMAT_R16G16B16A16_UINT),
            Map.entry("R32I", VK_FORMAT_R32_SINT), Map.entry("RG32I", VK_FORMAT_R32G32_SINT), Map.entry("RGBA32I", VK_FORMAT_R32G32B32A32_SINT),
            Map.entry("R32UI", VK_FORMAT_R32_UINT), Map.entry("RG32UI", VK_FORMAT_R32G32_UINT), Map.entry("RGBA32UI", VK_FORMAT_R32G32B32A32_UINT));

    /** Unknown names mean RGBA8, as in OptiFine. */
    static PackFormat of(String name) {
        String key = name.strip().toUpperCase(java.util.Locale.ROOT);
        Integer format = FORMATS.get(key);
        if (format == null) return new PackFormat(VK_FORMAT_R8G8B8A8_UNORM, false, false);
        boolean opaque = key.startsWith("RGB") && !key.startsWith("RGBA") && !key.contains("_A");
        return new PackFormat(format, opaque, key.endsWith("I"));
    }

    /** Bytes per pixel, for uploads of raw textures. */
    int size() {
        return switch (vulkan) {
            case VK_FORMAT_R8_UNORM, VK_FORMAT_R8_SNORM, VK_FORMAT_R8_SINT, VK_FORMAT_R8_UINT -> 1;
            case VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R16_UNORM, VK_FORMAT_R16_SNORM,
                    VK_FORMAT_R16_SFLOAT, VK_FORMAT_R16_SINT, VK_FORMAT_R16_UINT -> 2;
            case VK_FORMAT_R16G16B16A16_UNORM, VK_FORMAT_R16G16B16A16_SNORM, VK_FORMAT_R16G16B16A16_SFLOAT, VK_FORMAT_R16G16B16A16_SINT,
                    VK_FORMAT_R16G16B16A16_UINT, VK_FORMAT_R32G32_SFLOAT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32_UINT -> 8;
            case VK_FORMAT_R32G32B32A32_SFLOAT, VK_FORMAT_R32G32B32A32_SINT, VK_FORMAT_R32G32B32A32_UINT -> 16;
            default -> 4;
        };
    }
}
