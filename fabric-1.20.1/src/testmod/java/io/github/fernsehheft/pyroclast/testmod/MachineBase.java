package io.github.fernsehheft.pyroclast.testmod;

import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mc1201.entity.DistantMachines;
import io.github.fernsehheft.pyroclast.mc1201.entity.EntityGroups;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/** Measures a base full of machines, built by tools/machines-1.20.1-build.txt and -fill.txt, with and without what makes machines faster. */
final class MachineBase {
	private MachineBase() {}

	static void plan(Path commands) {
		try {
			// Belts have to connect before anything can lie on them.
			TestDriver.commands(Files.readAllLines(commands).toArray(String[]::new));
			TestDriver.wait(60);
			TestDriver.commands(Files.readAllLines(commands.resolveSibling(commands.getFileName().toString().replace("build", "fill"))).toArray(String[]::new));
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		TestDriver.wait(300);
		boolean pyroclast = FabricLoader.getInstance().isModLoaded("pyroclast");
		for (int i = 1; i <= 4; i++) {
			for (int part = 0; part < (pyroclast ? 4 : 1); part++) {
				boolean groups = part > 0;
				boolean ticks = part > 1;
				boolean helpers = part > 2;
				if (pyroclast) TestDriver.step((mc, t) -> {
					try {
						Switches.set(groups, ticks, helpers);
					} catch (LinkageError e) {
						// An older version is tested, which has no such switches.
						TestDriver.LOGGER.info("[testmod] no switches: {}", e.toString());
					}
					return true;
				});
				TestDriver.wait(40);
				String name = "machines" + (pyroclast ? part == 0 ? "-old" : part == 1 ? "-grouped" : part == 2 ? "-all" : "-helpers" : "");
				if (i == 1) TestDriver.shot(name);
				TestDriver.measure(name + "-" + i);
			}
		}
	}

	/** Apart, because these classes are missing when the game draws with OpenGL. */
	private static final class Switches {
		static void set(boolean groups, boolean ticks, boolean helpers) {
			EntityGroups.learning = groups;
			Shortcut.FAST_MACHINES.setEnabled(ticks);
			DistantMachines.enabled = ticks;
			Shortcut.HELPER_CORES.setEnabled(helpers);
		}
	}
}
