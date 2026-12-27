package io.github.fernsehheft.pyroclast.testmod;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.GenericDirtMessageScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Enters and leaves a world several times while all resources are loaded again,
 * as happens on a server with a resource pack of its own.
 */
final class Rejoin {
	private static final Logger LOGGER = LoggerFactory.getLogger("testmod");
	private static final String PACK = "file/server.zip";

	private Rejoin() {}

	static void plan(String world, int times) {
		for (int i = 1; i <= times; i++) {
			int round = i;
			TestDriver.step((mc, t) -> {
				mc.createWorldOpenFlows().loadLevel(mc.screen, world);
				return true;
			});
			TestDriver.step((mc, t) -> mc.level != null && mc.player != null);
			TestDriver.step((mc, t) -> {
				LOGGER.info("[testmod] rejoin {}: loading resources in the world", round);
				reload(mc, true);
				return true;
			});
			TestDriver.step((mc, t) -> t > 40 && mc.getOverlay() == null);
			TestDriver.wait(100);
			TestDriver.shot("rejoin-" + round);
			TestDriver.step((mc, t) -> {
				LOGGER.info("[testmod] rejoin {}: leaving", round);
				mc.level.disconnect();
				mc.clearLevel(new GenericDirtMessageScreen(Component.literal("Leaving")));
				mc.setScreen(new TitleScreen());
				reload(mc, false);
				return true;
			});
			TestDriver.step((mc, t) -> t > 40 && mc.getOverlay() == null && mc.screen != null);
			TestDriver.wait(20);
		}
	}

	private static void reload(Minecraft mc, boolean withPack) {
		List<String> packs = new ArrayList<>(mc.getResourcePackRepository().getSelectedIds());
		packs.remove(PACK);
		if (withPack) packs.add(PACK);
		mc.getResourcePackRepository().setSelected(packs);
		mc.reloadResourcePacks();
	}
}
