package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.ShaderCompiler;
import io.github.fernsehheft.pyroclast.core.VulkanContext;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import io.github.fernsehheft.pyroclast.core.VulkanImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

/** Enlarges a picture with AMD FidelityFX Super Resolution 1: one pass that follows edges, and one that sharpens. */
final class Upscaler {
    static final String VERTEX = """
            #version 450
            void main() {
                gl_Position = vec4(gl_VertexIndex == 1 ? 3 : -1, gl_VertexIndex == 2 ? 3 : -1, 0, 1);
            }
            """;
    private static final String HEAD = """
            #version 450
            #define A_GPU 1
            #define A_GLSL 1
            layout(set = 0, binding = 0) uniform sampler2D picture;
            layout(push_constant) uniform Sizes { vec2 from; vec2 to; };
            layout(location = 0) out vec4 color;
            """;
    private static final String ENLARGE = """
            #define FSR_EASU_F 1
            AF4 FsrEasuRF(AF2 p) { return textureGather(picture, p, 0); }
            AF4 FsrEasuGF(AF2 p) { return textureGather(picture, p, 1); }
            AF4 FsrEasuBF(AF2 p) { return textureGather(picture, p, 2); }
            """;
    private static final String ENLARGE_MAIN = """
            void main() {
                AU4 con0, con1, con2, con3;
                FsrEasuCon(con0, con1, con2, con3, from.x, from.y, from.x, from.y, to.x, to.y);
                AF3 result;
                FsrEasuF(result, AU2(gl_FragCoord.xy), con0, con1, con2, con3);
                color = vec4(result, 1);
            }
            """;
    private static final String SHARPEN = """
            #define FSR_RCAS_F 1
            AF4 FsrRcasLoadF(ASU2 p) { return texelFetch(picture, clamp(p, ASU2(0), ASU2(to) - 1), 0); }
            void FsrRcasInputF(inout AF1 r, inout AF1 g, inout AF1 b) {}
            """;
    /** The number says by how many stops the effect is weaker than the maximum. 0.2 is what AMD suggests. */
    private static final String SHARPEN_MAIN = """
            void main() {
                AU4 con;
                FsrRcasCon(con, 0.2);
                AF3 result;
                FsrRcasF(result.r, result.g, result.b, AU2(gl_FragCoord.xy), con);
                color = vec4(result, 1);
            }
            """;

    private final VulkanContext ctx;
    private final int format;
    private final long setLayout;
    private final long layout;
    private final long sampler;
    private final long enlarge;
    private final long sharpen;
    private Target enlarged;

    Upscaler(VulkanContext ctx, ShaderCompiler compiler, long pipelineCache, int format) {
        this.ctx = ctx;
        this.format = format;
        try (MemoryStack stack = stackPush()) {
            LongBuffer handle = stack.mallocLong(1);
            VulkanException.check(vkCreateSampler(ctx.device, VkSamplerCreateInfo.calloc(stack).sType$Default().magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE).addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE), null, handle), "vkCreateSampler");
            sampler = handle.get(0);
            VkDescriptorSetLayoutBinding.Buffer binding = VkDescriptorSetLayoutBinding.calloc(1, stack)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
            VulkanException.check(vkCreateDescriptorSetLayout(ctx.device, VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default()
                    .flags(KHRPushDescriptor.VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR).pBindings(binding), null, handle), "vkCreateDescriptorSetLayout");
            setLayout = handle.get(0);
            VulkanException.check(vkCreatePipelineLayout(ctx.device, VkPipelineLayoutCreateInfo.calloc(stack).sType$Default().pSetLayouts(stack.longs(setLayout))
                    .pPushConstantRanges(VkPushConstantRange.calloc(1, stack).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT).size(16)), null, handle), "vkCreatePipelineLayout");
            layout = handle.get(0);
        }
        long vertex = compiler.compile(VERTEX, ShaderCompiler.Stage.VERTEX, "upscale.vert");
        try {
            enlarge = pipeline(compiler, pipelineCache, vertex, enlargeSource(), "FSR EASU");
            sharpen = pipeline(compiler, pipelineCache, vertex, sharpenSource(), "FSR RCAS");
        } finally {
            vkDestroyShaderModule(ctx.device, vertex, null);
        }
    }

    static String enlargeSource() {
        return HEAD + read("ffx_a.h") + ENLARGE + read("ffx_fsr1.h") + ENLARGE_MAIN;
    }

    static String sharpenSource() {
        return HEAD + read("ffx_a.h") + SHARPEN + read("ffx_fsr1.h") + SHARPEN_MAIN;
    }

    private static String read(String name) {
        try (InputStream in = Upscaler.class.getResourceAsStream("fsr/" + name)) {
            if (in == null) throw new IllegalStateException("The mod file is incomplete: fsr/" + name + " is missing");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8) + "\n";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private long pipeline(ShaderCompiler compiler, long cache, long vertex, String source, String name) {
        long fragment = compiler.compile(source, ShaderCompiler.Stage.FRAGMENT, name);
        try (MemoryStack stack = stackPush()) {
            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(vertex).pName(stack.UTF8("main"));
            stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(fragment).pName(stack.UTF8("main"));
            VkGraphicsPipelineCreateInfo.Buffer info = VkGraphicsPipelineCreateInfo.calloc(1, stack).sType$Default()
                    .pNext(VkPipelineRenderingCreateInfo.calloc(stack).sType$Default().pColorAttachmentFormats(stack.ints(format)).address())
                    .pStages(stages)
                    .pVertexInputState(VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default())
                    .pInputAssemblyState(VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default().topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST))
                    .pViewportState(VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default().viewportCount(1).scissorCount(1))
                    .pRasterizationState(VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default().cullMode(VK_CULL_MODE_NONE).lineWidth(1))
                    .pMultisampleState(VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default().rasterizationSamples(VK_SAMPLE_COUNT_1_BIT))
                    .pColorBlendState(VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default()
                            .pAttachments(VkPipelineColorBlendAttachmentState.calloc(1, stack).colorWriteMask(15)))
                    .pDynamicState(VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
                            .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR)))
                    .layout(layout);
            LongBuffer handle = stack.mallocLong(1);
            VulkanException.check(vkCreateGraphicsPipelines(ctx.device, cache, info, null, handle), "vkCreateGraphicsPipelines(" + name + ")");
            return handle.get(0);
        } finally {
            vkDestroyShaderModule(ctx.device, fragment, null);
        }
    }

    /** @param view a view of the first mip level of the output */
    void run(VkCommandBuffer cmd, Commands commands, Target picture, VulkanImage output, long view) {
        if (enlarged != null && (enlarged.image.width != output.width || enlarged.image.height != output.height)) {
            enlarged.release(commands);
            enlarged = null;
        }
        if (enlarged == null) enlarged = Target.color(ctx, format, output.width, output.height);
        pass(cmd, enlarge, picture, enlarged.image, enlarged.attachment);
        pass(cmd, sharpen, enlarged, output, view);
    }

    private void pass(VkCommandBuffer cmd, long pipeline, Target from, VulkanImage to, long view) {
        from.read(cmd);
        Target.attach(cmd, to);
        try (MemoryStack stack = stackPush()) {
            VkRenderingInfo info = VkRenderingInfo.calloc(stack).sType$Default().layerCount(1);
            info.renderArea().extent().set(to.width, to.height);
            info.pColorAttachments(VkRenderingAttachmentInfo.calloc(1, stack).sType$Default().imageView(view)
                    .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL).loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE).storeOp(VK_ATTACHMENT_STORE_OP_STORE));
            vkCmdBeginRendering(cmd, info);
            vkCmdSetViewport(cmd, 0, VkViewport.calloc(1, stack).width(to.width).height(to.height).maxDepth(1));
            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
            scissor.extent().set(to.width, to.height);
            vkCmdSetScissor(cmd, 0, scissor);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack).sType$Default().descriptorCount(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .pImageInfo(VkDescriptorImageInfo.calloc(1, stack).imageView(from.view).sampler(sampler).imageLayout(from.readLayout()));
            KHRPushDescriptor.vkCmdPushDescriptorSetKHR(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, layout, 0, write);
            vkCmdPushConstants(cmd, layout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, stack.floats(from.image.width, from.image.height, to.width, to.height));
            vkCmdDraw(cmd, 3, 1, 0, 0);
            vkCmdEndRendering(cmd);
        }
    }

    void close(Commands commands) {
        if (enlarged != null) enlarged.release(commands);
        commands.defer(() -> {
            vkDestroyPipeline(ctx.device, enlarge, null);
            vkDestroyPipeline(ctx.device, sharpen, null);
            vkDestroyPipelineLayout(ctx.device, layout, null);
            vkDestroyDescriptorSetLayout(ctx.device, setLayout, null);
            vkDestroySampler(ctx.device, sampler, null);
        });
    }
}
