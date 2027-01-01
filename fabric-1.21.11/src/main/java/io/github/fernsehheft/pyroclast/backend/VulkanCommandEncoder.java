package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuQuery;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.GpuTimes;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Supplier;
import net.minecraft.util.ARGB;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

/**
 * Records the game's commands.
 *
 * <p>The game opens a render pass for almost every draw. Starting and ending
 * rendering is expensive on the GPU, so a Vulkan rendering scope stays open after
 * the game closes its pass and is reused if the next pass has the same targets.
 * Anything that is not allowed inside a scope calls {@link #endRendering} first.
 */
final class VulkanCommandEncoder implements CommandEncoder {
    private static final int TIMER_QUERIES = 128;

    private final VulkanDevice device;
    private final Commands commands;
    private boolean inPass;

    // The open rendering scope.
    private boolean rendering;
    private @Nullable VulkanTexture colorTarget;
    private int colorMip;
    private @Nullable VulkanTexture depthTarget;
    private int depthMip;

    // The targets of the game's open pass, to continue it after OpenGL calls of a mod.
    private @Nullable VulkanTexture passColor;
    private int passColorMip;
    /** The open pass belongs to a shader pack, which begins its own rendering. */
    private boolean packPass;
    private @Nullable VulkanTexture passDepth;
    private int passDepthMip;
    /** Whether OpenGL calls of a mod recorded the latest commands. */
    private boolean openGlActive;
    /** Changes whenever everything bound in the command buffer was lost during a pass. */
    int interruptions;

    /** Textures that were written and must become shader-readable before the next scope. */
    private final List<VulkanTexture> unsettled = new ArrayList<>();
    private boolean bufferWritesPending;

    // State bound in the command buffer, to skip redundant calls.
    long boundPipeline;
    long boundVertexBuffer;
    long boundVertexOffset;
    long boundIndexBuffer;
    long boundIndexOffset;
    int boundIndexType;
    int scissorX, scissorY, scissorWidth, scissorHeight;

    private final long timerPool;
    private int nextTimer;
    private final @Nullable GpuTimes times;
    private String part = "";

    VulkanCommandEncoder(VulkanDevice device) {
        this.device = device;
        this.commands = device.commands;
        this.times = GpuTimes.ENABLED ? new GpuTimes(device.context, commands) : null;
        try (MemoryStack stack = stackPush()) {
            LongBuffer pool = stack.mallocLong(1);
            VulkanException.check(vkCreateQueryPool(device.context.device, VkQueryPoolCreateInfo.calloc(stack).sType$Default()
                    .queryType(VK_QUERY_TYPE_TIMESTAMP).queryCount(TIMER_QUERIES * 2), null, pool), "vkCreateQueryPool");
            timerPool = pool.get(0);
        }
    }

    // ---- rendering scopes ----

    @Override
    public RenderPass createRenderPass(Supplier<String> label, GpuTextureView color, OptionalInt clearColor) {
        return createRenderPass(label, color, clearColor, null, OptionalDouble.empty());
    }

    @Override
    public RenderPass createRenderPass(Supplier<String> label, GpuTextureView color, OptionalInt clearColor,
            @Nullable GpuTextureView depth, OptionalDouble clearDepth) {
        requireOutsidePass();
        requireTarget(color.texture(), color.isClosed());
        if (depth != null) requireTarget(depth.texture(), depth.isClosed());
        if (device.packs != null && device.packs.captures(color, depth)) {
            leaveScope();
            inPass = true;
            packPass = true;
            return new VulkanRenderPass(device, this, color.getWidth(0), color.getHeight(0), device.packs);
        }
        if (times != null) part = label.get();
        beginRendering((VulkanTexture) color.texture(), color.baseMipLevel(), clearColor,
                depth == null ? null : (VulkanTexture) depth.texture(), depth == null ? 0 : depth.baseMipLevel(),
                depth == null ? OptionalDouble.empty() : clearDepth);
        inPass = true;
        packPass = false;
        passColor = colorTarget;
        passColorMip = colorMip;
        passDepth = depthTarget;
        passDepthMip = depthMip;
        return new VulkanRenderPass(device, this, color.getWidth(0), color.getHeight(0), null);
    }

    private static void requireTarget(GpuTexture texture, boolean viewClosed) {
        if (viewClosed) throw new IllegalStateException("Render target " + texture.getLabel() + " is closed");
        if ((texture.usage() & GpuTexture.USAGE_RENDER_ATTACHMENT) == 0) {
            throw new IllegalStateException("Texture " + texture.getLabel() + " must have USAGE_RENDER_ATTACHMENT");
        }
        if (texture.getDepthOrLayers() > 1) {
            throw new UnsupportedOperationException("Textures with multiple depths or layers are not yet supported as an attachment");
        }
    }

    private void requireOutsidePass() {
        if (inPass) throw new IllegalStateException("Close the existing render pass before performing additional commands");
        resume();
    }

    void finishPass() {
        inPass = false;
    }

    /** Called before OpenGL calls of a mod record their first command. */
    void yieldToOpenGl() {
        endRendering();
        settle(null, null);
        flushBufferWrites();
        openGlActive = true;
    }

    /** Called before the game records. Continues after OpenGL calls of a mod, inside a pass if one is open. */
    void resume() {
        if (!openGlActive) return;
        openGlActive = false;
        for (VulkanTexture texture : OpenGlBridge.suspend()) markWritten(texture);
        invalidateState();
        interruptions++;
        if (inPass && !packPass) beginRendering(passColor, passColorMip, OptionalInt.empty(), passDepth, passDepthMip, OptionalDouble.empty());
    }

    private void beginRendering(@Nullable VulkanTexture color, int newColorMip, OptionalInt clearColor,
            @Nullable VulkanTexture depth, int newDepthMip, OptionalDouble clearDepth) {
        if (rendering && colorTarget == color && depthTarget == depth && colorMip == newColorMip && depthMip == newDepthMip
                && canContinue()) {
            if (clearColor.isPresent() || clearDepth.isPresent()) {
                VulkanTexture size = color != null ? color : depth;
                int mip = color != null ? newColorMip : newDepthMip;
                clearAttachments(clearColor, clearDepth, 0, 0, size.getWidth(mip), size.getHeight(mip));
            }
            return;
        }
        endRendering();
        VkCommandBuffer cmd = commands.cmd();
        settle(color, depth);
        flushBufferWrites();
        VulkanTexture any = color != null ? color : depth;
        int width = any.getWidth(color != null ? newColorMip : newDepthMip);
        int height = any.getHeight(color != null ? newColorMip : newDepthMip);
        try (MemoryStack stack = stackPush()) {
            VkRenderingInfo info = VkRenderingInfo.calloc(stack).sType$Default().layerCount(1);
            info.renderArea().extent().set(width, height);
            if (color != null) {
                color.image.transition(cmd, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                        VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT);
                markWritten(color);
                VkRenderingAttachmentInfo.Buffer attachment = VkRenderingAttachmentInfo.calloc(1, stack).sType$Default()
                        .imageView(color.attachmentView(newColorMip))
                        .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                        .loadOp(clearColor.isPresent() ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
                if (clearColor.isPresent()) setColor(attachment.get(0).clearValue().color(), clearColor.getAsInt());
                info.pColorAttachments(attachment);
            }
            if (depth != null) {
                depth.image.transition(cmd, VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL,
                        VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                        VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
                markWritten(depth);
                VkRenderingAttachmentInfo attachment = VkRenderingAttachmentInfo.calloc(stack).sType$Default()
                        .imageView(depth.attachmentView(newDepthMip))
                        .imageLayout(VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL)
                        .loadOp(clearDepth.isPresent() ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
                if (clearDepth.isPresent()) attachment.clearValue().depthStencil().depth((float) clearDepth.getAsDouble());
                info.pDepthAttachment(attachment);
            }
            if (times != null) times.begin(part);
            vkCmdBeginRendering(cmd, info);
            VkViewport.Buffer viewport = VkViewport.calloc(1, stack).width(width).height(height).maxDepth(1f);
            vkCmdSetViewport(cmd, 0, viewport);
        }
        rendering = true;
        colorTarget = color;
        depthTarget = depth;
        colorMip = newColorMip;
        depthMip = newDepthMip;
        invalidateState();
    }

    /** A texture written since the scope began needs a barrier, which is only possible outside of it. */
    private boolean canContinue() {
        if (bufferWritesPending || times != null) return false;
        for (VulkanTexture texture : unsettled) {
            if (texture != colorTarget && texture != depthTarget) return false;
        }
        return true;
    }

    /** Makes everything ready for a shader pack to draw or to read. Its own rendering goes on if nothing is waiting. */
    void leaveScope() {
        resume();
        if (!rendering && unsettled.isEmpty() && !bufferWritesPending) return;
        endRendering();
        settle(null, null);
        flushBufferWrites();
    }

    /** A shader pack drew to this texture. */
    void changedOutside(VulkanTexture texture) {
        markWritten(texture);
        invalidateState();
    }

    void endRendering() {
        if (device.packs != null) device.packs.endScope();
        if (!rendering) return;
        vkCmdEndRendering(commands.cmd());
        if (times != null) times.end();
        rendering = false;
        colorTarget = null;
        depthTarget = null;
    }

    void invalidateState() {
        boundPipeline = 0;
        boundVertexBuffer = 0;
        boundIndexBuffer = 0;
        scissorWidth = -1;
    }

    void endFrame() {
        if (times != null) times.endFrame();
    }

    /** The recorded work moved to the GPU, so a new command buffer without any state is active. */
    void onSubmitted() {
        invalidateState();
    }

    long submit() {
        resume();
        endRendering();
        long serial = commands.submit();
        onSubmitted();
        return serial;
    }

    private void markWritten(VulkanTexture texture) {
        texture.usedSerial = commands.currentSerial();
        queueSettle(texture);
    }

    private void queueSettle(VulkanTexture texture) {
        if (!texture.unsettled) {
            texture.unsettled = true;
            unsettled.add(texture);
        }
    }

    void forget(VulkanTexture texture) {
        if (texture == colorTarget || texture == depthTarget) endRendering();
        if (texture.unsettled) {
            texture.unsettled = false;
            unsettled.remove(texture);
        }
    }

    private void settle(@Nullable VulkanTexture exceptColor, @Nullable VulkanTexture exceptDepth) {
        for (VulkanTexture texture : unsettled) {
            texture.unsettled = false;
            if (texture == exceptColor || texture == exceptDepth) continue;
            texture.image.transition(commands.cmd(), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_READ_BIT);
            texture.usedSerial = commands.currentSerial();
        }
        unsettled.clear();
    }

    private void flushBufferWrites() {
        if (!bufferWritesPending) return;
        bufferWritesPending = false;
        memoryBarrier(commands.cmd(), VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT,
                VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK_ACCESS_2_MEMORY_READ_BIT | VK_ACCESS_2_MEMORY_WRITE_BIT);
    }

    private static void memoryBarrier(VkCommandBuffer cmd, long srcStage, long srcAccess, long dstStage, long dstAccess) {
        try (MemoryStack stack = stackPush()) {
            VkMemoryBarrier2.Buffer barrier = VkMemoryBarrier2.calloc(1, stack).sType$Default()
                    .srcStageMask(srcStage).srcAccessMask(srcAccess).dstStageMask(dstStage).dstAccessMask(dstAccess);
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pMemoryBarriers(barrier));
        }
    }

    int colorFormat() {
        return colorTarget == null ? VK_FORMAT_UNDEFINED : colorTarget.image.format;
    }

    int depthFormat() {
        return depthTarget == null ? VK_FORMAT_UNDEFINED : depthTarget.image.format;
    }

    // ---- clears ----

    private static void setColor(VkClearColorValue value, int argb) {
        value.float32(0, ARGB.redFloat(argb)).float32(1, ARGB.greenFloat(argb)).float32(2, ARGB.blueFloat(argb)).float32(3, ARGB.alphaFloat(argb));
    }

    private void clearAttachments(OptionalInt color, OptionalDouble depth, int x, int y, int width, int height) {
        try (MemoryStack stack = stackPush()) {
            VkClearAttachment.Buffer clears = VkClearAttachment.calloc((color.isPresent() ? 1 : 0) + (depth.isPresent() ? 1 : 0), stack);
            if (color.isPresent()) {
                VkClearAttachment clear = clears.get();
                clear.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).colorAttachment(0);
                setColor(clear.clearValue().color(), color.getAsInt());
            }
            if (depth.isPresent()) {
                VkClearAttachment clear = clears.get();
                clear.aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT);
                clear.clearValue().depthStencil().depth((float) depth.getAsDouble());
            }
            VkClearRect.Buffer rect = VkClearRect.calloc(1, stack).layerCount(1);
            rect.rect().offset().set(x, y);
            rect.rect().extent().set(width, height);
            vkCmdClearAttachments(commands.cmd(), clears.flip(), rect);
        }
    }

    @Override
    public void clearColorTexture(GpuTexture color, int value) {
        requireOutsidePass();
        requireTarget(color, color.isClosed());
        beginRendering((VulkanTexture) color, 0, OptionalInt.of(value), null, 0, OptionalDouble.empty());
    }

    @Override
    public void clearColorAndDepthTextures(GpuTexture color, int value, GpuTexture depth, double depthValue) {
        requireOutsidePass();
        requireTarget(color, color.isClosed());
        requireTarget(depth, depth.isClosed());
        beginRendering((VulkanTexture) color, 0, OptionalInt.of(value), (VulkanTexture) depth, 0, OptionalDouble.of(depthValue));
    }

    @Override
    public void clearColorAndDepthTextures(GpuTexture color, int value, GpuTexture depth, double depthValue, int x, int y, int width, int height) {
        requireOutsidePass();
        requireTarget(color, color.isClosed());
        requireTarget(depth, depth.isClosed());
        if (x < 0 || y < 0 || width <= 0 || height <= 0 || x + width > color.getWidth(0) || y + height > color.getHeight(0)) {
            throw new IllegalArgumentException("Clear region is outside of the texture");
        }
        beginRendering((VulkanTexture) color, 0, OptionalInt.empty(), (VulkanTexture) depth, 0, OptionalDouble.empty());
        clearAttachments(OptionalInt.of(value), OptionalDouble.of(depthValue), x, y, width, height);
    }

    @Override
    public void clearDepthTexture(GpuTexture depth, double value) {
        requireOutsidePass();
        requireTarget(depth, depth.isClosed());
        if (rendering && depthTarget == depth && depthMip == 0) {
            clearAttachments(OptionalInt.empty(), OptionalDouble.of(value), 0, 0,
                    depth.getWidth(0), depth.getHeight(0));
            return;
        }
        beginRendering(null, 0, OptionalInt.empty(), (VulkanTexture) depth, 0, OptionalDouble.of(value));
    }

    // ---- buffers ----

    @Override
    public void writeToBuffer(GpuBufferSlice target, ByteBuffer data) {
        requireOutsidePass();
        VulkanGpuBuffer buffer = open(target.buffer());
        if ((buffer.usage() & GpuBuffer.USAGE_COPY_DST) == 0) {
            throw new IllegalStateException("Buffer needs USAGE_COPY_DST to be a destination for a copy");
        }
        if (data.remaining() > target.length()) {
            throw new IllegalArgumentException("Cannot write " + data.remaining() + " bytes into a slice of length " + target.length());
        }
        write(buffer, target.offset(), data);
    }

    private static VulkanGpuBuffer open(GpuBuffer buffer) {
        if (buffer.isClosed()) throw new IllegalStateException("Buffer already closed");
        return (VulkanGpuBuffer) buffer;
    }

    void write(VulkanGpuBuffer buffer, long offset, ByteBuffer data) {
        int size = data.remaining();
        if (size == 0) return;
        if (buffer.memory.isMapped() && buffer.isIdle()) {
            memCopy(memAddress(data), buffer.memory.mapped + buffer.base + offset, size);
            buffer.memory.flush(buffer.base + offset, size);
            return;
        }
        Commands.Transient staging = commands.allocate(size, 16);
        memCopy(memAddress(data), staging.address(), size);
        copy(staging.buffer().handle, staging.offset(), buffer, offset, size);
    }

    private void copy(long source, long sourceOffset, VulkanGpuBuffer target, long offset, long size) {
        long serial = commands.currentSerial();
        VkCommandBuffer cmd;
        if (target.lastUse() == serial) {
            // Earlier draws in this frame read the old contents, so order matters.
            endRendering();
            cmd = commands.cmd();
            memoryBarrier(cmd, VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK_ACCESS_2_MEMORY_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT);
            bufferWritesPending = true;
        } else {
            cmd = commands.uploadCmd();
            if (target.uploadSerial == serial) {
                memoryBarrier(cmd, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT);
            }
            target.uploadSerial = serial;
        }
        copyRegion(cmd, source, sourceOffset, target.memory.handle, target.base + offset, size);
    }

    private static void copyRegion(VkCommandBuffer cmd, long source, long sourceOffset, long target, long targetOffset, long size) {
        try (MemoryStack stack = stackPush()) {
            vkCmdCopyBuffer(cmd, source, target, VkBufferCopy.calloc(1, stack).srcOffset(sourceOffset).dstOffset(targetOffset).size(size));
        }
    }

    @Override
    public GpuBuffer.MappedView mapBuffer(GpuBuffer buffer, boolean read, boolean write) {
        return mapBuffer(buffer.slice(), read, write);
    }

    @Override
    public GpuBuffer.MappedView mapBuffer(GpuBufferSlice slice, boolean read, boolean write) {
        requireOutsidePass();
        VulkanGpuBuffer buffer = open(slice.buffer());
        if (!read && !write) throw new IllegalArgumentException("At least read or write must be true");
        if (read && (buffer.usage() & GpuBuffer.USAGE_MAP_READ) == 0) throw new IllegalStateException("Buffer is not readable");
        if (write && (buffer.usage() & GpuBuffer.USAGE_MAP_WRITE) == 0) throw new IllegalStateException("Buffer is not writable");
        if (slice.offset() + slice.length() > buffer.size()) throw new IllegalArgumentException("Cannot map more data than this buffer can hold");
        long start = buffer.base + slice.offset();
        if (read) buffer.memory.invalidate(start, slice.length());
        ByteBuffer data = memByteBuffer(buffer.memory.mapped + start, (int) slice.length());
        return new GpuBuffer.MappedView() {
            private boolean closed;

            @Override
            public ByteBuffer data() {
                return data;
            }

            @Override
            public void close() {
                if (!closed && write) buffer.memory.flush(start, slice.length());
                closed = true;
            }
        };
    }

    @Override
    public void copyToBuffer(GpuBufferSlice source, GpuBufferSlice target) {
        requireOutsidePass();
        VulkanGpuBuffer from = open(source.buffer());
        VulkanGpuBuffer to = open(target.buffer());
        if ((from.usage() & GpuBuffer.USAGE_COPY_SRC) == 0) throw new IllegalStateException("Source buffer needs USAGE_COPY_SRC");
        if ((to.usage() & GpuBuffer.USAGE_COPY_DST) == 0) throw new IllegalStateException("Target buffer needs USAGE_COPY_DST");
        if (source.length() != target.length()) throw new IllegalArgumentException("Copy source and target must have the same length");
        // The source may have been written in this frame, so keep this in the main order.
        to.usedSerial = from.usedSerial = commands.currentSerial();
        copy(from.memory.handle, from.base + source.offset(), to, target.offset(), source.length());
    }

    // ---- textures ----

    /** Gives a new texture defined contents, as OpenGL drivers do. */
    void initialize(VulkanTexture texture) {
        VkCommandBuffer cmd = commands.uploadCmd();
        transferDestination(cmd, texture);
        try (MemoryStack stack = stackPush()) {
            VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack)
                    .set(texture.image.aspect, 0, texture.image.mipLevels, 0, texture.getDepthOrLayers());
            if (texture.getFormat().hasDepthAspect()) {
                vkCmdClearDepthStencilImage(cmd, texture.image.handle, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        VkClearDepthStencilValue.calloc(stack).depth(1f), range);
            } else {
                vkCmdClearColorImage(cmd, texture.image.handle, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VkClearColorValue.calloc(stack), range);
            }
        }
        queueSettle(texture);
    }

    private static void transferDestination(VkCommandBuffer cmd, VulkanTexture texture) {
        texture.image.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT);
    }

    @Override
    public void writeToTexture(GpuTexture texture, NativeImage image) {
        int width = texture.getWidth(0);
        int height = texture.getHeight(0);
        if (image.getWidth() != width || image.getHeight() != height) {
            throw new IllegalArgumentException("Cannot replace texture of size " + width + "x" + height
                    + " with image of size " + image.getWidth() + "x" + image.getHeight());
        }
        writeToTexture(texture, image, 0, 0, 0, 0, width, height, 0, 0);
    }

    @Override
    public void writeToTexture(GpuTexture texture, NativeImage image, int mip, int layer, int x, int y, int width, int height, int sourceX, int sourceY) {
        if (sourceX + width > image.getWidth() || sourceY + height > image.getHeight()) {
            throw new IllegalArgumentException("Copy source (" + image.getWidth() + "x" + image.getHeight() + ") is not large enough to read "
                    + width + "x" + height + " from " + sourceX + "," + sourceY);
        }
        int components = image.format().components();
        long source = image.getPointer() + (sourceX + (long) sourceY * image.getWidth()) * components;
        upload(texture, source, (long) image.getWidth() * components, components, mip, layer, x, y, width, height);
    }

    @Override
    public void writeToTexture(GpuTexture texture, ByteBuffer data, NativeImage.Format format, int mip, int layer, int x, int y, int width, int height) {
        int components = format.components();
        if (width * height * components > data.remaining()) {
            throw new IllegalArgumentException("Copy would overrun the source buffer (remaining length of " + data.remaining()
                    + ", but copy is " + width + "x" + height + " of format " + format + ")");
        }
        upload(texture, memAddress(data), (long) width * components, components, mip, layer, x, y, width, height);
    }

    private void upload(GpuTexture target, long source, long sourceStride, int components, int mip, int layer, int x, int y, int width, int height) {
        requireOutsidePass();
        if (mip < 0 || mip >= target.getMipLevels()) throw new IllegalArgumentException("Invalid mipLevel " + mip);
        if (layer >= target.getDepthOrLayers()) throw new UnsupportedOperationException("Layer " + layer + " is out of range");
        if (x + width > target.getWidth(mip) || y + height > target.getHeight(mip)) {
            throw new IllegalArgumentException("Dest texture (" + target.getWidth(mip) + "x" + target.getHeight(mip)
                    + ") is not large enough to write " + width + "x" + height + " at " + x + "," + y + " (mip level " + mip + ")");
        }
        if (target.isClosed()) throw new IllegalStateException("Destination texture is closed");
        if ((target.usage() & GpuTexture.USAGE_COPY_DST) == 0) {
            throw new IllegalStateException("Texture must have USAGE_COPY_DST to be a destination for a write");
        }
        if (width == 0 || height == 0) return;

        VulkanTexture texture = (VulkanTexture) target;
        int pixel = texture.getFormat().pixelSize();
        Commands.Transient staging = commands.allocate((long) width * height * pixel, 16);
        copyPixels(source, sourceStride, components, staging.address(), pixel, width, height);

        VkCommandBuffer cmd;
        if (texture.usedSerial == commands.currentSerial()) {
            endRendering();
            cmd = commands.cmd();
        } else {
            cmd = commands.uploadCmd();
        }
        transferDestination(cmd, texture);
        try (MemoryStack stack = stackPush()) {
            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack).bufferOffset(staging.offset());
            region.imageSubresource().set(texture.image.aspect, mip, layer, 1);
            region.imageOffset().set(x, y, 0);
            region.imageExtent().set(width, height, 1);
            vkCmdCopyBufferToImage(cmd, staging.buffer().handle, texture.image.handle, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
        }
        queueSettle(texture);
    }

    /** Copies rows and converts between channel counts the way OpenGL does: missing colors are 0, missing alpha is 1. */
    private static void copyPixels(long source, long stride, int components, long target, int pixel, int width, int height) {
        long row = (long) width * pixel;
        if (components == pixel) {
            if (stride == row) {
                memCopy(source, target, row * height);
            } else {
                for (int i = 0; i < height; i++) memCopy(source + i * stride, target + i * row, row);
            }
            return;
        }
        for (int i = 0; i < height; i++) {
            for (int j = 0; j < width; j++) {
                long from = source + i * stride + (long) j * components;
                long to = target + i * row + (long) j * pixel;
                for (int c = 0; c < pixel; c++) {
                    memPutByte(to + c, c < components ? memGetByte(from + c) : (byte) (c == 3 ? 255 : 0));
                }
            }
        }
    }

    @Override
    public void copyTextureToBuffer(GpuTexture texture, GpuBuffer buffer, long offset, Runnable callback, int mip) {
        copyTextureToBuffer(texture, buffer, offset, callback, mip, 0, 0, texture.getWidth(mip), texture.getHeight(mip));
    }

    @Override
    public void copyTextureToBuffer(GpuTexture source, GpuBuffer target, long offset, Runnable callback, int mip, int x, int y, int width, int height) {
        requireOutsidePass();
        VulkanGpuBuffer buffer = open(target);
        requireCopySource(source);
        if ((buffer.usage() & GpuBuffer.USAGE_COPY_DST) == 0) throw new IllegalArgumentException("Buffer needs USAGE_COPY_DST");
        if (mip < 0 || mip >= source.getMipLevels()) throw new IllegalArgumentException("Invalid mipLevel " + mip);
        if (x + width > source.getWidth(mip) || y + height > source.getHeight(mip)) {
            throw new IllegalArgumentException("Copy source texture is not large enough to read " + width + "x" + height + " from " + x + "," + y);
        }
        if ((long) width * height * source.getFormat().pixelSize() + offset > buffer.size()) {
            throw new IllegalArgumentException("Buffer of size " + buffer.size() + " is not large enough to hold " + width + "x" + height + " pixels");
        }
        VulkanTexture texture = (VulkanTexture) source;
        endRendering();
        VkCommandBuffer cmd = commands.cmd();
        transferSource(cmd, texture);
        flushBufferWrites();
        // The buffer may occupy memory that earlier submissions used for something else.
        memoryBarrier(cmd, VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK_ACCESS_2_MEMORY_WRITE_BIT,
                VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT);
        buffer.usedSerial = commands.currentSerial();
        try (MemoryStack stack = stackPush()) {
            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack).bufferOffset(buffer.base + offset);
            region.imageSubresource().set(texture.image.aspect, mip, 0, 1);
            region.imageOffset().set(x, y, 0);
            region.imageExtent().set(width, height, 1);
            vkCmdCopyImageToBuffer(cmd, texture.image.handle, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer.memory.handle, region);
        }
        memoryBarrier(cmd, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT,
                VK_PIPELINE_STAGE_2_HOST_BIT | VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK_ACCESS_2_HOST_READ_BIT | VK_ACCESS_2_MEMORY_READ_BIT | VK_ACCESS_2_MEMORY_WRITE_BIT);
        RenderSystem.queueFencedTask(callback);
    }

    private static void requireCopySource(GpuTexture texture) {
        if (texture.isClosed()) throw new IllegalStateException("Source texture is closed");
        if ((texture.usage() & GpuTexture.USAGE_COPY_SRC) == 0) throw new IllegalArgumentException("Texture needs USAGE_COPY_SRC to be a source for a copy");
        if (texture.getDepthOrLayers() > 1) {
            throw new UnsupportedOperationException("Textures with multiple depths or layers are not yet supported for copying");
        }
    }

    private void transferSource(VkCommandBuffer cmd, VulkanTexture texture) {
        texture.image.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
        markWritten(texture);
    }

    @Override
    public void copyTextureToTexture(GpuTexture source, GpuTexture target, int mip, int x, int y, int sourceX, int sourceY, int width, int height) {
        requireOutsidePass();
        requireCopySource(source);
        if (target.isClosed()) throw new IllegalStateException("Destination texture is closed");
        if ((target.usage() & GpuTexture.USAGE_COPY_DST) == 0) throw new IllegalArgumentException("Texture needs USAGE_COPY_DST");
        if (mip < 0 || mip >= source.getMipLevels() || mip >= target.getMipLevels()) throw new IllegalArgumentException("Invalid mipLevel " + mip);
        if (x + width > target.getWidth(mip) || y + height > target.getHeight(mip)
                || sourceX + width > source.getWidth(mip) || sourceY + height > source.getHeight(mip)) {
            throw new IllegalArgumentException("Copy of " + width + "x" + height + " does not fit the source or destination texture");
        }
        VulkanTexture from = (VulkanTexture) source;
        VulkanTexture to = (VulkanTexture) target;
        endRendering();
        VkCommandBuffer cmd = commands.cmd();
        transferSource(cmd, from);
        transferDestination(cmd, to);
        markWritten(to);
        try (MemoryStack stack = stackPush()) {
            VkImageCopy.Buffer region = VkImageCopy.calloc(1, stack);
            region.srcSubresource().set(from.image.aspect, mip, 0, 1);
            region.srcOffset().set(sourceX, sourceY, 0);
            region.dstSubresource().set(to.image.aspect, mip, 0, 1);
            region.dstOffset().set(x, y, 0);
            region.extent().set(width, height, 1);
            vkCmdCopyImage(cmd, from.image.handle, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to.image.handle, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
        }
    }

    @Override
    public void presentTexture(GpuTextureView view) {
        requireOutsidePass();
        if (view.texture().getFormat() != TextureFormat.RGBA8) throw new IllegalStateException("Cannot present a non-color texture!");
        endRendering();
        VulkanTexture texture = (VulkanTexture) view.texture();
        device.present(texture, view.getWidth(0), view.getHeight(0));
        markWritten(texture);
    }

    // ---- synchronization ----

    @Override
    public GpuFence createFence() {
        requireOutsidePass();
        // The game asks after every frame. Waiting for the next one as well would keep the GPU from working ahead.
        long serial = commands.recordedSerial();
        return new GpuFence() {
            @Override
            public void close() {}

            @Override
            public boolean awaitCompletion(long timeout) {
                if (commands.isComplete(serial)) return true;
                if (timeout == 0) return false;
                if (serial >= commands.currentSerial()) submit();
                return commands.await(serial, timeout);
            }
        };
    }

    private final class TimerQuery implements GpuQuery {
        final int first;
        long serial = Long.MAX_VALUE;

        TimerQuery(int first) {
            this.first = first;
        }

        @Override
        public OptionalLong getValue() {
            if (serial == Long.MAX_VALUE || !commands.isComplete(serial)) return OptionalLong.empty();
            try (MemoryStack stack = stackPush()) {
                LongBuffer values = stack.mallocLong(2);
                int result = vkGetQueryPoolResults(device.context.device, timerPool, first, 2, values, 8, VK_QUERY_RESULT_64_BIT);
                if (result != VK_SUCCESS) return OptionalLong.empty();
                return OptionalLong.of((long) ((values.get(1) - values.get(0)) * (double) device.context.timestampPeriod));
            }
        }

        @Override
        public void close() {}
    }

    @Override
    public GpuQuery timerQueryBegin() {
        resume();
        endRendering();
        TimerQuery query = new TimerQuery(nextTimer * 2);
        nextTimer = (nextTimer + 1) % TIMER_QUERIES;
        vkCmdResetQueryPool(commands.cmd(), timerPool, query.first, 2);
        vkCmdWriteTimestamp2(commands.cmd(), VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, timerPool, query.first);
        return query;
    }

    @Override
    public void timerQueryEnd(GpuQuery query) {
        resume();
        TimerQuery timer = (TimerQuery) query;
        endRendering();
        vkCmdWriteTimestamp2(commands.cmd(), VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, timerPool, timer.first + 1);
        timer.serial = commands.currentSerial();
    }
}
