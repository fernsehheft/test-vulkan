package io.github.fernsehheft.pyroclast.mc1201.gl;

import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.vkCmdCopyBuffer;

import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkBufferCopy;

/** A buffer object: device memory for lasting data, or per-frame memory for immediate draws. */
public final class GlBuffer {
	final int name;
	private BufferArena.Allocation allocation;
	private long size;
	private ByteBuffer mapping;
	long buffer;
	long offset;

	GlBuffer(int name) {
		this.name = name;
	}

	/** Replaces the contents. The old memory stays untouched for draws already recorded. */
	void data(long source, long size) {
		release();
		this.size = size;
		if (size == 0) return;
		allocation = BufferArena.allocate(size);
		buffer = allocation.buffer();
		offset = allocation.offset();
		if (source != NULL) upload(source);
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
		memCopy(source, Gpu.stream(size, 16), size);
		buffer = Gpu.streamBuffer();
		offset = Gpu.streamOffset();
	}

	/** Only writing the whole buffer is supported, which is the only way the game maps buffers. */
	ByteBuffer map() {
		if (mapping == null) mapping = memAlloc((int) size);
		return mapping;
	}

	void unmap() {
		if (mapping == null) return;
		upload(memAddress0(mapping));
		memFree(mapping);
		mapping = null;
	}

	void release() {
		if (allocation != null) BufferArena.free(allocation);
		allocation = null;
		buffer = offset = 0;
	}
}
