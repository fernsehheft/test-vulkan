package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import io.github.fernsehheft.pyroclast.shaders.BlockIdConsumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Hides block numbers in light values while a shader pack needs them. */
@Mixin(BufferBuilder.class)
abstract class BufferBuilderMixin implements BlockIdConsumer {
    @Unique private int pyroclast$lightBits;

    @Override
    public void pyroclast$setLightBits(int bits) {
        pyroclast$lightBits = bits;
    }

    @ModifyVariable(method = "addVertex(FFFIFFIIFFF)V", at = @At("HEAD"), argsOnly = true, ordinal = 2)
    private int pyroclast$markVertex(int light) {
        return light | pyroclast$lightBits;
    }

    @ModifyVariable(method = "setLight", at = @At("HEAD"), argsOnly = true)
    private int pyroclast$markLight(int light) {
        return light | pyroclast$lightBits;
    }

    @ModifyVariable(method = "setUv2", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int pyroclast$markBlockLight(int u) {
        return u | pyroclast$lightBits & 0xffff;
    }

    @ModifyVariable(method = "setUv2", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private int pyroclast$markSkyLight(int v) {
        return v | pyroclast$lightBits >>> 16;
    }
}
