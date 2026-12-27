package io.github.fernsehheft.pyroclast.mc1201.entity;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.core.MemoryLog;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.core.gl.VkGl;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;

/**
 * Collects what entities draw, so that all that looks alike is drawn at once. The game draws whenever the texture
 * changes, which is several times for every single creature.
 *
 * <p>The layers of one entity have to stay in order, because later ones cover earlier ones at the same depth. So the
 * first texture of every entity is in the first round of groups, the second one in the second round, and so on. From
 * the first translucent layer of an entity on, everything goes to a list that is drawn after all rounds. There, a layer
 * joins an earlier one that looks alike, but never one from before the previous layer of the same entity.
 */
public final class EntityGroups {
	private static final int ROUNDS = 8;

	private record Batch(RenderType type, BufferBuilder builder) {}

	private final List<Map<RenderType, BufferBuilder>> rounds = new ArrayList<>();
	private final List<Batch> ordered = new ArrayList<>();
	private final BufferPool unused = new BufferPool();
	/** The groups in use while the world is drawn, otherwise null. */
	private static EntityGroups world;

	private boolean inLevel;
	private boolean pending;
	/** How many entities are being drawn within each other, such as the creature in a spawner. */
	private int depth;
	/** How many of those are drawn by code that may do more than fill buffers. */
	private int foreign;
	/** Off in tests, to compare. */
	public static volatile boolean learning = true;
	private final LearnedRenderers learned = new LearnedRenderers();
	/** For each entity being drawn: whether it counts as foreign, and what had been drawn before it. */
	private boolean[] foreignAt = new boolean[8];
	private int[] drawsAt = new int[8];
	/** Draws that come from buffers, not from a renderer itself. */
	private int bufferDraws;
	private int drawing;
	private int drawsBefore;
	private int round;
	private boolean afterTranslucent;
	/** Where in the list the last layer of the current entity is. */
	private int position;
	/** Whether the order of the layers does not matter: a beam is solid, and its glow covers it. */
	private boolean loose;
	private RenderType currentType;
	private BufferBuilder current;
	/** The state in which everything that waits is drawn. */
	private final DrawState state = new DrawState();
	private boolean stateKnown;

	public EntityGroups() {
		for (int i = 0; i < ROUNDS; i++) rounds.add(new LinkedHashMap<>());
		MemoryLog.add("buffers for entities", this::bytes);
	}

	public void beginLevel() {
		inLevel = Shortcut.GROUP_ENTITIES.isEnabled();
		world = inLevel ? this : null;
		depth = foreign = drawing = 0;
		stateKnown = false;
	}

	public void endLevel() {
		flush();
		inLevel = false;
		world = null;
	}

	public static EntityGroups ofWorld() {
		return world;
	}

	/** Drawing can wait if the renderer only fills buffers. */
	public void beginEntity(Object renderer) {
		if (!inLevel) return;
		if (depth == 0) {
			if (!stateKnown) state.remember();
			stateKnown = true;
			round = -1;
			position = 0;
			afterTranslucent = false;
			loose = learning && renderer instanceof BeaconRenderer;
			currentType = null;
		}
		if (depth == foreignAt.length) {
			foreignAt = Arrays.copyOf(foreignAt, 2 * depth);
			drawsAt = Arrays.copyOf(drawsAt, 2 * depth);
		}
		boolean known = KnownRenderers.isKnown(renderer) || learning && learned.isTrusted(renderer);
		if (!known) {
			foreign++;
			flush();
		}
		foreignAt[depth] = !known;
		drawsAt[depth] = VkGl.draws() - bufferDraws;
		depth++;
	}

	public void endEntity(Object renderer) {
		if (!inLevel || depth == 0) return;
		depth--;
		if (foreignAt[depth] && foreign > 0) foreign--;
		if (!KnownRenderers.isKnown(renderer)) learned.watched(renderer, VkGl.draws() - bufferDraws != drawsAt[depth]);
	}

	/**
	 * Some renderers of mods have everything drawn as soon as they are done, which would tear all groups apart for every
	 * single block. Whether that can wait: the renderer only fills buffers, and a later draw looks the same.
	 */
	public boolean canWait() {
		return learning && pending && depth > 0 && foreign == 0 && state.isCurrent();
	}

	/** Called around everything that draws the contents of buffers. */
	public void beginBufferDraw() {
		if (drawing++ == 0) drawsBefore = VkGl.draws();
	}

	public void endBufferDraw() {
		if (drawing > 0 && --drawing == 0) bufferDraws += VkGl.draws() - drawsBefore;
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
		if (loose) {
			round = -1;
			position = 0;
			afterTranslucent = false;
		}
		if (!afterTranslucent && round < ROUNDS - 1 && ((GroupedType) type).pyroclast$grouping() == GroupedType.Grouping.ANY_ORDER) {
			Map<RenderType, BufferBuilder> groups = rounds.get(++round);
			current = groups.get(type);
			if (current == null) groups.put(type, current = begin(type));
			return current;
		}
		afterTranslucent = true;
		if (type.canConsolidateConsecutiveGeometry()) {
			for (int i = learning ? position : Math.max(0, ordered.size() - 1); i < ordered.size(); i++) {
				if (ordered.get(i).type != type) continue;
				position = i;
				return current = ordered.get(i).builder;
			}
		}
		position = ordered.size();
		current = begin(type);
		ordered.add(new Batch(type, current));
		return current;
	}

	private BufferBuilder begin(RenderType type) {
		BufferBuilder builder = unused.take(((GroupedType) type).pyroclast$isMuch());
		builder.begin(type.mode(), type.format());
		return builder;
	}

	/** How much memory the buffers have, those in use included. */
	private long bytes() {
		long bytes = unused.bytes();
		for (Map<RenderType, BufferBuilder> groups : rounds) {
			for (BufferBuilder builder : groups.values()) bytes += ((CompactBuffer) builder).pyroclast$capacity();
		}
		for (Batch batch : ordered) bytes += ((CompactBuffer) batch.builder).pyroclast$capacity();
		return bytes;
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
		position = 0;
		afterTranslucent = false;
	}

	private void draw(RenderType type, BufferBuilder builder) {
		((GroupedType) type).pyroclast$setMuch(BufferPool.isMuch(builder));
		beginBufferDraw();
		type.end(builder, RenderSystem.getVertexSorting());
		endBufferDraw();
		unused.give(builder);
	}
}
