package io.github.fernsehheft.pyroclast.core.entity;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DataFetcherTest {
	private static class Base {
		private final Object[] parts = {new Part(), null, new Part()};
	}

	private static final class Block extends Base {
		private final List<Part> more = new ArrayList<>(List.of(new Part()));
		private final int number = 3;
		private Block neighbour;
	}

	private static final class Part {
		final int[] numbers = new int[4];
	}

	@Test
	void readsWhatAnObjectRefersTo() {
		Block block = new Block();
		block.neighbour = block;
		Object[] queue = new Object[48];
		DataFetcher.read(block, queue);
		List<Object> read = new ArrayList<>();
		for (Object o : queue) if (o != null) read.add(o);
		assertTrue(read.contains(((Base) block).parts[2]));
		assertTrue(read.contains(block.more.get(0)));
		assertTrue(read.contains(block.more.get(0).numbers));
		// A circle must end with the budget.
		DataFetcher.read(block, new Object[3]);
	}

	@Test
	void survivesChangesOfTheList() {
		Shortcut.HELPER_CORES.setEnabled(true);
		DataFetcher fetcher = new DataFetcher("test");
		List<Block> blocks = new ArrayList<>();
		for (int i = 0; i < 5000; i++) blocks.add(new Block());
		long sum = 0;
		for (int run = 0; run < 100; run++) {
			fetcher.start(blocks, 0, blocks.size(), b -> b);
			for (int i = 0; i < blocks.size(); i++) {
				DataFetcher.at(i);
				if (i % 500 == 7) blocks.remove(i);
				sum += blocks.get(Math.min(i, blocks.size() - 1)).number;
			}
			fetcher.stop();
		}
		Shortcut.HELPER_CORES.setEnabled(false);
		assertTrue(sum > 0);
	}

	@Test
	void helpsOnlyWhereItIsFaster() {
		for (boolean better : new boolean[] {true, false}) {
			DataFetcher.Trial trial = new DataFetcher.Trial();
			String result = null;
			for (int i = 0; i < 100 && result == null; i++) {
				boolean with = trial.next();
				result = trial.took(with, with == better ? 100 : 200);
			}
			assertNotNull(result);
			assertEquals(better, result.startsWith("on"));
			assertEquals(better, trial.next());
		}
	}
}
