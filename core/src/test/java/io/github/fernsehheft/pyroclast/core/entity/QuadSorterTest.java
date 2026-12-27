package io.github.fernsehheft.pyroclast.core.entity;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.system.MemoryUtil.*;

import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class QuadSorterTest {
	@Test
	void sortsLikeTheGame() {
		Random random = new Random(5);
		float[] special = {0F, -0F, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MIN_VALUE, 1, -1};
		for (int run = 0; run < 300; run++) {
			float[] distances = new float[random.nextInt(400)];
			for (int i = 0; i < distances.length; i++) {
				// Many quads have the same distance.
				distances[i] = random.nextInt(4) == 0 ? special[random.nextInt(special.length)] : random.nextInt(60) - 20 + (random.nextBoolean() ? random.nextFloat() : 0);
			}
			int[] expected = IntStream.range(0, distances.length).boxed().sorted((a, b) -> Float.compare(distances[b], distances[a])).mapToInt(i -> i).toArray();
			assertArrayEquals(expected, QuadSorter.order(distances));
		}
	}

	@Test
	void writesTwoTrianglesPerQuad() {
		int[] order = {2, 0, 16000};
		int[] corners = {0, 1, 2, 2, 3, 0};
		long memory = nmemAllocChecked(24 * order.length);
		try {
			for (boolean ints : new boolean[] {true, false}) {
				QuadSorter.writeIndices(order, memory, ints);
				for (int i = 0; i < 6 * order.length; i++) {
					assertEquals(order[i / 6] * 4 + corners[i % 6], ints ? memGetInt(memory + 4L * i) : memGetShort(memory + 2L * i) & 0xFFFF);
				}
			}
		} finally {
			nmemFree(memory);
		}
	}
}
