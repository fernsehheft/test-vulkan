package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.VK10.*;

import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import io.github.fernsehheft.pyroclast.core.VulkanImage;

final class VulkanTexture extends GpuTexture {
    final VulkanImage image;
    private final VulkanDevice device;
    private final long[] attachmentViews;
    private boolean closed;
    private int openViews;
    private boolean released;
    /** Serial of the last submission that uses this texture in the main command buffer. */
    long usedSerial;
    /** Whether the texture is queued to return to the shader-readable layout. */
    boolean unsettled;

    VulkanTexture(VulkanDevice device, int usage, String label, TextureFormat format, int width, int height, int layers, int mips) {
        super(usage, label, format, width, height, layers, mips);
        this.device = device;
        this.image = new VulkanImage(device.context, VulkanConst.format(format), width, height, layers,
                // The game asks for more levels than small sprites can have, and never fills the extra ones.
                Math.min(mips, VulkanImage.maxMipLevels(width, height)),
                VulkanConst.imageUsage(usage, format), isCube());
        this.attachmentViews = new long[mips];
    }

    boolean isCube() {
        return (usage() & USAGE_CUBEMAP_COMPATIBLE) != 0;
    }

    /** A view of a single mip level for rendering into it. */
    long attachmentView(int mip) {
        if (attachmentViews[mip] == NULL) attachmentViews[mip] = image.createView(VK_IMAGE_VIEW_TYPE_2D, mip, 1);
        return attachmentViews[mip];
    }

    void addView() {
        openViews++;
    }

    void removeView() {
        openViews--;
        releaseIfUnused();
    }

    @Override
    public void close() {
        closed = true;
        releaseIfUnused();
    }

    /** The game may close a texture before the views of it; the image lives until both are gone. */
    private void releaseIfUnused() {
        if (!closed || openViews > 0 || released) return;
        released = true;
        device.encoder.forget(this);
        device.commands.defer(() -> {
            for (long view : attachmentViews) {
                if (view != NULL) vkDestroyImageView(device.context.device, view, null);
            }
            image.destroy();
        });
    }

    @Override
    public boolean isClosed() {
        return closed;
    }
}
