package io.github.fernsehheft.pyroclast.mc1201.gl;

import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import java.nio.LongBuffer;
import org.lwjgl.vulkan.KHRPushDescriptor;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkViewport;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

/** Turns the current OpenGL state into Vulkan commands before a draw, skipping whatever has not changed. */
final class Draws {
	private static final int MAX_SAMPLERS = 16;

	// What the main command buffer of frame `frame` has bound.
	private static long frame = -1;
	private static long pipeline;
	private static long pipelineLayout;
	private static Pipelines.Key key;
	private static long vertexBuffer;
	private static long vertexOffset;
	private static long indexBuffer;
	private static int indexSize;
	/** Program whose own section offset is bound, or null. */
	private static GlProgram instanceOwner;
	private static int cullMode;
	private static int topology;
	private static int depthTest;
	private static int depthWrite;
	private static int compareOp;
	private static int depthBias;
	private static float biasFactor;
	private static float biasUnits;
	private static final int[] viewport = new int[4];
	private static final int[] scissor = new int[4];
	private static final long[] views = new long[MAX_SAMPLERS];
	private static final long[] samplers = new long[MAX_SAMPLERS];

	// Reused native structs, so that a draw allocates nothing.
	private static final VkViewport.Buffer viewportInfo = VkViewport.calloc(1);
	private static final VkRect2D.Buffer scissorInfo = VkRect2D.calloc(1);
	private static final LongBuffer oneHandle = memAllocLong(1);
	private static final LongBuffer oneOffset = memAllocLong(1);
	private static final VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(1 + MAX_SAMPLERS);
	private static final VkDescriptorBufferInfo.Buffer uniformInfo = VkDescriptorBufferInfo.calloc(1);
	private static final VkDescriptorImageInfo.Buffer[] imageInfos = new VkDescriptorImageInfo.Buffer[MAX_SAMPLERS];

	private static VulkanBuffer defaults;
	private static GlTexture missingTexture;

	static {
		for (int i = 0; i < MAX_SAMPLERS; i++) imageInfos[i] = VkDescriptorImageInfo.calloc(1);
	}

	private Draws() {}

	private static void startFrame() {
		frame = Gpu.frame();
		pipeline = pipelineLayout = vertexBuffer = indexBuffer = 0;
		instanceOwner = null;
		cullMode = topology = depthTest = depthWrite = compareOp = depthBias = -1;
		biasFactor = biasUnits = Float.NaN;
		viewport[2] = scissor[2] = -1;
		if (defaults == null) {
			defaults = new VulkanBuffer(Gpu.context(), 32, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT, VulkanBuffer.Memory.UPLOAD);
			memPutFloat(defaults.mapped + 12, 1);
			memPutInt(defaults.mapped + 28, 1);
			memSet(defaults.mapped, 0, 12);
			memSet(defaults.mapped + 16, 0, 12);
		}
		if (missingTexture == null) {
			missingTexture = new GlTexture(0);
			missingTexture.allocate(0, org.lwjgl.opengl.GL11.GL_RGBA8, 1, 1);
			missingTexture.parameter(org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
			int black = 0xFF000000;
			try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
				missingTexture.upload(0, 0, 0, 1, 1, 4, memAddress(stack.ints(black)), 1, 4);
			}
		}
		oneHandle.put(0, defaults.handle);
		oneOffset.put(0, 0);
		vkCmdBindVertexBuffers(Gpu.mainCmd(), Pipelines.DEFAULTS_BINDING, oneHandle, oneOffset);
	}

	/**
	 * Binds everything but the vertex and index buffers.
	 *
	 * @param bindInstance whether to supply the current section offset; batched
	 *                     terrain draws bind their own buffer of offsets instead
	 * @return false when the draw can have no effect
	 */
	static boolean prepare(VertexLayout layout, int mode, boolean bindInstance) {
		GlProgram program = VkGl.State.program();
		GlFramebuffer framebuffer = VkGl.State.framebuffer();
		if (program == null || !program.linked || !framebuffer.complete()) return false;
		if (frame != Gpu.frame()) startFrame();

		// Layout transitions must be recorded before the render pass opens.
		int samplerCount = program.samplerUnits.length;
		for (int i = 0; i < samplerCount; i++) texture(program, framebuffer, i).useAsSampled();
		RenderPasses.begin(framebuffer);

		VkCommandBuffer cmd = Gpu.mainCmd();
		int newTopology = Pipelines.topology(mode);
		bindPipeline(cmd, program, framebuffer, layout, Pipelines.topologyClass(newTopology));
		if (topology != newTopology) vkCmdSetPrimitiveTopology(cmd, topology = newTopology);
		setDynamicState(cmd, framebuffer);
		if (!setViewport(cmd, framebuffer)) return false;
		pushDescriptors(cmd, program, framebuffer);

		if (program.instanceLocation >= 0 && bindInstance && (program.instanceDirty || instanceOwner != program)) {
			long target = Gpu.stream(Pipelines.INSTANCE_STRIDE, 4);
			for (int i = 0; i < 3; i++) memPutFloat(target + 4L * i, program.instanceValue[i]);
			bindInstances(Gpu.streamBuffer(), Gpu.streamOffset());
			program.instanceDirty = false;
			instanceOwner = program;
		}
		return true;
	}

	private static GlTexture texture(GlProgram program, GlFramebuffer framebuffer, int sampler) {
		GlTexture texture = VkGl.State.texture(program.samplerUnits[sampler]);
		// Sampling the image being rendered to is undefined in OpenGL and forbidden in Vulkan.
		if (texture == null || texture.image == null || texture == framebuffer.color || texture == framebuffer.depth) return missingTexture;
		return texture;
	}

	private static void bindPipeline(VkCommandBuffer cmd, GlProgram program, GlFramebuffer framebuffer, VertexLayout layout, int topologyClass) {
		int colorFormat = framebuffer.color == null ? VK_FORMAT_UNDEFINED : framebuffer.color.format;
		boolean depth = framebuffer.depth != null;
		long blend = VkGl.State.blendKey();
		int colorMask = VkGl.State.colorMask();
		int logicOp = VkGl.State.logicOp();
		boolean lines = VkGl.State.wireframe();
		Pipelines.Key k = key;
		if (pipeline != 0 && k.program() == program.name && k.layout() == layout.id && k.topologyClass() == topologyClass
			&& k.colorFormat() == colorFormat && k.depth() == depth && k.blend() == blend && k.colorMask() == colorMask
			&& k.logicOp() == logicOp && k.lines() == lines && pipelineLayout == program.pipelineLayout) {
			return;
		}
		key = new Pipelines.Key(program.name, layout.id, topologyClass, colorFormat, depth, blend, colorMask, logicOp, lines);
		long next = Pipelines.get(key, program, layout);
		if (next != pipeline) vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline = next);
	}

	private static void setDynamicState(VkCommandBuffer cmd, GlFramebuffer framebuffer) {
		int cull = VkGl.State.cull() ? VK_CULL_MODE_BACK_BIT : VK_CULL_MODE_NONE;
		if (cullMode != cull) vkCmdSetCullMode(cmd, cullMode = cull);
		int test = VkGl.State.depthTest() ? 1 : 0;
		if (depthTest != test) vkCmdSetDepthTestEnable(cmd, (depthTest = test) != 0);
		int write = VkGl.State.depthWrite() ? 1 : 0;
		if (depthWrite != write) vkCmdSetDepthWriteEnable(cmd, (depthWrite = write) != 0);
		int compare = VkGl.State.compareOp();
		if (compareOp != compare) vkCmdSetDepthCompareOp(cmd, compareOp = compare);
		int bias = VkGl.State.depthBias() ? 1 : 0;
		if (depthBias != bias) vkCmdSetDepthBiasEnable(cmd, (depthBias = bias) != 0);
		float factor = VkGl.State.biasFactor();
		float units = VkGl.State.biasUnits();
		if (biasFactor != factor || biasUnits != units) {
			biasFactor = factor;
			biasUnits = units;
			vkCmdSetDepthBias(cmd, units, 0, factor);
		}
	}

	private static boolean setViewport(VkCommandBuffer cmd, GlFramebuffer framebuffer) {
		int[] v = VkGl.State.viewport();
		if (v[2] <= 0 || v[3] <= 0) return false;
		if (!java.util.Arrays.equals(v, viewport)) {
			System.arraycopy(v, 0, viewport, 0, 4);
			viewportInfo.get(0).set(v[0], v[1], v[2], v[3], 0, 1);
			vkCmdSetViewport(cmd, 0, viewportInfo);
		}
		int x = 0;
		int y = 0;
		int right = framebuffer.width();
		int top = framebuffer.height();
		if (VkGl.State.scissorTest()) {
			int[] s = VkGl.State.scissor();
			x = Math.max(0, s[0]);
			y = Math.max(0, s[1]);
			right = Math.min(right, s[0] + s[2]);
			top = Math.min(top, s[1] + s[3]);
		}
		int width = right - x;
		int height = top - y;
		if (width <= 0 || height <= 0) return false;
		if (scissor[0] != x || scissor[1] != y || scissor[2] != width || scissor[3] != height) {
			scissor[0] = x;
			scissor[1] = y;
			scissor[2] = width;
			scissor[3] = height;
			scissorInfo.get(0).offset().set(x, y);
			scissorInfo.get(0).extent().set(width, height);
			vkCmdSetScissor(cmd, 0, scissorInfo);
		}
		return true;
	}

	private static void pushDescriptors(VkCommandBuffer cmd, GlProgram program, GlFramebuffer framebuffer) {
		boolean all = pipelineLayout != program.pipelineLayout;
		pipelineLayout = program.pipelineLayout;
		int count = 0;
		if (program.uniformSize > 0 && (all || program.uniformsDirty)) {
			memCopy(program.uniformData, Gpu.stream(program.uniformSize, Gpu.context().uniformAlignment), program.uniformSize);
			program.uniformsDirty = false;
			uniformInfo.get(0).set(Gpu.streamBuffer(), Gpu.streamOffset(), program.uniformSize);
			writes.get(count++).sType$Default().dstBinding(GlslTranslator.UNIFORM_BINDING).descriptorCount(1)
				.descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).pBufferInfo(uniformInfo).pImageInfo(null);
		}
		for (int i = 0; i < program.samplerUnits.length; i++) {
			GlTexture texture = texture(program, framebuffer, i);
			long sampler = texture.sampler();
			if (!all && views[i] == texture.view && samplers[i] == sampler) continue;
			views[i] = texture.view;
			samplers[i] = sampler;
			imageInfos[i].get(0).set(sampler, texture.view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
			writes.get(count++).sType$Default().dstBinding(GlslTranslator.FIRST_SAMPLER_BINDING + i)
				.descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pBufferInfo(null).pImageInfo(imageInfos[i]).descriptorCount(1);
		}
		if (count > 0) {
			writes.limit(count);
			KHRPushDescriptor.vkCmdPushDescriptorSetKHR(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, program.pipelineLayout, 0, writes);
			writes.clear();
		}
	}

	static void bindVertices(long buffer, long offset) {
		if (vertexBuffer == buffer && vertexOffset == offset) return;
		vertexBuffer = buffer;
		vertexOffset = offset;
		oneHandle.put(0, buffer);
		oneOffset.put(0, offset);
		vkCmdBindVertexBuffers(Gpu.mainCmd(), Pipelines.VERTEX_BINDING, oneHandle, oneOffset);
	}

	static void bindInstances(long buffer, long offset) {
		instanceOwner = null;
		oneHandle.put(0, buffer);
		oneOffset.put(0, offset);
		vkCmdBindVertexBuffers(Gpu.mainCmd(), Pipelines.INSTANCE_BINDING, oneHandle, oneOffset);
	}

	static void bindIndices(long buffer, int size) {
		if (indexBuffer == buffer && indexSize == size) return;
		indexBuffer = buffer;
		indexSize = size;
		vkCmdBindIndexBuffer(Gpu.mainCmd(), buffer, 0, size == 4 ? VK_INDEX_TYPE_UINT32 : VK_INDEX_TYPE_UINT16);
	}
}
