package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL11.GL_TRIANGLES;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.vkCmdDrawIndexedIndirect;

import io.github.fernsehheft.pyroclast.core.BlockSides;
import java.util.Arrays;

/**
 * Draws many meshes that differ only in their position. Meshes that share their
 * buffers take one indirect call.
 */
public final class IndirectBatch {
	/** VkDrawIndexedIndirectCommand. */
	private static final int COMMAND_SIZE = 20;

	/**
	 * Where a mesh is in device memory. It is out of date once one of its buffers gets new contents.
	 *
	 * @param indices null if the mesh uses the index buffer that is shared by all
	 */
	public record Mesh(long vertexBuffer, long vertexOffset, GlBuffer indices, int indexSize, int indexCount, int x, int y, int z) {
		/**
		 * @param indexBuffer 0 for the shared one
		 * @return null if there is nothing to draw
		 */
		public static Mesh of(int vertexBuffer, int indexBuffer, int indexSize, int indexCount, int x, int y, int z) {
			GlBuffer vertices = VkGl.buffer(vertexBuffer);
			GlBuffer indices = indexBuffer == 0 ? null : VkGl.buffer(indexBuffer);
			if (indexCount <= 0 || vertices == null || indexBuffer != 0 && indices == null || vertices.buffer == 0) return null;
			return new Mesh(vertices.buffer, vertices.offset, indices, indexSize, indexCount, x, y, z);
		}
	}

	/** Meshes that share a vertex buffer, stored compactly because this is walked every frame. */
	private static final class Group {
		/** Per mesh: index count, index size, x, y, z. */
		private static final int INTS = 5;

		private long vertexBuffer;
		private int size;
		private int[] ints = new int[256 * INTS];
		private long[] vertexOffsets = new long[256];
		/** An entry is null if the mesh uses the shared index buffer. */
		private GlBuffer[] indexBuffers = new GlBuffer[256];

		void add(Mesh mesh, long skippedBytes, int indexCount) {
			if (size == vertexOffsets.length) {
				ints = Arrays.copyOf(ints, size * 2 * INTS);
				vertexOffsets = Arrays.copyOf(vertexOffsets, size * 2);
				indexBuffers = Arrays.copyOf(indexBuffers, size * 2);
			}
			vertexOffsets[size] = mesh.vertexOffset + skippedBytes;
			indexBuffers[size] = mesh.indices;
			int i = size++ * INTS;
			ints[i] = indexCount;
			ints[i + 1] = mesh.indexSize;
			ints[i + 2] = mesh.x;
			ints[i + 3] = mesh.y;
			ints[i + 4] = mesh.z;
		}

		void clear() {
			Arrays.fill(indexBuffers, 0, size, null);
			size = 0;
		}
	}

	public static final class MeshList {
		private final boolean farToNear;
		private Group[] groups = {new Group()};
		private int groupCount;
		private int size;

		/**
		 * Meshes are added from near to far.
		 *
		 * @param farToNear whether they have to be drawn in exactly the opposite order. Otherwise those with the same buffer are drawn together.
		 */
		public MeshList(boolean farToNear) {
			this.farToNear = farToNear;
		}

		public void clear() {
			for (int i = 0; i < groupCount; i++) groups[i].clear();
			groupCount = size = 0;
		}

		public int size() {
			return size;
		}

		public void add(Mesh mesh) {
			add(mesh, 0, mesh.indexCount);
		}

		/** Adds the quads of a mesh with shared indices that are in the given groups, see {@link BlockSides}. */
		public void add(Mesh mesh, int[] sides, int stride, int groups) {
			int start = -1;
			for (int g = 0; g <= BlockSides.GROUPS; g++) {
				if ((groups >> g & 1) != 0) {
					if (start < 0) start = sides[g];
				} else if (start >= 0) {
					if (sides[g] > start) add(mesh, 4L * start * stride, (sides[g] - start) * 6);
					start = -1;
				}
			}
		}

		private void add(Mesh mesh, long skippedBytes, int indexCount) {
			group(mesh.vertexBuffer).add(mesh, skippedBytes, indexCount);
			size++;
		}

		private Group group(long vertexBuffer) {
			for (int i = groupCount - 1; i >= 0; i--) {
				if (groups[i].vertexBuffer == vertexBuffer) return groups[i];
				if (farToNear) break;
			}
			if (groupCount == groups.length) {
				groups = Arrays.copyOf(groups, groupCount * 2);
				for (int i = groupCount; i < groups.length; i++) groups[i] = new Group();
			}
			Group group = groups[groupCount++];
			group.vertexBuffer = vertexBuffer;
			return group;
		}
	}

	private IndirectBatch() {}

	/**
	 * Draws the meshes with the current program and state, seen from the given position.
	 *
	 * @param sharedIndices the index buffer for meshes that have none
	 */
	public static void draw(int vertexArray, MeshList meshes, int sharedIndices, int sharedIndexSize, double x, double y, double z) {
		VertexLayout layout = VkGl.vertexLayout(vertexArray);
		GlBuffer shared = VkGl.buffer(sharedIndices);
		DrawList.unsupported("it draws terrain");
		if (!Draws.prepare(layout, GL_TRIANGLES, false)) return;
		long position = Gpu.stream((long) meshes.size * Pipelines.INSTANCE_STRIDE, Math.max(4, Gpu.context().storageAlignment));
		Draws.bindInstances(Gpu.streamBuffer(), Gpu.streamOffset());
		long command = Gpu.stream((long) meshes.size * COMMAND_SIZE, 4);
		long commandBuffer = Gpu.streamBuffer();
		long commandOffset = Gpu.streamOffset();
		int count = 0;
		int stride = layout.stride;
		for (int g = 0; g < meshes.groupCount; g++) {
			Group group = meshes.groups[meshes.farToNear ? meshes.groupCount - 1 - g : g];
			int runStart = count;
			long runIndices = 0;
			int runIndexSize = 0;
			int[] ints = group.ints;
			for (int n = 0; n < group.size; n++) {
				int i = meshes.farToNear ? group.size - 1 - n : n;
				int at = i * Group.INTS;
				GlBuffer indices = group.indexBuffers[i];
				int indexSize = ints[at + 1];
				if (indices == null) {
					indices = shared;
					indexSize = sharedIndexSize;
				}
				if (indices == null) continue;
				indices.sync();
				if (indices.buffer == 0) continue;
				if (indices.buffer != runIndices || indexSize != runIndexSize) {
					flush(group.vertexBuffer, runIndices, runIndexSize, commandBuffer, commandOffset, runStart, count);
					runStart = count;
					runIndices = indices.buffer;
					runIndexSize = indexSize;
				}
				memPutInt(command, ints[at]);
				memPutInt(command + 4, 1);
				memPutInt(command + 8, (int) (indices.offset / indexSize));
				memPutInt(command + 12, (int) (group.vertexOffsets[i] / stride));
				memPutInt(command + 16, count);
				memPutFloat(position, (float) (ints[at + 2] - x));
				memPutFloat(position + 4, (float) (ints[at + 3] - y));
				memPutFloat(position + 8, (float) (ints[at + 4] - z));
				command += COMMAND_SIZE;
				position += Pipelines.INSTANCE_STRIDE;
				count++;
			}
			flush(group.vertexBuffer, runIndices, runIndexSize, commandBuffer, commandOffset, runStart, count);
		}
	}

	private static void flush(long vertices, long indices, int indexSize, long commandBuffer, long commandOffset, int from, int to) {
		if (from == to) return;
		Draws.bindVertices(vertices, 0);
		Draws.bindIndices(indices, indexSize);
		vkCmdDrawIndexedIndirect(Gpu.mainCmd(), commandBuffer, commandOffset + (long) from * COMMAND_SIZE, to - from, COMMAND_SIZE);
	}
}
