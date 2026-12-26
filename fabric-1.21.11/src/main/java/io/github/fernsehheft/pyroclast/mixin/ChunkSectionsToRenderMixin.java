package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.textures.GpuSampler;
import io.github.fernsehheft.pyroclast.backend.TerrainRenderer;
import io.github.fernsehheft.pyroclast.backend.VulkanDevice;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChunkSectionsToRender.class)
abstract class ChunkSectionsToRenderMixin {
    @Inject(method = "renderGroup", at = @At("HEAD"), cancellable = true)
    private void pyroclast$drawTerrain(ChunkSectionLayerGroup group, GpuSampler sampler, CallbackInfo ci) {
        TerrainRenderer terrain = VulkanDevice.terrain();
        if (terrain != null && terrain.draw((ChunkSectionsToRender) (Object) this, group, sampler)) ci.cancel();
    }
}
