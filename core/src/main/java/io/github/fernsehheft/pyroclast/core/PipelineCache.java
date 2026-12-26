package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkPipelineCacheCreateInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The driver's pipeline cache, saved to disk on close. The driver rejects data from another GPU itself. */
public final class PipelineCache implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");

    public final long handle;
    private final VulkanContext ctx;
    private final Path file;

    public PipelineCache(VulkanContext ctx, Path file) {
        this.ctx = ctx;
        this.file = file;
        ByteBuffer initial = null;
        try (MemoryStack stack = stackPush()) {
            if (Files.isRegularFile(file)) {
                byte[] bytes = Files.readAllBytes(file);
                initial = MemoryUtil.memAlloc(bytes.length).put(bytes).flip();
            }
            LongBuffer cache = stack.mallocLong(1);
            VulkanException.check(vkCreatePipelineCache(ctx.device,
                    VkPipelineCacheCreateInfo.calloc(stack).sType$Default().pInitialData(initial), null, cache), "vkCreatePipelineCache");
            this.handle = cache.get(0);
        } catch (IOException e) {
            throw new VulkanException("Could not read pipeline cache " + file + ": " + e);
        } finally {
            MemoryUtil.memFree(initial);
        }
    }

    public void save() {
        ByteBuffer data = null;
        try (MemoryStack stack = stackPush()) {
            PointerBuffer size = stack.mallocPointer(1);
            VulkanException.check(vkGetPipelineCacheData(ctx.device, handle, size, null), "vkGetPipelineCacheData");
            data = MemoryUtil.memAlloc((int) size.get(0));
            VulkanException.check(vkGetPipelineCacheData(ctx.device, handle, size, data), "vkGetPipelineCacheData");
            byte[] bytes = new byte[(int) size.get(0)];
            data.get(bytes);
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        } catch (IOException | VulkanException e) {
            LOGGER.warn("Could not save the pipeline cache", e);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    @Override
    public void close() {
        save();
        vkDestroyPipelineCache(ctx.device, handle, null);
    }
}
