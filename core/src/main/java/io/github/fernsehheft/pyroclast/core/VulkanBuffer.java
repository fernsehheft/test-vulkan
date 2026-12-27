package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.VK10.*;

import java.nio.LongBuffer;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.VkBufferCreateInfo;

/**
 * A VkBuffer with its memory. {@link #destroy()} is immediate; callers that may
 * still have the buffer in use go through {@link Commands#defer}.
 */
public final class VulkanBuffer {
    public enum Memory {
        /** Device memory; never mapped. */
        DEVICE,
        /**
         * Device memory that is mapped when the GPU exposes it to the CPU (resizable
         * BAR). {@link #mapped} is NULL when that is not possible.
         */
        DEVICE_MAPPED_IF_POSSIBLE,
        /** Always mapped, for data the CPU writes and the GPU reads. */
        UPLOAD,
        /** Always mapped and cached, for reading results back. */
        READBACK
    }

    public final long handle;
    public final long size;
    /** Persistent CPU address, or NULL. */
    public final long mapped;
    private final VulkanContext ctx;
    private final long allocation;
    private final boolean coherent;
    private boolean retired;

    public VulkanBuffer(VulkanContext ctx, long size, int usage, Memory memory) {
        this.ctx = ctx;
        this.size = size;
        try (MemoryStack stack = stackPush()) {
            VkBufferCreateInfo info = VkBufferCreateInfo.calloc(stack).sType$Default()
                    .size(size).usage(usage).sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            VmaAllocationCreateInfo alloc = VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO);
            switch (memory) {
                case DEVICE -> alloc.usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE);
                case DEVICE_MAPPED_IF_POSSIBLE -> alloc.usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE)
                        .flags(Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT
                        | Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_ALLOW_TRANSFER_INSTEAD_BIT
                        | Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT);
                case UPLOAD -> alloc.flags(Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT
                        | Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT)
                        .requiredFlags(VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
                case READBACK -> alloc.flags(Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_RANDOM_BIT
                        | Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT)
                        .requiredFlags(VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);
            }
            LongBuffer buffer = stack.mallocLong(1);
            PointerBuffer memoryHandle = stack.mallocPointer(1);
            VmaAllocationInfo result = VmaAllocationInfo.calloc(stack);
            VulkanException.check(Vma.vmaCreateBuffer(ctx.allocator, info, alloc, buffer, memoryHandle, result),
                    "vmaCreateBuffer(" + size + " bytes)");
            this.handle = buffer.get(0);
            this.allocation = memoryHandle.get(0);
            this.mapped = result.pMappedData();
            var flags = stack.mallocInt(1);
            Vma.vmaGetMemoryTypeProperties(ctx.allocator, result.memoryType(), flags);
            this.coherent = (flags.get(0) & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) != 0;
        }
    }

    public boolean isMapped() {
        return mapped != NULL;
    }

    /** Makes CPU writes visible to the GPU; free on coherent memory. */
    public void flush(long offset, long length) {
        if (!coherent) Vma.vmaFlushAllocation(ctx.allocator, allocation, offset, length);
    }

    /** Makes GPU writes visible to the CPU; free on coherent memory. */
    public void invalidate(long offset, long length) {
        if (!coherent) Vma.vmaInvalidateAllocation(ctx.allocator, allocation, offset, length);
    }

    /** From now on, only what is already recorded may use this buffer. */
    void retire() {
        retired = true;
    }

    /** Whether the buffer may be gone as soon as the current submission is done. */
    public boolean isRetired() {
        return retired;
    }

    public void destroy() {
        Vma.vmaDestroyBuffer(ctx.allocator, handle, allocation);
    }
}
