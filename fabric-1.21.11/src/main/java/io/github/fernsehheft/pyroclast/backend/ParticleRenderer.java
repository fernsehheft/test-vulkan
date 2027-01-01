package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.system.MemoryUtil.memPutFloat;
import static org.lwjgl.vulkan.VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.entity.ParticleBatch;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/** Draws a {@link ParticleBatch}. The vertex shader reads the particles from an array and computes the corners. */
public final class ParticleRenderer {
    private static final int FRAME_SIZE = 48;
    /** Written once per tick and read by all frames until the next one. */
    private static final List<Memory> memories = new ArrayList<>();
    private static @Nullable VulkanDevice owner;

    /** Part of a pool: free again once the particles have changed and the graphics card is done with it. */
    public static final class Memory {
        private final VulkanGpuBuffer buffer;
        private int tick;

        private Memory(VulkanGpuBuffer buffer) {
            this.buffer = buffer;
        }

        public long address() {
            return buffer.memory.mapped;
        }

        public void written(long size) {
            buffer.memory.flush(0, size);
        }
    }

    /** What the draws of one frame need, prepared before the render pass. */
    public record Frame(GpuBufferSlice transforms, GpuBuffer indices, VertexFormat.IndexType indexType) {}

    private ParticleRenderer() {}

    /** Shader packs read the corners themselves, so the game has to compute them. */
    public static boolean isAvailable() {
        VulkanDevice device = VulkanDevice.current();
        return device != null && device.packs == null;
    }

    public static boolean canDraw(SingleQuadParticle.Layer layer) {
        return VulkanDevice.current().particlePipeline(layer.pipeline()).isValid();
    }

    public static Memory allocate(long size) {
        VulkanDevice device = VulkanDevice.current();
        if (owner != device) {
            memories.clear();
            owner = device;
        }
        Memory found = null;
        for (int i = memories.size() - 1; i >= 0; i--) {
            Memory memory = memories.get(i);
            if (memory.tick == ParticleBatch.tick() || !memory.buffer.isIdle()) continue;
            if (found == null && memory.buffer.size() >= size) {
                found = memory;
            } else if (memory.buffer.size() < size || memories.size() > 8) {
                memory.buffer.close();
                memories.remove(i);
            }
        }
        if (found == null) {
            long capacity = Math.max(64 * 1024, size + size / 2);
            VulkanBuffer memory = new VulkanBuffer(device.context, capacity, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, VulkanBuffer.Memory.DEVICE_MAPPED_IF_POSSIBLE);
            if (!memory.isMapped()) {
                memory.destroy();
                memory = new VulkanBuffer(device.context, capacity, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, VulkanBuffer.Memory.UPLOAD);
            }
            found = new Memory(new VulkanGpuBuffer(device, GpuBuffer.USAGE_UNIFORM, capacity, memory));
            memories.add(found);
        }
        found.tick = ParticleBatch.tick();
        return found;
    }

    public static Frame prepare(ParticleBatch batch) {
        int most = 0;
        for (ParticleBatch.Part part : batch.parts) most = Math.max(most, part.count());
        RenderSystem.AutoStorageIndexBuffer quads = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
        GpuBuffer indices = quads.getBuffer(most * 6);
        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrix(), new Vector4f(1, 1, 1, 1),
                new Vector3f(), new Matrix4f());
        return new Frame(transforms, indices, quads.type());
    }

    public static void draw(ParticleBatch batch, Frame frame, RenderPass target, TextureManager textures, boolean translucent) {
        VulkanRenderPass pass = (VulkanRenderPass) target;
        VulkanDevice device = VulkanDevice.current();
        boolean first = true;
        for (ParticleBatch.Part part : batch.parts) {
            SingleQuadParticle.Layer layer = part.layer();
            if (layer.translucent() != translucent) continue;
            if (first) {
                first = false;
                pass.setUniform("DynamicTransforms", frame.transforms);
                pass.setUniform(ShaderTranslator.PARTICLES, batch.memory.buffer);
                pass.setUniform(ShaderTranslator.PARTICLE_FRAME, frameValues(device, batch));
            }
            AbstractTexture texture = textures.getTexture(layer.textureAtlasLocation());
            pass.bindTexture("Sampler0", texture.getTextureView(), texture.getSampler());
            pass.drawPulled(device.particlePipeline(layer.pipeline()), (VulkanGpuBuffer) frame.indices, frame.indexType, part.first() * 4, part.count() * 6);
        }
    }

    private static GpuBuffer frameValues(VulkanDevice device, ParticleBatch batch) {
        Commands.Transient memory = device.commands.allocate(FRAME_SIZE, device.context.storageAlignment);
        Vector3f right = batch.rotation.transform(1, 0, 0, new Vector3f());
        Vector3f up = batch.rotation.transform(0, 1, 0, new Vector3f());
        put(memory.address(), batch.offsetX, batch.offsetY, batch.offsetZ, batch.partialTick);
        put(memory.address() + 16, right.x, right.y, right.z, 0);
        put(memory.address() + 32, up.x, up.y, up.z, 0);
        return new VulkanGpuBuffer(device, GpuBuffer.USAGE_UNIFORM, FRAME_SIZE, memory.buffer(), memory.offset(), false);
    }

    private static void put(long to, float x, float y, float z, float w) {
        memPutFloat(to, x);
        memPutFloat(to + 4, y);
        memPutFloat(to + 8, z);
        memPutFloat(to + 12, w);
    }
}
