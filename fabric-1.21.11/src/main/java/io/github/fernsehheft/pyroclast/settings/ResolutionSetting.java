package io.github.fernsehheft.pyroclast.settings;

import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.VideoMode;
import com.mojang.blaze3d.platform.Window;
import io.github.fernsehheft.pyroclast.core.settings.Setting;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/** The video mode for fullscreen. The first value leaves the monitor as it is. */
final class ResolutionSetting extends Setting {
    private final Window window;

    ResolutionSetting(Window window) {
        super(Component.translatable("options.fullscreen.resolution").getString(), Kind.SLIDER, Impact.HIGH);
        this.window = window;
    }

    @Override
    protected int count() {
        Monitor monitor = window.findBestMonitor();
        return monitor == null ? 1 : monitor.getModeCount() + 1;
    }

    @Override
    protected int current() {
        Monitor monitor = window.findBestMonitor();
        return monitor == null ? 0 : window.getPreferredFullscreenVideoMode().map(mode -> monitor.getVideoModeIndex(mode) + 1).orElse(0);
    }

    @Override
    protected String label(int index) {
        Monitor monitor = window.findBestMonitor();
        if (monitor == null) return "-";
        int at = index < 0 ? current() : index;
        if (at == 0) return Component.translatable("options.fullscreen.current").getString();
        VideoMode mode = monitor.getMode(at - 1);
        return mode.getWidth() + "x" + mode.getHeight() + " " + mode.getRefreshRate() + " Hz";
    }

    @Override
    protected String description(int index) {
        return "The resolution and refresh rate used in fullscreen. A lower resolution is faster but blurry.";
    }

    @Override
    protected void set(int index) {
        Monitor monitor = window.findBestMonitor();
        if (monitor != null) window.setPreferredFullscreenVideoMode(index == 0 ? Optional.empty() : Optional.of(monitor.getMode(index - 1)));
    }

    @Override
    protected Runnable afterwards() {
        return window::changeFullscreenVideoMode;
    }
}
