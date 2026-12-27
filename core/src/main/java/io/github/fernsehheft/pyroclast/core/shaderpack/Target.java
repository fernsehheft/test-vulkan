package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.VulkanContext;
import io.github.fernsehheft.pyroclast.core.VulkanImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

/** An image of the pack together with the views of it. */
final class Target {
    static final long READ_STAGES = VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT;
    private static final long DEPTH_STAGES = VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT;

    final VulkanImage image;
    /** For reading in shaders, with all mip levels. */
    final long view;
    /** The first mip level, for rendering. */
    final long attachment;
    final boolean integer;
    /** Images that shaders write to stay in one layout. */
    final boolean storage;
    private final VulkanContext ctx;

    Target(VulkanContext ctx, PackFormat format, int width, int height, int depth, boolean mips, boolean storage) {
        this(ctx, format.vulkan(), format.opaque(), format.integer(), width, height, depth, mips, storage);
    }

    static Target depth(VulkanContext ctx, int width, int height, boolean mips) {
        return new Target(ctx, VK_FORMAT_D32_SFLOAT, false, false, width, height, 1, mips, false);
    }

    /** An image for a finished picture. */
    static Target color(VulkanContext ctx, int format, int width, int height) {
        return new Target(ctx, format, false, false, width, height, 1, false, false);
    }

    private Target(VulkanContext ctx, int format, boolean opaque, boolean integer, int width, int height, int depth, boolean mips, boolean storage) {
        this.ctx = ctx;
        this.integer = integer;
        this.storage = storage;
        boolean isDepth = format == VK_FORMAT_D32_SFLOAT;
        int usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        if (isDepth) usage |= VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
        else if (depth == 1) usage |= VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
        if (storage) usage |= VK_IMAGE_USAGE_STORAGE_BIT;
        int levels = mips ? VulkanImage.maxMipLevels(width, height) : 1;
        image = new VulkanImage(ctx, format, width, height, depth, 1, levels, usage, false);
        int type = depth > 1 ? VK_IMAGE_VIEW_TYPE_3D : VK_IMAGE_VIEW_TYPE_2D;
        view = image.createView(type, 0, levels, opaque);
        attachment = image.createView(type, 0, 1);
    }

    int readLayout() {
        return storage ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    }

    void read(VkCommandBuffer cmd) {
        if (storage) image.transition(cmd, VK_IMAGE_LAYOUT_GENERAL, READ_STAGES, VK_ACCESS_2_SHADER_READ_BIT | VK_ACCESS_2_SHADER_WRITE_BIT);
        else image.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, READ_STAGES, VK_ACCESS_2_SHADER_READ_BIT);
    }

    void render(VkCommandBuffer cmd) {
        attach(cmd, image);
    }

    static void attach(VkCommandBuffer cmd, VulkanImage image) {
        if (image.aspect == VK_IMAGE_ASPECT_DEPTH_BIT) {
            image.transition(cmd, VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL, DEPTH_STAGES,
                    VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
        } else {
            image.transition(cmd, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT);
        }
    }

    void clear(VkCommandBuffer cmd, float r, float g, float b, float a) {
        image.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT);
        try (MemoryStack stack = stackPush()) {
            VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack).set(image.aspect, 0, image.mipLevels, 0, 1);
            if (image.aspect == VK_IMAGE_ASPECT_DEPTH_BIT) {
                vkCmdClearDepthStencilImage(cmd, image.handle, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VkClearDepthStencilValue.calloc(stack).depth(r), range);
                return;
            }
            VkClearColorValue value = VkClearColorValue.calloc(stack);
            if (integer) value.int32(0, (int) r).int32(1, (int) g).int32(2, (int) b).int32(3, (int) a);
            else value.float32(0, r).float32(1, g).float32(2, b).float32(3, a);
            vkCmdClearColorImage(cmd, image.handle, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, value, range);
        }
    }

    /** Copies the first mip level of an image with the same format and size. */
    static void copy(VkCommandBuffer cmd, VulkanImage from, VulkanImage to) {
        from.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
        to.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT);
        try (MemoryStack stack = stackPush()) {
            VkImageCopy.Buffer region = VkImageCopy.calloc(1, stack);
            region.srcSubresource().set(from.aspect, 0, 0, 1);
            region.dstSubresource().set(to.aspect, 0, 0, 1);
            region.extent().set(Math.min(from.width, to.width), Math.min(from.height, to.height), 1);
            vkCmdCopyImage(cmd, from.handle, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to.handle, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
        }
    }

    /** Fills the smaller mip levels from the first one. */
    void generateMips(VkCommandBuffer cmd) {
        if (image.mipLevels == 1) return;
        image.transition(cmd, VK_IMAGE_LAYOUT_GENERAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT);
        int filter = integer || image.aspect == VK_IMAGE_ASPECT_DEPTH_BIT ? VK_FILTER_NEAREST : VK_FILTER_LINEAR;
        try (MemoryStack stack = stackPush()) {
            VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
            for (int level = 1; level < image.mipLevels; level++) {
                if (level > 1) image.transition(cmd, VK_IMAGE_LAYOUT_GENERAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT);
                region.srcSubresource().set(image.aspect, level - 1, 0, 1);
                region.srcOffsets(1).set(Math.max(1, image.width >> level - 1), Math.max(1, image.height >> level - 1), 1);
                region.dstSubresource().set(image.aspect, level, 0, 1);
                region.dstOffsets(1).set(Math.max(1, image.width >> level), Math.max(1, image.height >> level), 1);
                vkCmdBlitImage(cmd, image.handle, VK_IMAGE_LAYOUT_GENERAL, image.handle, VK_IMAGE_LAYOUT_GENERAL, region, filter);
            }
        }
    }

    void release(Commands commands) {
        commands.defer(() -> {
            vkDestroyImageView(ctx.device, view, null);
            vkDestroyImageView(ctx.device, attachment, null);
            image.destroy();
        });
    }
}
