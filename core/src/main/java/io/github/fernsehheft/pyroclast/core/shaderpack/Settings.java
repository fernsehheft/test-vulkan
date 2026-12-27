package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What the programs of a pack ask for through constants and comments: buffer formats, the shadow map and so on. */
public final class Settings {
    private static final Pattern CONSTANT = Pattern.compile("\\bconst\\s+(\\w+)\\s+(\\w+)\\s*=\\s*([^;]+);");
    private static final Pattern OLD_FORMAT = Pattern.compile("/\\*\\s*(\\w+)FORMAT\\s*:\\s*(\\w+)\\s*\\*/");
    private static final Pattern OLD_SHADOW = Pattern.compile("/\\*\\s*(SHADOWRES|SHADOWHPL)\\s*:\\s*([\\d.]+)\\s*\\*/");
    private static final List<String> OLD_BUFFERS = List.of("gcolor", "gdepth", "gnormal", "composite", "gaux1", "gaux2", "gaux3", "gaux4");
    /** The number of color buffers a pack can use. */
    public static final int BUFFERS = 16;
    public static final int SHADOW_COLORS = 8;

    private final Map<String, String> constants = new HashMap<>();
    private final Set<Integer> usedBuffers = new HashSet<>();

    /** The number of a color buffer, or -1 for another name. */
    public static int buffer(String name) {
        if (name.startsWith("colortex")) {
            int index = suffix(name, 8);
            return index < BUFFERS ? index : -1;
        }
        return OLD_BUFFERS.indexOf(name);
    }

    /** The number of one or two digits that a name ends with, or -1. */
    static int suffix(String name, int from) {
        int digits = name.length() - from;
        if (digits < 1 || digits > 2) return -1;
        int result = 0;
        for (int i = from; i < name.length(); i++) {
            int digit = name.charAt(i) - '0';
            if (digit < 0 || digit > 9) return -1;
            result = result * 10 + digit;
        }
        return result;
    }

    static Map<String, String> constants(String source) {
        Map<String, String> result = new HashMap<>();
        Matcher m = CONSTANT.matcher(source);
        while (m.find()) result.put(m.group(2), m.group(3).strip());
        m = OLD_FORMAT.matcher(source);
        while (m.find()) result.put(m.group(1).toLowerCase(java.util.Locale.ROOT) + "Format", m.group(2));
        m = OLD_SHADOW.matcher(source);
        while (m.find()) result.put(m.group(1).equals("SHADOWRES") ? "shadowMapResolution" : "shadowDistance", m.group(2));
        return result;
    }

    void add(Map<String, String> program) {
        constants.putAll(program);
    }

    void use(int buffer) {
        usedBuffers.add(buffer);
    }

    public boolean uses(int buffer) {
        return usedBuffers.contains(buffer);
    }

    private String ofBuffer(int buffer, String suffix) {
        String value = constants.get("colortex" + buffer + suffix);
        return value != null || buffer >= OLD_BUFFERS.size() ? value : constants.get(OLD_BUFFERS.get(buffer) + suffix);
    }

    public String format(int buffer) {
        String format = ofBuffer(buffer, "Format");
        return format == null ? "RGBA8" : format;
    }

    public boolean clears(int buffer) {
        return !"false".equals(ofBuffer(buffer, "Clear"));
    }

    /** Returns null if the pack does not set a color. */
    public float[] clearColor(int buffer) {
        return color(ofBuffer(buffer, "ClearColor"));
    }

    static float[] color(String value) {
        if (value == null) return null;
        Matcher m = Pattern.compile("vec4\\s*\\(([^)]*)\\)").matcher(value);
        if (!m.find()) return null;
        String[] parts = m.group(1).split(",");
        float[] result = new float[4];
        try {
            for (int i = 0; i < 4; i++) result[i] = (float) Preprocessor.number(parts[Math.min(i, parts.length - 1)].strip());
        } catch (NumberFormatException e) {
            return null;
        }
        return result;
    }

    public String text(String name, String fallback) {
        return constants.getOrDefault(name, fallback);
    }

    public float number(String name, float fallback) {
        String value = constants.get(name);
        if (value == null) return fallback;
        try {
            String v = value.replaceAll("[()\\s]", "");
            return v.startsWith("-") ? -(float) Preprocessor.number(v.substring(1)) : (float) Preprocessor.number(v);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public boolean flag(String name, boolean fallback) {
        String value = constants.get(name);
        return value == null ? fallback : value.equals("true");
    }
}
