package io.github.fernsehheft.pyroclast.mc1201.settings;

import static io.github.fernsehheft.pyroclast.core.settings.Setting.Impact.*;

import io.github.fernsehheft.pyroclast.core.settings.SettingsMenu;
import io.github.fernsehheft.pyroclast.core.settings.UpscalingSetting;
import io.github.fernsehheft.pyroclast.mc1201.shaders.ShaderScreen;
import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;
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
import net.minecraft.client.renderer.GpuWarnlistManager;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.sounds.SoundEvents;

/** Takes the place of the game's own video settings. */
public final class VideoScreen extends Screen implements SettingsMenu.Host {
	private final Screen parent;
	private final SettingsMenu menu;
	private GameSetting<GraphicsStatus> graphics;

	public VideoScreen(Screen parent) {
		super(Component.translatable("options.videoTitle"));
		this.parent = parent;
		String version = FabricLoader.getInstance().getModContainer("pyroclast").map(mod -> " " + mod.getMetadata().getVersion().getFriendlyString()).orElse("");
		menu = new SettingsMenu(title.getString(), "Pyroclast" + version, this);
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
		menu.page("General",
				GameSetting.of(o.renderDistance(), HIGH, "How far you can see. Every step adds more chunks than the one before."),
				GameSetting.of(o.simulationDistance(), HIGH, "How far away animals, plants and machines still move and grow. This costs processor time, not graphics."),
				GameSetting.of(o.gamma(), NONE, "How bright dark places look."),
				null,
				GameSetting.of(o.guiScale(), null, NONE, "The size of menus, texts and the hotbar.", resize),
				GameSetting.of(o.fullscreen(), NONE, "Uses the whole screen."),
				new ResolutionSetting(mc.getWindow()),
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
		menu.link("Shader Packs...", () -> mc.setScreen(new ShaderScreen(this)));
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

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
		renderBackground(graphics);
		super.render(graphics, mouseX, mouseY, partialTick);
		menu.draw(new Canvas(graphics, font), width, height, mouseX, mouseY);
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
}
