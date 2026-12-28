package io.github.fernsehheft.pyroclast.core.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.system.MemoryUtil.*;

import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class QuadWriterTest {
	/** 1.21.11 uses transformPosition, 1.20.1 transforms a vector with four numbers. */
	@Test
	void positionsAreTheSameAsTheGamesToTheLastBit() {
		Random random = new Random(1);
		long memory = nmemAllocChecked(4 * QuadWriter.ENTITY_VERTEX);
		float[] quads = new float[2 * QuadWriter.QUAD];
		for (int round = 0; round < 2000; round++) {
			Matrix4f pose = new Matrix4f().translate(random.nextFloat() * 100 - 50, random.nextFloat() * 9, random.nextFloat() * 100)
				.rotateXYZ(random.nextFloat() * 6, random.nextFloat() * 6, random.nextFloat() * 6).scale(random.nextFloat() + 0.1f, -1, 1);
			for (int i = 0; i < quads.length; i++) quads[i] = random.nextFloat() * 2 - 1;
			QuadWriter.entity(memory, pose, quads, QuadWriter.QUAD, 0.25f, 0.5f, 0, 1, 0x11223344, 5, 6, 7);
			for (int corner = 0; corner < 4; corner++) {
				int at = QuadWriter.QUAD + corner * 5;
				long vertex = memory + corner * QuadWriter.ENTITY_VERTEX;
				Vector3f three = pose.transformPosition(quads[at], quads[at + 1], quads[at + 2], new Vector3f());
				Vector4f four = pose.transform(new Vector4f(quads[at], quads[at + 1], quads[at + 2], 1));
				for (int axis = 0; axis < 3; axis++) {
					assertEquals(three.get(axis), memGetFloat(vertex + 4L * axis));
					assertEquals(four.get(axis), memGetFloat(vertex + 4L * axis));
				}
				assertEquals(0x11223344, memGetInt(vertex + 12));
				assertEquals(0.25f + 0.5f * quads[at + 3], memGetFloat(vertex + 16));
				assertEquals(quads[at + 4], memGetFloat(vertex + 20));
				assertEquals(5, memGetInt(vertex + 24));
				assertEquals(6, memGetInt(vertex + 28));
				assertEquals(7, memGetInt(vertex + 32));
			}
		}
		nmemFree(memory);
	}

	/** The game transforms vectors, and multiplies the colors in this order. */
	@Test
	void modelQuadsAreTheSameAsTheGamesToTheLastBit() {
		Random random = new Random(2);
		long memory = nmemAllocChecked(4 * QuadWriter.ENTITY_VERTEX);
		for (int round = 0; round < 2000; round++) {
			boolean overlays = round % 2 == 0;
			boolean ownColors = round % 4 < 2;
			Matrix4f pose = new Matrix4f().translate(random.nextFloat() * 100 - 50, random.nextFloat() * 9, random.nextFloat() * 100)
				.rotateXYZ(random.nextFloat() * 6, random.nextFloat() * 6, random.nextFloat() * 6);
			Matrix3f normals = new Matrix3f(pose);
			int[] corners = new int[32];
			float[] brightness = new float[4];
			int[] lights = new int[4];
			for (int i = 0; i < 4; i++) {
				for (int j = 0; j < 8; j++) corners[i * 8 + j] = j == 3 ? random.nextInt() : Float.floatToRawIntBits(random.nextFloat());
				brightness[i] = random.nextFloat();
				lights[i] = random.nextInt(16) << 4 | random.nextInt(16) << 20;
			}
			float red = random.nextFloat(), green = random.nextFloat(), blue = random.nextFloat();
			QuadWriter.block(memory, overlays, pose, normals, corners, 0, -1, 0, brightness, red, green, blue, lights, 0x000a0003, 1 << 12, ownColors);
			Vector3f normal = normals.transform(new Vector3f(0, -1, 0));
			for (int i = 0; i < 4; i++) {
				long vertex = memory + (long) i * (overlays ? QuadWriter.ENTITY_VERTEX : 32);
				Vector4f position = pose.transform(new Vector4f(Float.intBitsToFloat(corners[i * 8]), Float.intBitsToFloat(corners[i * 8 + 1]), Float.intBitsToFloat(corners[i * 8 + 2]), 1));
				for (int axis = 0; axis < 3; axis++) {
					assertEquals(position.get(axis), memGetFloat(vertex + 4L * axis));
					float tint = axis == 0 ? red : axis == 1 ? green : blue;
					float color = ownColors ? (corners[i * 8 + 3] >> 8 * axis & 255) / 255f * brightness[i] * tint : brightness[i] * tint;
					assertEquals((byte) (int) (color * 255), memGetByte(vertex + 12 + axis));
				}
				assertEquals((byte) 255, memGetByte(vertex + 15));
				assertEquals(corners[i * 8 + 4], memGetInt(vertex + 16));
				assertEquals(corners[i * 8 + 5], memGetInt(vertex + 20));
				if (overlays) assertEquals(0x000a0003, memGetInt(vertex + 24));
				long rest = vertex + (overlays ? 28 : 24);
				assertEquals(lights[i] | 1 << 12, memGetInt(rest));
				assertEquals(QuadWriter.packNormal(normal.x, normal.y, normal.z), memGetInt(rest + 4));
			}
		}
		nmemFree(memory);
	}

	/** 1.21.11 starts at the right, 1.20.1 at the left; the rotation around one axis is not normalized. */
	@Test
	void particlesHaveTheCornersOfTheGame() {
		long memory = nmemAllocChecked(4 * QuadWriter.PARTICLE_VERTEX);
		float[][] corners = {{1, -1, 0.75f, 1}, {1, 1, 0.75f, 0.5f}, {-1, 1, 0.25f, 0.5f}, {-1, -1, 0.25f, 1}};
		Quaternionf turned = new Quaternionf().rotationXYZ(0.3f, 2, 1);
		for (Quaternionf rotation : new Quaternionf[] {turned, new Quaternionf(0, turned.y, 0, turned.w)}) {
			for (int side = -1; side <= 1; side += 2) {
				QuadWriter.particle(memory, 3, -2, 5, rotation, 0.2f * side, 0.2f, 0.25f, 0.75f, 0.5f, 1, 0x11223344, 9);
				for (int i = 0; i < 4; i++) {
					long vertex = memory + i * QuadWriter.PARTICLE_VERTEX;
					Vector3f expected = new Vector3f(corners[i][0] * side, corners[i][1], 0).rotate(rotation).mul(0.2f).add(3, -2, 5);
					for (int axis = 0; axis < 3; axis++) assertEquals(expected.get(axis), memGetFloat(vertex + 4L * axis), 1e-6f);
					assertEquals(corners[i][2], memGetFloat(vertex + 12));
					assertEquals(corners[i][3], memGetFloat(vertex + 16));
					assertEquals(0x11223344, memGetInt(vertex + 20));
					assertEquals(9, memGetInt(vertex + 24));
				}
			}
		}
		nmemFree(memory);
	}

	@Test
	void normalsArePackedLikeInTheGame() {
		assertEquals(0x7f | 0x81 << 8, QuadWriter.packNormal(1.5f, -2, 0));
		assertEquals((byte) (-0.5f * 127) & 0xff, QuadWriter.packNormal(-0.5f, 0, 0));
	}

	@Test
	void switchesAreKept(@TempDir Path folder) throws Exception {
		Files.writeString(folder.resolve("pyroclast.properties"), "skipHiddenSides=true\nfastModels=false\n");
		EngineOptions.load(folder);
		assertEquals(false, Shortcut.FAST_MODELS.isEnabled());
		assertEquals(true, Shortcut.FAST_PARTICLES.isEnabled());
		Shortcut.FAST_PARTICLES.setEnabled(false);
		EngineOptions.save();
		Shortcut.FAST_PARTICLES.setEnabled(true);
		EngineOptions.load(folder);
		assertEquals(false, Shortcut.FAST_PARTICLES.isEnabled());
		for (Shortcut shortcut : Shortcut.values()) shortcut.setEnabled(true);
	}
}
