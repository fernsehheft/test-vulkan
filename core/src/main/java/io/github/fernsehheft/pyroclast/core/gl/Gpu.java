package io.github.fernsehheft.pyroclast.core.gl;

import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.PipelineCache;
import io.github.fernsehheft.pyroclast.core.ShaderCompiler;
import io.github.fernsehheft.pyroclast.core.Swapchain;
import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.core.VulkanContext;
import java.nio.file.Path;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;

/** The Vulkan core objects of the running game. Used from the render thread only. */
public final class Gpu {
	private static final int FRAMES_IN_FLIGHT = 2;
	private static final long SLAB_SIZE = 1L << 20;

	private static VulkanContext context;
	private static Commands commands;
	private static Swapchain swapchain;
	private static ShaderCompiler shaders;
	private static PipelineCache pipelineCache;

	private static final long[] frameSerials = new long[FRAMES_IN_FLIGHT];
	private static int frameIndex;

	private static Commands.Transient slab;
	private static long slabFrame = -1;
	private static long slabUsed;
	private static VulkanBuffer streamMemory;
	private static long streamBuffer;
	private static long streamOffset;

	/** Ends whatever the owner of the command buffer has open; see {@link VkGl#setExternalScope}. */
	private static Runnable externalScope;
	private static boolean entered;

	private Gpu() {}

	static void init(long window, Path cacheDirectory) {
		if (context != null) return;
		context = new VulkanContext(window, Boolean.getBoolean("pyroclast.debug"));
		commands = new Commands(context);
		swapchain = new Swapchain(context, commands);
		shaders = new ShaderCompiler(context, cacheDirectory.resolve("shaders"));
		pipelineCache = new PipelineCache(context, cacheDirectory.resolve("pipelines.bin"));
	}

	/** Uses objects that belong to someone else, who also presents the frames. */
	public static void attach(VulkanContext context, Commands commands, ShaderCompiler shaders, PipelineCache pipelineCache) {
		Gpu.context = context;
		Gpu.commands = commands;
		Gpu.shaders = shaders;
		Gpu.pipelineCache = pipelineCache;
	}

	static void setExternalScope(Runnable enter) {
		externalScope = enter;
	}

	static void suspend() {
		if (context == null) return;
		GlFramebuffer.flushAllClears();
		RenderPasses.end();
		Draws.forgetState();
		entered = false;
	}

	static void close() {
		if (context == null) return;
		RenderPasses.end();
		context.waitIdle();
		pipelineCache.close();
		shaders.close();
		swapchain.close();
		// The driver reclaims buffers, images and the device with the process, which
		// ends right after the window is closed.
		context = null;
	}

	public static VulkanContext context() {
		return context;
	}

	static VkDevice device() {
		return context.device;
	}

	static Commands commands() {
		return commands;
	}

	static ShaderCompiler shaders() {
		return shaders;
	}

	static long pipelineCache() {
		return pipelineCache.handle;
	}

	static Swapchain swapchain() {
		return swapchain;
	}

	/** Commands of the frame, in draw order. */
	static VkCommandBuffer mainCmd() {
		if (!entered) {
			entered = true;
			if (externalScope != null) externalScope.run();
		}
		return commands.cmd();
	}

	/** Commands that run before everything in {@link #mainCmd()}. */
	static VkCommandBuffer uploadCmd() {
		return commands.uploadCmd();
	}

	/** Identifies the command buffers being recorded; changes with every submission. */
	static long frame() {
		return commands.currentSerial();
	}

	static void defer(Runnable release) {
		commands.defer(release);
	}

	/**
	 * Reserves CPU-writable memory that lives until the GPU is done with this
	 * submission. Returns its address; {@link #streamBuffer()} and
	 * {@link #streamOffset()} describe it for the GPU.
	 */
	static long stream(long size, int alignment) {
		if (size > SLAB_SIZE / 4) {
			Commands.Transient own = commands.allocate(size, alignment);
			streamMemory = own.buffer();
			streamBuffer = streamMemory.handle;
			streamOffset = own.offset();
			return own.address();
		}
		long start = (slabUsed + alignment - 1) / alignment * alignment;
		if (slabFrame != frame() || start + size > SLAB_SIZE) {
			slab = commands.allocate(SLAB_SIZE, 256);
			slabFrame = frame();
			start = 0;
		}
		slabUsed = start + size;
		streamMemory = slab.buffer();
		streamBuffer = streamMemory.handle;
		streamOffset = slab.offset() + start;
		return slab.address() + start;
	}

	static VulkanBuffer streamMemory() {
		return streamMemory;
	}

	static long streamBuffer() {
		return streamBuffer;
	}

	static long streamOffset() {
		return streamOffset;
	}

	static void submitAndWait() {
		RenderPasses.end();
		Runnable restore = GlBuffer.saveStreamed();
		commands.await(commands.submit(), -1L);
		restore.run();
	}

	/** Shows {@code source} in the window and starts the next frame. */
	static void present(GlTexture source, int width, int height) {
		FrameTimer.mark(0);
		if (source != null && source.image != null) {
			if (source.pendingClear != null) source.pendingClear.flushClear();
			RenderPasses.end();
			source.usedInFrame = frame();
			swapchain.blit(source.image, width, height, true);
		}
		RenderPasses.end();
		FrameTimer.mark(1);
		frameSerials[frameIndex] = swapchain.submitAndPresent();
		FrameTimer.mark(2);
		frameIndex = (frameIndex + 1) % FRAMES_IN_FLIGHT;
		long oldest = frameSerials[frameIndex];
		if (oldest != 0) commands.await(oldest, -1L);
		FrameTimer.end();
		FrameTimer.begin();
	}
}
