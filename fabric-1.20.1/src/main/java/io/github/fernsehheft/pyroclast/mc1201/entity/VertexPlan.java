package io.github.fernsehheft.pyroclast.mc1201.entity;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the game works out again for every single value of a vertex: what comes next in a format, and where.
 *
 * <p>Mods write millions of values per second one by one, for light beams, screens, chains and much more.
 */
public final class VertexPlan {
	public static final byte OTHER = 0;
	/** Three floats. */
	public static final byte POSITION = 1;
	/** Four bytes. */
	public static final byte COLOR = 2;
	/** Two floats. */
	public static final byte TEXTURE = 3;
	/** Two shorts each. */
	public static final byte OVERLAY = 4;
	public static final byte LIGHT = 5;
	/** Three bytes, with one unused byte after them. */
	public static final byte NORMAL = 6;

	/** No value takes more bytes than a position. */
	public static final int LONGEST = 12;

	/** By the elements, because formats with the same elements in another order are equal for the game. */
	private static final Map<List<VertexFormatElement>, VertexPlan> PLANS = new ConcurrentHashMap<>();

	/** All arrays have one entry per element of the format. */
	public final byte[] kinds;
	public final VertexFormatElement[] elements;
	/** The element after it that is not just padding. */
	public final int[] next;
	/** How many bytes further that one is. */
	public final int[] advance;

	private VertexPlan(List<VertexFormatElement> list) {
		int count = list.size();
		elements = list.toArray(VertexFormatElement[]::new);
		kinds = new byte[count];
		next = new int[count];
		advance = new int[count];
		for (int i = 0; i < count; i++) {
			int to = i;
			do {
				advance[i] += elements[to].getByteSize();
				to = (to + 1) % count;
			} while (to != i && elements[to].getUsage() == VertexFormatElement.Usage.PADDING);
			next[i] = to;
			kinds[i] = kind(elements[i], advance[i]);
		}
	}

	private static byte kind(VertexFormatElement element, int advance) {
		int count = element.getCount();
		VertexFormatElement.Type type = element.getType();
		return switch (element.getUsage()) {
			case POSITION -> type == VertexFormatElement.Type.FLOAT && count == 3 ? POSITION : OTHER;
			case COLOR -> type == VertexFormatElement.Type.UBYTE && count == 4 ? COLOR : OTHER;
			case NORMAL -> type == VertexFormatElement.Type.BYTE && count == 3 && advance >= 4 ? NORMAL : OTHER;
			case UV -> {
				if (count != 2) yield OTHER;
				if (element.getIndex() == 0 && type == VertexFormatElement.Type.FLOAT) yield TEXTURE;
				if (type != VertexFormatElement.Type.SHORT) yield OTHER;
				yield element.getIndex() == 1 ? OVERLAY : element.getIndex() == 2 ? LIGHT : OTHER;
			}
			default -> OTHER;
		};
	}

	public static VertexPlan of(VertexFormat format) {
		return PLANS.computeIfAbsent(format.getElements(), VertexPlan::new);
	}
}
