package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.entity.LooseEntities;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntitySection.class)
abstract class EntitySectionMixin implements LooseEntities.Section {
    @Unique private final List<Entity> pyroclast$obstacles = new ArrayList<>(0);

    @Override
    public List<Entity> pyroclast$obstacles() {
        return pyroclast$obstacles;
    }

    @Inject(method = "add", at = @At("RETURN"))
    private void pyroclast$add(EntityAccess added, CallbackInfo ci) {
        if (added instanceof Entity entity && !LooseEntities.isLoose(entity)) pyroclast$obstacles.add(entity);
    }

    @Inject(method = "remove", at = @At("RETURN"))
    private void pyroclast$remove(EntityAccess removed, CallbackInfoReturnable<Boolean> cir) {
        if (removed instanceof Entity && !LooseEntities.isLoose(removed)) pyroclast$obstacles.remove(removed);
    }
}
