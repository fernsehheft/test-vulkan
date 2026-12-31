package io.github.fernsehheft.pyroclast.mc1201.shaders;

import io.github.fernsehheft.pyroclast.core.gl.GlPackSession;
import io.github.fernsehheft.pyroclast.core.gl.Gpu;
import io.github.fernsehheft.pyroclast.core.shaderpack.PackLibrary;
import io.github.fernsehheft.pyroclast.core.shaderpack.PackMacros;
import io.github.fernsehheft.pyroclast.core.shaderpack.ShaderPack;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4fc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Loads the shader pack that the player has chosen, and leads it through each frame. */
public final class Shaders {
	private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
	private static final int MINECRAFT = 12001;

	/** What the game is drawing, where its programs do not tell. */
	public enum Stage { WORLD, SKY, CLOUDS, WEATHER, BORDER, HAND, SHADOW }

	public static Stage stage = Stage.WORLD;

	private static GlPackSession session;
	private static PackLibrary library;
	/** The choice has changed since the last frame. */
	private static boolean changed = true;
	private static long lastFrame;

	private Shaders() {}

	public static PackLibrary library() {
		if (library == null) library = new PackLibrary(FabricLoader.getInstance().getGameDir());
		return library;
	}

	public static Map<String, String> macros() {
		return PackMacros.create(Gpu.context(), MINECRAFT);
	}

	/** Chooses a pack; it is loaded with the next frame of the world. */
	public static void select(String name, boolean enabled) {
		library().select(name, enabled);
		changed = true;
	}

	/** Loads the pack again from its files. */
	public static void reload() {
		changed = true;
	}

	/** Whether the world is drawn by a pack. */
	public static boolean isActive() {
		return session != null;
	}

	/** Whether a frame had to do without the pack. */
	private static boolean waited;

	public static boolean isDrawing() {
		return session != null && GlPackSession.isDrawing();
	}

	static String dimension() {
		return Minecraft.getInstance().level.dimension().location().toString();
	}

	/** Called before each frame of the world. */
	public static void beforeFrame() {
		if (!changed) return;
		changed = false;
		Minecraft mc = Minecraft.getInstance();
		PackLibrary packs = library();
		boolean before = isActive();
		try {
			ShaderPack pack = packs.isEnabled() && packs.names().contains(packs.selected()) ? packs.open(packs.selected(), macros()) : null;
			BlockIds.load(pack);
			use(null);
			if (pack != null) {
				long start = System.nanoTime();
				use(pack);
				GameValues.load(pack);
				LOGGER.info("Loaded shader pack {} in {} ms", pack.name, (System.nanoTime() - start) / 1_000_000);
			}
		} catch (Exception e) {
			fail(packs.selected(), e);
		}
		// The meshes of the terrain contain the block numbers of the pack.
		if (before || isActive()) mc.levelRenderer.allChanged();
	}

	private static void use(ShaderPack pack) {
		if (session != null) session.close();
		session = null;
		if (pack == null) return;
		GlPackSession next = new GlPackSession(pack, new PackPrograms(pack));
		GameValues.constants(next.values);
		try {
			next.prepare(dimension());
		} catch (RuntimeException e) {
			next.close();
			throw e;
		}
		session = next;
	}

	/** Goes on without a pack. */
	private static void fail(String name, Exception e) {
		LOGGER.error("Shader pack {} does not work", name, e);
		BlockIds.load(null);
		use(null);
		String message = String.valueOf(e.getMessage()).lines().findFirst().orElse("");
		Minecraft.getInstance().gui.getChat().addMessage(Component.literal("Pyroclast: the shader pack " + name + " does not work: "
				+ message.substring(0, Math.min(message.length(), 300))).withStyle(ChatFormatting.RED));
	}

	/** Draws what throws shadows. */
	public interface ShadowRenderer {
		void draw(GlPackSession session);
	}

	/** Starts a frame and draws the shadow map. */
	public static void begin(Camera camera, float partialTick, Matrix4fc modelView, Matrix4fc projection, float[] fogColor, ShadowRenderer shadow) {
		if (session == null) return;
		attempt(() -> {
			long now = System.nanoTime();
			double seconds = lastFrame == 0 ? 0.016 : Math.min((now - lastFrame) / 1e9, 1);
			lastFrame = now;
			session.values.modelView.set(modelView);
			session.values.projection.set(projection);
			GameValues.update(session.values, camera, partialTick, fogColor);
			if (!session.begin(dimension(), library().upscaling(), seconds, Minecraft.getInstance().level.getTimeOfDay(partialTick), fogColor[0], fogColor[1], fogColor[2])) {
				if (!waited) LOGGER.info("Shader pack {} waits, because another framebuffer is bound", session.pack.name);
				waited = true;
				return;
			}
			if (session.step().hasShadow()) {
				stage = Stage.SHADOW;
				session.step().beginShadow();
				shadow.draw(session);
				session.step().endShadow();
			}
			stage = Stage.WORLD;
			session.step().beginGeometry();
		});
	}

	/** Called when everything opaque except the hand is drawn. */
	public static void beforeTranslucent(Runnable hand) {
		if (!isDrawing()) return;
		attempt(() -> {
			session.step().beforeHand();
			stage = Stage.HAND;
			session.step().hand(true);
			hand.run();
			session.step().hand(false);
			stage = Stage.WORLD;
			session.step().beforeTranslucent();
		});
	}

	public static void finish() {
		if (isDrawing()) attempt(session::finish);
	}

	private static void attempt(Runnable work) {
		try {
			work.run();
		} catch (RuntimeException e) {
			stage = Stage.WORLD;
			fail(session.pack.name, e);
			Minecraft.getInstance().levelRenderer.allChanged();
		}
	}
}
