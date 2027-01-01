package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.CompiledRenderPipeline;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.LogicOp;
import com.mojang.blaze3d.platform.PolygonMode;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import io.github.fernsehheft.pyroclast.core.PackedVertices;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

/** A game pipeline: shaders, resource layout, and one VkPipeline per attachment format combination. */
final class VulkanPipeline implements CompiledRenderPipeline {
    /** Where the vertices come from. */
    enum Input {
        /** As the game describes them. */
        GAME,
        /** See {@link PackedVertices}. */
        PACKED,
        /** The vertex shader fetches everything itself, so no vertex buffer is needed. */
        NONE
    }

    final RenderPipeline info;
    final ShaderTranslator.Resource[] resources;
    final TextureFormat[] texelFormats;
    final long layout;
    private final VulkanDevice device;
    private final long vertexModule;
    private final long fragmentModule;
    private final long setLayout;
    private final Input input;
    private final Map<Integer, Long> variants = new HashMap<>();

    /** An invalid pipeline; drawing with it does nothing. */
    VulkanPipeline(VulkanDevice device, RenderPipeline info) {
        this.device = device;
        this.info = info;
        this.resources = new ShaderTranslator.Resource[0];
        this.texelFormats = new TextureFormat[0];
        this.input = Input.GAME;
        this.layout = this.vertexModule = this.fragmentModule = this.setLayout = NULL;
    }

    VulkanPipeline(VulkanDevice device, RenderPipeline info, long vertexModule, long fragmentModule, List<ShaderTranslator.Resource> resourceList,
            Input input) {
        this.device = device;
        this.input = input;
        this.info = info;
        this.vertexModule = vertexModule;
        this.fragmentModule = fragmentModule;
        this.resources = resourceList.toArray(new ShaderTranslator.Resource[0]);
        this.texelFormats = new TextureFormat[resources.length];
        for (int i = 0; i < resources.length; i++) {
            for (RenderPipeline.UniformDescription uniform : info.getUniforms()) {
                if (uniform.name().equals(resources[i].name())) texelFormats[i] = uniform.textureFormat();
            }
        }
        try (MemoryStack stack = stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(resources.length, stack);
            for (int i = 0; i < resources.length; i++) {
                bindings.get(i).binding(resources[i].binding())
                        .descriptorType(descriptorType(resources[i].kind()))
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT);
            }
            LongBuffer handle = stack.mallocLong(1);
            VulkanException.check(vkCreateDescriptorSetLayout(device.context.device, VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default()
                    .flags(KHRPushDescriptor.VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR)
                    .pBindings(bindings), null, handle), "vkCreateDescriptorSetLayout");
            this.setLayout = handle.get(0);
            VulkanException.check(vkCreatePipelineLayout(device.context.device, VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                    .pSetLayouts(stack.longs(setLayout)), null, handle), "vkCreatePipelineLayout");
            this.layout = handle.get(0);
        }
    }

    static int descriptorType(ShaderTranslator.ResourceKind kind) {
        return switch (kind) {
            case UNIFORM_BUFFER -> VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
            case STORAGE_BUFFER -> VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
            case TEXEL_BUFFER -> VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER;
            case SAMPLER -> VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        };
    }

    @Override
    public boolean isValid() {
        return layout != NULL;
    }

    /** @param depthFormat VK_FORMAT_UNDEFINED when the pass has no depth attachment */
    long variant(int colorFormat, int depthFormat) {
        return variants.computeIfAbsent(colorFormat << 8 | depthFormat, key -> create(colorFormat, depthFormat));
    }

    private long create(int colorFormat, int depthFormat) {
        try (MemoryStack stack = stackPush()) {
            ByteBuffer entry = stack.UTF8("main");
            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(vertexModule).pName(entry);
            stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(fragmentModule).pName(entry);

            VkPipelineInputAssemblyStateCreateInfo assembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default()
                    .topology(VulkanConst.topology(info.getVertexFormatMode()));
            VkPipelineViewportStateCreateInfo viewport = VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default()
                    .viewportCount(1).scissorCount(1);
            boolean bias = info.getDepthBiasConstant() != 0 || info.getDepthBiasScaleFactor() != 0;
            VkPipelineRasterizationStateCreateInfo raster = VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default()
                    .polygonMode(info.getPolygonMode() == PolygonMode.WIREFRAME
                            ? VK_POLYGON_MODE_LINE : VK_POLYGON_MODE_FILL)
                    .cullMode(info.isCull() ? VK_CULL_MODE_BACK_BIT : VK_CULL_MODE_NONE)
                    // Images keep OpenGL's bottom-up row order, which mirrors the
                    // winding compared with Vulkan's top-down definition.
                    .frontFace(VK_FRONT_FACE_CLOCKWISE)
                    .depthBiasEnable(bias)
                    .depthBiasConstantFactor(info.getDepthBiasConstant())
                    .depthBiasSlopeFactor(info.getDepthBiasScaleFactor())
                    .lineWidth(1f);
            VkPipelineMultisampleStateCreateInfo multisample = VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default()
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);
            boolean depthTest = info.getDepthTestFunction() != DepthTestFunction.NO_DEPTH_TEST;
            VkPipelineDepthStencilStateCreateInfo depth = VkPipelineDepthStencilStateCreateInfo.calloc(stack).sType$Default()
                    .depthTestEnable(depthTest)
                    // As in OpenGL, nothing is written while the test is off.
                    .depthWriteEnable(depthTest && info.isWriteDepth())
                    .depthCompareOp(VulkanConst.compareOp(info.getDepthTestFunction()));

            int mask = info.isWriteColor() ? VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT | VK_COLOR_COMPONENT_B_BIT : 0;
            if (info.isWriteAlpha()) mask |= VK_COLOR_COMPONENT_A_BIT;
            VkPipelineColorBlendAttachmentState.Buffer attachment = VkPipelineColorBlendAttachmentState.calloc(1, stack).colorWriteMask(mask);
            if (info.getBlendFunction().isPresent()) {
                BlendFunction blend = info.getBlendFunction().get();
                attachment.blendEnable(true)
                        .srcColorBlendFactor(VulkanConst.blendFactor(blend.sourceColor()))
                        .dstColorBlendFactor(VulkanConst.blendFactor(blend.destColor()))
                        .colorBlendOp(VK_BLEND_OP_ADD)
                        .srcAlphaBlendFactor(VulkanConst.blendFactor(blend.sourceAlpha()))
                        .dstAlphaBlendFactor(VulkanConst.blendFactor(blend.destAlpha()))
                        .alphaBlendOp(VK_BLEND_OP_ADD);
            }
            VkPipelineColorBlendStateCreateInfo blendState = VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default()
                    .logicOpEnable(info.getColorLogic() == LogicOp.OR_REVERSE)
                    .logicOp(VK_LOGIC_OP_OR_REVERSE)
                    .pAttachments(attachment);
            VkPipelineDynamicStateCreateInfo dynamic = VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));
            VkPipelineRenderingCreateInfo rendering = VkPipelineRenderingCreateInfo.calloc(stack).sType$Default()
                    .colorAttachmentCount(1)
                    .pColorAttachmentFormats(stack.ints(colorFormat))
                    .depthAttachmentFormat(depthFormat);

            VkGraphicsPipelineCreateInfo.Buffer create = VkGraphicsPipelineCreateInfo.calloc(1, stack).sType$Default()
                    .pNext(rendering.address())
                    .pStages(stages)
                    .pVertexInputState(vertexInput(stack))
                    .pInputAssemblyState(assembly)
                    .pViewportState(viewport)
                    .pRasterizationState(raster)
                    .pMultisampleState(multisample)
                    .pDepthStencilState(depth)
                    .pColorBlendState(blendState)
                    .pDynamicState(dynamic)
                    .layout(layout);
            LongBuffer handle = stack.mallocLong(1);
            VulkanException.check(vkCreateGraphicsPipelines(device.context.device, device.pipelineCache.handle, create, null, handle),
                    "vkCreateGraphicsPipelines(" + info.getLocation() + ")");
            return handle.get(0);
        }
    }

    private VkPipelineVertexInputStateCreateInfo vertexInput(MemoryStack stack) {
        VkPipelineVertexInputStateCreateInfo state = VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
        VertexFormat format = info.getVertexFormat();
        List<VertexFormatElement> elements = format.getElements();
        if (input == Input.NONE || elements.isEmpty()) return state;
        if (input == Input.PACKED) {
            VkVertexInputAttributeDescription.Buffer packed = VkVertexInputAttributeDescription.calloc(3, stack);
            packed.get(0).location(0).offset(0).format(VK_FORMAT_R16G16B16A16_UINT);
            packed.get(1).location(1).offset(8).format(VK_FORMAT_R8G8B8A8_UNORM);
            packed.get(2).location(2).offset(12).format(VK_FORMAT_R16G16_UINT);
            return state.pVertexAttributeDescriptions(packed).pVertexBindingDescriptions(VkVertexInputBindingDescription.calloc(1, stack)
                    .binding(0).stride(PackedVertices.SIZE).inputRate(VK_VERTEX_INPUT_RATE_VERTEX));
        }
        VkVertexInputAttributeDescription.Buffer attributes = VkVertexInputAttributeDescription.calloc(elements.stream().mapToInt(VertexFormatElement::count).sum(), stack);
        for (int i = 0; i < elements.size(); i++) {
            VertexFormatElement element = elements.get(i);
            int offset = format.getOffset(element);
            int bytes = VulkanConst.byteLocation(format, i);
            if (bytes >= 0) {
                for (int c = 0; c < element.count(); c++) {
                    attributes.get().location(bytes + c).binding(0).offset(offset + 4 * c).format(VK_FORMAT_R8G8B8A8_UINT);
                }
                continue;
            }
            boolean roomForFour = offset + 4 * element.type().size() <= format.getVertexSize();
            attributes.get().location(i).binding(0).offset(offset).format(VulkanConst.vertexFormat(element, roomForFour));
        }
        return state.pVertexAttributeDescriptions(attributes.flip())
                .pVertexBindingDescriptions(VkVertexInputBindingDescription.calloc(1, stack)
                        .binding(0).stride(format.getVertexSize()).inputRate(VK_VERTEX_INPUT_RATE_VERTEX));
    }

    void destroy() {
        if (!isValid()) return;
        VkDevice d = device.context.device;
        variants.values().forEach(p -> vkDestroyPipeline(d, p, null));
        vkDestroyPipelineLayout(d, layout, null);
        vkDestroyDescriptorSetLayout(d, setLayout, null);
        vkDestroyShaderModule(d, vertexModule, null);
        vkDestroyShaderModule(d, fragmentModule, null);
    }
}
