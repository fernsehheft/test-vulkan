package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK13.*;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.concurrent.locks.LockSupport;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

/** Presents a finished image to the window. The image is copied with a vertical flip if asked. */
public final class Swapchain implements AutoCloseable {
    private static final int ACQUIRE_SEMAPHORES = 4;

    private final VulkanContext ctx;
    private final Commands commands;
    private final long[] acquireSemaphores = new long[ACQUIRE_SEMAPHORES];
    private int acquireIndex;
    private long handle;
    private long[] images = new long[0];
    private long[] presentSemaphores = new long[0];
    private int width;
    private int height;
    private boolean vsync;
    private boolean stale = true;
    private int acquired = -1;
    private long acquiredSemaphore;
    private final Presenter presenter = EngineOptions.presentThread ? new Presenter() : null;

    public Swapchain(VulkanContext ctx, Commands commands) {
        this.ctx = ctx;
        this.commands = commands;
        for (int i = 0; i < ACQUIRE_SEMAPHORES; i++) acquireSemaphores[i] = createSemaphore();
    }

    private long createSemaphore() {
        try (MemoryStack stack = stackPush()) {
            LongBuffer semaphore = stack.mallocLong(1);
            VulkanException.check(vkCreateSemaphore(ctx.device, VkSemaphoreCreateInfo.calloc(stack).sType$Default(), null, semaphore), "vkCreateSemaphore");
            return semaphore.get(0);
        }
    }

    public void setVsync(boolean vsync) {
        if (this.vsync != vsync) {
            this.vsync = vsync;
            stale = true;
        }
    }

    /** Call when the framebuffer size of the window changed. */
    public void invalidate() {
        stale = true;
    }

    /**
     * Records a copy of {@code source} to the next swapchain image. Does nothing
     * while the window has no visible area.
     *
     * @param flip true when row 0 of the source is the bottom of the picture
     */
    public void blit(VulkanImage source, int sourceWidth, int sourceHeight, boolean flip) {
        if (acquired < 0 && !acquire(sourceWidth, sourceHeight)) return;
        // Only the copy needs the image of the window, the frame itself does not have to wait for it.
        commands.split();
        VkCommandBuffer cmd = commands.cmd();
        source.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_PIPELINE_STAGE_2_BLIT_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
        barrier(cmd, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0, VK_ACCESS_2_TRANSFER_WRITE_BIT);
        try (MemoryStack stack = stackPush()) {
            VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
            region.srcSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
            region.srcOffsets(0).set(0, flip ? sourceHeight : 0, 0);
            region.srcOffsets(1).set(sourceWidth, flip ? 0 : sourceHeight, 1);
            region.dstSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
            region.dstOffsets(1).set(width, height, 1);
            boolean sameSize = sourceWidth == width && sourceHeight == height;
            vkCmdBlitImage(cmd, source.handle, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, images[acquired],
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region, sameSize ? VK_FILTER_NEAREST : VK_FILTER_LINEAR);
        }
        barrier(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_ACCESS_2_TRANSFER_WRITE_BIT, 0);
    }

    private void barrier(VkCommandBuffer cmd, int from, int to, long srcAccess, long dstAccess) {
        try (MemoryStack stack = stackPush()) {
            VkImageMemoryBarrier2.Buffer barrier = VkImageMemoryBarrier2.calloc(1, stack).sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT).srcAccessMask(srcAccess)
                    .dstStageMask(VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT).dstAccessMask(dstAccess)
                    .oldLayout(from).newLayout(to)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(images[acquired]);
            barrier.subresourceRange().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1);
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barrier));
        }
    }

    /** Submits the frame and presents it if an image was acquired. Returns the submitted serial. */
    public long submitAndPresent() {
        if (acquired < 0) return commands.submit();
        long signal = presentSemaphores[acquired];
        long serial = commands.submit(acquiredSemaphore, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, signal);
        if (presenter == null) finish(present(signal, acquired));
        else presenter.start(signal, acquired);
        acquired = -1;
        return serial;
    }

    /** Hands the image to the window system, which can take a third of a frame. */
    private int present(long signal, int image) {
        try (MemoryStack stack = stackPush()) {
            VkPresentInfoKHR info = VkPresentInfoKHR.calloc(stack).sType$Default()
                    .pWaitSemaphores(stack.longs(signal))
                    .swapchainCount(1).pSwapchains(stack.longs(handle)).pImageIndices(stack.ints(image));
            synchronized (ctx.queueLock) {
                return vkQueuePresentKHR(ctx.queue, info);
            }
        }
    }

    private void finish(int result) {
        if (result == VK_ERROR_OUT_OF_DATE_KHR || result == VK_SUBOPTIMAL_KHR) stale = true;
        else VulkanException.check(result, "vkQueuePresentKHR");
    }

    /** Waits until the last image was handed over. Needed before anything else is done with the swapchain. */
    public void await() {
        if (presenter != null) finish(presenter.await());
    }

    /** Presents on a thread of its own, one image at a time, so that the next frame can already be prepared. */
    private final class Presenter implements Runnable {
        private static final int SPINS = 2000;

        private final Thread thread = new Thread(this, "Pyroclast present");
        /** Set by the render thread, cleared by this thread. It also publishes the other fields. */
        private volatile boolean busy;
        private volatile boolean stopped;
        private volatile Thread waiting;
        private long signal;
        private int image;
        private int result = VK_SUCCESS;

        Presenter() {
            thread.setDaemon(true);
            thread.setPriority(Thread.MAX_PRIORITY);
            thread.start();
        }

        void start(long signal, int image) {
            finish(await());
            this.signal = signal;
            this.image = image;
            busy = true;
            LockSupport.unpark(thread);
        }

        /** Returns the result of the last present, once. */
        int await() {
            if (busy) {
                for (int i = 0; busy && i < SPINS; i++) Thread.onSpinWait();
                waiting = Thread.currentThread();
                while (busy) LockSupport.park(this);
                waiting = null;
            }
            int last = result;
            result = VK_SUCCESS;
            return last;
        }

        void stop() {
            stopped = true;
            LockSupport.unpark(thread);
        }

        @Override
        public void run() {
            while (!stopped) {
                if (!busy) {
                    LockSupport.park(this);
                    continue;
                }
                int value = VK_ERROR_UNKNOWN;
                try {
                    value = present(signal, image);
                } finally {
                    result = value;
                    busy = false;
                    LockSupport.unpark(waiting);
                }
            }
        }
    }

    private boolean acquire(int wantedWidth, int wantedHeight) {
        await();
        try (MemoryStack stack = stackPush()) {
            IntBuffer index = stack.mallocInt(1);
            for (int attempt = 0; attempt < 3; attempt++) {
                if ((stale || handle == NULL) && !recreate(wantedWidth, wantedHeight)) return false;
                long semaphore = acquireSemaphores[acquireIndex];
                int result = vkAcquireNextImageKHR(ctx.device, handle, -1L, semaphore, NULL, index);
                if (result == VK_ERROR_OUT_OF_DATE_KHR) {
                    stale = true;
                    continue;
                }
                VulkanException.check(result, "vkAcquireNextImageKHR");
                if (result == VK_SUBOPTIMAL_KHR) stale = true;
                acquireIndex = (acquireIndex + 1) % ACQUIRE_SEMAPHORES;
                acquired = index.get(0);
                acquiredSemaphore = semaphore;
                return true;
            }
            return false;
        }
    }

    private boolean recreate(int wantedWidth, int wantedHeight) {
        try (MemoryStack stack = stackPush()) {
            VkSurfaceCapabilitiesKHR caps = VkSurfaceCapabilitiesKHR.malloc(stack);
            VulkanException.check(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(ctx.physicalDevice, ctx.surface, caps), "vkGetPhysicalDeviceSurfaceCapabilitiesKHR");
            int w = caps.currentExtent().width();
            int h = caps.currentExtent().height();
            if (w == -1) {
                w = Math.max(caps.minImageExtent().width(), Math.min(caps.maxImageExtent().width(), wantedWidth));
                h = Math.max(caps.minImageExtent().height(), Math.min(caps.maxImageExtent().height(), wantedHeight));
            }
            if (w == 0 || h == 0) return false;

            int imageCount = Math.max(3, caps.minImageCount());
            if (caps.maxImageCount() > 0) imageCount = Math.min(imageCount, caps.maxImageCount());
            VkSurfaceFormatKHR.Buffer formats = formats(stack);
            VkSurfaceFormatKHR format = formats.get(0);
            for (VkSurfaceFormatKHR f : formats) {
                if (f.colorSpace() == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR
                        && (f.format() == VK_FORMAT_B8G8R8A8_UNORM || f.format() == VK_FORMAT_R8G8B8A8_UNORM)) {
                    format = f;
                    break;
                }
            }

            ctx.waitIdle();
            long old = handle;
            VkSwapchainCreateInfoKHR info = VkSwapchainCreateInfoKHR.calloc(stack).sType$Default()
                    .surface(ctx.surface)
                    .minImageCount(imageCount)
                    .imageFormat(format.format())
                    .imageColorSpace(format.colorSpace())
                    .imageArrayLayers(1)
                    .imageUsage(VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                    .imageSharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .preTransform(caps.currentTransform())
                    .compositeAlpha(VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR)
                    .presentMode(presentMode(stack))
                    .clipped(true)
                    .oldSwapchain(old);
            info.imageExtent().set(w, h);
            LongBuffer result = stack.mallocLong(1);
            VulkanException.check(vkCreateSwapchainKHR(ctx.device, info, null, result), "vkCreateSwapchainKHR");
            destroySwapchain();
            handle = result.get(0);
            width = w;
            height = h;

            IntBuffer count = stack.mallocInt(1);
            vkGetSwapchainImagesKHR(ctx.device, handle, count, null);
            LongBuffer handles = stack.mallocLong(count.get(0));
            vkGetSwapchainImagesKHR(ctx.device, handle, count, handles);
            images = new long[count.get(0)];
            handles.get(images);
            presentSemaphores = new long[images.length];
            for (int i = 0; i < images.length; i++) presentSemaphores[i] = createSemaphore();
            stale = false;
            return true;
        }
    }

    private VkSurfaceFormatKHR.Buffer formats(MemoryStack stack) {
        IntBuffer count = stack.mallocInt(1);
        vkGetPhysicalDeviceSurfaceFormatsKHR(ctx.physicalDevice, ctx.surface, count, null);
        VkSurfaceFormatKHR.Buffer formats = VkSurfaceFormatKHR.malloc(count.get(0), stack);
        vkGetPhysicalDeviceSurfaceFormatsKHR(ctx.physicalDevice, ctx.surface, count, formats);
        return formats;
    }

    private int presentMode(MemoryStack stack) {
        if (vsync) return VK_PRESENT_MODE_FIFO_KHR;
        IntBuffer count = stack.mallocInt(1);
        vkGetPhysicalDeviceSurfacePresentModesKHR(ctx.physicalDevice, ctx.surface, count, null);
        IntBuffer modes = stack.mallocInt(count.get(0));
        vkGetPhysicalDeviceSurfacePresentModesKHR(ctx.physicalDevice, ctx.surface, count, modes);
        int best = VK_PRESENT_MODE_FIFO_KHR;
        for (int i = 0; i < modes.capacity(); i++) {
            if (modes.get(i) == VK_PRESENT_MODE_IMMEDIATE_KHR) return VK_PRESENT_MODE_IMMEDIATE_KHR;
            if (modes.get(i) == VK_PRESENT_MODE_MAILBOX_KHR) best = VK_PRESENT_MODE_MAILBOX_KHR;
        }
        return best;
    }

    private void destroySwapchain() {
        for (long semaphore : presentSemaphores) vkDestroySemaphore(ctx.device, semaphore, null);
        if (handle != NULL) vkDestroySwapchainKHR(ctx.device, handle, null);
        handle = NULL;
    }

    @Override
    public void close() {
        if (presenter != null) {
            presenter.await();
            presenter.stop();
        }
        ctx.waitIdle();
        destroySwapchain();
        for (long semaphore : acquireSemaphores) vkDestroySemaphore(ctx.device, semaphore, null);
    }
}
