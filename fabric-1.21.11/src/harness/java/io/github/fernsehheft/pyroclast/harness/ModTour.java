package io.github.fernsehheft.pyroclast.harness;

import io.github.fernsehheft.pyroclast.harness.mixin.KeyMappingAccessor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Visits everything other mods add to the game: menus, their settings, and what their keys do. */
final class ModTour {
    private static final Logger LOGGER = LoggerFactory.getLogger("Harness");

    static void script(Minecraft mc) {
        Harness.commands(mc, "gamemode survival @a", "effect give @a minecraft:night_vision 1000 0 true", "effect give @a minecraft:speed 1000 0 true",
                "fill -4 109 -4 4 109 8 minecraft:stone", "setblock 2 110 3 minecraft:chest", "setblock -2 110 3 minecraft:furnace",
                "setblock 0 110 4 minecraft:oak_sign", "give @a minecraft:diamond_sword[enchantments={sharpness:1}]",
                "give @a minecraft:shulker_box", "give @a minecraft:bread 12", "give @a minecraft:filled_map",
                "item replace entity @a armor.chest with minecraft:diamond_chestplate",
                "summon cow 3 110 5 {NoAI:1b}", "summon zombie -3 110 5 {NoAI:1b}", "summon armor_stand 1 110 6",
                "tp @a 0.5 110 0.5 0 10");
        Harness.settle(mc);
        Harness.shot(mc, "world");
        Harness.run(() -> mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT));
        Harness.pause(15);
        Harness.shot(mc, "third_person");
        Harness.run(() -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
        visit(mc, "inventory", () -> new InventoryScreen(mc.player));
        Harness.commands(mc, "gamemode creative @a");
        Harness.pause(10);
        visit(mc, "creative", () -> new CreativeModeInventoryScreen(mc.player, mc.player.connection.enabledFeatures(), true));
        visit(mc, "pause", () -> new PauseScreen(true));
        visit(mc, "options", () -> new OptionsScreen(null, mc.options));
        visit(mc, "video", () -> new VideoSettingsScreen(null, mc, mc.options));
        visit(mc, "chat", () -> new ChatScreen("", false));
        visit(mc, "advancements", () -> new AdvancementsScreen(mc.player.connection.getAdvancements()));
        // The mods are only complete now, so the rest is planned when its turn comes.
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            String id = mod.getMetadata().getId();
            if (hasSettings(id)) visit(mc, "settings_" + id, () -> settings(id));
        }
        for (KeyMapping key : addedKeys(mc)) {
            Harness.run(() -> {
                LOGGER.info("Tour: key {}", key.getName());
                ((KeyMappingAccessor) key).harness$setClickCount(1);
                key.setDown(true);
            });
            Harness.pause(3);
            Harness.run(() -> key.setDown(false));
            Harness.pause(12);
            Harness.shot(mc, "key_" + key.getName());
            Harness.run(() -> mc.setScreen(null));
            Harness.pause(3);
        }
        Harness.commands(mc, "execute in minecraft:the_nether run tp @a 0.5 70 0.5 0 0");
        Harness.pause(200);
        Harness.shot(mc, "nether");
        Harness.commands(mc, "execute in minecraft:overworld run tp @a 0.5 110 0.5 0 15");
        Harness.pause(100);
        Harness.run(() -> mc.getWindow().setWindowed(1000, 700));
        Harness.pause(20);
        Harness.shot(mc, "resized");
        Harness.reload(mc);
        Harness.shot(mc, "reloaded");
        Harness.run(() -> LOGGER.info("Tour: finished"));
    }

    private static void visit(Minecraft mc, String name, Supplier<Screen> screen) {
        Harness.run(() -> {
            LOGGER.info("Tour: screen {}", name);
            try {
                Screen opened = screen.get();
                if (opened != null) mc.setScreen(opened);
            } catch (RuntimeException | LinkageError e) {
                LOGGER.error("Tour: could not open {}", name, e);
            }
        });
        Harness.pause(12);
        Harness.shot(mc, name);
        Harness.run(() -> mc.setScreen(null));
        Harness.pause(3);
    }

    private static boolean hasSettings(String id) {
        try {
            return (boolean) Class.forName("com.terraformersmc.modmenu.ModMenu").getMethod("hasConfigScreen", String.class).invoke(null, id);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    private static Screen settings(String id) {
        try {
            return (Screen) Class.forName("com.terraformersmc.modmenu.ModMenu").getMethod("getConfigScreen", String.class, Screen.class).invoke(null, id, null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e.getCause() == null ? e : e.getCause());
        }
    }

    private static List<KeyMapping> addedKeys(Minecraft mc) {
        Set<KeyMapping> own = Collections.newSetFromMap(new IdentityHashMap<>());
        List<KeyMapping> added = new ArrayList<>();
        try {
            for (Field field : Options.class.getDeclaredFields()) {
                field.setAccessible(true);
                if (field.getType() == KeyMapping.class) own.add((KeyMapping) field.get(mc.options));
                if (field.getType() == KeyMapping[].class) {
                    for (KeyMapping key : (KeyMapping[]) field.get(mc.options)) added.add(key);
                }
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
        added.removeIf(key -> own.contains(key) || key.getName().startsWith("key.hotbar.") || key.getName().startsWith("key.debug."));
        return added;
    }

    private ModTour() {}
}
