package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.fernsehheft.pyroclast.shaders.HandRenderer;
import io.github.fernsehheft.pyroclast.shaders.Shaders;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CachedPerspectiveProjectionMatrixBuffer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionfc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin implements HandRenderer {
    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private Camera mainCamera;
    @Shadow @Final private CachedPerspectiveProjectionMatrixBuffer hud3dProjectionMatrixBuffer;
    /** How the view shakes while the player walks. */
    @Unique private final Matrix4f pyroclast$bobbing = new Matrix4f();
    @Unique private boolean pyroclast$handDrawn;

    @Shadow
    private float getFov(Camera camera, float partialTick, boolean changes) {
        throw new AssertionError();
    }

    @Shadow
    private void renderItemInHand(float partialTick, boolean sleeping, Matrix4f modelView) {
        throw new AssertionError();
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void pyroclast$loadPack(DeltaTracker delta, CallbackInfo ci) {
        pyroclast$handDrawn = false;
        Shaders.beforeFrame();
    }

    // Programs of packs compute positions from the projection alone, so the shaking has to be a part of the view.

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lorg/joml/Matrix4f;mul(Lorg/joml/Matrix4fc;)Lorg/joml/Matrix4f;", remap = false))
    private Matrix4f pyroclast$keepBobbing(Matrix4f projection, Matrix4fc bobbing, Operation<Matrix4f> original) {
        if (!Shaders.isActive()) return original.call(projection, bobbing);
        pyroclast$bobbing.set(bobbing);
        // The game divides zero by zero when a frame falls exactly on a tick. In the view, that would keep it searching for a frustum forever.
        if (!pyroclast$bobbing.isFinite()) pyroclast$bobbing.identity();
        return projection;
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lorg/joml/Matrix4f;rotation(Lorg/joml/Quaternionfc;)Lorg/joml/Matrix4f;", remap = false))
    private Matrix4f pyroclast$addBobbing(Matrix4f view, Quaternionfc rotation, Operation<Matrix4f> original) {
        Matrix4f result = original.call(view, rotation);
        return Shaders.isActive() ? result.mulLocal(pyroclast$bobbing) : result;
    }

    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void pyroclast$skipSecondHand(float partialTick, boolean sleeping, Matrix4f modelView, CallbackInfo ci) {
        if (pyroclast$handDrawn && !Shaders.isDrawing()) ci.cancel();
    }

    @Override
    public void pyroclast$drawHand(Matrix4fc modelView) {
        pyroclast$handDrawn = true;
        float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        boolean sleeping = minecraft.getCameraEntity() instanceof LivingEntity living && living.isSleeping();
        GpuBufferSlice projection = RenderSystem.getProjectionMatrixBuffer();
        ProjectionType type = RenderSystem.getProjectionType();
        RenderSystem.setProjectionMatrix(hud3dProjectionMatrixBuffer.getBuffer(minecraft.getWindow().getWidth(), minecraft.getWindow().getHeight(),
                getFov(mainCamera, partialTick, false)), ProjectionType.PERSPECTIVE);
        RenderSystem.getModelViewStack().pushMatrix().identity();
        try {
            renderItemInHand(partialTick, sleeping, new Matrix4f(modelView));
        } finally {
            RenderSystem.getModelViewStack().popMatrix();
            RenderSystem.setProjectionMatrix(projection, type);
        }
    }
}
