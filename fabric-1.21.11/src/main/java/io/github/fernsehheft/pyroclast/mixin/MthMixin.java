package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.core.entity.Remainder;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Each animal and monster needs these several times per frame. The results stay the same. */
@Mixin(Mth.class)
abstract class MthMixin {
    @Inject(method = "wrapDegrees(F)F", at = @At("HEAD"), cancellable = true)
    private static void pyroclast$wrapFaster(float angle, CallbackInfoReturnable<Float> cir) {
        float rest = Remainder.of(angle, 360);
        cir.setReturnValue(rest >= 180 ? rest - 360 : rest < -180 ? rest + 360 : rest);
    }

    @Inject(method = "triangleWave", at = @At("HEAD"), cancellable = true)
    private static void pyroclast$waveFaster(float at, float length, CallbackInfoReturnable<Float> cir) {
        if (length > 0) cir.setReturnValue((Math.abs(Remainder.of(at, length) - length * 0.5F) - length * 0.25F) / (length * 0.25F));
    }
}
