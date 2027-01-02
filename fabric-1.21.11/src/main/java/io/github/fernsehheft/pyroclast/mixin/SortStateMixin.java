package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.CompactVectorArray;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.fernsehheft.pyroclast.core.entity.QuadSorter;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Brings translucent quads, which includes all flat items, in the same order as the game but without comparing them one by one. */
@Mixin(MeshData.SortState.class)
abstract class SortStateMixin {
    @Shadow @Final private CompactVectorArray centroids;
    @Shadow @Final private VertexFormat.IndexType indexType;

    @Inject(method = "buildSortedIndexBuffer", at = @At("HEAD"), cancellable = true)
    private void pyroclast$sortFaster(ByteBufferBuilder to, VertexSorting sorting, CallbackInfoReturnable<ByteBufferBuilder.Result> cir) {
        // Terrain is sorted around other points, on other threads.
        if (sorting != VertexSorting.DISTANCE_TO_ORIGIN || !Shortcut.FAST_MODELS.isEnabled()) return;
        float[] distances = new float[centroids.size()];
        Vector3f center = new Vector3f();
        for (int i = 0; i < distances.length; i++) distances[i] = centroids.get(i, center).lengthSquared();
        int[] order = QuadSorter.order(distances);
        QuadSorter.writeIndices(order, to.reserve(order.length * 6 * indexType.bytes), indexType == VertexFormat.IndexType.INT);
        cir.setReturnValue(to.build());
    }
}
