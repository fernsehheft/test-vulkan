package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.fernsehheft.pyroclast.backend.TerrainRenderer;
import io.github.fernsehheft.pyroclast.backend.VulkanDevice;
import io.github.fernsehheft.pyroclast.shaders.HandRenderer;
import io.github.fernsehheft.pyroclast.shaders.Shaders;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.SharedConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.LevelRenderState;
import net.minecraft.world.attribute.EnvironmentAttributes;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
    @Shadow @Final private ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections;
    @Shadow @Final private LevelRenderState levelRenderState;
    @Shadow @Final private SubmitNodeStorage submitNodeStorage;
    @Shadow @Final private FeatureRenderDispatcher featureRenderDispatcher;
    @Shadow @Final private RenderBuffers renderBuffers;
    @Shadow private @Nullable ViewArea viewArea;

    @Shadow
    private void submitEntities(PoseStack pose, LevelRenderState state, SubmitNodeCollector collector) {
        throw new AssertionError();
    }

    @Shadow
    private void submitBlockEntities(PoseStack pose, LevelRenderState state, SubmitNodeStorage storage) {
        throw new AssertionError();
    }

    @Inject(method = "getTransparencyChain", at = @At("HEAD"), cancellable = true)
    private void pyroclast$drawToOneTarget(CallbackInfoReturnable<PostChain> cir) {
        if (Shaders.isActive()) cir.setReturnValue(null);
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;execute(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder$Inspector;)V"))
    private void pyroclast$drawWithPack(FrameGraphBuilder graph, GraphicsResourceAllocator allocator, FrameGraphBuilder.Inspector inspector, Operation<Void> original,
            @Local(argsOnly = true) DeltaTracker delta, @Local(argsOnly = true) Camera camera, @Local(argsOnly = true, ordinal = 0) Matrix4f modelView,
            @Local(argsOnly = true, ordinal = 1) Matrix4f projection, @Local(argsOnly = true) Vector4f fogColor) {
        if (Shaders.isActive()) {
            float partialTick = delta.getGameTimeDeltaPartialTick(false);
            float sun = camera.attributeProbe().getValue(EnvironmentAttributes.SUN_ANGLE, partialTick) / 360;
            Shaders.begin(camera, partialTick, modelView, projection, fogColor, sun - (float) Math.floor(sun), viewArea == null ? null : viewArea.sections, () -> {
                PoseStack pose = new PoseStack();
                submitEntities(pose, levelRenderState, submitNodeStorage);
                submitBlockEntities(pose, levelRenderState, submitNodeStorage);
                featureRenderDispatcher.renderAllFeatures();
                renderBuffers.bufferSource().endBatch();
            });
        }
        original.call(graph, allocator, inspector);
        Shaders.finish();
    }

    /** Everything opaque is drawn when the game comes to the group of translucent blocks. */
    @WrapOperation(method = "method_62214", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;renderGroup(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayerGroup;Lcom/mojang/blaze3d/textures/GpuSampler;)V"))
    private void pyroclast$beforeTranslucent(ChunkSectionsToRender terrain, ChunkSectionLayerGroup group, GpuSampler sampler, Operation<Void> original,
            @Local(argsOnly = true) Matrix4f modelView) {
        if (group == ChunkSectionLayerGroup.TRANSLUCENT) {
            Shaders.beforeTranslucent(() -> ((HandRenderer) Minecraft.getInstance().gameRenderer).pyroclast$drawHand(modelView));
        }
        original.call(terrain, group, sampler);
    }

    @Inject(method = "prepareChunkRenders", at = @At("HEAD"), cancellable = true)
    private void pyroclast$prepareTerrain(Matrix4fc modelView, double x, double y, double z, CallbackInfoReturnable<ChunkSectionsToRender> cir) {
        // The debug wireframe has its own shader, so the game draws it.
        if (SharedConstants.DEBUG_HOTKEYS && Minecraft.getInstance().wireframe) return;
        TerrainRenderer terrain = VulkanDevice.terrain();
        ChunkSectionsToRender prepared = terrain == null ? null : terrain.prepare(visibleSections, modelView, x, y, z);
        if (prepared != null) cir.setReturnValue(prepared);
    }
}
