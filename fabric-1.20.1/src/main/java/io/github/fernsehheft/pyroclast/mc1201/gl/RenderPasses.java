package io.github.fernsehheft.pyroclast.mc1201.gl;

import static org.lwjgl.vulkan.VK13.*;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkRenderingAttachmentInfo;
import org.lwjgl.vulkan.VkRenderingInfo;

/** Opens and closes dynamic rendering on the main command buffer, as lazily as possible. */
final class RenderPasses {
	/** Framebuffer being rendered to, or null outside a render pass. */
	private static GlFramebuffer active;

	private RenderPasses() {}

	static boolean isActive(GlFramebuffer framebuffer) {
		return active == framebuffer && active != null;
	}

	static void begin(GlFramebuffer fb) {
		if (active == fb) return;
		end();
		GlTexture color = fb.color;
		GlTexture depth = fb.depth;
		if (color != null) {
			if (color.pendingClear != null && color.pendingClear != fb) color.pendingClear.flushClear();
			color.useAsAttachment();
		}
		if (depth != null) {
			if (depth.pendingClear != null && depth.pendingClear != fb) depth.pendingClear.flushClear();
			depth.useAsAttachment();
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkRenderingInfo info = VkRenderingInfo.calloc(stack).sType$Default().layerCount(1);
			info.renderArea().extent().set(fb.width(), fb.height());
			if (color != null) {
				VkRenderingAttachmentInfo.Buffer attachment = VkRenderingAttachmentInfo.calloc(1, stack).sType$Default()
					.imageView(color.attachmentView).imageLayout(color.image.layout())
					.loadOp(fb.clearColor ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE);
				for (int i = 0; i < 4; i++) attachment.clearValue().color().float32(i, fb.colorValue[i]);
				info.pColorAttachments(attachment);
			}
			if (depth != null) {
				VkRenderingAttachmentInfo attachment = VkRenderingAttachmentInfo.calloc(stack).sType$Default()
					.imageView(depth.attachmentView).imageLayout(depth.image.layout())
					.loadOp(fb.clearDepth ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE);
				attachment.clearValue().depthStencil().depth(fb.depthValue);
				info.pDepthAttachment(attachment);
			}
			vkCmdBeginRendering(Gpu.mainCmd(), info);
		}
		fb.dropClear();
		active = fb;
	}

	static void end() {
		if (active == null) return;
		vkCmdEndRendering(Gpu.mainCmd());
		active = null;
	}
}
