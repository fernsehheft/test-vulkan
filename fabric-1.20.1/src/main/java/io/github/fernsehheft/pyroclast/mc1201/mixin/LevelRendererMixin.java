package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.fernsehheft.pyroclast.mc1201.TerrainRenderer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import it.unimi.dsi.fastutil.objects.ObjectLists;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	@Shadow
	@Final
	private ObjectArrayList<LevelRenderer.RenderChunkInfo> renderChunksInFrustum;

	/** Leaves the game's own loop, which draws one section at a time, with nothing to do. */
	@WrapOperation(method = "renderChunkLayer", at = @At(value = "INVOKE",
		target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;listIterator(I)Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"))
	private ObjectListIterator<LevelRenderer.RenderChunkInfo> pyroclast$skipLoop(ObjectArrayList<LevelRenderer.RenderChunkInfo> list, int start,
			Operation<ObjectListIterator<LevelRenderer.RenderChunkInfo>> original) {
		return ObjectLists.<LevelRenderer.RenderChunkInfo>emptyList().listIterator();
	}

	@Inject(method = "renderChunkLayer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/ShaderInstance;apply()V", shift = At.Shift.AFTER))
	private void pyroclast$drawLayer(RenderType type, PoseStack pose, double x, double y, double z, Matrix4f projection, CallbackInfo ci) {
		TerrainRenderer.drawLayer(renderChunksInFrustum, type, x, y, z);
	}

	@Inject(method = {"applyFrustum", "allChanged", "setLevel"}, at = @At("TAIL"))
	private void pyroclast$viewChanged(CallbackInfo ci) {
		TerrainRenderer.invalidate();
	}
}
