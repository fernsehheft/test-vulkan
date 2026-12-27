package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.fernsehheft.pyroclast.backend.VisibleSections;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets the loops over all visible sections only visit those that need something. */
@Mixin(LevelRenderer.class)
abstract class VisibleSectionsMixin {
    @Shadow @Final private ObjectArrayList<RenderSection> visibleSections;
    @Unique private ObjectArrayList<RenderSection> pyroclast$translucent;

    @ModifyExpressionValue(method = "extractVisibleBlockEntities", require = 0,
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/LevelRenderer;visibleSections:Lit/unimi/dsi/fastutil/objects/ObjectArrayList;", opcode = Opcodes.GETFIELD))
    private ObjectArrayList<RenderSection> pyroclast$withBlockEntities(ObjectArrayList<RenderSection> visible) {
        return VisibleSections.withBlockEntities(visible);
    }

    @ModifyExpressionValue(method = "compileSections", require = 0,
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/LevelRenderer;visibleSections:Lit/unimi/dsi/fastutil/objects/ObjectArrayList;", opcode = Opcodes.GETFIELD))
    private ObjectArrayList<RenderSection> pyroclast$dirty(ObjectArrayList<RenderSection> visible) {
        return VisibleSections.dirty(visible);
    }

    @Inject(method = "scheduleTranslucentSectionResort", at = @At("HEAD"))
    private void pyroclast$findTranslucent(CallbackInfo ci) {
        pyroclast$translucent = VisibleSections.translucent(visibleSections);
    }

    @ModifyExpressionValue(method = "scheduleTranslucentSectionResort", require = 0,
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/LevelRenderer;visibleSections:Lit/unimi/dsi/fastutil/objects/ObjectArrayList;", opcode = Opcodes.GETFIELD))
    private ObjectArrayList<RenderSection> pyroclast$translucent(ObjectArrayList<RenderSection> visible) {
        return pyroclast$translucent;
    }

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void pyroclast$leaveWorld(CallbackInfo ci) {
        VisibleSections.clear();
        pyroclast$translucent = null;
    }
}
