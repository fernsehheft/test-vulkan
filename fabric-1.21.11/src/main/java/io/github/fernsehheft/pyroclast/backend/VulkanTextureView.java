package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.vulkan.VK10.*;

import com.mojang.blaze3d.textures.GpuTextureView;

final class VulkanTextureView extends GpuTextureView {
    final VulkanTexture texture;
    final long handle;
    private final VulkanDevice device;
    private boolean closed;

    VulkanTextureView(VulkanDevice device, VulkanTexture texture, int baseMip, int mips) {
        super(texture, baseMip, mips);
        this.device = device;
        this.texture = texture;
        this.handle = texture.image.createView(texture.isCube() ? VK_IMAGE_VIEW_TYPE_CUBE : VK_IMAGE_VIEW_TYPE_2D,
                Math.min(baseMip, texture.image.mipLevels - 1), Math.max(1, Math.min(mips, texture.image.mipLevels - baseMip)));
        texture.addView();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        device.commands.defer(() -> vkDestroyImageView(device.context.device, handle, null));
        texture.removeView();
    }

    @Override
    public boolean isClosed() {
        return closed;
    }
}
