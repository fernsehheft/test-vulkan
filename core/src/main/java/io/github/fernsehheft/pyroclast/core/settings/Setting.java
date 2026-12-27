package io.github.fernsehheft.pyroclast.core.settings;

/**
 * One line of the video settings. The player changes a copy of the value, and
 * the game gets it when the changes are applied. Values are known by their index.
 */
public abstract class Setting {
    public enum Kind {
        SWITCH, CHOICE, SLIDER,
        /** Many values without an order, shown in a list that opens. */
        LIST
    }

    public enum Impact { NONE, LOW, MEDIUM, HIGH }

    public final String name;
    public final Kind kind;
    public final Impact impact;
    private int chosen = -1;

    protected Setting(String name, Kind kind, Impact impact) {
        this.name = name;
        this.kind = kind;
        this.impact = impact;
    }

    protected abstract int count();

    /** The value in use, or the one closest to it. */
    protected abstract int current();

    /** @param index -1 for the value in use, which may be between two others */
    protected abstract String label(int index);

    /** @param index see {@link #label} */
    protected abstract String description(int index);

    /** Gives the chosen value to the game. */
    protected abstract void set(int index);

    /** The value of a new installation, or -1 if it should not be offered. */
    protected int initial() {
        return -1;
    }

    /** False while the setting has no effect because of another one. */
    protected boolean isAvailable() {
        return true;
    }

    /** Work that is needed after a change, and only once if several settings share it. May be null. */
    protected Runnable afterwards() {
        return null;
    }

    public final boolean isUsable() {
        return count() > 1 && isAvailable();
    }

    public final int index() {
        return isChanged() ? chosen : current();
    }

    public final boolean isChanged() {
        return chosen >= 0 && chosen < count() && chosen != current();
    }

    public final String value() {
        return label(isChanged() ? chosen : -1);
    }

    public final String description() {
        return description(isChanged() ? chosen : -1);
    }

    public final void choose(int index) {
        if (isUsable()) chosen = Math.max(0, Math.min(count() - 1, index));
    }

    public final boolean canReset() {
        return isUsable() && initial() >= 0 && initial() != index();
    }

    /** Chooses the value of a new installation. */
    public final void reset() {
        if (canReset()) choose(initial());
    }

    /** Goes on by some values. A slider stops at its ends, the others start again. */
    final void step(int by) {
        if (isUsable()) choose(kind == Kind.SLIDER ? index() + by : Math.floorMod(index() + by, count()));
    }

    public final void undo() {
        chosen = -1;
    }

    final void apply() {
        int index = chosen;
        chosen = -1;
        set(index);
    }
}
