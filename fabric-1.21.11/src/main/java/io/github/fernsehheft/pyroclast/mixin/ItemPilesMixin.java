package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.fernsehheft.pyroclast.entity.LooseEntities;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Leaves out items that are buried below others. Apart from LevelRendererMixin because it does not need Vulkan. */
@Mixin(LevelRenderer.class)
abstract class ItemPilesMixin {
    @Inject(method = "extractVisibleEntities", at = @At("HEAD"))
    private void pyroclast$beginEntities(CallbackInfo ci) {
        LooseEntities.beginFrame();
    }

    @WrapOperation(method = "extractVisibleEntities", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z"))
    private boolean pyroclast$skipBuried(EntityRenderDispatcher dispatcher, Entity entity, Frustum frustum, double x, double y, double z, Operation<Boolean> original) {
        return original.call(dispatcher, entity, frustum, x, y, z) && LooseEntities.shouldDraw(entity);
    }
}
