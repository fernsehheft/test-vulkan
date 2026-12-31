package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL33.*;
import static org.lwjgl.vulkan.VK10.*;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** An interned description of how vertex buffers feed the shader attributes. */
public final class VertexLayout {
	private static final Map<Key, VertexLayout> INTERNED = new HashMap<>();

	private record Key(String attributes) {}

	public final int id;
	/** Bytes per vertex in the first buffer. */
	public final int stride;
	/** Stride and instance divisor per buffer. */
	public final int[] strides;
	public final int[] divisors;
	/** Vulkan format per attribute location, or VK_FORMAT_UNDEFINED when disabled. */
	public final int[] formats;
	public final int[] offsets;
	/** Index of the buffer per attribute location. */
	public final int[] bindings;

	private VertexLayout(int id, int[] formats, int[] offsets, int[] bindings, int[] strides, int[] divisors) {
		this.id = id;
		this.stride = strides.length > 0 ? strides[0] : 0;
		this.strides = strides;
		this.divisors = divisors;
		this.bindings = bindings;
		this.formats = formats;
		this.offsets = offsets;
	}

	static VertexLayout of(int[] formats, int[] offsets, int[] bindings, int[] strides, int[] divisors) {
		Key key = new Key(Arrays.toString(formats) + Arrays.toString(offsets) + Arrays.toString(bindings)
			+ Arrays.toString(strides) + Arrays.toString(divisors));
		return INTERNED.computeIfAbsent(key, k -> new VertexLayout(INTERNED.size(), formats, offsets, bindings, strides, divisors));
	}

	/** Bytes of one attribute. */
	static int size(int components, int glType) {
		if (glType == GL_UNSIGNED_INT_2_10_10_10_REV || glType == GL_INT_2_10_10_10_REV) return 4;
		int bytes = glType == GL_BYTE || glType == GL_UNSIGNED_BYTE ? 1 : glType == GL_SHORT || glType == GL_UNSIGNED_SHORT || glType == GL_HALF_FLOAT ? 2
			: glType == GL_DOUBLE ? 8 : 4;
		return bytes * (components == GL_BGRA ? 4 : components);
	}

	/**
	 * @param room bytes from the attribute to the end of the vertex; three-component
	 *             8 and 16 bit formats are widened when the padding allows it, since
	 *             drivers need not support them
	 * @return VK_FORMAT_UNDEFINED when the format is not supported
	 */
	static int format(int components, int glType, boolean normalized, boolean integer, int room) {
		if (components == GL_BGRA) return glType == GL_UNSIGNED_BYTE ? VK_FORMAT_B8G8R8A8_UNORM : VK_FORMAT_UNDEFINED;
		if (components < 1 || components > 4) return VK_FORMAT_UNDEFINED;
		if (components == 3 && glType != GL_FLOAT && glType != GL_INT && glType != GL_UNSIGNED_INT) {
			int bytes = glType == GL_BYTE || glType == GL_UNSIGNED_BYTE ? 1 : 2;
			if (room >= 4 * bytes) components = 4;
		}
		int base = switch (glType) {
			case GL_FLOAT -> pick(components, VK_FORMAT_R32_SFLOAT, VK_FORMAT_R32G32_SFLOAT, VK_FORMAT_R32G32B32_SFLOAT, VK_FORMAT_R32G32B32A32_SFLOAT);
			case GL_INT -> pick(components, VK_FORMAT_R32_SINT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32B32_SINT, VK_FORMAT_R32G32B32A32_SINT);
			case GL_UNSIGNED_INT -> pick(components, VK_FORMAT_R32_UINT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32B32_UINT, VK_FORMAT_R32G32B32A32_UINT);
			case GL_UNSIGNED_BYTE -> pick(components, VK_FORMAT_R8_UNORM, VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8B8_UNORM, VK_FORMAT_R8G8B8A8_UNORM);
			case GL_BYTE -> pick(components, VK_FORMAT_R8_SNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8B8_SNORM, VK_FORMAT_R8G8B8A8_SNORM);
			case GL_UNSIGNED_SHORT -> pick(components, VK_FORMAT_R16_UNORM, VK_FORMAT_R16G16_UNORM, VK_FORMAT_R16G16B16_UNORM, VK_FORMAT_R16G16B16A16_UNORM);
			case GL_SHORT -> pick(components, VK_FORMAT_R16_SNORM, VK_FORMAT_R16G16_SNORM, VK_FORMAT_R16G16B16_SNORM, VK_FORMAT_R16G16B16A16_SNORM);
			case GL_HALF_FLOAT -> pick(components, VK_FORMAT_R16_SFLOAT, VK_FORMAT_R16G16_SFLOAT, VK_FORMAT_R16G16B16_SFLOAT, VK_FORMAT_R16G16B16A16_SFLOAT);
			case GL_UNSIGNED_INT_2_10_10_10_REV -> normalized ? VK_FORMAT_A2B10G10R10_UNORM_PACK32 : VK_FORMAT_UNDEFINED;
			case GL_INT_2_10_10_10_REV -> normalized ? VK_FORMAT_A2B10G10R10_SNORM_PACK32 : VK_FORMAT_UNDEFINED;
			default -> VK_FORMAT_UNDEFINED;
		};
		if (base == VK_FORMAT_UNDEFINED || glType == GL_HALF_FLOAT || glType == GL_FLOAT || glType == GL_INT || glType == GL_UNSIGNED_INT || normalized) return base;
		// Vulkan orders each family UNORM, SNORM, USCALED, SSCALED, UINT, SINT, so
		// unsigned types move from UNORM and signed ones from SNORM by the same step.
		return base + (integer ? 4 : 2);
	}

	/** Whether shaders see the values of this format as integers. */
	static boolean isInteger(int format) {
		return switch (format) {
			case VK_FORMAT_R8_UINT, VK_FORMAT_R8_SINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8B8_UINT, VK_FORMAT_R8G8B8_SINT,
				VK_FORMAT_R8G8B8A8_UINT, VK_FORMAT_R8G8B8A8_SINT, VK_FORMAT_R16_UINT, VK_FORMAT_R16_SINT, VK_FORMAT_R16G16_UINT, VK_FORMAT_R16G16_SINT,
				VK_FORMAT_R16G16B16_UINT, VK_FORMAT_R16G16B16_SINT, VK_FORMAT_R16G16B16A16_UINT, VK_FORMAT_R16G16B16A16_SINT,
				VK_FORMAT_R32_UINT, VK_FORMAT_R32_SINT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32B32_UINT, VK_FORMAT_R32G32B32_SINT,
				VK_FORMAT_R32G32B32A32_UINT, VK_FORMAT_R32G32B32A32_SINT -> true;
			default -> false;
		};
	}

	/** The prefix of GLSL vectors for the values of this format: "" for float, "i" or "u". */
	static String kind(int format) {
		if (!isInteger(format)) return "";
		return switch (format) {
			case VK_FORMAT_R8_UINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R8G8B8_UINT, VK_FORMAT_R8G8B8A8_UINT,
				VK_FORMAT_R16_UINT, VK_FORMAT_R16G16_UINT, VK_FORMAT_R16G16B16_UINT, VK_FORMAT_R16G16B16A16_UINT,
				VK_FORMAT_R32_UINT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32B32_UINT, VK_FORMAT_R32G32B32A32_UINT -> "u";
			default -> "i";
		};
	}

	private static int pick(int components, int... formats) {
		return formats[components - 1];
	}
}
