package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.backend.SectionDraws;
import io.github.fernsehheft.pyroclast.backend.VisibleSections;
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

    @Override
    public SectionDraws pyroclast$draws() {
        SectionDraws draws = pyroclast$draws;
        if (draws == null) pyroclast$draws = draws = new SectionDraws((SectionMesh) this);
        return draws;
    }

    @Inject(method = {"uploadMeshLayer", "uploadLayerIndexBuffer", "close"}, at = @At("TAIL"))
    private void pyroclast$otherBuffers(CallbackInfo ci) {
        pyroclast$draws = null;
        VisibleSections.meshChanged();
    }
}
