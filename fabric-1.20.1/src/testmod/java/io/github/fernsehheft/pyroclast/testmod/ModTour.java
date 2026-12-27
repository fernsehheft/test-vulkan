package io.github.fernsehheft.pyroclast.testmod;

import io.github.fernsehheft.pyroclast.testmod.mixin.KeyMappingAccessor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.OptionsScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.VideoSettingsScreen;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Visits what other mods add to the game: the usual menus, the mods' settings, and what their keys do. */
final class ModTour {
	private static final Logger LOGGER = LoggerFactory.getLogger("testmod");

	private ModTour() {}

	/** Adds the steps of the tour. Called in the world, because the mods are only complete then. */
	static void plan(Minecraft mc) {
		TestDriver.commands("gamemode survival @s", "effect give @s speed 1000", "give @s shulker_box", "give @s bread 12", "give @s filled_map",
			"item replace entity @s armor.chest with diamond_chestplate", "summon armor_stand 1 151 2");
		pause(30);
		TestDriver.shot("world");
		camera(CameraType.THIRD_PERSON_FRONT);
		TestDriver.shot("third-person");
		camera(CameraType.FIRST_PERSON);
		visit("inventory", () -> new InventoryScreen(mc.player));
		TestDriver.commands("gamemode creative @s");
		visit("creative", () -> new CreativeModeInventoryScreen(mc.player, mc.player.connection.enabledFeatures(), true));
		visit("pause", () -> new PauseScreen(true));
		visit("options", () -> new OptionsScreen(null, mc.options));
		visit("video", () -> new VideoSettingsScreen(new PauseScreen(true), mc.options));
		visit("chat", () -> new ChatScreen(""));
		visit("advancements", () -> new AdvancementsScreen(mc.player.connection.getAdvancements()));
		TestDriver.commands("fill -1 151 1 1 153 1 minecraft:bricks", "setblock -2 151 0 minecraft:red_banner[rotation=8]", "summon minecraft:pig 2 151 0 {Tags:[\"victim\"],NoAI:1b,Rotation:[180f,0f]}");
		pause(40);
		TestDriver.commands("fill -1 151 1 1 153 1 minecraft:air destroy", "kill @e[tag=victim]");
		pause(8);
		TestDriver.shot("broken");
		pause(30);
		TestDriver.shot("broken-later");
		for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
			String id = mod.getMetadata().getId();
			if (!id.equals("minecraft") && hasSettings(id)) visit("settings-" + id, () -> (Screen) modMenu("getConfigScreen", id, null));
		}
		for (KeyMapping key : addedKeys(mc)) press(key);
		added();
		TestDriver.commands("execute in minecraft:the_nether run tp @s 0 90 0 0 20");
		pause(150);
		TestDriver.shot("nether");
		TestDriver.commands("execute in minecraft:overworld run tp @s 0 151 -4 0 10");
		pause(100);
		run("resize", () -> mc.getWindow().setWindowed(1000, 700));
		pause(20);
		TestDriver.shot("resized");
		run("reload", mc::reloadResourcePacks);
		TestDriver.step((minecraft, ticks) -> ticks > 20 && minecraft.getOverlay() == null);
		pause(20);
		TestDriver.shot("reloaded");
		run("finished", () -> {});
	}

	/** Puts blocks and creatures of the mods next to each other on a platform and looks at them. */
	private static void added() {
		List<Block> blocks = ofMods(BuiltInRegistries.BLOCK);
		List<EntityType<?>> creatures = ofMods(BuiltInRegistries.ENTITY_TYPE);
		if (blocks.isEmpty() && creatures.isEmpty()) return;
		// One of each kind first, starting with those that may have renderers of their own.
		Collections.shuffle(blocks, new Random(1));
		Set<Class<?>> kinds = new HashSet<>();
		Map<Block, Integer> order = new IdentityHashMap<>();
		for (Block block : blocks) order.put(block, (block instanceof EntityBlock ? 0 : 1) + (kinds.add(block.getClass()) ? 0 : 2));
		blocks.sort(Comparator.comparing(order::get));
		Collections.shuffle(creatures, new Random(1));
		LOGGER.info("Tour: {} blocks and {} kinds of creatures of mods", blocks.size(), creatures.size());
		TestDriver.commands("gamemode spectator @s", "fill -16 200 -4 16 200 28 smooth_stone", "tp @s 0 208 -8 0 35");
		pause(40);
		onServer(level -> {
			for (int i = 0; i < Math.min(blocks.size(), 15 * 12); i++) {
				BlockPos pos = new BlockPos(14 - i % 15 * 2, 201, i / 15 * 2);
				Block block = blocks.get(i);
				attempt(block, () -> {
					level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
					BlockEntity entity = level.getBlockEntity(pos);
					if (entity == null) return;
					// Some need more than being placed, and would stop the server as soon as it saves or sends them.
					try {
						entity.saveWithFullMetadata();
						entity.getUpdatePacket();
					} catch (RuntimeException e) {
						level.removeBlock(pos, false);
						throw e;
					}
				});
			}
		});
		pause(60);
		TestDriver.shot("mod-blocks");
		TestDriver.commands("tp @s 0 203 -4 0 20");
		pause(20);
		TestDriver.shot("mod-blocks-near");
		TestDriver.commands("fill -16 201 -4 16 205 28 air");
		onServer(level -> {
			int[] placed = {0};
			for (EntityType<?> type : creatures) {
				attempt(type, () -> {
					if (placed[0] < 7 * 5 && type.create(level) instanceof LivingEntity creature) {
						creature.moveTo(12 - placed[0] % 7 * 4 + 0.5, 201, placed[0]++ / 7 * 4 + 0.5, 180, 0);
						if (creature instanceof Mob mob) mob.setNoAi(true);
						level.addFreshEntity(creature);
					}
				});
			}
		});
		if (FabricLoader.getInstance().isModLoaded("cobblemon")) {
			String[] names = {"pikachu", "charizard", "snorlax", "eevee", "gyarados"};
			for (int i = 0; i < names.length; i++) TestDriver.commands("pokespawnat " + (8 - 4 * i) + " 201 4 " + names[i]);
		}
		pause(60);
		TestDriver.shot("mod-creatures");
		TestDriver.commands("gamemode creative @s");
	}

	private static <T> List<T> ofMods(Registry<T> registry) {
		return registry.stream().filter(entry -> !registry.getKey(entry).getNamespace().equals("minecraft")).collect(Collectors.toCollection(ArrayList::new));
	}

	private static void onServer(Consumer<ServerLevel> action) {
		TestDriver.step((mc, ticks) -> {
			mc.getSingleplayerServer().execute(() -> action.accept(mc.getSingleplayerServer().overworld()));
			return true;
		});
	}

	private static void attempt(Object what, Runnable action) {
		try {
			action.run();
		} catch (RuntimeException | LinkageError e) {
			LOGGER.warn("Tour: could not place {}: {}", what, e.toString());
		}
	}

	private static void run(String name, Runnable action) {
		TestDriver.step((mc, ticks) -> {
			LOGGER.info("Tour: {}", name);
			action.run();
			return true;
		});
	}

	private static void pause(int ticks) {
		TestDriver.waitFrames(ticks);
	}

	private static void camera(CameraType type) {
		run("camera " + type, () -> Minecraft.getInstance().options.setCameraType(type));
		pause(10);
	}

	private static void visit(String name, Supplier<Screen> screen) {
		run("screen " + name, () -> {
			try {
				Screen opened = screen.get();
				if (opened != null) Minecraft.getInstance().setScreen(opened);
			} catch (RuntimeException | LinkageError e) {
				LOGGER.error("Tour: could not open {}", name, e);
			}
		});
		pause(10);
		TestDriver.shot(name);
		close();
	}

	private static void press(KeyMapping key) {
		run("key " + key.getName(), () -> {
			((KeyMappingAccessor) key).testmod$setClickCount(1);
			key.setDown(true);
		});
		pause(3);
		run("release " + key.getName(), () -> key.setDown(false));
		pause(10);
		TestDriver.shot("key-" + key.getName().replaceAll("[^A-Za-z0-9._-]", "_"));
		close();
	}

	private static void close() {
		TestDriver.step((mc, ticks) -> {
			mc.setScreen(null);
			return true;
		});
		pause(3);
	}

	private static boolean hasSettings(String id) {
		try {
			return (boolean) modMenu("hasConfigScreen", id);
		} catch (RuntimeException | LinkageError e) {
			return false;
		}
	}

	/** Calls Mod Menu, which knows how to open the settings of other mods, without needing it to compile. */
	private static Object modMenu(String method, Object... arguments) {
		try {
			Class<?>[] types = arguments.length == 1 ? new Class<?>[] {String.class} : new Class<?>[] {String.class, Screen.class};
			return Class.forName("com.terraformersmc.modmenu.ModMenu").getMethod(method, types).invoke(null, arguments);
		} catch (InvocationTargetException e) {
			throw new IllegalStateException(e.getCause());
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static List<KeyMapping> addedKeys(Minecraft mc) {
		Set<KeyMapping> own = Collections.newSetFromMap(new IdentityHashMap<>());
		try {
			for (Field field : Options.class.getDeclaredFields()) {
				if (field.getType() != KeyMapping.class) continue;
				field.setAccessible(true);
				own.add((KeyMapping) field.get(mc.options));
			}
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
		List<KeyMapping> added = new ArrayList<>(Arrays.asList(mc.options.keyMappings));
		added.removeIf(key -> own.contains(key) || key.getName().startsWith("key.hotbar."));
		return added;
	}
}
