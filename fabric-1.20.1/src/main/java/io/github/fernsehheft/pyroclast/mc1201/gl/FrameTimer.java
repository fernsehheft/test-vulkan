package io.github.fernsehheft.pyroclast.mc1201.gl;

import static org.lwjgl.vulkan.VK13.*;

import java.nio.LongBuffer;
import java.util.Locale;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;

/**
 * Logs where frame time goes, with {@code -Dpyroclast.timing=true}: recording
 * on the CPU, acquiring an image, submitting and presenting, waiting for the
 * GPU, and the time the GPU itself was busy.
 */
final class FrameTimer {
	static final boolean ENABLED = Boolean.getBoolean("pyroclast.timing");
	private static final int SLOTS = 4;
	private static final String[] NAMES = {"record", "acquire", "present", "wait", "gpu"};

	private static final double[] sums = new double[NAMES.length];
	private static final double[] worst = new double[NAMES.length];
	private static long pool;
	private static long frames;
	private static long last;
	private static long reported;
	private static int frameCount;
	private static final long[] marks = new long[4];

	private FrameTimer() {}

	/** Called at the start of a frame's commands. */
	static void begin() {
		if (!ENABLED) return;
		if (pool == 0) {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				LongBuffer handle = stack.mallocLong(1);
				vkCreateQueryPool(Gpu.device(), VkQueryPoolCreateInfo.calloc(stack).sType$Default()
					.queryType(VK_QUERY_TYPE_TIMESTAMP).queryCount(SLOTS * 2), null, handle);
				pool = handle.get(0);
			}
		}
		int slot = (int) (frames % SLOTS) * 2;
		if (frames >= SLOTS) {
			// Only two frames are in flight, so this slot has long been written.
			try (MemoryStack stack = MemoryStack.stackPush()) {
				LongBuffer times = stack.mallocLong(2);
				if (vkGetQueryPoolResults(Gpu.device(), pool, slot, 2, times, 8, VK_QUERY_RESULT_64_BIT) == VK_SUCCESS) {
					add(4, times.get(1) - times.get(0));
				}
			}
		}
		vkCmdResetQueryPool(Gpu.mainCmd(), pool, slot, 2);
		vkCmdWriteTimestamp2(Gpu.mainCmd(), VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, pool, slot);
	}

	static void mark(int index) {
		if (!ENABLED) return;
		marks[index] = System.nanoTime();
		if (index == 1 && pool != 0) {
			vkCmdWriteTimestamp2(Gpu.mainCmd(), VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, pool, (int) (frames % SLOTS) * 2 + 1);
		}
	}

	static void end() {
		if (!ENABLED) return;
		long now = System.nanoTime();
		if (last != 0) add(0, marks[0] - last);
		for (int i = 0; i < 2; i++) add(i + 1, marks[i + 1] - marks[i]);
		add(3, now - marks[2]);
		last = now;
		if (pool != 0) frames++;
		frameCount++;
		if (now - reported > 1_000_000_000L) {
			StringBuilder line = new StringBuilder("frame ms (average/worst):");
			for (int i = 0; i < NAMES.length; i++) {
				line.append(String.format(Locale.ROOT, " %s %.2f/%.2f", NAMES[i], sums[i] / frameCount, worst[i]));
				sums[i] = worst[i] = 0;
			}
			VkGl.LOGGER.info(line.append(" frames ").append(frameCount).toString());
			frameCount = 0;
			reported = now;
		}
	}

	private static void add(int index, long nanos) {
		sums[index] += nanos / 1e6;
		worst[index] = Math.max(worst[index], nanos / 1e6);
	}
}
