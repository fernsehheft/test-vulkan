package io.github.fernsehheft.pyroclast.mc1201.gl;

/** A framebuffer object. A full clear is held back so it can become the load operation of the next render pass. */
final class GlFramebuffer {
	final int name;
	GlTexture color;
	GlTexture depth;
	boolean clearColor;
	boolean clearDepth;
	final float[] colorValue = new float[4];
	float depthValue = 1;

	GlFramebuffer(int name) {
		this.name = name;
	}

	boolean complete() {
		return (color == null || color.image != null) && (depth == null || depth.image != null) && (color != null || depth != null);
	}

	int width() {
		return color != null ? color.width : depth.width;
	}

	int height() {
		return color != null ? color.height : depth.height;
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
	}

	/** Records a held-back clear now, because something else needs the image. */
	void flushClear() {
		if (clearColor || clearDepth) {
			RenderPasses.begin(this);
			RenderPasses.end();
		}
	}

	/** Forgets a held-back clear, because it was recorded or its image is gone. */
	void dropClear() {
		clearColor = clearDepth = false;
		if (color != null && color.pendingClear == this) color.pendingClear = null;
		if (depth != null && depth.pendingClear == this) depth.pendingClear = null;
	}
}
