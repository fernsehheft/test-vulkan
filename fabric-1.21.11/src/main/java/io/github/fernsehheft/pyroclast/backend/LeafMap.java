package io.github.fernsehheft.pyroclast.backend;

import io.github.fernsehheft.pyroclast.core.BlockSides;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LeavesBlock;

/** Looks up each block at most once. Reading the world works no matter which mod draws the blocks. */
public final class LeafMap implements BlockSides.Leaves {
    private static final int SIZE = 20;
    private static final byte LEAVES = 1, OTHER = 2;

    private final BlockGetter level;
    private final BlockPos origin;
    private final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
    private final byte[] known = new byte[SIZE * SIZE * SIZE];

    public LeafMap(BlockGetter level, SectionPos section) {
        this.level = level;
        origin = section.origin();
    }

    @Override
    public boolean at(int x, int y, int z) {
        int i = ((y + 2) * SIZE + z + 2) * SIZE + x + 2;
        if (known[i] == 0) known[i] = level.getBlockState(position.setWithOffset(origin, x, y, z)).getBlock() instanceof LeavesBlock ? LEAVES : OTHER;
        return known[i] == LEAVES;
    }
}
