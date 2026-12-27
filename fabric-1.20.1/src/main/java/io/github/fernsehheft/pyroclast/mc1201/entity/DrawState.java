package io.github.fernsehheft.pyroclast.mc1201.entity;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.fernsehheft.pyroclast.core.gl.VkGl;
import io.github.fernsehheft.pyroclast.mc1201.mixin.RenderSystemAccessor;
import java.util.Arrays;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** What a draw depends on, besides its render type. */
final class DrawState {
	private final Matrix4f modelView = new Matrix4f();
	private final Matrix4f projection = new Matrix4f();
	private final float[] color = new float[4];
	private final float[] fogColor = new float[4];
	private final Vector3f[] lights = {new Vector3f(), new Vector3f()};
	private float fogStart;
	private float fogEnd;
	private FogShape fogShape;
	private Object target;
	private int flags;

	void remember() {
		modelView.set(RenderSystem.getModelViewMatrix());
		projection.set(RenderSystem.getProjectionMatrix());
		System.arraycopy(RenderSystem.getShaderColor(), 0, color, 0, 4);
		System.arraycopy(RenderSystem.getShaderFogColor(), 0, fogColor, 0, 4);
		Vector3f[] now = RenderSystemAccessor.pyroclast$lights();
		for (int i = 0; i < 2; i++) if (now[i] != null) lights[i].set(now[i]);
		fogStart = RenderSystem.getShaderFogStart();
		fogEnd = RenderSystem.getShaderFogEnd();
		fogShape = RenderSystem.getShaderFogShape();
		target = VkGl.drawTarget();
		flags = VkGl.drawFlags();
	}

	/** Whether a draw would look the same now. */
	boolean isCurrent() {
		if (flags != VkGl.drawFlags() || VkGl.isClipped() || target != VkGl.drawTarget()) return false;
		if (fogStart != RenderSystem.getShaderFogStart() || fogEnd != RenderSystem.getShaderFogEnd() || fogShape != RenderSystem.getShaderFogShape()) return false;
		Vector3f[] now = RenderSystemAccessor.pyroclast$lights();
		for (int i = 0; i < 2; i++) if (!lights[i].equals(now[i])) return false;
		return Arrays.equals(color, RenderSystem.getShaderColor()) && Arrays.equals(fogColor, RenderSystem.getShaderFogColor())
			&& modelView.equals(RenderSystem.getModelViewMatrix()) && projection.equals(RenderSystem.getProjectionMatrix());
	}
}
