package io.github.fernsehheft.pyroclast.backend;

import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.PipelineCache;
import io.github.fernsehheft.pyroclast.core.ShaderCompiler;
import io.github.fernsehheft.pyroclast.core.VulkanContext;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/** The parts of the core that the game's device and the OpenGL calls of other mods share. */
record VulkanEngine(VulkanContext context, Commands commands, ShaderCompiler shaders, PipelineCache pipelineCache) {
    static VulkanEngine create(long window) {
        VulkanContext context = new VulkanContext(window, Boolean.getBoolean("pyroclast.validation"));
        Path cache = FabricLoader.getInstance().getGameDir().resolve(".cache").resolve("pyroclast");
        return new VulkanEngine(context, new Commands(context), new ShaderCompiler(context, cache.resolve("shaders")),
                new PipelineCache(context, cache.resolve("pipelines.bin")));
    }
}
