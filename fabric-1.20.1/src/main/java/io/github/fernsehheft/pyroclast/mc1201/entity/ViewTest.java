package io.github.fernsehheft.pyroclast.mc1201.entity;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Tells if a box can be seen, from the matrices it would be drawn with. */
public final class ViewTest {
	private static final Matrix4f matrix = new Matrix4f();

	private ViewTest() {}

	/** Only for the render thread. It may say yes for a box just outside the picture, but never no for one that is visible. */
	public static boolean isVisible(Matrix4fc projection, Matrix4fc modelView, Matrix4fc pose, float x0, float y0, float z0, float x1, float y1, float z1) {
		Matrix4f m = projection.mul(modelView, matrix).mul(pose);
		int outside = 31;
		for (int corner = 0; corner < 8 && outside != 0; corner++) {
			float x = (corner & 1) == 0 ? x0 : x1;
			float y = (corner & 2) == 0 ? y0 : y1;
			float z = (corner & 4) == 0 ? z0 : z1;
			float w = m.m03() * x + m.m13() * y + m.m23() * z + m.m33();
			float cx = m.m00() * x + m.m10() * y + m.m20() * z + m.m30();
			float cy = m.m01() * x + m.m11() * y + m.m21() * z + m.m31();
			float cz = m.m02() * x + m.m12() * y + m.m22() * z + m.m32();
			// All corners have to be on the wrong side of the same edge.
			outside &= (cx < -w ? 1 : 0) | (cx > w ? 2 : 0) | (cy < -w ? 4 : 0) | (cy > w ? 8 : 0) | (cz < -w ? 16 : 0);
		}
		return outside == 0;
	}
}
