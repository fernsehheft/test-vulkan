package io.github.fernsehheft.pyroclast.mc1201.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

class ViewTestTest {
	private final Matrix4f projection = new Matrix4f().setPerspective(1.2F, 1.7F, 0.05F, 500);

	private boolean beam(float x, float y, float z, float height) {
		return ViewTest.isVisible(projection, new Matrix4f(), new Matrix4f().translation(x, y, z), 0, 0, 0, 1, height, 1);
	}

	@Test
	void seesOnlyWhatIsInFront() {
		assertTrue(beam(0, -5, -50, 1024));
		assertEquals(false, beam(0, -5, 50, 1024));
		assertEquals(false, beam(-200, -5, -50, 1024));
		assertEquals(false, beam(0, 100, -50, 1024));
		// Standing in the beam, with corners before and behind the eye.
		assertTrue(beam(-0.5F, -5, -0.5F, 1024));
	}

	@Test
	void neverHidesAVisiblePoint() {
		Random random = new Random(1);
		for (int i = 0; i < 20000; i++) {
			Matrix4f pose = new Matrix4f().rotateX(random.nextFloat() * 6).rotateY(random.nextFloat() * 6)
				.translate(random.nextFloat() * 100 - 50, random.nextFloat() * 100 - 50, random.nextFloat() * 100 - 50);
			float height = random.nextFloat() * 60;
			Vector4f point = new Vector4f(random.nextFloat(), random.nextFloat() * height, random.nextFloat(), 1);
			new Matrix4f(projection).mul(pose).transform(point);
			boolean seen = Math.abs(point.x) <= point.w && Math.abs(point.y) <= point.w && Math.abs(point.z) <= point.w;
			if (seen) assertTrue(ViewTest.isVisible(projection, new Matrix4f(), pose, 0, 0, 0, 1, height, 1));
		}
	}
}
