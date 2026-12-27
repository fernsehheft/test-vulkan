package io.github.fernsehheft.pyroclast.mc1201.entity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

/**
 * Finds out which of the blocks that work all the time have to be visited in a tick, without touching the others.
 *
 * <p>The game asks each of them in every tick whether it is removed and where it is. With many thousands, fetching that
 * from memory takes about as long as the work itself, also for those that only wait. So their places and kinds are kept
 * in arrays here, in the order of the game's list. A block that was removed while it waits leaves the list a bit later.
 */
final class BlockIndex {
	/** Every block is visited after this many ticks at the latest. A power of two. */
	private static final int REFRESH = 64;

	private List<TickingBlockEntity> list;
	private int size;
	private int[] x = new int[256];
	private int[] y = new int[256];
	private int[] z = new int[256];
	/** Null for blocks that are visited in every tick, because nothing is known about them. */
	private DistantMachines.Kind[] kinds = new DistantMachines.Kind[256];

	/** The blocks to visit in this tick, and where they are in the list. */
	final List<TickingBlockEntity> visited = new ArrayList<>();
	private int[] places = new int[256];
	private boolean[] removed = new boolean[256];
	private boolean anyRemoved;
	private int waiting;

	/**
	 * Goes through all blocks and decides.
	 *
	 * @param later gets the blocks whose turn it is, but not right now
	 */
	void update(List<TickingBlockEntity> blocks, int tick, Consumer<TickingBlockEntity> later) {
		if (blocks != list || blocks.size() < size) {
			// Another world, or another mod has taken some out.
			clear();
			list = blocks;
		}
		int count = blocks.size();
		if (count > x.length) grow(Math.max(count, x.length * 2));
		// New ones are at the end.
		size = count;
		visited.clear();
		waiting = 0;
		for (int i = 0; i < count; i++) {
			DistantMachines.Kind kind = kinds[i];
			if (kind == null || (i + tick & REFRESH - 1) == 0) {
				visit(i, true);
				continue;
			}
			int interval = DistantMachines.interval(kind, x[i], y[i], z[i]);
			if (interval <= 1) {
				visit(i, false);
				continue;
			}
			waiting++;
			if (DistantMachines.isTurn(x[i], y[i], z[i], tick, interval)) later.accept(blocks.get(i));
		}
	}

	private void visit(int i, boolean learn) {
		TickingBlockEntity block = list.get(i);
		if (learn && block instanceof BlockWork work) {
			BlockPos pos = work.pyroclast$pos();
			kinds[i] = pos == null ? null : work.pyroclast$kind();
			if (pos != null) {
				x[i] = pos.getX();
				y[i] = pos.getY();
				z[i] = pos.getZ();
			}
		}
		int n = visited.size();
		if (n == places.length) places = Arrays.copyOf(places, n * 2);
		places[n] = i;
		visited.add(block);
	}

	/** How many blocks were not visited. */
	int waiting() {
		return waiting;
	}

	/** The blocks to visit, for the game's loop. Those that it removes leave the list in {@link #finish}. */
	Iterator<TickingBlockEntity> iterator() {
		return new Iterator<>() {
			private int next;

			@Override
			public boolean hasNext() {
				return next < visited.size();
			}

			@Override
			public TickingBlockEntity next() {
				if (next >= visited.size()) throw new NoSuchElementException();
				DistantMachines.at(next);
				return visited.get(next++);
			}

			@Override
			public void remove() {
				if (next == 0) throw new IllegalStateException();
				removed[places[next - 1]] = anyRemoved = true;
			}
		};
	}

	/** Takes the removed blocks out of the game's list. Called after its loop. */
	void finish() {
		visited.clear();
		if (!anyRemoved) return;
		anyRemoved = false;
		if (list.size() < size) {
			// Someone else has changed the list, so the places are wrong. The next visit finds the removed blocks again.
			clear();
			return;
		}
		int to = 0;
		for (int i = 0; i < size; i++) {
			if (removed[i]) {
				removed[i] = false;
				continue;
			}
			if (to != i) {
				list.set(to, list.get(i));
				x[to] = x[i];
				y[to] = y[i];
				z[to] = z[i];
				kinds[to] = kinds[i];
			}
			to++;
		}
		list.subList(to, size).clear();
		Arrays.fill(kinds, to, size, null);
		size = to;
	}

	void clear() {
		visited.clear();
		Arrays.fill(kinds, null);
		Arrays.fill(removed, false);
		anyRemoved = false;
		list = null;
		size = 0;
	}

	private void grow(int length) {
		x = Arrays.copyOf(x, length);
		y = Arrays.copyOf(y, length);
		z = Arrays.copyOf(z, length);
		kinds = Arrays.copyOf(kinds, length);
		removed = Arrays.copyOf(removed, length);
	}
}
