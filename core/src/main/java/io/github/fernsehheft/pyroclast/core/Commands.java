package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.VK13.*;

import java.nio.LongBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

/**
 * Records and submits GPU work in order. Every submission has a serial number on
 * one timeline semaphore; resources retired with {@link #defer} are released once
 * the GPU has passed the serial that was current at that time.
 *
 * <p>Not thread safe: all calls come from the render thread.
 */
public final class Commands implements AutoCloseable {
    private static final long CHUNK_SIZE = 8L << 20;
    private static final int TRANSIENT_USAGE = VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_VERTEX_BUFFER_BIT
            | VK_BUFFER_USAGE_INDEX_BUFFER_BIT | VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT
            | VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;

    /**
     * After so many submissions, memory that none of them needed is given back. A
     * prime, so that batches that take turns are not always met in the same order.
     */
    private static final int TRIM_INTERVAL = 257;

    /** CPU-writable memory that stays valid until the current submission has finished on the GPU. */
    public record Transient(VulkanBuffer buffer, long offset, long address) {}

    private final class Batch {
        final long pool;
        final VkCommandBuffer cmd;
        final VkCommandBuffer upload;
        final VkCommandBuffer last;
        boolean split;
        /** Whether someone asked for a command buffer, so that there may be work in it. */
        boolean used;
        boolean uploadStarted;
        long serial;
        final List<VulkanBuffer> chunks = new ArrayList<>();
        int chunk;
        long chunkOffset;
        final List<Runnable> retired = new ArrayList<>();

        Batch() {
            try (MemoryStack stack = stackPush()) {
                LongBuffer handle = stack.mallocLong(1);
                VulkanException.check(vkCreateCommandPool(ctx.device, VkCommandPoolCreateInfo.calloc(stack).sType$Default()
                        .flags(VK_COMMAND_POOL_CREATE_TRANSIENT_BIT).queueFamilyIndex(ctx.queueFamily), null, handle), "vkCreateCommandPool");
                pool = handle.get(0);
                PointerBuffer buffer = stack.mallocPointer(3);
                VulkanException.check(vkAllocateCommandBuffers(ctx.device, VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
                        .commandPool(pool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(3), buffer), "vkAllocateCommandBuffers");
                cmd = new VkCommandBuffer(buffer.get(0), ctx.device);
                upload = new VkCommandBuffer(buffer.get(1), ctx.device);
                last = new VkCommandBuffer(buffer.get(2), ctx.device);
            }
        }

        void recycle() {
            for (Runnable r : retired) r.run();
            retired.clear();
            mostChunks = Math.max(mostChunks, Math.min(chunk + 1, chunks.size()));
            chunk = 0;
            chunkOffset = 0;
            uploadStarted = false;
            split = false;
            used = false;
            vkResetCommandPool(ctx.device, pool, 0);
        }

        /** Only for batches that the GPU is done with. */
        void trim(int keep) {
            while (chunks.size() > keep) {
                VulkanBuffer chunk = chunks.remove(chunks.size() - 1);
                chunk.retire();
                // Someone may have used it again after its own submission.
                dying.add(new Dying(chunk, nextSerial - 1));
            }
        }

        void destroy() {
            for (Runnable r : retired) r.run();
            chunks.forEach(VulkanBuffer::destroy);
            vkDestroyCommandPool(ctx.device, pool, null);
        }
    }

    private final VulkanContext ctx;
    private final long timeline;
    private final ArrayDeque<Batch> pending = new ArrayDeque<>();
    private final ArrayDeque<Batch> free = new ArrayDeque<>();

    /** @param serial the last submission that may use the buffer */
    private record Dying(VulkanBuffer buffer, long serial) {}

    private final ArrayDeque<Dying> dying = new ArrayDeque<>();
    private Batch current;
    private long nextSerial = 1;
    private long completed;
    /** The most chunks a submission needed since the last trim. */
    private int mostChunks;
    private int untilTrim = TRIM_INTERVAL;

    public Commands(VulkanContext ctx) {
        this.ctx = ctx;
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreTypeCreateInfo type = VkSemaphoreTypeCreateInfo.calloc(stack).sType$Default()
                    .semaphoreType(VK_SEMAPHORE_TYPE_TIMELINE);
            LongBuffer handle = stack.mallocLong(1);
            VulkanException.check(vkCreateSemaphore(ctx.device,
                    VkSemaphoreCreateInfo.calloc(stack).sType$Default().pNext(type.address()), null, handle), "vkCreateSemaphore");
            timeline = handle.get(0);
        }
        begin();
    }

    private void begin() {
        poll();
        current = free.isEmpty() ? new Batch() : free.pop();
        current.serial = nextSerial++;
        start(current.cmd);
        MemoryLog.tick(ctx, this::uploadBytes);
    }

    private long uploadBytes() {
        long bytes = 0;
        for (VulkanBuffer chunk : current.chunks) bytes += chunk.size;
        for (Batch batch : free) for (VulkanBuffer chunk : batch.chunks) bytes += chunk.size;
        for (Batch batch : pending) for (VulkanBuffer chunk : batch.chunks) bytes += chunk.size;
        for (Dying old : dying) bytes += old.buffer.size;
        return bytes;
    }

    private static void start(VkCommandBuffer cmd) {
        try (MemoryStack stack = stackPush()) {
            VulkanException.check(vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack).sType$Default()
                    .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT)), "vkBeginCommandBuffer");
        }
    }

    /** The command buffer being recorded. */
    public VkCommandBuffer cmd() {
        current.used = true;
        return current.split ? current.last : current.cmd;
    }

    /**
     * Everything recorded from now on waits for the semaphore given to {@link #submit(long, long, long)}. What was
     * recorded before can start at once. Must be called outside of rendering, and only once per submission counts.
     */
    void split() {
        if (current.split) return;
        VulkanException.check(vkEndCommandBuffer(current.cmd), "vkEndCommandBuffer");
        current.split = true;
        start(current.last);
    }

    /**
     * A command buffer that runs before {@link #cmd()} of the same submission. It
     * is for filling resources that nothing recorded earlier has used, because it
     * does not interrupt rendering. Its transfer writes are visible to all later work.
     */
    public VkCommandBuffer uploadCmd() {
        current.used = true;
        if (!current.uploadStarted) {
            current.uploadStarted = true;
            start(current.upload);
            // Work of earlier submissions may still read what is about to be overwritten.
            try (MemoryStack stack = stackPush()) {
                VkMemoryBarrier2.Buffer barrier = VkMemoryBarrier2.calloc(1, stack).sType$Default()
                        .srcStageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT).srcAccessMask(VK_ACCESS_2_MEMORY_WRITE_BIT)
                        .dstStageMask(VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT)
                        .dstAccessMask(VK_ACCESS_2_TRANSFER_READ_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT);
                vkCmdPipelineBarrier2(current.upload, VkDependencyInfo.calloc(stack).sType$Default().pMemoryBarriers(barrier));
            }
        }
        return current.upload;
    }

    /** The serial that completes when everything recorded so far, once submitted, has finished. */
    public long currentSerial() {
        return current.serial;
    }

    /** The serial that completes when all work recorded so far has finished. Right after a submission that is the submitted one. */
    public long recordedSerial() {
        return current.used ? current.serial : current.serial - 1;
    }

    /** Runs {@code release} when the GPU can no longer use anything recorded so far. */
    public void defer(Runnable release) {
        current.retired.add(release);
    }

    public Transient allocate(long size, long alignment) {
        while (true) {
            if (current.chunk < current.chunks.size()) {
                VulkanBuffer chunk = current.chunks.get(current.chunk);
                long offset = (current.chunkOffset + alignment - 1) / alignment * alignment;
                if (offset + size <= chunk.size) {
                    current.chunkOffset = offset + size;
                    return new Transient(chunk, offset, chunk.mapped + offset);
                }
                if (size > CHUNK_SIZE) {
                    // Too big for the ring: use a one-off buffer.
                    VulkanBuffer big = new VulkanBuffer(ctx, size, TRANSIENT_USAGE, VulkanBuffer.Memory.UPLOAD);
                    big.retire();
                    defer(big::destroy);
                    return new Transient(big, 0, big.mapped);
                }
                current.chunk++;
                current.chunkOffset = 0;
            } else {
                current.chunks.add(new VulkanBuffer(ctx, CHUNK_SIZE, TRANSIENT_USAGE, VulkanBuffer.Memory.UPLOAD));
            }
        }
    }

    /** Submits the recorded work and starts a new batch. Returns the submitted serial. */
    public long submit() {
        return submit(NULL, 0, NULL);
    }

    /**
     * @param wait   binary semaphore that the work after {@link #split}, or all of it, waits for at {@code waitStage}, or NULL
     * @param signal binary semaphore to signal when done, or NULL
     */
    public long submit(long wait, long waitStage, long signal) {
        Batch batch = current;
        // begin() reuses the batch, with a new serial, if the GPU is already done with it.
        long serial = batch.serial;
        VulkanException.check(vkEndCommandBuffer(batch.split ? batch.last : batch.cmd), "vkEndCommandBuffer");
        try (MemoryStack stack = stackPush()) {
            VkCommandBufferSubmitInfo.Buffer buffers = VkCommandBufferSubmitInfo.calloc(batch.uploadStarted ? 2 : 1, stack);
            if (batch.uploadStarted) {
                VkMemoryBarrier2.Buffer barrier = VkMemoryBarrier2.calloc(1, stack).sType$Default()
                        .srcStageMask(VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT).srcAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
                        .dstStageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT)
                        .dstAccessMask(VK_ACCESS_2_MEMORY_READ_BIT | VK_ACCESS_2_MEMORY_WRITE_BIT);
                vkCmdPipelineBarrier2(batch.upload, VkDependencyInfo.calloc(stack).sType$Default().pMemoryBarriers(barrier));
                VulkanException.check(vkEndCommandBuffer(batch.upload), "vkEndCommandBuffer");
                buffers.get(0).sType$Default().commandBuffer(batch.upload);
            }
            buffers.get(buffers.capacity() - 1).sType$Default().commandBuffer(batch.cmd);
            VkSemaphoreSubmitInfo.Buffer signals = VkSemaphoreSubmitInfo.calloc(signal == NULL ? 1 : 2, stack);
            signals.get(0).sType$Default().semaphore(timeline).value(batch.serial).stageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT);
            if (signal != NULL) {
                signals.get(1).sType$Default().semaphore(signal).stageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT);
            }
            VkSubmitInfo2.Buffer info = VkSubmitInfo2.calloc(batch.split ? 2 : 1, stack);
            info.get(0).sType$Default().pCommandBufferInfos(buffers);
            VkSubmitInfo2 end = info.get(info.capacity() - 1);
            if (batch.split) {
                VkCommandBufferSubmitInfo.Buffer last = VkCommandBufferSubmitInfo.calloc(1, stack).sType$Default().commandBuffer(batch.last);
                end.sType$Default().pCommandBufferInfos(last);
            }
            end.pSignalSemaphoreInfos(signals);
            if (wait != NULL) {
                end.pWaitSemaphoreInfos(VkSemaphoreSubmitInfo.calloc(1, stack).sType$Default().semaphore(wait).stageMask(waitStage));
            }
            synchronized (ctx.queueLock) {
                VulkanException.check(vkQueueSubmit2(ctx.queue, info, NULL), "vkQueueSubmit2");
            }
        }
        pending.add(batch);
        begin();
        return serial;
    }

    /** True when the GPU has finished the given serial. Never blocks. */
    public boolean isComplete(long serial) {
        if (serial > completed && serial < current.serial) poll();
        return serial <= completed;
    }

    /** Blocks until the serial is done. The serial must have been submitted. */
    public boolean await(long serial, long timeoutNanos) {
        if (isComplete(serial)) return true;
        if (serial >= current.serial) throw new IllegalStateException("Waiting for work that was not submitted");
        try (MemoryStack stack = stackPush()) {
            int result = vkWaitSemaphores(ctx.device, VkSemaphoreWaitInfo.calloc(stack).sType$Default()
                    .semaphoreCount(1).pSemaphores(stack.longs(timeline)).pValues(stack.longs(serial)), timeoutNanos);
            VulkanException.check(result, "vkWaitSemaphores");
            if (result == VK_TIMEOUT) return false;
        }
        poll();
        return true;
    }

    private void poll() {
        if (pending.isEmpty()) return;
        try (MemoryStack stack = stackPush()) {
            LongBuffer value = stack.mallocLong(1);
            VulkanException.check(vkGetSemaphoreCounterValue(ctx.device, timeline, value), "vkGetSemaphoreCounterValue");
            completed = Math.max(completed, value.get(0));
        }
        while (!dying.isEmpty() && dying.peek().serial <= completed) dying.poll().buffer.destroy();
        while (!pending.isEmpty() && pending.peek().serial <= completed) {
            Batch done = pending.poll();
            done.recycle();
            free.push(done);
            if (--untilTrim > 0) continue;
            // Loading a world or a shader pack needs far more than a normal frame.
            for (Batch batch : free) batch.trim(mostChunks);
            untilTrim = TRIM_INTERVAL;
            mostChunks = 0;
        }
    }

    /** Waits for the GPU and frees everything. Unsubmitted work is dropped. */
    @Override
    public void close() {
        ctx.waitIdle();
        pending.forEach(Batch::destroy);
        free.forEach(Batch::destroy);
        dying.forEach(d -> d.buffer.destroy());
        current.destroy();
        vkDestroySemaphore(ctx.device, timeline, null);
    }
}
