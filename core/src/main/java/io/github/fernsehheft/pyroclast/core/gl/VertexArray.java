package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.vulkan.VK10.VK_FORMAT_UNDEFINED;

import java.util.Arrays;

/** A vertex array object: where each attribute comes from, and the index buffer. */
final class VertexArray {
	static final int MAX_ATTRIBUTES = 16;

	GlBuffer elements;
	private final GlBuffer[] buffers = new GlBuffer[MAX_ATTRIBUTES];
	private final int[] formats = new int[MAX_ATTRIBUTES];
	private final int[] strides = new int[MAX_ATTRIBUTES];
	private final long[] offsets = new long[MAX_ATTRIBUTES];
	private final int[] divisors = new int[MAX_ATTRIBUTES];
	private final boolean[] enabled = new boolean[MAX_ATTRIBUTES];

	private VertexLayout layout;
	/** Attributes with the same buffer, stride and rate share a binding. */
	private final GlBuffer[] bindingBuffers = new GlBuffer[MAX_ATTRIBUTES];
	private final long[] bindingOffsets = new long[MAX_ATTRIBUTES];

	void enable(int index, boolean on) {
		if (index < 0 || index >= MAX_ATTRIBUTES || enabled[index] == on) return;
		enabled[index] = on;
		layout = null;
	}

	boolean isEnabled(int index) {
		return index >= 0 && index < MAX_ATTRIBUTES && enabled[index];
	}

	void attribute(int index, GlBuffer buffer, int size, int type, boolean normalized, boolean integer, int stride, long offset) {
		if (index < 0 || index >= MAX_ATTRIBUTES) return;
		if (stride == 0) stride = VertexLayout.size(size, type);
		int format = VertexLayout.format(size, type, normalized, integer, stride - (int) (offset % stride));
		if (buffers[index] == buffer && formats[index] == format && strides[index] == stride && offsets[index] == offset) return;
		buffers[index] = buffer;
		formats[index] = format;
		strides[index] = stride;
		offsets[index] = offset;
		layout = null;
	}

	void divisor(int index, int divisor) {
		if (index < 0 || index >= MAX_ATTRIBUTES || divisors[index] == divisor) return;
		divisors[index] = divisor;
		layout = null;
	}

	VertexLayout layout() {
		if (layout == null) layout = createLayout();
		return layout;
	}

	private VertexLayout createLayout() {
		int[] active = new int[MAX_ATTRIBUTES];
		int[] relative = new int[MAX_ATTRIBUTES];
		int[] bindings = new int[MAX_ATTRIBUTES];
		int[] bindingStrides = new int[MAX_ATTRIBUTES];
		int[] bindingDivisors = new int[MAX_ATTRIBUTES];
		int count = 0;
		Arrays.fill(bindingBuffers, null);
		for (int i = 0; i < MAX_ATTRIBUTES; i++) {
			active[i] = VK_FORMAT_UNDEFINED;
			if (!enabled[i] || buffers[i] == null || formats[i] == VK_FORMAT_UNDEFINED) continue;
			int binding = 0;
			while (binding < count && !(bindingBuffers[binding] == buffers[i] && bindingStrides[binding] == strides[i]
				&& bindingDivisors[binding] == divisors[i] && offsets[i] >= bindingOffsets[binding]
				&& offsets[i] - bindingOffsets[binding] < strides[i])) {
				binding++;
			}
			if (binding == count) {
				count++;
				bindingBuffers[binding] = buffers[i];
				bindingStrides[binding] = strides[i];
				bindingDivisors[binding] = divisors[i];
				bindingOffsets[binding] = offsets[i] < strides[i] ? 0 : offsets[i];
			}
			active[i] = formats[i];
			relative[i] = (int) (offsets[i] - bindingOffsets[binding]);
			bindings[i] = binding;
		}
		return VertexLayout.of(active, relative, bindings, Arrays.copyOf(bindingStrides, count), Arrays.copyOf(bindingDivisors, count));
	}

	/** Brings the buffers up to date. Returns false when one has no contents, so that nothing can be drawn. */
	boolean prepareBuffers() {
		int count = layout().strides.length;
		for (int i = 0; i < count; i++) {
			bindingBuffers[i].sync();
			if (bindingBuffers[i].buffer == 0) return false;
		}
		return true;
	}

	void bindBuffers() {
		int count = layout.strides.length;
		for (int i = 0; i < count; i++) Draws.bindVertices(i, bindingBuffers[i].buffer, bindingBuffers[i].offset + bindingOffsets[i]);
	}

	/** Forgets a deleted buffer. */
	void detach(GlBuffer buffer) {
		if (elements == buffer) elements = null;
		for (int i = 0; i < MAX_ATTRIBUTES; i++) {
			if (buffers[i] != buffer) continue;
			buffers[i] = null;
			layout = null;
		}
	}
}
