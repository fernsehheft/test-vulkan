package io.github.fernsehheft.pyroclast.world;

import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

/** Generates new landscape in singleplayer faster. The worlds stay the same. */
public final class FastWorlds {
    /** C2ME has its own, more thorough ways to do this. */
    private static final boolean OTHER_MOD = FabricLoader.getInstance().isModLoaded("c2me");
    /** How far the game may move a stronghold, in chunks: 112 blocks along both axes, and rounding. */
    private static final double MOST_MOVED = 13;

    private FastWorlds() {}

    public static boolean isEnabled() {
        return EngineOptions.fastWorlds && !OTHER_MOD;
    }

    /** Generators of other mods may not be made for several threads. */
    public static boolean isEnabled(ChunkGenerator generator) {
        return isEnabled() && generator.getClass() == NoiseBasedChunkGenerator.class;
    }

    /**
     * Whether a chunk is closer to the middle of the world than the first ring of strongholds can be.
     *
     * @param distance of the rings. The first one is 4 times as far away, give or take 1.25 times
     */
    public static boolean isInsideRings(int distance, int x, int z) {
        double nearest = 2.75 * distance - MOST_MOVED;
        return nearest > 0 && (double) x * x + (double) z * z < nearest * nearest;
    }
}
