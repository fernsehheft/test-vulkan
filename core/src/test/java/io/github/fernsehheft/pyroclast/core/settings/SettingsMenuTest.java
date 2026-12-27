package io.github.fernsehheft.pyroclast.core.settings;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Uses the menu as a player would, on a canvas that only remembers where each text is. */
class SettingsMenuTest implements SettingsMenu.Host, SettingsMenu.Canvas {
    private static final class Number extends Setting {
        final Runnable afterwards;
        int value;
        int max;

        Number(String name, Kind kind, int value, int max, Runnable afterwards) {
            super(name, kind, Impact.HIGH);
            this.value = value;
            this.max = max;
            this.afterwards = afterwards;
        }

        @Override protected int count() { return max + 1; }
        @Override protected int current() { return value; }
        @Override protected String label(int index) { return "=" + (index < 0 ? value : index); }
        @Override protected String description(int index) { return "About " + name; }
        @Override protected void set(int index) { value = index; }
        @Override protected int initial() { return 0; }
        @Override protected Runnable afterwards() { return afterwards; }
    }

    private final Map<String, int[]> texts = new HashMap<>();
    private final List<String> events = new ArrayList<>();
    private final Runnable reload = () -> events.add("reload");
    private final Number distance = new Number("Distance", Setting.Kind.SLIDER, 10, 30, reload);
    private final Number clouds = new Number("Clouds", Setting.Kind.CHOICE, 0, 2, reload);
    private final Number sync = new Number("VSync", Setting.Kind.SWITCH, 0, 1, null);
    private final Number fixed = new Number("Fixed", Setting.Kind.CHOICE, 0, 0, null);
    private final SettingsMenu menu = new SettingsMenu("Video Settings", "Test", this);
    private boolean refuse;
    private int width = 640, height = 360;

    @BeforeEach
    void pages() {
        menu.page("General", distance, null, sync, fixed);
        menu.page("Quality", clouds);
        Setting[] many = new Setting[40];
        for (int i = 0; i < many.length; i++) many[i] = new Number("Line " + i, Setting.Kind.SWITCH, 0, 1, null);
        menu.page("Many", many);
        menu.link("Shader Packs", () -> events.add("shaders"));
        draw(0, 0);
    }

    private void draw(int x, int y) {
        texts.clear();
        menu.draw(this, width, height, x, y);
    }

    private void click(String text, int right, int button) {
        int[] at = texts.get(text);
        assertNotNull(at, text + " is not visible");
        draw(at[0] + right, at[1] + 2);
        menu.mousePressed(at[0] + right, at[1] + 2, button);
        menu.mouseReleased();
        draw(at[0] + right, at[1] + 2);
    }

    @Test
    void changesWaitUntilTheyAreApplied() {
        click("VSync", 0, 0);
        assertTrue(texts.containsKey("About VSync"));
        assertEquals(0, sync.value);
        assertEquals(List.of(sync), menu.changes());
        click("Apply", 0, 0);
        assertEquals(1, sync.value);
        assertTrue(menu.changes().isEmpty());
        assertEquals(List.of("save"), events);
    }

    @Test
    void sharedWorkRunsOnce() {
        distance.choose(20);
        clouds.choose(2);
        click("Apply", 0, 0);
        assertEquals(List.of("reload", "save"), events);
        assertEquals(20, distance.value);
        assertEquals(2, clouds.value);
    }

    @Test
    void undoAndReturningToTheOldValueLeaveNothingToApply() {
        distance.choose(20);
        draw(0, 0);
        click("Undo", 0, 0);
        assertEquals(10, distance.index());
        click("VSync", 0, 0);
        click("VSync", 0, 0);
        click("Apply", 0, 0);
        assertEquals(List.of(), events);
    }

    @Test
    void doneAppliesAndCloses() {
        sync.choose(1);
        click("Done", 0, 0);
        assertEquals(1, sync.value);
        assertEquals(List.of("save", "close"), events);
    }

    @Test
    void refusedChangesStay() {
        refuse = true;
        sync.choose(1);
        click("Done", 0, 0);
        assertEquals(0, sync.value);
        assertEquals(List.of(), events);
        assertTrue(sync.isChanged());
    }

    @Test
    void slidersFollowTheMouseToBothEnds() {
        int[] at = texts.get("=10");
        int y = at[1] + 2;
        // Somewhere left of the value is the track.
        int x = at[0];
        while (!distance.isChanged() && x > 0) {
            menu.mousePressed(--x, y, 0);
            if (!distance.isChanged()) menu.mouseReleased();
        }
        assertTrue(distance.isChanged());
        menu.mouseDragged(width, y);
        assertEquals(30, distance.index());
        menu.mouseDragged(0, y);
        assertEquals(0, distance.index());
        menu.mouseReleased();
        assertFalse(menu.mouseDragged(width, y));
        assertEquals(0, distance.index());
    }

    @Test
    void choicesGoRoundInBothDirections() {
        click("Quality", 0, 0);
        click("Clouds", 0, 1);
        assertEquals(2, clouds.index());
        click("Clouds", 0, 0);
        assertEquals(0, clouds.index());
        // The last part of the line below the value.
        click("=0", 45, 0);
        assertEquals(2, clouds.index());
    }

    @Test
    void searchFindsSettingsOfAllPages() {
        for (char c : "clou".toCharArray()) assertTrue(menu.charTyped(c));
        draw(0, 0);
        assertTrue(texts.containsKey("Clouds"));
        assertFalse(texts.containsKey("Distance"));
        for (int i = 0; i < 4; i++) menu.keyPressed(SettingsMenu.KEY_BACKSPACE, false);
        draw(0, 0);
        assertTrue(texts.containsKey("Distance"));
        for (char c : "what?".toCharArray()) menu.charTyped(c);
        draw(0, 0);
        assertTrue(texts.containsKey("Nothing found"));
        assertTrue(menu.keyPressed(SettingsMenu.KEY_ESCAPE, false));
        assertFalse(menu.keyPressed(SettingsMenu.KEY_ESCAPE, false));
        draw(0, 0);
        assertTrue(texts.containsKey("Distance"));
    }

    @Test
    void listsOpenAndCloseAgain() {
        Number modes = new Number("Resolution", Setting.Kind.LIST, 0, 50, null);
        menu.page("Screen", modes);
        draw(0, 0);
        click("Screen", 0, 0);
        click("Resolution", 0, 0);
        click("=5", 0, 0);
        assertEquals(5, modes.index());
        click("Resolution", 0, 0);
        menu.mousePressed(1, 1, 0);
        assertEquals(5, modes.index());
        click("Undo", 0, 0);
        assertEquals(0, modes.index());
    }

    @Test
    void hidingLeavesOnlyOneButton() {
        click("Hide UI", 0, 0);
        assertTrue(menu.isHidden());
        assertEquals(java.util.Set.of("Show UI"), texts.keySet());
        click("Show UI", 0, 0);
        assertTrue(texts.containsKey("Distance"));
    }

    @Test
    void resetGoesBackToTheDefault() {
        assertTrue(distance.canReset());
        distance.reset();
        assertFalse(distance.canReset());
        click("Apply", 0, 0);
        assertEquals(0, distance.value);
    }

    @Test
    void valuesThatCannotChangeIgnoreClicks() {
        click("Fixed", 0, 0);
        assertFalse(fixed.isChanged());
    }

    @Test
    void linksOpenWithoutLosingChanges() {
        sync.choose(1);
        click("Shader Packs", 0, 0);
        assertEquals(List.of("shaders"), events);
        assertTrue(sync.isChanged());
        assertTrue(texts.containsKey("VSync"));
    }

    @Test
    void keyboardReachesEverySetting() {
        menu.keyPressed(SettingsMenu.KEY_DOWN, false);
        menu.keyPressed(SettingsMenu.KEY_RIGHT, false);
        assertEquals(11, distance.index());
        menu.keyPressed(SettingsMenu.KEY_DOWN, false);
        menu.keyPressed(SettingsMenu.KEY_ENTER, false);
        assertEquals(1, sync.index());
        menu.keyPressed(SettingsMenu.KEY_TAB, false);
        draw(0, 0);
        assertTrue(texts.containsKey("Clouds"));
        menu.keyPressed(SettingsMenu.KEY_TAB, false);
        draw(0, 0);
        for (int i = 0; i < 40; i++) menu.keyPressed(SettingsMenu.KEY_DOWN, false);
        draw(0, 0);
        assertTrue(texts.containsKey("Line 39"));
        assertTrue(texts.containsKey("About Line 39"));
        menu.keyPressed(SettingsMenu.KEY_TAB, false);
        draw(0, 0);
        assertTrue(texts.containsKey("Distance"));
    }

    @Test
    void longPagesScroll() {
        click("Many", 0, 0);
        assertFalse(texts.containsKey("Line 39"));
        menu.mouseScrolled(-100);
        draw(0, 0);
        assertTrue(texts.containsKey("Line 39"));
        assertFalse(texts.containsKey("Line 0"));
        menu.mouseScrolled(100);
        draw(0, 0);
        assertTrue(texts.containsKey("Line 0"));
    }

    @Test
    void fitsTheSmallestWindow() {
        width = 320;
        height = 240;
        draw(0, 0);
        for (String text : List.of("Distance", "VSync", "Hide UI", "Undo", "Apply", "Done", "=10")) assertTrue(texts.containsKey(text), text);
        texts.forEach((text, at) -> assertTrue(at[0] >= 0 && at[0] + width(text) <= width && at[1] >= 0 && at[1] + 8 <= height, text));
    }

    @Override public void confirm(Runnable action) { if (!refuse) action.run(); }
    @Override public void save() { events.add("save"); }
    @Override public void close() { events.add("close"); }
    @Override public void clickSound() {}
    @Override public void narrate(String text) {}

    @Override public void fill(int left, int top, int right, int bottom, int color) {}
    @Override public void text(String text, int x, int y, int color) { texts.put(text, new int[] {x, y}); }
    @Override public int width(String text) { return text.length() * 6; }
    @Override public List<String> wrap(String text, int width) { return List.of(text); }
    @Override public void clip(int left, int top, int right, int bottom) {}
    @Override public void endClip() {}
}
