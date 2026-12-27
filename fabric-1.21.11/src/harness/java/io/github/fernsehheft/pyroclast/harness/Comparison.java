package io.github.fernsehheft.pyroclast.harness;

import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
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
 * Measures the same scenes with any renderer, for tools/compare_fps.py: turning the camera, many creatures,
 * and flying, at render distance 16, then turning the camera at 32. It uses nothing that depends on the renderer.
 * Active with {@code -Dcompare.out=FOLDER}. The world "compare" is created if it does not exist.
 */
public final class Comparison {
    public static final boolean ACTIVE = System.getProperty("compare.out") != null;
    private static final Logger LOGGER = LoggerFactory.getLogger("Compare");
    private static final Path OUT = Path.of(System.getProperty("compare.out", "out"));
    private static final double SECONDS = Double.parseDouble(System.getProperty("compare.seconds", "10"));
    /** Longest time to wait for the terrain of one scene, in seconds. */
    private static final int LOADING = Integer.getInteger("compare.loading", 150);
    private static final OperatingSystemMXBean OS = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    private static final String WORLD = "compare";

    private enum Camera { STILL, TURNING, FLYING }

    private interface Step {
        /** Called every tick until it returns true. */
        boolean run(Minecraft mc, int ticks) throws Exception;
    }

    private static final List<Step> STEPS = new ArrayList<>();
    private static final StringBuilder results = new StringBuilder();
    private static int step;
    private static int ticks;
    private static boolean settled;
    private static Camera camera;
    private static long start;
    private static long last;
    private static long[] frames = new long[1 << 17];
    private static int count;

    static {
        STEPS.add((mc, t) -> mc.screen instanceof TitleScreen && mc.getOverlay() == null && t > 40);
        STEPS.add((mc, t) -> {
            open(mc);
            return true;
        });
        STEPS.add((mc, t) -> mc.level != null && mc.player != null && mc.screen == null);
        commands("gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "gamerule spawn_mobs false", "gamerule random_tick_speed 0",
            "time set 6000", "weather clear", "tp @a 0.5 130 0.5 0 20");
        distance(16);
        terrain(16);
        measure("turn-16", Camera.TURNING);

        commands(creatures());
        terrain(16);
        measure("creatures-16", Camera.STILL);

        commands("kill @e[type=!player]", "fill -16 150 -14 16 160 30 minecraft:air", "tp @a -160.5 130 0.5 -90 20");
        terrain(16);
        measure("fly-16", Camera.FLYING);

        commands("tp @a 0.5 130 0.5 0 20");
        distance(32);
        terrain(32);
        measure("turn-32", Camera.TURNING);
        STEPS.add((mc, t) -> {
            Files.writeString(OUT.resolve("results.jsonl"), results);
            LOGGER.info("finished");
            mc.stop();
            return true;
        });
    }

    private Comparison() {}

    private static void open(Minecraft mc) {
        if (mc.getLevelSource().levelExists(WORLD)) {
            mc.createWorldOpenFlows().openWorld(WORLD, () -> {});
            return;
        }
        LevelSettings settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
            new GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures()), WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(20261226L, true, false),
            WorldPresets::createNormalWorldDimensions, mc.screen);
    }

    /** A platform with 72 animals and 36 chests in view, and as many behind a wall, like a farm next to a house. */
    private static String[] creatures() {
        List<String> list = new ArrayList<>(List.of("fill -16 150 -14 16 150 30 minecraft:stone", "fill -16 151 12 16 160 12 minecraft:stone"));
        String[] types = {"cow", "sheep", "pig", "chicken", "horse", "villager"};
        for (int side = 0; side < 2; side++) {
            for (int i = 0; i < 72; i++) {
                list.add("summon minecraft:" + types[i % 6] + " " + (i % 12 * 2 - 11) + " 151 " + (i / 12 * 2 - 2 + side * 16)
                    + " {NoAI:1b,Silent:1b,Rotation:[180f,0f]}");
            }
            for (int i = 0; i < 36; i++) list.add("setblock " + (i % 12 * 2 - 11) + " " + (152 + i / 12) + " " + (11 + side * 2) + " minecraft:chest");
        }
        list.add("tp @a 0.5 153 -12.5 0 10");
        return list.toArray(String[]::new);
    }

    private static void commands(String... commands) {
        STEPS.add((mc, t) -> {
            MinecraftServer server = mc.getSingleplayerServer();
            server.execute(() -> {
                for (String command : commands) {
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
                }
            });
            return true;
        });
        STEPS.add((mc, t) -> t > 40);
    }

    private static void distance(int chunks) {
        STEPS.add((mc, t) -> {
            mc.options.renderDistance().set(chunks);
            // Tells the server, which sends no more chunks than the player asked for.
            if (t == 0) mc.options.broadcastOptions();
            return t > 40;
        });
    }

    /** Waits until all chunks are there and drawn, looking around because some renderers only build what is in view. */
    private static void terrain(int distance) {
        int[] quiet = {0, 0};
        STEPS.add((mc, t) -> {
            int chunks = mc.level.getChunkSource().getLoadedChunksCount();
            var dispatcher = mc.levelRenderer.getSectionRenderDispatcher();
            boolean idle = chunks == quiet[1] && chunks > 0.7 * (2 * distance + 1) * (2 * distance + 1)
                && mc.levelRenderer.hasRenderedAllSections() && (dispatcher == null || dispatcher.isQueueEmpty());
            quiet[1] = chunks;
            quiet[0] = idle ? quiet[0] + 1 : 0;
            mc.player.setYRot(mc.player.getYRot() + 6);
            settled = quiet[0] > 80;
            if (!settled && t < LOADING * 20) return false;
            LOGGER.info("Terrain {} after {} s with {} chunks", settled ? "complete" : "NOT complete", t / 20, chunks);
            return true;
        });
    }

    private static void measure(String name, Camera kind) {
        STEPS.add((mc, t) -> {
            if (t == 0) {
                mc.player.setYRot(kind == Camera.FLYING ? -90 : 0);
                LOGGER.info("Ready {}", name);
            }
            if (t < 40) return false;
            if (t == 40) {
                OS.getCpuLoad();
                OS.getProcessCpuLoad();
                count = 0;
                last = 0;
                start = System.nanoTime();
                camera = kind;
            }
            if (camera != null) return false;
            report(mc, name);
            return true;
        });
        STEPS.add((mc, t) -> {
            Files.createDirectories(OUT);
            Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> {
                try (image) {
                    image.writeToFile(OUT.resolve(name + ".png"));
                } catch (java.io.IOException e) {
                    LOGGER.error("Could not save {}", name, e);
                }
            });
            return true;
        });
        STEPS.add((mc, t) -> t > 10);
    }

    private static void report(Minecraft mc, String name) {
        double game = OS.getProcessCpuLoad();
        double all = OS.getCpuLoad();
        long[] sorted = Arrays.copyOf(frames, count);
        Arrays.sort(sorted);
        double total = Arrays.stream(sorted).sum() / 1e9;
        int worst = Math.max(1, count / 100);
        double slowest = Arrays.stream(sorted, count - worst, count).sum() / 1e9;
        String line = String.format(Locale.ROOT, "{\"scene\":\"%s\",\"fps\":%.1f,\"low1\":%.1f,\"medianMs\":%.3f,\"maxMs\":%.1f,\"frames\":%d,"
                + "\"width\":%d,\"height\":%d,\"distance\":%d,\"sections\":%d,\"complete\":%b,\"cpuGame\":%.2f,\"cpuOther\":%.2f}",
            name, count / total, worst / slowest, sorted[count / 2] / 1e6, sorted[count - 1] / 1e6, count, mc.getWindow().getWidth(), mc.getWindow().getHeight(),
            mc.options.renderDistance().get(), mc.levelRenderer.countRenderedSections(), settled, game, Math.max(0, all - game));
        results.append(line).append('\n');
        LOGGER.info("Result {}", line);
    }

    /** Called once for every frame. */
    public static void frame(Minecraft mc) {
        if (camera == null || mc.player == null) return;
        long now = System.nanoTime();
        if (last != 0) {
            if (count == frames.length) frames = Arrays.copyOf(frames, count * 2);
            frames[count++] = now - last;
        }
        last = now;
        double progress = (now - start) / 1e9 / SECONDS;
        if (camera == Camera.TURNING) {
            mc.player.setYRot((float) (progress * 360));
            mc.player.yRotO = mc.player.getYRot();
        } else if (camera == Camera.FLYING) {
            // 20 blocks per second, a bit faster than sprinting in creative mode.
            double x = -160.5 + progress * SECONDS * 20;
            mc.player.setPos(x, 130, 0.5);
            mc.player.xo = mc.player.xOld = x;
        }
        if (progress >= 1) camera = null;
    }

    public static void tick(Minecraft mc) {
        if (step >= STEPS.size()) return;
        try {
            if (STEPS.get(step).run(mc, ticks++)) {
                step++;
                ticks = 0;
            }
        } catch (Exception e) {
            throw new IllegalStateException("Comparison step " + step + " failed", e);
        }
    }
}
