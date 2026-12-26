package io.github.fernsehheft.pyroclast.mc1201.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.vulkan.VK10.*;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** An interned description of how one vertex buffer feeds the shader attributes. */
public final class VertexLayout {
	private static final Map<Key, VertexLayout> INTERNED = new HashMap<>();

	private record Key(int stride, String attributes) {}

	public final int id;
	public final int stride;
	/** Vulkan format per attribute location, or VK_FORMAT_UNDEFINED when disabled. */
	public final int[] formats;
	public final int[] offsets;

	private VertexLayout(int id, int stride, int[] formats, int[] offsets) {
		this.id = id;
		this.stride = stride;
		this.formats = formats;
		this.offsets = offsets;
	}

	static VertexLayout of(int stride, int[] formats, int[] offsets) {
		Key key = new Key(stride, Arrays.toString(formats) + Arrays.toString(offsets));
		return INTERNED.computeIfAbsent(key, k -> new VertexLayout(INTERNED.size(), stride, formats.clone(), offsets.clone()));
	}

	/**
	 * @param room bytes from the attribute to the end of the vertex; three-component
	 *             8 and 16 bit formats are widened when the padding allows it, since
	 *             drivers need not support them
	 */
	static int format(int components, int glType, boolean normalized, boolean integer, int room) {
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
			default -> throw new IllegalArgumentException("Unsupported vertex type 0x" + Integer.toHexString(glType));
		};
		if (glType == GL_FLOAT || glType == GL_INT || glType == GL_UNSIGNED_INT || normalized) return base;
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

	private static int pick(int components, int... formats) {
		return formats[components - 1];
	}
}
