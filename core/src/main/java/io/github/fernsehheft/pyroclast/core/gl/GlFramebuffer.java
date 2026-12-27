package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.vulkan.VK10.VK_FORMAT_UNDEFINED;

import java.util.ArrayList;
import java.util.List;

/** A framebuffer object. A full clear is held back so it can become the load operation of the next render pass. */
final class GlFramebuffer {
	static final int MAX_COLORS = 8;
	private static final List<GlFramebuffer> HELD_BACK = new ArrayList<>();

	/** A level of a texture, or of one layer of an array, to render to. */
	record Attachment(GlTexture texture, int level, int layer) {}

	final int name;
	private final Attachment[] colors = new Attachment[MAX_COLORS];
	private Attachment depthAttachment;
	/** Index into the attachments per shader output, or -1. */
	private int[] drawBuffers = {0};
	private int readBuffer;

	/** Attachment 0 of the shader outputs, by far the most common case. */
	GlTexture color;
	GlTexture depth;
	/** Number of shader outputs that can have an attachment. */
	int outputs = 1;

	boolean clearColor;
	boolean clearDepth;
	final float[] colorValue = new float[4];
	float depthValue = 1;

	GlFramebuffer(int name) {
		this.name = name;
	}

	/** @param index of the color attachment, or -1 for depth */
	void attach(int index, GlTexture texture, int level) {
		attach(index, texture, level, 0);
	}

	void attach(int index, GlTexture texture, int level, int layer) {
		beforeChange();
		Attachment attachment = texture == null ? null : new Attachment(texture, level, layer);
		if (index < 0) depthAttachment = attachment;
		else if (index < MAX_COLORS) colors[index] = attachment;
		update();
	}

	Attachment attachment(int index) {
		return index < 0 ? depthAttachment : index < MAX_COLORS ? colors[index] : null;
	}

	void setDrawBuffers(int[] indices) {
		beforeChange();
		drawBuffers = indices;
		update();
	}

	int drawBuffer(int output) {
		return output < drawBuffers.length ? drawBuffers[output] : -1;
	}

	void setReadBuffer(int index) {
		readBuffer = index;
	}

	int readBuffer() {
		return readBuffer;
	}

	private void beforeChange() {
		if (RenderPasses.isActive(this)) RenderPasses.end();
		flushClear();
	}

	private void update() {
		color = output(0) == null ? null : output(0).texture;
		depth = depthAttachment == null ? null : depthAttachment.texture;
		outputs = 1;
		for (int i = 1; i < drawBuffers.length; i++) {
			if (output(i) != null) outputs = i + 1;
		}
	}

	/** What a shader output is written to, or null. */
	Attachment output(int index) {
		int attachment = drawBuffer(index);
		return attachment < 0 ? null : colors[attachment];
	}

	GlTexture outputTexture(int index) {
		if (index == 0) return color;
		Attachment attachment = output(index);
		return attachment == null ? null : attachment.texture;
	}

	GlTexture readTexture() {
		return readBuffer < 0 || colors[readBuffer] == null ? null : colors[readBuffer].texture;
	}

	int readLevel() {
		return readBuffer < 0 || colors[readBuffer] == null ? 0 : colors[readBuffer].level;
	}

	int depthLevel() {
		return depthAttachment == null ? 0 : depthAttachment.level;
	}

	int depthLayer() {
		return depthAttachment == null ? 0 : depthAttachment.layer;
	}

	/** The formats of all outputs in one number, eight bits each. */
	long colorFormats() {
		if (outputs == 1) return color == null ? 0 : color.format;
		long formats = 0;
		for (int i = 0; i < outputs; i++) {
			GlTexture texture = outputTexture(i);
			if (texture != null && texture.format != VK_FORMAT_UNDEFINED) formats |= (long) (texture.format & 0xFF) << 8 * i;
		}
		return formats;
	}

	boolean complete() {
		if (color == null && depth == null && outputs == 1) return false;
		if (color != null && color.image == null || depth != null && depth.image == null) return false;
		if (depth != null && !depth.isDepth()) return false;
		for (int i = 0; i < outputs; i++) {
			GlTexture texture = outputTexture(i);
			if (texture != null && (texture.image == null || texture.isDepth() || texture.format > 255)) return false;
		}
		return true;
	}

	boolean uses(GlTexture texture) {
		if (texture == color || texture == depth) return true;
		for (int i = 1; i < outputs; i++) {
			if (outputTexture(i) == texture) return true;
		}
		return false;
	}

	int width() {
		if (outputs == 1 && color != null && output(0).level == 0) return color.width;
		return size(true);
	}

	int height() {
		if (outputs == 1 && color != null && output(0).level == 0) return color.height;
		return size(false);
	}

	private int size(boolean width) {
		int size = depthAttachment == null ? Integer.MAX_VALUE : size(depthAttachment, width);
		for (int i = 0; i < outputs; i++) {
			if (output(i) != null) size = Math.min(size, size(output(i), width));
		}
		return size;
	}

	private static int size(Attachment a, boolean width) {
		return Math.max(1, (width ? a.texture.width : a.texture.height) >> a.level);
	}

	void deferClear(boolean color, boolean depth, float[] colorValue, float depthValue) {
		if (color && this.color != null) {
			if (this.color.pendingClear != null && this.color.pendingClear != this) this.color.pendingClear.flushClear();
			clearColor = true;
			System.arraycopy(colorValue, 0, this.colorValue, 0, 4);
			this.color.pendingClear = this;
		}
		if (depth && this.depth != null) {
			if (this.depth.pendingClear != null && this.depth.pendingClear != this) this.depth.pendingClear.flushClear();
			clearDepth = true;
			this.depthValue = depthValue;
			this.depth.pendingClear = this;
		}
		if ((clearColor || clearDepth) && !HELD_BACK.contains(this)) HELD_BACK.add(this);
	}

	/** Records a held-back clear now, because something else needs the image. */
	void flushClear() {
		if (clearColor || clearDepth) {
			RenderPasses.begin(this);
			RenderPasses.end();
		}
	}

	static void flushAllClears() {
		while (!HELD_BACK.isEmpty()) {
			GlFramebuffer framebuffer = HELD_BACK.get(HELD_BACK.size() - 1);
			framebuffer.flushClear();
			framebuffer.dropClear();
		}
	}

	/** Forgets a held-back clear, because it was recorded or its image is gone. */
	void dropClear() {
		if (!clearColor && !clearDepth) return;
		clearColor = clearDepth = false;
		HELD_BACK.remove(this);
		if (color != null && color.pendingClear == this) color.pendingClear = null;
		if (depth != null && depth.pendingClear == this) depth.pendingClear = null;
	}
}
