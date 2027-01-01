package io.github.fernsehheft.pyroclast.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.core.entity.Box;
import io.github.fernsehheft.pyroclast.entity.FastModels;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.ARGB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelPart.Cube.class)
abstract class ModelPartCubeMixin {
    @Unique private @Nullable Box pyroclast$box;
    @Unique private boolean pyroclast$baked;

    @Inject(method = "compile", at = @At("HEAD"), cancellable = true)
    private void pyroclast$drawFast(PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay, int color, CallbackInfo ci) {
        if (!pyroclast$baked) {
            pyroclast$box = FastModels.bake((ModelPart.Cube) (Object) this);
            pyroclast$baked = true;
        }
        if (pyroclast$box != null && FastModels.draw(pyroclast$box, pose, consumer, light, overlay, ARGB.toABGR(color))) ci.cancel();
    }
}
