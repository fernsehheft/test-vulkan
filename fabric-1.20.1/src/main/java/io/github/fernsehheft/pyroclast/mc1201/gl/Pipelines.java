package io.github.fernsehheft.pyroclast.mc1201.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL14.*;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineColorBlendAttachmentState;
import org.lwjgl.vulkan.VkPipelineColorBlendStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDepthStencilStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDynamicStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineInputAssemblyStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineMultisampleStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRasterizationStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRenderingCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPipelineVertexInputStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineViewportStateCreateInfo;
import org.lwjgl.vulkan.VkVertexInputAttributeDescription;
import org.lwjgl.vulkan.VkVertexInputBindingDescription;

/** Creates graphics pipelines on first use. State that Vulkan 1.3 can change per draw is not part of the key. */
final class Pipelines {
	static final int VERTEX_BINDING = 0;
	/** Position of the drawn section, one vec3 per instance. */
	static final int INSTANCE_BINDING = 1;
	static final int INSTANCE_STRIDE = 12;
	/** The (0, 0, 0, 1) OpenGL supplies for attributes the vertex data lacks, as floats and then as ints. */
	static final int DEFAULTS_BINDING = 2;

	private static final int[] DYNAMIC_STATES = {
		VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR, VK_DYNAMIC_STATE_CULL_MODE, VK_DYNAMIC_STATE_PRIMITIVE_TOPOLOGY,
		VK_DYNAMIC_STATE_DEPTH_TEST_ENABLE, VK_DYNAMIC_STATE_DEPTH_WRITE_ENABLE, VK_DYNAMIC_STATE_DEPTH_COMPARE_OP,
		VK_DYNAMIC_STATE_DEPTH_BIAS_ENABLE, VK_DYNAMIC_STATE_DEPTH_BIAS
	};

	/** The baked state. {@code blend} packs the equation and factors, or is 0 without blending. */
	record Key(int program, int layout, int topologyClass, int colorFormat, boolean depth, long blend, int colorMask, int logicOp,
			   boolean lines) {}

	private static final Map<Key, Long> PIPELINES = new HashMap<>();

	private Pipelines() {}

	static long get(Key key, GlProgram program, VertexLayout layout) {
		Long pipeline = PIPELINES.get(key);
		if (pipeline == null) {
			pipeline = create(key, program, layout);
			PIPELINES.put(key, pipeline);
		}
		return pipeline;
	}

	static void forget(GlProgram program) {
		List<Long> old = new ArrayList<>();
		PIPELINES.entrySet().removeIf(e -> e.getKey().program == program.name && old.add(e.getValue()));
		if (!old.isEmpty()) Gpu.defer(() -> old.forEach(p -> vkDestroyPipeline(Gpu.device(), p, null)));
	}

	static int topology(int mode) {
		return switch (mode) {
			case GL_POINTS -> VK_PRIMITIVE_TOPOLOGY_POINT_LIST;
			case GL_LINES -> VK_PRIMITIVE_TOPOLOGY_LINE_LIST;
			case GL_LINE_STRIP -> VK_PRIMITIVE_TOPOLOGY_LINE_STRIP;
			case GL_TRIANGLES -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
			case GL_TRIANGLE_STRIP -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
			case GL_TRIANGLE_FAN -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_FAN;
			default -> throw new IllegalArgumentException("Unsupported primitive mode " + mode);
		};
	}

	/** The representative topology of the class that dynamic topology may vary within. */
	static int topologyClass(int topology) {
		return switch (topology) {
			case VK_PRIMITIVE_TOPOLOGY_POINT_LIST -> VK_PRIMITIVE_TOPOLOGY_POINT_LIST;
			case VK_PRIMITIVE_TOPOLOGY_LINE_LIST, VK_PRIMITIVE_TOPOLOGY_LINE_STRIP -> VK_PRIMITIVE_TOPOLOGY_LINE_LIST;
			default -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
		};
	}

	static long packBlend(int equation, int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
		return 1 | (long) blendOp(equation) << 1 | (long) factor(srcRgb) << 8 | (long) factor(dstRgb) << 16
			| (long) factor(srcAlpha) << 24 | (long) factor(dstAlpha) << 32;
	}

	private static int blendOp(int equation) {
		return switch (equation) {
			case GL_FUNC_SUBTRACT -> VK_BLEND_OP_SUBTRACT;
			case GL_FUNC_REVERSE_SUBTRACT -> VK_BLEND_OP_REVERSE_SUBTRACT;
			case GL_MIN -> VK_BLEND_OP_MIN;
			case GL_MAX -> VK_BLEND_OP_MAX;
			default -> VK_BLEND_OP_ADD;
		};
	}

	private static int factor(int factor) {
		return switch (factor) {
			case GL_ZERO -> VK_BLEND_FACTOR_ZERO;
			case GL_ONE -> VK_BLEND_FACTOR_ONE;
			case GL_SRC_COLOR -> VK_BLEND_FACTOR_SRC_COLOR;
			case GL_ONE_MINUS_SRC_COLOR -> VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
			case GL_DST_COLOR -> VK_BLEND_FACTOR_DST_COLOR;
			case GL_ONE_MINUS_DST_COLOR -> VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR;
			case GL_SRC_ALPHA -> VK_BLEND_FACTOR_SRC_ALPHA;
			case GL_ONE_MINUS_SRC_ALPHA -> VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
			case GL_DST_ALPHA -> VK_BLEND_FACTOR_DST_ALPHA;
			case GL_ONE_MINUS_DST_ALPHA -> VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA;
			case GL_SRC_ALPHA_SATURATE -> VK_BLEND_FACTOR_SRC_ALPHA_SATURATE;
			default -> throw new IllegalArgumentException("Unsupported blend factor 0x" + Integer.toHexString(factor));
		};
	}

	/** GL_CLEAR to GL_SET are in the same order as VkLogicOp. */
	static int logicOp(int op) {
		return op - GL_CLEAR;
	}

	static int compareOp(int function) {
		return function - GL_NEVER; // GL_NEVER to GL_ALWAYS are in VkCompareOp order.
	}

	private static long create(Key key, GlProgram program, VertexLayout layout) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
			stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(program.vertexModule).pName(stack.UTF8("main"));
			stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(program.fragmentModule).pName(stack.UTF8("main"));

			// Every described binding must have a buffer when drawing, so leave out the unused one.
			boolean instanced = program.instanceLocation >= 0;
			VkVertexInputBindingDescription.Buffer bindings = VkVertexInputBindingDescription.calloc(instanced ? 3 : 2, stack);
			bindings.get(0).set(VERTEX_BINDING, layout.stride, VK_VERTEX_INPUT_RATE_VERTEX);
			bindings.get(1).set(DEFAULTS_BINDING, 0, VK_VERTEX_INPUT_RATE_VERTEX);
			if (instanced) bindings.get(2).set(INSTANCE_BINDING, INSTANCE_STRIDE, VK_VERTEX_INPUT_RATE_INSTANCE);

			VkVertexInputAttributeDescription.Buffer attributes =
				VkVertexInputAttributeDescription.calloc(program.attributes.size() + (instanced ? 1 : 0), stack);
			for (GlslTranslator.Attribute a : program.attributes) {
				int format = a.location() < layout.formats.length ? layout.formats[a.location()] : VK_FORMAT_UNDEFINED;
				// Some of the game's shaders declare an integer attribute as float and never use it.
				// OpenGL leaves its value undefined and Vulkan forbids it, so it gets the default.
				if (format != VK_FORMAT_UNDEFINED && VertexLayout.isInteger(format) == a.integer()) {
					attributes.get().set(a.location(), VERTEX_BINDING, format, layout.offsets[a.location()]);
				} else if (a.integer()) {
					attributes.get().set(a.location(), DEFAULTS_BINDING, VK_FORMAT_R32G32B32A32_SINT, 16);
				} else {
					attributes.get().set(a.location(), DEFAULTS_BINDING, VK_FORMAT_R32G32B32A32_SFLOAT, 0);
				}
			}
			if (instanced) attributes.get().set(program.instanceLocation, INSTANCE_BINDING, VK_FORMAT_R32G32B32_SFLOAT, 0);
			attributes.flip();

			VkPipelineColorBlendAttachmentState.Buffer blend = VkPipelineColorBlendAttachmentState.calloc(1, stack)
				.colorWriteMask(key.colorMask).blendEnable(key.blend != 0);
			if (key.blend != 0) {
				int op = (int) (key.blend >> 1) & 0x7F;
				blend.colorBlendOp(op).alphaBlendOp(op)
					.srcColorBlendFactor((int) (key.blend >> 8) & 0xFF).dstColorBlendFactor((int) (key.blend >> 16) & 0xFF)
					.srcAlphaBlendFactor((int) (key.blend >> 24) & 0xFF).dstAlphaBlendFactor((int) (key.blend >> 32) & 0xFF);
			}
			VkPipelineColorBlendStateCreateInfo blendState = VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default()
				.logicOpEnable(key.logicOp >= 0).logicOp(Math.max(0, key.logicOp));
			VkPipelineRenderingCreateInfo rendering = VkPipelineRenderingCreateInfo.calloc(stack).sType$Default()
				.depthAttachmentFormat(key.depth ? VK_FORMAT_D32_SFLOAT : VK_FORMAT_UNDEFINED);
			if (key.colorFormat != VK_FORMAT_UNDEFINED) {
				rendering.pColorAttachmentFormats(stack.ints(key.colorFormat));
				blendState.pAttachments(blend);
			}

			VkGraphicsPipelineCreateInfo.Buffer info = VkGraphicsPipelineCreateInfo.calloc(1, stack).sType$Default()
				.pNext(rendering.address())
				.pStages(stages)
				.pVertexInputState(VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default()
					.pVertexBindingDescriptions(bindings).pVertexAttributeDescriptions(attributes))
				.pInputAssemblyState(VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default().topology(key.topologyClass))
				.pViewportState(VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default().viewportCount(1).scissorCount(1))
				// Images are bottom-up like in OpenGL, which mirrors the winding Vulkan sees.
				.pRasterizationState(VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default()
					.polygonMode(key.lines ? VK_POLYGON_MODE_LINE : VK_POLYGON_MODE_FILL).frontFace(VK_FRONT_FACE_CLOCKWISE).lineWidth(1))
				.pMultisampleState(VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default().rasterizationSamples(VK_SAMPLE_COUNT_1_BIT))
				.pDepthStencilState(VkPipelineDepthStencilStateCreateInfo.calloc(stack).sType$Default())
				.pColorBlendState(blendState)
				.pDynamicState(VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default().pDynamicStates(stack.ints(DYNAMIC_STATES)))
				.layout(program.pipelineLayout);
			LongBuffer pipeline = stack.mallocLong(1);
			VulkanException.check(vkCreateGraphicsPipelines(Gpu.device(), Gpu.pipelineCache(), info, null, pipeline), "vkCreateGraphicsPipelines");
			return pipeline.get(0);
		}
	}
}
