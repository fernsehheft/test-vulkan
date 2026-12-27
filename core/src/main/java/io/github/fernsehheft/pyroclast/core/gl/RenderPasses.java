package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.vulkan.VK13.*;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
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
		for (int i = 0; i < fb.outputs; i++) prepare(fb, fb.outputTexture(i));
		prepare(fb, fb.depth);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkRenderingInfo info = VkRenderingInfo.calloc(stack).sType$Default().layerCount(1);
			info.renderArea().extent().set(fb.width(), fb.height());
			if (fb.color != null || fb.outputs > 1) {
				VkRenderingAttachmentInfo.Buffer attachments = VkRenderingAttachmentInfo.calloc(fb.outputs, stack);
				for (int i = 0; i < fb.outputs; i++) {
					VkRenderingAttachmentInfo attachment = attachments.get(i).sType$Default();
					GlFramebuffer.Attachment output = fb.output(i);
					if (output == null) continue; // No image view: writes are discarded.
					attachment.imageView(output.texture().attachmentView(output.level(), output.layer())).imageLayout(output.texture().image.layout())
						.loadOp(i == 0 && fb.clearColor ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE);
					for (int c = 0; c < 4; c++) attachment.clearValue().color().float32(c, fb.colorValue[c]);
				}
				info.pColorAttachments(attachments);
			}
			if (fb.depth != null) {
				long view = fb.depth.attachmentView(fb.depthLevel(), fb.depthLayer());
				VkRenderingAttachmentInfo attachment = VkRenderingAttachmentInfo.calloc(stack).sType$Default()
					.imageView(view).imageLayout(fb.depth.image.layout())
					.loadOp(fb.clearDepth ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE);
				attachment.clearValue().depthStencil().depth(fb.depthValue);
				info.pDepthAttachment(attachment);
				if (fb.depth.hasStencil()) {
					info.pStencilAttachment(VkRenderingAttachmentInfo.calloc(stack).sType$Default()
						.imageView(view).imageLayout(fb.depth.image.layout())
						.loadOp(VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE));
				}
			}
			vkCmdBeginRendering(Gpu.mainCmd(), info);
		}
		fb.dropClear();
		active = fb;
	}

	private static void prepare(GlFramebuffer fb, GlTexture texture) {
		if (texture == null) return;
		if (texture.pendingClear != null && texture.pendingClear != fb) texture.pendingClear.flushClear();
		texture.useAsAttachment();
	}

	/** Starts a render pass without attachments, for draws that only write to buffers. The caller ends it. */
	static void beginEmpty(VkCommandBuffer cmd) {
		end();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkRenderingInfo info = VkRenderingInfo.calloc(stack).sType$Default().layerCount(1);
			info.renderArea().extent().set(1, 1);
			vkCmdBeginRendering(cmd, info);
		}
	}

	static void end() {
		GlPackSession.endScope();
		leave();
	}

	/** Ends rendering to a framebuffer, but not that of a shader pack. */
	static void leave() {
		if (active == null) return;
		vkCmdEndRendering(Gpu.mainCmd());
		active = null;
	}
}
