package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.vulkan.EXTTransformFeedback.*;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;

/** Transform feedback: writes the outputs of vertex shaders to buffers. */
final class Feedback {
	static final int POINTS = 4;

	/** Bound to the general GL_TRANSFORM_FEEDBACK_BUFFER target. */
	static GlBuffer bound;
	static final GlBuffer[] buffers = new GlBuffer[POINTS];
	static final long[] offsets = new long[POINTS];
	static final long[] sizes = new long[POINTS];
	private static boolean running;
	private static boolean paused;
	/** Vertices written since the start. No shader stage changes their number, so it is known here. */
	private static long written;

	private Feedback() {}

	static void begin() {
		running = true;
		paused = false;
		written = 0;
	}

	static void end() {
		running = paused = false;
	}

	static void pause(boolean pause) {
		paused = pause;
	}

	static boolean active() {
		return running && !paused;
	}

	static void forget(GlBuffer buffer) {
		if (bound == buffer) bound = null;
		for (int i = 0; i < POINTS; i++) {
			if (buffers[i] == buffer) buffers[i] = null;
		}
	}

	static void draw(VertexArray vertices, int mode, int count, int instances, Runnable command) {
		GlProgram program = VkGl.State.program();
		if (program == null || !program.linked || program.feedbackStrides.length == 0) return;
		int[] strides = program.feedbackStrides;
		long vertexCount = switch (mode) {
			case GL_LINES -> count / 2 * 2L;
			case GL_LINE_STRIP -> Math.max(0, count - 1) * 2L;
			case GL_TRIANGLES -> count / 3 * 3L;
			case GL_TRIANGLE_STRIP, GL_TRIANGLE_FAN -> Math.max(0, count - 2) * 3L;
			default -> count;
		} * instances;
		for (int i = 0; i < strides.length; i++) {
			if (i >= POINTS || buffers[i] == null) return;
			if ((written + vertexCount) * strides[i] > Math.min(sizes[i], buffers[i].size - offsets[i])) return;
			buffers[i].writtenByGpu();
		}
		if (!Draws.prepareFeedback(vertices.layout(), mode)) return;
		vertices.bindBuffers();
		VkCommandBuffer cmd = Gpu.mainCmd();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var handles = stack.mallocLong(strides.length);
			var starts = stack.mallocLong(strides.length);
			var lengths = stack.mallocLong(strides.length);
			for (int i = 0; i < strides.length; i++) {
				handles.put(i, buffers[i].buffer);
				starts.put(i, buffers[i].offset + offsets[i] + written * strides[i]);
				lengths.put(i, vertexCount * strides[i]);
			}
			vkCmdBindTransformFeedbackBuffersEXT(cmd, 0, handles, starts, lengths);
			vkCmdBeginTransformFeedbackEXT(cmd, 0, (java.nio.LongBuffer) null, null);
			command.run();
			vkCmdEndTransformFeedbackEXT(cmd, 0, (java.nio.LongBuffer) null, null);
		}
		org.lwjgl.vulkan.VK13.vkCmdEndRendering(cmd);
		GlBuffer.barrier(cmd);
		written += vertexCount;
	}
}
