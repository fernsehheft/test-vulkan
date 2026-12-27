package io.github.fernsehheft.pyroclast.mc1201.debug;

import io.github.fernsehheft.pyroclast.core.MemoryLog;
import io.github.fernsehheft.pyroclast.core.entity.DataFetcher;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Frame;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Part;
import io.github.fernsehheft.pyroclast.mc1201.entity.DistantMachines;
import io.github.fernsehheft.pyroclast.mc1201.hud.HudParts;
import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;
import java.io.IOException;
import java.io.Writer;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shows on the screen where the time and the memory go, and writes the same to {@code logs/pyroclast-debug.txt}.
 *
 * <p>The render thread only adds up times. Another thread makes the text out of them once a second, and also looks which
 * mod is at work. Nothing of this runs while the display is hidden.
 */
public final class DebugDisplay {
	private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
	private static final String VERSION = FabricLoader.getInstance().getModContainer("pyroclast").map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("");
	/** Versions made for looking at these values show them from the start. */
	public static final boolean INITIALLY = VERSION.contains("-debug");
	private static final String NAME = "pyroclast debug display";

	private static final long WINDOW = 10_000_000_000L;
	private static final long TEXT_NANOS = 1_000_000_000L;
	private static final long FILE_NANOS = 10_000_000_000L;
	private static final long LOOK_NANOS = 20_000_000L;
	private static final int MODS_SHOWN = 9;
	private static final int LINE = 9;
	private static final int COLUMN = 62;
	private static final int WIDTH = 280;

	private static volatile boolean visible = Boolean.parseBoolean(System.getProperty("pyroclast.debugDisplay", String.valueOf(INITIALLY)));
	private static boolean started;
	private static Thread thread;
	private static volatile Thread renderThread;
	/** Columns are separated by tabs. */
	private static volatile List<String> lines = List.of("Pyroclast " + VERSION, "Collecting values...");
	private static final SwitchTest TEST = new SwitchTest();
	private static volatile String event;

	// Filled in by the render thread once a second.
	private static long collected;
	private static volatile Map<String, Long> memory = Map.of();
	private static volatile String scene = "";
	private static volatile boolean inWorld;

	private DebugDisplay() {}

	public static boolean isVisible() {
		return visible;
	}

	public static void setVisible(boolean on) {
		visible = on;
		FrameParts.setOn(on);
		if (on) LockSupport.unpark(thread);
	}

	/** Called after every frame, also while the display is hidden. */
	public static void afterFrame() {
		if (visible && !started) {
			started = true;
			renderThread = Thread.currentThread();
			thread = new Thread(DebugDisplay::run, "Pyroclast Debug Display");
			thread.setDaemon(true);
			thread.setPriority(Thread.MIN_PRIORITY + 1);
			FrameParts.setOn(true);
			thread.start();
		}
		FrameParts.endFrame();
	}

	/** A key was pressed together with F3. Returns whether it was one of ours. */
	public static boolean key(int key) {
		Minecraft minecraft = Minecraft.getInstance();
		if (key == GLFW.GLFW_KEY_K) {
			setVisible(!visible);
			return true;
		}
		SwitchTest.Switch which = key == GLFW.GLFW_KEY_J ? SwitchTest.Switch.HELPER_CORES : key == GLFW.GLFW_KEY_U ? SwitchTest.Switch.WAITING_BLOCKS : null;
		if (which == null || minecraft.player == null) return false;
		String now = which.label + ": " + (TEST.toggle(which, minecraft.player.position()) ? "on" : "off");
		minecraft.gui.setOverlayMessage(Component.literal(now), false);
		event = now;
		LOGGER.info("{} ({})", now, which.keys);
		return true;
	}

	static void frameEnded(Frame frame) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player != null) TEST.frame(frame, minecraft.player.position());
		if (frame.end - collected < TEXT_NANOS) return;
		collected = frame.end;
		inWorld = minecraft.level != null;
		memory = MemoryLog.values();
		if (minecraft.level == null) return;
		StringBuilder text = new StringBuilder();
		text.append(minecraft.getWindow().getWidth()).append('x').append(minecraft.getWindow().getHeight());
		text.append(", distance ").append(minecraft.options.getEffectiveRenderDistance());
		text.append(", ").append(minecraft.level.getEntityCount()).append(" entities");
		text.append(", shaders ").append(Shaders.isActive() ? Shaders.library().selected() : "off");
		scene = text.toString();
	}

	// ---- Drawing ----

	public static void draw(GuiGraphics graphics) {
		Minecraft minecraft = Minecraft.getInstance();
		// Menus would be hard to read on top of it.
		boolean menu = minecraft.screen != null && !(minecraft.screen instanceof ChatScreen);
		if (!visible || menu || minecraft.options.renderDebug || !HudParts.begin(NAME)) return;
		List<String> lines = DebugDisplay.lines;
		Font font = minecraft.font;
		double guiScale = minecraft.getWindow().getGuiScale();
		// As large as fits, but not larger than the rest of the HUD.
		int fits = Math.max(1, minecraft.getWindow().getHeight() / (lines.size() * LINE + 4));
		float scale = (float) (Math.min(Math.min(fits, guiScale), 2) / guiScale);
		graphics.pose().pushPose();
		graphics.pose().scale(scale, scale, 1);
		graphics.drawManaged(() -> {
			graphics.fill(0, 0, WIDTH, lines.size() * LINE + 3, 0xA0000000);
			int y = 2;
			for (String line : lines) {
				String[] columns = line.split("\t");
				int color = line.startsWith("#") ? 0xFF7FE3C4 : 0xFFFFFFFF;
				graphics.drawString(font, columns[0].startsWith("#") ? columns[0].substring(1) : columns[0], 3, y, color, false);
				for (int i = 1; i < columns.length; i++) {
					int right = WIDTH - 3 - (columns.length - 1 - i) * COLUMN;
					graphics.drawString(font, columns[i], right - font.width(columns[i]), y, color, false);
				}
				y += LINE;
			}
		});
		graphics.pose().popPose();
		HudParts.end(NAME);
	}

	// ---- The other thread ----

	private static final ModTimes mods = new ModTimes();
	private static long allocated;
	private static long allocatedAt;
	private static long collections;
	private static long collectionMillis;

	private static void run() {
		long textAt = System.nanoTime() + TEXT_NANOS;
		long fileAt = System.nanoTime() + FILE_NANOS;
		Path file = FabricLoader.getInstance().getGameDir().resolve("logs/pyroclast-debug.txt");
		try {
			Files.createDirectories(file.getParent());
			if (Files.exists(file)) Files.move(file, file.resolveSibling("pyroclast-debug-old.txt"), StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			LOGGER.warn("Could not keep the old {}", file, e);
		}
		try {
			while (true) {
				if (!visible) {
					mods.clear();
					LockSupport.park(DebugDisplay.class);
					continue;
				}
				// Not in step with the game, which would hit the same work every time.
				LockSupport.parkNanos(LOOK_NANOS / 2 + (long) (Math.random() * LOOK_NANOS));
				if (inWorld) mods.look(renderThread);
				long now = System.nanoTime();
				if (now - textAt < 0) continue;
				textAt = now + TEXT_NANOS;
				List<String> text = text(now);
				if (text == null) continue;
				lines = text;
				String happened = event;
				if (happened == null && now - fileAt < 0 || !inWorld) continue;
				event = null;
				fileAt = now + FILE_NANOS;
				write(file, text, happened);
			}
		} catch (RuntimeException | LinkageError e) {
			LOGGER.warn("The debug display stopped", e);
			lines = List.of("Pyroclast " + VERSION, "The debug display stopped, see the log");
		}
	}

	private static String ms(double value) {
		return String.format(Locale.ROOT, "%.2f", value);
	}

	private static String mb(long bytes) {
		return (bytes >> 20) + " MB";
	}

	private static List<String> text(long now) {
		Frame[] frames = FrameParts.since(now - WINDOW);
		if (frames.length < 5) return null;
		Frame[] slowest = frames.clone();
		Arrays.sort(slowest, Comparator.comparingDouble((Frame frame) -> frame.total).reversed());
		Frame[] slow = Arrays.copyOf(slowest, Math.max(1, frames.length / 100));
		Frame[] latest = FrameParts.since(now - TEXT_NANOS);
		double average = average(frames, frame -> frame.total);
		double slowAverage = average(slow, frame -> frame.total);
		double gpu = average(frames, frame -> frame.gpu);

		List<String> out = new ArrayList<>();
		out.add("#Pyroclast " + VERSION + "   F3+K hides this");
		out.add(String.format(Locale.ROOT, "FPS %.0f   average %.0f   slowest 1 %%: %.0f   lowest %.0f", latest.length == 0 ? 0 : 1000 / average(latest, frame -> frame.total),
			1000 / average, 1000 / slowAverage, 1000 / slowest[0].total));
		out.add(String.format(Locale.ROOT, "Limited by: %s", limit(frames, average)));
		out.add(String.format(Locale.ROOT, "Graphics card busy: %s ms of %s ms per frame", ms(gpu), ms(average)));
		out.add(String.format(Locale.ROOT, "Render thread had a core: %.0f of %.0f ms, slowest: %.0f of %.0f", average(frames, frame -> frame.worked), average,
			average(slow, frame -> frame.worked), slowAverage));
		out.add(stutters(frames, average));

		out.add("#ms per frame, last 10 s\taverage\tslowest 1 %");
		out.add("Whole frame\t" + ms(average) + "\t" + ms(slowAverage));
		for (Part part : FrameParts.PARTS) {
			int i = part.ordinal();
			out.add(part.label + "\t" + ms(average(frames, frame -> frame.parts[i])) + "\t" + ms(average(slow, frame -> frame.parts[i])));
		}

		out.add("#Mods, estimated\tms\tshare");
		int shown = 0;
		double working = 0;
		for (ModTimes.Share share : mods.mods()) {
			if (share.name().equals(ModTimes.WAITING)) continue;
			working += share.share();
			if (shown++ < MODS_SHOWN) out.add(shorten(share.name()) + "\t" + ms(share.share() * average) + "\t" + String.format(Locale.ROOT, "%.1f %%", share.share() * 100));
		}
		if (shown > MODS_SHOWN) out.add((shown - MODS_SHOWN) + " more mods, all together\t" + ms(working * average) + "\t" + String.format(Locale.ROOT, "%.1f %%", working * 100));

		String[] helpers = DistantMachines.helperStatus();
		out.add("#Helper Cores: " + (Shortcut.HELPER_CORES.isEnabled() ? "on" : "off") + ", helpers: " + DataFetcher.helpers());
		out.add("Tick: " + helpers[0]);
		out.add("Waited: " + helpers[1]);

		DistantMachines.Counts blocks = DistantMachines.counts();
		double ticks = Math.max(1, Arrays.stream(frames).mapToInt(frame -> frame.ticks).sum());
		double blockTime = average(frames, frame -> frame.parts[Part.BLOCK_TICKS.ordinal()] + frame.parts[Part.WAITING_BLOCKS.ordinal()]) * frames.length / ticks;
		out.add("#Working blocks: " + blocks.all() + (DistantMachines.enabled ? "" : " (none may wait)") + ", " + ms(blockTime) + " ms per tick");
		out.add(blocks.waiting() + " wait, " + blocks.close() + " close, " + blocks.tied() + " may not wait");
		out.addAll(Arrays.asList(TEST.text()));
		Frame last = frames[frames.length - 1];
		out.add("Drawn one by one: " + last.blockEntities + " (" + last.farBlockEntities + " far), draws: " + last.draws);

		out.add(String.format(Locale.ROOT, "Read from upload memory: %.1f KB per frame", average(frames, frame -> frame.uploadReads) / 1024));

		memory(out, now);
		out.add(scene);
		return out;
	}

	private static String shorten(String name) {
		return name.length() <= 26 ? name : name.substring(0, 24) + "...";
	}

	private static double average(Frame[] frames, java.util.function.ToDoubleFunction<Frame> value) {
		return Arrays.stream(frames).mapToDouble(value).average().orElse(0);
	}

	private static String limit(Frame[] frames, double average) {
		if (average(frames, frame -> frame.parts[Part.LIMIT.ordinal()]) > average * 0.1) return "the FPS limit in the settings";
		if (average(frames, frame -> frame.parts[Part.GPU_WAIT.ordinal()]) > average * 0.15) return "graphics card (or VSync)";
		return "processor";
	}

	private static boolean isStutter(Frame frame, double average) {
		return frame.total >= Math.max(average * 2.5, average + 10);
	}

	/** Frames that took much longer than usual, and what the last of them did. */
	private static String stutters(Frame[] frames, double average) {
		int count = 0;
		Frame last = null;
		for (Frame frame : frames) {
			if (!isStutter(frame, average)) continue;
			count++;
			last = frame;
		}
		if (last == null) return "Stutters: none in 10 s";
		int most = 0;
		for (int i = 1; i < last.parts.length; i++) if (last.parts[i] > last.parts[most]) most = i;
		return String.format(Locale.ROOT, "Stutters: %d, last %.0f ms: %s", count, last.total, FrameParts.PARTS[most].label);
	}

	private static void memory(List<String> out, long now) {
		Map<String, Long> memory = DebugDisplay.memory;
		if (memory.isEmpty()) return;
		out.add("#Memory");
		out.add("Java " + mb(memory.get("heap used")) + " of " + mb(Runtime.getRuntime().maxMemory()) + ", game in all " + mb(memory.getOrDefault("process", 0L)));
		out.add("Graphics card " + mb(memory.getOrDefault("Vulkan on the graphics card", 0L)) + " of " + mb(MemoryLog.cardLimit()) + ", in RAM "
			+ mb(memory.getOrDefault("Vulkan in main memory", 0L)));
		if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean threads) {
			long bytes = threads.getThreadAllocatedBytes(renderThread.getId());
			long perSecond = allocatedAt == 0 ? 0 : (long) ((bytes - allocated) / ((now - allocatedAt) / 1e9));
			allocated = bytes;
			allocatedAt = now;
			long count = 0;
			long millis = 0;
			for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
				count += Math.max(0, collector.getCollectionCount());
				millis += Math.max(0, collector.getCollectionTime());
			}
			out.add("New objects " + mb(perSecond) + "/s, clean-ups " + (count - collections) + " (" + (millis - collectionMillis) + " ms) in 1 s");
			collections = count;
			collectionMillis = millis;
		}
		if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean system) {
			out.add(String.format(Locale.ROOT, "Processor: game %.0f %%, PC %.0f %%, free RAM %s", Math.max(0, system.getProcessCpuLoad()) * 100, SystemLoad.percent(system),
				mb(system.getFreeMemorySize())));
		}
	}

	/** The slowest stutters since the last time, with everything that is known about them. */
	private static void describeStutters(StringBuilder out) {
		Frame[] frames = FrameParts.since(System.nanoTime() - WINDOW);
		double average = average(frames, frame -> frame.total);
		List<Frame> stutters = Arrays.stream(frames).filter(frame -> isStutter(frame, average)).sorted(Comparator.comparingDouble((Frame frame) -> frame.total).reversed()).limit(5).toList();
		if (stutters.isEmpty()) return;
		out.append("Slowest stutters of the last 10 s:\n");
		for (Frame frame : stutters) {
			out.append(String.format(Locale.ROOT, "  %.0f ms, %.1f s ago; had a core %.0f ms, memory clean-up %d ms, %.1f MB of new objects, %d ticks, graphics card %.1f ms%n    ", frame.total,
				(System.nanoTime() - frame.end) / 1e9, frame.worked, frame.cleanUp, frame.allocated / 1048576.0, frame.ticks, frame.gpu));
			for (Part part : FrameParts.PARTS) {
				float millis = frame.parts[part.ordinal()];
				if (millis >= 1) out.append(String.format(Locale.ROOT, "%s %.0f; ", part.label, millis));
			}
			out.append('\n');
			List<ModTimes.Share> seen = mods.during(frame.end - (long) (frame.total * 1e6), frame.end);
			for (ModTimes.Share share : seen.subList(0, Math.min(8, seen.size()))) out.append(String.format(Locale.ROOT, "    %3.0f %%  %s%n", share.share() * 100, share.name()));
		}
	}

	private static void write(Path file, List<String> text, String happened) {
		StringBuilder out = new StringBuilder("==== ").append(LocalTime.now().truncatedTo(ChronoUnit.SECONDS));
		if (happened != null) out.append("  ").append(happened);
		out.append('\n');
		for (String line : text) {
			String[] columns = line.split("\t");
			out.append(columns.length == 1 ? line : String.format(Locale.ROOT, "%-30s", columns[0]));
			for (int i = 1; i < columns.length; i++) out.append(String.format(Locale.ROOT, "%12s", columns[i]));
			out.append('\n');
		}
		out.append("Switches:");
		for (Shortcut shortcut : Shortcut.values()) out.append(' ').append(shortcut).append('=').append(shortcut.isEnabled());
		out.append(" waiting blocks=").append(DistantMachines.enabled);
		out.append("\nMemory in MB:");
		memory.forEach((name, bytes) -> out.append(' ').append(name).append(' ').append(bytes >> 20).append(','));
		out.append("\nMost seen in the code, of ").append(mods.size()).append(":\n");
		List<ModTimes.Share> places = mods.places();
		for (ModTimes.Share place : places.subList(0, Math.min(25, places.size()))) out.append(String.format(Locale.ROOT, "%5.1f %%  %s%n", place.share() * 100, place.name()));
		describeStutters(out);
		out.append('\n');
		try (Writer writer = Files.newBufferedWriter(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
			writer.write(out.toString());
		} catch (IOException e) {
			LOGGER.warn("Could not write {}", file, e);
		}
	}
}
