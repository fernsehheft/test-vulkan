package io.github.fernsehheft.pyroclast.mc1201.gl;

import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.*;

import io.github.fernsehheft.pyroclast.core.ShaderCompiler;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRPushDescriptor;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;

/**
 * A linked shader program. Uniform writes go to a CPU copy of the uniform block,
 * which is streamed to the GPU before the next draw if it changed.
 */
final class GlProgram {
	/** The uniform that terrain shaders use to place a chunk section. */
	static final String INSTANCE_UNIFORM = "ChunkOffset";

	final int name;
	final List<GlShader> shaders = new ArrayList<>(2);
	final Map<String, Integer> boundAttributes = new HashMap<>();
	private final Map<String, Integer> locations = new HashMap<>();
	private GlslTranslator.Uniform[] uniforms = {};
	/** Texture unit per sampler. */
	int[] samplerUnits = {};
	List<GlslTranslator.Attribute> attributes = List.of();
	int instanceLocation = -1;
	/** Value of the instance uniform for ordinary, non-batched draws. */
	final float[] instanceValue = new float[3];
	boolean instanceDirty = true;
	String log = "";
	boolean linked;

	long vertexModule;
	long fragmentModule;
	long setLayout;
	long pipelineLayout;

	long uniformData;
	int uniformSize;
	boolean uniformsDirty = true;

	static final class GlShader {
		final boolean vertex;
		String source = "";

		GlShader(boolean vertex) {
			this.vertex = vertex;
		}
	}

	GlProgram(int name) {
		this.name = name;
	}

	void link() {
		String vertex = null;
		String fragment = null;
		for (GlShader shader : shaders) {
			if (shader.vertex) vertex = shader.source;
			else fragment = shader.source;
		}
		if (vertex == null || fragment == null) {
			log = "A program needs a vertex and a fragment shader";
			return;
		}
		try {
			GlslTranslator.Result result = GlslTranslator.translate(vertex, fragment, boundAttributes, INSTANCE_UNIFORM);
			vertexModule = Gpu.shaders().compile(result.vertex(), ShaderCompiler.Stage.VERTEX, "program " + name + " (vertex)");
			fragmentModule = Gpu.shaders().compile(result.fragment(), ShaderCompiler.Stage.FRAGMENT, "program " + name + " (fragment)");
			attributes = result.attributes();
			instanceLocation = result.instanceLocation();
			uniforms = result.uniforms().toArray(GlslTranslator.Uniform[]::new);
			samplerUnits = new int[result.samplers().size()];
			for (int i = 0; i < uniforms.length; i++) locations.put(uniforms[i].name(), i);
			for (GlslTranslator.Sampler s : result.samplers()) {
				locations.put(s.name(), uniforms.length + s.binding() - GlslTranslator.FIRST_SAMPLER_BINDING);
			}
			if (instanceLocation >= 0) locations.put(INSTANCE_UNIFORM, uniforms.length + samplerUnits.length);
			uniformSize = result.uniformSize();
			if (uniformSize > 0) uniformData = nmemCallocChecked(1, uniformSize);
			createLayouts();
			linked = true;
		} catch (GlslTranslator.TranslationException | VulkanException e) {
			log = String.valueOf(e.getMessage());
		}
	}

	private void createLayouts() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			int uniformCount = uniformSize > 0 ? 1 : 0;
			VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(uniformCount + samplerUnits.length, stack);
			int stages = VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT;
			if (uniformCount == 1) {
				bindings.get(0).binding(GlslTranslator.UNIFORM_BINDING).descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
					.descriptorCount(1).stageFlags(stages);
			}
			for (int i = 0; i < samplerUnits.length; i++) {
				bindings.get(uniformCount + i).binding(GlslTranslator.FIRST_SAMPLER_BINDING + i)
					.descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).stageFlags(stages);
			}
			LongBuffer p = stack.mallocLong(1);
			VulkanException.check(vkCreateDescriptorSetLayout(Gpu.device(), VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default()
				.flags(KHRPushDescriptor.VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR).pBindings(bindings), null, p),
				"create descriptor set layout");
			setLayout = p.get(0);
			VulkanException.check(vkCreatePipelineLayout(Gpu.device(), VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
				.pSetLayouts(stack.longs(setLayout)), null, p), "create pipeline layout");
			pipelineLayout = p.get(0);
		}
	}

	int location(String uniform) {
		return locations.getOrDefault(uniform, -1);
	}

	void setInts(int location, int components, int count, long values) {
		if (location < 0) return;
		int sampler = location - uniforms.length;
		if (sampler >= 0) {
			if (sampler < samplerUnits.length) samplerUnits[sampler] = memGetInt(values);
			return;
		}
		write(uniforms[location], 1, components, count, values);
	}

	void setFloats(int location, int components, int count, long values) {
		if (location < 0) return;
		if (location == uniforms.length + samplerUnits.length) {
			for (int i = 0; i < 3; i++) {
				float value = memGetFloat(values + 4L * i);
				if (value != instanceValue[i]) {
					instanceValue[i] = value;
					instanceDirty = true;
				}
			}
			return;
		}
		if (location < uniforms.length) write(uniforms[location], 1, components, count, values);
	}

	void setMatrix(int location, int size, int count, boolean transpose, long values) {
		if (location < 0 || location >= uniforms.length) return;
		if (transpose) {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				long t = stack.nmalloc(4, 4 * size * size * count);
				for (int m = 0; m < count; m++) {
					for (int c = 0; c < size; c++) {
						for (int r = 0; r < size; r++) {
							memPutInt(t + 4L * (m * size * size + c * size + r), memGetInt(values + 4L * (m * size * size + r * size + c)));
						}
					}
				}
				write(uniforms[location], size, size, count, t);
			}
			return;
		}
		write(uniforms[location], size, size, count, values);
	}

	/** Copies tightly packed values into the std140 block, noting whether anything changed. */
	private void write(GlslTranslator.Uniform u, int columns, int rows, int count, long values) {
		if (u.type().columns != columns) return; // GL_INVALID_OPERATION: no effect
		rows = Math.min(rows, u.type().rows);
		int elements = Math.min(count, Math.max(1, u.arrayLength()));
		for (int e = 0; e < elements; e++) {
			for (int c = 0; c < columns; c++) {
				long target = uniformData + u.offset() + (long) e * u.type().stride() + 16L * c;
				for (int r = 0; r < rows; r++, values += 4, target += 4) {
					int bits = memGetInt(values);
					if (memGetInt(target) != bits) {
						memPutInt(target, bits);
						uniformsDirty = true;
					}
				}
			}
		}
	}

	void destroy() {
		if (uniformData != 0) nmemFree(uniformData);
		uniformData = 0;
		linked = false;
		Pipelines.forget(this);
		long vertexModule = this.vertexModule;
		long fragmentModule = this.fragmentModule;
		long setLayout = this.setLayout;
		long pipelineLayout = this.pipelineLayout;
		Gpu.defer(() -> {
			vkDestroyShaderModule(Gpu.device(), vertexModule, null);
			vkDestroyShaderModule(Gpu.device(), fragmentModule, null);
			vkDestroyPipelineLayout(Gpu.device(), pipelineLayout, null);
			vkDestroyDescriptorSetLayout(Gpu.device(), setLayout, null);
		});
	}
}
