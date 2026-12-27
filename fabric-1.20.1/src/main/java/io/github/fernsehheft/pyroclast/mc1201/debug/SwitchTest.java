package io.github.fernsehheft.pyroclast.mc1201.debug;

import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Frame;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Part;
import io.github.fernsehheft.pyroclast.mc1201.entity.DistantMachines;
import java.util.Locale;
import net.minecraft.world.phys.Vec3;

/** Compares the time with and without one of the {@link Switch switches} while the player uses it and stands still. Only for the render thread, except for {@link #text}. */
final class SwitchTest {
	enum Switch {
		HELPER_CORES("Helper Cores", "F3+J") {
			@Override
			boolean isOn() {
				return Shortcut.HELPER_CORES.isEnabled();
			}

			@Override
			void set(boolean on) {
				Shortcut.HELPER_CORES.setEnabled(on);
			}
		},
		/** Not in the settings and not saved. */
		WAITING_BLOCKS("Waiting blocks", "F3+U") {
			@Override
			boolean isOn() {
				return DistantMachines.enabled;
			}

			@Override
			void set(boolean on) {
				DistantMachines.enabled = on;
			}
		};

		final String label;
		final String keys;

		Switch(String label, String keys) {
			this.label = label;
			this.keys = keys;
		}

		abstract boolean isOn();

		abstract void set(boolean on);
	}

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

	/** What is being compared, or null. */
	private Switch tested;
	private Vec3 place;
	private long switched;
	private Sums off = new Sums();
	private Sums on = new Sums();
	private volatile String[] text = {"F3+J switches Helper Cores and compares", "F3+U does so with waiting blocks"};

	/** @return whether they are on now */
	boolean toggle(Switch which, Vec3 player) {
		boolean now = !which.isOn();
		which.set(now);
		if (tested != which) start(which, player);
		switched = System.nanoTime();
		describe();
		return now;
	}

	private void start(Switch which, Vec3 player) {
		tested = which;
		place = player;
		off = new Sums();
		on = new Sums();
	}

	void frame(Frame frame, Vec3 player) {
		if (tested == null) return;
		if (player.distanceToSqr(place) > MOVED * MOVED) {
			tested = null;
			String[] old = text;
			// The result stays readable, but is not mixed with another place.
			text = new String[] {old[0].replace("Comparing", "Compared at an earlier place:").replaceAll(", stand still.*", ""), old[old.length - 2], old[old.length - 1]};
			return;
		}
		if (frame.end - switched < SETTLING) return;
		Sums sums = tested.isOn() ? on : off;
		sums.millis += frame.total;
		sums.frames++;
		sums.blockMillis += frame.parts[Part.BLOCK_TICKS.ordinal()];
		sums.laterMillis += frame.parts[Part.WAITING_BLOCKS.ordinal()];
		sums.ticks += frame.ticks;
		describe();
	}

	private long described;

	private void describe() {
		long now = System.nanoTime();
		if (now - described < 500_000_000L && now != switched) return;
		described = now;
		boolean settling = now - switched < SETTLING;
		text = new String[] {"Comparing " + tested.label + ", stand still" + (settling ? " (starts soon)" : ""), "  off: " + off.text(), "  on: " + on.text()};
	}

	String[] text() {
		return text;
	}
}
