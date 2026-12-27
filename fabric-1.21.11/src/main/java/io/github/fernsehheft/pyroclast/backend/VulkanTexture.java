package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.VK10.*;

import com.mojang.blaze3d.opengl.DirectStateAccess;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import io.github.fernsehheft.pyroclast.core.VulkanImage;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL30C;

final class VulkanTexture extends GlTexture {
    final VulkanImage image;
    private final VulkanDevice device;
    private final long[] attachmentViews;
    private int openViews;
    private boolean released;
    /** Serial of the last submission that uses this texture in the main command buffer. */
    long usedSerial;
    /** Whether the texture is queued to return to the shader-readable layout. */
    boolean unsettled;
    /** Name for the OpenGL calls of other mods, or 0 if none has asked for it. */
    private int openGlName;
    private long wholeView;
    private @Nullable Map<Framebuffer, Integer> framebuffers;

    private record Framebuffer(int depthName, int mip) {}

    VulkanTexture(VulkanDevice device, int usage, String label, TextureFormat format, int width, int height, int layers, int mips) {
        super(usage, label, format, width, height, layers, mips, 0);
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

    /** A view of everything, for OpenGL calls of mods, which do not know views. */
    long wholeView() {
        if (wholeView == NULL) wholeView = image.createView(isCube() ? VK_IMAGE_VIEW_TYPE_CUBE : VK_IMAGE_VIEW_TYPE_2D, 0, image.mipLevels);
        return wholeView;
    }

    @Override
    public int glId() {
        if (openGlName == 0 && !released) openGlName = OpenGlBridge.adopt(this);
        return openGlName;
    }

    @Override
    public int getFbo(DirectStateAccess access, @Nullable GpuTexture depth) {
        return framebuffer(depth, 0);
    }

    int framebuffer(@Nullable GpuTexture depth, int mip) {
        if (framebuffers == null) framebuffers = new HashMap<>();
        int depthName = depth == null ? 0 : ((VulkanTexture) depth).glId();
        return framebuffers.computeIfAbsent(new Framebuffer(depthName, mip), key -> {
            int previous = GlStateManager.getFrameBuffer(GL30C.GL_DRAW_FRAMEBUFFER);
            int name = GlStateManager.glGenFramebuffers();
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, name);
            GlStateManager._glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL30C.GL_TEXTURE_2D, glId(), key.mip);
            GlStateManager._glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL30C.GL_TEXTURE_2D, key.depthName, 0);
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, previous);
            return name;
        });
    }

    @Override
    public void addViews() {
        openViews++;
    }

    @Override
    public void removeViews() {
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
        if (framebuffers != null) framebuffers.values().forEach(GlStateManager::_glDeleteFramebuffers);
        if (openGlName != 0) OpenGlBridge.release(this, openGlName);
        device.commands.defer(() -> {
            for (long view : attachmentViews) {
                if (view != NULL) vkDestroyImageView(device.context.device, view, null);
            }
            if (wholeView != NULL) vkDestroyImageView(device.context.device, wholeView, null);
            image.destroy();
        });
    }

    @Override
    public boolean isClosed() {
        return closed;
    }
}
