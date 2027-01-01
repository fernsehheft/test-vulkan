package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.vertex.MeshData;
import io.github.fernsehheft.pyroclast.backend.SectionDraws;
import io.github.fernsehheft.pyroclast.backend.VisibleSections;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CompiledSectionMesh.class)
abstract class CompiledSectionMeshMixin implements SectionDraws.Holder {
    @Unique private @Nullable SectionDraws pyroclast$draws;
    @Unique private final int[][] pyroclast$sides = new int[ChunkSectionLayer.values().length][];
    @Unique private final boolean[] pyroclast$packed = new boolean[ChunkSectionLayer.values().length];

    @Override
    public SectionDraws pyroclast$draws() {
        SectionDraws draws = pyroclast$draws;
        if (draws == null) pyroclast$draws = draws = new SectionDraws((SectionMesh) this);
        return draws;
    }

    @Override
    public int @Nullable [] pyroclast$sides(ChunkSectionLayer layer) {
        return pyroclast$sides[layer.ordinal()];
    }

    @Override
    public boolean pyroclast$isPacked(ChunkSectionLayer layer) {
        return pyroclast$packed[layer.ordinal()];
    }

    @Inject(method = "uploadMeshLayer", at = @At("HEAD"))
    private void pyroclast$takeSides(ChunkSectionLayer layer, MeshData mesh, long node, CallbackInfo ci) {
        pyroclast$sides[layer.ordinal()] = ((SectionDraws.Sided) mesh).pyroclast$sides();
        pyroclast$packed[layer.ordinal()] = ((SectionDraws.Sided) mesh).pyroclast$isPacked();
    }

    @Inject(method = {"uploadMeshLayer", "uploadLayerIndexBuffer", "close"}, at = @At("TAIL"))
    private void pyroclast$otherBuffers(CallbackInfo ci) {
        pyroclast$draws = null;
        VisibleSections.meshChanged();
    }
}
