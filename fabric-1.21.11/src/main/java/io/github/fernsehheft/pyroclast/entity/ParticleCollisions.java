package io.github.fernsehheft.pyroclast.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Most particles fly through the air, which can be found out without creating shapes and lists for each of them. */
public final class ParticleCollisions {
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();

    private ParticleCollisions() {}

    /** Whether nothing can stop a particle on its way. Looks at the same blocks as {@code BlockCollisions} of the game. */
    public static boolean isFree(Level level, AABB box, Vec3 way) {
        int x0 = Mth.floor(Math.min(box.minX, box.minX + way.x) - 1.0E-7) - 1, x1 = Mth.floor(Math.max(box.maxX, box.maxX + way.x) + 1.0E-7) + 1;
        int y0 = Mth.floor(Math.min(box.minY, box.minY + way.y) - 1.0E-7) - 1, y1 = Mth.floor(Math.max(box.maxY, box.maxY + way.y) + 1.0E-7) + 1;
        int z0 = Mth.floor(Math.min(box.minZ, box.minZ + way.z) - 1.0E-7) - 1, z1 = Mth.floor(Math.max(box.maxZ, box.maxZ + way.z) + 1.0E-7) + 1;
        BlockPos.MutableBlockPos pos = POS;
        for (int cx = SectionPos.blockToSectionCoord(x0), cxEnd = SectionPos.blockToSectionCoord(x1); cx <= cxEnd; cx++) {
            for (int cz = SectionPos.blockToSectionCoord(z0), czEnd = SectionPos.blockToSectionCoord(z1); cz <= czEnd; cz++) {
                BlockGetter blocks = level.getChunkForCollisions(cx, cz);
                if (blocks == null || blocks instanceof ChunkAccess chunk && isEmpty(chunk, y0, y1)) continue;
                for (int x = Math.max(x0, cx << 4), xEnd = Math.min(x1, (cx << 4) + 15); x <= xEnd; x++) {
                    for (int z = Math.max(z0, cz << 4), zEnd = Math.min(z1, (cz << 4) + 15); z <= zEnd; z++) {
                        int sides = (x == x0 || x == x1 ? 1 : 0) + (z == z0 || z == z1 ? 1 : 0);
                        for (int y = y0; y <= y1; y++) {
                            int edges = sides + (y == y0 || y == y1 ? 1 : 0);
                            if (edges == 3) continue;
                            BlockState state = blocks.getBlockState(pos.set(x, y, z));
                            if (state.isAir()) continue;
                            // Around the box, only blocks that reach into their neighbors count.
                            if (edges == 0 || edges == 1 && state.hasLargeCollisionShape() || edges == 2 && state.is(Blocks.MOVING_PISTON)) return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static boolean isEmpty(ChunkAccess chunk, int y0, int y1) {
        for (int s = Math.max(chunk.getSectionIndex(y0), 0), end = Math.min(chunk.getSectionIndex(y1), chunk.getSectionsCount() - 1); s <= end; s++) {
            if (!chunk.getSection(s).hasOnlyAir()) return false;
        }
        return true;
    }
}
