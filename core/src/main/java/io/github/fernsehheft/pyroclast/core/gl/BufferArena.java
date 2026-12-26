package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.vulkan.VK10.*;

import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import org.lwjgl.vulkan.EXTTransformFeedback;

/**
 * Hands out ranges of a few large device-local buffers. Meshes that share a
 * buffer can be drawn with one indirect call.
 */
final class BufferArena {
	private static final long BLOCK_SIZE = 64L << 20;
	private static final int USAGE = VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT | VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT
		| VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
		| VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT;

	/** A multiple of the 32 byte block vertex, so terrain can address ranges by vertex index. */
	static final int ALIGNMENT = 64;

	/** Free space of one buffer. Pure bookkeeping, so it can be tested without a GPU. */
	static final class FreeList {
		private record Range(long size, long offset) implements Comparable<Range> {
			@Override
			public int compareTo(Range o) {
				return size != o.size ? Long.compare(size, o.size) : Long.compare(offset, o.offset);
			}
		}

		private final TreeMap<Long, Long> byOffset = new TreeMap<>();
		private final TreeSet<Range> bySize = new TreeSet<>();

		FreeList(long size) {
			add(0, size);
		}

		private void add(long offset, long size) {
			byOffset.put(offset, size);
			bySize.add(new Range(size, offset));
		}

		private void remove(long offset, long size) {
			byOffset.remove(offset);
			bySize.remove(new Range(size, offset));
		}

		/** Returns the offset of the smallest fitting range, or -1. */
		long allocate(long size) {
			Range range = bySize.ceiling(new Range(size, 0));
			if (range == null) return -1;
			remove(range.offset, range.size);
			if (range.size > size) add(range.offset + size, range.size - size);
			return range.offset;
		}

		void free(long offset, long size) {
			Map.Entry<Long, Long> before = byOffset.lowerEntry(offset);
			if (before != null && before.getKey() + before.getValue() == offset) {
				remove(before.getKey(), before.getValue());
				offset = before.getKey();
				size += before.getValue();
			}
			Long after = byOffset.get(offset + size);
			if (after != null) {
				remove(offset + size, after);
				size += after;
			}
			add(offset, size);
		}
	}

	private record Block(VulkanBuffer buffer, FreeList free) {}

	record Allocation(Object owner, long buffer, long offset, long size) {}

	private static final List<Block> BLOCKS = new ArrayList<>();

	private BufferArena() {}

	private static int usage() {
		return Gpu.context().transformFeedback ? USAGE | EXTTransformFeedback.VK_BUFFER_USAGE_TRANSFORM_FEEDBACK_BUFFER_BIT_EXT : USAGE;
	}

	static Allocation allocate(long bytes) {
		int alignment = Math.max(ALIGNMENT, Gpu.context().texelBufferAlignment);
		long size = (bytes + alignment - 1) / alignment * alignment;
		if (size > BLOCK_SIZE / 4) {
			VulkanBuffer own = new VulkanBuffer(Gpu.context(), size, usage(), VulkanBuffer.Memory.DEVICE);
			return new Allocation(own, own.handle, 0, size);
		}
		for (Block block : BLOCKS) {
			long offset = block.free.allocate(size);
			if (offset >= 0) return new Allocation(block, block.buffer.handle, offset, size);
		}
		Block block = new Block(new VulkanBuffer(Gpu.context(), BLOCK_SIZE, usage(), VulkanBuffer.Memory.DEVICE), new FreeList(BLOCK_SIZE));
		BLOCKS.add(block);
		return new Allocation(block, block.buffer.handle, block.free.allocate(size), size);
	}

	/** Returns the range once the GPU no longer reads it. */
	static void free(Allocation allocation) {
		Gpu.defer(() -> {
			if (allocation.owner instanceof VulkanBuffer own) own.destroy();
			else ((Block) allocation.owner).free.free(allocation.offset, allocation.size);
		});
	}
}
