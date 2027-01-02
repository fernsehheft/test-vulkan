package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.VK10.*;

import com.mojang.blaze3d.opengl.GlBuffer;
import com.mojang.blaze3d.textures.TextureFormat;
import io.github.fernsehheft.pyroclast.core.BufferArena;
import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import io.github.fernsehheft.pyroclast.core.gl.VkGl;
import java.nio.LongBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkBufferViewCreateInfo;

/** A game buffer: its own VkBuffer, a slice of a shared one, or a slice of per-frame memory. */
final class VulkanGpuBuffer extends GlBuffer {
    final VulkanBuffer memory;
    /** Offset of this buffer inside {@link #memory}. */
    final long base;
    private final VulkanDevice device;
    private final boolean owned;
    private final BufferArena arena;
    private final BufferArena.Slice slice;
    /** Name for the OpenGL calls of other mods, or 0 for memory that is shared with other buffers. */
    private final int openGlName;
    private long texelView = NULL;
    private long closedSerial;
    /** Serial of the last submission that uses this buffer in the main command buffer. */
    long usedSerial;
    /** Set if the buffer is drawn as terrain. Recording the use of every single buffer would cost too much. */
    SectionDraws draws;
    /** Serial of the last submission that fills this buffer in the upload command buffer. */
    long uploadSerial;

    VulkanGpuBuffer(VulkanDevice device, int usage, long size, VulkanBuffer memory) {
        // Other mods use the game's buffers in OpenGL calls of their own.
        this(device, usage, size, memory, 0, true, VkGl.adoptBuffer(memory, 0, size));
    }

    VulkanGpuBuffer(VulkanDevice device, int usage, long size, VulkanBuffer memory, long base, boolean owned) {
        this(device, usage, size, memory, base, owned, 0);
    }

    private VulkanGpuBuffer(VulkanDevice device, int usage, long size, VulkanBuffer memory, long base, boolean owned, int openGlName) {
        super(null, null, usage, size, openGlName, null);
        this.openGlName = openGlName;
        this.device = device;
        this.memory = memory;
        this.base = base;
        this.owned = owned;
        this.arena = null;
        this.slice = null;
    }

    VulkanGpuBuffer(VulkanDevice device, int usage, long size, BufferArena arena, BufferArena.Slice slice) {
        super(null, null, usage, size, 0, null);
        this.openGlName = 0;
        this.device = device;
        this.memory = slice.block().buffer;
        this.base = slice.offset();
        this.owned = true;
        this.arena = arena;
        this.slice = slice;
    }

    long texelView(TextureFormat format) {
        if (texelView == NULL) {
            try (MemoryStack stack = stackPush()) {
                LongBuffer view = stack.mallocLong(1);
                VulkanException.check(vkCreateBufferView(device.context.device, VkBufferViewCreateInfo.calloc(stack).sType$Default()
                        .buffer(memory.handle).format(VulkanConst.format(format)).offset(base).range(size()), null, view), "vkCreateBufferView");
                texelView = view.get(0);
            }
        }
        return texelView;
    }

    /**
     * True when the memory may already be gone. A buffer closed since the last submission can still be drawn with, and
     * the game does that: it replaces its shared index buffer by a larger one while earlier draws still use it.
     */
    boolean isGone() {
        return closed && closedSerial != device.commands.currentSerial();
    }

    long lastUse() {
        return draws == null ? usedSerial : Math.max(usedSerial, draws.lastUse());
    }

    /** True when no submitted or recorded GPU work still refers to this buffer. */
    boolean isIdle() {
        return device.commands.isComplete(lastUse()) && device.commands.isComplete(uploadSerial);
    }

    @Override
    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        closedSerial = device.commands.currentSerial();
        if (openGlName != 0) VkGl.releaseBuffer(openGlName);
        if (!owned) return;
        long view = texelView;
        device.commands.defer(() -> {
            if (view != NULL) vkDestroyBufferView(device.context.device, view, null);
            if (slice != null) arena.free(slice);
            else memory.destroy();
        });
    }
}
