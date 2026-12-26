package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.backend.TerrainRenderer;
import io.github.fernsehheft.pyroclast.backend.VulkanDevice;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
    @Shadow @Final private ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections;

    @Inject(method = "prepareChunkRenders", at = @At("HEAD"), cancellable = true)
    private void pyroclast$prepareTerrain(Matrix4fc modelView, double x, double y, double z, CallbackInfoReturnable<ChunkSectionsToRender> cir) {
        // The debug wireframe has its own shader, so the game draws it.
        if (SharedConstants.DEBUG_HOTKEYS && Minecraft.getInstance().wireframe) return;
        TerrainRenderer terrain = VulkanDevice.terrain();
        ChunkSectionsToRender prepared = terrain == null ? null : terrain.prepare(visibleSections, modelView);
        if (prepared != null) cir.setReturnValue(prepared);
    }
}
