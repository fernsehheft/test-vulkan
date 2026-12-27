package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The packs that the player has installed, and which one is in use. */
public final class PackLibrary {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");

    /** Where players put their packs. */
    public final Path folder;
    private final Path config;
    private String selected = "";
    private boolean enabled = true;
    private Upscaling upscaling;

    public PackLibrary(Path gameFolder) {
        this.folder = gameFolder.resolve("shaderpacks");
        this.config = gameFolder.resolve("config").resolve("pyroclast-shaders.properties");
        Properties properties = read(config);
        selected = properties.getProperty("shaderPack", "");
        enabled = !"false".equals(properties.getProperty("enabled"));
        upscaling = Upscaling.of(properties.getProperty("upscaling", ""));
    }

    /** File names of all packs in alphabetical order. */
    public List<String> names() {
        try {
            Files.createDirectories(folder);
            try (var paths = Files.list(folder)) {
                return paths.filter(PackFiles::isPack).map(p -> p.getFileName().toString()).sorted(String.CASE_INSENSITIVE_ORDER).toList();
            }
        } catch (IOException e) {
            LOGGER.warn("Could not list the shader packs", e);
            return List.of();
        }
    }

    /** The chosen pack, or an empty text. It may no longer exist. */
    public String selected() {
        return selected;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void select(String name, boolean enabled) {
        this.selected = name;
        this.enabled = enabled;
        save();
    }

    public Upscaling upscaling() {
        return upscaling;
    }

    /** Counts from the next frame on. */
    public void setUpscaling(Upscaling upscaling) {
        this.upscaling = upscaling;
        save();
    }

    private void save() {
        write(config, Map.of("shaderPack", selected, "enabled", String.valueOf(enabled), "upscaling", upscaling.name().toLowerCase(Locale.ROOT)));
    }

    /** Opens a pack with the options that the player chose for it. */
    public ShaderPack open(String name, Map<String, String> macros) throws IOException {
        return new ShaderPack(name, PackFiles.open(folder.resolve(name)), macros, options(name));
    }

    /** The options that differ from the defaults of a pack. */
    public Map<String, String> options(String name) {
        Map<String, String> changes = new HashMap<>();
        read(optionsFile(name)).forEach((key, value) -> changes.put(key.toString(), value.toString()));
        return changes;
    }

    public void saveOptions(ShaderPack pack) {
        write(optionsFile(pack.name), pack.options.changes());
    }

    /** Copies packs that the player dropped onto the window. Existing ones stay as they are. */
    public void add(List<Path> files) {
        for (Path file : files) {
            Path target = folder.resolve(file.getFileName().toString());
            if (!PackFiles.isPack(file) || Files.exists(target)) continue;
            try (var paths = Files.walk(file)) {
                for (Path path : (Iterable<Path>) paths::iterator) Files.copy(path, target.resolve(file.relativize(path).toString()));
            } catch (IOException e) {
                LOGGER.warn("Could not copy {}", file, e);
            }
        }
    }

    private Path optionsFile(String name) {
        return folder.resolve(name + ".txt");
    }

    private static Properties read(Path file) {
        Properties result = new Properties();
        if (!Files.isRegularFile(file)) return result;
        try (var reader = Files.newBufferedReader(file)) {
            result.load(reader);
        } catch (IOException | IllegalArgumentException e) {
            LOGGER.warn("Could not read {}", file, e);
        }
        return result;
    }

    private static void write(Path file, Map<String, String> values) {
        StringBuilder text = new StringBuilder();
        new TreeMap<>(values).forEach((key, value) -> text.append(key).append('=').append(value.replace("\\", "\\\\")).append('\n'));
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
        } catch (IOException e) {
            LOGGER.warn("Could not write {}", file, e);
        }
    }
}
