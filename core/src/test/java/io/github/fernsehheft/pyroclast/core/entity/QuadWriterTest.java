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

	@Test
	void boxesAreTheSameAsTheirSides() {
		Random random = new Random(3);
		long memory = nmemAllocChecked(48 * QuadWriter.ENTITY_VERTEX), single = memory + 24 * QuadWriter.ENTITY_VERTEX;
		for (int round = 0; round < 500; round++) {
			int count = 1 + random.nextInt(6);
			float[] size = {random.nextFloat(), random.nextFloat(), random.nextInt(4) == 0 ? 0 : random.nextFloat()};
			float[] quads = new float[count * QuadWriter.QUAD], normals = new float[count * 3];
			for (int i = 0; i < count; i++) {
				normals[i * 3 + i % 3] = i < 3 ? 1 : -1;
				for (int corner = 0; corner < 4; corner++) {
					int at = i * QuadWriter.QUAD + corner * 5;
					quads[at + i % 3] = i < 3 ? size[i % 3] : 0;
					quads[at + (i + 1) % 3] = corner == 1 || corner == 2 ? size[(i + 1) % 3] : 0;
					quads[at + (i + 2) % 3] = corner >= 2 ? size[(i + 2) % 3] : 0;
					quads[at + 3] = random.nextFloat();
					quads[at + 4] = random.nextFloat();
				}
			}
			Matrix4f pose = new Matrix4f().translate(random.nextFloat() * 100 - 50, random.nextFloat() * 9, 3)
				.rotateXYZ(random.nextFloat() * 6, random.nextFloat() * 6, random.nextFloat() * 6).scale(random.nextFloat() + 0.1f, -1, 1);
			float width = round % 2 == 0 ? 1 : 0.5f, u = round % 2 == 0 ? 0 : 0.25f;
			Box box = Box.of(quads, normals);
			assertEquals(count, box.quads());
			assertEquals((1 << Math.min(count, 3)) - 1, box.axes());
			box.write(memory, pose, new int[] {10, 11, 12, 13, 14, 15}, u, width, u, width, 0x11223344, 5, 6);
			for (int i = 0; i < count; i++) {
				QuadWriter.entity(single + (long) i * 4 * QuadWriter.ENTITY_VERTEX, pose, quads, i * QuadWriter.QUAD, u, width, u, width, 0x11223344, 5, 6, 10 + i);
			}
			for (long at = 0; at < count * 4L * QuadWriter.ENTITY_VERTEX; at += 4) assertEquals(memGetInt(single + at), memGetInt(memory + at));
		}
		assertEquals(null, Box.of(new float[QuadWriter.QUAD], new float[] {0.6f, 0.8f, 0}));
		nmemFree(memory);
	}

	@Test
	void remaindersAreTheSameAsInJava() {
		Random random = new Random(4);
		float[] special = {0, -0F, 360, -360, 720, 180, -180, 359.99997f, 1e30f, -1e30f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MIN_VALUE};
		for (int i = 0; i < 300_000; i++) {
			float a = i < special.length ? special[i] : (random.nextFloat() - 0.5f) * (float) Math.pow(10, random.nextInt(13));
			if (i % 5 == 4) a = Math.round(a);
			float b = i % 3 == 0 ? 360 : i % 3 == 1 ? 13 : random.nextFloat() * 20 + 0.001f;
			if (i % 7 == 6) a = b * random.nextInt(5000);
			assertEquals(Float.floatToIntBits(a % b), Float.floatToIntBits(Remainder.of(a, b)));
		}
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
