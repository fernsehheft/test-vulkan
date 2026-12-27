package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.fernsehheft.pyroclast.entity.QuadMemory;
import io.github.fernsehheft.pyroclast.shaders.BlockIdConsumer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Hides block numbers in light values while a shader pack needs them, and lets whole quads be written at once. */
@Mixin(BufferBuilder.class)
abstract class BufferBuilderMixin implements BlockIdConsumer, QuadMemory {
    @Shadow @Final private ByteBufferBuilder buffer;
    @Shadow @Final private VertexFormat.Mode mode;
    @Shadow @Final private VertexFormat format;
    @Shadow @Final private int vertexSize;
    @Shadow private int vertices;
    @Shadow private boolean building;
    @Unique private int pyroclast$lightBits;

    @Override
    public void pyroclast$setLightBits(int bits) {
        pyroclast$lightBits = bits;
    }

    @Shadow
    private void endLastVertex() {
        throw new AssertionError();
    }

    @Override
    public long pyroclast$reserveQuads(int quads, VertexFormat wanted) {
        // The most vertices that the game allows in one buffer.
        if (!building || mode != VertexFormat.Mode.QUADS || format != wanted || vertices + quads * 4 > 0xffffff) return 0;
        endLastVertex();
        vertices += quads * 4;
        return buffer.reserve(quads * 4 * vertexSize);
    }

    @Override
    public int pyroclast$lightBits() {
        return pyroclast$lightBits;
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
