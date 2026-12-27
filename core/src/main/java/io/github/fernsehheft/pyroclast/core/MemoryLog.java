package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.vulkan.VK10.*;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.LongSupplier;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaBudget;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Writes one line per minute about who has how much memory. The game takes a lot
 * of it outside of Java's limit, and afterwards nobody can tell for what.
 */
public final class MemoryLog {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
    private static final long INTERVAL = 60_000_000_000L;
    private static final Map<String, LongSupplier> PARTS = new ConcurrentSkipListMap<>();

    private static long next = System.nanoTime() + INTERVAL;
    private static boolean broken;
    private static VulkanContext context;
    private static LongSupplier uploads;
    private static long cardLimit;

    private MemoryLog() {}

    /** Adds a part of our own memory outside of Java, in bytes. Asked on the render thread. */
    public static void add(String name, LongSupplier bytes) {
        PARTS.put(name, bytes);
    }

    /** Called for every submission. */
    static void tick(VulkanContext ctx, LongSupplier uploads) {
        context = ctx;
        MemoryLog.uploads = uploads;
        long now = System.nanoTime();
        if (now - next < 0 || broken) return;
        next = now + INTERVAL;
        try {
            StringBuilder out = new StringBuilder("Memory in MB:");
            values().forEach((name, bytes) -> out.append(String.format(Locale.ROOT, " %s %d,", name, bytes >> 20)));
            out.setLength(out.length() - 1);
            LOGGER.info(out.toString());
        } catch (RuntimeException | LinkageError e) {
            // Some Java versions come without the parts that know about memory.
            broken = true;
            LOGGER.warn("Can not tell how much memory is in use", e);
        }
    }

    /** How much the graphics card has for the game, in bytes. Known after {@link #values}. */
    public static long cardLimit() {
        return cardLimit;
    }

    /** Who has how much memory right now, in bytes. Only for the render thread. */
    public static Map<String, Long> values() {
        Map<String, Long> out = new LinkedHashMap<>();
        VulkanContext ctx = context;
        if (ctx == null) return out;
        // On Windows this is the private memory of the process, elsewhere its address space.
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean system) {
            out.put("process", system.getCommittedVirtualMemorySize());
        }
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        out.put("heap used", heap.getUsed());
        out.put("heap reserved", heap.getCommitted());
        out.put("Java besides heap", ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage().getCommitted());
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if (pool.getName().equals("direct")) out.put("direct buffers", pool.getMemoryUsed());
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VmaBudget.Buffer budgets = VmaBudget.calloc(VK_MAX_MEMORY_HEAPS, stack);
            Vma.vmaGetHeapBudgets(ctx.allocator, budgets);
            VkPhysicalDeviceMemoryProperties memory = VkPhysicalDeviceMemoryProperties.calloc(stack);
            vkGetPhysicalDeviceMemoryProperties(ctx.physicalDevice, memory);
            long card = 0;
            long system = 0;
            long limit = 0;
            for (int i = 0; i < memory.memoryHeapCount(); i++) {
                // Without the budget extension this is what the allocator has reserved.
                long bytes = budgets.get(i).usage();
                if ((memory.memoryHeaps(i).flags() & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0) {
                    card += bytes;
                    limit += budgets.get(i).budget();
                } else {
                    system += bytes;
                }
            }
            cardLimit = limit;
            out.put("Vulkan on the graphics card", card);
            out.put("Vulkan in main memory", system);
        }
        out.put("uploads", uploads.getAsLong());
        PARTS.forEach((name, bytes) -> out.put(name, bytes.getAsLong()));
        return out;
    }
}
