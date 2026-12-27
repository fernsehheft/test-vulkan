package io.github.fernsehheft.pyroclast.settings;

import io.github.fernsehheft.pyroclast.core.settings.Setting;
import io.github.fernsehheft.pyroclast.mixin.OptionInstanceAccessor;
import io.github.fernsehheft.pyroclast.mixin.TooltipAccessor;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.components.Tooltip;

/** An option of the game as a line of Pyroclast's video settings. */
final class GameSetting<T> extends Setting {
    /** From 0 to 1 in hundredths, each of them just large enough that the game does not round it down to the one before. */
    private static final List<Double> PERCENTS = IntStream.rangeClosed(0, 100).mapToObj(i -> {
        double value = i / 100.0;
        while ((int) (value * 100) < i) value = Math.nextUp(value);
        return value;
    }).toList();

    /** While the game quits, its largest GUI scale is 2147483646, and a list of all those values would need all memory. */
    private static final int MOST_STEPS = 1000;

    final OptionInstance<T> option;
    private final Supplier<List<T>> values;
    private final String description;
    private final Runnable afterwards;
    private BooleanSupplier available = () -> true;
    private boolean resets = true;

    private GameSetting(OptionInstance<T> option, Kind kind, Supplier<List<T>> values, Impact impact, String description, Runnable afterwards) {
        super(option.toString(), kind, impact);
        this.option = option;
        this.values = values;
        this.description = description;
        this.afterwards = afterwards;
    }

    static <T> GameSetting<T> of(OptionInstance<T> option, Impact impact, String description) {
        return of(option, null, impact, description, null);
    }

    /** @param steps the values of a slider whose range the game does not tell, or null */
    static <T> GameSetting<T> of(OptionInstance<T> option, List<T> steps, Impact impact, String description, Runnable afterwards) {
        Object set = option.values();
        Supplier<List<T>> values;
        Kind kind = Kind.CHOICE;
        if (option.get() instanceof Boolean) {
            values = constant(List.of(false, true));
            kind = Kind.SWITCH;
        } else if (set instanceof OptionInstance.Enum<?> all) {
            values = constant(all.values());
        } else if (set instanceof OptionInstance.SliderableEnum<?> all) {
            values = constant(all.values());
        } else if (set instanceof OptionInstance.ClampingLazyMaxIntRange range) {
            values = () -> cast(IntStream.rangeClosed(range.minInclusive(), Math.min(range.maxInclusive(), MOST_STEPS)).boxed().toList());
        } else if (set instanceof OptionInstance.IntRange range) {
            values = constant(IntStream.rangeClosed(range.minInclusive(), range.maxInclusive()).boxed().toList());
            kind = Kind.SLIDER;
        } else if (set == OptionInstance.UnitDouble.INSTANCE) {
            values = constant(PERCENTS);
            kind = Kind.SLIDER;
        } else {
            // Another mod may have given the option a range of its own. Then it can only be shown.
            values = steps != null ? () -> steps : () -> List.of(option.get());
            kind = Kind.SLIDER;
        }
        return new GameSetting<>(option, kind, values, impact, description, afterwards);
    }

    private static <T> Supplier<List<T>> constant(List<?> values) {
        List<T> list = cast(values);
        return () -> list;
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> cast(List<?> values) {
        return (List<T>) values;
    }

    @SuppressWarnings("unchecked")
    private OptionInstanceAccessor<T> access() {
        return (OptionInstanceAccessor<T>) (Object) option;
    }

    T value(int index) {
        return index < 0 ? option.get() : values.get().get(index);
    }

    @Override
    protected int count() {
        return values.get().size();
    }

    @Override
    protected int current() {
        return closest(option.get());
    }

    @Override
    protected int initial() {
        return resets ? closest(access().pyroclast$initialValue()) : -1;
    }

    @Override
    protected boolean isAvailable() {
        return available.getAsBoolean();
    }

    /** The setting can only be changed while the condition is true. */
    GameSetting<T> when(BooleanSupplier condition) {
        available = condition;
        return this;
    }

    /** Leaves the setting out when others go back to their defaults. */
    GameSetting<T> withoutReset() {
        resets = false;
        return this;
    }

    private int closest(T wanted) {
        List<T> all = values.get();
        int index = all.indexOf(wanted);
        if (index >= 0 || !(wanted instanceof Number number)) return Math.max(0, index);
        index = 0;
        for (int i = 1; i < all.size(); i++) {
            if (distance(all.get(i), number) < distance(all.get(index), number)) index = i;
        }
        return index;
    }

    private static double distance(Object value, Number to) {
        return Math.abs(((Number) value).doubleValue() - to.doubleValue());
    }

    /** The game writes the name in front of some values, but here it has its own place. */
    @Override
    protected String label(int index) {
        String text = access().pyroclast$toString().apply(value(index)).getString();
        if (text.startsWith(name) && text.length() > name.length()) {
            String rest = text.substring(name.length()).stripLeading();
            if (rest.startsWith(":") || rest.startsWith("\uff1a")) return rest.substring(1).strip();
        }
        // Some values start with a shorter name.
        int colon = text.indexOf(": ");
        return colon < 0 ? text : text.substring(colon + 2);
    }

    @Override
    protected String description(int index) {
        Tooltip tooltip = access().pyroclast$tooltip().apply(value(index));
        if (tooltip == null) return description;
        String text = ((TooltipAccessor) tooltip).pyroclast$message().getString();
        return description.isEmpty() ? text : description + " " + text;
    }

    @Override
    protected void set(int index) {
        option.set(value(index));
    }

    @Override
    protected Runnable afterwards() {
        return afterwards;
    }
}
