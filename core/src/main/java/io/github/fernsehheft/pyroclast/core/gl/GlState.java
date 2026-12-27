package io.github.fernsehheft.pyroclast.core.gl;

import java.util.Arrays;

/** The settings of OpenGL that decide how a draw or a clear comes out, apart from what is bound. */
public final class GlState {
	private static GlState last;

	public final boolean blend = VkGl.blend;
	public final int srcRgb = VkGl.srcRgb;
	public final int dstRgb = VkGl.dstRgb;
	public final int srcAlpha = VkGl.srcAlpha;
	public final int dstAlpha = VkGl.dstAlpha;
	public final boolean depthTest = VkGl.depthTest;
	public final boolean depthMask = VkGl.depthMask;
	public final int depthFunction = VkGl.depthFunction;
	public final boolean cull = VkGl.cull;
	public final boolean scissorTest = VkGl.scissorTest;
	/** Red, green, blue and alpha, from the lowest bit. */
	public final int colorMask = VkGl.colorMask;
	private final int blendEquation = VkGl.blendEquation;
	private final int blendEquationAlpha = VkGl.blendEquationAlpha;
	private final boolean logicOpEnabled = VkGl.logicOpEnabled;
	private final int logicOp = VkGl.logicOp;
	private final boolean wireframe = VkGl.wireframe;
	private final int cullFace = VkGl.cullFace;
	private final int frontFace = VkGl.frontFace;
	private final boolean rasterizerDiscard = VkGl.rasterizerDiscard;
	private final boolean stencilTest = VkGl.stencilTest;
	private final int clearStencil = VkGl.clearStencil;
	private final boolean polygonOffset = VkGl.polygonOffset;
	private final float offsetFactor = VkGl.offsetFactor;
	private final float offsetUnits = VkGl.offsetUnits;
	private final float clearDepth = VkGl.clearDepth;
	private final int[] scissor = VkGl.scissor.clone();
	private final int[] viewport = VkGl.viewport.clone();
	private final int[] stencil = VkGl.stencil.clone();
	private final float[] clearColor = VkGl.clearColor.clone();
	private final float[] blendColor = VkGl.blendColor.clone();

	private GlState() {}

	/** The same object as before while nothing changes. */
	public static GlState current() {
		if (last == null || !last.isCurrent()) last = new GlState();
		return last;
	}

	/** x, y, width and height of the scissor rectangle. */
	public int scissor(int index) {
		return scissor[index];
	}

	private boolean isCurrent() {
		return blend == VkGl.blend && srcRgb == VkGl.srcRgb && dstRgb == VkGl.dstRgb && srcAlpha == VkGl.srcAlpha && dstAlpha == VkGl.dstAlpha
			&& depthTest == VkGl.depthTest && depthMask == VkGl.depthMask && depthFunction == VkGl.depthFunction && cull == VkGl.cull
			&& scissorTest == VkGl.scissorTest && colorMask == VkGl.colorMask && blendEquation == VkGl.blendEquation
			&& blendEquationAlpha == VkGl.blendEquationAlpha && logicOpEnabled == VkGl.logicOpEnabled && logicOp == VkGl.logicOp
			&& wireframe == VkGl.wireframe && cullFace == VkGl.cullFace && frontFace == VkGl.frontFace
			&& rasterizerDiscard == VkGl.rasterizerDiscard && stencilTest == VkGl.stencilTest && clearStencil == VkGl.clearStencil
			&& polygonOffset == VkGl.polygonOffset && offsetFactor == VkGl.offsetFactor && offsetUnits == VkGl.offsetUnits
			&& clearDepth == VkGl.clearDepth && Arrays.equals(scissor, VkGl.scissor) && Arrays.equals(viewport, VkGl.viewport)
			&& Arrays.equals(stencil, VkGl.stencil) && Arrays.equals(clearColor, VkGl.clearColor) && Arrays.equals(blendColor, VkGl.blendColor);
	}

	void apply() {
		if (last == this && isCurrent()) return;
		VkGl.blend = blend;
		VkGl.srcRgb = srcRgb;
		VkGl.dstRgb = dstRgb;
		VkGl.srcAlpha = srcAlpha;
		VkGl.dstAlpha = dstAlpha;
		VkGl.depthTest = depthTest;
		VkGl.depthMask = depthMask;
		VkGl.depthFunction = depthFunction;
		VkGl.cull = cull;
		VkGl.scissorTest = scissorTest;
		VkGl.colorMask = colorMask;
		VkGl.blendEquation = blendEquation;
		VkGl.blendEquationAlpha = blendEquationAlpha;
		VkGl.logicOpEnabled = logicOpEnabled;
		VkGl.logicOp = logicOp;
		VkGl.wireframe = wireframe;
		VkGl.cullFace = cullFace;
		VkGl.frontFace = frontFace;
		VkGl.rasterizerDiscard = rasterizerDiscard;
		VkGl.stencilTest = stencilTest;
		VkGl.clearStencil = clearStencil;
		VkGl.polygonOffset = polygonOffset;
		VkGl.offsetFactor = offsetFactor;
		VkGl.offsetUnits = offsetUnits;
		VkGl.clearDepth = clearDepth;
		System.arraycopy(scissor, 0, VkGl.scissor, 0, scissor.length);
		System.arraycopy(viewport, 0, VkGl.viewport, 0, viewport.length);
		System.arraycopy(stencil, 0, VkGl.stencil, 0, stencil.length);
		System.arraycopy(clearColor, 0, VkGl.clearColor, 0, clearColor.length);
		System.arraycopy(blendColor, 0, VkGl.blendColor, 0, blendColor.length);
		last = this;
	}

	/** Whether a draw comes out the same. The values for clearing may differ. */
	boolean drawsLike(GlState s) {
		return this == s || blend == s.blend && srcRgb == s.srcRgb && dstRgb == s.dstRgb && srcAlpha == s.srcAlpha && dstAlpha == s.dstAlpha
			&& depthTest == s.depthTest && depthMask == s.depthMask && depthFunction == s.depthFunction && cull == s.cull && scissorTest == s.scissorTest
			&& colorMask == s.colorMask && blendEquation == s.blendEquation && blendEquationAlpha == s.blendEquationAlpha
			&& logicOpEnabled == s.logicOpEnabled && logicOp == s.logicOp && wireframe == s.wireframe && cullFace == s.cullFace && frontFace == s.frontFace
			&& rasterizerDiscard == s.rasterizerDiscard && stencilTest == s.stencilTest && polygonOffset == s.polygonOffset
			&& offsetFactor == s.offsetFactor && offsetUnits == s.offsetUnits && Arrays.equals(scissor, s.scissor)
			&& Arrays.equals(viewport, s.viewport) && Arrays.equals(stencil, s.stencil) && Arrays.equals(blendColor, s.blendColor);
	}

	@Override
	public boolean equals(Object o) {
		return this == o || o instanceof GlState s && drawsLike(s) && clearStencil == s.clearStencil && clearDepth == s.clearDepth
			&& Arrays.equals(clearColor, s.clearColor);
	}

	@Override
	public int hashCode() {
		return Arrays.hashCode(scissor) * 31 + (blend ? srcRgb * 31 + dstRgb : 0);
	}
}
