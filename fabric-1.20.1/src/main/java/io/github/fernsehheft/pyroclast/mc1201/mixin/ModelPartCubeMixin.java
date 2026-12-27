package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.core.entity.QuadWriter;
import io.github.fernsehheft.pyroclast.mc1201.entity.FastModels;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelPart.Cube.class)
abstract class ModelPartCubeMixin {
	@Unique
	private float[] pyroclast$quads;
	@Unique
	private boolean pyroclast$baked;

	@Inject(method = "compile", at = @At("HEAD"), cancellable = true)
	private void pyroclast$drawFast(PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay,
			float red, float green, float blue, float alpha, CallbackInfo ci) {
		ModelPart.Cube cube = (ModelPart.Cube) (Object) this;
		if (!pyroclast$baked) {
			pyroclast$quads = FastModels.bake(cube);
			pyroclast$baked = true;
		}
		if (pyroclast$quads != null && FastModels.draw(cube, pyroclast$quads, pose, consumer, light, overlay,
			QuadWriter.packColor(red, green, blue, alpha))) ci.cancel();
	}
}
