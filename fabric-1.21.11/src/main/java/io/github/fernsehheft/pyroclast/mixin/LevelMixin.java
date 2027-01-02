package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.entity.LooseEntities;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.entity.LevelEntityGetterAdapter;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Level.class)
abstract class LevelMixin {
    /** An item that looks for obstacles only gets those entities that can be some, in the same order. */
    @WrapOperation(method = "getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;", require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/LevelEntityGetter;get(Lnet/minecraft/world/phys/AABB;Ljava/util/function/Consumer;)V"))
    private void pyroclast$skipLoose(LevelEntityGetter<Entity> entities, AABB box, Consumer<Entity> found, Operation<Void> original, @Local(argsOnly = true) Entity mover) {
        if (mover == null || !((LooseEntities.Mover) mover).pyroclast$looksForObstacles() || !Shortcut.ITEM_PILES.isEnabled()
                || entities.getClass() != LevelEntityGetterAdapter.class) {
            original.call(entities, box, found);
            return;
        }
        ((LevelEntityGetterAdapterAccessor) entities).pyroclast$sections().forEachAccessibleNonEmptySection(box, section -> {
            List<Entity> obstacles = ((LooseEntities.Section) section).pyroclast$obstacles();
            for (int i = 0, count = obstacles.size(); i < count; i++) {
                Entity entity = obstacles.get(i);
                if (entity.getBoundingBox().intersects(box)) found.accept(entity);
            }
            return AbortableIterationConsumer.Continuation.CONTINUE;
        });
    }
}
