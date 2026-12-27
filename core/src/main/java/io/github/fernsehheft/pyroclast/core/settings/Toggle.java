package io.github.fernsehheft.pyroclast.core.settings;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** A setting of Pyroclast itself that is on or off. */
public final class Toggle extends Setting {
    private final String description;
    private final BooleanSupplier get;
    private final Consumer<Boolean> set;
    private int initial = -1;

    public Toggle(String name, Impact impact, String description, BooleanSupplier get, Consumer<Boolean> set) {
        super(name, Kind.SWITCH, impact);
        this.description = description;
        this.get = get;
        this.set = set;
    }

    /** The player can go back to this value. */
    public Toggle withDefault(boolean on) {
        initial = on ? 1 : 0;
        return this;
    }

    @Override
    protected int initial() {
        return initial;
    }

    @Override
    protected int count() {
        return 2;
    }

    @Override
    protected int current() {
        return get.getAsBoolean() ? 1 : 0;
    }

    @Override
    protected String label(int index) {
        return (index < 0 ? current() : index) == 1 ? "On" : "Off";
    }

    @Override
    protected String description(int index) {
        return description;
    }

    @Override
    protected void set(int index) {
        set.accept(index == 1);
    }
}
