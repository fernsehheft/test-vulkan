package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.core.world.GradientNoise;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/** Gives way to other mods that replace the same method, see the priority. */
@Mixin(value = ImprovedNoise.class, priority = 500)
abstract class ImprovedNoiseMixin {
    @Shadow @Final private byte[] p;

    /**
     * @author Pyroclast
     * @reason An injection would create an object for each of the many millions of calls. The results are the same.
     */
    @Overwrite
    private double sampleAndLerp(int x, int y, int z, double dx, double dy, double dz, double fadeY) {
        return GradientNoise.sample(p, x, y, z, dx, dy, dz, fadeY);
    }
}
