package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.world.FastWorlds;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Looks for the places of strongholds when they are needed for the first time. The game does it when a world starts, for
 * all 128, while the first chunks need the processor.
 */
@Mixin(ChunkGeneratorStructureState.class)
abstract class ChunkGeneratorStructureStateMixin {
    @Shadow @Final private Map<ConcentricRingsStructurePlacement, CompletableFuture<List<ChunkPos>>> ringPositions;
    @Unique private final Map<ConcentricRingsStructurePlacement, Holder<StructureSet>> pyroclast$later = new IdentityHashMap<>();
    @Unique private boolean pyroclast$now;

    @Shadow
    private CompletableFuture<List<ChunkPos>> generateRingPositions(Holder<StructureSet> set, ConcentricRingsStructurePlacement placement) {
        throw new AssertionError();
    }

    @Shadow
    public abstract void ensureStructuresGenerated();

    @Inject(method = "generateRingPositions", at = @At("HEAD"), cancellable = true)
    private void pyroclast$wait(Holder<StructureSet> set, ConcentricRingsStructurePlacement placement, CallbackInfoReturnable<@Nullable CompletableFuture<List<ChunkPos>>> cir) {
        if (!FastWorlds.isEnabled()) return;
        synchronized (pyroclast$later) {
            if (pyroclast$now) return;
            pyroclast$later.put(placement, set);
        }
        cir.setReturnValue(null);
    }

    @Inject(method = "getRingPositionsFor", at = @At("HEAD"))
    private void pyroclast$start(ConcentricRingsStructurePlacement placement, CallbackInfoReturnable<@Nullable List<ChunkPos>> cir) {
        ensureStructuresGenerated();
        synchronized (pyroclast$later) {
            Holder<StructureSet> set = pyroclast$later.remove(placement);
            if (set == null) return;
            pyroclast$now = true;
            try {
                ringPositions.put(placement, generateRingPositions(set, placement));
            } finally {
                pyroclast$now = false;
            }
        }
    }
}
