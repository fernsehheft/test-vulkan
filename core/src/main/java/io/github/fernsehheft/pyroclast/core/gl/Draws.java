package io.github.fernsehheft.pyroclast.core.gl;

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
	static final int MAX_SAMPLERS = 20;
	static final int MAX_BLOCKS = 8;

	// What the main command buffer of frame `frame` has bound.
	private static long frame = -1;
	private static long packFrame = -1;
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
	private static int frontFace;
	private static int discard;
	private static int stencilTest;
	private static final int[] stencil = new int[14];
	private static final float[] blendColor = new float[4];
	/** Uniform buffer, its version and the bound range per block. */
	private static final GlBuffer[] blockBuffers = new GlBuffer[MAX_BLOCKS];
	private static final int[] blockVersions = new int[MAX_BLOCKS];
	private static final long[] blockOffsets = new long[MAX_BLOCKS];
	private static final long[] blockSizes = new long[MAX_BLOCKS];
	private static final int[] viewport = new int[4];
	private static final int[] scissor = new int[4];
	private static final long[] views = new long[MAX_SAMPLERS];
	private static final long[] samplers = new long[MAX_SAMPLERS];
	/** Buffer views for the draw being prepared. */
	private static final long[] texelViews = new long[MAX_SAMPLERS];

	// Reused native structs, so that a draw allocates nothing.
	private static final VkViewport.Buffer viewportInfo = VkViewport.calloc(1);
	private static final VkRect2D.Buffer scissorInfo = VkRect2D.calloc(1);
	private static final LongBuffer oneHandle = memAllocLong(1);
	private static final LongBuffer oneOffset = memAllocLong(1);
	private static final VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(1 + MAX_SAMPLERS + MAX_BLOCKS);
	private static final VkDescriptorBufferInfo.Buffer[] blockInfos = new VkDescriptorBufferInfo.Buffer[MAX_BLOCKS];
	private static final VkDescriptorBufferInfo.Buffer uniformInfo = VkDescriptorBufferInfo.calloc(1);
	private static final VkDescriptorImageInfo.Buffer[] imageInfos = new VkDescriptorImageInfo.Buffer[MAX_SAMPLERS];

	private static final LongBuffer[] texelInfos = new LongBuffer[MAX_SAMPLERS];

	/** {@link VkGl#attributeChanges} of the values that are bound now, or -1. */
	private static int defaults;
	private static GlTexture missingTexture;
	/** The shader pack that the current draw belongs to, or null. */
	private static GlPackSession pack;
	private static GlTexture missingArray;
	private static GlTexture missingVolume;

	static {
		for (int i = 0; i < MAX_SAMPLERS; i++) imageInfos[i] = VkDescriptorImageInfo.calloc(1);
		for (int i = 0; i < MAX_SAMPLERS; i++) texelInfos[i] = memAllocLong(1);
		for (int i = 0; i < MAX_BLOCKS; i++) blockInfos[i] = VkDescriptorBufferInfo.calloc(1);
	}

	private Draws() {}

	/** Assumes nothing about the state of the command buffer, because someone else recorded into it. */
	static void forgetState() {
		frame = -1;
	}

	private static void startFrame() {
		frame = Gpu.frame();
		pipeline = pipelineLayout = vertexBuffer = indexBuffer = 0;
		instanceOwner = null;
		stencil[0] = -1;
		blendColor[0] = Float.NaN;
		frontFace = discard = stencilTest = cullMode = topology = depthTest = depthWrite = compareOp = depthBias = -1;
		biasFactor = biasUnits = Float.NaN;
		viewport[2] = scissor[2] = -1;
		if (missingTexture == null) {
			missingTexture = new GlTexture(0);
			missingTexture.allocate(0, org.lwjgl.opengl.GL11.GL_RGBA8, 1, 1);
			missingTexture.parameter(org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
			int black = 0xFF000000;
			try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
				missingTexture.upload(0, 0, 0, 1, 1, new PixelFormats.Pixels(org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE),
					memAddress(stack.ints(black)), 4);
				missingVolume = new GlTexture(0);
				missingVolume.volume = true;
				missingVolume.allocateLevels(org.lwjgl.opengl.GL11.GL_RGBA8, 1, 1, 2, 1);
				missingVolume.parameter(org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
				for (int i = 0; i < 2; i++) {
					missingVolume.upload(0, 0, 0, i, 1, 1, new PixelFormats.Pixels(org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE),
						memAddress(stack.ints(black)), 4);
				}
				missingArray = new GlTexture(0);
				missingArray.allocateLevels(org.lwjgl.opengl.GL11.GL_RGBA8, 1, 1, 1, 1);
				missingArray.parameter(org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
				missingArray.upload(0, 0, 0, 1, 1, new PixelFormats.Pixels(org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE),
					memAddress(stack.ints(black)), 4);
			}
		}
		defaults = -1;
	}

	/** Binds the values of the attributes that no array is enabled for. */
	private static void bindDefaults(VkCommandBuffer cmd) {
		if (defaults == VkGl.attributeChanges) return;
		defaults = VkGl.attributeChanges;
		long target = Gpu.stream(32L * VertexArray.MAX_ATTRIBUTES, 16);
		float[] floats = VkGl.State.attributeFloats();
		int[] ints = VkGl.State.attributeInts();
		for (int i = 0; i < floats.length; i++) {
			long at = target + 32L * (i / 4) + 4L * (i % 4);
			memPutFloat(at, floats[i]);
			memPutInt(at + 16, ints[i]);
		}
		oneHandle.put(0, Gpu.streamBuffer());
		oneOffset.put(0, Gpu.streamOffset());
		vkCmdBindVertexBuffers(cmd, Pipelines.DEFAULTS_BINDING, oneHandle, oneOffset);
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
		if (program == null || !program.linked || program.fragmentModule == 0 || !framebuffer.complete() || VkGl.State.rasterizerDiscard()) return false;
		// Fetching a uniform buffer that only the GPU has would end the frame, so it comes first.
		fetchBlocks(program);
		pack = GlPackSession.of(framebuffer);
		if (pack != null) {
			if (!pack.prepare(program, layout, mode, !bindInstance)) return false;
			// The pack changes what is bound, so only the index buffer is remembered until something else is drawn.
			if (packFrame != Gpu.frame()) indexBuffer = 0;
			packFrame = Gpu.frame();
			frame = -1;
			return true;
		}
		if (frame != Gpu.frame()) startFrame();

		// Layout transitions must be recorded before the render pass opens.
		int samplerCount = program.samplerUnits.length;
		for (int i = 0; i < samplerCount; i++) readyTexture(program, framebuffer, i);
		RenderPasses.begin(framebuffer);

		VkCommandBuffer cmd = Gpu.mainCmd();
		int newTopology = Pipelines.topology(mode);
		bindPipeline(cmd, program, layout, Pipelines.topologyClass(newTopology), framebuffer.colorFormats(), framebuffer.outputs,
			framebuffer.depth == null ? VK_FORMAT_UNDEFINED : framebuffer.depth.format);
		bindDefaults(cmd);
		if (topology != newTopology) vkCmdSetPrimitiveTopology(cmd, topology = newTopology);
		setDynamicState(cmd, framebuffer.depth != null && framebuffer.depth.hasStencil(), false);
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

	/**
	 * Opens a render pass for a draw that only writes vertex shader outputs to buffers.
	 *
	 * @return false when the draw can have no effect
	 */
	static boolean prepareFeedback(VertexLayout layout, int mode) {
		GlProgram program = VkGl.State.program();
		if (program == null || !program.linked || program.feedbackStrides.length == 0) return false;
		pack = null;
		fetchBlocks(program);
		if (frame != Gpu.frame()) startFrame();
		for (int i = 0; i < program.samplerUnits.length; i++) readyTexture(program, null, i);
		RenderPasses.end();
		VkCommandBuffer cmd = Gpu.mainCmd();
		GlBuffer.barrier(cmd);
		RenderPasses.beginEmpty(cmd);
		int newTopology = Pipelines.topology(mode);
		bindPipeline(cmd, program, layout, Pipelines.topologyClass(newTopology), 0, 0, VK_FORMAT_UNDEFINED);
		bindDefaults(cmd);
		if (topology != newTopology) vkCmdSetPrimitiveTopology(cmd, topology = newTopology);
		setDynamicState(cmd, false, true);
		if (viewport[2] <= 0 || scissor[2] <= 0) {
			// Nothing is rasterized, but Vulkan wants both to be set.
			viewport[2] = scissor[2] = 0;
			viewportInfo.get(0).set(0, 0, 1, 1, 0, 1);
			vkCmdSetViewport(cmd, 0, viewportInfo);
			scissorInfo.get(0).offset().set(0, 0);
			scissorInfo.get(0).extent().set(1, 1);
			vkCmdSetScissor(cmd, 0, scissorInfo);
		}
		pushDescriptors(cmd, program, null);
		return true;
	}

	private static void fetchBlocks(GlProgram program) {
		for (int point : program.blockPoints) {
			GlBuffer buffer = VkGl.State.uniformBuffer(point);
			if (buffer != null) buffer.host();
		}
	}

	private static void readyTexture(GlProgram program, GlFramebuffer framebuffer, int sampler) {
		if (program.samplers.get(sampler).isBuffer()) {
			TexelBuffer texels = VkGl.State.texels(program.samplerUnits[sampler]);
			long view = texels == null ? 0 : texels.view();
			texelViews[sampler] = view != 0 ? view : TexelBuffer.empty(program.samplers.get(sampler).type());
		} else {
			texture(program, framebuffer, sampler).useAsSampled();
		}
	}

	private static GlTexture texture(GlProgram program, GlFramebuffer framebuffer, int sampler) {
		boolean array = program.samplers.get(sampler).isArray();
		boolean volume = program.samplers.get(sampler).isVolume();
		int unit = program.samplerUnits[sampler];
		GlTexture texture = array ? VkGl.State.textureArray(unit) : volume ? VkGl.State.textureVolume(unit) : VkGl.State.texture(unit);
		// Sampling the image being rendered to is undefined in OpenGL and forbidden in Vulkan.
		if (texture == null || texture.image == null || framebuffer != null && framebuffer.uses(texture)
			|| volume != texture.volume || array != (texture.layers > 0 && !volume)) return array ? missingArray : volume ? missingVolume : missingTexture;
		return texture;
	}

	private static void bindPipeline(VkCommandBuffer cmd, GlProgram program, VertexLayout layout, int topologyClass, long colorFormats, int outputs,
									 int depthFormat) {
		long blend = VkGl.State.blendKey();
		int colorMask = VkGl.State.colorMask();
		int logicOp = VkGl.State.logicOp();
		boolean lines = VkGl.State.wireframe();
		Pipelines.Key k = key;
		if (pipeline != 0 && k.program() == program.name && k.layout() == layout.id && k.topologyClass() == topologyClass
			&& k.colorFormats() == colorFormats && k.outputs() == outputs && k.depthFormat() == depthFormat && k.blend() == blend && k.colorMask() == colorMask
			&& k.logicOp() == logicOp && k.lines() == lines && pipelineLayout == program.pipelineLayout) {
			return;
		}
		key = new Pipelines.Key(program.name, layout.id, topologyClass, colorFormats, outputs, depthFormat, blend, colorMask, logicOp, lines);
		long next = Pipelines.get(key, program, layout);
		if (next != pipeline) vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline = next);
	}

	private static void setDynamicState(VkCommandBuffer cmd, boolean hasStencil, boolean discardAll) {
		int cull = VkGl.State.cullMode();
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
		// Images are bottom-up like in OpenGL, which mirrors the winding Vulkan sees.
		int front = VkGl.State.frontFaceClockwise() ? VK_FRONT_FACE_COUNTER_CLOCKWISE : VK_FRONT_FACE_CLOCKWISE;
		if (frontFace != front) vkCmdSetFrontFace(cmd, frontFace = front);
		int newDiscard = discardAll ? 1 : 0;
		if (discard != newDiscard) vkCmdSetRasterizerDiscardEnable(cmd, (discard = newDiscard) != 0);
		float[] color = VkGl.State.blendColor();
		if (!java.util.Arrays.equals(color, blendColor)) {
			System.arraycopy(color, 0, blendColor, 0, 4);
			vkCmdSetBlendConstants(cmd, color);
		}
		int newStencil = hasStencil && VkGl.State.stencilTest() ? 1 : 0;
		if (stencilTest != newStencil) vkCmdSetStencilTestEnable(cmd, (stencilTest = newStencil) != 0);
		int[] s = VkGl.State.stencil();
		if (stencil[0] == -1 || newStencil != 0 && !java.util.Arrays.equals(s, stencil)) {
			System.arraycopy(s, 0, stencil, 0, s.length);
			for (int i = 0; i < 2; i++) {
				int face = i == 0 ? VK_STENCIL_FACE_FRONT_BIT : VK_STENCIL_FACE_BACK_BIT;
				int at = 7 * i;
				vkCmdSetStencilOp(cmd, face, Pipelines.stencilOp(s[at]), Pipelines.stencilOp(s[at + 2]), Pipelines.stencilOp(s[at + 1]),
					Pipelines.compareOp(s[at + 3]));
				vkCmdSetStencilReference(cmd, face, s[at + 4]);
				vkCmdSetStencilCompareMask(cmd, face, s[at + 5]);
				vkCmdSetStencilWriteMask(cmd, face, s[at + 6]);
			}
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
			if (program.samplers.get(i).isBuffer()) {
				if (!all && views[i] == texelViews[i]) continue;
				views[i] = texelViews[i];
				samplers[i] = 0;
				texelInfos[i].put(0, texelViews[i]);
				writes.get(count++).sType$Default().dstBinding(GlslTranslator.FIRST_SAMPLER_BINDING + i).descriptorCount(1)
					.descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER).pBufferInfo(null).pImageInfo(null).pTexelBufferView(texelInfos[i]);
				continue;
			}
			GlTexture texture = texture(program, framebuffer, i);
			long sampler = texture.sampler(texture == missingTexture || texture == missingArray || texture == missingVolume ? null : VkGl.State.sampler(program.samplerUnits[i]));
			if (!all && views[i] == texture.view && samplers[i] == sampler) continue;
			views[i] = texture.view;
			samplers[i] = sampler;
			imageInfos[i].get(0).set(sampler, texture.view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
			writes.get(count++).sType$Default().dstBinding(GlslTranslator.FIRST_SAMPLER_BINDING + i)
				.descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pBufferInfo(null).pImageInfo(imageInfos[i]).descriptorCount(1);
		}
		for (int i = 0; i < program.blocks.size(); i++) {
			GlslTranslator.Block block = program.blocks.get(i);
			int point = program.blockPoints[i];
			GlBuffer buffer = VkGl.State.uniformBuffer(point);
			int version = buffer == null ? 0 : buffer.version;
			long from = VkGl.State.uniformOffset(point);
			long size = VkGl.State.uniformSize(point);
			if (!all && blockBuffers[i] == buffer && blockVersions[i] == version && blockOffsets[i] == from && blockSizes[i] == size) continue;
			blockBuffers[i] = buffer;
			blockVersions[i] = version;
			blockOffsets[i] = from;
			blockSizes[i] = size;
			long available = buffer == null ? 0 : Math.max(0, Math.min(size, buffer.size - from));
			long bound = Math.max(16, Math.max(available, block.size()));
			long target = Gpu.stream(bound, Gpu.context().uniformAlignment);
			long streamBuffer = Gpu.streamBuffer();
			long streamOffset = Gpu.streamOffset();
			if (available > 0) memCopy(buffer.host() + from, target, available);
			memSet(target + available, 0, bound - available);
			blockInfos[i].get(0).set(streamBuffer, streamOffset, bound);
			writes.get(count++).sType$Default().dstBinding(block.binding()).descriptorCount(1)
				.descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).pBufferInfo(blockInfos[i]).pImageInfo(null);
		}
		if (count > 0) {
			writes.limit(count);
			KHRPushDescriptor.vkCmdPushDescriptorSetKHR(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, program.pipelineLayout, 0, writes);
			writes.clear();
		}
	}

	/** @param index of the vertex buffer in the layout */
	static void bindVertices(int index, long buffer, long offset) {
		if (index > 0 && pack != null) return;
		if (index == 0) {
			bindVertices(buffer, offset);
			return;
		}
		oneHandle.put(0, buffer);
		oneOffset.put(0, offset);
		vkCmdBindVertexBuffers(Gpu.mainCmd(), Pipelines.binding(index), oneHandle, oneOffset);
	}

	static void bindVertices(long buffer, long offset) {
		if (pack != null) {
			pack.bind(VkGl.State.program(), buffer, offset);
			return;
		}
		if (vertexBuffer == buffer && vertexOffset == offset) return;
		vertexBuffer = buffer;
		vertexOffset = offset;
		oneHandle.put(0, buffer);
		oneOffset.put(0, offset);
		vkCmdBindVertexBuffers(Gpu.mainCmd(), Pipelines.VERTEX_BINDING, oneHandle, oneOffset);
	}

	static void bindInstances(long buffer, long offset) {
		if (pack != null) {
			pack.offsets(buffer, offset);
			return;
		}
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
