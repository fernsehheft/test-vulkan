package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL31.GL_INT_SAMPLER_BUFFER;
import static org.lwjgl.opengl.GL31.GL_SAMPLER_BUFFER;
import static org.lwjgl.opengl.GL31.GL_UNSIGNED_INT_SAMPLER_BUFFER;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.*;

import io.github.fernsehheft.pyroclast.core.ShaderCompiler;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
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
	private static final Pattern CONDITION = Pattern.compile("(?m)^[ \\t]*#[ \\t]*if");
	/** The uniform that terrain shaders use to place a chunk section. */
	static final String INSTANCE_UNIFORM = "ChunkOffset";

	final int name;
	final List<GlShader> shaders = new ArrayList<>(2);
	final Map<String, Integer> boundOutputs = new HashMap<>();
	/** Outputs to capture at the next link, or null. */
	GlslTranslator.Feedback feedback;
	int[] feedbackStrides = {};
	final Map<String, Integer> boundAttributes = new HashMap<>();
	private final Map<String, Integer> locations = new HashMap<>();
	private GlslTranslator.Uniform[] uniforms = {};
	/** The own values while others are in place, see {@link #lend}. */
	private long ownUniforms;
	private final float[] ownInstance = new float[3];
	List<GlslTranslator.Sampler> samplers = List.of();
	List<GlslTranslator.Block> blocks = List.of();
	/** Uniform buffer binding point per block. */
	int[] blockPoints = {};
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
		final int type;
		String source = "";

		GlShader(int type) {
			this.type = type;
		}
	}

	GlProgram(int name) {
		this.name = name;
	}

	void link() {
		String vertex = null;
		String fragment = null;
		for (GlShader shader : shaders) {
			if (shader.type == GL_VERTEX_SHADER) vertex = shader.source;
			else if (shader.type == GL_FRAGMENT_SHADER) fragment = shader.source;
			else {
				log = "Only vertex and fragment shaders are supported";
				return;
			}
		}
		if (vertex == null || fragment == null && feedback == null) {
			log = "A program needs a vertex and a fragment shader";
			return;
		}
		if (feedback != null && !Gpu.context().transformFeedback) {
			log = "This GPU cannot capture shader outputs";
			return;
		}
		if (linked) unlink();
		vertex = resolveConditions(vertex, ShaderCompiler.Stage.VERTEX);
		fragment = resolveConditions(fragment, ShaderCompiler.Stage.FRAGMENT);
		try {
			GlslTranslator.Result result = GlslTranslator.translate(vertex, fragment, boundAttributes, boundOutputs, INSTANCE_UNIFORM, feedback);
			vertexModule = Gpu.shaders().compile(result.vertex(), ShaderCompiler.Stage.VERTEX, "program " + name + " (vertex)");
			if (result.samplers().size() > Draws.MAX_SAMPLERS || result.blocks().size() > Draws.MAX_BLOCKS) {
				throw new GlslTranslator.TranslationException("Too many samplers or uniform blocks");
			}
			if (result.fragment() != null) fragmentModule = Gpu.shaders().compile(result.fragment(), ShaderCompiler.Stage.FRAGMENT, "program " + name + " (fragment)");
			attributes = result.attributes();
			instanceLocation = result.instanceLocation();
			uniforms = result.uniforms().toArray(GlslTranslator.Uniform[]::new);
			samplers = result.samplers();
			samplerUnits = new int[samplers.size()];
			blocks = result.blocks();
			blockPoints = blocks.stream().mapToInt(GlslTranslator.Block::defaultPoint).toArray();
			feedbackStrides = result.feedbackStrides();
			instanceDirty = uniformsDirty = true;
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

	/** The translator reads every declaration, so those that are switched off have to go before. */
	private String resolveConditions(String source, ShaderCompiler.Stage stage) {
		if (source == null || !CONDITION.matcher(source).find()) return source;
		try {
			return Gpu.shaders().preprocess(source, stage, "program " + name);
		} catch (VulkanException e) {
			// Old GLSL versions are refused. The translator may still understand the source as it is.
			return source;
		}
	}

	private void createLayouts() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			int uniformCount = uniformSize > 0 ? 1 : 0;
			VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(uniformCount + samplerUnits.length + blocks.size(), stack);
			int stages = VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT;
			if (uniformCount == 1) {
				bindings.get(0).binding(GlslTranslator.UNIFORM_BINDING).descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
					.descriptorCount(1).stageFlags(stages);
			}
			for (int i = 0; i < samplerUnits.length; i++) {
				bindings.get(uniformCount + i).binding(GlslTranslator.FIRST_SAMPLER_BINDING + i)
					.descriptorType(samplers.get(i).isBuffer() ? VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).stageFlags(stages);
			}
			for (int i = 0; i < blocks.size(); i++) {
				bindings.get(uniformCount + samplerUnits.length + i).binding(blocks.get(i).binding())
					.descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(1).stageFlags(stages);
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

	/** Elements of arrays after the first have the index in the upper half of their location. */
	int location(String uniform) {
		Integer location = locations.get(uniform);
		if (location != null) return location;
		int bracket = uniform.lastIndexOf('[');
		if (bracket < 0 || !uniform.endsWith("]")) return -1;
		location = locations.get(uniform.substring(0, bracket));
		if (location == null) return -1;
		try {
			int element = Integer.parseInt(uniform.substring(bracket + 1, uniform.length() - 1));
			return element == 0 || location < uniforms.length && element < uniforms[location].arrayLength() ? location | element << 16 : -1;
		} catch (NumberFormatException e) {
			return -1;
		}
	}

	/** The texture unit of a sampler, or -1 if there is none with this name. */
	int samplerUnit(String sampler) {
		for (int i = 0; i < samplers.size(); i++) if (samplers.get(i).name().equals(sampler)) return samplerUnits[i];
		return -1;
	}

	int uniformCount() {
		return uniforms.length + samplers.size();
	}

	String uniformName(int index) {
		if (index >= uniforms.length) return samplers.get(index - uniforms.length).name();
		return uniforms[index].arrayLength() > 0 ? uniforms[index].name() + "[0]" : uniforms[index].name();
	}

	int uniformLength(int index) {
		return index >= uniforms.length ? 1 : Math.max(1, uniforms[index].arrayLength());
	}

	int uniformGlType(int index) {
		if (index >= uniforms.length) {
			String type = samplers.get(index - uniforms.length).type();
			if (samplers.get(index - uniforms.length).isBuffer()) {
				return type.startsWith("i") ? GL_INT_SAMPLER_BUFFER : type.startsWith("u") ? GL_UNSIGNED_INT_SAMPLER_BUFFER : GL_SAMPLER_BUFFER;
			}
			if (samplers.get(index - uniforms.length).isArray()) {
				return type.startsWith("i") ? GL_INT_SAMPLER_2D_ARRAY : type.startsWith("u") ? GL_UNSIGNED_INT_SAMPLER_2D_ARRAY : GL_SAMPLER_2D_ARRAY;
			}
			if (samplers.get(index - uniforms.length).isVolume()) {
				return type.startsWith("i") ? GL_INT_SAMPLER_3D : type.startsWith("u") ? GL_UNSIGNED_INT_SAMPLER_3D : GL_SAMPLER_3D;
			}
			return type.startsWith("i") ? GL_INT_SAMPLER_2D : type.startsWith("u") ? GL_UNSIGNED_INT_SAMPLER_2D : GL_SAMPLER_2D;
		}
		return uniforms[index].type().glType();
	}

	/** Copies the value of a uniform out, tightly packed. */
	void read(int location, long target) {
		int index = location & 0xFFFF;
		if (location < 0 || index >= uniforms.length + samplers.size()) return;
		if (index >= uniforms.length) {
			memPutInt(target, samplerUnits[index - uniforms.length]);
			return;
		}
		GlslTranslator.Uniform u = uniforms[index];
		long source = uniformData + u.offset() + (long) (location >>> 16) * u.type().stride();
		for (int c = 0; c < u.type().columns; c++) {
			memCopy(source + 16L * c, target + 4L * c * u.type().rows, 4L * u.type().rows);
		}
	}

	void setInts(int location, int components, int count, long values) {
		if (location < 0) return;
		int element = location >>> 16;
		location &= 0xFFFF;
		int sampler = location - uniforms.length;
		if (sampler >= 0) {
			if (sampler < samplerUnits.length) samplerUnits[sampler] = memGetInt(values);
			return;
		}
		write(uniforms[location], element, 1, components, count, values);
	}

	void setFloats(int location, int components, int count, long values) {
		if (location < 0) return;
		int element = location >>> 16;
		location &= 0xFFFF;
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
		if (location < uniforms.length) write(uniforms[location], element, 1, components, count, values);
	}

	void setMatrix(int location, int size, int count, boolean transpose, long values) {
		if (location < 0) return;
		int element = location >>> 16;
		location &= 0xFFFF;
		if (location >= uniforms.length) return;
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
				write(uniforms[location], element, size, size, count, t);
			}
			return;
		}
		write(uniforms[location], element, size, size, count, values);
	}

	/** Copies tightly packed values into the std140 block, noting whether anything changed. */
	private void write(GlslTranslator.Uniform u, int first, int columns, int rows, int count, long values) {
		if (u.type().columns != columns) return; // GL_INVALID_OPERATION: no effect
		rows = Math.min(rows, u.type().rows);
		int elements = Math.min(count, Math.max(1, u.arrayLength()) - first);
		for (int e = 0; e < elements; e++) {
			for (int c = 0; c < columns; c++) {
				long target = uniformData + u.offset() + (long) (first + e) * u.type().stride() + 16L * c;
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

	/** Where a matrix is in the uniform data, or -1. */
	int matrixOffset(String uniform) {
		Integer index = locations.get(uniform);
		return index == null || index >= uniforms.length || uniforms[index].type().columns != 4 ? -1 : uniforms[index].offset();
	}

	/** The first uniform that has different values in two copies of the uniform data, or null. Leaves out the fog. */
	String difference(long a, long b) {
		if (uniformSize == 0 || memByteBuffer(a, uniformSize).mismatch(memByteBuffer(b, uniformSize)) < 0) return null;
		for (int i = 0; i < uniforms.length; i++) {
			// The game has the rotation of the view only to compute the fog.
			if (uniforms[i].name().startsWith("Fog") || uniforms[i].name().equals("IViewRotMat")) continue;
			int from = uniforms[i].offset();
			int size = (i + 1 < uniforms.length ? uniforms[i + 1].offset() : uniformSize) - from;
			if (memByteBuffer(a + from, size).mismatch(memByteBuffer(b + from, size)) >= 0) return uniforms[i].name();
		}
		return null;
	}

	/** Uses other values for the uniforms until {@link #takeBack}. */
	void lend(long values, float x, float y, float z) {
		if (uniformSize > 0) {
			if (ownUniforms == NULL) ownUniforms = nmemAllocChecked(uniformSize);
			memCopy(uniformData, ownUniforms, uniformSize);
			replace(values);
		}
		System.arraycopy(instanceValue, 0, ownInstance, 0, 3);
		instance(x, y, z);
	}

	void takeBack() {
		if (uniformSize > 0) replace(ownUniforms);
		instance(ownInstance[0], ownInstance[1], ownInstance[2]);
	}

	private void replace(long values) {
		if (memByteBuffer(uniformData, uniformSize).mismatch(memByteBuffer(values, uniformSize)) < 0) return;
		memCopy(values, uniformData, uniformSize);
		uniformsDirty = true;
	}

	private void instance(float x, float y, float z) {
		if (instanceValue[0] == x && instanceValue[1] == y && instanceValue[2] == z) return;
		instanceValue[0] = x;
		instanceValue[1] = y;
		instanceValue[2] = z;
		instanceDirty = true;
	}

	void destroy() {
		if (linked) unlink();
	}

	private void unlink() {
		if (uniformData != 0) nmemFree(uniformData);
		uniformData = 0;
		if (ownUniforms != 0) nmemFree(ownUniforms);
		ownUniforms = 0;
		linked = false;
		locations.clear();
		Pipelines.forget(this);
		long vertexModule = this.vertexModule;
		long fragmentModule = this.fragmentModule;
		long setLayout = this.setLayout;
		long pipelineLayout = this.pipelineLayout;
		this.fragmentModule = 0;
		Gpu.defer(() -> {
			vkDestroyShaderModule(Gpu.device(), vertexModule, null);
			if (fragmentModule != 0) vkDestroyShaderModule(Gpu.device(), fragmentModule, null);
			vkDestroyPipelineLayout(Gpu.device(), pipelineLayout, null);
			vkDestroyDescriptorSetLayout(Gpu.device(), setLayout, null);
		});
	}
}
