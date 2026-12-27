package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL33.*;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.*;

import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkBufferViewCreateInfo;
import org.lwjgl.vulkan.VkFormatProperties;

/** What glTexBuffer attaches to a texture: a buffer that shaders read as an array of texels. */
final class TexelBuffer {
	private static final Map<Integer, Boolean> SUPPORTED = new HashMap<>();
	/** Zeros, for shaders that read a buffer nobody has set. By the first letter of the sampler type. */
	private static final Map<Character, Long> EMPTY = new HashMap<>();

	private final GlBuffer source;
	private final int format;
	private final long from;
	private final long length;

	private long view;
	private long viewedBuffer;
	private long viewedOffset;
	private long viewedSize;

	/** @param length in bytes, or -1 for everything */
	TexelBuffer(GlBuffer source, int internalFormat, long from, long length) {
		this.source = source;
		this.format = format(internalFormat);
		this.from = from;
		this.length = length;
	}

	/** Buffers have no filtering, so three components need no stand-in, unlike in images. */
	private static int format(int internalFormat) {
		return switch (internalFormat) {
			case GL_RGB32F -> VK_FORMAT_R32G32B32_SFLOAT;
			case GL_RGB32I -> VK_FORMAT_R32G32B32_SINT;
			case GL_RGB32UI -> VK_FORMAT_R32G32B32_UINT;
			default -> {
				PixelFormats.Storage storage = PixelFormats.storage(internalFormat);
				yield storage == null ? VK_FORMAT_UNDEFINED : storage.format();
			}
		};
	}

	private static int texelSize(int format) {
		return format == VK_FORMAT_R32G32B32_SFLOAT || format == VK_FORMAT_R32G32B32_SINT || format == VK_FORMAT_R32G32B32_UINT ? 12
			: PixelFormats.texelSize(format);
	}

	private static boolean supported(int format) {
		return SUPPORTED.computeIfAbsent(format, f -> {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				VkFormatProperties properties = VkFormatProperties.calloc(stack);
				vkGetPhysicalDeviceFormatProperties(Gpu.context().physicalDevice, f, properties);
				return (properties.bufferFeatures() & VK_FORMAT_FEATURE_UNIFORM_TEXEL_BUFFER_BIT) != 0;
			}
		});
	}

	/** The view of the current contents, or 0 if there are none. Not inside a render pass. */
	long view() {
		if (source == null || format == VK_FORMAT_UNDEFINED || !supported(format)) return 0;
		source.sync();
		int texel = texelSize(format);
		long size = Math.min(length < 0 ? Long.MAX_VALUE : length, source.size - from);
		size = Math.min(size / texel, Gpu.context().maxTexelBufferElements) * texel;
		if (source.buffer == 0 || size <= 0) {
			destroy();
			return 0;
		}
		long offset = source.offset + from;
		if (view != 0 && viewedBuffer == source.buffer && viewedOffset == offset && viewedSize == size) return view;
		destroy();
		view = create(source.buffer, format, viewedOffset = offset, viewedSize = size);
		viewedBuffer = source.buffer;
		return view;
	}

	private static long create(long buffer, int format, long offset, long size) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			LongBuffer p = stack.mallocLong(1);
			VulkanException.check(vkCreateBufferView(Gpu.device(), VkBufferViewCreateInfo.calloc(stack).sType$Default()
				.buffer(buffer).format(format).offset(offset).range(size), null, p), "vkCreateBufferView");
			return p.get(0);
		}
	}

	static long empty(String samplerType) {
		return EMPTY.computeIfAbsent(samplerType.charAt(0), kind -> {
			VulkanBuffer zeros = new VulkanBuffer(Gpu.context(), 256, VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT, VulkanBuffer.Memory.UPLOAD);
			memSet(zeros.mapped, 0, 256);
			return create(zeros.handle, kind == 'i' ? VK_FORMAT_R32G32B32A32_SINT : kind == 'u' ? VK_FORMAT_R32G32B32A32_UINT
				: VK_FORMAT_R32G32B32A32_SFLOAT, 0, 256);
		});
	}

	void destroy() {
		if (view == 0) return;
		long old = view;
		view = 0;
		Gpu.defer(() -> vkDestroyBufferView(Gpu.device(), old, null));
	}
}
