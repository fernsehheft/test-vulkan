package io.github.fernsehheft.pyroclast.testmod.mixin;

import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.platform.NativeImage;
import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.Swapchain;
import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.core.VulkanContext;
import io.github.fernsehheft.pyroclast.core.VulkanImage;
import io.github.fernsehheft.pyroclast.testmod.TestDriver;
import java.io.IOException;
import java.nio.file.Path;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets the test read back what is presented. */
@Mixin(value = Swapchain.class, remap = false)
abstract class SwapchainMixin {
	private static final int PRESENT = KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;

	@Shadow @Final private VulkanContext ctx;
	@Shadow @Final private Commands commands;
	@Shadow private long[] images;
	@Shadow private int acquired;
	@Shadow private int width;
	@Shadow private int height;

	@ModifyArg(method = "recreate", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;imageUsage(I)Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;"))
	private int testmod$readable(int usage) {
		return usage | VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
	}

	@Inject(method = "blit", at = @At("TAIL"))
	private void testmod$readBack(VulkanImage source, int sourceWidth, int sourceHeight, boolean flip, CallbackInfo ci) {
		Path path = TestDriver.presented;
		if (path == null || acquired < 0) return;
		TestDriver.presented = null;
		int w = width;
		int h = height;
		VulkanBuffer target = new VulkanBuffer(ctx, 4L * w * h, VK_BUFFER_USAGE_TRANSFER_DST_BIT, VulkanBuffer.Memory.UPLOAD);
		transition(PRESENT, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
			region.imageSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
			region.imageExtent().set(w, h, 1);
			vkCmdCopyImageToBuffer(commands.cmd(), images[acquired], VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, target.handle, region);
		}
		transition(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, PRESENT);
		commands.defer(() -> {
			try (NativeImage image = new NativeImage(w, h, false)) {
				for (int y = 0; y < h; y++) {
					for (int x = 0; x < w; x++) {
						int bgra = MemoryUtil.memGetInt(target.mapped + 4L * (y * w + x));
						image.setPixelRGBA(x, y, 0xFF000000 | (bgra & 0xFF) << 16 | bgra & 0xFF00 | bgra >> 16 & 0xFF);
					}
				}
				image.writeToFile(path);
			} catch (IOException e) {
				throw new IllegalStateException(e);
			}
			target.destroy();
		});
	}

	private void transition(int from, int to) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkImageMemoryBarrier2.Buffer barrier = VkImageMemoryBarrier2.calloc(1, stack).sType$Default()
				.srcStageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT).srcAccessMask(VK_ACCESS_2_MEMORY_WRITE_BIT)
				.dstStageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT).dstAccessMask(VK_ACCESS_2_MEMORY_READ_BIT)
				.oldLayout(from).newLayout(to)
				.srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
				.image(images[acquired]);
			barrier.subresourceRange().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1);
			vkCmdPipelineBarrier2(commands.cmd(), VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barrier));
		}
	}
}
