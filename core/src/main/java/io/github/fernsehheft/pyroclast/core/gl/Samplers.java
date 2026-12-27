package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL14.GL_MIRRORED_REPEAT;
import static org.lwjgl.vulkan.VK10.*;

import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkSamplerCreateInfo;

/** Vulkan samplers for OpenGL texture parameters. There are few combinations, so they live forever. */
final class Samplers {
	private static final Map<Key, Long> CACHE = new HashMap<>();

	private record Key(int min, int mag, int wrapS, int wrapT, int wrapR, int minLod, int maxLod, float bias) {}

	private Samplers() {}

	static long get(int min, int mag, int wrapS, int wrapT, int wrapR, int minLod, int maxLod, float bias) {
		return CACHE.computeIfAbsent(new Key(min, mag, wrapS, wrapT, wrapR, minLod, maxLod, bias), Samplers::create);
	}

	private static long create(Key k) {
		boolean mipmapped = k.min != GL_NEAREST && k.min != GL_LINEAR;
		boolean minLinear = k.min == GL_LINEAR || k.min == GL_LINEAR_MIPMAP_NEAREST || k.min == GL_LINEAR_MIPMAP_LINEAR;
		boolean mipLinear = k.min == GL_NEAREST_MIPMAP_LINEAR || k.min == GL_LINEAR_MIPMAP_LINEAR;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkSamplerCreateInfo info = VkSamplerCreateInfo.calloc(stack).sType$Default()
				.magFilter(k.mag == GL_LINEAR ? VK_FILTER_LINEAR : VK_FILTER_NEAREST)
				.minFilter(minLinear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST)
				.mipmapMode(mipLinear ? VK_SAMPLER_MIPMAP_MODE_LINEAR : VK_SAMPLER_MIPMAP_MODE_NEAREST)
				.addressModeU(wrap(k.wrapS)).addressModeV(wrap(k.wrapT)).addressModeW(wrap(k.wrapR))
				.mipLodBias(k.bias).maxAnisotropy(1)
				// 0.25 keeps the choice between the two filters while staying on level 0,
				// as the Vulkan specification suggests for OpenGL's mipmap-less filters.
				.minLod(mipmapped ? k.minLod : 0).maxLod(mipmapped ? k.maxLod : 0.25f)
				.borderColor(VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK);
			LongBuffer p = stack.mallocLong(1);
			VulkanException.check(vkCreateSampler(Gpu.device(), info, null, p), "create sampler");
			return p.get(0);
		}
	}

	private static int wrap(int mode) {
		return switch (mode) {
			case GL_REPEAT -> VK_SAMPLER_ADDRESS_MODE_REPEAT;
			case GL_MIRRORED_REPEAT -> VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT;
			case GL_CLAMP_TO_EDGE, GL_CLAMP -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
			default -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER;
		};
	}
}
