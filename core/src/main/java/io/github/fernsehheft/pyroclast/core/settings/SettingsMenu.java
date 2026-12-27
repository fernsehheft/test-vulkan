package io.github.fernsehheft.pyroclast.core.settings;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Pyroclast's video settings: a search field and tabs at the top, pages with an
 * explanation on the left, and the settings of one page next to them. It knows
 * nothing about the game, so both mods share it. Sizes are in GUI pixels.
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

        /** Whatever is drawn from now on lies over everything drawn before. */
        default void raise() {}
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

    private record Page(String name, List<Setting> settings) {}

    private record Link(String name, Supplier<String> detail, Runnable open) {}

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

    public static final int KEY_SPACE = 32, KEY_ESCAPE = 256, KEY_ENTER = 257, KEY_TAB = 258, KEY_BACKSPACE = 259;
    public static final int KEY_RIGHT = 262, KEY_LEFT = 263, KEY_DOWN = 264, KEY_UP = 265, KEY_NUMPAD_ENTER = 335;

    private static final int ACCENT = 0xff8fe3cf, ACCENT_DIM = 0xff74a99d, LINK = 0xffff9a5c, TEXT = 0xffffffff, DIM = 0xffb8bcc2, OFF = 0xff8c8c8c;
    private static final int PANEL = 0x90000000, DARK = 0xb8000000, LIGHT = 0x58000000, CONTROL = 0x48000000, HOVER = 0x24ffffff, TRACK = 0x70a0d8cc, POPUP = 0xf0141618;
    private static final int[] IMPACT_COLORS = {DIM, 0xff7fdf7f, 0xfff0c850, 0xffff7a6a};
    private static final int BUTTON = 20, ROW = 18, LINE = 10, GAP = 9, SPACE = 5, BAR = 7, ENTRY = 12;

    /** A volcano that throws out rocks. */
    private static final String[] ICON = {
        ".....#..#...",
        "..#...#.....",
        ".....#..#...",
        "...#..##....",
        "............",
        "....#..#....",
        "...##..##...",
        "...######...",
        "..########..",
        "..########..",
        ".##########.",
        "############"};
    private static final String[] RESET = {
        "...#......",
        "..##......",
        ".########.",
        "..##.....#",
        "...#.....#",
        ".........#",
        ".........#",
        "..#######."};

    private final String title;
    private final String version;
    private final Host host;
    private final List<Page> pages = new ArrayList<>();
    private final List<Link> links = new ArrayList<>();
    /** What the last frame showed, topmost last. */
    private final List<Area> areas = new ArrayList<>();
    private int page;
    private String search = "";
    private boolean searching;
    /** What the search found, or null while there is none. */
    private List<Setting> found;
    private int scroll;
    private int maxScroll;
    private int viewHeight;
    private int selected = -1;
    /** Explains the button below the mouse. */
    private String hint;
    private boolean keyboard;
    private boolean hidden;
    private int lastMouseX = -1, lastMouseY = -1;
    private Drag drag;
    /** The setting whose list is open, or null. */
    private Setting popup;
    private int popupScroll;
    private int[] popupPlace;

    public SettingsMenu(String title, String version, Host host) {
        this.title = title;
        this.version = version;
        this.host = host;
    }

    /** @param settings null leaves a gap between two groups */
    public void page(String name, Setting... settings) {
        List<Setting> list = new ArrayList<>();
        for (Setting setting : settings) list.add(setting);
        pages.add(new Page(name, list));
    }

    /** A tab that opens another screen. */
    public void link(String name, Runnable open) {
        link(name, () -> "", open);
    }

    /** @param detail a short text at the right end of the tab */
    public void link(String name, Supplier<String> detail, Runnable open) {
        links.add(new Link(name, detail, open));
    }

    /** True while the player looks at the game without the menu. */
    public boolean isHidden() {
        return hidden;
    }

    private List<Setting> settings() {
        return found != null ? found : pages.get(page).settings;
    }

    private void search(String text) {
        search = text;
        scroll = 0;
        selected = -1;
        found = null;
        String wanted = text.strip().toLowerCase(Locale.ROOT);
        if (wanted.isEmpty()) return;
        found = new ArrayList<>();
        for (Page page : pages) {
            int before = found.size();
            for (Setting setting : page.settings) {
                if (setting == null || !(setting.name + "\n" + setting.description()).toLowerCase(Locale.ROOT).contains(wanted)) continue;
                if (before > 0 && found.size() == before) found.add(null);
                found.add(setting);
            }
        }
    }

    private void resetShown() {
        for (Setting setting : settings()) if (setting != null) setting.reset();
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
        hint = null;
        if (mouseX != lastMouseX || mouseY != lastMouseY) keyboard = false;
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        int w = Math.min(width - 12, Math.max(540, Math.min(700, width * 5 / 6)));
        int left = (width - w) / 2, right = left + w, bottom = height - 6;
        if (hidden) {
            drawButton(canvas, "Show UI", left, bottom - BUTTON, 65, true, "", () -> hidden = false);
            return;
        }
        int y = 6;
        drawIcon(canvas, ICON, left, y, TEXT, "Back to the first page.", () -> {
            searching = false;
            show(0);
        });
        drawSearch(canvas, left + BUTTON + SPACE, y, right);
        y += BUTTON + SPACE;
        drawTabs(canvas, left, y, right);
        y += BUTTON + SPACE;

        int end = bottom - BUTTON - SPACE;
        int middle = left + Math.max(84, Math.min(130, w * 2 / 9));
        int pagesEnd = drawPages(canvas, left, middle, y);
        int[] line = drawSettings(canvas, middle + SPACE, y, right, end);
        drawFooter(canvas, left, bottom - BUTTON, right);
        drawExplanation(canvas, left, pagesEnd + SPACE, middle, end, line);
        if (popup != null) drawPopup(canvas, y, end);
    }

    private void drawFooter(Canvas canvas, int left, int y, int right) {
        int size = Math.min(65, (right - left - BUTTON - 5 * SPACE) / 4);
        drawButton(canvas, "Hide UI", left, y, size, true, "Shows the game without this menu.", () -> hidden = true);
        drawIcon(canvas, RESET, left + size + SPACE, y, TEXT, "Sets everything in the list to its default. Nothing changes before you press Apply.", this::resetShown);
        boolean changed = !changes().isEmpty();
        drawButton(canvas, "Undo", right - 3 * size - 2 * SPACE, y, size, changed, "Takes back what is not applied yet.", this::undo);
        drawButton(canvas, "Apply", right - 2 * size - SPACE, y, size, changed, "Uses the changes and stays here.", this::apply);
        drawButton(canvas, "Done", right - size, y, size, true, "Uses the changes and leaves.", this::done);
    }

    private boolean isOver(int left, int top, int right, int bottom) {
        return drag == null && popup == null && lastMouseX >= left && lastMouseX < right && lastMouseY >= top && lastMouseY < bottom;
    }

    private void button(Canvas canvas, int x, int y, int width, int height, boolean active, String explanation, Runnable action) {
        canvas.fill(x, y, x + width, y + height, PANEL);
        if (!active) return;
        if (isOver(x, y, x + width, y + height)) {
            canvas.fill(x, y, x + width, y + height, HOVER);
            hint = explanation;
        }
        areas.add(new Area(x, y, x + width, y + height, (mx, my, back) -> action.run()));
    }

    private void drawButton(Canvas canvas, String text, int x, int y, int width, boolean active, String explanation, Runnable action) {
        button(canvas, x, y, width, BUTTON, active, explanation, action);
        canvas.text(text, x + (width - canvas.width(text)) / 2, y + 6, active ? TEXT : OFF);
    }

    private void drawIcon(Canvas canvas, String[] icon, int x, int y, int color, String explanation, Runnable action) {
        button(canvas, x, y, BUTTON, BUTTON, true, explanation, action);
        picture(canvas, icon, x + (BUTTON - icon[0].length()) / 2, y + (BUTTON - icon.length) / 2, color);
    }

    private static void picture(Canvas canvas, String[] picture, int x, int y, int color) {
        for (int row = 0; row < picture.length; row++) {
            String line = picture[row];
            for (int from = line.indexOf('#'); from >= 0; ) {
                int to = from;
                while (to < line.length() && line.charAt(to) == '#') to++;
                canvas.fill(x + from, y + row, x + to, y + row + 1, color);
                from = line.indexOf('#', to);
            }
        }
    }

    private void drawSearch(Canvas canvas, int left, int y, int right) {
        canvas.fill(left, y, right, y + BUTTON, PANEL);
        areas.add(new Area(left, y, right, y + BUTTON, (mx, my, back) -> {
            searching = true;
            if (back) search("");
        }));
        if (search.isEmpty() && !searching) {
            canvas.text("Search...", left + 5, y + 6, DIM);
            return;
        }
        String visible = search;
        while (canvas.width(visible) > right - left - 14) visible = visible.substring(visible.offsetByCodePoints(0, 1));
        canvas.text(visible, left + 5, y + 6, TEXT);
        if (searching && System.currentTimeMillis() / 500 % 2 == 0) {
            int x = left + 6 + canvas.width(visible);
            canvas.fill(x, y + 5, x + 1, y + 15, TEXT);
        }
    }

    private void drawTabs(Canvas canvas, int left, int y, int right) {
        int size = (right - left) / (links.size() + 1);
        canvas.fill(left, y, left + size, y + BUTTON, DARK);
        picture(canvas, ICON, left + 5, y + 4, ACCENT);
        canvas.text(title, left + 21, y + 6, ACCENT);
        if (canvas.width(title) + canvas.width(version) + 34 < size) canvas.text(version, left + size - 6 - canvas.width(version), y + 6, ACCENT_DIM);
        for (int i = 0; i < links.size(); i++) {
            Link link = links.get(i);
            int from = left + size * (i + 1), to = i == links.size() - 1 ? right : from + size;
            canvas.fill(from, y, to, y + BUTTON, LIGHT);
            if (isOver(from, y, to, y + BUTTON)) canvas.fill(from, y, to, y + BUTTON, HOVER);
            canvas.text(link.name, from + 8, y + 6, LINK);
            int space = to - from - canvas.width(link.name) - 24;
            String detail = space < 30 ? "" : shorten(canvas, link.detail.get(), space);
            canvas.text(detail, to - 6 - canvas.width(detail), y + 6, LINK);
            areas.add(new Area(from, y, to, y + BUTTON, (mx, my, back) -> link.open.run()));
        }
    }

    /** Returns where the pages end. */
    private int drawPages(Canvas canvas, int left, int right, int y) {
        for (int i = 0; i < pages.size(); i++, y += BUTTON) {
            int index = i;
            boolean open = i == page && found == null;
            canvas.fill(left, y, right, y + BUTTON, open ? DARK : LIGHT);
            if (open) canvas.fill(left, y, left + 2, y + BUTTON, ACCENT);
            else if (isOver(left, y, right, y + BUTTON)) canvas.fill(left, y, right, y + BUTTON, HOVER);
            canvas.text(shorten(canvas, pages.get(i).name, right - left - 14), left + 10, y + 6, open ? ACCENT : ACCENT_DIM);
            areas.add(new Area(left, y, right, y + BUTTON, (mx, my, back) -> show(index)));
        }
        return y;
    }

    private static String shorten(Canvas canvas, String text, int width) {
        if (canvas.width(text) <= width) return text;
        while (!text.isEmpty() && canvas.width(text + "...") > width) text = text.substring(0, text.length() - 1);
        return text + "...";
    }

    private void show(int index) {
        search("");
        page = index;
    }

    private static int heightOf(Setting setting) {
        return setting == null ? GAP : ROW;
    }

    /** Returns the left, top and right end of the selected line, or null if there is none. */
    private int[] drawSettings(Canvas canvas, int left, int top, int right, int bottom) {
        int total = 0;
        for (Setting setting : settings()) total += heightOf(setting);
        viewHeight = bottom - top;
        maxScroll = Math.max(0, total - viewHeight);
        scroll = Math.max(0, Math.min(maxScroll, scroll));
        if (settings().isEmpty()) {
            canvas.fill(left, top, right, top + ROW, PANEL);
            canvas.text("Nothing found", left + 8, top + 5, DIM);
        }
        if (maxScroll > 0) {
            int bar = Math.max(12, viewHeight * viewHeight / total), way = viewHeight - bar, y = top + way * scroll / maxScroll;
            canvas.fill(right - BAR, top, right, bottom, LIGHT);
            canvas.fill(right - BAR, y, right, y + bar, 0xffa8a8a8);
            areas.add(new Area(right - BAR, top, right, bottom, (mx, my, back) -> startDrag(mx, my, (x, to) -> scroll = (to - top - bar / 2) * maxScroll / Math.max(1, way))));
        }
        right -= BAR;
        int[] line = null;
        canvas.clip(left, top, right, bottom);
        int y = top - scroll;
        for (int i = 0; i < settings().size(); i++) {
            Setting setting = settings().get(i);
            if (setting != null && y + ROW > top && y < bottom) {
                drawSetting(canvas, setting, i, left, y, right, Math.max(top, y), Math.min(bottom, y + ROW));
                if (i == selected) line = new int[] {left, y, right};
            }
            y += heightOf(setting);
        }
        canvas.endClip();
        return line;
    }

    /** @param from where the visible part of the line starts
     *  @param to where it ends */
    private void drawSetting(Canvas canvas, Setting setting, int index, int left, int y, int right, int from, int to) {
        int width = right - left, size = Math.max(84, Math.min(130, width * 27 / 100)), inset = width < 260 ? 6 : 16;
        int end = right - ROW - (width < 260 ? 2 : 18), start = end - size;
        canvas.fill(left, y, right, y + ROW, PANEL);
        canvas.fill(start, y, end, y + ROW, CONTROL);
        if (!keyboard && isOver(left, from, right, to)) selected = index;
        if (index == selected) canvas.fill(left, y, right, y + ROW, HOVER);

        boolean usable = setting.isUsable();
        String name = shorten(canvas, setting.name, start - left - inset - 4);
        canvas.text(name, left + inset, y + 5, !usable ? OFF : setting.isChanged() ? ACCENT : TEXT);
        if (!usable) canvas.fill(left + inset - 1, y + 9, left + inset + canvas.width(name) + 1, y + 10, OFF);

        int track = start + 6, trackEnd = end - 6, length = trackEnd - track, count = setting.count(), at = setting.index();
        boolean segments = setting.kind == Setting.Kind.CHOICE && count <= 8;
        Action action = (mx, my, back) -> setting.step(back ? -1 : 1);
        if (setting.kind == Setting.Kind.SWITCH) {
            int x = (start + end) / 2 - 5, color = !usable ? OFF : at == 1 ? ACCENT : TEXT;
            canvas.fill(x, y + 4, x + 10, y + 5, color);
            canvas.fill(x, y + 13, x + 10, y + 14, color);
            canvas.fill(x, y + 5, x + 1, y + 13, color);
            canvas.fill(x + 9, y + 5, x + 10, y + 13, color);
            if (at == 1) canvas.fill(x + 2, y + 6, x + 8, y + 12, color);
        } else {
            boolean list = setting.kind == Setting.Kind.LIST;
            String value = shorten(canvas, setting.value(), length - (list ? 14 : 0));
            canvas.text(value, (start + end - canvas.width(value)) / 2 - (list ? 4 : 0), y + (list ? 5 : 4), usable ? TEXT : OFF);
            if (list) {
                for (int i = 0; i < 3; i++) canvas.fill(trackEnd - 7 + i, y + 7 + i, trackEnd - 1 - i, y + 8 + i, usable ? TEXT : OFF);
                action = (mx, my, back) -> {
                    if (back) return;
                    popup = setting;
                    popupPlace = new int[] {start, y, end};
                    popupScroll = setting.index() - 3;
                };
            } else if (segments) {
                for (int i = 0; i < count; i++) {
                    canvas.fill(track + length * i / count, y + 14, track + length * (i + 1) / count - (i < count - 1 ? 1 : 0), y + 16, i != at ? TRACK : usable ? ACCENT : OFF);
                }
                action = (mx, my, back) -> {
                    if (back || mx < track || mx >= trackEnd) setting.step(back ? -1 : 1);
                    else startDrag(mx, my, (x, unused) -> setting.choose(Math.floorDiv((x - track) * count, length)));
                };
            } else {
                int handle = track + Math.round((length - 2) * (at / (float) Math.max(1, count - 1)));
                canvas.fill(track, y + 14, trackEnd, y + 16, TRACK);
                canvas.fill(track, y + 14, handle, y + 16, usable ? ACCENT : OFF);
                canvas.fill(handle, y + 12, handle + 2, y + 17, usable ? TEXT : OFF);
                action = (mx, my, back) -> {
                    if (back || mx < start || mx >= end) return;
                    startDrag(mx, my, (x, unused) -> setting.choose(Math.round((x - track - 1) * (count - 1) / (float) (length - 2))));
                };
            }
        }
        if (usable) areas.add(new Area(left, from, right, to, action));
        if (setting.canReset()) {
            canvas.fill(right - ROW, y, right, y + ROW, CONTROL);
            boolean over = isOver(right - ROW, from, right, to);
            if (over) hint = "Back to the default.";
            picture(canvas, RESET, right - ROW + 4, y + 5, over ? ACCENT : TEXT);
            areas.add(new Area(right - ROW, from, right, to, (mx, my, back) -> setting.reset()));
        }
    }

    /** Below the pages, or next to the selected line if there is not enough space. */
    private void drawExplanation(Canvas canvas, int left, int top, int right, int bottom, int[] line) {
        Setting setting = hint == null && selected >= 0 && selected < settings().size() ? settings().get(selected) : null;
        String text = hint != null ? hint : setting != null ? setting.description() : "";
        boolean impact = setting != null && setting.impact != Setting.Impact.NONE;
        if (text.isEmpty() && !impact) return;
        List<String> lines = text.isEmpty() ? List.of() : canvas.wrap(text, right - left - 12);
        if (top + height(lines, impact) > bottom) {
            if (line == null) return;
            left = line[0];
            right = line[2];
            lines = text.isEmpty() ? List.of() : canvas.wrap(text, right - left - 12);
            int height = height(lines, impact);
            top = line[1] + ROW + height <= bottom ? line[1] + ROW : line[1] - height;
            canvas.fill(left, top, right, top + height, POPUP);
        } else {
            canvas.fill(left, top, right, top + height(lines, impact), PANEL);
        }
        int y = top + 6;
        for (String each : lines) {
            canvas.text(each, left + 6, y, DIM);
            y += LINE;
        }
        if (impact) {
            if (!lines.isEmpty()) y += 4;
            canvas.text("Impact: ", left + 6, y, DIM);
            String level = setting.impact.name();
            canvas.text(level.charAt(0) + level.substring(1).toLowerCase(Locale.ROOT), left + 6 + canvas.width("Impact: "), y, IMPACT_COLORS[setting.impact.ordinal()]);
        }
    }

    private static int height(List<String> lines, boolean impact) {
        return lines.size() * LINE + (impact ? LINE + (lines.isEmpty() ? 0 : 4) : 0) + 10;
    }

    /** The open list lies over everything else, and a click next to it closes it. */
    private void drawPopup(Canvas canvas, int top, int bottom) {
        areas.clear();
        areas.add(new Area(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, (mx, my, back) -> popup = null));
        Setting setting = popup;
        int left = popupPlace[0], right = popupPlace[2], below = popupPlace[1] + ROW;
        boolean down = bottom - below >= popupPlace[1] - top;
        int visible = Math.max(1, Math.min(Math.min(12, setting.count()), (down ? bottom - below : popupPlace[1] - top) / ENTRY));
        int y = down ? below : popupPlace[1] - visible * ENTRY;
        popupScroll = Math.max(0, Math.min(setting.count() - visible, popupScroll));
        canvas.raise();
        canvas.fill(left, y, right, y + visible * ENTRY, POPUP);
        for (int i = popupScroll; i < popupScroll + visible; i++, y += ENTRY) {
            int index = i;
            if (lastMouseX >= left && lastMouseX < right && lastMouseY >= y && lastMouseY < y + ENTRY) canvas.fill(left, y, right, y + ENTRY, HOVER);
            canvas.text(shorten(canvas, setting.label(i), right - left - 8), left + 4, y + 2, i == setting.index() ? ACCENT : TEXT);
            areas.add(new Area(left, y, right, y + ENTRY, (mx, my, back) -> {
                setting.choose(index);
                popup = null;
            }));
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
        searching = false;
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
        if (popup != null) {
            popupScroll -= (int) Math.signum(amount) * 2;
            return true;
        }
        if (maxScroll == 0 || hidden) return false;
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.round(amount * ROW)));
        return true;
    }

    /** @param key as GLFW counts them */
    public boolean keyPressed(int key, boolean shift) {
        if (hidden) {
            hidden = false;
            return true;
        }
        if (popup != null) {
            if (key == KEY_UP || key == KEY_DOWN) {
                popup.step(key == KEY_UP ? -1 : 1);
                popupScroll = popup.index() - 3;
                host.narrate(popup.value());
            } else {
                popup = null;
            }
            return true;
        }
        switch (key) {
            case KEY_ESCAPE -> {
                if (!searching && found == null) return false;
                searching = false;
                search("");
            }
            case KEY_BACKSPACE -> {
                if (search.isEmpty()) return false;
                search(search.substring(0, search.offsetByCodePoints(search.length(), -1)));
                searching = true;
            }
            case KEY_UP -> select(-1);
            case KEY_DOWN -> select(1);
            case KEY_LEFT, KEY_RIGHT, KEY_ENTER, KEY_NUMPAD_ENTER, KEY_SPACE -> {
                if (key == KEY_SPACE && searching || selected < 0 || settings().get(selected) == null) return false;
                Setting setting = settings().get(selected);
                setting.step(key == KEY_LEFT ? -1 : 1);
                host.narrate(setting.name + ": " + setting.value());
            }
            case KEY_TAB -> {
                searching = false;
                show(Math.floorMod(page + (shift ? -1 : 1), pages.size()));
                host.narrate(pages.get(page).name);
            }
            default -> {
                return false;
            }
        }
        keyboard = true;
        return true;
    }

    /** Typing starts a search, wherever the mouse is. */
    public boolean charTyped(int character) {
        if (hidden || popup != null || Character.isISOControl(character) || !searching && Character.isWhitespace(character)) return false;
        searching = true;
        if (search.length() < 60) search(search + Character.toString(character));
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
