package io.github.fernsehheft.pyroclast.testmod;

import com.mojang.blaze3d.platform.NativeImage;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.Util;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.VideoSettingsScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plays a fixed script: visits scenes in a world with a fixed seed, saves a
 * screenshot of each, measures frame times, and quits.
 *
 * <p>System properties: {@code testmod.out} is the output directory and
 * {@code testmod.seconds} the length of each measurement, 0 to skip it.
 * With {@code testmod.commands}, a file with one command per line, the script is a short one for large modpacks:
 * a flat world, the scene made by the commands, and none of the scenes that need much new terrain.
 * With {@code testmod.world=name} as well, the world has normal terrain and is kept for the next run.
 * With {@code testmod.tour=true} it is the tour of {@link ModTour}, also in a flat world.
 */
public final class TestDriver {
	static final Logger LOGGER = LoggerFactory.getLogger("testmod");
	private static final Path OUT = Path.of(System.getProperty("testmod.out", "test-output"));
	private static final double SECONDS = Double.parseDouble(System.getProperty("testmod.seconds", "5"));
	private static final String COMMANDS = System.getProperty("testmod.commands");
	/** A world to open again if it exists, or else to create, so that several runs see the same terrain without generating it. */
	private static final String WORLD = System.getProperty("testmod.world");
	private static final int LOADING_TIMEOUT = 20 * 90;

	/** Visits the menus, settings and keys of other mods instead of the usual scenes. */
	private static final boolean TOUR = Boolean.getBoolean("testmod.tour");

	/** Visits only the video settings and the shader pack menu, with the pack named by {@code testmod.menu}. */
	private static final boolean MENU_ONLY = Boolean.getBoolean("testmod.menuonly");

	/** Only measures the HUD, see {@link HudScenes}. */
	private static final boolean HUD = Boolean.getBoolean("testmod.hud");

	/** Only builds and measures a base full of machines. */
	private static final boolean BASE = Boolean.getBoolean("testmod.base");

	/** Only tries a shader pack that is chosen in the settings already, see {@link PackScenes}. */
	private static final boolean PACK = Boolean.getBoolean("testmod.pack");

	/** Only looks at moving parts of machines with these shader packs, see {@link PartScenes}. */
	private static final String PARTS = System.getProperty("testmod.packs");

	/** For how many frames {@link PackScenes} takes the game's framebuffer away. */
	public static int unbindFrames;

	interface Step {
		/** Called every tick until it returns true. */
		boolean run(Minecraft mc, int ticks) throws IOException;
	}

	static final List<Step> STEPS = new ArrayList<>();
	private static int step;
	private static int ticks;
	private static final StringBuilder results = new StringBuilder();

	/** Where to save the next presented image, or null. */
	public static Path presented;

	private static int presentedFrames;
	private static boolean measuring;
	/** Degrees per tick. */
	static float turning;
	private static long[] frames = new long[1 << 16];
	private static int frameCount;
	private static long lastFrame;

	private TestDriver() {}

	static {
		// Other mods may replace the title screen.
		STEPS.add((mc, t) -> mc.screen != null && mc.getOverlay() == null && t > 40);
		shot("title");
		int rejoin = Integer.getInteger("testmod.rejoin", 0);
		if (rejoin > 0) Rejoin.plan(WORLD, rejoin);
		else if (PACK) PackScenes.plan();
		else if (PARTS != null) {
			world();
			PartScenes.plan(Path.of(COMMANDS), PARTS);
		}
		else if (BASE) {
			world();
			MachineBase.plan(Path.of(COMMANDS));
		}
		else if (HUD) {
			world();
			HudScenes.plan();
		}
		else scenes();
	}

	private static void scenes() {
		world();
		scenesInWorld();
	}

	private static void world() {
		openWorld(WORLD);
	}

	/** @param name of the world to open or create, or null for a new one */
	static void openWorld(String name) {
		STEPS.add((mc, t) -> {
			mc.options.cloudStatus().set(CloudStatus.OFF);
			mc.options.graphicsMode().set(GraphicsStatus.FANCY);
			GameRules rules = new GameRules();
			rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
			rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
			rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
			rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, null);
			if (name != null && mc.getLevelSource().levelExists(name)) {
				mc.createWorldOpenFlows().loadLevel(mc.screen, name);
				return true;
			}
			mc.createWorldOpenFlows().createFreshLevel(name != null ? name : "test-" + System.currentTimeMillis(),
				new LevelSettings("test", GameType.CREATIVE, false, Difficulty.EASY, true, rules,
					new WorldDataConfiguration(DataPackConfig.DEFAULT, net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS)),
				new WorldOptions(20240607L, true, false), COMMANDS == null && !TOUR && !HUD && !PACK || WORLD != null && !BASE ? WorldPresets::createNormalWorldDimensions
					: registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
			return true;
		});
		STEPS.add((mc, t) -> {
			// Some mods greet the player with a screen of their own.
			if ((TOUR || HUD || PACK) && mc.level != null && t > 200) mc.setScreen(null);
			return mc.level != null && mc.player != null && mc.screen == null;
		});
	}

	private static void scenesInWorld() {
		if (COMMANDS == null && !TOUR && !MENU_ONLY || WORLD != null) landscape();
		if (WORLD != null) ground();
		commands("time set 6000", "gamemode creative @s", "fill -8 150 -8 8 150 8 minecraft:grass_block",
			"fill -4 151 6 4 154 6 minecraft:glass", "setblock -3 151 4 minecraft:chest", "setblock -1 151 4 minecraft:campfire",
			"setblock 1 151 4 minecraft:enchanting_table", "setblock 3 151 4 minecraft:oak_sign{front_text:{messages:['\"Vulkan\"','\"Test\"','\"\"','\"\"']}}",
			"setblock 5 151 4 minecraft:beacon", "fill 6 151 0 8 151 2 minecraft:water",
			"tp @s 0 151 -4 0 10",
			"summon cow -2 151 1 {NoAI:1b,Rotation:[180f,0f]}", "summon zombie 0 151 1 {NoAI:1b,Rotation:[180f,0f],ArmorItems:[{},{},{id:\"diamond_chestplate\",Count:1b,tag:{Enchantments:[{id:\"protection\",lvl:1s}]}},{}]}",
			"summon sheep 2 151 1 {NoAI:1b,Rotation:[180f,0f]}", "summon item_frame 0 152 5 {Facing:2b,Item:{id:\"clock\",Count:1b}}",
			"item replace entity @s weapon.mainhand with diamond_sword{Enchantments:[{id:\"sharpness\",lvl:1s}]}",
			"effect give @s night_vision 1000 0 true");
		wait(60);
		terrain();
		shot("entities");
		measure("entities");
		if (TOUR) STEPS.add((mc, t) -> {
			ModTour.plan(mc);
			return true;
		});
		else if (MENU_ONLY) menu(System.getProperty("testmod.menu"));
		else if (Boolean.getBoolean("testmod.upscaling")) UpscalingScenes.plan();
		else if (COMMANDS == null) vanilla();
		else mods();
	}

	private static void vanilla() {
		STEPS.add((mc, t) -> {
			mc.options.renderDebug = true;
			return true;
		});
		wait(10);
		shot("debug-screen");
		STEPS.add((mc, t) -> {
			mc.options.renderDebug = false;
			mc.setScreen(new InventoryScreen(mc.player));
			return true;
		});
		wait(10);
		shot("inventory");
		openGlMod();
		STEPS.add((mc, t) -> {
			mc.setScreen(null);
			mc.options.graphicsMode().set(GraphicsStatus.FABULOUS);
			mc.levelRenderer.allChanged();
			return true;
		});
		wait(20);
		terrain();
		shot("fabulous");
		commands("effect give @e[type=cow] glowing 1000", "summon creeper 4 151 1 {NoAI:1b}");
		wait(10);
		shot("glowing-outline");
		STEPS.add((mc, t) -> {
			mc.gameRenderer.checkEntityPostEffect(mc.level.getEntitiesOfClass(net.minecraft.world.entity.monster.Creeper.class,
				mc.player.getBoundingBox().inflate(30)).get(0));
			return true;
		});
		wait(5);
		shot("creeper-effect");
		extras();
		String pack = System.getProperty("testmod.menu");
		if (pack != null) menu(pack);
		window();
	}

	private static void landscape() {
		commands("time set 6000", "gamemode spectator @s", "tp @s 0 140 0 45 25");
		terrain();
		shot("terrain");
		measure("terrain");
		turning(true);
		measure("terrain-turning");
		turning(false);
		commands("tp @s 0 200 0 0 90", "time set 18000");
		terrain();
		shot("night-from-above");
	}

	/** The view a player usually has. */
	private static void ground() {
		commands("time set 6000", "gamemode creative @s", "execute positioned -90 0 -90 positioned over motion_blocking run tp @s ~ ~ ~ 45 5");
		terrain();
		shot("ground");
		measure("ground");
		turning(true);
		measure("ground-turning");
		turning(false);
	}

	private static void openGlMod() {
		STEPS.add((mc, t) -> {
			mc.setScreen(null);
			OpenGlMod.active = true;
			return true;
		});
		// A software renderer needs several ticks for a frame.
		STEPS.add((mc, t) -> OpenGlMod.frames >= 3);
		shot("opengl-mod");
		STEPS.add((mc, t) -> {
			OpenGlMod.active = false;
			return true;
		});
	}

	/** Blocks, items and creatures of other mods. */
	private static void mods() {
		openGlMod();
		try {
			commands(Files.readAllLines(Path.of(COMMANDS)).toArray(String[]::new));
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		wait(60);
		terrain();
		shot("mods");
		measure("mods");
		turning(true);
		measure("mods-turning");
		turning(false);
	}

	/** Things the game draws with shaders of their own, and the other dimensions. */
	private static void extras() {
		STEPS.add((mc, t) -> {
			mc.gameRenderer.shutdownEffect();
			mc.options.graphicsMode().set(GraphicsStatus.FANCY);
			mc.levelRenderer.allChanged();
			mc.getEntityRenderDispatcher().setRenderHitBoxes(true);
			mc.debugRenderer.switchRenderChunkborder();
			return true;
		});
		commands("kill @e[type=!player]", "weather rain", "fill 2 151 3 4 151 3 minecraft:end_portal", "fill 4 150 7 6 150 9 minecraft:iron_block",
			"setblock 5 151 8 minecraft:beacon", "setblock 0 151 2 minecraft:oak_sign{front_text:{messages:['\"Vulkan\"','\"Test\"','\"\"','\"\"']}} replace",
			"setblock -2 151 2 minecraft:chest", "summon item_frame -3 152 5 {Facing:2b,Item:{id:\"clock\",Count:1b}}",
			"summon text_display 0 153 2 {text:'\"display\"',billboard:\"center\",see_through:1b}", "summon lightning_bolt 3 151 20",
			"summon sheep 1 151 2 {NoAI:1b}", "summon end_crystal -4 151 3", "summon experience_orb -1 151 0 {Value:100}");
		wait(20);
		terrain();
		shot("extras");
		STEPS.add((mc, t) -> {
			mc.getEntityRenderDispatcher().setRenderHitBoxes(false);
			mc.debugRenderer.switchRenderChunkborder();
			return true;
		});
		dimension("the_nether", 0, 90, 0);
		dimension("the_end", 60, 90, 0);
		commands("execute in minecraft:overworld run tp @s 0 151 -4 0 10", "weather clear");
		wait(60);
	}

	/** Uses the buttons of the shader pack menu: opens the options, turns the pack off, and on again. */
	private static void menu(String pack) {
		video();
		shot("menu-video");
		// Places in a window of 960 x 531 GUI pixels: the render distance, "Apply", and then the pages.
		click(750, 65);
		shot("menu-video-changed");
		int[] distance = new int[1];
		STEPS.add((mc, t) -> {
			distance[0] = mc.options.renderDistance().get();
			return true;
		});
		click(727, 514);
		STEPS.add((mc, t) -> {
			if (mc.options.renderDistance().get() == distance[0]) LOGGER.error("[testmod] the render distance was not applied");
			mc.options.renderDistance().set(distance[0]);
			mc.options.save();
			return true;
		});
		// "Fullscreen" makes the resolutions available. "Undo" follows before anything is applied.
		click(722, 146);
		click(722, 164);
		shot("menu-video-list");
		click(5, 5);
		click(657, 514);
		click(190, 86);
		shot("menu-video-quality");
		click(190, 106);
		shot("menu-video-details");
		STEPS.add((mc, t) -> {
			"cloud".chars().forEach(c -> mc.screen.charTyped((char) c, 0));
			return true;
		});
		wait(3);
		shot("menu-video-search");
		click(160, 514);
		shot("menu-video-hidden");
		click(160, 514);
		click(650, 41);
		shot("menu-packs");
		press("Pack Options...");
		shot("menu-options");
		press("Done");
		press("No Shader Pack");
		world("menu-pack-off");
		video();
		click(650, 41);
		press(pack);
		world("menu-pack-on");
	}

	private static void video() {
		STEPS.add((mc, t) -> {
			// The settings need a parent that has been shown.
			mc.setScreen(new PauseScreen(true));
			mc.setScreen(new VideoSettingsScreen(mc.screen, mc.options));
			return true;
		});
		wait(10);
	}

	private static void world(String name) {
		STEPS.add((mc, t) -> {
			mc.setScreen(null);
			return true;
		});
		wait(20);
		terrain();
		shot(name);
	}

	/** Clicks into the open screen, in GUI pixels. */
	private static void click(int x, int y) {
		STEPS.add((mc, t) -> {
			if (!mc.screen.mouseClicked(x, y, 0)) LOGGER.error("[testmod] nothing to click at {}, {}", x, y);
			else mc.screen.mouseReleased(x, y, 0);
			return true;
		});
		wait(10);
	}

	static void press(String label) {
		STEPS.add((mc, t) -> {
			for (var child : mc.screen.children()) {
				if (child instanceof Button button && button.active && button.getMessage().getString().equals(label)) {
					button.onPress();
					return true;
				}
			}
			LOGGER.error("[testmod] there is no button {}", label);
			return true;
		});
		wait(10);
	}

	private static void dimension(String name, int x, int y, int z) {
		commands("execute in minecraft:" + name + " run tp @s " + x + " " + y + " " + z + " 90 20", "fill ~-2 ~-1 ~-2 ~2 ~4 ~2 minecraft:air",
			"execute in minecraft:" + name + " run setblock " + x + " " + (y - 1) + " " + z + " minecraft:glass");
		STEPS.add((mc, t) -> mc.level.dimension().location().getPath().equals(name) && mc.screen == null);
		wait(40);
		terrain();
		shot(name);
	}

	/** Everything that recreates the swapchain or all textures while the game is running. */
	private static void window() {
		STEPS.add((mc, t) -> {
			mc.gameRenderer.shutdownEffect();
			mc.options.graphicsMode().set(GraphicsStatus.FANCY);
			mc.levelRenderer.allChanged();
			GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 1280, 720);
			return true;
		});
		wait(20);
		terrain();
		shot("resized");
		windowShot("resized-window");
		STEPS.add((mc, t) -> {
			GLFW.glfwIconifyWindow(mc.getWindow().getWindow());
			return true;
		});
		wait(20);
		STEPS.add((mc, t) -> {
			// Restoring must not activate the window.
			if (Util.getPlatform() == Util.OS.WINDOWS) User32.INSTANCE.ShowWindow(handle(mc), WinUser.SW_SHOWNOACTIVATE);
			else GLFW.glfwRestoreWindow(mc.getWindow().getWindow());
			mc.options.enableVsync().set(true);
			return true;
		});
		wait(20);
		STEPS.add((mc, t) -> {
			mc.options.enableVsync().set(false);
			mc.reloadResourcePacks();
			return true;
		});
		STEPS.add((mc, t) -> t > 20 && mc.getOverlay() == null);
		STEPS.add((mc, t) -> {
			mc.options.renderDistance().set(6);
			return true;
		});
		wait(20);
		terrain();
		shot("reloaded");
		windowShot("reloaded-window");
		// On Windows this would switch the mode of the real display, even from a hidden desktop.
		if (Util.getPlatform() == Util.OS.WINDOWS) return;
		for (String name : new String[] {"fullscreen", "windowed-again"}) {
			STEPS.add((mc, t) -> {
				mc.getWindow().toggleFullScreen();
				return true;
			});
			wait(20);
			windowShot(name);
		}
	}

	private static WinDef.HWND handle(Minecraft mc) {
		return new WinDef.HWND(new Pointer(GLFWNativeWin32.glfwGetWin32Window(mc.getWindow().getWindow())));
	}

	/** Saves the image handed to the window, unlike {@link #shot}, which reads the game's own render target. */
	private static void windowShot(String name) {
		STEPS.add((mc, t) -> {
			presented = OUT.resolve(name + ".png");
			return true;
		});
		wait(5);
	}

	static void shot(String name) {
		STEPS.add((mc, t) -> {
			save(mc, name);
			return true;
		});
	}

	static void save(Minecraft mc, String name) {
		try (NativeImage image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
			Files.createDirectories(OUT);
			image.writeToFile(OUT.resolve(name + ".png"));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		LOGGER.info("[testmod] screenshot {}", name);
	}

	static void commands(String... commands) {
		STEPS.add((mc, t) -> {
			MinecraftServer server = mc.getSingleplayerServer();
			var player = server.getPlayerList().getPlayers().get(0);
			server.execute(() -> {
				for (String command : commands) {
					server.getCommands().performPrefixedCommand(player.createCommandSourceStack().withPermission(4).withSuppressedOutput(), command);
				}
			});
			return true;
		});
		wait(20);
	}

	static void step(Step step) {
		STEPS.add(step);
	}

	/** Also waits for a few frames, because a software renderer needs several ticks for one. */
	static void waitFrames(int count) {
		int[] start = new int[1];
		STEPS.add((mc, t) -> {
			if (t == 0) start[0] = presentedFrames;
			return t >= count && presentedFrames >= start[0] + 3;
		});
	}

	static void wait(int count) {
		STEPS.add((mc, t) -> t >= count);
	}

	/** Waits until no more chunks arrive and the visible terrain has stopped changing. */
	static void terrain() {
		int[] quiet = {0};
		int[] loaded = {0};
		STEPS.add((mc, t) -> {
			int chunks = mc.level.getChunkSource().getLoadedChunksCount();
			boolean arriving = chunks != loaded[0];
			loaded[0] = chunks;
			quiet[0] = !arriving && mc.levelRenderer.hasRenderedAllChunks() && mc.levelRenderer.getChunkRenderDispatcher().isQueueEmpty() ? quiet[0] + 1 : 0;
			if (t > LOADING_TIMEOUT) LOGGER.warn("[testmod] terrain did not settle");
			return quiet[0] > 40 || t > LOADING_TIMEOUT;
		});
	}

	/** Turns the camera once around every four seconds, so that the visible sections keep changing. */
	private static void turning(boolean on) {
		STEPS.add((mc, t) -> {
			turning = on ? 4.5F : 0;
			return true;
		});
	}

	private static final long[] blockTicks = new long[4096];
	private static int blockTickCount;
	/** Processor time of the main thread, which waiting for the graphics card does not add to. */
	private static long processorStart;

	/** How long all blocks that work took in one tick of the client. */
	public static void blocksTicked(long nanos) {
		if (measuring && blockTickCount < blockTicks.length) blockTicks[blockTickCount++] = nanos;
	}

	static void measure(String name) {
		if (SECONDS <= 0) return;
		STEPS.add((mc, t) -> {
			if (t == 0) {
				frameCount = 0;
				blockTickCount = 0;
				lastFrame = 0;
				processorStart = ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
				measuring = true;
			}
			if (t < SECONDS * 20) return false;
			measuring = false;
			double processor = (ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime() - processorStart) / 1e6 / Math.max(1, frameCount);
			long[] sorted = Arrays.copyOf(frames, frameCount);
			Arrays.sort(sorted);
			double total = Arrays.stream(sorted).sum() / 1e9;
			long[] ticks = Arrays.copyOf(blockTicks, blockTickCount);
			Arrays.sort(ticks);
			String line = String.format(Locale.ROOT, "%s: %.1f fps average, %.2f ms median, %.2f ms 99th percentile, %d frames, blocks tick %.2f ms median, %.2f ms processor per frame, sections %s",
				name, frameCount / total, sorted[frameCount / 2] / 1e6, sorted[(int) (frameCount * 0.99)] / 1e6, frameCount,
				ticks.length == 0 ? 0 : ticks[ticks.length / 2] / 1e6, processor,
				mc.levelRenderer.getChunkStatistics());
			results.append(line).append('\n');
			LOGGER.info("[testmod] {}", line);
			return true;
		});
	}

	public static void frame() {
		presentedFrames++;
		if (!measuring) return;
		long now = System.nanoTime();
		if (lastFrame != 0) {
			if (frameCount == frames.length) frames = Arrays.copyOf(frames, frames.length * 2);
			frames[frameCount++] = now - lastFrame;
		}
		lastFrame = now;
	}

	public static void tick(Minecraft mc) {
		if (step > STEPS.size()) return;
		if (turning != 0) mc.player.turn(turning / 0.15, 0);
		try {
			if (step == STEPS.size()) {
				Files.createDirectories(OUT);
				Files.writeString(OUT.resolve("results.txt"), results);
				LOGGER.info("[testmod] finished");
				step++;
				mc.stop();
				return;
			}
			if (STEPS.get(step).run(mc, ticks)) {
				step++;
				ticks = 0;
			} else {
				ticks++;
			}
		} catch (Exception e) {
			throw new IllegalStateException("Test step " + step + " failed", e);
		}
	}
}
