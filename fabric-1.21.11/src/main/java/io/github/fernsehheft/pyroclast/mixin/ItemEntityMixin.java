package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.fernsehheft.pyroclast.entity.LooseEntities;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemEntity.class)
abstract class ItemEntityMixin {
    /** In singleplayer, each item looks in every tick whether it is stuck in something. */
    @WrapOperation(method = "tick", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;noCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z"))
    private boolean pyroclast$skipLoose(Level level, Entity entity, AABB box, Operation<Boolean> original) {
        LooseEntities.Mover mover = (LooseEntities.Mover) this;
        mover.pyroclast$setLooksForObstacles(LooseEntities.isLoose(this));
        try {
            return original.call(level, entity, box);
        } finally {
            mover.pyroclast$setLooksForObstacles(false);
        }
    }
}
