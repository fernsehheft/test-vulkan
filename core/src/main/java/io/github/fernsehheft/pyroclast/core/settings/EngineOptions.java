package io.github.fernsehheft.pyroclast.core.settings;

import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Pyroclast's own options, which the game does not know, in {@code config/pyroclast.properties}. */
public final class EngineOptions {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");

    /** Whether sides of blocks that point away from the camera are left out. */
    public static volatile boolean skipHiddenSides = true;

    /** Whether the vertices of the terrain are stored in half the memory. Takes effect on terrain that is built afterwards. */
    public static volatile boolean packTerrain = true;

    /** Whether sides between two blocks of leaves are left out far away. Needs {@link #skipHiddenSides}. */
    public static volatile boolean skipInnerLeaves = true;

    /** Whether quads without holes are drawn like solid blocks even if their block has other quads with holes. Needs {@link #skipHiddenSides}. */
    public static volatile boolean solidQuads = true;

    /** Whether new landscape in singleplayer is generated faster. */
    public static volatile boolean fastWorlds = true;

    /** Whether finished frames are handed to the window on a thread of their own. Only read when the game starts. */
    public static volatile boolean presentThread = true;

    /** Mods, by id or by the start of a class name, whose HUD code has to run in every frame. Only read in 1.20.1. */
    public static volatile List<String> hudEveryFrame = List.of();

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
        skipInnerLeaves = Boolean.parseBoolean(System.getProperty("pyroclast.skipInnerLeaves", values.getProperty("skipInnerLeaves", "true")));
        solidQuads = Boolean.parseBoolean(System.getProperty("pyroclast.solidQuads", values.getProperty("solidQuads", "true")));
        fastWorlds = Boolean.parseBoolean(System.getProperty("pyroclast.fastWorlds", values.getProperty("fastWorlds", "true")));
        presentThread = Boolean.parseBoolean(System.getProperty("pyroclast.presentThread", values.getProperty("presentThread", "true")));
        packTerrain = Boolean.parseBoolean(System.getProperty("pyroclast.packTerrain", values.getProperty("packTerrain", "true")));
        hudEveryFrame = Arrays.stream(values.getProperty("hudEveryFrame", "").split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    public static void save() {
        if (file == null) return;
        Properties values = new Properties();
        values.setProperty("skipHiddenSides", String.valueOf(skipHiddenSides));
        values.setProperty("skipInnerLeaves", String.valueOf(skipInnerLeaves));
        values.setProperty("solidQuads", String.valueOf(solidQuads));
        values.setProperty("fastWorlds", String.valueOf(fastWorlds));
        values.setProperty("presentThread", String.valueOf(presentThread));
        values.setProperty("packTerrain", String.valueOf(packTerrain));
        values.setProperty("hudEveryFrame", String.join(",", hudEveryFrame));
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
