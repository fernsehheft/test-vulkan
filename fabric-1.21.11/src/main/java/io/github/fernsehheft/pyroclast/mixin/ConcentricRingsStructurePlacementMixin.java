package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.world.FastWorlds;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ConcentricRingsStructurePlacement.class)
abstract class ConcentricRingsStructurePlacementMixin {
    @Shadow @Final private int distance;

    /** Near the middle of the world there are no strongholds, so chunks there need not wait for their places. */
    @Inject(method = "isPlacementChunk", at = @At("HEAD"), cancellable = true)
    private void pyroclast$skipNearMiddle(ChunkGeneratorStructureState state, int x, int z, CallbackInfoReturnable<Boolean> cir) {
        if (FastWorlds.isEnabled() && FastWorlds.isInsideRings(distance, x, z)) cir.setReturnValue(false);
    }
}
