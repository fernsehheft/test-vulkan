package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK13.*;

import java.nio.LongBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs every few seconds which parts of a frame keep the GPU busy, with {@code -Dpyroclast.gpuTimes=true}.
 *
 * <p>Each part waits for the one before to finish, so the sum is somewhat longer than a normal frame.
 */
public final class GpuTimes {
    public static final boolean ENABLED = Boolean.getBoolean("pyroclast.gpuTimes");
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
    private static final int QUERIES = 4096;
    private static final long REPORT_NANOS = 5_000_000_000L;

    private record Part(String name, int first, long serial) {}

    private final VulkanContext ctx;
    private final Commands commands;
    private final long pool;
    private final ArrayDeque<Part> pending = new ArrayDeque<>();
    private final Map<String, Long> sums = new HashMap<>();
    private int next;
    private Part open;
    private int frames;
    private long reported = System.nanoTime();

    public GpuTimes(VulkanContext ctx, Commands commands) {
        this.ctx = ctx;
        this.commands = commands;
        try (MemoryStack stack = stackPush()) {
            LongBuffer handle = stack.mallocLong(1);
            VulkanException.check(vkCreateQueryPool(ctx.device, VkQueryPoolCreateInfo.calloc(stack).sType$Default()
                    .queryType(VK_QUERY_TYPE_TIMESTAMP).queryCount(QUERIES), null, handle), "vkCreateQueryPool");
            pool = handle.get(0);
        }
    }

    /** Starts a part, outside of rendering. It lasts until {@link #end}. */
    public void begin(String name) {
        end();
        if (pending.size() >= QUERIES / 2 - 1) return;
        open = new Part(name, next, commands.currentSerial());
        next = (next + 2) % QUERIES;
        vkCmdResetQueryPool(commands.cmd(), pool, open.first, 2);
        vkCmdWriteTimestamp2(commands.cmd(), VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, pool, open.first);
    }

    /** Ends the open part, if any, outside of rendering and in the same submission. */
    public void end() {
        if (open == null) return;
        if (open.serial == commands.currentSerial()) {
            vkCmdWriteTimestamp2(commands.cmd(), VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, pool, open.first + 1);
            pending.add(open);
        }
        open = null;
    }

    public void endFrame() {
        frames++;
        try (MemoryStack stack = stackPush()) {
            LongBuffer values = stack.mallocLong(2);
            while (!pending.isEmpty() && commands.isComplete(pending.peek().serial)) {
                Part part = pending.poll();
                if (vkGetQueryPoolResults(ctx.device, pool, part.first, 2, values, 8, VK_QUERY_RESULT_64_BIT) == VK_SUCCESS) {
                    sums.merge(part.name, values.get(1) - values.get(0), Long::sum);
                }
            }
        }
        long now = System.nanoTime();
        if (now - reported < REPORT_NANOS) return;
        List<Map.Entry<String, Long>> parts = new ArrayList<>(sums.entrySet());
        parts.sort(Map.Entry.comparingByValue(Comparator.reverseOrder()));
        double scale = ctx.timestampPeriod / 1e6 / frames;
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Long> part : parts.subList(0, Math.min(14, parts.size()))) {
            text.append(String.format(Locale.ROOT, ", %s %.3f", part.getKey(), part.getValue() * scale));
        }
        LOGGER.info("GPU ms per frame: {} in {} frames{}", String.format(Locale.ROOT, "%.3f", sums.values().stream().mapToLong(v -> v).sum() * scale), frames, text);
        sums.clear();
        frames = 0;
        reported = now;
    }
}
