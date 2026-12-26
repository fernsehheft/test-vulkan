package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL11.GL_TRIANGLES;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.vkCmdDrawIndexedIndirect;

import java.util.Arrays;

/**
 * Draws many meshes that differ only in their position. Each run of meshes that
 * share their buffers takes one indirect call, and the order is kept.
 */
public final class IndirectBatch {
	/** VkDrawIndexedIndirectCommand. */
	private static final int COMMAND_SIZE = 20;

	/** Meshes in drawing order, stored compactly because it is walked every frame. */
	public static final class MeshList {
		/** Per mesh: index count, index size, x, y, z. */
		private static final int INTS = 5;

		private int size;
		private int[] ints = new int[256 * INTS];
		private long[] vertexBuffers = new long[256];
		private long[] vertexOffsets = new long[256];
		// The shared index buffer is replaced when it grows, so its location is looked up when drawing.
		private GlBuffer[] indexBuffers = new GlBuffer[256];

		public void clear() {
			Arrays.fill(indexBuffers, 0, size, null);
			size = 0;
		}

		public int size() {
			return size;
		}

		public void add(int vertexBuffer, int indexBuffer, int indexSize, int indexCount, int x, int y, int z) {
			GlBuffer vertices = VkGl.buffer(vertexBuffer);
			GlBuffer indices = VkGl.buffer(indexBuffer);
			if (indexCount <= 0 || vertices == null || indices == null || vertices.buffer == 0) return;
			if (size == vertexBuffers.length) {
				ints = Arrays.copyOf(ints, size * 2 * INTS);
				vertexBuffers = Arrays.copyOf(vertexBuffers, size * 2);
				vertexOffsets = Arrays.copyOf(vertexOffsets, size * 2);
				indexBuffers = Arrays.copyOf(indexBuffers, size * 2);
			}
			vertexBuffers[size] = vertices.buffer;
			vertexOffsets[size] = vertices.offset;
			indexBuffers[size] = indices;
			int i = size++ * INTS;
			ints[i] = indexCount;
			ints[i + 1] = indexSize;
			ints[i + 2] = x;
			ints[i + 3] = y;
			ints[i + 4] = z;
		}
	}

	private IndirectBatch() {}

	/** Draws the meshes with the current program and state, seen from the given position. */
	public static void draw(int vertexArray, MeshList meshes, double x, double y, double z) {
		VertexLayout layout = VkGl.vertexLayout(vertexArray);
		if (!Draws.prepare(layout, GL_TRIANGLES, false)) return;
		int size = meshes.size;
		long position = Gpu.stream((long) size * Pipelines.INSTANCE_STRIDE, Math.max(4, Gpu.context().storageAlignment));
		Draws.bindInstances(Gpu.streamBuffer(), Gpu.streamOffset());
		long command = Gpu.stream((long) size * COMMAND_SIZE, 4);
		long commandBuffer = Gpu.streamBuffer();
		long commandOffset = Gpu.streamOffset();
		int count = 0;
		int runStart = 0;
		long runVertices = 0;
		long runIndices = 0;
		int runIndexSize = 0;
		int[] ints = meshes.ints;
		for (int i = 0; i < size; i++) {
			GlBuffer indices = meshes.indexBuffers[i];
			indices.sync();
			if (indices.buffer == 0) continue;
			int at = i * MeshList.INTS;
			int indexSize = ints[at + 1];
			long vertices = meshes.vertexBuffers[i];
			if (vertices != runVertices || indices.buffer != runIndices || indexSize != runIndexSize) {
				flush(runVertices, runIndices, runIndexSize, commandBuffer, commandOffset, runStart, count);
				runStart = count;
				runVertices = vertices;
				runIndices = indices.buffer;
				runIndexSize = indexSize;
			}
			memPutInt(command, ints[at]);
			memPutInt(command + 4, 1);
			memPutInt(command + 8, (int) (indices.offset / indexSize));
			memPutInt(command + 12, (int) (meshes.vertexOffsets[i] / layout.stride));
			memPutInt(command + 16, count);
			memPutFloat(position, (float) (ints[at + 2] - x));
			memPutFloat(position + 4, (float) (ints[at + 3] - y));
			memPutFloat(position + 8, (float) (ints[at + 4] - z));
			command += COMMAND_SIZE;
			position += Pipelines.INSTANCE_STRIDE;
			count++;
		}
		flush(runVertices, runIndices, runIndexSize, commandBuffer, commandOffset, runStart, count);
	}

	private static void flush(long vertices, long indices, int indexSize, long commandBuffer, long commandOffset, int from, int to) {
		if (from == to) return;
		Draws.bindVertices(vertices, 0);
		Draws.bindIndices(indices, indexSize);
		vkCmdDrawIndexedIndirect(Gpu.mainCmd(), commandBuffer, commandOffset + (long) from * COMMAND_SIZE, to - from, COMMAND_SIZE);
	}
}
