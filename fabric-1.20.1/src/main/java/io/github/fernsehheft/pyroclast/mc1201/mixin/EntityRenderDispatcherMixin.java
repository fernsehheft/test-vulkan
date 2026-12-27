package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.fernsehheft.pyroclast.mc1201.entity.EntityGroups;
import io.github.fernsehheft.pyroclast.mc1201.entity.KnownRenderers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderDispatcher.class)
abstract class EntityRenderDispatcherMixin {
	/** Not the source that the renderer gets, because that one may only wrap the one of the world. */
	@Inject(method = "render", at = @At("HEAD"))
	private void pyroclast$begin(Entity entity, double x, double y, double z, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light,
			CallbackInfo ci) {
		EntityGroups groups = EntityGroups.ofWorld();
		if (groups != null) groups.beginEntity(pyroclast$isKnown(entity));
	}

	@Inject(method = "render", at = @At("RETURN"))
	private void pyroclast$end(Entity entity, double x, double y, double z, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light,
			CallbackInfo ci) {
		EntityGroups groups = EntityGroups.ofWorld();
		if (groups != null) groups.endEntity(pyroclast$isKnown(entity));
	}

	@Unique
	private boolean pyroclast$isKnown(Entity entity) {
		return KnownRenderers.isKnown(((EntityRenderDispatcher) (Object) this).getRenderer(entity));
	}
}
