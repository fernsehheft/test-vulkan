package io.github.fernsehheft.pyroclast.testmod;

import io.github.fernsehheft.pyroclast.core.shaderpack.Upscaling;
import io.github.fernsehheft.pyroclast.mc1201.shaders.Shaders;
import net.minecraft.client.gui.screens.GenericDirtMessageScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * With a shader pack that was chosen before the start: whether it is active in every world without a click,
 * and blocks with cracks, with and without upscaling. {@code testmod.unbind} is for how many frames of each world
 * another framebuffer is bound.
 */
final class PackScenes {
	private static final Logger LOGGER = LoggerFactory.getLogger("testmod");
	private static final String WORLD = "pack-scenes";

	private PackScenes() {}

	static void plan() {
		visit("first", true);
		visit("again", false);
	}

	private static void visit(String name, boolean create) {
		TestDriver.step((mc, t) -> {
			TestDriver.unbindFrames = Integer.getInteger("testmod.unbind", 0);
			return true;
		});
		if (create) TestDriver.openWorld(WORLD);
		else {
			TestDriver.step((mc, t) -> {
				mc.createWorldOpenFlows().loadLevel(mc.screen, WORLD);
				return true;
			});
			TestDriver.step((mc, t) -> {
				if (mc.level != null && t > 200) mc.setScreen(null);
				return mc.level != null && mc.player != null && mc.screen == null;
			});
		}
		TestDriver.wait(40);
		TestDriver.step((mc, t) -> {
			LOGGER.info("[testmod] pack {}: active {}", name, Shaders.isActive());
			return true;
		});
		TestDriver.commands("time set 6000", "gamemode creative @s", "fill -8 150 -8 8 150 8 minecraft:grass_block",
			"fill -2 151 0 2 153 0 minecraft:stone", "setblock 1 151 -1 minecraft:chest", "tp @s 0 151 -4 0 10");
		TestDriver.wait(60);
		TestDriver.shot("cracks-" + name + "-none");
		for (Upscaling value : new Upscaling[] {Upscaling.OFF, Upscaling.values()[1]}) {
			TestDriver.step((mc, t) -> {
				Shaders.library().setUpscaling(value);
				for (int x = -2; x <= 2; x++) mc.level.destroyBlockProgress(1000 + x, new BlockPos(x, 152, 0), 5 + x);
				mc.level.destroyBlockProgress(1010, new BlockPos(1, 151, -1), 9);
				return true;
			});
			TestDriver.wait(10);
			TestDriver.shot("cracks-" + name + "-" + value);
		}
		TestDriver.step((mc, t) -> {
			LOGGER.info("[testmod] pack {}: still active {}", name, Shaders.isActive());
			mc.level.disconnect();
			mc.clearLevel(new GenericDirtMessageScreen(Component.literal("Leaving")));
			mc.setScreen(new TitleScreen());
			return true;
		});
		TestDriver.step((mc, t) -> t > 40 && mc.getOverlay() == null && mc.screen != null);
	}
}
