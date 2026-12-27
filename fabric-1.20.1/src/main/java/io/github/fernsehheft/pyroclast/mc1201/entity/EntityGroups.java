package io.github.fernsehheft.pyroclast.mc1201.entity;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.RenderType;

/**
 * Collects what entities draw, so that all that looks alike is drawn at once. The game draws whenever the texture
 * changes, which is several times for every single creature.
 *
 * <p>The layers of one entity have to stay in order, because later ones cover earlier ones at the same depth. So the
 * first texture of every entity is in the first round of groups, the second one in the second round, and so on. From
 * the first translucent layer of an entity on, everything goes to a list that is drawn after all rounds and keeps the
 * order of the game.
 */
public final class EntityGroups {
	private static final int ROUNDS = 8;

	private record Batch(RenderType type, BufferBuilder builder) {}

	private final List<Map<RenderType, BufferBuilder>> rounds = new ArrayList<>();
	private final List<Batch> ordered = new ArrayList<>();
	private final ArrayDeque<BufferBuilder> unused = new ArrayDeque<>();
	/** The groups in use while the world is drawn, otherwise null. */
	private static EntityGroups world;

	private boolean inLevel;
	private boolean pending;
	/** How many entities are being drawn within each other, such as the creature in a spawner. */
	private int depth;
	/** How many of those are drawn by code that may do more than fill buffers. */
	private int foreign;
	private int round;
	private boolean afterTranslucent;
	private RenderType currentType;
	private BufferBuilder current;

	public EntityGroups() {
		for (int i = 0; i < ROUNDS; i++) rounds.add(new LinkedHashMap<>());
	}

	public void beginLevel() {
		inLevel = Shortcut.GROUP_ENTITIES.isEnabled();
		world = inLevel ? this : null;
		depth = foreign = 0;
	}

	public void endLevel() {
		flush();
		inLevel = false;
		world = null;
	}

	public static EntityGroups ofWorld() {
		return world;
	}

	/** @param known whether the renderer only fills buffers, so that drawing can wait */
	public void beginEntity(boolean known) {
		if (!inLevel) return;
		if (depth++ == 0) {
			round = -1;
			afterTranslucent = false;
			currentType = null;
		}
		if (!known) {
			foreign++;
			flush();
		}
	}

	public void endEntity(boolean known) {
		if (!inLevel) return;
		if (depth > 0) depth--;
		if (!known && foreign > 0) foreign--;
	}

	/** Whether {@link #buffer} can be used now. If not, what is waiting has been drawn. */
	public boolean accepts(RenderType type) {
		if (!inLevel) return false;
		if (depth > 0 && foreign == 0 && ((GroupedType) type).pyroclast$grouping() != GroupedType.Grouping.NONE) return true;
		flush();
		return false;
	}

	public VertexConsumer buffer(RenderType type) {
		if (type == currentType && type.canConsolidateConsecutiveGeometry()) return current;
		pending = true;
		currentType = type;
		if (!afterTranslucent && round < ROUNDS - 1 && ((GroupedType) type).pyroclast$grouping() == GroupedType.Grouping.ANY_ORDER) {
			Map<RenderType, BufferBuilder> groups = rounds.get(++round);
			current = groups.get(type);
			if (current == null) groups.put(type, current = begin(type));
			return current;
		}
		afterTranslucent = true;
		Batch last = ordered.isEmpty() ? null : ordered.get(ordered.size() - 1);
		if (last != null && last.type == type && type.canConsolidateConsecutiveGeometry()) return current = last.builder;
		current = begin(type);
		ordered.add(new Batch(type, current));
		return current;
	}

	private BufferBuilder begin(RenderType type) {
		BufferBuilder builder = unused.poll();
		if (builder == null) {
			builder = new BufferBuilder(1024);
			((CompactBuffer) builder).pyroclast$growSlowly();
		}
		builder.begin(type.mode(), type.format());
		return builder;
	}

	/** Draws everything that is waiting. */
	public void flush() {
		if (!pending) return;
		pending = false;
		currentType = null;
		for (Map<RenderType, BufferBuilder> groups : rounds) {
			groups.forEach(this::draw);
			groups.clear();
		}
		for (Batch batch : ordered) draw(batch.type, batch.builder);
		ordered.clear();
		// What the current entity still draws comes after all of this.
		round = -1;
		afterTranslucent = false;
	}

	private void draw(RenderType type, BufferBuilder builder) {
		type.end(builder, RenderSystem.getVertexSorting());
		unused.add(builder);
	}
}
