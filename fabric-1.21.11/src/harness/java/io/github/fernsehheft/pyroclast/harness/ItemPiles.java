package io.github.fernsehheft.pyroclast.harness;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Thousands of dropped items, like below a farm: on one spot, and scattered over a field. Measures what they cost the processor. */
final class ItemPiles {
    private static final Logger LOGGER = LoggerFactory.getLogger("Harness");
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final Item[] KINDS = {Items.COBBLESTONE, Items.DIAMOND, Items.OAK_LOG, Items.IRON_INGOT, Items.CHEST, Items.WHEAT};
    private static final int SECONDS = Integer.getInteger("harness.pileseconds", 8);

    private static final int[] COUNTS = Arrays.stream(System.getProperty("harness.piles", "0,700,3000").split(",")).mapToInt(Integer::parseInt).toArray();

    static long tickNanos;
    static int ticks;
    static int frames;
    /** Also shows which method was called from there. */
    private static final boolean DETAIL = Boolean.getBoolean("harness.piledetail");
    private static long cpu, serverCpu, began;
    private static volatile Map<String, Integer> samples;

    private ItemPiles() {}

    static void script(Minecraft mc) {
        Harness.commands(mc, "gamemode spectator @a", "fill -20 149 -20 20 149 20 stone", "fill -20 150 -20 20 153 20 air", "fill -3 150 -3 3 152 3 glass outline",
            "fill -2 150 -2 2 152 2 air", "tp @a 0.5 153 -7.5 0 30", "kill @e[type=item]");
        Harness.settle(mc);
        for (int count : COUNTS) measure(mc, "pile_" + count, count, 2, 1);
        measure(mc, "heap_3000", 3000, 0.5, 1);
        measure(mc, "field_3000", 3000, 15, KINDS.length);
    }

    private static void measure(Minecraft mc, String name, int count, double reach, int kinds) {
        Harness.commands(mc, "kill @e[type=item]");
        if (reach > 2) Harness.commands(mc, "fill -3 150 -3 3 152 3 air");
        Harness.run(() -> mc.getSingleplayerServer().execute(() -> {
            ServerLevel level = mc.getSingleplayerServer().overworld();
            Random random = new Random(7);
            for (int i = 0; i < count; i++) {
                ItemStack stack = new ItemStack(KINDS[i % kinds], 64);
                ItemEntity item = new ItemEntity(level, 0.5 + (random.nextDouble() * 2 - 1) * reach, 150.2 + random.nextDouble(), 0.5 + (random.nextDouble() * 2 - 1) * reach, stack, 0, 0, 0);
                item.setNeverPickUp();
                level.addFreshEntity(item);
            }
        }));
        Harness.pause(100);
        Harness.shot(mc, name);
        Harness.run(() -> {
            tickNanos = ticks = frames = 0;
            samples = new HashMap<>();
            Map<String, Integer> into = samples;
            Thread render = Thread.currentThread();
            Thread sampler = new Thread(() -> sample(render, into), "Sampler");
            sampler.setDaemon(true);
            sampler.start();
            cpu = THREADS.getCurrentThreadCpuTime();
            serverCpu = THREADS.getThreadCpuTime(mc.getSingleplayerServer().getRunningThread().threadId());
            began = System.nanoTime();
        });
        Harness.pause(SECONDS * 20);
        Harness.run(() -> {
            double render = (THREADS.getCurrentThreadCpuTime() - cpu) / 1e6, took = (System.nanoTime() - began) / 1e6;
            double server = (THREADS.getThreadCpuTime(mc.getSingleplayerServer().getRunningThread().threadId()) - serverCpu) / 1e6;
            Map<String, Integer> seen = samples;
            samples = null;
            LOGGER.info(String.format("Piles %s: %d entities, %.1f fps, per frame %.2f ms of the render thread without ticks, client tick of entities %.2f ms, server tick %.2f ms", name,
                mc.level.getEntityCount(), frames * 1000 / took, (render - tickNanos / 1e6) / Math.max(frames, 1), tickNanos / 1e6 / Math.max(ticks, 1), server / (took / 50)));
            int all = seen.values().stream().mapToInt(Integer::intValue).sum();
            seen.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(DETAIL ? 40 : 14)
                .forEach(e -> LOGGER.info(String.format("    %4.1f %% %s", e.getValue() * 100.0 / all, e.getKey())));
        });
    }

    private static void sample(Thread render, Map<String, Integer> into) {
        while (samples == into) {
            String where = "other", inner = "";
            for (StackTraceElement at : render.getStackTrace()) {
                String method = at.getClassName().substring(at.getClassName().lastIndexOf('.') + 1) + "." + at.getMethodName();
                if (method.matches("LevelRenderer\\.(extractVisibleEntities|submitEntities)|(Item|Shadow)FeatureRenderer\\.render|ClientLevel\\.tickEntities|RenderBuffers.*|MultiBufferSource.*endBatch|.*flipFrame|.*(wait|Wait)\\w*")) {
                    where = DETAIL ? method + " < " + inner : method;
                    break;
                }
                inner = method;
            }
            into.merge(where, 1, Integer::sum);
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                return;
            }
        }
    }
}
