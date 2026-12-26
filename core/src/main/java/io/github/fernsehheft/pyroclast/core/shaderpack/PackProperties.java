package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.LinkedHashMap;
import java.util.Map;

/** Key and value pairs in the order of the file, with continued lines joined. Later keys win. */
public final class PackProperties {
    private final Map<String, String> values = new LinkedHashMap<>();

    static PackProperties parse(String text, Map<String, String> defines) {
        PackProperties result = new PackProperties();
        if (text == null) return result;
        StringBuilder joined = new StringBuilder();
        for (String line : Preprocessor.properties(text, defines).split("\n")) {
            String l = line.strip();
            if (joined.length() == 0 && (l.isEmpty() || l.startsWith("#") || l.startsWith("!"))) continue;
            if (l.endsWith("\\")) {
                joined.append(l, 0, l.length() - 1).append(' ');
                continue;
            }
            joined.append(l);
            result.add(joined.toString());
            joined.setLength(0);
        }
        if (joined.length() > 0) result.add(joined.toString());
        return result;
    }

    private void add(String line) {
        int at = 0;
        while (at < line.length() && line.charAt(at) != '=') at++;
        if (at == line.length()) return;
        values.put(line.substring(0, at).strip(), line.substring(at + 1).strip());
    }

    public String get(String key) {
        return values.get(key);
    }

    public String get(String key, String fallback) {
        return values.getOrDefault(key, fallback);
    }

    /** True, false, or the fallback if the key is missing. */
    public boolean flag(String key, boolean fallback) {
        String value = values.get(key);
        return value == null ? fallback : value.equals("true") || value.equals("on");
    }

    public Map<String, String> all() {
        return values;
    }

    /** All entries whose key starts with the prefix, without it. */
    public Map<String, String> below(String prefix) {
        Map<String, String> result = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (key.startsWith(prefix)) result.put(key.substring(prefix.length()), value);
        });
        return result;
    }
}
