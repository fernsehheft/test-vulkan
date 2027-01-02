package io.github.fernsehheft.pyroclast.entity;

import io.github.fernsehheft.pyroclast.core.entity.Crowd;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Dropped items and experience, which nothing can ever bump into. The game still lets each of them look through all
 * others nearby when it moves, so twice as many take four times as long.
 */
public final class LooseEntities {
    private static final Crowd CROWD = new Crowd();

    private LooseEntities() {}

    /** Only the game's own classes, because those of mods can have other rules. */
    public static boolean isLoose(Object entity) {
        return entity.getClass() == ItemEntity.class || entity.getClass() == ExperienceOrb.class;
    }

    /** Called before the entities of a frame are collected. */
    public static void beginFrame() {
        CROWD.clear();
    }

    /** @return false if an item is buried below others that look the same */
    public static boolean shouldDraw(Entity entity) {
        if (entity.getClass() != ItemEntity.class || !Shortcut.ITEM_PILES.isEnabled() || entity.isCurrentlyGlowing() || entity.hasCustomName()) return true;
        ItemStack stack = ((ItemEntity) entity).getItem();
        // Others can look different although they are the same item, for example potions.
        if (!stack.getComponentsPatch().isEmpty()) return true;
        return CROWD.add(entity.getX(), entity.getY(), entity.getZ(), System.identityHashCode(stack.getItem()) & 0x7ffffff);
    }

    /** An entity that is looking for something it could bump into. */
    public interface Mover {
        boolean pyroclast$looksForObstacles();

        void pyroclast$setLooksForObstacles(boolean looks);
    }

    /** A part of the world that knows which of its entities are not loose. */
    public interface Section {
        List<Entity> pyroclast$obstacles();
    }
}
