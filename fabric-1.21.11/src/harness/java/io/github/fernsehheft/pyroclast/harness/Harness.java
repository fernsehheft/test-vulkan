package io.github.fernsehheft.pyroclast.harness;

import com.mojang.blaze3d.systems.RenderSystem;
import com.sun.management.OperatingSystemMXBean;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plays a fixed script: title screen, a world with a fixed seed, screenshots of
 * several scenes, then a benchmark that turns the camera once around.
 */
public final class Harness {
    private static final Logger LOGGER = LoggerFactory.getLogger("Harness");
    private static final String WORLD = "harness";
    private static final Path OUTPUT = Path.of(System.getProperty("harness.output", "harness"));
    private static final double BENCH_SECONDS = Double.parseDouble(System.getProperty("harness.seconds", "20"));
    /** "shots", "bench", or both when not set. */
    private static final String MODE = System.getProperty("harness.mode", "shots,bench");

    private static final OperatingSystemMXBean OS = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

    private record Step(BooleanSupplier done, int maxTicks) {}

    private static final ArrayDeque<Step> steps = new ArrayDeque<>();
    private static boolean started;
    private static int stepTicks;

    private static boolean benchmarking;
    private static long benchStart;
    private static long lastFrame;
    private static long[] frameTimes = new long[1 << 20];
    private static int frames;

    public static void tick(Minecraft mc) {
        if (!started) {
            if (!(mc.screen instanceof TitleScreen) || mc.getOverlay() != null) return;
            started = true;
            script(mc);
        }
        Step step = steps.peek();
        if (step == null) return;
        stepTicks++;
        boolean done = step.done.getAsBoolean();
        if (!done && stepTicks > step.maxTicks) {
            LOGGER.warn("Step timed out after {} ticks", stepTicks);
            done = true;
        }
        if (done) {
            steps.poll();
            stepTicks = 0;
        }
    }

    private static void script(Minecraft mc) {
        pause(20);
        if (MODE.contains("shots")) shot(mc, "title");
        run(() -> {
            if (mc.getLevelSource().levelExists(WORLD)) {
                mc.createWorldOpenFlows().openWorld(WORLD, () -> {});
            } else {
                LevelSettings settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
                        new GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures()), WorldDataConfiguration.DEFAULT);
                mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(20261226L, true, false),
                        WorldPresets::createNormalWorldDimensions, mc.screen);
            }
        });
        steps.add(new Step(() -> mc.player != null && mc.level != null && mc.screen == null, 2400));
        commands(mc, "gamemode creative @a", "gamerule send_command_feedback false", "gamerule advance_time false", "gamerule advance_weather false", "time set 6000",
                "weather clear", "tp @a 0.5 110 0.5 0 20", "gamemode spectator @a");
        settle(mc);
        if (MODE.contains("shots")) {
            shot(mc, "day_south");
            commands(mc, "tp @a 0.5 110 0.5 180 10");
            settle(mc);
            shot(mc, "day_north");
            commands(mc, "time set 18000");
            pause(40);
            shot(mc, "night_north");
            commands(mc, "time set 12800", "weather rain");
            pause(120);
            shot(mc, "rain_dusk");
            commands(mc, "weather clear", "time set 6000", "gamemode creative @a", "give @a diamond_sword[enchantments={sharpness:1}]", "give @a chest",
                    "summon cow 2 111 6 {NoAI:1b,NoGravity:1b}", "summon armor_stand -2 111 6 {NoGravity:1b}",
                    "summon item 0 112 5 {NoGravity:1b,Item:{id:\"minecraft:emerald\",count:1}}", "tp @a 0.5 110 0.5 0 0");
            pause(60);
            shot(mc, "entities");
            run(() -> mc.setScreen(new InventoryScreen(mc.player)));
            pause(40);
            shot(mc, "inventory");
            run(() -> mc.setScreen(null));
            commands(mc, "kill @e[type=!player]", "clear @a", "gamemode spectator @a");
        }
        if (MODE.contains("bench")) {
            commands(mc, "tp @a 0.5 110 0.5 0 15");
            settle(mc);
            run(() -> {
                benchmarking = true;
                benchStart = System.nanoTime();
                lastFrame = 0;
                frames = 0;
                OS.getCpuLoad();
                OS.getProcessCpuLoad();
            });
            steps.add(new Step(() -> !benchmarking, Integer.MAX_VALUE));
        }
        pause(10);
        run(mc::stop);
    }

    private static void run(Runnable action) {
        steps.add(new Step(() -> {
            action.run();
            return true;
        }, 1));
    }

    private static void pause(int ticks) {
        steps.add(new Step(() -> stepTicks >= ticks, ticks + 1));
    }

    /** Waits until no chunk section has been compiled for two seconds. */
    private static void settle(Minecraft mc) {
        int[] quiet = {0};
        steps.add(new Step(() -> {
            boolean idle = mc.levelRenderer.getSectionRenderDispatcher().isQueueEmpty();
            quiet[0] = idle ? quiet[0] + 1 : 0;
            return stepTicks > 40 && quiet[0] > 30;
        }, 400));
    }

    private static void commands(Minecraft mc, String... commands) {
        run(() -> {
            MinecraftServer server = mc.getSingleplayerServer();
            server.execute(() -> {
                for (String command : commands) {
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
                }
            });
        });
    }

    private static void shot(Minecraft mc, String name) {
        run(() -> Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> {
            try (image) {
                Files.createDirectories(OUTPUT);
                image.writeToFile(new File(OUTPUT.toFile(), name + ".png"));
                LOGGER.info("Saved {}", name);
            } catch (IOException e) {
                LOGGER.error("Could not save {}", name, e);
            }
        }));
        pause(5);
    }

    public static void frame(Minecraft mc) {
        if (!benchmarking || mc.player == null) return;
        long now = System.nanoTime();
        if (lastFrame != 0 && frames < frameTimes.length) frameTimes[frames++] = now - lastFrame;
        lastFrame = now;
        double progress = (now - benchStart) / 1e9 / BENCH_SECONDS;
        float yaw = (float) (progress * 360);
        mc.player.setYRot(yaw);
        mc.player.yRotO = yaw;
        if (progress >= 1) {
            benchmarking = false;
            report(mc);
        }
    }

    private static void report(Minecraft mc) {
        long[] sorted = Arrays.copyOf(frameTimes, frames);
        Arrays.sort(sorted);
        double total = Arrays.stream(sorted).sum() / 1e9;
        int worst = Math.max(1, frames / 100);
        double worstSum = 0;
        for (int i = frames - worst; i < frames; i++) worstSum += sorted[i] / 1e9;
        double game = OS.getProcessCpuLoad();
        String json = String.format(Locale.ROOT,
                "{\"backend\":\"%s\",\"renderer\":\"%s\",\"width\":%d,\"height\":%d,\"renderDistance\":%d,\"sections\":%d,"
                        + "\"frames\":%d,\"averageFps\":%.1f,\"onePercentLowFps\":%.1f,\"medianMs\":%.3f,\"cpuLoadGame\":%.2f,\"cpuLoadOther\":%.2f}",
                RenderSystem.getDevice().getBackendName(), RenderSystem.getDevice().getRenderer(), mc.getWindow().getWidth(), mc.getWindow().getHeight(),
                mc.options.renderDistance().get(), mc.levelRenderer.countRenderedSections(), frames, frames / total, worst / worstSum, sorted[frames / 2] / 1e6,
                game, Math.max(0, OS.getCpuLoad() - game));
        LOGGER.info("Benchmark: {}", json);
        try {
            Files.createDirectories(OUTPUT);
            Files.writeString(OUTPUT.resolve("benchmark.json"), json + "\n");
        } catch (IOException e) {
            LOGGER.error("Could not write the benchmark result", e);
        }
    }

    private Harness() {}
}
