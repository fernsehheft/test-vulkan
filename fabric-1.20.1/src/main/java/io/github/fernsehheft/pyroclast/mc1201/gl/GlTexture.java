package io.github.fernsehheft.pyroclast.mc1201.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.core.VulkanImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkClearDepthStencilValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageSubresourceRange;

/**
 * A 2D texture object. The Vulkan image is created on glTexImage2D, and its
 * layout is tracked in command stream order.
 */
public final class GlTexture {
	private static final int DEPTH_FORMAT = VK_FORMAT_D32_SFLOAT;

	final int name;
	int width;
	int height;
	int levels;
	int format = VK_FORMAT_UNDEFINED;
	/** Components the caller sees; RGB is stored as RGBA because RGB8 images are rarely supported. */
	private int components;
	VulkanImage image;
	/** All mip levels, for sampling. */
	long view;
	/** Only level 0, for rendering. Equal to {@link #view} without mipmaps. */
	long attachmentView;
	/** Frame whose main command buffer last used this image. */
	long usedInFrame = -1;
	/** Framebuffer holding a clear of this image that is not recorded yet. */
	GlFramebuffer pendingClear;

	private int minFilter = GL_NEAREST_MIPMAP_LINEAR;
	private int magFilter = GL_LINEAR;
	private int wrapS = GL_REPEAT;
	private int wrapT = GL_REPEAT;
	private int maxLevel = 1000;
	private int minLod = -1000;
	private int maxLod = 1000;
	private float lodBias;
	private long sampler;

	/** Regions written since the last transfer barrier: level, x0, y0, x1, y1. */
	private int[] written = new int[40];
	private int writtenCount;

	GlTexture(int name) {
		this.name = name;
	}

	boolean isDepth() {
		return format == DEPTH_FORMAT;
	}

	int aspect() {
		return isDepth() ? VK_IMAGE_ASPECT_DEPTH_BIT : VK_IMAGE_ASPECT_COLOR_BIT;
	}

	void parameter(int parameter, float value) {
		int v = (int) value;
		switch (parameter) {
			case GL_TEXTURE_MIN_FILTER -> minFilter = v;
			case GL_TEXTURE_MAG_FILTER -> magFilter = v;
			case GL_TEXTURE_WRAP_S -> wrapS = v;
			case GL_TEXTURE_WRAP_T -> wrapT = v;
			case GL_TEXTURE_MAX_LEVEL -> maxLevel = v;
			case GL_TEXTURE_MIN_LOD -> minLod = v;
			case GL_TEXTURE_MAX_LOD -> maxLod = v;
			case 0x8501 /* GL_TEXTURE_LOD_BIAS */ -> lodBias = value;
			default -> {
				return; // Depth compare mode NONE and the like match Vulkan's default.
			}
		}
		sampler = 0;
	}

	long sampler() {
		if (sampler == 0) {
			sampler = Samplers.get(minFilter, magFilter, wrapS, wrapT, Math.max(0, minLod), Math.min(maxLod, maxLevel), lodBias);
		}
		return sampler;
	}

	void allocate(int level, int internalFormat, int width, int height) {
		if (level > 0) {
			if (level < levels) return;
			if (image == null) return;
			// A level beyond the expected count: start over with a full chain.
			create(this.format, this.components, this.width, this.height, fullChain(this.width, this.height));
			return;
		}
		int components = switch (internalFormat) {
			case GL_RED, GL_R8 -> 1;
			case GL_RG, GL_RG8 -> 2;
			case GL_RGB, GL_RGB8 -> 3;
			default -> 4;
		};
		int format = switch (internalFormat) {
			case GL_DEPTH_COMPONENT, GL_DEPTH_COMPONENT16, GL_DEPTH_COMPONENT24, GL_DEPTH_COMPONENT32F,
				GL_DEPTH_STENCIL, GL_DEPTH24_STENCIL8 -> DEPTH_FORMAT;
			case GL_RED, GL_R8 -> VK_FORMAT_R8_UNORM;
			case GL_RG, GL_RG8 -> VK_FORMAT_R8G8_UNORM;
			case GL_RGBA16F -> VK_FORMAT_R16G16B16A16_SFLOAT;
			case GL_RGB, GL_RGB8, GL_RGBA, GL_RGBA8 -> VK_FORMAT_R8G8B8A8_UNORM;
			default -> throw new IllegalArgumentException("Unsupported texture format 0x" + Integer.toHexString(internalFormat));
		};
		int levels = maxLevel >= 1000 ? 1 : Math.min(maxLevel + 1, fullChain(width, height));
		if (image != null && width == this.width && height == this.height && format == this.format
			&& components == this.components && levels == this.levels) {
			return;
		}
		create(format, components, width, height, levels);
	}

	private static int fullChain(int width, int height) {
		return 32 - Integer.numberOfLeadingZeros(Math.max(width, height));
	}

	private void create(int format, int components, int width, int height, int levels) {
		destroy();
		this.format = format;
		this.components = components;
		this.width = width;
		this.height = height;
		this.levels = levels;
		int usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT
			| (isDepth() ? VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT : VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT);
		image = new VulkanImage(Gpu.context(), format, width, height, 1, levels, usage, false);
		view = image.createView(VK_IMAGE_VIEW_TYPE_2D, 0, levels);
		attachmentView = levels == 1 ? view : image.createView(VK_IMAGE_VIEW_TYPE_2D, 0, 1);

		// Undefined contents would show up as noise where OpenGL drivers give zeros.
		VkCommandBuffer cmd = Gpu.uploadCmd();
		prepareWrite(cmd);
		try (MemoryStack stack = stackPush()) {
			VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack).set(aspect(), 0, levels, 0, 1);
			if (isDepth()) {
				vkCmdClearDepthStencilImage(cmd, image.handle, image.layout(), VkClearDepthStencilValue.calloc(stack).depth(1), range);
			} else {
				vkCmdClearColorImage(cmd, image.handle, image.layout(), VkClearColorValue.calloc(stack), range);
			}
		}
		for (int i = 0; i < levels; i++) addWritten(i, 0, 0, Math.max(1, width >> i), Math.max(1, height >> i));
	}

	void destroy() {
		if (pendingClear != null) pendingClear.dropClear();
		if (image == null) return;
		VulkanImage image = this.image;
		long view = this.view;
		long attachmentView = this.attachmentView;
		Gpu.defer(() -> {
			if (attachmentView != view) vkDestroyImageView(Gpu.device(), attachmentView, null);
			vkDestroyImageView(Gpu.device(), view, null);
			image.destroy();
		});
		this.image = null;
		this.view = this.attachmentView = 0;
		usedInFrame = -1;
		writtenCount = 0;
	}

	/**
	 * The command buffer in which this image may be touched outside a render pass
	 * right now. An image the frame has not drawn with yet goes through the upload
	 * buffer, which runs first, so that no render pass has to be interrupted.
	 */
	VkCommandBuffer transferCmd() {
		if (usedInFrame != Gpu.frame()) return Gpu.uploadCmd();
		RenderPasses.end();
		return Gpu.mainCmd();
	}

	/** Makes the image readable by shaders in the main command buffer. */
	void useAsSampled() {
		if (pendingClear != null) pendingClear.flushClear();
		if (image.layout() != VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
			transition(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
				VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_READ_BIT);
		}
		usedInFrame = Gpu.frame();
	}

	/** Makes the image ready for a new render pass, ordered after any earlier pass that wrote it. */
	void useAsAttachment() {
		if (isDepth()) {
			transition(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL,
				VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
				VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
		} else {
			transition(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
				VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT);
		}
		usedInFrame = Gpu.frame();
	}

	private void transition(int layout, long stages, long access) {
		image.transition(transferCmd(), layout, stages, access);
		writtenCount = 0;
	}

	void prepareWrite(VkCommandBuffer cmd) {
		image.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT);
		writtenCount = 0;
	}

	void prepareRead(VkCommandBuffer cmd) {
		image.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
		writtenCount = 0;
	}

	private void addWritten(int level, int x, int y, int w, int h) {
		if (writtenCount + 5 > written.length) written = java.util.Arrays.copyOf(written, written.length * 2);
		written[writtenCount++] = level;
		written[writtenCount++] = x;
		written[writtenCount++] = y;
		written[writtenCount++] = x + w;
		written[writtenCount++] = y + h;
	}

	private boolean overlapsWritten(int level, int x, int y, int w, int h) {
		for (int i = 0; i < writtenCount; i += 5) {
			if (written[i] == level && x < written[i + 3] && x + w > written[i + 1] && y < written[i + 4] && y + h > written[i + 2]) return true;
		}
		return false;
	}

	/**
	 * glTexSubImage2D. {@code pixels} already points at the first pixel to read and
	 * {@code rowPixels} is the distance between rows in pixels.
	 */
	void upload(int level, int x, int y, int w, int h, int sourceComponents, long pixels, int rowPixels, int alignment) {
		if (w <= 0 || h <= 0) return;
		if (image == null || level >= levels) throw new IllegalStateException("Upload to missing level " + level + " of texture " + name);
		if (pendingClear != null) pendingClear.flushClear();
		int stored = components == 3 ? 4 : components;
		int sourceRow = GlslTranslator.align(rowPixels * sourceComponents, alignment);
		long target = Gpu.stream((long) w * h * stored, 16);
		copyPixels(pixels, sourceRow, sourceComponents, target, stored, w, h, components == 3);

		VkCommandBuffer cmd = transferCmd();
		if (image.layout() != VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL || overlapsWritten(level, x, y, w, h)) prepareWrite(cmd);
		addWritten(level, x, y, w, h);
		try (MemoryStack stack = stackPush()) {
			VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack).bufferOffset(Gpu.streamOffset());
			copy.imageSubresource().set(aspect(), level, 0, 1);
			copy.imageOffset().set(x, y, 0);
			copy.imageExtent().set(w, h, 1);
			vkCmdCopyBufferToImage(cmd, Gpu.streamBuffer(), image.handle, image.layout(), copy);
		}
	}

	private static void copyPixels(long source, int sourceRow, int from, long target, int to, int w, int h, boolean opaque) {
		if (from == to && !opaque) {
			long row = (long) w * to;
			if (sourceRow == row) {
				memCopy(source, target, row * h);
			} else {
				for (int y = 0; y < h; y++) memCopy(source + (long) y * sourceRow, target + y * row, row);
			}
			return;
		}
		for (int y = 0; y < h; y++) {
			long s = source + (long) y * sourceRow;
			for (int x = 0; x < w; x++, s += from, target += to) {
				for (int c = 0; c < to; c++) {
					byte value = c == 3 && opaque ? (byte) 0xFF : c < from ? memGetByte(s + c) : c == 3 ? (byte) 0xFF : 0;
					memPutByte(target + c, value);
				}
			}
		}
	}

	/** glGetTexImage and glReadPixels: waits for the GPU and copies the region out. */
	void download(int level, int x, int y, int w, int h, int targetComponents, boolean asDepthBytes, long target, int alignment) {
		if (pendingClear != null) pendingClear.flushClear();
		int stored = isDepth() ? 4 : components == 3 ? 4 : components;
		long size = (long) w * h * stored;
		VulkanBuffer readback = new VulkanBuffer(Gpu.context(), size, VK_BUFFER_USAGE_TRANSFER_DST_BIT, VulkanBuffer.Memory.READBACK);
		try (MemoryStack stack = stackPush()) {
			RenderPasses.end();
			usedInFrame = Gpu.frame();
			prepareRead(Gpu.mainCmd());
			VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack);
			copy.imageSubresource().set(aspect(), level, 0, 1);
			copy.imageOffset().set(x, y, 0);
			copy.imageExtent().set(w, h, 1);
			vkCmdCopyImageToBuffer(Gpu.mainCmd(), image.handle, image.layout(), readback.handle, copy);
			Gpu.submitAndWait();
			readback.invalidate(0, size);
			long source = readback.mapped;
			int row = GlslTranslator.align(w * targetComponents, alignment);
			for (int j = 0; j < h; j++) {
				long s = source + (long) j * w * stored;
				long t = target + (long) j * row;
				for (int i = 0; i < w; i++, s += stored, t += targetComponents) {
					if (asDepthBytes) {
						memPutByte(t, (byte) Math.round(Math.max(0, Math.min(1, memGetFloat(s))) * 255));
						continue;
					}
					for (int c = 0; c < targetComponents; c++) {
						memPutByte(t + c, c < stored ? memGetByte(s + c) : c == 3 ? (byte) 0xFF : 0);
					}
				}
			}
		} finally {
			readback.destroy();
		}
	}
}
