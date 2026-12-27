package io.github.fernsehheft.pyroclast.core.shaderpack;

/** How many pixels a pack draws. The picture is brought to the size of the window with AMD FSR 1. */
public enum Upscaling {
    OFF("Off", 1),
    ULTRA_QUALITY("Ultra Quality", 1.3f),
    QUALITY("Quality", 1.5f),
    BALANCED("Balanced", 1.7f),
    PERFORMANCE("Performance", 2);

    /** What players read. */
    public final String title;
    /** Width of the window divided by the width that the pack draws. */
    public final float factor;

    Upscaling(String title, float factor) {
        this.title = title;
        this.factor = factor;
    }

    int scale(int size) {
        return Math.max(1, Math.round(size / factor));
    }

    public Upscaling next() {
        return values()[(ordinal() + 1) % values().length];
    }

    static Upscaling of(String name) {
        for (Upscaling value : values()) if (value.name().equalsIgnoreCase(name)) return value;
        return OFF;
    }
}
