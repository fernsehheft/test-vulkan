package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.vulkan.VK10.*;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.DestFactor;
import com.mojang.blaze3d.platform.SourceFactor;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;

/** Maps the game's rendering enums to Vulkan values. */
final class VulkanConst {
    static int format(TextureFormat format) {
        return switch (format) {
            case RGBA8 -> VK_FORMAT_R8G8B8A8_UNORM;
            case RED8 -> VK_FORMAT_R8_UNORM;
            case RED8I -> VK_FORMAT_R8_SINT;
            case DEPTH32 -> VK_FORMAT_D32_SFLOAT;
        };
    }

    static int imageUsage(int usage, TextureFormat format) {
        int result = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
        if ((usage & GpuTexture.USAGE_RENDER_ATTACHMENT) != 0) {
            result |= format.hasDepthAspect() ? VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT : VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
        }
        return result;
    }

    static int bufferUsage(int usage) {
        int result = VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
        // Programs of shader packs look at whole quads.
        if ((usage & GpuBuffer.USAGE_VERTEX) != 0) result |= VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
        if ((usage & GpuBuffer.USAGE_INDEX) != 0) result |= VK_BUFFER_USAGE_INDEX_BUFFER_BIT;
        if ((usage & GpuBuffer.USAGE_UNIFORM) != 0) result |= VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT;
        if ((usage & GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER) != 0) result |= VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT;
        return result;
    }

    static int topology(VertexFormat.Mode mode) {
        return switch (mode) {
            // LINES and QUADS are drawn as indexed triangles.
            case LINES, QUADS, TRIANGLES -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
            case DEBUG_LINES -> VK_PRIMITIVE_TOPOLOGY_LINE_LIST;
            case DEBUG_LINE_STRIP -> VK_PRIMITIVE_TOPOLOGY_LINE_STRIP;
            case POINTS -> VK_PRIMITIVE_TOPOLOGY_POINT_LIST;
            case TRIANGLE_STRIP -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
            case TRIANGLE_FAN -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_FAN;
        };
    }

    static int indexType(VertexFormat.IndexType type) {
        return type == VertexFormat.IndexType.SHORT ? VK_INDEX_TYPE_UINT16 : VK_INDEX_TYPE_UINT32;
    }

    /** @param roomForFour whether a fourth component would still be inside the vertex */
    /**
     * The first of several locations for an element whose floats are not aligned, or -1 for a normal element. The game's
     * line vertices are 23 bytes long; Vulkan only allows that for formats made of single bytes, so the shader puts
     * these floats together from four bytes each.
     */
    static int byteLocation(VertexFormat format, int element) {
        int next = format.getElements().size();
        for (int i = 0; i < format.getElements().size(); i++) {
            VertexFormatElement e = format.getElements().get(i);
            boolean split = e.type() == VertexFormatElement.Type.FLOAT && (format.getVertexSize() % 4 != 0 || format.getOffset(e) % 4 != 0);
            if (i == element) return split ? next : -1;
            if (split) next += e.count();
        }
        throw new IllegalArgumentException("No vertex element " + element);
    }

    static int vertexFormat(VertexFormatElement element, boolean roomForFour) {
        boolean normalized = element.usage() == VertexFormatElement.Usage.NORMAL || element.usage() == VertexFormatElement.Usage.COLOR;
        int count = element.count();
        // Three-component 8 and 16 bit formats are optional in Vulkan. Reading the
        // padding as a fourth component is harmless, because the shader ignores it.
        if (count == 3 && element.type().size() < 4 && roomForFour) count = 4;
        int[] formats = switch (element.type()) {
            case FLOAT -> new int[] {VK_FORMAT_R32_SFLOAT, VK_FORMAT_R32G32_SFLOAT, VK_FORMAT_R32G32B32_SFLOAT, VK_FORMAT_R32G32B32A32_SFLOAT};
            case UINT -> new int[] {VK_FORMAT_R32_UINT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32B32_UINT, VK_FORMAT_R32G32B32A32_UINT};
            case INT -> new int[] {VK_FORMAT_R32_SINT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32B32_SINT, VK_FORMAT_R32G32B32A32_SINT};
            case UBYTE -> normalized
                    ? new int[] {VK_FORMAT_R8_UNORM, VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8B8_UNORM, VK_FORMAT_R8G8B8A8_UNORM}
                    : new int[] {VK_FORMAT_R8_UINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R8G8B8_UINT, VK_FORMAT_R8G8B8A8_UINT};
            case BYTE -> normalized
                    ? new int[] {VK_FORMAT_R8_SNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8B8_SNORM, VK_FORMAT_R8G8B8A8_SNORM}
                    : new int[] {VK_FORMAT_R8_SINT, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8B8_SINT, VK_FORMAT_R8G8B8A8_SINT};
            case USHORT -> normalized
                    ? new int[] {VK_FORMAT_R16_UNORM, VK_FORMAT_R16G16_UNORM, VK_FORMAT_R16G16B16_UNORM, VK_FORMAT_R16G16B16A16_UNORM}
                    : new int[] {VK_FORMAT_R16_UINT, VK_FORMAT_R16G16_UINT, VK_FORMAT_R16G16B16_UINT, VK_FORMAT_R16G16B16A16_UINT};
            case SHORT -> normalized
                    ? new int[] {VK_FORMAT_R16_SNORM, VK_FORMAT_R16G16_SNORM, VK_FORMAT_R16G16B16_SNORM, VK_FORMAT_R16G16B16A16_SNORM}
                    : new int[] {VK_FORMAT_R16_SINT, VK_FORMAT_R16G16_SINT, VK_FORMAT_R16G16B16_SINT, VK_FORMAT_R16G16B16A16_SINT};
        };
        return formats[count - 1];
    }

    static int compareOp(DepthTestFunction function) {
        return switch (function) {
            case NO_DEPTH_TEST -> VK_COMPARE_OP_ALWAYS;
            case EQUAL_DEPTH_TEST -> VK_COMPARE_OP_EQUAL;
            case LEQUAL_DEPTH_TEST -> VK_COMPARE_OP_LESS_OR_EQUAL;
            case LESS_DEPTH_TEST -> VK_COMPARE_OP_LESS;
            case GREATER_DEPTH_TEST -> VK_COMPARE_OP_GREATER;
        };
    }

    static int blendFactor(SourceFactor factor) {
        return switch (factor) {
            case CONSTANT_ALPHA -> VK_BLEND_FACTOR_CONSTANT_ALPHA;
            case CONSTANT_COLOR -> VK_BLEND_FACTOR_CONSTANT_COLOR;
            case DST_ALPHA -> VK_BLEND_FACTOR_DST_ALPHA;
            case DST_COLOR -> VK_BLEND_FACTOR_DST_COLOR;
            case ONE -> VK_BLEND_FACTOR_ONE;
            case ONE_MINUS_CONSTANT_ALPHA -> VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_ALPHA;
            case ONE_MINUS_CONSTANT_COLOR -> VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_COLOR;
            case ONE_MINUS_DST_ALPHA -> VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA;
            case ONE_MINUS_DST_COLOR -> VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR;
            case ONE_MINUS_SRC_ALPHA -> VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
            case ONE_MINUS_SRC_COLOR -> VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
            case SRC_ALPHA -> VK_BLEND_FACTOR_SRC_ALPHA;
            case SRC_ALPHA_SATURATE -> VK_BLEND_FACTOR_SRC_ALPHA_SATURATE;
            case SRC_COLOR -> VK_BLEND_FACTOR_SRC_COLOR;
            case ZERO -> VK_BLEND_FACTOR_ZERO;
        };
    }

    static int blendFactor(DestFactor factor) {
        // Every destination factor also exists as a source factor.
        return blendFactor(SourceFactor.valueOf(factor.name()));
    }

    static int filter(FilterMode mode) {
        return mode == FilterMode.NEAREST ? VK_FILTER_NEAREST : VK_FILTER_LINEAR;
    }

    static int addressMode(AddressMode mode) {
        return mode == AddressMode.REPEAT ? VK_SAMPLER_ADDRESS_MODE_REPEAT : VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    }

    private VulkanConst() {}
}
