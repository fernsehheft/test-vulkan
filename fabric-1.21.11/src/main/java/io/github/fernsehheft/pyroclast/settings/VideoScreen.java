package io.github.fernsehheft.pyroclast.settings;

import static io.github.fernsehheft.pyroclast.core.settings.Setting.Impact.*;

import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import io.github.fernsehheft.pyroclast.core.settings.SettingsMenu;
import io.github.fernsehheft.pyroclast.core.settings.Toggle;
import io.github.fernsehheft.pyroclast.core.settings.UpscalingSetting;
import io.github.fernsehheft.pyroclast.core.shaderpack.PackLibrary;
import io.github.fernsehheft.pyroclast.shaders.ShaderScreen;
import io.github.fernsehheft.pyroclast.shaders.Shaders;
import java.util.List;
import java.util.stream.IntStream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.GraphicsPreset;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.GpuWarnlistManager;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.sounds.SoundEvents;

/** Takes the place of the game's own video settings. */
public final class VideoScreen extends Screen implements SettingsMenu.Host {
    private final Screen parent;
    private final SettingsMenu menu;
    /** Read from the disk when the screen opens, because the menu asks for the active pack in every frame. */
    private List<String> packs = List.of();
    private GameSetting<Boolean> transparency;
    private GameSetting<GraphicsPreset> preset;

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
        preset = GameSetting.of(o.graphicsPreset(), HIGH, "Sets the distances and all of Quality at once, as soon as it is applied.").withoutReset();
        transparency = GameSetting.of(o.improvedTransparency(), MEDIUM, "");
        GameSetting<Boolean> fullscreen = GameSetting.of(o.fullscreen(), NONE, "Uses the whole screen.");
        menu.page("General",
                GameSetting.of(o.renderDistance(), HIGH, "How far you can see. Every step adds more chunks than the one before."),
                GameSetting.of(o.simulationDistance(), HIGH, "How far away animals, plants and machines still move and grow. This costs processor time, not graphics."),
                GameSetting.of(o.gamma(), NONE, "How bright dark places look."),
                null,
                GameSetting.of(o.guiScale(), NONE, "The size of menus, texts and the hotbar."),
                fullscreen,
                new ResolutionSetting(mc.getWindow(), fullscreen),
                null,
                GameSetting.of(o.framerateLimit(), IntStream.rangeClosed(1, 26).mapToObj(i -> i * 10).toList(), NONE,
                        "The most frames drawn per second. A limit keeps the graphics card cooler and quieter.", null),
                GameSetting.of(o.enableVsync(), NONE, "Waits for the monitor before showing a frame. This prevents torn pictures, but limits the FPS to the monitor's refresh rate."),
                GameSetting.of(o.inactivityFpsLimit(), NONE, ""),
                null,
                GameSetting.of(o.attackIndicator(), NONE, "Where to show how far your weapon has recharged."),
                GameSetting.of(o.showAutosaveIndicator(), NONE, "Shows a note while the world is being saved."));
        GameSetting<TextureFilteringMethod> filtering = GameSetting.of(o.textureFiltering(), null, LOW, "", textures);
        menu.page("Quality",
                preset,
                null,
                GameSetting.of(o.cloudStatus(), LOW, "How clouds are drawn."),
                GameSetting.of(o.cloudRange(), LOW, "How far away clouds are still drawn."),
                GameSetting.of(o.weatherRadius(), LOW, ""),
                GameSetting.of(o.cutoutLeaves(), MEDIUM, ""),
                GameSetting.of(o.particles(), MEDIUM, "How many particles there are, for example smoke and splashes."),
                GameSetting.of(o.ambientOcclusion(), LOW, "Soft shadows in corners and smooth light on blocks."),
                GameSetting.of(o.biomeBlendRadius(), LOW, "How softly the colors of grass and water change between biomes. Large values make chunks load more slowly."),
                transparency,
                null,
                filtering,
                GameSetting.of(o.maxAnisotropyBit(), null, LOW, "Only used with anisotropic texture filtering.", textures)
                        .when(() -> filtering.value(filtering.index()) == TextureFilteringMethod.ANISOTROPIC),
                GameSetting.of(o.mipmapLevels(), null, LOW, "Smaller versions of the textures for blocks far away, so that they do not flicker.", textures),
                null,
                new UpscalingSetting(Shaders.library()));
        menu.page("Details",
                GameSetting.of(o.entityDistanceScaling(), IntStream.rangeClosed(2, 20).mapToObj(i -> i / 4.0).toList(), MEDIUM,
                        "How far away animals, monsters and items are still drawn.", null),
                GameSetting.of(o.entityShadows(), LOW, "Round shadows below animals, monsters and items."),
                GameSetting.of(o.vignette(), NONE, ""),
                GameSetting.of(o.menuBackgroundBlurriness(), NONE, ""),
                null,
                GameSetting.of(o.prioritizeChunkUpdates(), LOW, ""),
                GameSetting.of(o.chunkSectionFadeInTime(), IntStream.rangeClosed(0, 40).mapToObj(i -> i / 20.0).toList(), NONE, "", null));
        menu.page("Engine",
                new Toggle("Skip Hidden Sides", HIGH, "Leaves out sides of blocks that point away from you. This relieves the graphics card. Chunks that are already loaded follow when they change. Switch it off if sides of blocks are missing.",
                        () -> EngineOptions.skipHiddenSides, on -> EngineOptions.skipHiddenSides = on).withDefault(true),
                Shortcut.FAST_MODELS.setting(),
                Shortcut.FAST_PARTICLES.setting(),
                Shortcut.ITEM_PILES.setting());
        menu.link("Shader Packs", this::activePack, () -> mc.setScreen(new ShaderScreen(this)));
    }

    /** Also called when the player comes back from the shader packs. */
    @Override
    protected void init() {
        packs = Shaders.library().names();
    }

    private String activePack() {
        PackLibrary library = Shaders.library();
        return library.isEnabled() && packs.contains(library.selected()) ? library.selected() : "";
    }

    /** Asks before improved transparency is switched on, if the game knows of problems with the graphics card. */
    @Override
    public void confirm(Runnable action) {
        GpuWarnlistManager warnings = minecraft.getGpuWarnlistManager();
        boolean wanted = transparency.isChanged() && transparency.value(transparency.index()) || preset.isChanged() && preset.value(preset.index()) == GraphicsPreset.FABULOUS;
        if (!wanted || !warnings.willShowWarning()) {
            action.run();
            return;
        }
        Component name = Component.translatable("options.improvedTransparency");
        minecraft.setScreen(new ConfirmScreen(yes -> {
            minecraft.setScreen(this);
            if (yes) {
                warnings.dismissWarning();
            } else {
                transparency.undo();
                preset.undo();
            }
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
        minecraft.getNarrator().saySystemNow(text);
    }

    @Override
    public void onClose() {
        menu.done();
    }

    /** The game is only blurred, because the menu brings its own dark areas. */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (minecraft.level == null) renderPanorama(graphics, partialTick);
        if (!menu.isHidden()) renderBlurredBackground(graphics);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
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
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        return super.mouseClicked(event, doubled) || menu.mousePressed((int) event.x(), (int) event.y(), event.button());
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double byX, double byY) {
        return super.mouseDragged(event, byX, byY) || menu.mouseDragged((int) event.x(), (int) event.y());
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        menu.mouseReleased();
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double sideways, double amount) {
        return super.mouseScrolled(x, y, sideways, amount) || menu.mouseScrolled(amount);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return menu.keyPressed(event.key(), event.hasShiftDown()) || super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        return menu.charTyped(event.codepoint()) || super.charTyped(event);
    }
}
