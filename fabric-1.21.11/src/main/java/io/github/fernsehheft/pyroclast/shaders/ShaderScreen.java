package io.github.fernsehheft.pyroclast.shaders;

import io.github.fernsehheft.pyroclast.core.shaderpack.PackLibrary;
import io.github.fernsehheft.pyroclast.core.shaderpack.PackMenu;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.util.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;

/** Lets the player choose a shader pack, and change its options. */
public final class ShaderScreen extends Screen {
    private static final int TOP = 32;
    private static final int ROW = 24;

    private final Screen parent;
    /** Null for the list of packs. */
    private final PackMenu menu;
    private final String menuName;
    private int page;

    public ShaderScreen(Screen parent) {
        this(parent, null, "", "Shader Packs");
    }

    private ShaderScreen(Screen parent, PackMenu menu, String menuName, String title) {
        super(Component.literal(title));
        this.parent = parent;
        this.menu = menu;
        this.menuName = menuName;
    }

    @Override
    protected void init() {
        List<AbstractWidget> widgets = menu == null ? packs() : options();
        int columns = menu == null ? 1 : menu.columns(menuName);
        int perPage = Math.max(1, (height - TOP - 2 * ROW - 8) / ROW) * columns;
        int pages = Math.max(1, (widgets.size() + perPage - 1) / perPage);
        page = Math.min(page, pages - 1);
        int cell = Math.min(menu == null ? 300 : 210, (width - 20) / columns);
        int left = (width - cell * columns) / 2;
        for (int i = page * perPage; i < Math.min(widgets.size(), (page + 1) * perPage); i++) {
            AbstractWidget widget = widgets.get(i);
            if (widget == null) continue;
            int at = i - page * perPage;
            widget.setX(left + at % columns * cell + 2);
            widget.setY(TOP + at / columns * ROW);
            widget.setWidth(cell - 4);
            addRenderableWidget(widget);
        }

        int bottom = height - 26;
        if (pages > 1) {
            addRenderableWidget(button("<", () -> turn(-1), width / 2 - 154, bottom - ROW, 40)).active = page > 0;
            addRenderableWidget(button(">", () -> turn(1), width / 2 + 114, bottom - ROW, 40)).active = page < pages - 1;
        }
        if (menu == null) {
            PackLibrary library = Shaders.library();
            Button upscaling = addRenderableWidget(button("Upscaling: " + library.upscaling().title, () -> {
                library.setUpscaling(library.upscaling().next());
                rebuildWidgets();
            }, width / 2 - 104, bottom - ROW, 208));
            upscaling.setTooltip(Tooltip.create(Component.literal("Packs draw fewer pixels, and AMD FSR 1 enlarges the picture. More FPS, slightly less detail. Menus stay sharp.")));
            addRenderableWidget(button("Open Folder", () -> Util.getPlatform().openPath(library.folder), width / 2 - 154, bottom, 100));
            Button options = addRenderableWidget(button("Pack Options...", this::openOptions, width / 2 - 50, bottom, 100));
            options.active = library.isEnabled() && library.names().contains(library.selected());
            addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(width / 2 + 54, bottom, 100, 20).build());
        } else {
            addRenderableWidget(button("Reset All", this::reset, width / 2 - 154, bottom, 100));
            addRenderableWidget(button("Apply", this::apply, width / 2 - 50, bottom, 100));
            addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(width / 2 + 54, bottom, 100, 20).build());
        }
    }

    private static Button button(String text, Runnable action, int x, int y, int width) {
        return Button.builder(Component.literal(text), b -> action.run()).bounds(x, y, width, 20).build();
    }

    private void turn(int by) {
        page += by;
        rebuildWidgets();
    }

    private List<AbstractWidget> packs() {
        PackLibrary library = Shaders.library();
        List<AbstractWidget> result = new ArrayList<>();
        List<String> names = library.names();
        boolean none = !library.isEnabled() || !names.contains(library.selected());
        result.add(pack("No Shader Pack", none, () -> Shaders.select(library.selected(), false)));
        for (String name : names) result.add(pack(name, !none && name.equals(library.selected()), () -> Shaders.select(name, true)));
        return result;
    }

    private AbstractWidget pack(String name, boolean chosen, Runnable choose) {
        return button(chosen ? "> " + name + " <" : name, () -> {
            choose.run();
            rebuildWidgets();
        }, 0, 0, 100);
    }

    private void openOptions() {
        PackLibrary library = Shaders.library();
        try {
            PackMenu options = new PackMenu(library.open(library.selected(), Shaders.macros()), minecraft.getLanguageManager().getSelected());
            minecraft.setScreen(new ShaderScreen(this, options, "", options.title("")));
        } catch (Exception e) {
            LoggerFactory.getLogger("Pyroclast").error("Could not open the shader pack {}", library.selected(), e);
        }
    }

    private List<AbstractWidget> options() {
        List<AbstractWidget> result = new ArrayList<>();
        for (PackMenu.Entry entry : menu.entries(menuName)) {
            AbstractWidget widget = switch (entry.kind()) {
                case EMPTY -> null;
                case MENU -> button(menu.label(entry), () -> minecraft.setScreen(new ShaderScreen(this, menu, entry.name(), menu.title(entry.name()))), 0, 0, 100);
                default -> menu.isSlider(entry) ? new Slider(menu, entry) : button(menu.label(entry), () -> {
                    menu.next(entry);
                    rebuildWidgets();
                }, 0, 0, 100);
            };
            String tooltip = menu.tooltip(entry);
            if (widget != null && !tooltip.isEmpty()) widget.setTooltip(Tooltip.create(Component.literal(tooltip)));
            result.add(widget);
        }
        return result;
    }

    private static final class Slider extends AbstractSliderButton {
        private final PackMenu menu;
        private final PackMenu.Entry entry;

        Slider(PackMenu menu, PackMenu.Entry entry) {
            super(0, 0, 100, 20, Component.literal(menu.label(entry)), menu.position(entry));
            this.menu = menu;
            this.entry = entry;
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(menu.label(entry)));
        }

        @Override
        protected void applyValue() {
            menu.setPosition(entry, value);
            value = menu.position(entry);
        }
    }

    private void reset() {
        menu.pack.options.reset();
        rebuildWidgets();
    }

    /** Saves the options, and loads the pack again if they differ from those in use. */
    private void apply() {
        Map<String, String> saved = Shaders.library().options(menu.pack.name);
        if (saved.equals(menu.pack.options.changes())) return;
        Shaders.library().saveOptions(menu.pack);
        Shaders.reload();
    }

    @Override
    public void onFilesDrop(List<Path> files) {
        if (menu != null) return;
        Shaders.library().add(files);
        rebuildWidgets();
    }

    @Override
    public void onClose() {
        if (menu != null && menuName.isEmpty()) apply();
        minecraft.setScreen(parent);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 12, 0xffffffff);
    }
}
