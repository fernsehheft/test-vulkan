package io.github.fernsehheft.pyroclast.mc1201.gl;

import static org.lwjgl.opengl.GL11.GL_TRIANGLES;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.vkCmdDrawIndexedIndirect;

/**
 * Collects meshes that differ only in their position and draws each run of
 * meshes that share their buffers with one indirect call, keeping the order.
 */
public final class IndirectBatch {
	/** VkDrawIndexedIndirectCommand. */
	private static final int COMMAND_SIZE = 20;

	private static VertexLayout layout;
	private static long commands;
	private static long commandBuffer;
	private static long commandOffset;
	private static long positions;
	private static int count;
	private static int runStart;
	private static long runVertices;
	private static long runIndices;
	private static int runIndexSize;

	private IndirectBatch() {}

	/** Prepares the current program and state. Returns false when nothing can be drawn. */
	public static boolean begin(int vertexArray, int maxMeshes) {
		layout = VkGl.vertexLayout(vertexArray);
		if (!Draws.prepare(layout, GL_TRIANGLES, false)) return false;
		positions = Gpu.stream((long) maxMeshes * Pipelines.INSTANCE_STRIDE, 4);
		Draws.bindInstances(Gpu.streamBuffer(), Gpu.streamOffset());
		commands = Gpu.stream((long) maxMeshes * COMMAND_SIZE, 4);
		commandBuffer = Gpu.streamBuffer();
		commandOffset = Gpu.streamOffset();
		count = runStart = 0;
		runVertices = 0;
		return true;
	}

	public static void add(int vertexBuffer, int indexBuffer, int indexSize, int indexCount, float x, float y, float z) {
		GlBuffer vertices = VkGl.buffer(vertexBuffer);
		GlBuffer indices = VkGl.buffer(indexBuffer);
		if (indexCount <= 0 || vertices == null || indices == null || vertices.buffer == 0 || indices.buffer == 0) return;
		if (vertices.buffer != runVertices || indices.buffer != runIndices || indexSize != runIndexSize) {
			flush();
			runVertices = vertices.buffer;
			runIndices = indices.buffer;
			runIndexSize = indexSize;
		}
		long command = commands + (long) count * COMMAND_SIZE;
		memPutInt(command, indexCount);
		memPutInt(command + 4, 1);
		memPutInt(command + 8, (int) (indices.offset / indexSize));
		memPutInt(command + 12, (int) (vertices.offset / layout.stride));
		memPutInt(command + 16, count);
		long position = positions + (long) count * Pipelines.INSTANCE_STRIDE;
		memPutFloat(position, x);
		memPutFloat(position + 4, y);
		memPutFloat(position + 8, z);
		count++;
	}

	private static void flush() {
		if (count == runStart) return;
		Draws.bindVertices(runVertices, 0);
		Draws.bindIndices(runIndices, runIndexSize);
		vkCmdDrawIndexedIndirect(Gpu.mainCmd(), commandBuffer, commandOffset + (long) runStart * COMMAND_SIZE, count - runStart, COMMAND_SIZE);
		runStart = count;
	}

	public static void end() {
		flush();
	}
}
