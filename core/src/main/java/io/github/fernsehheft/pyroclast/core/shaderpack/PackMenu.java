package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The menus that a pack describes for its options. */
public final class PackMenu {
    public enum Kind { EMPTY, PROFILE, MENU, OPTION }

    /** @param name of the menu or option */
    public record Entry(Kind kind, String name) {}

    private static final Entry EMPTY = new Entry(Kind.EMPTY, "");

    public final ShaderPack pack;
    private final String language;
    private final Set<String> sliders;

    /** @param language such as "en_us" */
    public PackMenu(ShaderPack pack, String language) {
        this.pack = pack;
        this.language = language;
        this.sliders = Set.of(new HashSet<>(List.of(words("sliders"))).toArray(String[]::new));
    }

    private String[] words(String key) {
        String text = pack.properties().get(key, "").strip();
        return text.isEmpty() ? new String[0] : text.split("\\s+");
    }

    /** @param menu an empty text for the main one */
    public List<Entry> entries(String menu) {
        String key = menu.isEmpty() ? "screen" : "screen." + menu;
        String[] words = pack.properties().get(key) == null ? new String[] {"<profile>", "*"} : words(key);
        List<Entry> result = new ArrayList<>();
        for (String word : words) {
            if (word.equals("*")) {
                addRest(result);
            } else if (word.equals("<empty>")) {
                result.add(EMPTY);
            } else if (word.equals("<profile>")) {
                if (!pack.profiles().isEmpty()) result.add(new Entry(Kind.PROFILE, ""));
            } else if (word.startsWith("[") && word.endsWith("]")) {
                result.add(new Entry(Kind.MENU, word.substring(1, word.length() - 1)));
            } else if (pack.options.all().containsKey(word)) {
                result.add(new Entry(Kind.OPTION, word));
            }
        }
        return result;
    }

    /** All options that no menu mentions. */
    private void addRest(List<Entry> result) {
        Set<String> mentioned = new HashSet<>();
        pack.properties().all().forEach((key, value) -> {
            if ((key.equals("screen") || key.startsWith("screen.")) && !key.endsWith("columns")) mentioned.addAll(List.of(value.strip().split("\\s+")));
        });
        for (String name : pack.options.all().keySet()) if (!mentioned.contains(name)) result.add(new Entry(Kind.OPTION, name));
    }

    public int columns(String menu) {
        try {
            return Math.max(1, Math.min(4, Integer.parseInt(pack.properties().get(menu.isEmpty() ? "screen.columns" : "screen." + menu + ".columns", "2").strip())));
        } catch (NumberFormatException e) {
            return 2;
        }
    }

    private String text(String key, String fallback) {
        String text = pack.translate(language, key);
        return text == null ? fallback : text;
    }

    public String title(String menu) {
        return menu.isEmpty() ? pack.name : text("screen." + menu, menu);
    }

    public String label(Entry entry) {
        return switch (entry.kind) {
            case EMPTY -> "";
            case MENU -> title(entry.name) + "...";
            case PROFILE -> {
                String active = pack.activeProfile();
                yield "Profile: " + (active == null ? "Custom" : text("profile." + active, active));
            }
            case OPTION -> text("option." + entry.name, entry.name) + ": " + value(entry.name);
        };
    }

    private String value(String option) {
        String value = pack.options.value(option);
        if (pack.options.all().get(option).isSwitch()) return value.equals("true") ? "On" : "Off";
        return text("prefix." + option, "") + text("value." + option + "." + value, value) + text("suffix." + option, "");
    }

    /** An explanation, or an empty text. */
    public String tooltip(Entry entry) {
        return switch (entry.kind) {
            case MENU -> text("screen." + entry.name + ".comment", "");
            case PROFILE -> text("profile.comment", "");
            case OPTION -> text("option." + entry.name + ".comment", pack.options.all().get(entry.name).comment());
            default -> "";
        };
    }

    public boolean isSlider(Entry entry) {
        return entry.kind == Kind.OPTION && sliders.contains(entry.name) && pack.options.all().get(entry.name).values().size() > 1;
    }

    /** Where a slider is, from 0 to 1. */
    public double position(Entry entry) {
        List<String> values = pack.options.all().get(entry.name).values();
        return Math.max(0, values.indexOf(pack.options.value(entry.name))) / (double) (values.size() - 1);
    }

    public void setPosition(Entry entry, double position) {
        List<String> values = pack.options.all().get(entry.name).values();
        pack.options.set(entry.name, values.get((int) Math.round(position * (values.size() - 1))));
    }

    /** Goes on to the next value. */
    public void next(Entry entry) {
        if (entry.kind == Kind.PROFILE) {
            List<String> profiles = pack.profiles();
            pack.applyProfile(profiles.get((profiles.indexOf(pack.activeProfile()) + 1) % profiles.size()));
        } else if (entry.kind == Kind.OPTION) {
            List<String> values = pack.options.all().get(entry.name).values();
            pack.options.set(entry.name, values.get((values.indexOf(pack.options.value(entry.name)) + 1) % values.size()));
        }
    }
}
