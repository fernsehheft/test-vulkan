package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL14.*;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.VulkanException;
import io.github.fernsehheft.pyroclast.core.shaderpack.GpuProgram;
import java.nio.IntBuffer;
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
	/** Second and further vertex buffers. */
	static final int EXTRA_BINDING = 3;

	private static final int[] DYNAMIC_STATES = {
		VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR, VK_DYNAMIC_STATE_CULL_MODE, VK_DYNAMIC_STATE_PRIMITIVE_TOPOLOGY,
		VK_DYNAMIC_STATE_DEPTH_TEST_ENABLE, VK_DYNAMIC_STATE_DEPTH_WRITE_ENABLE, VK_DYNAMIC_STATE_DEPTH_COMPARE_OP,
		VK_DYNAMIC_STATE_DEPTH_BIAS_ENABLE, VK_DYNAMIC_STATE_DEPTH_BIAS,
		VK_DYNAMIC_STATE_FRONT_FACE, VK_DYNAMIC_STATE_BLEND_CONSTANTS, VK_DYNAMIC_STATE_STENCIL_TEST_ENABLE, VK_DYNAMIC_STATE_STENCIL_OP,
		VK_DYNAMIC_STATE_STENCIL_COMPARE_MASK, VK_DYNAMIC_STATE_STENCIL_WRITE_MASK, VK_DYNAMIC_STATE_STENCIL_REFERENCE,
		VK_DYNAMIC_STATE_RASTERIZER_DISCARD_ENABLE
	};

	/**
	 * The baked state. {@code colorFormats} has eight bits per output, and {@code blend} packs the equations
	 * and factors, or is 0 without blending.
	 */
	record Key(int program, int layout, int topologyClass, long colorFormats, int outputs, int depthFormat, long blend, int colorMask, int logicOp,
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

	static long packBlend(int equation, int alphaEquation, int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
		return 1 | (long) blendOp(equation) << 1 | (long) factor(srcRgb) << 8 | (long) factor(dstRgb) << 16
			| (long) factor(srcAlpha) << 24 | (long) factor(dstAlpha) << 32 | (long) blendOp(alphaEquation) << 40;
	}

	/** The factors in a packed value. Programs of shader packs always add. */
	static GpuProgram.Blend unpackBlend(long blend) {
		return new GpuProgram.Blend((int) (blend >> 8) & 255, (int) (blend >> 16) & 255, (int) (blend >> 24) & 255, (int) (blend >> 32) & 255);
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
			case GL_CONSTANT_COLOR -> VK_BLEND_FACTOR_CONSTANT_COLOR;
			case GL_ONE_MINUS_CONSTANT_COLOR -> VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_COLOR;
			case GL_CONSTANT_ALPHA -> VK_BLEND_FACTOR_CONSTANT_ALPHA;
			case GL_ONE_MINUS_CONSTANT_ALPHA -> VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_ALPHA;
			default -> VK_BLEND_FACTOR_ONE;
		};
	}

	/** GL_CLEAR to GL_SET are in the same order as VkLogicOp. */
	static int logicOp(int op) {
		return op >= GL_CLEAR && op <= GL_SET ? op - GL_CLEAR : VK_LOGIC_OP_COPY;
	}

	static int stencilOp(int op) {
		return switch (op) {
			case GL_ZERO -> VK_STENCIL_OP_ZERO;
			case GL_REPLACE -> VK_STENCIL_OP_REPLACE;
			case GL_INCR -> VK_STENCIL_OP_INCREMENT_AND_CLAMP;
			case GL_DECR -> VK_STENCIL_OP_DECREMENT_AND_CLAMP;
			case GL_INVERT -> VK_STENCIL_OP_INVERT;
			case GL_INCR_WRAP -> VK_STENCIL_OP_INCREMENT_AND_WRAP;
			case GL_DECR_WRAP -> VK_STENCIL_OP_DECREMENT_AND_WRAP;
			default -> VK_STENCIL_OP_KEEP;
		};
	}

	static int compareOp(int function) {
		return function >= GL_NEVER && function <= GL_ALWAYS ? function - GL_NEVER : VK_COMPARE_OP_LESS; // GL_NEVER to GL_ALWAYS are in VkCompareOp order.
	}

	static int binding(int buffer) {
		return buffer == 0 ? VERTEX_BINDING : EXTRA_BINDING + buffer - 1;
	}

	private static long create(Key key, GlProgram program, VertexLayout layout) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(program.fragmentModule == 0 ? 1 : 2, stack);
			stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(program.vertexModule).pName(stack.UTF8("main"));
			if (program.fragmentModule != 0) stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(program.fragmentModule).pName(stack.UTF8("main"));

			// Every described binding must have a buffer when drawing, so leave out the unused one.
			boolean instanced = program.instanceLocation >= 0;
			VkVertexInputBindingDescription.Buffer bindings = VkVertexInputBindingDescription.calloc(layout.strides.length + (instanced ? 2 : 1), stack);
			for (int i = 0; i < layout.strides.length; i++) {
				bindings.get().set(binding(i), layout.strides[i], layout.divisors[i] > 0 ? VK_VERTEX_INPUT_RATE_INSTANCE : VK_VERTEX_INPUT_RATE_VERTEX);
			}
			bindings.get().set(DEFAULTS_BINDING, 0, VK_VERTEX_INPUT_RATE_VERTEX);
			if (instanced) bindings.get().set(INSTANCE_BINDING, INSTANCE_STRIDE, VK_VERTEX_INPUT_RATE_INSTANCE);
			bindings.flip();

			VkVertexInputAttributeDescription.Buffer attributes =
				VkVertexInputAttributeDescription.calloc(program.attributes.stream().mapToInt(GlslTranslator.Attribute::slots).sum() + (instanced ? 1 : 0), stack);
			for (GlslTranslator.Attribute a : program.attributes) {
				for (int location = a.location(); location < a.location() + a.slots(); location++) {
					int format = location < layout.formats.length ? layout.formats[location] : VK_FORMAT_UNDEFINED;
					// Some of the game's shaders declare an integer attribute as float and never use it.
					// OpenGL leaves its value undefined and Vulkan forbids it, so it gets the default.
					if (format != VK_FORMAT_UNDEFINED && VertexLayout.isInteger(format) == a.integer()) {
						attributes.get().set(location, binding(layout.bindings[location]), format, layout.offsets[location]);
					} else if (a.integer()) {
						attributes.get().set(location, DEFAULTS_BINDING, VK_FORMAT_R32G32B32A32_SINT, 32 * location + 16);
					} else {
						attributes.get().set(location, DEFAULTS_BINDING, VK_FORMAT_R32G32B32A32_SFLOAT, 32 * location);
					}
				}
			}
			if (instanced) attributes.get().set(program.instanceLocation, INSTANCE_BINDING, VK_FORMAT_R32G32B32_SFLOAT, 0);
			attributes.flip();

			VkPipelineColorBlendAttachmentState.Buffer blend = VkPipelineColorBlendAttachmentState.calloc(key.outputs, stack);
			for (int i = 0; i < key.outputs; i++) {
				VkPipelineColorBlendAttachmentState state = blend.get(i).colorWriteMask(key.colorMask).blendEnable(key.blend != 0);
				if (key.blend == 0) continue;
				state.colorBlendOp((int) (key.blend >> 1) & 0x7F).alphaBlendOp((int) (key.blend >> 40) & 0x7F)
					.srcColorBlendFactor((int) (key.blend >> 8) & 0xFF).dstColorBlendFactor((int) (key.blend >> 16) & 0xFF)
					.srcAlphaBlendFactor((int) (key.blend >> 24) & 0xFF).dstAlphaBlendFactor((int) (key.blend >> 32) & 0xFF);
			}
			VkPipelineColorBlendStateCreateInfo blendState = VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default()
				.logicOpEnable(key.logicOp >= 0).logicOp(Math.max(0, key.logicOp));
			VkPipelineRenderingCreateInfo rendering = VkPipelineRenderingCreateInfo.calloc(stack).sType$Default()
				.depthAttachmentFormat(key.depthFormat)
				.stencilAttachmentFormat(key.depthFormat == VK_FORMAT_D32_SFLOAT_S8_UINT ? key.depthFormat : VK_FORMAT_UNDEFINED);
			if (key.colorFormats != 0) {
				IntBuffer formats = stack.mallocInt(key.outputs);
				for (int i = 0; i < key.outputs; i++) formats.put(i, (int) (key.colorFormats >>> 8 * i) & 0xFF);
				rendering.pColorAttachmentFormats(formats);
				blendState.pAttachments(blend);
			}

			VkGraphicsPipelineCreateInfo.Buffer info = VkGraphicsPipelineCreateInfo.calloc(1, stack).sType$Default()
				.pNext(rendering.address())
				.pStages(stages)
				.pVertexInputState(VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default()
					.pVertexBindingDescriptions(bindings).pVertexAttributeDescriptions(attributes))
				.pInputAssemblyState(VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default().topology(key.topologyClass))
				.pViewportState(VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default().viewportCount(1).scissorCount(1))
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
