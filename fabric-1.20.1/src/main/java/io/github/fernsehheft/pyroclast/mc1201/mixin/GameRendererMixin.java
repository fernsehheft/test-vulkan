package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.fernsehheft.pyroclast.mc1201.entity.DistantMachines;
import io.github.fernsehheft.pyroclast.mc1201.shaders.HandRenderer;
import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin implements HandRenderer {
	@Shadow
	private boolean renderHand;
	/** How the view shakes while the player walks. */
	@Unique
	private final Matrix4f pyroclast$bobbing = new Matrix4f();
	@Unique
	private boolean pyroclast$handDrawn;

	@Shadow
	private void renderItemInHand(PoseStack pose, Camera camera, float partialTick) {
		throw new AssertionError();
	}

	@Shadow
	public abstract void resetProjectionMatrix(Matrix4f projection);

	@Inject(method = "render", at = @At("HEAD"))
	private void pyroclast$letBlocksWork(float partialTick, long time, boolean renderLevel, CallbackInfo ci) {
		DistantMachines.work(Minecraft.getInstance().level, partialTick);
	}

	@Inject(method = "renderLevel", at = @At("HEAD"))
	private void pyroclast$loadPack(CallbackInfo ci) {
		pyroclast$handDrawn = false;
		Shaders.beforeFrame();
	}

	// Programs of packs compute positions from the projection alone, so the shaking has to be a part of the view.

	@WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;resetProjectionMatrix(Lorg/joml/Matrix4f;)V"))
	private void pyroclast$splitProjection(GameRenderer renderer, Matrix4f projection, Operation<Void> original) {
		if (Shaders.isActive()) {
			// The matrix is also what the game passes on to the level.
			Matrix4f plain = new Matrix4f(pyroclast$plain);
			pyroclast$bobbing.set(plain).invert().mul(projection);
			// The game divides zero by zero when a frame falls exactly on a tick. In the view, that would keep it searching for a frustum forever.
			if (!pyroclast$bobbing.isFinite()) pyroclast$bobbing.identity();
			projection.set(plain);
		}
		original.call(renderer, projection);
	}

	@Unique
	private final Matrix4f pyroclast$plain = new Matrix4f();

	@WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;mulPoseMatrix(Lorg/joml/Matrix4f;)V"))
	private void pyroclast$rememberProjection(PoseStack pose, Matrix4f projection, Operation<Void> original) {
		pyroclast$plain.set(projection);
		original.call(pose, projection);
	}

	@Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setup(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V"))
	private void pyroclast$addBobbing(float partialTick, long limit, PoseStack pose, CallbackInfo ci) {
		if (!Shaders.isActive()) return;
		pose.last().pose().mul(pyroclast$bobbing);
		pose.last().normal().mul(new org.joml.Matrix3f(pyroclast$bobbing));
	}

	@WrapOperation(method = "renderItemInHand", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderHandsWithItems(FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/player/LocalPlayer;I)V"))
	private void pyroclast$drawHandOnce(ItemInHandRenderer renderer, float partialTick, PoseStack pose, MultiBufferSource.BufferSource buffers, LocalPlayer player,
			int light, Operation<Void> original) {
		if (Shaders.isDrawing() || !pyroclast$handDrawn) original.call(renderer, partialTick, pose, buffers, player, light);
	}

	@WrapOperation(method = "renderItemInHand", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ScreenEffectRenderer;renderScreenEffect(Lnet/minecraft/client/Minecraft;Lcom/mojang/blaze3d/vertex/PoseStack;)V"))
	private void pyroclast$drawEffectsLast(Minecraft minecraft, PoseStack pose, Operation<Void> original) {
		if (!Shaders.isDrawing()) original.call(minecraft, pose);
	}

	@Override
	public void pyroclast$drawHand(Camera camera, float partialTick) {
		pyroclast$handDrawn = true;
		if (!renderHand) return;
		Matrix4f projection = RenderSystem.getProjectionMatrix();
		VertexSorting sorting = RenderSystem.getVertexSorting();
		try {
			renderItemInHand(new PoseStack(), camera, partialTick);
		} finally {
			RenderSystem.setProjectionMatrix(projection, sorting);
		}
	}
}
