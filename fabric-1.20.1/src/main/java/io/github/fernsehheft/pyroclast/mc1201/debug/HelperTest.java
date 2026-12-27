package io.github.fernsehheft.pyroclast.mc1201.debug;

import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Frame;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Part;
import java.util.Locale;
import net.minecraft.world.phys.Vec3;

/** Compares the time with and without Helper Cores while the player switches them and stands still. Only for the render thread, except for {@link #text}. */
final class HelperTest {
	/** After switching, the helpers first have to find out whether they help. */
	private static final long SETTLING = 5_000_000_000L;
	private static final double MOVED = 2;

	private static final class Sums {
		double millis;
		int frames;
		double blockMillis;
		int ticks;
		double laterMillis;

		String text() {
			if (millis < 1000) return "no values yet";
			return String.format(Locale.ROOT, "%.0f s, %.1f FPS, blocks %.2f ms per tick", millis / 1000, frames * 1000 / millis,
				(blockMillis + laterMillis) / Math.max(1, ticks));
		}
	}

	private boolean running;
	private Vec3 place;
	private long switched;
	private Sums off = new Sums();
	private Sums on = new Sums();
	private volatile String[] text = {"F3+J switches Helper Cores and compares"};

	/** @return whether they are on now */
	boolean toggle(Vec3 player) {
		boolean now = !Shortcut.HELPER_CORES.isEnabled();
		Shortcut.HELPER_CORES.setEnabled(now);
		if (!running) start(player);
		switched = System.nanoTime();
		describe();
		return now;
	}

	private void start(Vec3 player) {
		running = true;
		place = player;
		off = new Sums();
		on = new Sums();
	}

	void frame(Frame frame, Vec3 player) {
		if (!running) return;
		if (player.distanceToSqr(place) > MOVED * MOVED) {
			running = false;
			String[] old = text;
			// The result stays readable, but is not mixed with another place.
			text = new String[] {"Compared at an earlier place:", old[old.length - 2], old[old.length - 1]};
			return;
		}
		if (frame.end - switched < SETTLING) return;
		Sums sums = Shortcut.HELPER_CORES.isEnabled() ? on : off;
		sums.millis += frame.total;
		sums.frames++;
		sums.blockMillis += frame.parts[Part.BLOCK_TICKS.ordinal()];
		sums.laterMillis += frame.parts[Part.WAITING_BLOCKS.ordinal()];
		if (frame.ticked) sums.ticks++;
		describe();
	}

	private long described;

	private void describe() {
		long now = System.nanoTime();
		if (now - described < 500_000_000L && now != switched) return;
		described = now;
		boolean settling = now - switched < SETTLING;
		text = new String[] {settling ? "Comparing, stand still (starts in a few seconds)" : "Comparing, stand still", "  off: " + off.text(), "  on: " + on.text()};
	}

	String[] text() {
		return text;
	}
}
