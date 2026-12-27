package io.github.fernsehheft.pyroclast.core.settings;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pyroclast's video settings: pages on the left, the settings of one page next
 * to them, and an explanation below. It knows nothing about the game, so both
 * mods share it. Sizes are in GUI pixels.
 */
public final class SettingsMenu {
    /** Draws for the menu. Colors are ARGB. */
    public interface Canvas {
        void fill(int left, int top, int right, int bottom, int color);

        void text(String text, int x, int y, int color);

        int width(String text);

        List<String> wrap(String text, int width);

        void clip(int left, int top, int right, int bottom);

        void endClip();
    }

    /** The screen of the game that shows the menu. */
    public interface Host {
        /** Runs the action, after asking the player if a change needs that. */
        void confirm(Runnable action);

        /** Called after changes have been applied. */
        void save();

        void close();

        void clickSound();

        void narrate(String text);
    }

    private record Page(String name, List<Setting> settings, Runnable open) {}

    private interface Action {
        void run(int x, int y, boolean back);
    }

    private interface Drag {
        void to(int x, int y);
    }

    private record Area(int left, int top, int right, int bottom, Action action) {
        boolean contains(int x, int y) {
            return x >= left && x < right && y >= top && y < bottom;
        }
    }

    public static final int KEY_SPACE = 32, KEY_ENTER = 257, KEY_TAB = 258, KEY_RIGHT = 262, KEY_LEFT = 263, KEY_DOWN = 264, KEY_UP = 265, KEY_NUMPAD_ENTER = 335;

    private static final int ACCENT = 0xffff7a2e, TEXT = 0xffe8e8ec, DIM = 0xff9a9aa4, OFF = 0xff5c5c66;
    private static final int PANEL = 0xd8101014, BAR = 0xff1c1c23, BUTTON = 0xff2a2a33, HOVER = 0xff3a3a46, TRACK = 0xff666672;
    private static final int[] IMPACT_COLORS = {DIM, 0xff6fcf6f, 0xfff0c850, 0xffff6a5a};
    private static final int HEADER = 22, FOOTER = 28, ROW = 18, LINE = 10, GAP = 6;

    private final String title;
    private final String subtitle;
    private final Host host;
    private final List<Page> pages = new ArrayList<>();
    /** What the last frame showed, topmost last. */
    private final List<Area> areas = new ArrayList<>();
    private int page;
    private int scroll;
    private int maxScroll;
    private int viewHeight;
    private int selected = -1;
    private boolean keyboard;
    private int lastMouseX = -1, lastMouseY = -1;
    private Drag drag;

    public SettingsMenu(String title, String subtitle, Host host) {
        this.title = title;
        this.subtitle = subtitle;
        this.host = host;
    }

    /** @param settings null leaves a gap between two groups */
    public void page(String name, Setting... settings) {
        List<Setting> list = new ArrayList<>();
        for (Setting setting : settings) list.add(setting);
        pages.add(new Page(name, list, null));
    }

    /** An entry next to the pages that opens another screen. */
    public void link(String name, Runnable open) {
        pages.add(new Page(name, List.of(), open));
    }

    private List<Setting> settings() {
        return pages.get(page).settings;
    }

    /** All changed settings in the order of the pages. */
    public List<Setting> changes() {
        List<Setting> result = new ArrayList<>();
        for (Page page : pages) for (Setting setting : page.settings) if (setting != null && setting.isChanged()) result.add(setting);
        return result;
    }

    public void undo() {
        changes().forEach(Setting::undo);
    }

    public void apply() {
        if (!changes().isEmpty()) host.confirm(this::applyNow);
    }

    private void applyNow() {
        Set<Runnable> afterwards = new LinkedHashSet<>();
        for (Setting setting : changes()) {
            setting.apply();
            if (setting.afterwards() != null) afterwards.add(setting.afterwards());
        }
        afterwards.forEach(Runnable::run);
        host.save();
    }

    /** Applies the changes and leaves the menu. */
    public void done() {
        if (changes().isEmpty()) {
            host.close();
        } else {
            host.confirm(() -> {
                applyNow();
                host.close();
            });
        }
    }

    // ---------------------------------------------------------------- drawing

    public void draw(Canvas canvas, int width, int height, int mouseX, int mouseY) {
        areas.clear();
        if (mouseX != lastMouseX || mouseY != lastMouseY) keyboard = false;
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        int w = Math.min(width - 12, 560), h = Math.min(height - 12, 330);
        int left = (width - w) / 2, top = (height - h) / 2, right = left + w, bottom = top + h;
        canvas.fill(left, top, right, bottom, PANEL);
        canvas.fill(left, top, right, top + HEADER, BAR);
        canvas.fill(left, top + HEADER - 1, right, top + HEADER, ACCENT);
        canvas.text(title, left + 8, top + 7, TEXT);
        canvas.text(subtitle, right - 8 - canvas.width(subtitle), top + 7, DIM);

        int tabs = left + Math.max(76, Math.min(110, w / 5));
        int content = top + HEADER, end = bottom - FOOTER;
        drawPages(canvas, left, tabs, content + 6);
        canvas.fill(tabs, content, tabs + 1, end, BUTTON);

        int explained = 4 * LINE + 6;
        drawSettings(canvas, tabs + 6, content + 4, right - 6, end - explained);
        drawExplanation(canvas, tabs + 1, end - explained, right, end);

        canvas.fill(left, end, right, bottom, BAR);
        boolean changed = !changes().isEmpty();
        int size = Math.min(80, (w - 24) / 3);
        drawButton(canvas, "Undo", right - 3 * size - 14, end + 5, size, changed, this::undo);
        drawButton(canvas, "Apply", right - 2 * size - 10, end + 5, size, changed, this::apply);
        drawButton(canvas, "Done", right - size - 6, end + 5, size, true, this::done);
    }

    private boolean isOver(int left, int top, int right, int bottom) {
        return drag == null && lastMouseX >= left && lastMouseX < right && lastMouseY >= top && lastMouseY < bottom;
    }

    private void drawButton(Canvas canvas, String text, int x, int y, int width, boolean active, Runnable action) {
        canvas.fill(x, y, x + width, y + 18, active && isOver(x, y, x + width, y + 18) ? HOVER : BUTTON);
        canvas.text(text, x + (width - canvas.width(text)) / 2, y + 5, active ? TEXT : OFF);
        if (active) areas.add(new Area(x, y, x + width, y + 18, (mx, my, back) -> action.run()));
    }

    private void drawPages(Canvas canvas, int left, int right, int y) {
        for (int i = 0; i < pages.size(); i++, y += 20) {
            Page entry = pages.get(i);
            int index = i;
            if (entry.open != null && i > 0 && pages.get(i - 1).open == null) y += GAP;
            boolean open = i == page;
            if (open || isOver(left, y, right, y + 20)) canvas.fill(left, y, right, y + 20, open ? HOVER : BUTTON);
            if (open) canvas.fill(left, y, left + 2, y + 20, ACCENT);
            canvas.text(shorten(canvas, entry.name, right - left - 14), left + 9, y + 6, open ? TEXT : DIM);
            areas.add(new Area(left, y, right, y + 20, (mx, my, back) -> show(index)));
        }
    }

    private static String shorten(Canvas canvas, String text, int width) {
        if (canvas.width(text) <= width) return text;
        while (!text.isEmpty() && canvas.width(text + "...") > width) text = text.substring(0, text.length() - 1);
        return text + "...";
    }

    private void show(int index) {
        if (pages.get(index).open != null) {
            pages.get(index).open.run();
        } else if (index != page) {
            page = index;
            scroll = 0;
            selected = -1;
        }
    }

    private static int heightOf(Setting setting) {
        return setting == null ? GAP : ROW;
    }

    private void drawSettings(Canvas canvas, int left, int top, int right, int bottom) {
        int total = 0;
        for (Setting setting : settings()) total += heightOf(setting);
        viewHeight = bottom - top;
        maxScroll = Math.max(0, total - viewHeight);
        scroll = Math.max(0, Math.min(maxScroll, scroll));
        if (maxScroll > 0) {
            int bar = Math.max(12, viewHeight * viewHeight / total), way = viewHeight - bar, y = top + way * scroll / maxScroll;
            canvas.fill(right - 3, top, right, bottom, BUTTON);
            canvas.fill(right - 3, y, right, y + bar, DIM);
            areas.add(new Area(right - 5, top, right + 2, bottom, (mx, my, back) -> startDrag(mx, my, (x, to) -> scroll = (to - top - bar / 2) * maxScroll / Math.max(1, way))));
            right -= 8;
        }
        canvas.clip(left, top, right, bottom);
        int y = top - scroll;
        for (int i = 0; i < settings().size(); i++) {
            Setting setting = settings().get(i);
            if (setting != null && y + ROW > top && y < bottom) drawSetting(canvas, setting, i, left, y, right, Math.max(top, y), Math.min(bottom, y + ROW));
            y += heightOf(setting);
        }
        canvas.endClip();
    }

    /** @param from where the visible part of the line starts
     *  @param to where it ends */
    private void drawSetting(Canvas canvas, Setting setting, int index, int left, int y, int right, int from, int to) {
        if (!keyboard && isOver(left, from, right, to)) selected = index;
        if (index == selected) canvas.fill(left, y, right, y + ROW - 1, 0x28ffffff);
        boolean changed = setting.isChanged(), usable = setting.isUsable();
        if (changed) canvas.fill(left, y, left + 2, y + ROW - 1, ACCENT);
        int valueColor = !usable ? OFF : changed ? ACCENT : TEXT;

        int width = right - left, end = right - 6;
        int valueWidth = Math.max(62, Math.min(100, width / 3)), track = Math.max(40, Math.min(90, width / 4));
        int control = end - valueWidth - (setting.kind == Setting.Kind.SLIDER ? track + 6 : 0);
        canvas.text(shorten(canvas, setting.name, control - left - 12), left + 7, y + 5, usable ? TEXT : OFF);
        Action action = (mx, my, back) -> setting.step(back ? -1 : 1);
        switch (setting.kind) {
            case SWITCH -> {
                boolean on = setting.index() == 1;
                canvas.fill(end - 20, y + 4, end, y + 13, on ? ACCENT : TRACK);
                int knob = on ? end - 9 : end - 19;
                canvas.fill(knob, y + 5, knob + 8, y + 12, TEXT);
                String value = setting.value();
                canvas.text(value, end - 26 - canvas.width(value), y + 5, valueColor);
            }
            case CHOICE -> {
                String value = shorten(canvas, setting.value(), valueWidth - 18);
                canvas.text("<", control, y + 5, usable ? DIM : OFF);
                canvas.text(">", end - canvas.width(">"), y + 5, usable ? DIM : OFF);
                canvas.text(value, control + (valueWidth - canvas.width(value)) / 2, y + 5, valueColor);
                action = (mx, my, back) -> setting.step(back || mx >= control - 4 && mx < control + valueWidth / 2 ? -1 : 1);
            }
            case SLIDER -> {
                String value = shorten(canvas, setting.value(), valueWidth);
                canvas.text(value, end - canvas.width(value), y + 5, valueColor);
                int at = control + Math.round((track - 4) * (setting.index() / (float) Math.max(1, setting.count() - 1)));
                canvas.fill(control, y + 7, control + track, y + 10, TRACK);
                canvas.fill(control, y + 7, at, y + 10, usable ? ACCENT : OFF);
                canvas.fill(at, y + 3, at + 4, y + 14, usable ? TEXT : OFF);
                action = (mx, my, back) -> {
                    if (mx < control - 4 || mx >= control + track + 4) return;
                    startDrag(mx, my, (x, unused) -> setting.choose(Math.round((x - control - 2) * (setting.count() - 1) / (float) (track - 4))));
                };
            }
        }
        if (usable) areas.add(new Area(left, from, right, to, action));
    }

    private void drawExplanation(Canvas canvas, int left, int top, int right, int bottom) {
        Setting setting = selected >= 0 && selected < settings().size() ? settings().get(selected) : null;
        List<String> lines = setting == null ? List.of() : canvas.wrap(setting.description(), right - left - 16);
        boolean impact = setting != null && setting.impact != Setting.Impact.NONE;
        // A long text grows upwards over the settings.
        top = Math.min(top, bottom - (lines.size() + (impact ? 1 : 0)) * LINE - 6);
        canvas.fill(left, top, right, bottom, 0xff15151a);
        canvas.fill(left, top, right, top + 1, BUTTON);
        int y = top + 5;
        for (String line : lines) {
            canvas.text(line, left + 8, y, DIM);
            y += LINE;
        }
        if (impact) {
            String text = "Performance impact: ";
            canvas.text(text, left + 8, y, DIM);
            String level = setting.impact.name();
            canvas.text(level.charAt(0) + level.substring(1).toLowerCase(java.util.Locale.ROOT), left + 8 + canvas.width(text), y, IMPACT_COLORS[setting.impact.ordinal()]);
        }
    }

    // ---------------------------------------------------------------- input

    private void startDrag(int x, int y, Drag drag) {
        this.drag = drag;
        drag.to(x, y);
    }

    /** @param button 0 for the left one, 1 for the right one, which goes back to the previous value */
    public boolean mousePressed(int x, int y, int button) {
        if (button > 1) return false;
        for (int i = areas.size() - 1; i >= 0; i--) {
            Area area = areas.get(i);
            if (!area.contains(x, y)) continue;
            host.clickSound();
            area.action.run(x, y, button == 1);
            return true;
        }
        return false;
    }

    public boolean mouseDragged(int x, int y) {
        if (drag == null) return false;
        drag.to(x, y);
        return true;
    }

    public void mouseReleased() {
        drag = null;
    }

    /** @param amount above 0 for up */
    public boolean mouseScrolled(double amount) {
        if (maxScroll == 0) return false;
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.round(amount * ROW)));
        return true;
    }

    /** @param key as GLFW counts them */
    public boolean keyPressed(int key, boolean shift) {
        switch (key) {
            case KEY_UP -> select(-1);
            case KEY_DOWN -> select(1);
            case KEY_LEFT, KEY_RIGHT, KEY_ENTER, KEY_NUMPAD_ENTER, KEY_SPACE -> {
                if (selected < 0 || settings().get(selected) == null) return false;
                Setting setting = settings().get(selected);
                setting.step(key == KEY_LEFT ? -1 : 1);
                host.narrate(setting.name + ": " + setting.value());
            }
            case KEY_TAB -> {
                int to = page;
                do to = Math.floorMod(to + (shift ? -1 : 1), pages.size()); while (pages.get(to).open != null);
                show(to);
                host.narrate(pages.get(to).name);
            }
            default -> {
                return false;
            }
        }
        keyboard = true;
        return true;
    }

    private void select(int by) {
        int to = selected < 0 ? by > 0 ? 0 : settings().size() - 1 : selected + by;
        while (to >= 0 && to < settings().size() && settings().get(to) == null) to += by;
        if (to < 0 || to >= settings().size()) return;
        selected = to;
        int y = 0;
        for (int i = 0; i < to; i++) y += heightOf(settings().get(i));
        scroll = Math.max(y + ROW - viewHeight, Math.min(y, scroll));
        host.narrate(settings().get(to).name + ": " + settings().get(to).value());
    }
}
