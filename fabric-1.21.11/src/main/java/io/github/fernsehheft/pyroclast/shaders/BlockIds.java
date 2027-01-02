package io.github.fernsehheft.pyroclast.shaders;

import io.github.fernsehheft.pyroclast.core.shaderpack.ShaderPack;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jspecify.annotations.Nullable;

/** The numbers that a pack gives to blocks, so that its programs can tell them apart. */
public final class BlockIds {
    /** By state, one more than the number so that 0 means none. Null while no pack is in use. Meshes are built on other threads. */
    private static volatile char @Nullable [] ids;
    private static volatile boolean flatLight;

    private BlockIds() {}

    static void load(@Nullable ShaderPack pack) {
        if (pack == null) {
            ids = null;
            flatLight = false;
            return;
        }
        char[] result = new char[Block.BLOCK_STATE_REGISTRY.size()];
        pack.ids("block").forEach((id, names) -> {
            if (id >= 0 && id < 65535) for (String name : names) add(result, name, (char) (id + 1));
        });
        flatLight = !pack.properties().flag("oldLighting", false);
        ids = result;
    }

    /** @param name such as "stone", "minecraft:stone" or "oak_door:half=upper:open=true" */
    private static void add(char[] result, String name, char id) {
        String[] parts = name.split(":");
        int conditions = parts.length > 1 && !parts[1].contains("=") ? 2 : 1;
        Identifier key = Identifier.tryParse(conditions == 2 ? parts[0] + ":" + parts[1] : parts[0]);
        Block block = key == null ? null : BuiltInRegistries.BLOCK.getOptional(key).orElse(null);
        if (block == null) return;
        Map<String, List<String>> wanted = new HashMap<>();
        for (int i = conditions; i < parts.length; i++) {
            int at = parts[i].indexOf('=');
            if (at > 0) wanted.put(parts[i].substring(0, at), List.of(parts[i].substring(at + 1).split(",")));
        }
        for (BlockState state : block.getStateDefinition().getPossibleStates()) {
            int index = Block.getId(state);
            // The first entry that names a block wins.
            if (result[index] == 0 && matches(state, wanted)) result[index] = id;
        }
    }

    private static boolean matches(BlockState state, Map<String, List<String>> wanted) {
        for (Map.Entry<String, List<String>> entry : wanted.entrySet()) {
            Property<?> property = state.getBlock().getStateDefinition().getProperty(entry.getKey());
            if (property == null || !entry.getValue().contains(text(state, property))) return false;
        }
        return true;
    }

    private static <T extends Comparable<T>> String text(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    /** Whether a pack is in use. */
    public static boolean isActive() {
        return ids != null;
    }

    /** The bits to add to packed light values of this block: the number is in the unused high byte of each half. */
    public static int lightBits(BlockState state) {
        char[] current = ids;
        if (current == null) return 0;
        int id = current[Block.getId(state)];
        return (id & 255) << 8 | id >> 8 << 24;
    }

    /** Whether the pack shades the sides of blocks itself. */
    public static boolean isFlatLight() {
        return flatLight;
    }
}
