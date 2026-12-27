package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL33.*;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import io.github.fernsehheft.pyroclast.core.VulkanImage;
import java.nio.LongBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkClearDepthStencilValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkImageSubresourceRange;
import org.lwjgl.vulkan.VkImageViewCreateInfo;

/**
 * A 2D texture or renderbuffer object. The Vulkan image is created on glTexImage2D, and its
 * layout is tracked in command stream order.
 */
public final class GlTexture {
	private static final int[] IDENTITY = {GL_RED, GL_GREEN, GL_BLUE, GL_ALPHA};

	final int name;
	int width;
	int height;
	int levels;
	int format = VK_FORMAT_UNDEFINED;
	private PixelFormats.Storage storage;
	/** The format the caller asked for. */
	int internalFormat;
	VulkanImage image;
	/** All mip levels, for sampling. */
	long view;
	/** Views for rendering, one per level, created on demand. */
	private long[] attachmentViews = {};
	/** The image belongs to someone else, who may use it at any time while no OpenGL work is going on. */
	private boolean adopted;
	private int[] swizzle = IDENTITY;
	/** Frame whose main command buffer last used this image. */
	long usedInFrame = -1;
	/** Contents of a buffer texture, or null. */
	TexelBuffer texels;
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
		return format == VK_FORMAT_D32_SFLOAT || hasStencil();
	}

	boolean hasStencil() {
		return format == VK_FORMAT_D32_SFLOAT_S8_UINT;
	}

	/** Components the caller sees. */
	int components() {
		return storage == null ? 0 : storage.components();
	}

	/** What copies read and write. */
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
			case GL_TEXTURE_LOD_BIAS -> lodBias = value;
			case GL_TEXTURE_SWIZZLE_R, GL_TEXTURE_SWIZZLE_G, GL_TEXTURE_SWIZZLE_B, GL_TEXTURE_SWIZZLE_A -> {
				if (swizzle[parameter - GL_TEXTURE_SWIZZLE_R] == v) return;
				swizzle = swizzle.clone();
				swizzle[parameter - GL_TEXTURE_SWIZZLE_R] = v;
				if (image != null) {
					long old = view;
					Gpu.defer(() -> vkDestroyImageView(Gpu.device(), old, null));
					view = createSampledView();
				}
			}
			default -> {
				return; // Depth compare mode NONE and the like match Vulkan's default.
			}
		}
		sampler = 0;
	}

	int parameter(int parameter) {
		return switch (parameter) {
			case GL_TEXTURE_MIN_FILTER -> minFilter;
			case GL_TEXTURE_MAG_FILTER -> magFilter;
			case GL_TEXTURE_WRAP_S -> wrapS;
			case GL_TEXTURE_WRAP_T -> wrapT;
			case GL_TEXTURE_WRAP_R -> GL_REPEAT;
			case GL_TEXTURE_MAX_LEVEL -> maxLevel;
			case GL_TEXTURE_MIN_LOD -> minLod;
			case GL_TEXTURE_MAX_LOD -> maxLod;
			case GL_TEXTURE_COMPARE_FUNC -> GL_LEQUAL;
			case GL_TEXTURE_SWIZZLE_R, GL_TEXTURE_SWIZZLE_G, GL_TEXTURE_SWIZZLE_B, GL_TEXTURE_SWIZZLE_A -> swizzle[parameter - GL_TEXTURE_SWIZZLE_R];
			default -> 0;
		};
	}

	long sampler() {
		if (sampler == 0) {
			sampler = Samplers.get(minFilter, magFilter, wrapS, wrapT, Math.max(0, minLod), Math.min(maxLod, maxLevel), lodBias);
		}
		return sampler;
	}

	void allocate(int level, int internalFormat, int width, int height) {
		if (adopted) return;
		if (level > 0) {
			if (level >= levels && image != null) resizeChain(fullChain(this.width, this.height));
			return;
		}
		allocateLevels(internalFormat, width, height, maxLevel >= 1000 ? 1 : Math.min(maxLevel + 1, fullChain(width, height)));
	}

	void allocateLevels(int internalFormat, int width, int height, int levels) {
		if (adopted) return;
		PixelFormats.Storage storage = PixelFormats.storage(internalFormat);
		if (storage == null) throw new IllegalArgumentException("Unsupported texture format 0x" + Integer.toHexString(internalFormat));
		if (image != null && width == this.width && height == this.height && internalFormat == this.internalFormat && levels == this.levels) return;
		destroy();
		this.internalFormat = internalFormat;
		this.storage = storage;
		create(storage.format(), width, height, levels);
	}

	/** Gives the texture another number of levels and keeps the first one. */
	private void resizeChain(int levels) {
		if (levels == this.levels) return;
		if (pendingClear != null) pendingClear.flushClear();
		VulkanImage old = image;
		long oldView = view;
		long[] oldViews = attachmentViews;
		image = null;
		create(format, width, height, levels);
		RenderPasses.end();
		VkCommandBuffer cmd = Gpu.mainCmd();
		old.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
		prepareWrite(cmd);
		usedInFrame = Gpu.frame();
		try (MemoryStack stack = stackPush()) {
			blit(cmd, stack, old, old.layout(), 0, image, image.layout(), 0, width, height, width, height, VK_FILTER_NEAREST);
		}
		Gpu.defer(() -> {
			destroyViews(oldView, oldViews);
			old.destroy();
		});
	}

	private void blit(VkCommandBuffer cmd, MemoryStack stack, VulkanImage from, int fromLayout, int fromLevel, VulkanImage to, int toLayout, int toLevel,
					  int fromWidth, int fromHeight, int toWidth, int toHeight, int filter) {
		VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
		region.srcSubresource().set(aspect(), fromLevel, 0, 1);
		region.srcOffsets(1).set(fromWidth, fromHeight, 1);
		region.dstSubresource().set(aspect(), toLevel, 0, 1);
		region.dstOffsets(1).set(toWidth, toHeight, 1);
		vkCmdBlitImage(cmd, from.handle, fromLayout, to.handle, toLayout, region, filter);
	}

	/** glGenerateMipmap: fills all levels from the first one. */
	void generateMipmaps() {
		if (image == null || isDepth()) return;
		if (!adopted) resizeChain(Math.min(maxLevel == 0 || maxLevel >= 1000 ? 1000 : maxLevel + 1, fullChain(width, height)));
		if (levels == 1) return;
		if (pendingClear != null) pendingClear.flushClear();
		RenderPasses.end();
		VkCommandBuffer cmd = Gpu.mainCmd();
		usedInFrame = Gpu.frame();
		boolean integer = VertexLayout.isInteger(format);
		for (int level = 1; level < levels; level++) {
			// The layout is tracked for the image as a whole, so all levels use one that allows both sides of the copy.
			image.transition(cmd, VK_IMAGE_LAYOUT_GENERAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT,
				VK_ACCESS_2_TRANSFER_READ_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT);
			try (MemoryStack stack = stackPush()) {
				blit(cmd, stack, image, VK_IMAGE_LAYOUT_GENERAL, level - 1, image, VK_IMAGE_LAYOUT_GENERAL, level,
					Math.max(1, width >> level - 1), Math.max(1, height >> level - 1), Math.max(1, width >> level), Math.max(1, height >> level),
					integer ? VK_FILTER_NEAREST : VK_FILTER_LINEAR);
			}
		}
		writtenCount = 0;
	}

	/** Lets OpenGL use an image that belongs to someone else. */
	void adopt(VulkanImage image) {
		adopted = true;
		this.image = image;
		format = image.format;
		width = image.width;
		height = image.height;
		levels = image.mipLevels;
		internalFormat = switch (format) {
			case VK_FORMAT_D32_SFLOAT -> GL_DEPTH_COMPONENT32F;
			case VK_FORMAT_D32_SFLOAT_S8_UINT -> GL_DEPTH32F_STENCIL8;
			case VK_FORMAT_R8_UNORM -> GL_R8;
			case VK_FORMAT_R8G8_UNORM -> GL_RG8;
			case VK_FORMAT_R8_SINT -> GL_R8I;
			case VK_FORMAT_R16G16B16A16_SFLOAT -> GL_RGBA16F;
			default -> GL_RGBA8;
		};
		storage = PixelFormats.storage(internalFormat);
		attachmentViews = new long[levels];
		view = createSampledView();
	}

	private static int fullChain(int width, int height) {
		return 32 - Integer.numberOfLeadingZeros(Math.max(width, height));
	}

	private void create(int format, int width, int height, int levels) {
		this.format = format;
		this.width = width;
		this.height = height;
		this.levels = levels;
		int usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
		if (isDepth()) usage |= VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
		else if (canRenderTo(format)) usage |= VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
		image = new VulkanImage(Gpu.context(), format, width, height, 1, levels, usage, false);
		view = createSampledView();
		attachmentViews = new long[levels];

		// Undefined contents would show up as noise where OpenGL drivers give zeros.
		VkCommandBuffer cmd = Gpu.uploadCmd();
		prepareWrite(cmd);
		try (MemoryStack stack = stackPush()) {
			VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack).set(image.aspect, 0, levels, 0, 1);
			if (isDepth()) {
				vkCmdClearDepthStencilImage(cmd, image.handle, image.layout(), VkClearDepthStencilValue.calloc(stack).depth(1), range);
			} else {
				vkCmdClearColorImage(cmd, image.handle, image.layout(), VkClearColorValue.calloc(stack), range);
			}
		}
		for (int i = 0; i < levels; i++) addWritten(i, 0, 0, Math.max(1, width >> i), Math.max(1, height >> i));
	}

	/** Signed normalized formats are the ones GPUs may not render to. */
	private static boolean canRenderTo(int format) {
		return format != VK_FORMAT_R8_SNORM && format != VK_FORMAT_R8G8_SNORM && format != VK_FORMAT_R8G8B8A8_SNORM;
	}

	private long createSampledView() {
		int[] mapping = new int[4];
		for (int i = 0; i < 4; i++) {
			int source = switch (swizzle[i]) {
				case GL_RED -> storage.swizzle()[0];
				case GL_GREEN -> storage.swizzle()[1];
				case GL_BLUE -> storage.swizzle()[2];
				case GL_ALPHA -> storage.swizzle()[3];
				case GL_ONE -> 5;
				default -> 4;
			};
			mapping[i] = source == 4 ? VK_COMPONENT_SWIZZLE_ZERO : source == 5 ? VK_COMPONENT_SWIZZLE_ONE : VK_COMPONENT_SWIZZLE_R + source;
		}
		return createView(0, levels, aspect(), mapping);
	}

	private long createView(int level, int count, int aspect, int[] mapping) {
		try (MemoryStack stack = stackPush()) {
			VkImageViewCreateInfo info = VkImageViewCreateInfo.calloc(stack).sType$Default()
				.image(image.handle).viewType(VK_IMAGE_VIEW_TYPE_2D).format(format);
			if (mapping != null) info.components().set(mapping[0], mapping[1], mapping[2], mapping[3]);
			info.subresourceRange().set(aspect, level, count, 0, 1);
			LongBuffer p = stack.mallocLong(1);
			VulkanException.check(vkCreateImageView(Gpu.device(), info, null, p), "vkCreateImageView");
			return p.get(0);
		}
	}

	/** For rendering to one level. */
	long attachmentView(int level) {
		if (attachmentViews[level] == 0) attachmentViews[level] = createView(level, 1, image.aspect, null);
		return attachmentViews[level];
	}

	private static void destroyViews(long view, long[] attachmentViews) {
		vkDestroyImageView(Gpu.device(), view, null);
		for (long attachmentView : attachmentViews) {
			if (attachmentView != 0) vkDestroyImageView(Gpu.device(), attachmentView, null);
		}
	}

	boolean isAdopted() {
		return adopted;
	}

	void setTexels(TexelBuffer texels) {
		if (this.texels != null) this.texels.destroy();
		this.texels = texels;
	}

	void destroy() {
		if (pendingClear != null) {
			// The owner of an adopted image goes on using it.
			if (adopted) pendingClear.flushClear();
			else pendingClear.dropClear();
		}
		if (image == null) return;
		VulkanImage old = adopted ? null : image;
		long view = this.view;
		long[] attachmentViews = this.attachmentViews;
		Gpu.defer(() -> {
			destroyViews(view, attachmentViews);
			if (old != null) old.destroy();
		});
		this.image = null;
		this.view = 0;
		this.attachmentViews = new long[0];
		usedInFrame = -1;
		writtenCount = 0;
	}

	/**
	 * The command buffer in which this image may be touched outside a render pass
	 * right now. An image the frame has not drawn with yet goes through the upload
	 * buffer, which runs first, so that no render pass has to be interrupted.
	 */
	VkCommandBuffer transferCmd() {
		if (usedInFrame != Gpu.frame() && !adopted) return Gpu.uploadCmd();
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
	 * {@code sourceRow} is the distance between rows in bytes.
	 */
	void upload(int level, int x, int y, int w, int h, PixelFormats.Pixels from, long pixels, int sourceRow) {
		if (w <= 0 || h <= 0 || image == null) return;
		if (level > 0 && level >= levels) allocate(level, internalFormat, 0, 0);
		if (level >= levels || x < 0 || y < 0 || x + w > Math.max(1, width >> level) || y + h > Math.max(1, height >> level)) return;
		if (pendingClear != null) pendingClear.flushClear();
		int stored = PixelFormats.texelSize(format);
		long target = Gpu.stream((long) w * h * stored, 16);
		if (from.isPlainBytes() && PixelFormats.isBytes(format) && storage.stored()[0] == 0 && storage.stored().length == 4) {
			copyPixels(pixels, sourceRow, from.components(), target, stored, w, h, storage.components() == 3);
		} else {
			double[] logical = new double[4];
			double[] texel = new double[4];
			for (int j = 0; j < h; j++) {
				for (int i = 0; i < w; i++) {
					from.read(pixels + (long) j * sourceRow + (long) i * from.size, logical);
					for (int c = 0; c < storage.stored().length; c++) texel[c] = logical[storage.stored()[c]];
					PixelFormats.writeTexel(target + ((long) j * w + i) * stored, format, texel);
				}
			}
		}

		VkCommandBuffer cmd = transferCmd();
		if (image.layout() != VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL || adopted || overlapsWritten(level, x, y, w, h)) prepareWrite(cmd);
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
	void download(int level, int x, int y, int w, int h, PixelFormats.Pixels to, long target, int targetRow) {
		if (image == null || level >= levels) return;
		if (pendingClear != null) pendingClear.flushClear();
		// What lies outside the image keeps its place in memory.
		int left = Math.max(0, x);
		int bottom = Math.max(0, y);
		int copyWidth = Math.min(x + w, Math.max(1, width >> level)) - left;
		int copyHeight = Math.min(y + h, Math.max(1, height >> level)) - bottom;
		if (copyWidth <= 0 || copyHeight <= 0) return;
		target += (long) (bottom - y) * targetRow + (long) (left - x) * to.size;
		int stored = PixelFormats.texelSize(format);
		long size = (long) copyWidth * copyHeight * stored;
		VulkanBuffer readback = new VulkanBuffer(Gpu.context(), size, VK_BUFFER_USAGE_TRANSFER_DST_BIT, VulkanBuffer.Memory.READBACK);
		try (MemoryStack stack = stackPush()) {
			RenderPasses.end();
			usedInFrame = Gpu.frame();
			prepareRead(Gpu.mainCmd());
			VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack);
			copy.imageSubresource().set(aspect(), level, 0, 1);
			copy.imageOffset().set(left, bottom, 0);
			copy.imageExtent().set(copyWidth, copyHeight, 1);
			// The memory may have belonged to an earlier readback.
			GlBuffer.barrier(Gpu.mainCmd());
			vkCmdCopyImageToBuffer(Gpu.mainCmd(), image.handle, image.layout(), readback.handle, copy);
			GlBuffer.barrier(Gpu.mainCmd());
			Gpu.submitAndWait();
			readback.invalidate(0, size);
			boolean plain = to.isPlainBytes() && PixelFormats.isBytes(format) && storage.stored().length == 4 && storage.components() != 3;
			double[] logical = new double[4];
			double[] texel = new double[4];
			for (int j = 0; j < copyHeight; j++) {
				long s = readback.mapped + (long) j * copyWidth * stored;
				long t = target + (long) j * targetRow;
				if (plain && to.size == stored) {
					memCopy(s, t, (long) copyWidth * stored);
					continue;
				}
				for (int i = 0; i < copyWidth; i++, s += stored, t += to.size) {
					PixelFormats.readTexel(s, format, texel);
					for (int c = 0; c < 4; c++) {
						int source = storage.swizzle()[c];
						logical[c] = source == 4 ? 0 : source == 5 ? 1 : texel[source];
					}
					to.write(t, logical);
				}
			}
		} finally {
			readback.destroy();
		}
	}
}
