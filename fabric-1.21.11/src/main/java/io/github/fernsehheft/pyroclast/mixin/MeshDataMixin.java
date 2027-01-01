package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.vertex.MeshData;
import io.github.fernsehheft.pyroclast.backend.SectionDraws;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.fernsehheft.pyroclast.core.PackedVertices;
import java.nio.ByteBuffer;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MeshData.class)
abstract class MeshDataMixin implements SectionDraws.Sided {
    @Unique private int @Nullable [] pyroclast$sides;
    @Unique private boolean pyroclast$packed;

    @Override
    public int @Nullable [] pyroclast$sides() {
        return pyroclast$sides;
    }

    @Override
    public void pyroclast$setSides(int[] sides) {
        pyroclast$sides = sides;
    }

    @Override
    public boolean pyroclast$isPacked() {
        return pyroclast$packed;
    }

    @Override
    public void pyroclast$setPacked() {
        pyroclast$packed = true;
    }

    @ModifyReturnValue(method = "vertexBuffer", at = @At("RETURN"))
    private ByteBuffer pyroclast$packedPart(ByteBuffer vertices) {
        return pyroclast$packed ? vertices.limit(vertices.position() + vertices.remaining() / (PackedVertices.GAME_SIZE / PackedVertices.SIZE)) : vertices;
    }
}
