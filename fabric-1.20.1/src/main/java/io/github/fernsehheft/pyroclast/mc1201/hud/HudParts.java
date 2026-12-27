package io.github.fernsehheft.pyroclast.mc1201.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.core.gl.DrawList;
import io.github.fernsehheft.pyroclast.core.gl.GlState;
import io.github.fernsehheft.pyroclast.core.gl.VkGl;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import io.github.fernsehheft.pyroclast.mc1201.entity.GroupingSource;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws parts of the HUD again from a {@link DrawList} instead of running their code in every frame.
 *
 * <p>A part is a method that the game's HUD calls, code of another mod that is injected there, or a listener for
 * Fabric's HUD event. {@link HudWeaver} puts {@link #begin} and {@link #end} around each. The code of a part runs again
 * after every tick of the client and after every key press, because that is when what it shows can have changed. Parts
 * that turn out to move in between run up to {@value #SMOOTH_PER_SECOND} times a second, and parts that follow
 * the world, such as waypoints, in every frame while the camera turns. Code that draws nothing always runs, because it
 * may do something else.
 */
public final class HudParts {
	private static final int SMOOTH_PER_SECOND = 60;
	private static final long SMOOTH_NANOS = 1_000_000_000L / SMOOTH_PER_SECOND;
	/** Also bounds the age while the game is paused and has no ticks. */
	private static final long MAX_NANOS = 100_000_000L;
	/** With frames that are longer than this, nearly every one comes after a tick and needs new draws. */
	private static final long SLOW_FRAME_NANOS = 35_000_000L;
	/** How often to look whether parts that changed in every frame still do. */
	private static final long PROBE_NANOS = 250_000_000L;
	private static final long FOLLOWING_NANOS = 2_000_000_000L;
	private static final long LONGEST_RETRY_NANOS = 5_000_000_000L;
	/**
	 * Something fixed in the world moves on the screen by at least this part of the screen's height for each radian that the
	 * camera turns, even with the widest field of view. The letters around a round minimap move less.
	 */
	private static final float WORLD_MOTION = 0.25F;

	/** Mods that count how often their HUD code runs, for example to show the frame rate. Players can add more in the config. */
	private static final List<String> EVERY_FRAME = List.of("minecrafthq-client");

	private static final class Part {
		final String name;
		DrawList list = new DrawList();
		DrawList next = new DrawList();
		boolean valid;
		long recordedAt;
		int tick;
		int inputs;
		float yaw;
		float pitch;
		/** One bit per recording, the latest first: whether it differed from the one before. */
		int history;
		long followsUntil;
		long liveUntil;
		int failures;
		int lastFrame;
		boolean disabled;
		/** Where the part was drawn. Code before it can move it. */
		final Matrix4f pose = new Matrix4f();

		// What the code leaves behind for the code that comes after it.
		ShaderInstance shader;
		final float[] color = new float[4];
		final int[] textures = new int[3];

		int repeats;
		int recordings;
		int lives;
		String lastProblem;
		String lastDifference;

		Part(String name) {
			this.name = name;
			// Mixin names injected methods after the mod they are from.
			if (everyFrame().anyMatch(mod -> name.contains("$" + mod + "$"))) disable(this, "its mod is listed to run in every frame");
		}

		boolean isChanging() {
			return Integer.bitCount(history & 7) >= 2;
		}
	}

	private static final Map<String, Part> PARTS = new HashMap<>();
	private static GuiGraphics graphics;
	/** The part that is being recorded, or null. */
	private static Part open;
	private static PoseStack.Pose openPose;
	private static int frame;
	private static long now;
	private static long frameNanos;
	private static int tick;
	private static int inputs;
	private static float yaw;
	private static float pitch;

	private HudParts() {}

	/** Mods, by id or by the start of a class name, whose code is never left out. */
	private static Stream<String> everyFrame() {
		return Stream.concat(EVERY_FRAME.stream(), EngineOptions.hudEveryFrame.stream());
	}

	/** Whether code of this class has to run in every frame. */
	static boolean runsEveryFrame(String className) {
		String file = className.replace('.', '/') + ".class";
		return everyFrame().anyMatch(mod -> className.startsWith(mod)
			|| FabricLoader.getInstance().getModContainer(mod).flatMap(container -> container.findPath(file)).isPresent());
	}

	/** A key or a mouse button was used, which may show in the HUD at once. */
	public static void inputHappened() {
		inputs++;
	}

	/** Draws the HUD, with parts reused where possible. */
	public static void frame(GuiGraphics graphics, Runnable render) {
		if (!Shortcut.REUSE_HUD.isEnabled() || HudParts.graphics != null) {
			render.run();
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		HudParts.graphics = graphics;
		frame++;
		long time = System.nanoTime();
		frameNanos = (frameNanos * 7 + Math.min(time - now, MAX_NANOS)) / 8;
		now = time;
		tick = minecraft.gui.getGuiTicks();
		Camera camera = minecraft.gameRenderer.getMainCamera();
		yaw = camera.getYRot();
		pitch = camera.getXRot();
		VkGl.markQuadIndices(RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS).name);
		try {
			render.run();
		} finally {
			// Code that ended with an exception has not reached its end.
			if (open != null) {
				open.next.end();
				fail(open, "it was interrupted");
				open = null;
			}
			HudParts.graphics = null;
		}
	}

	/** Called at the start of a part. Returns false if its code can be left out. */
	public static boolean begin(String name) {
		if (graphics == null || open != null) return true;
		Part part = PARTS.computeIfAbsent(name, Part::new);
		if (part.disabled) return true;
		if (part.lastFrame == frame) {
			// Two calls in a frame can be for different things.
			disable(part, "it is drawn several times in a frame");
			return true;
		}
		part.lastFrame = frame;
		flush();
		boolean sameTick = part.tick == tick && part.inputs == inputs;
		boolean turned = part.yaw != yaw || part.pitch != pitch;
		boolean follows = turned && now < part.followsUntil;
		PoseStack.Pose pose = graphics.pose().last();
		// Code that draws nothing may do something else, such as preparing what comes after it.
		boolean draws = part.list.size() > 0;
		if (part.valid && draws && sameTick && !follows && part.pose.equals(pose.pose()) && now - part.recordedAt < (part.isChanging() ? SMOOTH_NANOS : MAX_NANOS) && part.list.isUsable()) {
			part.list.repeat();
			restore(part);
			part.repeats++;
			return false;
		}
		// Recording is not worth it if the next frame needs new draws anyway.
		boolean shortLived = !draws || frameNanos > SLOW_FRAME_NANOS || part.isChanging() && frameNanos * 3 / 2 > SMOOTH_NANOS || follows;
		if (now < part.liveUntil || part.valid && shortLived && now - part.recordedAt < PROBE_NANOS) {
			part.lives++;
			return true;
		}
		open = part;
		openPose = pose;
		part.pose.set(pose.pose());
		part.next.begin();
		return true;
	}

	/** Called at the end of a part, if its code ran. */
	public static void end(String name) {
		end(name, false);
	}

	/** The end of an injected method, which can also cancel the method that it is injected into. Mixin leaves out {@code info} if the code ignores it. */
	public static void end(String name, CallbackInfo info) {
		end(name, info != null && info.isCancelled());
	}

	private static void end(String name, boolean cancelled) {
		Part part = open;
		if (part == null || !part.name.equals(name)) return;
		flush();
		part.next.end();
		open = null;
		part.recordings++;
		if (graphics.pose().last() != openPose || !openPose.pose().equals(part.pose)) {
			disable(part, "it moves what comes after it");
			return;
		}
		if (cancelled || part.next.problem() != null) {
			fail(part, cancelled ? "it cancels the code after it" : part.next.problem());
			return;
		}
		part.failures = 0;
		if (part.valid) {
			String difference = part.next.difference(part.list);
			boolean changed = difference != null;
			if (changed) part.lastDifference = difference;
			part.history = part.history << 1 | (changed ? 1 : 0);
			double angle = Math.toRadians(Math.hypot(Math.IEEEremainder(yaw - part.yaw, 360), pitch - part.pitch));
			if (changed && angle > 0.002 && part.next.movedSince(part.list) > angle * WORLD_MOTION * graphics.guiHeight()) part.followsUntil = now + FOLLOWING_NANOS;
		}
		DrawList old = part.list;
		part.list = part.next;
		part.next = old;
		part.valid = true;
		part.recordedAt = now;
		part.tick = tick;
		part.inputs = inputs;
		part.yaw = yaw;
		part.pitch = pitch;
		part.shader = RenderSystem.getShader();
		System.arraycopy(RenderSystem.getShaderColor(), 0, part.color, 0, 4);
		for (int i = 0; i < part.textures.length; i++) part.textures[i] = RenderSystem.getShaderTexture(i);
	}

	private static void fail(Part part, String reason) {
		part.valid = false;
		part.lastProblem = reason;
		// Loading a letter or a picture spoils a single recording. Everything else will not go away soon.
		if (part.failures++ > 1) part.liveUntil = now + Math.min(LONGEST_RETRY_NANOS, MAX_NANOS << Math.min(part.failures, 8));
	}

	private static void disable(Part part, String reason) {
		part.disabled = true;
		part.valid = false;
		part.lastProblem = reason;
	}

	/** What is waiting in the game's buffers belongs to the code before. */
	private static void flush() {
		if (((GroupingSource) graphics.bufferSource()).pyroclast$hasWaiting()) graphics.bufferSource().endBatch();
	}

	/** Leaves the same state as the code of the part would. */
	private static void restore(Part part) {
		GlState state = part.list.after();
		if (!state.equals(GlState.current())) {
			if (state.blend) RenderSystem.enableBlend();
			else RenderSystem.disableBlend();
			RenderSystem.blendFuncSeparate(state.srcRgb, state.dstRgb, state.srcAlpha, state.dstAlpha);
			if (state.depthTest) RenderSystem.enableDepthTest();
			else RenderSystem.disableDepthTest();
			RenderSystem.depthMask(state.depthMask);
			RenderSystem.depthFunc(state.depthFunction);
			if (state.cull) RenderSystem.enableCull();
			else RenderSystem.disableCull();
			if (state.scissorTest) RenderSystem.enableScissor(state.scissor(0), state.scissor(1), state.scissor(2), state.scissor(3));
			else RenderSystem.disableScissor();
			RenderSystem.colorMask((state.colorMask & 1) != 0, (state.colorMask & 2) != 0, (state.colorMask & 4) != 0, (state.colorMask & 8) != 0);
		}
		if (part.shader != RenderSystem.getShader()) RenderSystem.setShader(() -> part.shader);
		RenderSystem.setShaderColor(part.color[0], part.color[1], part.color[2], part.color[3]);
		for (int i = 0; i < part.textures.length; i++) RenderSystem.setShaderTexture(i, part.textures[i]);
	}

	/** One line per part about what happened since the last call, for tests. */
	public static String report() {
		StringBuilder text = new StringBuilder("HUD parts, repeated / recorded / not recorded:");
		PARTS.values().stream().sorted((a, b) -> a.name.compareTo(b.name)).forEach(part -> {
			text.append(String.format(Locale.ROOT, "%n  hud %s: %d / %d / %d, %d draws%s%s%s", part.name, part.repeats, part.recordings, part.lives, part.list.size(),
				part.lastDifference == null ? "" : (part.isChanging() ? ", changing: " : ", changed: ") + part.lastDifference, now < part.followsUntil ? ", follows the camera" : "", part.lastProblem == null ? "" : ", problem: " + part.lastProblem));
			part.repeats = part.recordings = part.lives = 0;
			part.lastProblem = part.lastDifference = null;
		});
		return text.toString();
	}
}
