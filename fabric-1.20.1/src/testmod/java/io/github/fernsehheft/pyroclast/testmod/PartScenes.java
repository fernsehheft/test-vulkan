package io.github.fernsehheft.pyroclast.testmod;

import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Moving parts of machines, built by tools/parts-1.20.1.txt, without a shader pack and with each of the packs in
 * {@code testmod.packs}, whose names are separated by a vertical bar. The first picture is taken again at the end.
 */
final class PartScenes {
	/** One command for each picture; {@code testmod.views} replaces them, separated by a vertical bar. */
	private static final String[] VIEWS = System.getProperty("testmod.views") != null ? System.getProperty("testmod.views").split("\\|")
		: new String[] {"tp @s 0 155 -5 0 35", "tp @s -5 153 2 0 35", "tp @s 5 153 2 0 35"};

	private PartScenes() {}

	static void plan(Path commands, String packs) {
		try {
			TestDriver.commands(Files.readAllLines(commands).toArray(String[]::new));
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		TestDriver.wait(100);
		scene("none", null);
		for (String pack : packs.split("\\|")) scene(pack.replaceAll("[^A-Za-z0-9]+", "-"), pack);
		scene("none-again", null);
	}

	private static void scene(String name, String pack) {
		TestDriver.step((mc, t) -> {
			Shaders.select(pack == null ? "" : pack, pack != null);
			return true;
		});
		TestDriver.waitFrames(20);
		for (int i = 0; i < VIEWS.length; i++) {
			TestDriver.commands(VIEWS[i]);
			TestDriver.waitFrames(40);
			TestDriver.terrain();
			TestDriver.step((mc, t) -> {
				TestDriver.LOGGER.info("[testmod] {}: pack active {}", name, Shaders.isActive());
				return true;
			});
			TestDriver.shot("parts-" + name + "-" + i);
			if (i == 0) TestDriver.measure("parts-" + name);
		}
	}
}
