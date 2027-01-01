package io.github.fernsehheft.pyroclast.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.fernsehheft.pyroclast.world.FastWorlds;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.util.Util;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(targets = "net.minecraft.world.level.chunk.status.ChunkStatusTasks")
abstract class ChunkStatusTasksMixin {
    /**
     * The game builds the surfaces of all chunks one after the other on a single thread, which holds up the others. This
     * step only writes to its own chunk and only reads the biomes around it, so chunks can have their surfaces built at
     * the same time, like the game does it with the stone below.
     */
    @WrapMethod(method = "generateSurface")
    private static CompletableFuture<ChunkAccess> pyroclast$buildAtTheSameTime(WorldGenContext context, ChunkStep step, StaticCache2D<GenerationChunkHolder> around,
            ChunkAccess chunk, Operation<CompletableFuture<ChunkAccess>> original) {
        if (!FastWorlds.isEnabled(context.generator())) return original.call(context, step, around, chunk);
        return CompletableFuture.supplyAsync(() -> original.call(context, step, around, chunk), Util.backgroundExecutor().forName("surface")).thenCompose(Function.identity());
    }
}
