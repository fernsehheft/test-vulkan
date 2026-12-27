package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.vulkan.VK10.*;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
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

    private MemoryLog() {}

    /** Adds a part of our own memory outside of Java, in bytes. Asked on the render thread. */
    public static void add(String name, LongSupplier bytes) {
        PARTS.put(name, bytes);
    }

    /** Called for every submission. */
    static void tick(VulkanContext ctx, LongSupplier uploads) {
        long now = System.nanoTime();
        if (now - next < 0 || broken) return;
        next = now + INTERVAL;
        try {
            LOGGER.info(line(ctx, uploads.getAsLong()));
        } catch (RuntimeException | LinkageError e) {
            // Some Java versions come without the parts that know about memory.
            broken = true;
            LOGGER.warn("Can not tell how much memory is in use", e);
        }
    }

    private static String line(VulkanContext ctx, long uploads) {
        StringBuilder out = new StringBuilder("Memory in MB:");
        // On Windows this is the private memory of the process, elsewhere its address space.
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean system) {
            part(out, "process", system.getCommittedVirtualMemorySize());
        }
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        part(out, "heap used", heap.getUsed());
        part(out, "heap reserved", heap.getCommitted());
        part(out, "Java besides heap", ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage().getCommitted());
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if (pool.getName().equals("direct")) part(out, "direct buffers", pool.getMemoryUsed());
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VmaBudget.Buffer budgets = VmaBudget.calloc(VK_MAX_MEMORY_HEAPS, stack);
            Vma.vmaGetHeapBudgets(ctx.allocator, budgets);
            VkPhysicalDeviceMemoryProperties memory = VkPhysicalDeviceMemoryProperties.calloc(stack);
            vkGetPhysicalDeviceMemoryProperties(ctx.physicalDevice, memory);
            long card = 0;
            long system = 0;
            for (int i = 0; i < memory.memoryHeapCount(); i++) {
                // Without the budget extension this is what the allocator has reserved.
                long bytes = budgets.get(i).usage();
                if ((memory.memoryHeaps(i).flags() & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0) card += bytes;
                else system += bytes;
            }
            part(out, "Vulkan on the graphics card", card);
            part(out, "Vulkan in main memory", system);
        }
        part(out, "of that uploads", uploads);
        PARTS.forEach((name, bytes) -> part(out, name, bytes.getAsLong()));
        out.setLength(out.length() - 1);
        return out.toString();
    }

    private static void part(StringBuilder out, String name, long bytes) {
        out.append(String.format(Locale.ROOT, " %s %d,", name, bytes >> 20));
    }
}
