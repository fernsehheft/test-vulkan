package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.vulkan.VK10.VK_FORMAT_UNDEFINED;

import java.util.Arrays;

/** A vertex array object: where each attribute comes from, and the index buffer. */
final class VertexArray {
	static final int MAX_ATTRIBUTES = 16;

	GlBuffer elements;
	/** Per attribute: how it is stored, where in its vertex, and which binding it reads. */
	private final int[] sizes = new int[MAX_ATTRIBUTES];
	private final int[] types = new int[MAX_ATTRIBUTES];
	private final boolean[] normalized = new boolean[MAX_ATTRIBUTES];
	private final boolean[] integer = new boolean[MAX_ATTRIBUTES];
	private final int[] relativeOffsets = new int[MAX_ATTRIBUTES];
	private final int[] sources = new int[MAX_ATTRIBUTES];
	private final boolean[] enabled = new boolean[MAX_ATTRIBUTES];
	/** Per binding of OpenGL: the buffer and how to step through it. */
	private final GlBuffer[] buffers = new GlBuffer[MAX_ATTRIBUTES];
	private final long[] offsets = new long[MAX_ATTRIBUTES];
	private final int[] strides = new int[MAX_ATTRIBUTES];
	private final int[] divisors = new int[MAX_ATTRIBUTES];

	private VertexLayout layout;
	/** Bindings of Vulkan. Attributes with the same buffer, stride and rate share one. */
	private final GlBuffer[] bindingBuffers = new GlBuffer[MAX_ATTRIBUTES];
	private final long[] bindingOffsets = new long[MAX_ATTRIBUTES];

	VertexArray() {
		for (int i = 0; i < MAX_ATTRIBUTES; i++) sources[i] = i;
	}

	private static boolean valid(int index) {
		return index >= 0 && index < MAX_ATTRIBUTES;
	}

	void enable(int index, boolean on) {
		if (!valid(index) || enabled[index] == on) return;
		enabled[index] = on;
		layout = null;
	}

	boolean isEnabled(int index) {
		return valid(index) && enabled[index];
	}

	/** Describes an attribute together with its buffer, which takes the binding with the same number. */
	void attribute(int index, GlBuffer buffer, int size, int type, boolean normalized, boolean integer, int stride, long offset) {
		if (!valid(index)) return;
		format(index, size, type, normalized, integer, 0);
		source(index, index);
		buffer(index, buffer, offset, stride == 0 ? VertexLayout.size(size, type) : stride);
	}

	void format(int index, int size, int type, boolean normalized, boolean integer, int relativeOffset) {
		if (!valid(index)) return;
		if (sizes[index] == size && types[index] == type && this.normalized[index] == normalized && this.integer[index] == integer
			&& relativeOffsets[index] == relativeOffset) return;
		sizes[index] = size;
		types[index] = type;
		this.normalized[index] = normalized;
		this.integer[index] = integer;
		relativeOffsets[index] = relativeOffset;
		layout = null;
	}

	/** Lets an attribute read from a binding. */
	void source(int index, int binding) {
		if (!valid(index) || !valid(binding) || sources[index] == binding) return;
		sources[index] = binding;
		layout = null;
	}

	void buffer(int binding, GlBuffer buffer, long offset, int stride) {
		if (!valid(binding) || buffers[binding] == buffer && offsets[binding] == offset && strides[binding] == stride) return;
		buffers[binding] = buffer;
		offsets[binding] = offset;
		strides[binding] = stride;
		layout = null;
	}

	void divisor(int binding, int divisor) {
		if (!valid(binding) || divisors[binding] == divisor) return;
		divisors[binding] = divisor;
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
			int source = sources[i];
			GlBuffer buffer = buffers[source];
			if (!enabled[i] || buffer == null) continue;
			int stride = strides[source];
			long offset = offsets[source] + relativeOffsets[i];
			// With the older functions, the place in the vertex is part of the offset of the buffer.
			int inVertex = relativeOffsets[i] != 0 || stride == 0 ? relativeOffsets[i] : (int) (offset % stride);
			int format = VertexLayout.format(sizes[i], types[i], normalized[i], integer[i], stride - inVertex);
			if (format == VK_FORMAT_UNDEFINED) continue;
			int binding = 0;
			while (binding < count && !(bindingBuffers[binding] == buffer && bindingStrides[binding] == stride
				&& bindingDivisors[binding] == divisors[source] && offset >= bindingOffsets[binding]
				&& offset - bindingOffsets[binding] < stride)) {
				binding++;
			}
			if (binding == count) {
				count++;
				bindingBuffers[binding] = buffer;
				bindingStrides[binding] = stride;
				bindingDivisors[binding] = divisors[source];
				bindingOffsets[binding] = offset < stride ? 0 : offset - relativeOffsets[i];
			}
			active[i] = format;
			relative[i] = (int) (offset - bindingOffsets[binding]);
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

	/** The buffer of a binding of {@link #layout}. */
	GlBuffer bindingBuffer(int binding) {
		return bindingBuffers[binding];
	}

	long bindingOffset(int binding) {
		return bindingOffsets[binding];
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
