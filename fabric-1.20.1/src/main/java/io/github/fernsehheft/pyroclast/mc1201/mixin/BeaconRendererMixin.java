package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mc1201.entity.EntityGroups;
import io.github.fernsehheft.pyroclast.mc1201.entity.ViewTest;
import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The game draws every part of every beam in the distance, also behind the player. Mods with beams use the same method. */
@Mixin(BeaconRenderer.class)
abstract class BeaconRendererMixin {
	@Inject(method = "renderBeaconBeam(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/resources/ResourceLocation;FFJII[FFF)V",
		at = @At("HEAD"), cancellable = true)
	private static void pyroclast$skipHidden(PoseStack pose, MultiBufferSource buffers, ResourceLocation texture, float partialTick, float textureScale, long time,
			int from, int height, float[] color, float beamRadius, float glowRadius, CallbackInfo ci) {
		// Shader packs also draw from where the sun is.
		if (EntityGroups.ofWorld() == null || !Shortcut.FAST_MODELS.isEnabled() || Shaders.isActive()) return;
		// The beam turns around the middle of the block, and its corners stick out further than its sides.
		float reach = 1.5F * Math.max(Math.abs(beamRadius), Math.abs(glowRadius));
		if (!ViewTest.isVisible(RenderSystem.getProjectionMatrix(), RenderSystem.getModelViewMatrix(), pose.last().pose(), 0.5F - reach, Math.min(from, from + height), 0.5F - reach,
				0.5F + reach, Math.max(from, from + height), 0.5F + reach)) {
			ci.cancel();
		}
	}
}
