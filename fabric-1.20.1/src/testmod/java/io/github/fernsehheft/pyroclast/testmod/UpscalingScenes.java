package io.github.fernsehheft.pyroclast.testmod;

import io.github.fernsehheft.pyroclast.core.shaderpack.Upscaling;
import io.github.fernsehheft.pyroclast.mc1201.shaders.ShaderScreen;
import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;

/**
 * The same views with every quality of upscaling, to compare pictures and speed. Not part of {@link TestDriver},
 * which also has to work without Pyroclast.
 */
final class UpscalingScenes {
	private UpscalingScenes() {}

	static void plan() {
		TestDriver.STEPS.add((mc, t) -> {
			mc.setScreen(new ShaderScreen(null));
			return true;
		});
		TestDriver.wait(5);
		TestDriver.press("Upscaling: Off");
		TestDriver.shot("upscaling-menu");
		for (Upscaling value : Upscaling.values()) {
			TestDriver.STEPS.add((mc, t) -> {
				mc.setScreen(null);
				Shaders.library().setUpscaling(value);
				return true;
			});
			TestDriver.wait(20);
			TestDriver.shot("upscaling-entities-" + value);
			TestDriver.measure("entities-" + value);
		}
		TestDriver.commands("gamemode spectator @s", "tp @s 0 140 0 45 25");
		for (Upscaling value : Upscaling.values()) {
			TestDriver.STEPS.add((mc, t) -> {
				Shaders.library().setUpscaling(value);
				return true;
			});
			TestDriver.wait(20);
			TestDriver.terrain();
			TestDriver.shot("upscaling-terrain-" + value);
			TestDriver.measure("terrain-" + value);
		}
		TestDriver.STEPS.add((mc, t) -> {
			Shaders.library().setUpscaling(Upscaling.OFF);
			return true;
		});
	}
}
