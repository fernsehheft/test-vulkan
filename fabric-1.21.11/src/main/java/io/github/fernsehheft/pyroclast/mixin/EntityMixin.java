package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.fernsehheft.pyroclast.entity.LooseEntities;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Entity.class)
abstract class EntityMixin implements LooseEntities.Mover {
    @Unique private boolean pyroclast$looksForObstacles;

    @Override
    public boolean pyroclast$looksForObstacles() {
        return pyroclast$looksForObstacles;
    }

    @Override
    public void pyroclast$setLooksForObstacles(boolean looks) {
        pyroclast$looksForObstacles = looks;
    }

    @WrapOperation(method = "collide", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;getEntityCollisions(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"))
    private List<VoxelShape> pyroclast$skipLoose(Level level, Entity entity, AABB box, Operation<List<VoxelShape>> original) {
        pyroclast$looksForObstacles = LooseEntities.isLoose(this);
        try {
            return original.call(level, entity, box);
        } finally {
            pyroclast$looksForObstacles = false;
        }
    }
}
