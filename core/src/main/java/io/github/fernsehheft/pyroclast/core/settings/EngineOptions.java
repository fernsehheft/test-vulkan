package io.github.fernsehheft.pyroclast.core.settings;

import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Pyroclast's own options, which the game does not know, in {@code config/pyroclast.properties}. */
public final class EngineOptions {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");

    /** Whether sides of blocks that point away from the camera are left out. */
    public static volatile boolean skipHiddenSides = true;

    private static Path file;

    private EngineOptions() {}

    public static void load(Path configFolder) {
        file = configFolder.resolve("pyroclast.properties");
        Properties values = new Properties();
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file)) {
                values.load(reader);
            } catch (IOException | IllegalArgumentException e) {
                LOGGER.warn("Could not read {}, using the defaults", file, e);
            }
        }
        Shortcut.load(values);
        skipHiddenSides = Boolean.parseBoolean(values.getProperty("skipHiddenSides", "true"));
    }

    public static void save() {
        if (file == null) return;
        Properties values = new Properties();
        values.setProperty("skipHiddenSides", String.valueOf(skipHiddenSides));
        Shortcut.save(values);
        try {
            Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(file)) {
                values.store(writer, "Pyroclast");
            }
        } catch (IOException e) {
            LOGGER.warn("Could not write {}", file, e);
        }
    }
}
