package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.ShaderCompiler;
import io.github.fernsehheft.pyroclast.core.VulkanContext;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.nio.LongBuffer;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

/** A translated and compiled program of a pack with its resource layout and pipelines. */
public final class GpuProgram {
    /** Supplies the buffers and textures that belong to the game. */
    public interface Binder {
        /** Fills in a buffer the {@link Glue} asked for. */
        void buffer(GlslTransformer.Resource resource, VkWriteDescriptorSet write, MemoryStack stack);

        /** The game's texture for a sampler, or null if it is one of the pack's. */
        Sampled texture(String name);
    }

    public record Sampled(long view, long sampler, int layout) {}

    /** Everything about a pipeline that is not part of the program. Colors are described by {@link #blend}. */
    public record State(VertexInput input, int topology, boolean cull, boolean depthTest, boolean depthWrite, int depthCompare,
            float biasConstant, float biasSlope, Blend blend, int colorMask, boolean lines) {}

    /** @param attributes location, format and offset of each attribute */
    public record VertexInput(int stride, List<Integer> attributes) {
        public static final VertexInput NONE = new VertexInput(0, List.of());
    }

    /** Vulkan blend factors; null instead of a Blend means that blending is off. */
    public record Blend(int sourceColor, int targetColor, int sourceAlpha, int targetAlpha) {}

    public final String name;
    public final ShaderPack.Program source;
    final GlslTransformer.Result translated;
    public final long layout;
    final int bindPoint;
    final boolean writesStorage;
    /** The alpha that fragments have to exceed, or null to leave it to the game. */
    public final Float alphaReference;
    /** What the program draws to; unused outputs have the format 0. Set by the renderer before the first pipeline. */
    List<Integer> colorFormats = List.of();
    int depthFormat;
    private final VulkanContext ctx;
    private final long pipelineCache;
    private final long setLayout;
    private final Map<GlslTransformer.Stage, Long> modules = new EnumMap<>(GlslTransformer.Stage.class);
    private final Map<State, Long> pipelines = new HashMap<>();
    private final Map<Integer, Blend> blendOverrides = new HashMap<>();
    private final Set<Integer> blendOff = new java.util.HashSet<>();
    private final double[][] uniformValues;
    private long uniformSerial = -1;
    private long uniformVersion;
    private final Sampled[] packTextures;
    private long sampledScope;
    private long uniformBuffer;
    private long uniformOffset;

    GpuProgram(VulkanContext ctx, ShaderCompiler compiler, long pipelineCache, String name, ShaderPack.Program source,
            Map<GlslTransformer.Stage, Preprocessor.Result> stages, Glue glue, boolean alphaTest, UniformValues values, PackProperties properties) {
        this.ctx = ctx;
        this.pipelineCache = pipelineCache;
        this.name = name;
        this.source = source;
        this.bindPoint = stages.containsKey(GlslTransformer.Stage.COMPUTE) ? VK_PIPELINE_BIND_POINT_COMPUTE : VK_PIPELINE_BIND_POINT_GRAPHICS;
        if (stages.containsKey(GlslTransformer.Stage.GEOMETRY) && !ctx.geometryShader) throw new ShaderPackException("The graphics card does not support geometry shaders");
        this.translated = GlslTransformer.transform(stages, glue, alphaTest);
        this.packTextures = new Sampled[translated.resources().size()];
        this.writesStorage = translated.resources().stream().anyMatch(r -> r.kind() == GlslTransformer.Kind.IMAGE || r.kind() == GlslTransformer.Kind.PACK_STORAGE);
        translated.sources().forEach((stage, text) -> {
            ShaderCompiler.Stage kind = switch (stage) {
                case VERTEX -> ShaderCompiler.Stage.VERTEX;
                case GEOMETRY -> ShaderCompiler.Stage.GEOMETRY;
                case FRAGMENT -> ShaderCompiler.Stage.FRAGMENT;
                case COMPUTE -> ShaderCompiler.Stage.COMPUTE;
            };
            dump(name + "." + glue.name() + "." + stage.name().toLowerCase(java.util.Locale.ROOT), text);
            modules.put(stage, compiler.compile(text, kind, name + " (" + stage.name().toLowerCase(java.util.Locale.ROOT) + ")"));
        });
        uniformValues = new double[translated.uniforms().size()][];
        for (int i = 0; i < uniformValues.length; i++) uniformValues[i] = values.get(translated.uniforms().get(i).name());
        readBlend(properties);
        alphaReference = readAlphaTest(properties.get("alphaTest." + name, properties.get("alphaTest." + source.replaced())));
        try (MemoryStack stack = stackPush()) {
            List<GlslTransformer.Resource> resources = translated.resources();
            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(resources.size(), stack);
            for (int i = 0; i < resources.size(); i++) {
                bindings.get(i).binding(resources.get(i).binding()).descriptorType(descriptorType(resources.get(i))).descriptorCount(1)
                        .stageFlags(bindPoint == VK_PIPELINE_BIND_POINT_COMPUTE ? VK_SHADER_STAGE_COMPUTE_BIT : graphicsStages());
            }
            LongBuffer handle = stack.mallocLong(1);
            VulkanException.check(vkCreateDescriptorSetLayout(ctx.device, VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default()
                    .flags(KHRPushDescriptor.VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR).pBindings(bindings), null, handle), "vkCreateDescriptorSetLayout");
            setLayout = handle.get(0);
            VulkanException.check(vkCreatePipelineLayout(ctx.device, VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                    .pSetLayouts(stack.longs(setLayout))
                    .pPushConstantRanges(VkPushConstantRange.calloc(1, stack).stageFlags(pushStages()).size(GlslTransformer.DRAW_SIZE)), null, handle), "vkCreatePipelineLayout");
            layout = handle.get(0);
        }
    }

    /** Writes the translated sources to a folder, to find out why a pack does not work. */
    private static void dump(String name, String text) {
        String folder = System.getProperty("pyroclast.dumpShaders");
        if (folder == null) return;
        try {
            java.nio.file.Path path = java.nio.file.Path.of(folder);
            java.nio.file.Files.createDirectories(path);
            java.nio.file.Files.writeString(path.resolve(name + ".glsl"), text);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private int graphicsStages() {
        return VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT | (modules.containsKey(GlslTransformer.Stage.GEOMETRY) ? VK_SHADER_STAGE_GEOMETRY_BIT : 0);
    }

    private int pushStages() {
        return bindPoint == VK_PIPELINE_BIND_POINT_COMPUTE ? VK_SHADER_STAGE_COMPUTE_BIT : graphicsStages();
    }

    private static int descriptorType(GlslTransformer.Resource resource) {
        return switch (resource.kind()) {
            case PACK_UNIFORMS, UNIFORM_BUFFER -> VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
            case STORAGE_BUFFER, PACK_STORAGE -> VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
            case TEXEL_BUFFER -> VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER;
            case SAMPLER -> VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
            case IMAGE -> VK_DESCRIPTOR_TYPE_STORAGE_IMAGE;
        };
    }

    private static Float readAlphaTest(String text) {
        if (text == null) return null;
        if (text.equals("off") || text.equals("false")) return -1f;
        String[] parts = text.split("\\s+");
        try {
            return parts[0].equals("ALWAYS") ? -1f : parts.length > 1 ? Float.valueOf(parts[1]) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---- blending ----

    private void readBlend(PackProperties properties) {
        for (String program : new String[] {source.replaced(), name}) {
            String all = properties.get("blend." + program);
            if (all != null) setBlend(-1, all);
            properties.below("blend." + program + ".").forEach((buffer, text) -> {
                int index = Settings.buffer(buffer);
                for (int i = 0; i < source.targets().length; i++) if (source.targets()[i] == index) setBlend(i, text);
            });
        }
    }

    private void setBlend(int attachment, String text) {
        if (text.equals("off")) {
            blendOff.add(attachment);
            return;
        }
        String[] f = text.split("\\s+");
        if (f.length < 2) return;
        int source = factor(f[0]);
        int target = factor(f[1]);
        blendOverrides.put(attachment, new Blend(source, target, f.length > 3 ? factor(f[2]) : source, f.length > 3 ? factor(f[3]) : target));
    }

    private static int factor(String name) {
        return switch (name) {
            case "ZERO" -> VK_BLEND_FACTOR_ZERO;
            case "SRC_COLOR" -> VK_BLEND_FACTOR_SRC_COLOR;
            case "ONE_MINUS_SRC_COLOR" -> VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
            case "DST_COLOR" -> VK_BLEND_FACTOR_DST_COLOR;
            case "ONE_MINUS_DST_COLOR" -> VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR;
            case "SRC_ALPHA" -> VK_BLEND_FACTOR_SRC_ALPHA;
            case "ONE_MINUS_SRC_ALPHA" -> VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
            case "DST_ALPHA" -> VK_BLEND_FACTOR_DST_ALPHA;
            case "ONE_MINUS_DST_ALPHA" -> VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA;
            case "SRC_ALPHA_SATURATE" -> VK_BLEND_FACTOR_SRC_ALPHA_SATURATE;
            default -> VK_BLEND_FACTOR_ONE;
        };
    }

    private Blend blendOf(int attachment, Blend fallback) {
        if (!ctx.independentBlend) attachment = 0;
        if (blendOff.contains(attachment)) return null;
        if (blendOverrides.containsKey(attachment)) return blendOverrides.get(attachment);
        if (blendOff.contains(-1)) return null;
        return blendOverrides.getOrDefault(-1, fallback);
    }

    // ---- pipelines ----

    long computePipeline() {
        return pipelines.computeIfAbsent(null, s -> {
            try (MemoryStack stack = stackPush()) {
                VkComputePipelineCreateInfo.Buffer info = VkComputePipelineCreateInfo.calloc(1, stack).sType$Default().layout(layout);
                info.stage().sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT).module(modules.get(GlslTransformer.Stage.COMPUTE)).pName(stack.UTF8("main"));
                LongBuffer handle = stack.mallocLong(1);
                VulkanException.check(vkCreateComputePipelines(ctx.device, pipelineCache, info, null, handle), "vkCreateComputePipelines(" + name + ")");
                return handle.get(0);
            }
        });
    }

    public long pipeline(State state) {
        return pipelines.computeIfAbsent(state, this::create);
    }

    private long create(State state) {
        try (MemoryStack stack = stackPush()) {
            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(modules.size(), stack);
            int next = 0;
            for (Map.Entry<GlslTransformer.Stage, Long> module : modules.entrySet()) {
                stages.get(next++).sType$Default().stage(switch (module.getKey()) {
                    case VERTEX -> VK_SHADER_STAGE_VERTEX_BIT;
                    case GEOMETRY -> VK_SHADER_STAGE_GEOMETRY_BIT;
                    default -> VK_SHADER_STAGE_FRAGMENT_BIT;
                }).module(module.getValue()).pName(stack.UTF8("main"));
            }
            VkPipelineVertexInputStateCreateInfo input = VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
            List<Integer> a = state.input.attributes;
            if (!a.isEmpty()) {
                VkVertexInputAttributeDescription.Buffer attributes = VkVertexInputAttributeDescription.calloc(a.size() / 3, stack);
                for (int i = 0; i < attributes.capacity(); i++) attributes.get(i).location(a.get(i * 3)).format(a.get(i * 3 + 1)).offset(a.get(i * 3 + 2));
                input.pVertexAttributeDescriptions(attributes)
                        .pVertexBindingDescriptions(VkVertexInputBindingDescription.calloc(1, stack).stride(state.input.stride).inputRate(VK_VERTEX_INPUT_RATE_VERTEX));
            }
            int count = colorFormats.size();
            VkPipelineColorBlendAttachmentState.Buffer blends = VkPipelineColorBlendAttachmentState.calloc(count, stack);
            java.nio.IntBuffer formats = stack.mallocInt(count);
            for (int i = 0; i < count; i++) {
                int format = colorFormats.get(i);
                formats.put(i, format);
                VkPipelineColorBlendAttachmentState attachment = blends.get(i);
                // Outputs that the program never writes keep the old contents.
                boolean written = translated.outputs().contains(i) || !ctx.independentBlend;
                attachment.colorWriteMask(written ? state.colorMask : 0);
                Blend blend = blendOf(i, state.blend);
                if (blend == null || format == 0 || !canBlend(format)) continue;
                attachment.blendEnable(true).colorBlendOp(VK_BLEND_OP_ADD).alphaBlendOp(VK_BLEND_OP_ADD)
                        .srcColorBlendFactor(blend.sourceColor).dstColorBlendFactor(blend.targetColor)
                        .srcAlphaBlendFactor(blend.sourceAlpha).dstAlphaBlendFactor(blend.targetAlpha);
            }
            boolean bias = state.biasConstant != 0 || state.biasSlope != 0;
            VkGraphicsPipelineCreateInfo.Buffer create = VkGraphicsPipelineCreateInfo.calloc(1, stack).sType$Default()
                    .pNext(VkPipelineRenderingCreateInfo.calloc(stack).sType$Default()
                            .pColorAttachmentFormats(count == 0 ? null : formats).depthAttachmentFormat(depthFormat).address())
                    .pStages(stages)
                    .pVertexInputState(input)
                    .pInputAssemblyState(VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default().topology(state.topology))
                    .pViewportState(VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default().viewportCount(1).scissorCount(1))
                    .pRasterizationState(VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default()
                            .polygonMode(state.lines ? VK_POLYGON_MODE_LINE : VK_POLYGON_MODE_FILL)
                            .cullMode(state.cull ? VK_CULL_MODE_BACK_BIT : VK_CULL_MODE_NONE)
                            // Images keep OpenGL's bottom-up row order, which mirrors the winding.
                            .frontFace(VK_FRONT_FACE_CLOCKWISE)
                            .depthBiasEnable(bias).depthBiasConstantFactor(state.biasConstant).depthBiasSlopeFactor(state.biasSlope).lineWidth(1))
                    .pMultisampleState(VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default().rasterizationSamples(VK_SAMPLE_COUNT_1_BIT))
                    .pDepthStencilState(VkPipelineDepthStencilStateCreateInfo.calloc(stack).sType$Default().depthTestEnable(state.depthTest)
                            .depthWriteEnable(state.depthTest && state.depthWrite).depthCompareOp(state.depthCompare))
                    .pColorBlendState(VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default().pAttachments(blends))
                    .pDynamicState(VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
                            .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR)))
                    .layout(layout);
            LongBuffer handle = stack.mallocLong(1);
            VulkanException.check(vkCreateGraphicsPipelines(ctx.device, pipelineCache, create, null, handle), "vkCreateGraphicsPipelines(" + name + ")");
            return handle.get(0);
        }
    }

    private boolean canBlend(int format) {
        try (MemoryStack stack = stackPush()) {
            VkFormatProperties properties = VkFormatProperties.malloc(stack);
            vkGetPhysicalDeviceFormatProperties(ctx.physicalDevice, format, properties);
            return (properties.optimalTilingFeatures() & VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT) != 0;
        }
    }

    // ---- binding ----

    /** Makes sure that the uniform buffer has the current values. */
    private void uploadUniforms(Commands commands, long version) {
        if (uniformSerial == commands.currentSerial() && uniformVersion == version) return;
        int size = Math.max(16, translated.uniformSize());
        Commands.Transient memory = commands.allocate(size, Math.max(16, ctx.uniformAlignment));
        memSet(memory.address(), 0, size);
        for (int i = 0; i < uniformValues.length; i++) write(translated.uniforms().get(i), uniformValues[i], memory.address());
        uniformSerial = commands.currentSerial();
        uniformVersion = version;
        uniformBuffer = memory.buffer().handle;
        uniformOffset = memory.offset();
    }

    private static void write(GlslTransformer.Uniform uniform, double[] values, long address) {
        GlslType type = uniform.type();
        int next = 0;
        for (int element = 0; element < Math.max(1, uniform.arrayLength()); element++) {
            long start = address + uniform.offset() + (long) element * type.size(1);
            for (int column = 0; column < type.columns; column++) {
                // A smaller matrix is the upper left part of a larger one.
                int from = type.columns > 1 ? element * 16 + column * 4 : next;
                for (int row = 0; row < type.rows; row++) {
                    double value = from + row < values.length ? values[from + row] : 0;
                    long at = start + 16L * column + 4L * row;
                    if (type.isFloat) memPutFloat(at, (float) value);
                    else memPutInt(at, (int) (long) value);
                }
                next += type.rows;
            }
        }
    }

    void bind(VkCommandBuffer cmd, Commands commands, long version, PackRenderer pack, Binder binder) {
        bind(cmd, commands, version, pack, binder, 0);
    }

    /** @param scope as long as this is the same, so are the textures of the pack; 0 to look them up again */
    void bind(VkCommandBuffer cmd, Commands commands, long version, PackRenderer pack, Binder binder, long scope) {
        uploadUniforms(commands, version);
        if (scope == 0 || scope != sampledScope) {
            java.util.Arrays.fill(packTextures, null);
            sampledScope = scope;
        }
        try (MemoryStack stack = stackPush()) {
            List<GlslTransformer.Resource> resources = translated.resources();
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(resources.size(), stack);
            for (int i = 0; i < resources.size(); i++) {
                GlslTransformer.Resource resource = resources.get(i);
                VkWriteDescriptorSet write = writes.get(i).sType$Default().dstBinding(resource.binding()).descriptorCount(1).descriptorType(descriptorType(resource));
                switch (resource.kind()) {
                    case PACK_UNIFORMS -> write.pBufferInfo(VkDescriptorBufferInfo.calloc(1, stack).buffer(uniformBuffer).offset(uniformOffset)
                            .range(Math.max(16, translated.uniformSize())));
                    case UNIFORM_BUFFER, STORAGE_BUFFER, TEXEL_BUFFER -> binder.buffer(resource, write, stack);
                    case SAMPLER -> {
                        Sampled sampled = binder == null ? null : binder.texture(resource.name());
                        if (sampled == null) {
                            if (packTextures[i] == null) packTextures[i] = pack.sampled(this, resource);
                            sampled = packTextures[i];
                        }
                        write.pImageInfo(VkDescriptorImageInfo.calloc(1, stack).imageView(sampled.view).sampler(sampled.sampler).imageLayout(sampled.layout));
                    }
                    case IMAGE -> write.pImageInfo(VkDescriptorImageInfo.calloc(1, stack)
                            .imageView(pack.imageView(resource.name().substring("image ".length()))).imageLayout(VK_IMAGE_LAYOUT_GENERAL));
                    case PACK_STORAGE -> write.pBufferInfo(VkDescriptorBufferInfo.calloc(1, stack)
                            .buffer(pack.storageBuffer(resource.name().substring("storage ".length()))).range(VK_WHOLE_SIZE));
                }
            }
            KHRPushDescriptor.vkCmdPushDescriptorSetKHR(cmd, bindPoint, layout, 0, writes);
        }
    }

    /** @param ids entity, block entity and item, and the stage of rendering */
    public void push(VkCommandBuffer cmd, float[] entityColor, int[] ids, float alphaReference, int vertexBase) {
        try (MemoryStack stack = stackPush()) {
            java.nio.ByteBuffer data = stack.malloc(GlslTransformer.DRAW_SIZE);
            for (int i = 0; i < 4; i++) {
                data.putFloat(i * 4, entityColor[i]);
                data.putInt(16 + i * 4, ids[i]);
            }
            data.putFloat(32, alphaReference);
            data.putInt(36, vertexBase);
            vkCmdPushConstants(cmd, layout, pushStages(), 0, data);
        }
    }

    void destroy() {
        pipelines.values().forEach(p -> vkDestroyPipeline(ctx.device, p, null));
        modules.values().forEach(m -> vkDestroyShaderModule(ctx.device, m, null));
        vkDestroyPipelineLayout(ctx.device, layout, null);
        vkDestroyDescriptorSetLayout(ctx.device, setLayout, null);
    }
}
