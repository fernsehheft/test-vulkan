package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.memGetInt;
import static org.lwjgl.vulkan.VK10.*;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.core.shaderpack.GpuProgram;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

final class VulkanRenderPass implements RenderPass {
    private record Texture(VulkanTexture texture, long view, VulkanSampler sampler) {}

    private final VulkanDevice device;
    private final VulkanCommandEncoder encoder;
    private VkCommandBuffer cmd;
    private long serial;
    private int interruptions;
    private final int width;
    private final int height;
    /** The shader pack that draws this pass, if any. */
    private final @Nullable PackSession pack;
    private final Map<String, GpuBufferSlice> uniforms = new HashMap<>();
    private final Map<String, Texture> textures = new HashMap<>();
    private @Nullable VulkanPipeline pipeline;
    private boolean resourcesDirty = true;
    private @Nullable VulkanGpuBuffer vertexBuffer;
    private @Nullable VulkanGpuBuffer indexBuffer;
    private VertexFormat.IndexType indexType = VertexFormat.IndexType.INT;
    private boolean scissor;
    private int scissorX, scissorY, scissorWidth, scissorHeight;
    private int debugGroups;
    private boolean closed;

    VulkanRenderPass(VulkanDevice device, VulkanCommandEncoder encoder, int width, int height, @Nullable PackSession pack) {
        this.device = device;
        this.encoder = encoder;
        this.cmd = device.commands.cmd();
        this.serial = device.commands.currentSerial();
        this.interruptions = encoder.interruptions;
        this.width = width;
        this.height = height;
        this.pack = pack;
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Can't use a closed render pass");
    }

    @Override
    public void pushDebugGroup(Supplier<String> label) {
        requireOpen();
        debugGroups++;
    }

    @Override
    public void popDebugGroup() {
        requireOpen();
        if (debugGroups == 0) throw new IllegalStateException("Can't pop more debug groups than was pushed!");
        debugGroups--;
    }

    @Override
    public void setPipeline(RenderPipeline newPipeline) {
        if (pipeline != null && pipeline.info == newPipeline) return;
        pipeline = device.pipeline(newPipeline);
        resourcesDirty = true;
    }

    @Override
    public void bindTexture(String name, @Nullable GpuTextureView view, @Nullable GpuSampler sampler) {
        if (view == null || sampler == null) textures.remove(name);
        else textures.put(name, texture((VulkanTextureView) view, (VulkanSampler) sampler));
        resourcesDirty = true;
    }

    private static Texture texture(VulkanTextureView view, VulkanSampler sampler) {
        return new Texture(view.texture, view.handle, sampler);
    }

    @Override
    public void setUniform(String name, GpuBuffer buffer) {
        setUniform(name, buffer.slice());
    }

    @Override
    public void setUniform(String name, GpuBufferSlice slice) {
        if (slice.offset() % device.getUniformOffsetAlignment() != 0) {
            throw new IllegalArgumentException("Uniform buffer offset must be aligned to " + device.getUniformOffsetAlignment());
        }
        uniforms.put(name, slice);
        resourcesDirty = true;
    }

    @Override
    public void enableScissor(int x, int y, int width, int height) {
        scissor = true;
        scissorX = x;
        scissorY = y;
        scissorWidth = width;
        scissorHeight = height;
    }

    @Override
    public void disableScissor() {
        scissor = false;
    }

    @Override
    public void setVertexBuffer(int slot, GpuBuffer buffer) {
        if (slot != 0) throw new IllegalArgumentException("Vertex buffer slot is out of range: " + slot);
        vertexBuffer = (VulkanGpuBuffer) buffer;
    }

    @Override
    public void setIndexBuffer(GpuBuffer buffer, VertexFormat.IndexType type) {
        indexBuffer = (VulkanGpuBuffer) buffer;
        indexType = type;
    }

    @Override
    public void drawIndexed(int baseVertex, int firstIndex, int count, int instances) {
        requireOpen();
        if (!prepare()) return;
        if (!bindVertexBuffer() || !bindIndexBuffer()) return;
        vkCmdDrawIndexed(cmd, count, instances, firstIndex, baseVertex, 0);
    }

    @Override
    public void draw(int firstVertex, int count) {
        requireOpen();
        if (!prepare()) return;
        if (!bindVertexBuffer()) return;
        vkCmdDraw(cmd, count, 1, firstVertex, 0);
    }

    @Override
    public <T> void drawMultipleIndexed(Collection<Draw<T>> draws, @Nullable GpuBuffer sharedIndices,
            VertexFormat.@Nullable IndexType sharedType, Collection<String> perDrawUniforms, T argument) {
        requireOpen();
        if (draws.isEmpty()) return;
        boolean first = true;
        // Whatever changes the bindings during the loop makes the next draw bind everything again.
        UniformUploader uploader = (name, slice) -> {
            uniforms.put(name, slice);
            if (!resourcesDirty) pushUniform(name, slice);
        };
        @Nullable String[] units = null;
        Map<String, Texture> ownTextures = null;
        for (Draw<T> draw : draws) {
            BiConsumer<T, UniformUploader> uniformUploader = draw.uniformUploaderConsumer();
            if (uniformUploader != null && units == null) {
                units = clearTextureUnits();
                ownTextures = new HashMap<>(textures);
            }
            if (first) {
                // The first draw also binds everything the draws have in common.
                if (uniformUploader != null) uniformUploader.accept(argument, uniforms::put);
                resourcesDirty = true;
                first = false;
            } else if (uniformUploader != null) {
                uniformUploader.accept(argument, pack == null ? uploader : uniforms::put);
            }
            if (uniformUploader != null) useTextureUnits(units);
            indexBuffer = (VulkanGpuBuffer) (draw.indexBuffer() == null ? sharedIndices : draw.indexBuffer());
            VertexFormat.IndexType type = draw.indexType() == null ? sharedType : draw.indexType();
            indexType = type == null ? VertexFormat.IndexType.SHORT : type;
            vertexBuffer = (VulkanGpuBuffer) draw.vertexBuffer();
            if ((pack != null || resourcesDirty || interruptions != encoder.interruptions) && !prepare()) break;
            if (!bindVertexBuffer() || !bindIndexBuffer()) continue;
            vkCmdDrawIndexed(cmd, draw.indexCount(), 1, draw.firstIndex(), 0, 0);
        }
        if (ownTextures != null) {
            textures.clear();
            textures.putAll(ownTextures);
        }
        resourcesDirty = true;
    }

    /**
     * Mods may bind the texture of a single draw with OpenGL, although the draws belong to a render pass of the game.
     * Unbinds everything first to notice that, and returns the sampler that belongs to each texture unit.
     */
    private @Nullable String[] clearTextureUnits() {
        List<String> names = new ArrayList<>();
        // The game numbers them in this order.
        for (RenderPipeline.UniformDescription uniform : pipeline.info.getUniforms()) {
            if (uniform.type() == UniformType.TEXEL_BUFFER && uses(uniform.name())) names.add(null);
        }
        for (String sampler : pipeline.info.getSamplers()) {
            if (!uses(sampler)) continue;
            GlStateManager._activeTexture(GL_TEXTURE0 + names.size());
            GlStateManager._bindTexture(0);
            names.add(sampler);
        }
        return names.toArray(new String[0]);
    }

    private boolean uses(String name) {
        for (ShaderTranslator.Resource resource : pipeline.resources) {
            if (resource.name().equals(name)) return true;
        }
        return false;
    }

    private void useTextureUnits(@Nullable String[] units) {
        for (int unit = 0; unit < units.length; unit++) {
            VulkanTexture bound = units[unit] == null ? null : OpenGlBridge.bound(unit);
            Texture now = bound == null ? null : textures.get(units[unit]);
            if (bound == null || now != null && now.texture == bound) continue;
            textures.put(units[unit], new Texture(bound, bound.wholeView(), now == null ? device.missingSampler : now.sampler));
            resourcesDirty = true;
        }
    }

    /**
     * Draws a list of indexed draw commands in as few calls as possible.
     *
     * @param commands address of VkDrawIndexedIndirectCommand structures inside {@code buffer} at {@code offset}
     */
    void drawIndirect(VulkanPipeline batched, long vertices, long indices, long indexOffset, int indexType,
            VulkanBuffer buffer, long offset, long commands, int count) {
        requireOpen();
        if (pipeline != batched) {
            pipeline = batched;
            resourcesDirty = true;
        }
        if (pack != null ? !pack.bind(this, batched.info, true, vertices, 0) : !prepare()) return;
        bindVertices(vertices, 0);
        bindIndices(indices, indexOffset, indexType);
        if (device.context.multiDrawIndirect) {
            vkCmdDrawIndexedIndirect(cmd, buffer.handle, offset, count, VkDrawIndexedIndirectCommand.SIZEOF);
            return;
        }
        for (long c = commands, end = commands + (long) count * VkDrawIndexedIndirectCommand.SIZEOF; c < end; c += VkDrawIndexedIndirectCommand.SIZEOF) {
            vkCmdDrawIndexed(cmd, memGetInt(c), memGetInt(c + 4), memGetInt(c + 8), memGetInt(c + 12), memGetInt(c + 16));
        }
    }

    /** Draws quads whose corners the vertex shader computes from an array. */
    void drawPulled(VulkanPipeline pulled, VulkanGpuBuffer indices, VertexFormat.IndexType type, int firstVertex, int indexCount) {
        requireOpen();
        if (pipeline != pulled) {
            pipeline = pulled;
            resourcesDirty = true;
        }
        if (!prepare()) return;
        indices.usedSerial = serial;
        bindIndices(indices.memory.handle, indices.base, VulkanConst.indexType(type));
        vkCmdDrawIndexed(cmd, indexCount, 1, 0, firstVertex, 0);
    }

    /** Binds pipeline, resources and scissor. Returns false if the pipeline cannot be used. */
    private boolean prepare() {
        if (pipeline == null) throw new IllegalStateException("Can't draw without a render pipeline");
        if (pack != null) {
            // Clouds have no vertex buffer, and nothing reads the vertices of formats without one.
            return pack.bind(this, pipeline.info, false, vertexBuffer == null ? 0 : vertexBuffer.memory.handle, vertexBuffer == null ? 0 : vertexBuffer.base);
        }
        if (!pipeline.isValid()) return false;
        encoder.resume();
        if (interruptions != encoder.interruptions) {
            // A mod called OpenGL during this pass, and may even have made it continue in another command buffer.
            interruptions = encoder.interruptions;
            cmd = device.commands.cmd();
            serial = device.commands.currentSerial();
            resourcesDirty = true;
        }
        long handle = pipeline.variant(encoder.colorFormat(), encoder.depthFormat());
        if (encoder.boundPipeline != handle) {
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, handle);
            encoder.boundPipeline = handle;
        }
        if (resourcesDirty) {
            pushResources();
            resourcesDirty = false;
        }
        applyScissor();
        return true;
    }

    private void applyScissor() {
        int x = 0, y = 0, w = width, h = height;
        if (scissor) {
            x = Math.clamp(scissorX, 0, width);
            y = Math.clamp(scissorY, 0, height);
            w = Math.max(0, Math.min(scissorX + scissorWidth, width) - x);
            h = Math.max(0, Math.min(scissorY + scissorHeight, height) - y);
        }
        if (encoder.scissorX == x && encoder.scissorY == y && encoder.scissorWidth == w && encoder.scissorHeight == h) return;
        encoder.scissorX = x;
        encoder.scissorY = y;
        encoder.scissorWidth = w;
        encoder.scissorHeight = h;
        try (MemoryStack stack = stackPush()) {
            VkRect2D.Buffer rect = VkRect2D.malloc(1, stack);
            rect.offset().set(x, y);
            rect.extent().set(w, h);
            vkCmdSetScissor(cmd, 0, rect);
        }
    }

    private void pushResources() {
        ShaderTranslator.Resource[] resources = pipeline.resources;
        if (resources.length == 0) return;
        try (MemoryStack stack = stackPush()) {
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(resources.length, stack);
            for (int i = 0; i < resources.length; i++) {
                ShaderTranslator.Resource resource = resources[i];
                VkWriteDescriptorSet write = writes.get(i).sType$Default()
                        .dstBinding(resource.binding())
                        .descriptorCount(1)
                        .descriptorType(VulkanPipeline.descriptorType(resource.kind()));
                switch (resource.kind()) {
                    case SAMPLER -> {
                        Texture texture = textures.get(resource.name());
                        if (texture == null) texture = texture(device.missingTexture, device.missingSampler);
                        texture.texture.usedSerial = serial;
                        write.pImageInfo(VkDescriptorImageInfo.calloc(1, stack)
                                .imageView(texture.view).sampler(texture.sampler.handle).imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));
                    }
                    case UNIFORM_BUFFER, STORAGE_BUFFER -> write.pBufferInfo(bufferInfo(stack, uniform(resource.name())));
                    case TEXEL_BUFFER -> {
                        VulkanGpuBuffer buffer = (VulkanGpuBuffer) uniform(resource.name()).buffer();
                        TextureFormat format = pipeline.texelFormats[i];
                        buffer.usedSerial = serial;
                        write.pTexelBufferView(stack.longs(buffer.texelView(format)));
                    }
                }
            }
            KHRPushDescriptor.vkCmdPushDescriptorSetKHR(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline.layout, 0, writes);
        }
    }

    /** A texture that the game has bound, or null. */
    GpuProgram.@Nullable Sampled sampled(String name) {
        Texture texture = textures.get(name);
        if (texture == null) return null;
        texture.texture.usedSerial = serial;
        return new GpuProgram.Sampled(texture.view, texture.sampler.handle, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    }

    GpuBufferSlice uniform(String name) {
        GpuBufferSlice slice = uniforms.get(name);
        if (slice == null) throw new IllegalStateException("Missing uniform " + name + " for pipeline " + pipeline.info.getLocation());
        if (((VulkanGpuBuffer) slice.buffer()).isGone()) throw new IllegalStateException("Uniform buffer " + name + " is already closed");
        return slice;
    }

    VkDescriptorBufferInfo.Buffer bufferInfo(MemoryStack stack, GpuBufferSlice slice) {
        VulkanGpuBuffer buffer = (VulkanGpuBuffer) slice.buffer();
        buffer.usedSerial = serial;
        return VkDescriptorBufferInfo.malloc(1, stack).buffer(buffer.memory.handle).offset(buffer.base + slice.offset()).range(slice.length());
    }

    private void pushUniform(String name, GpuBufferSlice slice) {
        for (ShaderTranslator.Resource resource : pipeline.resources) {
            if (!resource.name().equals(name)) continue;
            try (MemoryStack stack = stackPush()) {
                VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack).sType$Default()
                        .dstBinding(resource.binding())
                        .descriptorCount(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                        .pBufferInfo(bufferInfo(stack, slice));
                KHRPushDescriptor.vkCmdPushDescriptorSetKHR(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline.layout, 0, write);
            }
            return;
        }
    }

    /** Returns false if there is nothing left to draw, where OpenGL would silently draw nothing. */
    private boolean bindVertexBuffer() {
        if (vertexBuffer == null) {
            if (!pipeline.info.getVertexFormat().getElements().isEmpty()) {
                throw new IllegalStateException("Vertex format contains elements but no vertex buffer is bound");
            }
            return true;
        }
        if (vertexBuffer.isGone()) return false;
        vertexBuffer.usedSerial = serial;
        bindVertices(vertexBuffer.memory.handle, vertexBuffer.base);
        return true;
    }

    private void bindVertices(long handle, long offset) {
        if (encoder.boundVertexBuffer == handle && encoder.boundVertexOffset == offset) return;
        encoder.boundVertexBuffer = handle;
        encoder.boundVertexOffset = offset;
        try (MemoryStack stack = stackPush()) {
            vkCmdBindVertexBuffers(cmd, 0, stack.longs(handle), stack.longs(offset));
        }
    }

    private boolean bindIndexBuffer() {
        if (indexBuffer == null) throw new IllegalStateException("Missing index buffer");
        if (indexBuffer.isGone()) return false;
        indexBuffer.usedSerial = serial;
        bindIndices(indexBuffer.memory.handle, indexBuffer.base, VulkanConst.indexType(indexType));
        return true;
    }

    private void bindIndices(long handle, long offset, int type) {
        if (encoder.boundIndexBuffer == handle && encoder.boundIndexOffset == offset && encoder.boundIndexType == type) return;
        encoder.boundIndexBuffer = handle;
        encoder.boundIndexOffset = offset;
        encoder.boundIndexType = type;
        vkCmdBindIndexBuffer(cmd, handle, offset, type);
    }

    @Override
    public void close() {
        if (closed) return;
        if (debugGroups > 0) throw new IllegalStateException("Render pass had debug groups left open!");
        closed = true;
        encoder.finishPass();
    }
}
