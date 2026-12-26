package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaVirtualAllocationCreateInfo;
import org.lwjgl.util.vma.VmaVirtualBlockCreateInfo;

/**
 * Places many small buffers in a few large ones, so that meshes can be drawn
 * together without binding a new buffer for each.
 *
 * <p>Not thread safe: all calls come from the render thread.
 */
public final class BufferArena implements AutoCloseable {
    /** One large buffer. */
    public static final class Block {
        public final VulkanBuffer buffer;
        private final long virtual;
        private int slices;

        private Block(VulkanBuffer buffer, long virtual) {
            this.buffer = buffer;
            this.virtual = virtual;
        }

        private void destroy() {
            Vma.vmaClearVirtualBlock(virtual);
            Vma.vmaDestroyVirtualBlock(virtual);
            buffer.destroy();
        }
    }

    public record Slice(Block block, long offset, long allocation) {}

    private final VulkanContext ctx;
    private final int usage;
    private final long blockSize;
    private final List<Block> blocks = new ArrayList<>();

    public BufferArena(VulkanContext ctx, int usage, long blockSize) {
        this.ctx = ctx;
        this.usage = usage;
        this.blockSize = blockSize;
    }

    /** The largest slice that is worth placing here. */
    public long maxSliceSize() {
        return blockSize / 8;
    }

    /** @param alignment a power of two */
    public Slice allocate(long size, long alignment) {
        if (size > blockSize) throw new IllegalArgumentException(size + " bytes do not fit into a block");
        // Older blocks first, so that the newest ones can become empty again.
        for (Block block : blocks) {
            Slice slice = allocate(block, size, alignment);
            if (slice != null) return slice;
        }
        Block block = createBlock();
        blocks.add(block);
        return allocate(block, size, alignment);
    }

    private static Slice allocate(Block block, long size, long alignment) {
        try (MemoryStack stack = stackPush()) {
            PointerBuffer allocation = stack.mallocPointer(1);
            LongBuffer offset = stack.mallocLong(1);
            int result = Vma.vmaVirtualAllocate(block.virtual,
                    VmaVirtualAllocationCreateInfo.calloc(stack).size(size).alignment(alignment), allocation, offset);
            if (result != 0) return null;
            block.slices++;
            return new Slice(block, offset.get(0), allocation.get(0));
        }
    }

    private Block createBlock() {
        VulkanBuffer buffer = new VulkanBuffer(ctx, blockSize, usage, VulkanBuffer.Memory.DEVICE_MAPPED_IF_POSSIBLE);
        try (MemoryStack stack = stackPush()) {
            PointerBuffer virtual = stack.mallocPointer(1);
            VulkanException.check(Vma.vmaCreateVirtualBlock(VmaVirtualBlockCreateInfo.calloc(stack).size(blockSize), virtual),
                    "vmaCreateVirtualBlock");
            return new Block(buffer, virtual.get(0));
        }
    }

    /** The GPU must be done with the slice; see {@link Commands#defer}. */
    public void free(Slice slice) {
        Block block = slice.block;
        if (slice.allocation != NULL) Vma.vmaVirtualFree(block.virtual, slice.allocation);
        // One block stays, because loading usually continues.
        if (--block.slices == 0 && blocks.size() > 1 && blocks.remove(block)) block.destroy();
    }

    /** The GPU must be idle. Slices must not be freed afterwards. */
    @Override
    public void close() {
        blocks.forEach(Block::destroy);
        blocks.clear();
    }
}
