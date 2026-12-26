package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.fernsehheft.pyroclast.core.shaderpack.Horizon;
import io.github.fernsehheft.pyroclast.shaders.Shaders;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SkyRenderer;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SkyRenderer.class)
abstract class SkyRendererMixin {
    @Unique private final @Nullable GpuBuffer[] pyroclast$horizon = new GpuBuffer[2];

    @Inject(method = "renderSkyDisc", at = @At("HEAD"))
    private void pyroclast$fillHorizon(int color, CallbackInfo ci) {
        if (!Shaders.isDrawing()) return;
        GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrix(), Shaders.fogColor(), new Vector3f(), new Matrix4f());
        RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
        for (int i = 0; i < 2; i++) {
            if (pyroclast$horizon[i] == null) pyroclast$horizon[i] = pyroclast$buildHorizon(i == 0);
            try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Horizon", target.getColorTextureView(), OptionalInt.empty(),
                    target.getDepthTextureView(), OptionalDouble.empty())) {
                pass.setPipeline(RenderPipelines.SKY);
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transform);
                pass.setVertexBuffer(0, pyroclast$horizon[i]);
                pass.draw(0, Horizon.VERTICES);
            }
        }
    }

    @Unique
    private static GpuBuffer pyroclast$buildHorizon(boolean top) {
        try (ByteBufferBuilder memory = ByteBufferBuilder.exactlySized(Horizon.VERTICES * DefaultVertexFormat.POSITION.getVertexSize())) {
            BufferBuilder builder = new BufferBuilder(memory, VertexFormat.Mode.TRIANGLE_FAN, DefaultVertexFormat.POSITION);
            Horizon.build(top, builder::addVertex);
            try (MeshData mesh = builder.buildOrThrow()) {
                return RenderSystem.getDevice().createBuffer(() -> "Horizon", GpuBuffer.USAGE_VERTEX, mesh.vertexBuffer());
            }
        }
    }

    @Inject(method = "close", at = @At("TAIL"))
    private void pyroclast$closeHorizon(CallbackInfo ci) {
        for (GpuBuffer buffer : pyroclast$horizon) if (buffer != null) buffer.close();
    }
}
