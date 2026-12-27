package io.github.fernsehheft.pyroclast.core.settings;

import io.github.fernsehheft.pyroclast.core.shaderpack.PackLibrary;
import io.github.fernsehheft.pyroclast.core.shaderpack.Upscaling;

/** How many pixels shader packs draw. */
public final class UpscalingSetting extends Setting {
    private static final Upscaling[] VALUES = Upscaling.values();

    private final PackLibrary library;

    public UpscalingSetting(PackLibrary library) {
        super("Shader Pack Upscaling", Kind.CHOICE, Impact.HIGH);
        this.library = library;
    }

    @Override
    protected int count() {
        return VALUES.length;
    }

    @Override
    protected int current() {
        return library.upscaling().ordinal();
    }

    @Override
    protected int initial() {
        return Upscaling.OFF.ordinal();
    }

    @Override
    protected String label(int index) {
        return VALUES[index < 0 ? current() : index].title;
    }

    @Override
    protected String description(int index) {
        return "Shader packs draw fewer pixels, and AMD FSR 1 enlarges the picture. More FPS if the graphics card is the limit, but fine details get softer. "
                + "Menus stay sharp. Without a shader pack, this changes nothing.";
    }

    @Override
    protected void set(int index) {
        library.setUpscaling(VALUES[index]);
    }
}
