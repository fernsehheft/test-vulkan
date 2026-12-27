package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.vertex.MeshData;
import io.github.fernsehheft.pyroclast.backend.SectionDraws;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(MeshData.class)
abstract class MeshDataMixin implements SectionDraws.Sided {
    @Unique private int @Nullable [] pyroclast$sides;

    @Override
    public int @Nullable [] pyroclast$sides() {
        return pyroclast$sides;
    }

    @Override
    public void pyroclast$setSides(int[] sides) {
        pyroclast$sides = sides;
    }
}
