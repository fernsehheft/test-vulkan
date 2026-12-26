package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.fernsehheft.pyroclast.backend.VulkanDevice;
import java.nio.ByteBuffer;
import java.util.function.Supplier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(VertexFormat.class)
abstract class VertexFormatMixin {
    /** The game overwrites one buffer for every draw, which would force a copy and a new pass each time. */
    @Inject(method = "uploadToBuffer", at = @At("HEAD"), cancellable = true)
    private static void pyroclast$useFrameMemory(GpuBuffer previous, ByteBuffer data, int usage, Supplier<String> label,
            CallbackInfoReturnable<GpuBuffer> cir) {
        cir.setReturnValue(VulkanDevice.transientBuffer(data, usage));
    }
}
