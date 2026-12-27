package io.github.fernsehheft.pyroclast.core.entity;

import io.github.fernsehheft.pyroclast.core.settings.Setting;
import io.github.fernsehheft.pyroclast.core.settings.Toggle;
import java.util.Properties;

/**
 * Faster ways to draw entities, items and particles. Each one can be switched
 * off, in the settings or with {@code -Dpyroclast.NAME=false}, and then the
 * game's own code draws.
 */
public enum Shortcut {
	/** Writes the boxes of models and the sides of items straight to memory. */
	FAST_MODELS("fastModels", "Fast Models", "Prepares animals, monsters, chests and items for the graphics card with less work for the processor. Switch it off if some of them look wrong."),
	/** Collects entities with the same texture into one draw. Only 1.20.1 needs it. */
	GROUP_ENTITIES("groupEntities", "Group Entities", "Draws animals, monsters and chests that look alike together. Switch it off if some of them look wrong or are missing."),
	/** Takes the state of a ticking block from its block entity instead of the chunk. Only in 1.20.1. */
	FAST_MACHINES("fastMachines", "Fast Machines", "Machines and other blocks that work all the time cost the processor less. Switch it off if some of them stop moving."),
	/** Lets other cores read the data of ticking blocks ahead. Only in 1.20.1, and off until it has proven itself. */
	HELPER_CORES("helperCores", "Helper Cores", "Other cores of the processor fetch the data of machines and other working blocks from memory ahead of time. It is measured while you play and pauses if it does not help. Needs at least 4 cores.", false),
	/** Writes particles straight to memory. */
	FAST_PARTICLES("fastParticles", "Fast Particles", "Prepares particles for the graphics card with less work for the processor. Switch it off if particles look wrong."),
	/** Repeats the draws of parts of the HUD instead of running their code in every frame. Only in 1.20.1, and off until it has proven itself on real graphics cards. */
	REUSE_HUD("reuseHud", "Reuse HUD", "Works out the HUD, minimap and overlays of mods again only when they can have changed, not in every frame. Switch it off if parts of them flicker or lag behind.", false);

	private final String key;
	private final String name;
	private final String description;
	private final boolean initially;
	private volatile boolean enabled;

	Shortcut(String key, String name, String description) {
		this(key, name, description, true);
	}

	Shortcut(String key, String name, String description, boolean initially) {
		this.key = key;
		this.name = name;
		this.description = description;
		this.initially = enabled = initially;
	}

	public boolean isEnabled() {
		return enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public Setting setting() {
		return new Toggle(name, Setting.Impact.MEDIUM, description, this::isEnabled, this::setEnabled).withDefault(initially);
	}

	public static void load(Properties values) {
		for (Shortcut shortcut : values()) {
			String value = System.getProperty("pyroclast." + shortcut.key, values.getProperty(shortcut.key, String.valueOf(shortcut.initially)));
			shortcut.enabled = !value.trim().equalsIgnoreCase("false");
		}
	}

	public static void save(Properties values) {
		for (Shortcut shortcut : values()) values.setProperty(shortcut.key, String.valueOf(shortcut.enabled));
	}
}
