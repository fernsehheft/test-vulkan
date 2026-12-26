package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkMemoryBarrier2;

/**
 * A buffer object. Its contents are in device memory, in per-frame memory for
 * immediate draws, or in a copy on the CPU for everything that is changed in
 * parts, mapped or read by the CPU anyway.
 */
public final class GlBuffer {
	final int name;
	private BufferArena.Allocation allocation;
	long size;
	/** Location of the contents for the GPU, or 0. */
	long buffer;
	long offset;

	private long host;
	/** The CPU copy is newer than the device memory. */
	private boolean stale;
	/** Set for uniform and pixel buffers, which the CPU reads. */
	private boolean onlyHost;
	/** Nothing has been written since the storage was created. */
	private boolean undefined;
	private boolean keepHost;
	private long mappedOffset;
	private boolean mapped;
	private boolean mappedForWriting;
	/** Changes with the contents. */
	int version;

	GlBuffer(int name) {
		this.name = name;
	}

	void useOnHost() {
		if (onlyHost) return;
		onlyHost = true;
		host();
	}

	/** Replaces the contents. The old memory stays untouched for draws already recorded. */
	void data(long source, long size) {
		release();
		this.size = size;
		version++;
		undefined = source == NULL;
		if (size == 0) return;
		if (onlyHost) {
			host = nmemAllocChecked(size);
			if (source == NULL) memSet(host, 0, size);
			else memCopy(source, host, size);
			stale = true;
			return;
		}
		allocate();
		if (source != NULL) upload(source);
	}

	private void allocate() {
		if (allocation != null) BufferArena.free(allocation);
		allocation = BufferArena.allocate(size);
		buffer = allocation.buffer();
		offset = allocation.offset();
	}

	private void upload(long source) {
		memCopy(source, Gpu.stream(size, 16), size);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkBufferCopy.Buffer copy = VkBufferCopy.calloc(1, stack).srcOffset(Gpu.streamOffset()).dstOffset(offset).size(size);
			vkCmdCopyBuffer(Gpu.uploadCmd(), Gpu.streamBuffer(), buffer, copy);
		}
	}

	/** Stores data that is drawn right away and never again after this frame. */
	void streamData(long source, long size) {
		release();
		this.size = size;
		version++;
		undefined = false;
		memCopy(source, Gpu.stream(size, 16), size);
		buffer = Gpu.streamBuffer();
		offset = Gpu.streamOffset();
	}

	/** Moves changes made on the CPU to new device memory, so that earlier draws keep the old contents. */
	void sync() {
		if (!stale || size == 0) return;
		allocate();
		upload(host);
		stale = false;
	}

	/** Address of an up to date copy on the CPU. Waits for the GPU if only it has the contents. */
	long host() {
		if (host == NULL && size > 0) {
			host = nmemCallocChecked(1, size);
			if (!undefined && buffer != 0) download();
		}
		keepHost = true;
		return host;
	}

	private void download() {
		VulkanBuffer readback = new VulkanBuffer(Gpu.context(), size, VK_BUFFER_USAGE_TRANSFER_DST_BIT, VulkanBuffer.Memory.READBACK);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			RenderPasses.end();
			barrier(Gpu.mainCmd());
			vkCmdCopyBuffer(Gpu.mainCmd(), buffer, readback.handle, VkBufferCopy.calloc(1, stack).srcOffset(offset).size(size));
			barrier(Gpu.mainCmd());
			Gpu.submitAndWait();
			readback.invalidate(0, size);
			memCopy(readback.mapped, host, size);
		} finally {
			readback.destroy();
		}
	}

	static void barrier(VkCommandBuffer cmd) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkMemoryBarrier2.Buffer barrier = VkMemoryBarrier2.calloc(1, stack).sType$Default()
				.srcStageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT).srcAccessMask(VK_ACCESS_2_MEMORY_WRITE_BIT)
				.dstStageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT | VK_PIPELINE_STAGE_2_HOST_BIT).dstAccessMask(VK_ACCESS_2_MEMORY_READ_BIT | VK_ACCESS_2_MEMORY_WRITE_BIT);
			vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pMemoryBarriers(barrier));
		}
	}

	void subData(long offset, long length, long source) {
		if (offset < 0 || length <= 0 || offset + length > size || source == NULL) return;
		if (offset == 0 && length == size && !mapped) {
			data(source, size);
			return;
		}
		memCopy(source, host() + offset, length);
		changedOnHost();
	}

	void changedOnHost() {
		stale = true;
		undefined = false;
		version++;
	}

	/** Lets the GPU write the contents outside a render pass; the caller records the barriers. */
	void writtenByGpu() {
		sync();
		if (buffer == 0 && size > 0) allocate();
		if (host != NULL && !mapped) {
			nmemFree(host);
			host = NULL;
		}
		undefined = false;
		version++;
	}

	void copyTo(GlBuffer target, long from, long to, long length) {
		if (from < 0 || to < 0 || length <= 0 || from + length > size || to + length > target.size) return;
		if (host != NULL && (target.host != NULL || target.onlyHost || target.undefined)) {
			memCopy(host + from, target.host() + to, length);
			target.changedOnHost();
			return;
		}
		sync();
		if (buffer == 0) return;
		target.writtenByGpu();
		RenderPasses.end();
		VkCommandBuffer cmd = Gpu.mainCmd();
		barrier(cmd);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			vkCmdCopyBuffer(cmd, buffer, target.buffer, VkBufferCopy.calloc(1, stack)
				.srcOffset(offset + from).dstOffset(target.offset + to).size(length));
		}
		barrier(cmd);
	}

	/** @param overwrite whether the caller will write everything, so that the old contents do not matter */
	long map(long offset, long length, boolean write, boolean overwrite) {
		if (mapped || offset < 0 || length <= 0 || offset + length > size) return NULL;
		if (overwrite && host == NULL) host = nmemCallocChecked(1, size);
		else if (!overwrite) host();
		mapped = true;
		mappedForWriting = write;
		mappedOffset = offset;
		return host + offset;
	}

	/** Address of the mapping, or NULL. */
	long mapping() {
		return mapped ? host + mappedOffset : NULL;
	}

	void unmap() {
		if (!mapped) return;
		mapped = false;
		if (!mappedForWriting) return;
		changedOnHost();
		if (onlyHost) return;
		sync();
		if (!keepHost) {
			nmemFree(host);
			host = NULL;
		}
	}

	void release() {
		if (allocation != null) BufferArena.free(allocation);
		allocation = null;
		if (host != NULL) nmemFree(host);
		host = NULL;
		mapped = stale = false;
		buffer = offset = 0;
	}
}
