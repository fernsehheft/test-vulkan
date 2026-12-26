package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK13.*;

import java.nio.LongBuffer;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.*;

/** A 2D, 3D or cube image with its memory. All mip levels and layers share one tracked layout. */
public final class VulkanImage {
    public final long handle;
    public final int format;
    public final int width;
    public final int height;
    public final int depth;
    public final int layers;
    public final int mipLevels;
    public final int aspect;
    public final boolean cube;
    private final VulkanContext ctx;
    private final long allocation;

    private int layout = VK_IMAGE_LAYOUT_UNDEFINED;
    /** New images may occupy memory that earlier work used for something else. */
    private long lastStage = VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT;
    private long lastAccess = VK_ACCESS_2_NONE;

    /** The length of a complete mip chain, down to a single pixel. */
    public static int maxMipLevels(int width, int height) {
        return 32 - Integer.numberOfLeadingZeros(Math.max(width, height));
    }

    public VulkanImage(VulkanContext ctx, int format, int width, int height, int layers, int mipLevels, int usage, boolean cube) {
        this(ctx, format, width, height, 1, layers, mipLevels, usage, cube);
    }

    /** @param depth more than 1 for a 3D image */
    public VulkanImage(VulkanContext ctx, int format, int width, int height, int depth, int layers, int mipLevels, int usage, boolean cube) {
        this.ctx = ctx;
        this.format = format;
        this.width = width;
        this.height = height;
        this.depth = depth;
        this.layers = layers;
        this.mipLevels = mipLevels;
        this.cube = cube;
        this.aspect = switch (format) {
            case VK_FORMAT_D32_SFLOAT -> VK_IMAGE_ASPECT_DEPTH_BIT;
            case VK_FORMAT_D32_SFLOAT_S8_UINT -> VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT;
            default -> VK_IMAGE_ASPECT_COLOR_BIT;
        };
        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo info = VkImageCreateInfo.calloc(stack).sType$Default()
                    .flags(cube ? VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT : 0)
                    .imageType(depth > 1 ? VK_IMAGE_TYPE_3D : VK_IMAGE_TYPE_2D)
                    .format(format)
                    .mipLevels(mipLevels)
                    .arrayLayers(layers)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(usage)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            info.extent().set(width, height, depth);
            VmaAllocationCreateInfo alloc = VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE);
            LongBuffer image = stack.mallocLong(1);
            PointerBuffer memory = stack.mallocPointer(1);
            VulkanException.check(Vma.vmaCreateImage(ctx.allocator, info, alloc, image, memory, null),
                    "vmaCreateImage(" + width + "x" + height + ")");
            this.handle = image.get(0);
            this.allocation = memory.get(0);
        }
    }

    public int layout() {
        return layout;
    }

    /**
     * Moves the image to {@code newLayout} and makes earlier writes visible to the
     * given stage and access. Read-after-read in the same layout records nothing.
     */
    public void transition(VkCommandBuffer cmd, int newLayout, long stage, long access) {
        boolean wrote = (lastAccess & WRITES) != 0;
        boolean writes = (access & WRITES) != 0;
        if (layout == newLayout && !wrote && !writes) {
            if ((lastStage & stage) == stage && (lastAccess & access) == access) return;
        }
        try (MemoryStack stack = stackPush()) {
            VkImageMemoryBarrier2.Buffer barrier = VkImageMemoryBarrier2.calloc(1, stack).sType$Default()
                    .srcStageMask(lastStage)
                    .srcAccessMask(lastAccess & WRITES)
                    .dstStageMask(stage)
                    .dstAccessMask(access)
                    .oldLayout(layout)
                    .newLayout(newLayout)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(handle);
            barrier.subresourceRange().set(aspect, 0, mipLevels, 0, layers);
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barrier));
        }
        boolean stayedReadable = layout == newLayout && !wrote && !writes;
        lastStage = stayedReadable ? lastStage | stage : stage;
        lastAccess = stayedReadable ? lastAccess | access : access;
        layout = newLayout;
    }

    private static final long WRITES = VK_ACCESS_2_TRANSFER_WRITE_BIT
            | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT
            | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT
            | VK_ACCESS_2_SHADER_WRITE_BIT;

    public long createView(int viewType, int baseMip, int mipCount) {
        return createView(viewType, baseMip, mipCount, false);
    }

    /** @param opaque whether shaders should read 1 as the alpha of every pixel */
    public long createView(int viewType, int baseMip, int mipCount, boolean opaque) {
        try (MemoryStack stack = stackPush()) {
            VkImageViewCreateInfo info = VkImageViewCreateInfo.calloc(stack).sType$Default()
                    .image(handle).viewType(viewType).format(format);
            info.subresourceRange().set(aspect, baseMip, mipCount, 0, viewType == VK_IMAGE_VIEW_TYPE_CUBE ? 6 : 1);
            if (opaque) info.components().a(VK_COMPONENT_SWIZZLE_ONE);
            LongBuffer view = stack.mallocLong(1);
            VulkanException.check(vkCreateImageView(ctx.device, info, null, view), "vkCreateImageView");
            return view.get(0);
        }
    }

    public void destroy() {
        Vma.vmaDestroyImage(ctx.allocator, handle, allocation);
    }
}
