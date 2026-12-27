package io.github.fernsehheft.pyroclast.mc1201.entity;

import io.github.fernsehheft.pyroclast.core.entity.DataFetcher;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Part;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.RandomAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * Lets blocks that work all the time wait while the player cannot notice it. Two things make them cheaper:
 *
 * <p>Most of the time is spent on fetching their data from memory. So several steps at once are much cheaper than one
 * step in each of several ticks. A block does as many steps as before.
 *
 * <p>The game does the work of all blocks at once, and no frame can be drawn meanwhile. Those that can wait are spread
 * over the frames until the next tick instead.
 *
 * <p>This does not depend on the mod a block comes from. A block may wait only if watching its kind has shown that it
 * neither moves anything nor changes other blocks.
 */
public final class DistantMachines {
	/** Off in tests, to compare. */
	public static volatile boolean enabled = true;
	/** How many steps are done at once: far away but in view, out of view, and both. All have to be powers of two. */
	private static final int IN_VIEW = 2;
	private static final int OUT_OF_VIEW = 4;
	private static final int OUT_OF_VIEW_AND_FAR = 8;
	/** Particles and most sounds do not reach further than this, and the player does not touch anything there. */
	private static final double NEAR = 32;
	/** Most of what blocks show themselves is drawn up to 64 blocks away. */
	private static final double FAR = 80;
	/** Parts of a machine may stick out of its block. */
	private static final double MARGIN = 6;
	/** How many steps are watched before a kind of block may wait. */
	private static final int TRIALS = 40;

	/** What is known about one class of block entities. */
	public static final class Kind {
		private int trials;
		private boolean restless;

		private boolean canWait() {
			return trials >= TRIALS && !restless;
		}
	}

	private static final ClassValue<Kind> KINDS = new ClassValue<>() {
		@Override
		protected Kind computeValue(Class<?> type) {
			return new Kind();
		}
	};

	private static double x, y, z;
	private static float lookX, lookY, lookZ;
	/** The cosine of the angle between the middle and a corner of the picture, squared. */
	private static double cone;

	/** How often something was moved or changed. It may overflow. */
	private static int effects;

	private static final List<TickingBlockEntity> waiting = new ArrayList<>();
	private static Level waitingIn;
	private static int done;
	private static boolean working;
	/** How long ago the tick was that is being caught up on. */
	private static long lateness;

	private static final DataFetcher TICK = new DataFetcher("blocks in a tick");
	private static final DataFetcher LATER = new DataFetcher("blocks that waited");
	private static final BlockIndex INDEX = new BlockIndex();
	private static boolean indexed;
	private static int tick;
	private static int close;
	private static int tied;
	private static int late;
	private static volatile Counts counts = new Counts(0, 0, 0, 0);

	/**
	 * The blocks of the last tick.
	 *
	 * @param close   too close to wait
	 * @param tied    of a kind that moves or changes something, so it may not wait
	 * @param waiting do several steps at once later
	 */
	public record Counts(int all, int close, int tied, int waiting) {}
	/** The game time of the current tick. */
	private static long now;

	static {
		// Of the game itself, only what belongs to a single block is worth following.
		DataFetcher.setShared(type -> BlockEntity.class.isAssignableFrom(type) || type.getName().startsWith("net.minecraft.") && type != ItemStack.class);
	}

	private DistantMachines() {}

	/** Called before all blocks work, and {@link #endTick} after it. */
	public static void beginTick(Level level) {
		now = level.getGameTime();
		tick++;
		prepare();
		if (waitingIn != level) {
			waiting.clear();
			done = 0;
			waitingIn = level;
		}
		close = tied = late = 0;
	}

	/** The blocks that work in this tick, or null if the game has to ask all of them. */
	public static Iterator<TickingBlockEntity> working(List<TickingBlockEntity> blocks) {
		if (!enabled || !Shortcut.FAST_MACHINES.isEnabled() || !(blocks instanceof RandomAccess)) {
			INDEX.clear();
			return null;
		}
		INDEX.update(blocks, tick, waiting::add);
		late = INDEX.waiting();
		indexed = true;
		TICK.start(INDEX.visited, 0, INDEX.visited.size(), block -> block instanceof BlockWork work ? work.pyroclast$blockEntity() : null);
		return INDEX.iterator();
	}

	/** Tells the other cores which of the blocks is next. */
	static void at(int index) {
		DataFetcher.at(index);
	}

	public static void endTick(int all) {
		if (indexed) {
			TICK.stop();
			INDEX.finish();
			indexed = false;
		}
		counts = new Counts(all, close, tied, late);
	}

	/** Counts the ticks of the world that is shown. Unlike its time, it never jumps. */
	public static int tick() {
		return tick;
	}

	/** How many steps a block has to do that has done all until {@code doneUntil}. */
	public static int steps(int doneUntil) {
		return Math.max(1, Math.min(tick - doneUntil, OUT_OF_VIEW_AND_FAR));
	}

	/** How much the time has changed since the current tick began. */
	public static long sinceTick(Level level) {
		return level.getGameTime() - now;
	}

	public static Counts counts() {
		return counts;
	}

	/** What the other cores do for the blocks in a tick and for those that waited. */
	public static String[] helperStatus() {
		return new String[] {TICK.status(), LATER.status()};
	}

	/** Called for every block that was visited in a tick with its {@link #interval}, to count them. */
	public static void decided(Kind kind, int interval) {
		if (interval == 0) close++;
		else if (interval > 1) late++;
		else if (!kind.canWait()) tied++;
	}

	public static Kind kind(Object blockEntity) {
		return KINDS.get(blockEntity.getClass());
	}

	/** Called on the client when an entity gets another speed or place, or a block is changed. */
	public static void hasEffect() {
		effects++;
	}

	public static int effects() {
		return effects;
	}

	/** @param before {@link #effects} before the step */
	public static void watched(Kind kind, int before) {
		if (effects != before) kind.restless = true;
		else if (kind.trials < TRIALS) kind.trials++;
	}

	/** Every how many ticks a block has to work. It is 0 for those so close that watching them says nothing about others. */
	public static int interval(Kind kind, int blockX, int blockY, int blockZ) {
		if (!enabled || !Shortcut.FAST_MACHINES.isEnabled()) return 0;
		double dx = blockX + 0.5 - x;
		double dy = blockY + 0.5 - y;
		double dz = blockZ + 0.5 - z;
		double distance = dx * dx + dy * dy + dz * dz;
		if (distance < NEAR * NEAR) return 0;
		if (!kind.canWait()) return 1;
		boolean far = distance > FAR * FAR;
		double ahead = dx * lookX + dy * lookY + dz * lookZ + MARGIN;
		if (ahead > 0 && ahead * ahead > cone * distance) return far ? IN_VIEW : 1;
		return far ? OUT_OF_VIEW_AND_FAR : OUT_OF_VIEW;
	}

	/** Spreads the blocks over the ticks, so that not all of them work in the same one. */
	public static boolean isTurn(int blockX, int blockY, int blockZ, int tick, int interval) {
		return (tick + blockX + 3 * blockY + 2 * blockZ & interval - 1) == 0;
	}

	private static void prepare() {
		Minecraft mc = Minecraft.getInstance();
		Camera camera = mc.gameRenderer.getMainCamera();
		Vec3 position = camera.getPosition();
		x = position.x;
		y = position.y;
		z = position.z;
		Vector3f look = camera.getLookVector();
		lookX = look.x();
		lookY = look.y();
		lookZ = look.z();
		// Sprinting and flying widen the view by up to about a third.
		double up = Math.tan(Math.toRadians(Math.min(mc.options.fov().get() * 1.35, 150) / 2));
		double side = up * mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
		cone = 1 / (1 + up * up + side * side);
	}

	/** Lets a block work in one of the next frames. */
	public static void later(TickingBlockEntity block) {
		waiting.add(block);
	}

	/** Makes the client's level show the time a step belongs to, because many blocks do something at certain times only. */
	public static void setLateness(long ticks) {
		lateness = ticks;
	}

	/** The time for whoever asks on the client. Other threads must not see that a block catches up. */
	public static long timeSeen(long time) {
		return lateness != 0 && Minecraft.getInstance().isSameThread() ? time - lateness : time;
	}

	/** Whether a block is working because it was its turn in {@link #work}. */
	public static boolean isWorking() {
		return working;
	}

	/** @param part how much of the time until the next tick is over; all that waits is done when it is 1 */
	public static void work(Level level, float part) {
		if (level == null && waitingIn != null) {
			// Nothing of a world that was left may stay in memory.
			INDEX.clear();
			waiting.clear();
			done = 0;
			waitingIn = null;
		}
		if (waiting.isEmpty()) return;
		if (level == waitingIn) {
			// A bit ahead of time, because the next tick may come before the next frame.
			int until = part >= 1 ? waiting.size() : Math.min(waiting.size(), (int) (waiting.size() * (part * 1.2F + 0.1F)));
			working = true;
			FrameParts.push(Part.WAITING_BLOCKS);
			LATER.start(waiting, done, until, block -> block instanceof BlockWork work ? work.pyroclast$blockEntity() : null);
			try {
				while (done < until) {
					DataFetcher.at(done);
					waiting.get(done++).tick();
				}
			} finally {
				LATER.stop();
				FrameParts.pop();
				working = false;
			}
			if (done < waiting.size()) return;
		}
		waiting.clear();
		done = 0;
	}
}
