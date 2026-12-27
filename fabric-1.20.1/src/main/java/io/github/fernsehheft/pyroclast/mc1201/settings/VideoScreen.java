package io.github.fernsehheft.pyroclast.mc1201.settings;

import static io.github.fernsehheft.pyroclast.core.settings.Setting.Impact.*;

import com.mojang.blaze3d.pipeline.RenderTarget;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import io.github.fernsehheft.pyroclast.core.settings.SettingsMenu;
import io.github.fernsehheft.pyroclast.core.settings.Toggle;
import io.github.fernsehheft.pyroclast.core.settings.UpscalingSetting;
import io.github.fernsehheft.pyroclast.core.shaderpack.PackLibrary;
import io.github.fernsehheft.pyroclast.mc1201.debug.DebugDisplay;
import io.github.fernsehheft.pyroclast.mc1201.mixin.GameRendererAccessor;
import io.github.fernsehheft.pyroclast.mc1201.shaders.ShaderScreen;
import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;
import java.io.IOException;
import java.util.List;
import java.util.stream.IntStream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.GpuWarnlistManager;
import net.minecraft.client.renderer.PanoramaRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;

/** Takes the place of the game's own video settings. */
public final class VideoScreen extends Screen implements SettingsMenu.Host {
	private final Screen parent;
	private final SettingsMenu menu;
	/** Read from the disk when the screen opens, because the menu asks for the active pack in every frame. */
	private List<String> packs = List.of();
	private static final ResourceLocation BLUR = new ResourceLocation("shaders/post/blur.json");

	private final PanoramaRenderer panorama = new PanoramaRenderer(TitleScreen.CUBE_MAP);
	/** The effect that blurs the world, or null. */
	private PostChain blur;
	private boolean blurFailed;
	private GameSetting<GraphicsStatus> graphics;

	public VideoScreen(Screen parent) {
		super(Component.translatable("options.videoTitle"));
		this.parent = parent;
		String version = FabricLoader.getInstance().getModContainer("pyroclast").map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("");
		menu = new SettingsMenu("Pyroclast", version, this);
		pages(Minecraft.getInstance());
	}

	private void pages(Minecraft mc) {
		Options o = mc.options;
		Runnable textures = () -> {
			mc.updateMaxMipLevel(o.mipmapLevels().get());
			mc.delayTextureReload();
		};
		Runnable resize = mc::resizeDisplay;
		Runnable redraw = mc.levelRenderer::allChanged;
		graphics = GameSetting.of(o.graphicsMode(), null, MEDIUM, "", redraw);
		GameSetting<Boolean> fullscreen = GameSetting.of(o.fullscreen(), NONE, "Uses the whole screen.");
		menu.page("General",
				GameSetting.of(o.renderDistance(), HIGH, "How far you can see. Every step adds more chunks than the one before."),
				GameSetting.of(o.simulationDistance(), HIGH, "How far away animals, plants and machines still move and grow. This costs processor time, not graphics."),
				GameSetting.of(o.gamma(), NONE, "How bright dark places look."),
				null,
				GameSetting.of(o.guiScale(), null, NONE, "The size of menus, texts and the hotbar.", resize),
				fullscreen,
				new ResolutionSetting(mc.getWindow(), fullscreen),
				null,
				GameSetting.of(o.framerateLimit(), IntStream.rangeClosed(1, 26).mapToObj(i -> i * 10).toList(), NONE,
						"The most frames drawn per second. A limit keeps the graphics card cooler and quieter.", null),
				GameSetting.of(o.enableVsync(), NONE, "Waits for the monitor before showing a frame. This prevents torn pictures, but limits the FPS to the monitor's refresh rate."),
				null,
				GameSetting.of(o.bobView(), NONE, "Moves the view up and down while you walk."),
				GameSetting.of(o.attackIndicator(), NONE, "Where to show how far your weapon has recharged."),
				GameSetting.of(o.showAutosaveIndicator(), NONE, "Shows a note while the world is being saved."));
		menu.page("Quality",
				graphics,
				null,
				GameSetting.of(o.cloudStatus(), LOW, "How clouds are drawn."),
				GameSetting.of(o.particles(), MEDIUM, "How many particles there are, for example smoke and splashes."),
				GameSetting.of(o.ambientOcclusion(), LOW, "Soft shadows in corners and smooth light on blocks."),
				GameSetting.of(o.biomeBlendRadius(), LOW, "How softly the colors of grass and water change between biomes. Large values make chunks load more slowly."),
				GameSetting.of(o.mipmapLevels(), null, LOW, "Smaller versions of the textures for blocks far away, so that they do not flicker.", textures),
				null,
				new UpscalingSetting(Shaders.library()));
		menu.page("Details",
				GameSetting.of(o.entityDistanceScaling(), IntStream.rangeClosed(2, 20).mapToObj(i -> i / 4.0).toList(), MEDIUM,
						"How far away animals, monsters and items are still drawn.", null),
				GameSetting.of(o.entityShadows(), LOW, "Round shadows below animals, monsters and items."),
				GameSetting.of(o.prioritizeChunkUpdates(), LOW, ""),
				null,
				GameSetting.of(o.screenEffectScale(), NONE, ""),
				GameSetting.of(o.fovEffectScale(), GameSetting.PERCENTS, NONE, "", null),
				GameSetting.of(o.glintSpeed(), NONE, ""),
				GameSetting.of(o.glintStrength(), NONE, ""));
		menu.page("Engine",
				new Toggle("Skip Hidden Sides", HIGH, "Leaves out sides of blocks that point away from you. This relieves the graphics card. Chunks that are already loaded follow when they change. Switch it off if sides of blocks are missing.",
						() -> EngineOptions.skipHiddenSides, on -> EngineOptions.skipHiddenSides = on).withDefault(true),
				Shortcut.FAST_MODELS.setting(),
				Shortcut.GROUP_ENTITIES.setting(),
				Shortcut.FAST_MACHINES.setting(),
				Shortcut.HELPER_CORES.setting(),
				Shortcut.FAST_PARTICLES.setting(),
				Shortcut.REUSE_HUD.setting(),
				null,
				new Toggle("Debug Display", LOW, "Shows on the screen how long each part of a frame and each mod takes, how much memory is in use and what Helper Cores do. Also F3+K. The values go to logs/pyroclast-debug.txt too.",
						DebugDisplay::isVisible, DebugDisplay::setVisible).withDefault(DebugDisplay.INITIALLY));
		menu.link("Shader Packs", this::activePack, () -> mc.setScreen(new ShaderScreen(this)));
	}

	private String activePack() {
		PackLibrary library = Shaders.library();
		return library.isEnabled() && packs.contains(library.selected()) ? library.selected() : "";
	}

	/** Asks before the best graphics are switched on, if the game knows of problems with the graphics card. */
	@Override
	public void confirm(Runnable action) {
		GpuWarnlistManager warnings = minecraft.getGpuWarnlistManager();
		boolean wanted = graphics.isChanged() && graphics.value(graphics.index()) == GraphicsStatus.FABULOUS;
		if (!wanted || !warnings.willShowWarning()) {
			action.run();
			return;
		}
		Component name = Component.translatable("options.graphics.fabulous");
		minecraft.setScreen(new ConfirmScreen(yes -> {
			minecraft.setScreen(this);
			if (yes) warnings.dismissWarning();
			else graphics.undo();
			action.run();
		}, Component.translatable("options.graphics.warning.title"), Component.translatable("options.graphics.warning.message", name, name)));
	}

	@Override
	public void save() {
		minecraft.options.save();
		EngineOptions.save();
	}

	@Override
	public void close() {
		minecraft.setScreen(parent);
	}

	@Override
	public void clickSound() {
		minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1));
	}

	@Override
	public void narrate(String text) {
		minecraft.getNarrator().sayNow(text);
	}

	@Override
	public void onClose() {
		menu.done();
	}

	/** The menu brings its own dark areas, so the world behind it is only blurred. */
	private void updateBlur() {
		GameRenderer renderer = minecraft.gameRenderer;
		if (minecraft.level == null || blurFailed) return;
		if (menu.isHidden()) {
			endBlur();
		} else if (blur == null || renderer.currentEffect() != blur) {
			((GameRendererAccessor) renderer).pyroclast$loadEffect(BLUR);
			blur = renderer.currentEffect();
			blurFailed = blur == null || !endWithBlit(blur);
			if (blurFailed) endBlur();
		}
	}

	/**
	 * The blend mode of the last pass stays, and with that of "blur" the game would draw the dark edges of the HUD
	 * as an opaque picture over the world. Its other effects end with "blit", which avoids that. But "blit" leaves out
	 * what is transparent, such as the part of the sky that is only cleared, so the picture is made opaque before it.
	 */
	private boolean endWithBlit(PostChain effect) {
		RenderTarget main = minecraft.getMainRenderTarget();
		effect.addTempTarget("pyroclast", main.width, main.height);
		RenderTarget copy = effect.getTempTarget("pyroclast");
		try {
			// Copies the colors as they are, apart from the saturation, which is higher by default.
			effect.addPass("color_convolve", main, copy).getEffect().safeGetUniform("Saturation").set(1F);
			effect.addPass("blit", copy, main);
		} catch (IOException e) {
			return false;
		}
		// Gives the new passes their matrix.
		effect.resize(main.width, main.height);
		return true;
	}

	/** Goes back to the effect the game would show, such as the view of a creeper. */
	private void endBlur() {
		if (blur == null) return;
		if (minecraft.gameRenderer.currentEffect() == blur) {
			minecraft.gameRenderer.checkEntityPostEffect(minecraft.options.getCameraType().isFirstPerson() ? minecraft.getCameraEntity() : null);
		}
		blur = null;
	}

	@Override
	protected void init() {
		packs = Shaders.library().names();
		updateBlur();
	}

	@Override
	public void tick() {
		updateBlur();
	}

	@Override
	public void removed() {
		endBlur();
	}

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
		if (minecraft.level == null) panorama.render(partialTick, 1);
		super.render(graphics, mouseX, mouseY, partialTick);
		graphics.pose().pushPose();
		menu.draw(new Canvas(graphics, font), width, height, mouseX, mouseY);
		graphics.pose().popPose();
	}

	private record Canvas(GuiGraphics graphics, Font font) implements SettingsMenu.Canvas {
		@Override
		public void fill(int left, int top, int right, int bottom, int color) {
			graphics.fill(left, top, right, bottom, color);
		}

		@Override
		public void text(String text, int x, int y, int color) {
			graphics.drawString(font, text, x, y, color);
		}

		@Override
		public int width(String text) {
			return font.width(text);
		}

		@Override
		public List<String> wrap(String text, int width) {
			return font.getSplitter().splitLines(text, width, Style.EMPTY).stream().map(line -> line.getString()).toList();
		}

		@Override
		public void clip(int left, int top, int right, int bottom) {
			graphics.enableScissor(left, top, right, bottom);
		}

		@Override
		public void endClip() {
			graphics.disableScissor();
		}

		/** Texts write their depth, and would cover the list otherwise. */
		@Override
		public void raise() {
			graphics.pose().translate(0, 0, 100);
		}
	}

	@Override
	public boolean mouseClicked(double x, double y, int button) {
		return super.mouseClicked(x, y, button) || menu.mousePressed((int) x, (int) y, button);
	}

	@Override
	public boolean mouseDragged(double x, double y, int button, double byX, double byY) {
		return super.mouseDragged(x, y, button, byX, byY) || menu.mouseDragged((int) x, (int) y);
	}

	@Override
	public boolean mouseReleased(double x, double y, int button) {
		menu.mouseReleased();
		return super.mouseReleased(x, y, button);
	}

	@Override
	public boolean mouseScrolled(double x, double y, double amount) {
		return super.mouseScrolled(x, y, amount) || menu.mouseScrolled(amount);
	}

	@Override
	public boolean keyPressed(int key, int scancode, int modifiers) {
		return menu.keyPressed(key, hasShiftDown()) || super.keyPressed(key, scancode, modifiers);
	}

	@Override
	public boolean charTyped(char character, int modifiers) {
		return menu.charTyped(character) || super.charTyped(character, modifiers);
	}
}
