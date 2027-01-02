package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import java.util.ArrayList;
import java.util.List;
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
	/** Holds the corners of quads in the usual order, as much as fits. */
	boolean quads;
	private long mappedOffset;
	private boolean mapped;
	private boolean mappedForWriting;
	/** Set while the contents are in per-frame memory. */
	private VulkanBuffer streamMemory;
	private long streamAddress;
	/** Bytes there. Less than the size if the rest was never written. */
	private long streamLength;
	private long streamedIn = -1;
	/** Where the {@link DrawList} with the number {@link #keptBy} has the same contents. */
	private long keptAt;
	private int keptBy;
	private long listedIn = -1;
	/** The buffers with contents in memory of the submission {@link #listFrame}. */
	private static final List<GlBuffer> STREAMED = new ArrayList<>();
	private static long listFrame = -1;

	/** The latest contents come from the main command buffer, which runs after all uploads. */
	private boolean writtenByGpu;
	private static final int MAX_PATCHES = 4;
	private long patchedIn = -1;
	private int patches;

	/** Set for a buffer of the game, which keeps its memory. Changes are made in place. */
	private VulkanBuffer adopted;

	/** Changes with the contents. */
	int version;

	GlBuffer(int name) {
		this.name = name;
	}

	/** Stands for a buffer that belongs to someone else. */
	void adopt(VulkanBuffer memory, long base, long size) {
		adopted = memory;
		buffer = memory.handle;
		offset = base;
		this.size = size;
	}

	void useOnHost() {
		if (adopted != null) return;
		if (onlyHost) return;
		onlyHost = true;
		host();
	}

	/** Replaces the contents. The old memory stays untouched for draws already recorded. */
	void data(long source, long size) {
		if (adopted != null) {
			if (source != NULL && size > 0 && size <= this.size) {
				memCopy(source, host(), size);
				changedOnHost();
			}
			return;
		}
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
		streamMemory = null;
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
		if (size > 0) stream(source, size);
	}

	private void stream(long source, long length) {
		streamAddress = Gpu.stream(length, 16);
		streamLength = length;
		memCopy(source, streamAddress, length);
		keptBy = DrawList.recordingNumber();
		if (keptBy != 0) keptAt = DrawList.keep(source, length);
		streamMemory = Gpu.streamMemory();
		buffer = Gpu.streamBuffer();
		offset = Gpu.streamOffset();
		streamedIn = Gpu.frame();
		if (listFrame != streamedIn) {
			STREAMED.clear();
			listFrame = streamedIn;
		}
		if (listedIn != streamedIn) STREAMED.add(this);
		listedIn = streamedIn;
	}

	/**
	 * Reading from the GPU submits in the middle of a frame, and per-frame memory
	 * is only valid until then. Returns what moves the contents to new memory after it.
	 */
	static Runnable saveStreamed() {
		if (listFrame != Gpu.frame() || STREAMED.isEmpty()) return () -> {};
		List<GlBuffer> buffers = new ArrayList<>();
		for (GlBuffer b : STREAMED) if (b.streamMemory != null && b.streamedIn == listFrame) buffers.add(b);
		long[] copies = new long[buffers.size()];
		for (int i = 0; i < copies.length; i++) {
			GlBuffer b = buffers.get(i);
			memCopy(b.streamAddress, copies[i] = nmemAllocChecked(b.streamLength), b.streamLength);
		}
		return () -> {
			for (int i = 0; i < copies.length; i++) {
				buffers.get(i).stream(copies[i], buffers.get(i).streamLength);
				nmemFree(copies[i]);
			}
		};
	}

	/** Where the list that is being recorded has the contents, or -1 if they are older than the recording. */
	long kept() {
		return keptBy != 0 && keptBy == DrawList.recordingNumber() ? keptAt : -1;
	}

	/**
	 * Address of contents that were stored for this frame only, or NULL. Reading there is very slow on most graphics
	 * cards, because the memory is made for writing.
	 */
	long streamed() {
		return streamMemory != null && streamedIn == Gpu.frame() ? streamAddress : NULL;
	}

	/** Bytes at {@link #streamed}. */
	long streamedLength() {
		return streamLength;
	}

	/** Forgets contents that were streamed for an earlier frame once their memory is given back. */
	private void checkStreamed() {
		if (streamMemory == null || streamedIn == Gpu.frame() || !streamMemory.isRetired()) return;
		streamMemory = null;
		buffer = offset = 0;
	}

	/** Moves changes made on the CPU to new device memory, so that earlier draws keep the old contents. */
	void sync() {
		if (adopted != null) return;
		checkStreamed();
		if (!stale || size == 0) return;
		allocate();
		upload(host);
		stale = false;
	}

	/** Address of an up to date copy on the CPU. Waits for the GPU if only it has the contents. */
	long host() {
		if (adopted != null) return adoptedHost();
		if (host == NULL && size > 0) {
			checkStreamed();
			host = nmemCallocChecked(1, size);
			if (streamMemory != null) memCopy(streamAddress, host, streamLength);
			else if (!undefined && buffer != 0) download();
		}
		keepHost = true;
		return host;
	}

	private long adoptedHost() {
		if (adopted.isMapped()) {
			adopted.invalidate(offset, size);
			return adopted.mapped + offset;
		}
		// The owner may have changed it since the last time.
		if (host == NULL) host = nmemAllocChecked(size);
		if (!mapped) download();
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
		if (adopted == null && VkGl.immediateUpload && offset == 0 && !onlyHost && !mapped) {
			// Some mods reuse the buffer for vertices that are drawn once. Nothing reads what is behind the new ones.
			long capacity = size;
			streamData(source, length);
			size = capacity;
			return;
		}
		if (offset == 0 && length == size && !mapped) {
			data(source, size);
			return;
		}
		if (canPatch()) {
			patch(offset, length, source);
			return;
		}
		memCopy(source, host() + offset, length);
		changedOnHost();
	}

	/** Whether only the GPU has the contents, but they can be changed without waiting for it. */
	private boolean canPatch() {
		if (adopted != null || host != NULL || onlyHost || mapped || allocation == null || streamMemory != null || writtenByGpu) return false;
		if (patchedIn != Gpu.frame()) patches = 0;
		patchedIn = Gpu.frame();
		// For many small changes, a copy on the CPU is better.
		return patches++ < MAX_PATCHES;
	}

	/** Moves the contents to new memory with a part replaced. Draws that are already recorded keep the old memory. */
	private void patch(long at, long length, long source) {
		BufferArena.Allocation old = allocation;
		allocation = null;
		allocate();
		version++;
		memCopy(source, Gpu.stream(length, 16), length);
		VkCommandBuffer cmd = Gpu.uploadCmd();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			vkCmdCopyBuffer(cmd, Gpu.streamBuffer(), buffer, VkBufferCopy.calloc(1, stack).srcOffset(Gpu.streamOffset()).dstOffset(offset + at).size(length));
			long end = at + length;
			VkBufferCopy.Buffer rest = VkBufferCopy.calloc(2, stack);
			if (at > 0) rest.get().set(old.offset(), offset, at);
			if (end < size) rest.get().set(old.offset() + end, offset + end, size - end);
			rest.flip();
			if (rest.hasRemaining() && !undefined) {
				// The old contents may come from this command buffer.
				barrier(cmd);
				vkCmdCopyBuffer(cmd, old.buffer(), buffer, rest);
			}
		}
		undefined = false;
		BufferArena.free(old);
	}

	void changedOnHost() {
		if (adopted != null) {
			version++;
			if (adopted.isMapped()) adopted.flush(offset, size);
			else upload(host);
			return;
		}
		stale = true;
		undefined = false;
		version++;
	}

	/** Lets the GPU write the contents outside a render pass; the caller records the barriers. */
	void writtenByGpu() {
		if (adopted != null) {
			version++;
			return;
		}
		sync();
		if (buffer == 0 && size > 0) allocate();
		if (host != NULL && !mapped) {
			nmemFree(host);
			host = NULL;
		}
		undefined = false;
		writtenByGpu = true;
		version++;
	}

	void copyTo(GlBuffer target, long from, long to, long length) {
		if (streamMemory != null) length = Math.min(length, streamLength - from);
		if (from < 0 || to < 0 || length <= 0 || from + length > size || to + length > target.size) return;
		if (adopted == null && target.adopted == null && host != NULL && (target.host != NULL || target.onlyHost || target.undefined)) {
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
		long address;
		if (adopted != null || !overwrite) address = host();
		else address = host == NULL ? host = nmemCallocChecked(1, size) : host;
		mapped = true;
		mappedForWriting = write;
		mappedOffset = offset;
		return address + offset;
	}

	/** Address of the mapping, or NULL. */
	long mapping() {
		return mapped ? (adopted != null && adopted.isMapped() ? adopted.mapped + this.offset : host) + mappedOffset : NULL;
	}

	void unmap() {
		if (!mapped) return;
		mapped = false;
		if (!mappedForWriting) return;
		changedOnHost();
		if (onlyHost || adopted != null) return;
		sync();
		if (!keepHost) {
			nmemFree(host);
			host = NULL;
		}
	}

	void release() {
		if (allocation != null) BufferArena.free(allocation);
		allocation = null;
		streamMemory = null;
		if (host != NULL) nmemFree(host);
		host = NULL;
		mapped = stale = writtenByGpu = false;
		buffer = offset = 0;
	}
}
