package io.github.fernsehheft.pyroclast.core.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CrowdTest {
	@Test
	void keepsOnlyAFewOfTheSameKindInOneSpot() {
		Crowd crowd = new Crowd();
		for (int i = 0; i < Crowd.LIMIT; i++) assertTrue(crowd.add(-3.2, 64.1, 7.9, 5));
		assertFalse(crowd.add(-3.2, 64.1, 7.9, 5));
		assertTrue(crowd.add(-3.2, 64.1, 7.9, 6), "another kind");
		assertTrue(crowd.add(-2.9, 64.1, 7.9, 5), "another spot");
		assertTrue(crowd.add(-3.2, 64.3, 7.9, 5), "above");
		crowd.clear();
		assertTrue(crowd.add(-3.2, 64.1, 7.9, 5), "a new frame");
	}

	@Test
	void countsTheSameAsAMapWhileItGrows() {
		Crowd crowd = new Crowd();
		Map<List<Integer>, Integer> expected = new HashMap<>();
		Random random = new Random(1);
		for (int i = 0; i < 50_000; i++) {
			double x = random.nextDouble() * 20 - 10, y = random.nextDouble() * 2 - 64, z = random.nextDouble() * 20 - 30_000_000;
			int kind = random.nextInt(3);
			int before = expected.merge(List.of((int) Math.floor(x * 4), (int) Math.floor(y * 4), (int) Math.floor(z * 4), kind), 1, Integer::sum) - 1;
			assertEquals(before < Crowd.LIMIT, crowd.add(x, y, z, kind));
		}
	}
}
