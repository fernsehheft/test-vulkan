package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The settings of a pack. They have no list of their own: every {@code #define} with a list of values in a comment, and
 * every plain {@code #define} that is used by an {@code #ifdef}, can be changed by the player.
 */
public final class PackOptions {
    /** @param values the allowed values, "true" and "false" for a switch */
    public record Option(String name, String defaultValue, List<String> values, boolean isSwitch, String comment) {}

    private static final Pattern SWITCH = Pattern.compile("^(\\s*)(//+)?(\\s*)#define\\s+(\\w+)\\s*(//.*)?$");
    private static final Pattern VALUE = Pattern.compile("^(\\s*#define\\s+(\\w+)\\s+)(\\S+)(\\s*//.*?\\[([^\\]]*)\\].*)$");
    private static final Pattern CONSTANT = Pattern.compile("^(\\s*const\\s+(?:float|int|bool)\\s+(\\w+)\\s*=\\s*)([^;\\s]+)(\\s*;\\s*//.*?\\[([^\\]]*)\\].*)$");
    private static final Pattern CONSTANT_SWITCH = Pattern.compile("^(\\s*const\\s+bool\\s+(\\w+)\\s*=\\s*)(true|false)(\\s*;.*)$");
    private static final Pattern CONDITION = Pattern.compile("^\\s*#\\s*(?:ifdef|ifndef|if|elif)\\b(.*)$");
    private static final Pattern WORD = Pattern.compile("[A-Za-z_]\\w*");

    private final Map<String, Option> options = new TreeMap<>();
    private final Map<String, String> changed = new LinkedHashMap<>();

    static PackOptions scan(PackFiles files) {
        PackOptions result = new PackOptions();
        Map<String, Option> switches = new LinkedHashMap<>();
        java.util.Set<String> tested = new java.util.HashSet<>();
        for (String path : files.paths()) {
            if (!isShader(path)) continue;
            for (String line : files.text(path).split("\n")) {
                if (line.indexOf('#') < 0 && !line.contains("const")) continue;
                Matcher m = SWITCH.matcher(line);
                if (m.matches()) {
                    String comment = m.group(5) == null ? "" : m.group(5).replaceFirst("^/+\\s*", "");
                    switches.putIfAbsent(m.group(4), new Option(m.group(4), String.valueOf(m.group(2) == null), List.of("true", "false"), true, comment));
                    continue;
                }
                m = VALUE.matcher(line);
                if (!m.matches()) m = CONSTANT.matcher(line);
                if (m.matches()) {
                    result.addValue(m.group(2), m.group(3), m.group(5), m.group(4));
                    continue;
                }
                m = CONSTANT_SWITCH.matcher(line);
                if (m.matches()) {
                    result.options.putIfAbsent(m.group(2), new Option(m.group(2), m.group(3), List.of("true", "false"), true, ""));
                    continue;
                }
                m = CONDITION.matcher(line);
                if (m.matches()) {
                    Matcher words = WORD.matcher(m.group(1));
                    while (words.find()) tested.add(words.group());
                }
            }
        }
        String properties = files.text("/shaders.properties");
        if (properties != null) {
            for (String line : properties.split("\n")) {
                if (!line.contains(".enabled") && !CONDITION.matcher(line).matches()) continue;
                Matcher words = WORD.matcher(line);
                while (words.find()) tested.add(words.group());
            }
        }
        switches.forEach((name, option) -> {
            if (tested.contains(name)) result.options.putIfAbsent(name, option);
        });
        return result;
    }

    static boolean isShader(String path) {
        return path.matches(".*\\.(glsl|vsh|fsh|gsh|csh|tcs|tes|inc|h|settings|vert|frag)$");
    }

    private void addValue(String name, String value, String list, String comment) {
        List<String> values = new ArrayList<>();
        for (String v : list.strip().split("[\\s,]+")) if (!v.isEmpty()) values.add(v);
        if (values.isEmpty()) return;
        if (!values.contains(value)) values.add(0, value);
        String text = comment.replaceFirst("^\\s*;?\\s*/+", "").replaceFirst("\\[[^\\]]*\\]", "").strip();
        options.putIfAbsent(name, new Option(name, value, List.copyOf(values), false, text));
    }

    public Map<String, Option> all() {
        return options;
    }

    public String value(String name) {
        String value = changed.get(name);
        if (value != null) return value;
        Option option = options.get(name);
        return option == null ? null : option.defaultValue;
    }

    public void set(String name, String value) {
        Option option = options.get(name);
        if (option == null) return;
        // Values outside the list come from settings files of older pack versions.
        if (option.isSwitch && !option.values.contains(value) || value.equals(option.defaultValue)) changed.remove(name);
        else changed.put(name, value);
    }

    public void reset() {
        changed.clear();
    }

    /** What differs from the pack's defaults. */
    public Map<String, String> changes() {
        return Map.copyOf(changed);
    }

    /** The options as macros, for conditions in properties files. */
    Map<String, String> defines() {
        Map<String, String> result = new LinkedHashMap<>();
        for (Option option : options.values()) {
            String value = value(option.name);
            if (!option.isSwitch) result.put(option.name, value);
            else if (value.equals("true")) result.put(option.name, "");
        }
        return result;
    }

    /** Writes the changed values into the source of a file. */
    String apply(String source) {
        if (changed.isEmpty()) return source;
        StringBuilder result = new StringBuilder(source.length() + 64);
        for (String line : source.split("\n", -1)) {
            if (result.length() > 0) result.append('\n');
            result.append(line.contains("#define") || line.contains("const") ? applyLine(line) : line);
        }
        return result.toString();
    }

    private String applyLine(String line) {
        Matcher m = SWITCH.matcher(line);
        if (m.matches()) {
            String value = options.containsKey(m.group(4)) ? changed.get(m.group(4)) : null;
            if (value == null) return line;
            return (value.equals("true") ? "" : "//") + "#define " + m.group(4);
        }
        for (Pattern pattern : new Pattern[] {VALUE, CONSTANT, CONSTANT_SWITCH}) {
            m = pattern.matcher(line);
            if (!m.matches()) continue;
            String value = changed.get(m.group(2));
            return value == null ? line : m.group(1) + value + m.group(4);
        }
        return line;
    }
}
