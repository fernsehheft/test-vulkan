package io.github.fernsehheft.pyroclast.harness;

import com.mojang.blaze3d.systems.RenderSystem;
import com.sun.management.OperatingSystemMXBean;
import io.github.fernsehheft.pyroclast.core.shaderpack.Upscaling;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import io.github.fernsehheft.pyroclast.shaders.ShaderScreen;
import io.github.fernsehheft.pyroclast.shaders.Shaders;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenEntryStatus;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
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
    /** Name of the world folder. With the mode "watch" it can be any existing world, which is then left as it is. */
    private static final String WORLD = System.getProperty("harness.world", "harness");
    private static final Path OUTPUT = Path.of(System.getProperty("harness.output", "harness"));
    private static final double BENCH_SECONDS = Double.parseDouble(System.getProperty("harness.seconds", "20"));
    /** Any of "shots", "extras", "menu", "upscaling", "dimensions", "opengl", "mods", "fullscreen", "piles", "soak", "watch" and "bench". Fullscreen takes over the screen, so it is only for CI. */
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

    /** Also measures how busy the GPU is, which costs a little itself. */
    private static final boolean GPU_LOAD = Boolean.getBoolean("harness.gpu");
    private static double gpuLoad;

    private record SlowFrame(LocalTime end, double millis, boolean benchmark) {}

    private static final long SLOW_FRAME = 12_000_000;
    private static final List<SlowFrame> slowFrames = new ArrayList<>();
    private static boolean watching;
    private static long watchedFrame;

    public static void tick(Minecraft mc) {
        if (!started) {
            if (mc.screen == null || mc.getOverlay() != null) return;
            // Other mods may show their own screen first, for example about an update.
            if (!(mc.screen instanceof TitleScreen) && ++stepTicks < 100) return;
            LOGGER.info("Starting from {}", mc.screen.getClass().getName());
            stepTicks = 0;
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
        String pack = System.getProperty("harness.shaderpack");
        if (pack != null) run(() -> Shaders.select(pack, !pack.isEmpty()));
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
        if (MODE.contains("watch")) {
            watch(mc);
            return;
        }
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
        if (MODE.contains("extras")) extras(mc);
        if (MODE.contains("dimensions")) dimensions(mc);
        if (MODE.contains("menu")) menu(mc);
        if (MODE.contains("upscaling")) upscaling(mc);
        if (MODE.contains("opengl")) {
            commands(mc, "gamemode spectator @a", "time set 6000", "weather clear", "tp @a 0.5 110 0.5 0 0");
            settle(mc);
            run(() -> OpenGlMod.active = true);
            pause(20);
            shot(mc, "opengl_mod");
            run(() -> OpenGlMod.active = false);
            pause(5);
            shot(mc, "opengl_mod_off");
        }
        if (MODE.contains("mods")) run(() -> later(() -> ModTour.script(mc)));
        if (MODE.contains("fullscreen")) {
            run(() -> mc.getWindow().toggleFullScreen());
            settle(mc);
            shot(mc, "fullscreen");
            run(() -> mc.getWindow().toggleFullScreen());
            settle(mc);
            shot(mc, "windowed_again");
        }
        if (MODE.contains("piles")) ItemPiles.script(mc);
        if (MODE.contains("soak")) soak(mc);
        if (MODE.contains("bench")) {
            commands(mc, "tp @a 0.5 110 0.5 0 15");
            settle(mc);
            bench();
        }
        pause(10);
        run(mc::stop);
    }

    private static void bench() {
        // Asking for the load takes about as long as 100 frames, so it must not be part of the measurement.
        run(() -> {
            OS.getCpuLoad();
            OS.getProcessCpuLoad();
        });
        pause(2);
        run(() -> {
            benchmarking = true;
            benchStart = System.nanoTime();
            lastFrame = 0;
            frames = 0;
            gpuLoad = 0;
        });
        steps.add(new Step(() -> !benchmarking, Integer.MAX_VALUE));
    }

    /** Joins a world like a player would and shows how the frame rate develops while the terrain loads. */
    private static void watch(Minecraft mc) {
        int samples = Integer.getInteger("harness.watch", 60) / 5;
        run(() -> {
            watching = true;
            if (GPU_LOAD) mc.debugEntries.setStatus(DebugScreenEntries.GPU_UTILIZATION, DebugScreenEntryStatus.ALWAYS_ON);
        });
        for (int i = 0; i < samples; i++) {
            pause(100);
            run(() -> LOGGER.info("Watch: {} fps, {} sections, compiling {}, {} entities, server tick {} ms, cpu game {} all {}", mc.getFps(),
                    mc.levelRenderer.countRenderedSections(), !mc.levelRenderer.getSectionRenderDispatcher().isQueueEmpty(), mc.level.getEntityCount(),
                    mc.getSingleplayerServer().getAverageTickTimeNanos() / 1_000_000, Math.round(OS.getProcessCpuLoad() * 100), Math.round(OS.getCpuLoad() * 100)));
        }
        shot(mc, "watch");
        bench();
        if (Boolean.getBoolean("harness.compare")) {
            // The same scene without the option and with it again, because other load on the PC changes.
            for (boolean on : new boolean[] {false, true, false}) {
                run(() -> {
                    EngineOptions.skipHiddenSides = on;
                    LOGGER.info("Skip hidden sides: {}", on);
                });
                pause(20);
                bench();
            }
        }
        pause(10);
        run(mc::stop);
    }

    /** Rarely used parts of the renderer: post effects, reloads, and changes of the window. */
    private static void extras(Minecraft mc) {
        commands(mc, "gamemode spectator @a", "time set 6000", "weather clear", "tp @a 0.5 110 0.5 0 0",
                "summon cow 2 111 6 {NoAI:1b,NoGravity:1b,Glowing:1b}", "fill -3 109 4 -1 112 5 minecraft:lime_stained_glass");
        settle(mc);
        shot(mc, "outline");
        run(() -> mc.options.improvedTransparency().set(true));
        settle(mc);
        shot(mc, "fabulous");
        run(() -> mc.options.improvedTransparency().set(false));
        run(() -> mc.gameRenderer.checkEntityPostEffect(EntityType.CREEPER.create(mc.level, EntitySpawnReason.COMMAND)));
        pause(10);
        shot(mc, "creeper_view");
        run(() -> mc.gameRenderer.checkEntityPostEffect(EntityType.SPIDER.create(mc.level, EntitySpawnReason.COMMAND)));
        pause(10);
        shot(mc, "spider_view");
        run(() -> mc.gameRenderer.checkEntityPostEffect(null));
        run(() -> mc.setScreen(new PauseScreen(true)));
        pause(30);
        shot(mc, "pause_blur");
        run(() -> mc.setScreen(null));
        commands(mc, "kill @e[type=!player]", "fill -3 109 4 -1 112 5 minecraft:air", "fill -4 108 -4 4 113 4 minecraft:glass",
                "fill -3 109 -3 3 112 3 minecraft:water");
        settle(mc);
        shot(mc, "underwater");
        commands(mc, "fill -4 108 -4 4 113 4 minecraft:air");
        run(() -> mc.getWindow().setWindowed(1000, 700));
        settle(mc);
        shot(mc, "resized");
        run(() -> mc.options.enableVsync().set(true));
        pause(20);
        run(() -> mc.options.enableVsync().set(false));
        reload(mc);
        shot(mc, "reloaded");
        run(() -> mc.getWindow().setWindowed(1280, 720));
        settle(mc);
    }

    static void reload(Minecraft mc) {
        boolean[] reloaded = {false};
        run(() -> mc.reloadResourcePacks().thenRun(() -> reloaded[0] = true));
        steps.add(new Step(() -> reloaded[0] && mc.getOverlay() == null, 2400));
        settle(mc);
    }

    /** Uses the buttons of the shader pack menu: opens the options, turns the pack off, and on again. */
    private static void menu(Minecraft mc) {
        commands(mc, "gamemode spectator @a", "time set 6000", "weather clear", "tp @a 0.5 110 0.5 180 10");
        run(() -> mc.setScreen(new VideoSettingsScreen(new PauseScreen(true), mc, mc.options)));
        pause(10);
        shot(mc, "menu_video");
        // Places in a window of 640 x 360 GUI pixels: the render distance, "Apply", and then the pages.
        int[] distance = new int[1];
        run(() -> distance[0] = mc.options.renderDistance().get());
        click(mc, 517, 65);
        shot(mc, "menu_video_changed");
        run(() -> {
            if (mc.options.renderDistance().get() != distance[0]) LOGGER.error("The render distance changed before it was applied");
        });
        click(mc, 487, 344);
        run(() -> {
            if (mc.options.renderDistance().get() == distance[0]) LOGGER.error("The render distance was not applied");
            mc.options.renderDistance().set(distance[0]);
            mc.options.save();
        });
        // "Fullscreen" makes the resolutions available. "Undo" follows before anything is applied.
        click(mc, 492, 146);
        click(mc, 492, 164);
        shot(mc, "menu_video_list");
        click(mc, 5, 5);
        click(mc, 417, 344);
        click(mc, 100, 86);
        shot(mc, "menu_video_quality");
        click(mc, 100, 106);
        shot(mc, "menu_video_details");
        click(mc, 100, 126);
        shot(mc, "menu_video_engine");
        run(() -> "cloud".chars().forEach(c -> mc.screen.charTyped(new CharacterEvent(c, 0))));
        shot(mc, "menu_video_search");
        click(mc, 82, 344);
        shot(mc, "menu_video_hidden");
        click(mc, 82, 344);
        click(mc, 450, 41);
        shot(mc, "menu_packs");
        press(mc, "Pack Options...");
        shot(mc, "menu_options");
        press(mc, "Done");
        press(mc, "No Shader Pack");
        run(() -> mc.setScreen(null));
        settle(mc);
        shot(mc, "menu_pack_off");
        run(() -> Shaders.select(Shaders.library().selected(), true));
        settle(mc);
        shot(mc, "menu_pack_on");
    }

    /** Clicks into the open screen, in GUI pixels. */
    private static void click(Minecraft mc, int x, int y) {
        run(() -> {
            MouseButtonEvent event = new MouseButtonEvent(x, y, new MouseButtonInfo(0, 0));
            if (!mc.screen.mouseClicked(event, false)) LOGGER.error("Nothing to click at {}, {}", x, y);
            else mc.screen.mouseReleased(event);
        });
        pause(10);
    }

    /** The same views with every quality of upscaling, to compare pictures and speed. */
    private static void upscaling(Minecraft mc) {
        run(() -> Shaders.library().setUpscaling(Upscaling.OFF));
        run(() -> mc.setScreen(new ShaderScreen(null)));
        pause(5);
        press(mc, "Upscaling: Off");
        shot(mc, "upscaling_menu");
        run(() -> mc.setScreen(null));
        for (Upscaling value : Upscaling.values()) {
            commands(mc, "gamemode creative @a", "time set 6000", "weather clear", "give @a diamond_sword", "tp @a 0.5 110 0.5 180 10");
            run(() -> {
                mc.player.getAbilities().flying = true;
                Shaders.library().setUpscaling(value);
            });
            settle(mc);
            shot(mc, "upscaling_" + value);
            run(() -> LOGGER.info("Upscaling: {}", value));
            bench();
        }
        run(() -> Shaders.library().setUpscaling(Upscaling.OFF));
        commands(mc, "clear @a", "gamemode spectator @a");
    }

    private static void press(Minecraft mc, String label) {
        run(() -> {
            if (!press(mc.screen, label)) LOGGER.error("There is no button {}", label);
        });
        pause(10);
    }

    private static boolean press(ContainerEventHandler parent, String label) {
        for (GuiEventListener child : parent.children()) {
            if (child instanceof Button button && button.active && button.getMessage().getString().equals(label)) {
                button.onPress(new KeyEvent(0, 0, 0));
                return true;
            }
            if (child instanceof ContainerEventHandler container && press(container, label)) return true;
        }
        return false;
    }

    /** Flies through new terrain for a while, to find leaks and crashes that need time. */
    private static void soak(Minecraft mc) {
        commands(mc, "gamemode spectator @a", "tp @a 0.5 140 0.5 0 20");
        int rounds = (int) (BENCH_SECONDS * 4);
        for (int i = 0; i < rounds; i++) {
            commands(mc, "execute as @a at @s run tp @s ~ ~ ~6");
            pause(4);
            if (i % 80 == 0) {
                run(() -> LOGGER.info("Soak: {} fps, {} MB committed, {} sections", mc.getFps(), OS.getCommittedVirtualMemorySize() >> 20,
                        mc.levelRenderer.countRenderedSections()));
            }
        }
        commands(mc, "tp @a 0.5 110 0.5 0 15");
        settle(mc);
        run(() -> LOGGER.info("Soak ended: {} MB committed", OS.getCommittedVirtualMemorySize() >> 20));
    }

    private static void dimensions(Minecraft mc) {
        commands(mc, "execute in minecraft:the_nether run tp @a 0.5 70 0.5 0 0");
        steps.add(new Step(() -> mc.level != null && mc.level.dimension() == Level.NETHER && mc.screen == null, 600));
        commands(mc, "execute in minecraft:the_nether run fill -14 60 -4 14 85 24 minecraft:air");
        settle(mc);
        pause(200);
        shot(mc, "nether");
        commands(mc, "execute in minecraft:the_end run tp @a 60 75 0 90 10");
        steps.add(new Step(() -> mc.level != null && mc.level.dimension() == Level.END && mc.screen == null, 600));
        settle(mc);
        // Light flashes at random times change the colors here.
        for (int i = 1; i <= 4; i++) {
            pause(60);
            shot(mc, "end_" + i);
        }
        commands(mc, "execute in minecraft:overworld run tp @a 0.5 110 0.5 0 15");
        steps.add(new Step(() -> mc.level != null && mc.level.dimension() == Level.OVERWORLD && mc.screen == null, 600));
    }

    /** Plans steps while the script already runs, and puts them before the remaining ones. */
    private static void later(Runnable plan) {
        ArrayDeque<Step> rest = new ArrayDeque<>(steps);
        Step current = rest.poll();
        steps.clear();
        steps.add(current);
        plan.run();
        steps.addAll(rest);
    }

    static boolean isMeasuring() {
        return benchmarking;
    }

    static void run(Runnable action) {
        steps.add(new Step(() -> {
            action.run();
            return true;
        }, 1));
    }

    static void pause(int ticks) {
        steps.add(new Step(() -> stepTicks >= ticks, ticks + 1));
    }

    /** Waits until no chunk section has been compiled for two seconds. */
    static void settle(Minecraft mc) {
        int[] quiet = {0};
        steps.add(new Step(() -> {
            boolean idle = mc.levelRenderer.getSectionRenderDispatcher().isQueueEmpty();
            quiet[0] = idle ? quiet[0] + 1 : 0;
            return stepTicks > 40 && quiet[0] > 30;
        }, 400));
    }

    static void commands(Minecraft mc, String... commands) {
        run(() -> {
            MinecraftServer server = mc.getSingleplayerServer();
            server.execute(() -> {
                for (String command : commands) {
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
                }
            });
        });
    }

    static void shot(Minecraft mc, String name) {
        run(() -> Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> {
            try (image) {
                Files.createDirectories(OUTPUT);
                image.writeToFile(new File(OUTPUT.toFile(), name.replaceAll("[^A-Za-z0-9_.-]", "_") + ".png"));
                LOGGER.info("Saved {}", name);
            } catch (IOException e) {
                LOGGER.error("Could not save {}", name, e);
            }
        }));
        pause(5);
    }

    public static void entitiesTicked(long nanos) {
        ItemPiles.tickNanos += nanos;
        ItemPiles.ticks++;
    }

    public static void frame(Minecraft mc) {
        ItemPiles.frames++;
        long now = System.nanoTime();
        if (watching) {
            long took = now - watchedFrame;
            if (watchedFrame != 0 && took > SLOW_FRAME) slowFrames.add(new SlowFrame(LocalTime.now(), took / 1e6, benchmarking));
            watchedFrame = now;
        }
        if (!benchmarking || mc.player == null) return;
        if (GPU_LOAD) gpuLoad += mc.getGpuUtilization();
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
        if (GPU_LOAD) LOGGER.info("GPU load {} %", Math.round(gpuLoad / frames));
        slowFrames.sort(Comparator.comparingDouble(f -> -f.millis));
        for (SlowFrame frame : slowFrames.subList(0, Math.min(60, slowFrames.size()))) {
            LOGGER.info("Slow frame: {} ms until {}{}", Math.round(frame.millis), frame.end, frame.benchmark ? ", benchmark" : "");
        }
        try {
            Files.createDirectories(OUTPUT);
            Files.writeString(OUTPUT.resolve("benchmark.json"), json + "\n");
        } catch (IOException e) {
            LOGGER.error("Could not write the benchmark result", e);
        }
    }

    private Harness() {}
}
