package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.VulkanContext;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

/** Textures that a pack brings along, substitutes for missing ones, and samplers. */
final class PackTextures {
    /** Finds textures of the game by names such as "minecraft:textures/environment/clouds.png". */
    interface GameTextures {
        GpuProgram.Sampled find(String id);
    }

    private record SamplerKey(boolean linear, boolean mips, boolean clamp, boolean compare) {}

    private record Texture(Target target, boolean linear, boolean clamp) {}

    private final VulkanContext ctx;
    private final Commands commands;
    private final PackFiles files;
    private final PackProperties properties;
    private final int noiseSize;
    private final GameTextures game;
    private final Map<SamplerKey, Long> samplers = new HashMap<>();
    private final Map<String, Texture> textures = new HashMap<>();
    /** What the pack sets for each kind of program and sampler, empty for nothing. */
    private final Map<String, Map<String, String>> descriptions = new HashMap<>();

    private final Map<Float, Long> blockSamplers = new HashMap<>();

    PackTextures(VulkanContext ctx, Commands commands, ShaderPack pack, int noiseSize, GameTextures game) {
        this.ctx = ctx;
        this.commands = commands;
        this.files = pack.files;
        this.properties = pack.properties();
        this.noiseSize = Math.max(1, Math.min(noiseSize, 4096));
        this.game = game;
    }

    long sampler(boolean linear, boolean mips, boolean clamp, boolean compare) {
        return samplers.computeIfAbsent(new SamplerKey(linear, mips, clamp, compare), k -> {
            try (MemoryStack stack = stackPush()) {
                int filter = k.linear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST;
                int wrap = k.clamp ? VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE : VK_SAMPLER_ADDRESS_MODE_REPEAT;
                LongBuffer handle = stack.mallocLong(1);
                VulkanException.check(vkCreateSampler(ctx.device, VkSamplerCreateInfo.calloc(stack).sType$Default()
                        .magFilter(filter).minFilter(filter).mipmapMode(k.linear ? VK_SAMPLER_MIPMAP_MODE_LINEAR : VK_SAMPLER_MIPMAP_MODE_NEAREST)
                        .addressModeU(wrap).addressModeV(wrap).addressModeW(wrap)
                        .compareEnable(k.compare).compareOp(VK_COMPARE_OP_LESS_OR_EQUAL).maxLod(k.mips ? VK_LOD_CLAMP_NONE : 0), null, handle), "vkCreateSampler");
                return handle.get(0);
            }
        });
    }

    /** Like the one the game uses for blocks, but with another choice of mip levels. */
    long blockSampler(float bias) {
        return blockSamplers.computeIfAbsent(bias, b -> {
            try (MemoryStack stack = stackPush()) {
                LongBuffer handle = stack.mallocLong(1);
                VulkanException.check(vkCreateSampler(ctx.device, VkSamplerCreateInfo.calloc(stack).sType$Default()
                        .magFilter(VK_FILTER_NEAREST).minFilter(VK_FILTER_NEAREST).mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                        .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE).addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE).mipLodBias(b).maxLod(VK_LOD_CLAMP_NONE), null, handle), "vkCreateSampler");
                return handle.get(0);
            }
        });
    }

    private GpuProgram.Sampled sampled(Texture texture) {
        return new GpuProgram.Sampled(texture.target.view, sampler(texture.linear, false, texture.clamp, false), texture.target.readLayout());
    }

    /**
     * A texture that the pack sets for a sampler, or null.
     *
     * @param stage the kind of program, for example "composite"
     * @param type  the type of the sampler. A pack can set a 3D texture for the name of a buffer that other programs still read as a 2D one.
     */
    GpuProgram.Sampled custom(String stage, String sampler, String type) {
        String text = descriptions.computeIfAbsent(stage, k -> new HashMap<>()).computeIfAbsent(sampler, k -> describe(stage, sampler));
        if (text.isEmpty() || text.contains("TEXTURE_3D") != type.contains("3D")) return null;
        if (text.contains(":")) return game.find(text);
        return sampled(textures.computeIfAbsent("custom " + text, k -> load(text)));
    }

    private String describe(String stage, String sampler) {
        String text = properties.get("texture." + stage + "." + sampler, properties.get("customTexture." + sampler));
        if (text != null) return text;
        int buffer = Settings.buffer(sampler);
        if (buffer < 0) return "";
        // The property may use the other name of the same buffer.
        for (Map.Entry<String, String> e : properties.below("texture." + stage + ".").entrySet()) if (Settings.buffer(e.getKey()) == buffer) text = e.getValue();
        return text == null ? "" : text;
    }

    private Texture load(String text) {
        String[] parts = text.split("\\s+");
        String path = parts[0].startsWith("/") ? parts[0] : "/" + parts[0];
        byte[] data = files.bytes(path);
        if (data == null) throw new ShaderPackException("The pack has no file " + path);
        String meta = files.text(path + ".mcmeta");
        boolean raw = parts.length > 1;
        boolean linear = meta == null ? raw : meta.matches("(?s).*\"blur\"\\s*:\\s*true.*");
        boolean clamp = meta != null && meta.matches("(?s).*\"clamp\"\\s*:\\s*true.*");
        return new Texture(raw ? raw(data, parts) : image(data, path), linear, clamp);
    }

    /** Text: path, TEXTURE_2D or another type, internal format, one to three sizes, pixel format, pixel type. */
    private Target raw(byte[] data, String[] parts) {
        try {
            int dimensions = parts[1].equals("TEXTURE_1D") ? 1 : parts[1].equals("TEXTURE_3D") ? 3 : 2;
            int width = Integer.parseInt(parts[3]);
            int height = dimensions > 1 ? Integer.parseInt(parts[4]) : 1;
            int depth = dimensions > 2 ? Integer.parseInt(parts[5]) : 1;
            PackFormat format = PackFormat.of(parts[2]);
            ByteBuffer pixels = PixelReader.convert(data, parts[3 + dimensions], parts[4 + dimensions], format, width * height * depth);
            try {
                return upload(format, width, height, depth, pixels);
            } finally {
                memFree(pixels);
            }
        } catch (IndexOutOfBoundsException | NumberFormatException e) {
            throw new ShaderPackException("Cannot understand the texture '" + String.join(" ", parts) + "'");
        }
    }

    private Target image(byte[] data, String path) {
        ByteBuffer file = memAlloc(data.length).put(data).flip();
        try (MemoryStack stack = stackPush()) {
            var width = stack.mallocInt(1);
            var height = stack.mallocInt(1);
            // The game may have changed this for the whole program.
            STBImage.stbi_set_flip_vertically_on_load(false);
            ByteBuffer pixels = STBImage.stbi_load_from_memory(file, width, height, stack.mallocInt(1), 4);
            if (pixels == null) throw new ShaderPackException("Cannot read " + path + ": " + STBImage.stbi_failure_reason());
            try {
                return upload(PackFormat.of("RGBA8"), width.get(0), height.get(0), 1, pixels);
            } finally {
                STBImage.stbi_image_free(pixels);
            }
        } finally {
            memFree(file);
        }
    }

    private Target upload(PackFormat format, int width, int height, int depth, ByteBuffer pixels) {
        Target target = new Target(ctx, format, width, height, depth, false, false);
        Commands.Transient memory = commands.allocate(pixels.remaining(), 16);
        memCopy(memAddress(pixels), memory.address(), pixels.remaining());
        VkCommandBuffer cmd = commands.uploadCmd();
        target.image.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT);
        try (MemoryStack stack = stackPush()) {
            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack).bufferOffset(memory.offset());
            region.imageSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
            region.imageExtent().set(width, height, depth);
            vkCmdCopyBufferToImage(cmd, memory.buffer().handle, target.image.handle, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
        }
        target.read(cmd);
        return target;
    }

    GpuProgram.Sampled noise() {
        String path = properties.get("texture.noise");
        return sampled(textures.computeIfAbsent("noise", k -> {
            if (path != null) return new Texture(load(path).target, true, false);
            byte[] random = new byte[noiseSize * noiseSize * 4];
            new Random(0).nextBytes(random);
            ByteBuffer pixels = memAlloc(random.length).put(random).flip();
            try {
                return new Texture(upload(PackFormat.of("RGBA8"), noiseSize, noiseSize, 1, pixels), true, false);
            } finally {
                memFree(pixels);
            }
        }));
    }

    /** One pixel in place of a texture that does not exist. */
    GpuProgram.Sampled substitute(String name, String type) {
        if (type.endsWith("Shadow")) {
            Texture depth = textures.computeIfAbsent("one depth", k -> {
                Target target = Target.depth(ctx, 1, 1, false);
                target.clear(commands.uploadCmd(), 1, 0, 0, 0);
                target.read(commands.uploadCmd());
                return new Texture(target, false, true);
            });
            return new GpuProgram.Sampled(depth.target.view, sampler(true, false, true, true), depth.target.readLayout());
        }
        boolean volume = type.contains("3D");
        String format = type.startsWith("u") ? "RGBA8UI" : type.startsWith("i") ? "RGBA8I" : "RGBA8";
        String key = name.equals("normals") || name.equals("specular") ? name : "white";
        return sampled(textures.computeIfAbsent(key + format + volume, k -> {
            Target target = new Target(ctx, PackFormat.of(format), 1, 1, volume ? 2 : 1, false, false);
            VkCommandBuffer cmd = commands.uploadCmd();
            switch (key) {
                case "normals" -> target.clear(cmd, 0.5f, 0.5f, 1, 1);
                case "specular" -> target.clear(cmd, 0, 0, 0, 0);
                default -> target.clear(cmd, 1, 1, 1, 1);
            }
            target.read(cmd);
            return new Texture(target, false, true);
        }));
    }

    void close() {
        textures.values().forEach(t -> t.target.release(commands));
        commands.defer(() -> {
            samplers.values().forEach(s -> vkDestroySampler(ctx.device, s, null));
            blockSamplers.values().forEach(s -> vkDestroySampler(ctx.device, s, null));
        });
    }
}
