package io.github.fernsehheft.pyroclast.testmod;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.core.gl.VkGl;
import io.github.fernsehheft.pyroclast.mc1201.hud.HudParts;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Measures what the game's HUD and the overlays of mods cost the processor, while standing, turning and walking. */
public final class HudScenes {
	private static final boolean PYROCLAST = FabricLoader.getInstance().isModLoaded("pyroclast");
	private static final int FRAMES = Integer.getInteger("testmod.hudFrames", 300);
	private static final int ROUNDS = Integer.getInteger("testmod.hudRounds", 2);

	private static final boolean HUD = Boolean.getBoolean("testmod.hud");
	/** The scene to save pictures of in the next frame, or null. */
	public static String compare;
	private static boolean measuring;
	private static long started;
	private static long begun;
	private static long duration;
	private static int drawsBefore;
	private static int count;
	private static final long[] nanos = new long[FRAMES];
	private static final long[] draws = new long[FRAMES];

	private HudScenes() {}

	static void plan() {
		TestDriver.commands("gamemode survival @s", "difficulty peaceful", "effect give @s speed 1000 0", "effect give @s haste 1000", "effect give @s absorption 1000 4",
			"give @s diamond_pickaxe", "give @s bread 12", "give @s stone 64", "give @s clock", "give @s compass", "give @s shulker_box",
			"item replace entity @s armor.chest with diamond_chestplate", "item replace entity @s weapon.offhand with shield",
			"scoreboard objectives add side dummy \"Sidebar\"", "scoreboard objectives setdisplay sidebar side", "scoreboard objectives setdisplay list side",
			"scoreboard players set One side 1", "scoreboard players set Two side 2", "scoreboard players set Three side 3", "scoreboard players set Four side 4",
			"bossbar add bar \"Boss\"", "bossbar set bar players @a", "bossbar set bar value 40", "xp add @s 7 levels", "tp @s ~ ~ ~ 0 40");
		TestDriver.wait(200);
		TestDriver.terrain();
		scene("standing", 0, false);
		scene("turning", 2, false);
		scene("walking", 1, true);
		if (!PYROCLAST) return;
		picture("chat", mc -> mc.setScreen(new ChatScreen("Text")), mc -> mc.setScreen(null));
		picture("players", mc -> mc.options.keyPlayerList.setDown(true), mc -> mc.options.keyPlayerList.setDown(false));
		// Shows numbers that change all the time, so its pictures are only for looking at.
		picture("debug", mc -> mc.options.renderDebug = true, mc -> mc.options.renderDebug = false);
	}

	/** Compares pictures of a state of the HUD without measuring it. */
	private static void picture(String name, Consumer<Minecraft> on, Consumer<Minecraft> off) {
		TestDriver.step((mc, t) -> {
			on.accept(mc);
			return true;
		});
		TestDriver.wait(60);
		save(name);
		TestDriver.step((mc, t) -> {
			off.accept(mc);
			return true;
		});
	}

	private static void save(String name) {
		TestDriver.step((mc, t) -> {
			if (t == 0) compare = name;
			return compare == null;
		});
	}

	/** Measures with and without reuse in turns, so that both have the same conditions. */
	private static void scene(String name, float turn, boolean walk) {
		TestDriver.step((mc, t) -> {
			TestDriver.turning = turn;
			mc.options.keyUp.setDown(walk);
			mc.gui.getChat().addMessage(Component.literal("A line of chat for the scene " + name));
			mc.gui.getChat().addMessage(Component.literal("And another one, which is a little longer than the first"));
			return true;
		});
		TestDriver.wait(20);
		for (int round = 0; round < (PYROCLAST ? ROUNDS : 1); round++) {
			if (PYROCLAST) measure(name + "-plain", false);
			measure(name + (PYROCLAST ? "-reused" : ""), true);
		}
		if (PYROCLAST) save(name);
		else TestDriver.shot("hud-" + name);
		TestDriver.step((mc, t) -> {
			TestDriver.turning = 0;
			mc.options.keyUp.setDown(false);
			return true;
		});
	}

	private static void reuse(boolean on) {
		TestDriver.step((mc, t) -> {
			try {
				Pyroclast.reuse(on);
			} catch (LinkageError e) {
				// An older version is tested, which has no such switch.
				TestDriver.LOGGER.info("[testmod] no switch: {}", e.toString());
			}
			return true;
		});
	}

	private static void measure(String name, boolean reuse) {
		if (PYROCLAST) reuse(reuse);
		TestDriver.waitFrames(3);
		TestDriver.step((mc, t) -> {
			if (t == 0) {
				count = 0;
				measuring = true;
			}
			return !measuring;
		});
		TestDriver.step((mc, t) -> {
			Arrays.sort(nanos);
			TestDriver.LOGGER.info(String.format(Locale.ROOT, "[testmod] hud-%s: %.3f ms average, %.3f ms median, %.3f ms 90th percentile, %.1f draws, %.1f frames per second", name,
				Arrays.stream(nanos).average().orElse(0) / 1e6, nanos[FRAMES / 2] / 1e6, nanos[FRAMES * 9 / 10] / 1e6, Arrays.stream(draws).average().orElse(0), FRAMES * 1e9 / duration));
			if (PYROCLAST && reuse) TestDriver.LOGGER.info("[testmod] {}", Pyroclast.report());
			return true;
		});
	}

	/** Draws something that stays in place in the world, like the waypoints of map mods. */
	public static void label(Minecraft mc, GuiGraphics graphics) {
		if (!HUD) return;
		double angle = Math.toRadians(Mth.wrapDegrees(30 - mc.gameRenderer.getMainCamera().getYRot()));
		if (Math.abs(angle) > 1) return;
		int height = graphics.guiHeight();
		graphics.pose().pushPose();
		graphics.pose().translate(graphics.guiWidth() / 2.0 + Math.tan(angle) * height / 2 / Math.tan(Math.toRadians(35)), height / 4.0, 0);
		graphics.drawString(mc.font, "Waypoint", 0, 0, -1);
		graphics.pose().popPose();
	}

	/** Draws the HUD of one frame several times over the same picture of the world, and saves it when reused and when not. */
	public static void compare(Minecraft mc, Runnable hud) {
		RenderTarget screen = mc.getMainRenderTarget();
		TextureTarget world = new TextureTarget(screen.width, screen.height, false, Minecraft.ON_OSX);
		copy(screen, world);
		// The first time may bring everything up to date, so that the second one only repeats.
		Pyroclast.reuse(true);
		screen.bindWrite(true);
		hud.run();
		for (boolean reuse : new boolean[] {true, false}) {
			copy(world, screen);
			screen.bindWrite(true);
			RenderSystem.clear(256, Minecraft.ON_OSX);
			Pyroclast.reuse(reuse);
			hud.run();
			TestDriver.save(mc, "hud-" + compare + (reuse ? "" : "-plain"));
		}
		Pyroclast.reuse(true);
		screen.bindWrite(true);
		world.destroyBuffers();
		compare = null;
	}

	private static void copy(RenderTarget from, RenderTarget to) {
		GlStateManager._glBindFramebuffer(36008, from.frameBufferId);
		GlStateManager._glBindFramebuffer(36009, to.frameBufferId);
		GlStateManager._glBlitFrameBuffer(0, 0, from.width, from.height, 0, 0, to.width, to.height, 16384, 9728);
	}

	public static void before(Minecraft mc) {
		if (!measuring) return;
		if (count == 0) begun = System.nanoTime();
		if (PYROCLAST) drawsBefore = Pyroclast.draws();
		started = System.nanoTime();
	}

	public static void after() {
		if (!measuring) return;
		nanos[count] = System.nanoTime() - started;
		draws[count] = PYROCLAST ? Pyroclast.draws() - drawsBefore : 0;
		if (++count < FRAMES) return;
		duration = System.nanoTime() - begun;
		measuring = false;
	}

	/** Apart, because these classes are missing when the game draws with OpenGL. */
	private static final class Pyroclast {
		static int draws() {
			return VkGl.draws();
		}

		static void reuse(boolean on) {
			Shortcut.REUSE_HUD.setEnabled(on);
		}

		static String report() {
			return HudParts.report();
		}
	}
}
