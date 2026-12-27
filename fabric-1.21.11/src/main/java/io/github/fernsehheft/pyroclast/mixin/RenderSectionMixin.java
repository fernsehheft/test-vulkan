package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.backend.VisibleSections;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RenderSection.class)
abstract class RenderSectionMixin {
    @Shadow private long fadeDuration;

    @Inject(method = "setSectionMesh", at = @At("TAIL"))
    private void pyroclast$newMesh(CallbackInfo ci) {
        VisibleSections.meshChanged();
    }

    @Inject(method = "setFadeDuration", at = @At("HEAD"))
    private void pyroclast$otherFade(long duration, CallbackInfo ci) {
        if (duration != fadeDuration) VisibleSections.meshChanged();
    }

    @Inject(method = "reset", at = @At("TAIL"))
    private void pyroclast$noMesh(CallbackInfo ci) {
        VisibleSections.meshChanged();
        VisibleSections.becameDirty();
    }

    @Inject(method = "setDirty", at = @At("TAIL"))
    private void pyroclast$dirty(CallbackInfo ci) {
        VisibleSections.becameDirty();
    }
}
