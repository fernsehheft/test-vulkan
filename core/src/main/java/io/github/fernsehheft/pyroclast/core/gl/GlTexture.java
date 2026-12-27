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
 * A 2D or 3D texture, array of 2D textures or renderbuffer object. The Vulkan image is created on glTexImage2D, and its
 * layout is tracked in command stream order.
 */
public final class GlTexture {
	private static final int[] IDENTITY = {GL_RED, GL_GREEN, GL_BLUE, GL_ALPHA};

	final int name;
	int width;
	int height;
	int levels;
	/** 0 for a plain texture. The depth of the first level for a 3D texture. */
	int layers;
	/** Whether this is a 3D texture. */
	boolean volume;
	int format = VK_FORMAT_UNDEFINED;
	private PixelFormats.Storage storage;
	/** The format the caller asked for. */
	int internalFormat;
	VulkanImage image;
	/** All mip levels, for sampling. */
	long view;
	/** Views for rendering, one per level and layer, created on demand. */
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

	private final SamplerState sampling = new SamplerState();
	private int maxLevel = 1000;

	/** Regions written since the last transfer barrier: level and layer, x0, y0, x1, y1. */
	private int[] written = new int[40];
	private int writtenCount;
	/** Goes up with everything that may change the contents. */
	int changes;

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
			case GL_TEXTURE_MAX_LEVEL -> maxLevel = v;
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
			// Depth compare mode NONE and the like match Vulkan's default.
			default -> sampling.set(parameter, value);
		}
	}

	int parameter(int parameter) {
		return switch (parameter) {
			case GL_TEXTURE_MAX_LEVEL -> maxLevel;
			case GL_TEXTURE_SWIZZLE_R, GL_TEXTURE_SWIZZLE_G, GL_TEXTURE_SWIZZLE_B, GL_TEXTURE_SWIZZLE_A -> swizzle[parameter - GL_TEXTURE_SWIZZLE_R];
			default -> sampling.get(parameter);
		};
	}

	/** @param replacement the sampler object of the texture unit, or null */
	long sampler(SamplerState replacement) {
		return (replacement == null ? sampling : replacement).sampler(maxLevel);
	}

	/** @param bias is added to the mip level */
	long sampler(float bias) {
		return sampling.sampler(maxLevel, bias);
	}

	void allocate(int level, int internalFormat, int width, int height) {
		if (adopted) return;
		if (level > 0) {
			if (level >= levels && image != null) resizeChain(fullChain());
			return;
		}
		allocateLevels(internalFormat, width, height, maxLevel >= 1000 ? 1 : Math.min(maxLevel + 1, fullChain(width, height)));
	}

	void allocateLevels(int internalFormat, int width, int height, int levels) {
		allocateLevels(internalFormat, width, height, 0, levels);
	}

	void allocateArray(int level, int internalFormat, int width, int height, int layers) {
		if (level > 0) allocate(level, internalFormat, width, height);
		else allocateLevels(internalFormat, width, height, layers, maxLevel >= 1000 ? 1 : Math.min(maxLevel + 1, fullChain(width, height)));
	}

	/** @param layers 0 for a plain texture */
	void allocateLevels(int internalFormat, int width, int height, int layers, int levels) {
		if (adopted) return;
		PixelFormats.Storage storage = PixelFormats.storage(internalFormat);
		if (storage == null) throw new IllegalArgumentException("Unsupported texture format 0x" + Integer.toHexString(internalFormat));
		if (image != null && width == this.width && height == this.height && internalFormat == this.internalFormat && layers == this.layers
			&& levels == this.levels) return;
		destroy();
		this.internalFormat = internalFormat;
		this.layers = layers;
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
		region.srcSubresource().set(aspect(), fromLevel, 0, imageLayers());
		region.srcOffsets(1).set(fromWidth, fromHeight, depth(fromLevel));
		region.dstSubresource().set(aspect(), toLevel, 0, imageLayers());
		region.dstOffsets(1).set(toWidth, toHeight, depth(toLevel));
		vkCmdBlitImage(cmd, from.handle, fromLayout, to.handle, toLayout, region, filter);
	}

	/** glGenerateMipmap: fills all levels from the first one. */
	void generateMipmaps() {
		if (image == null || isDepth()) return;
		DrawList.writes(this);
		if (!adopted) resizeChain(Math.min(maxLevel == 0 || maxLevel >= 1000 ? 1000 : maxLevel + 1, fullChain()));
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
		attachmentViews = new long[levels * Math.max(1, layers)];
		view = createSampledView();
	}

	private int fullChain() {
		return fullChain(volume ? Math.max(width, layers) : width, height);
	}

	private int depth(int level) {
		return volume ? Math.max(1, layers >> level) : 1;
	}

	/** Layers of the Vulkan image. The slices of a 3D texture are not layers. */
	private int imageLayers() {
		return volume ? 1 : Math.max(1, layers);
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
		else if (canRenderTo(format) && !volume) usage |= VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
		image = new VulkanImage(Gpu.context(), format, width, height, depth(0), imageLayers(), levels, usage, false);
		view = createSampledView();
		attachmentViews = new long[levels * Math.max(1, layers)];

		// Undefined contents would show up as noise where OpenGL drivers give zeros.
		VkCommandBuffer cmd = Gpu.uploadCmd();
		prepareWrite(cmd);
		try (MemoryStack stack = stackPush()) {
			VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack).set(image.aspect, 0, levels, 0, imageLayers());
			if (isDepth()) {
				vkCmdClearDepthStencilImage(cmd, image.handle, image.layout(), VkClearDepthStencilValue.calloc(stack).depth(1), range);
			} else {
				vkCmdClearColorImage(cmd, image.handle, image.layout(), VkClearColorValue.calloc(stack), range);
			}
		}
		for (int i = 0; i < levels * Math.max(1, layers); i++) addWritten(i, 0, 0, width, height);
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
		return createView(0, levels, 0, volume ? 0 : layers, aspect(), mapping);
	}

	/** @param layerCount 0 for a view of a single layer that is no array */
	private long createView(int level, int count, int layer, int layerCount, int aspect, int[] mapping) {
		try (MemoryStack stack = stackPush()) {
			VkImageViewCreateInfo info = VkImageViewCreateInfo.calloc(stack).sType$Default()
				.image(image.handle).viewType(volume ? VK_IMAGE_VIEW_TYPE_3D : layerCount > 0 ? VK_IMAGE_VIEW_TYPE_2D_ARRAY : VK_IMAGE_VIEW_TYPE_2D).format(format);
			if (mapping != null) info.components().set(mapping[0], mapping[1], mapping[2], mapping[3]);
			info.subresourceRange().set(aspect, level, count, layer, Math.max(1, layerCount));
			LongBuffer p = stack.mallocLong(1);
			VulkanException.check(vkCreateImageView(Gpu.device(), info, null, p), "vkCreateImageView");
			return p.get(0);
		}
	}

	/** For rendering to one level of one layer. */
	long attachmentView(int level, int layer) {
		int index = subresource(level, layer);
		if (attachmentViews[index] == 0) attachmentViews[index] = createView(level, 1, layer, 0, image.aspect, null);
		return attachmentViews[index];
	}

	private int subresource(int level, int layer) {
		return level + layer * levels;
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
		DrawList.writes(this);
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
		DrawList.writes(this);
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
		upload(level, x, y, 0, w, h, from, pixels, sourceRow);
	}

	void upload(int level, int x, int y, int layer, int w, int h, PixelFormats.Pixels from, long pixels, int sourceRow) {
		if (w <= 0 || h <= 0 || image == null) return;
		if (level > 0 && level >= levels) allocate(level, internalFormat, 0, 0);
		if (layer < 0 || layer >= (volume ? depth(level) : Math.max(1, layers))) return;
		if (level >= levels || x < 0 || y < 0 || x + w > Math.max(1, width >> level) || y + h > Math.max(1, height >> level)) return;
		if (pendingClear != null) pendingClear.flushClear();
		DrawList.writes(this);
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
		if (image.layout() != VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL || adopted || overlapsWritten(subresource(level, layer), x, y, w, h)) prepareWrite(cmd);
		addWritten(subresource(level, layer), x, y, w, h);
		try (MemoryStack stack = stackPush()) {
			VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack).bufferOffset(Gpu.streamOffset());
			copy.imageSubresource().set(aspect(), level, volume ? 0 : layer, 1);
			copy.imageOffset().set(x, y, volume ? layer : 0);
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
		DrawList.touches(this);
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
