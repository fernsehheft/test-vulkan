package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.*;

import io.github.fernsehheft.pyroclast.core.UploadReads;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The draws that some code made to one framebuffer, kept so that they can be drawn again without running that code.
 *
 * <p>Drawing the list again gives the same picture as running the code again would, including blending with what is
 * behind it now. Draws to other framebuffers are only remembered to notice changes; their results are still in the
 * textures. Whatever can't be repeated makes the list unusable, see {@link #problem()}.
 */
public final class DrawList {
	/** The list that takes in all draws right now, or null. */
	private static DrawList recording;
	/** Different for every recording and never 0. */
	private static int number;
	/** Set while the draw that comes next is already in the list. */
	private static boolean taken;

	private static final int INITIAL_BYTES = 1 << 14;

	/** One draw, or a clear if there is no program. */
	private static final class Draw {
		boolean onTarget;
		GlState state;
		int clearMask;

		GlProgram program;
		long uniforms;
		int[] units;
		GlTexture[] textures;
		SamplerState[] samplerObjects;
		long[] samplers;
		int[] textureChanges;
		float instanceX;
		float instanceY;
		float instanceZ;
		int attributeChanges;

		int mode;
		int count;
		int instances;
		int first;
		int baseVertex;
		VertexLayout layout;
		/** Per binding: a buffer that keeps its contents, or null if they are in the list, and where they start. */
		GlBuffer[] buffers;
		int[] versions;
		long[] offsets;
		long vertexBytes;
		/** 0 for a draw without indices. */
		int indexSize;
		GlBuffer indices;
		int indexVersion;
		long indexOffset;

		boolean hasIndices() {
			return indexSize != 0;
		}
	}

	/** Native memory that grows. */
	private static final class Bytes {
		long address = nmemAllocChecked(INITIAL_BYTES);
		long capacity = INITIAL_BYTES;
		long used;

		long add(long source, long size) {
			if (used + size > capacity) address = nmemReallocChecked(address, capacity = Math.max(capacity * 2, used + size));
			memCopy(source, address + used, size);
			used += size;
			return used - size;
		}

		/** Fills up to a multiple of four, which vertices and indices have to start at. */
		void align() {
			if (used + 4 > capacity) address = nmemReallocChecked(address, capacity *= 2);
			while (used % 4 != 0) memPutByte(address + used++, (byte) 0);
		}

		boolean sameAs(Bytes other) {
			return used == other.used && equal(address, other.address, used);
		}
	}

	private final List<Draw> draws = new ArrayList<>();
	/** The draws to repeat, with neighbours joined where that makes no difference. */
	private final List<Draw> joined = new ArrayList<>();
	private final Bytes vertices = new Bytes();
	private final Bytes uniforms = new Bytes();
	private final List<GlTexture> written = new ArrayList<>();
	private GlFramebuffer target;
	private GlTexture targetColor;
	private int width;
	private int height;
	private String problem;
	private GlState after;

	// ---- Recording ----

	/** Starts to take in all draws, until {@link #end}. */
	public void begin() {
		if (recording != null) throw new IllegalStateException("Another list is being recorded");
		draws.clear();
		joined.clear();
		written.clear();
		vertices.used = uniforms.used = 0;
		problem = null;
		target = VkGl.drawFramebuffer;
		targetColor = target.color;
		width = target.width();
		height = target.height();
		taken = false;
		if (++number == 0) number++;
		recording = this;
		if (GlPackSession.of(target) != null) fail("a shader pack draws");
	}

	public void end() {
		if (recording != this) return;
		recording = null;
		after = GlState.current();
		if (VkGl.drawFramebuffer != target) fail("it leaves another framebuffer bound");
		for (Draw draw : draws) {
			if (!draw.onTarget || draw.program == null) continue;
			for (int i = 0; i < draw.textures.length; i++) {
				GlTexture texture = draw.textures[i];
				if (texture != null && texture.changes != draw.textureChanges[i]) fail("a texture is used for several pictures");
				if (texture != null && texture.sampler(draw.samplerObjects[i]) != draw.samplers[i]) fail("the settings of a texture change");
			}
		}
		if (problem == null) join();
	}

	/** Why the draws can't be repeated, or null. */
	public String problem() {
		return problem;
	}

	/** The state of OpenGL after the recorded code. */
	public GlState after() {
		return after;
	}

	public int size() {
		return joined.size();
	}

	private void fail(String reason) {
		if (problem == null) problem = reason;
	}

	/** The number of the current recording, or 0 if there is none. */
	static int recordingNumber() {
		return recording == null ? 0 : number;
	}

	/**
	 * Takes in contents of a buffer while they are still in normal memory. Reading them back from where the graphics card
	 * gets them would take many times longer than everything else in a recording. Returns where they start.
	 */
	static long keep(long source, long length) {
		long at = recording.vertices.add(source, length);
		recording.vertices.align();
		return at;
	}

	/** Something happens that no list can repeat. */
	static void unsupported(String reason) {
		if (recording != null) recording.fail(reason);
	}

	/** Called for every image that is read or written other than by a draw. */
	static void touches(GlTexture texture) {
		if (recording != null && texture != null && (texture == recording.targetColor || texture == recording.target.depth)) recording.fail("it copies the picture");
	}

	/** Called for every image that gets new contents. */
	static void writes(GlTexture texture) {
		texture.changes++;
		if (recording != null && !recording.written.contains(texture)) recording.written.add(texture);
	}

	static void clear(int mask) {
		if (recording == null) return;
		Draw draw = new Draw();
		draw.onTarget = VkGl.drawFramebuffer == recording.target;
		draw.state = GlState.current();
		draw.clearMask = mask;
		recording.draws.add(draw);
	}

	/** A draw is about to be made. {@code indices} is null for one without. */
	static void draw(int mode, int count, int instances, int first, int baseVertex, VertexArray vertexArray, GlBuffer indices, int indexSize, long indexOffset) {
		if (recording == null) return;
		taken = true;
		recording.add(mode, count, instances, first, baseVertex, vertexArray, indices, indexSize, indexOffset);
	}

	/** Every draw ends up here, also those of kinds that a list can't take in. */
	static void drawing() {
		if (recording == null) return;
		if (!taken) recording.fail("it draws in an unusual way");
		taken = false;
		if (Feedback.active()) recording.fail("it captures vertices");
	}

	private void add(int mode, int count, int instances, int first, int baseVertex, VertexArray vertexArray, GlBuffer indices, int indexSize, long indexOffset) {
		GlProgram program = VkGl.program;
		if (program == null || !program.linked) return;
		Draw draw = new Draw();
		draw.onTarget = VkGl.drawFramebuffer == target;
		draw.state = GlState.current();
		draw.program = program;
		if (!program.blocks.isEmpty()) fail("it uses uniform buffers");
		draw.uniforms = program.uniformSize == 0 ? 0 : uniforms.add(program.uniformData, program.uniformSize);
		draw.instanceX = program.instanceValue[0];
		draw.instanceY = program.instanceValue[1];
		draw.instanceZ = program.instanceValue[2];
		draw.attributeChanges = VkGl.attributeChanges;
		addTextures(draw, program);

		draw.mode = mode;
		draw.count = count;
		draw.instances = instances;
		draw.first = first;
		draw.baseVertex = baseVertex;
		draw.layout = vertexArray.layout();
		int bindings = draw.layout.strides.length;
		draw.buffers = new GlBuffer[bindings];
		draw.versions = new int[bindings];
		draw.offsets = new long[bindings];
		for (int i = 0; i < bindings; i++) {
			GlBuffer buffer = vertexArray.bindingBuffer(i);
			long offset = vertexArray.bindingOffset(i);
			long streamed = buffer.streamed();
			if (streamed != NULL) {
				long kept = buffer.kept();
				if (kept < 0) UploadReads.add(buffer.streamedLength() - offset);
				draw.offsets[i] = kept >= 0 ? kept + offset : keep(streamed + offset, buffer.streamedLength() - offset);
				draw.vertexBytes += buffer.streamedLength() - offset;
			} else {
				draw.buffers[i] = buffer;
				draw.versions[i] = buffer.version;
				draw.offsets[i] = offset;
			}
		}
		if (indices != null) {
			draw.indexSize = indexSize;
			long streamed = indices.streamed();
			if (streamed != NULL) {
				long kept = indices.kept();
				if (kept < 0) UploadReads.add((long) count * indexSize);
				draw.indexOffset = kept >= 0 ? kept + indexOffset : keep(streamed + indexOffset, (long) count * indexSize);
			} else {
				draw.indices = indices;
				draw.indexVersion = indices.version;
				draw.indexOffset = indexOffset;
			}
		}
		draws.add(draw);
	}

	private void addTextures(Draw draw, GlProgram program) {
		int count = program.samplerUnits.length;
		draw.units = program.samplerUnits.clone();
		draw.textures = new GlTexture[count];
		draw.samplerObjects = new SamplerState[count];
		draw.samplers = new long[count];
		draw.textureChanges = new int[count];
		for (int i = 0; i < count; i++) {
			GlslTranslator.Sampler sampler = program.samplers.get(i);
			if (sampler.isBuffer()) {
				fail("it uses buffer textures");
				continue;
			}
			int unit = draw.units[i];
			GlTexture texture = sampler.isArray() ? VkGl.State.textureArray(unit) : sampler.isVolume() ? VkGl.State.textureVolume(unit) : VkGl.State.texture(unit);
			draw.textures[i] = texture;
			if (texture == null) continue;
			if (texture == targetColor || texture == target.depth) fail("it reads the picture");
			// A clear that was held back changes the texture when the draw is made.
			if (texture.pendingClear != null) texture.pendingClear.flushClear();
			draw.samplerObjects[i] = VkGl.State.sampler(unit);
			draw.samplers[i] = texture.sampler(draw.samplerObjects[i]);
			draw.textureChanges[i] = texture.changes;
		}
	}

	// ---- Comparing ----

	/**
	 * What differs between the draws of both lists, or null if they give the same picture. The fog may differ: the game
	 * sets it for all draws, but the HUD is too close for it.
	 */
	public String difference(DrawList other) {
		if (draws.size() != other.draws.size()) return "number of draws";
		if (!vertices.sameAs(other.vertices)) return "vertices";
		for (int i = 0; i < draws.size(); i++) {
			Draw a = draws.get(i);
			Draw b = other.draws.get(i);
			if (a.program != b.program || a.count != b.count) return "kind of draw";
			if (a.program == null) {
				if (a.clearMask != b.clearMask || !a.state.equals(b.state)) return "clearing";
				continue;
			}
			if (!a.state.drawsLike(b.state)) return "state";
			if (!Arrays.equals(a.textures, b.textures)) return "textures";
			if (!Arrays.equals(a.buffers, b.buffers) || !Arrays.equals(a.versions, b.versions)) return "buffers";
			String uniform = a.program.difference(uniforms.address + a.uniforms, other.uniforms.address + b.uniforms);
			if (uniform != null) return uniform;
		}
		return null;
	}

	/**
	 * How far something moved between both lists at most, in the units of the vertices. Only what is drawn to the target
	 * counts, and only draws that both lists have in the same place and size. Infinite if a matrix or an unknown kind of vertices changed.
	 */
	public float movedSince(DrawList other) {
		float moved = 0;
		for (int i = 0; i < Math.min(draws.size(), other.draws.size()); i++) {
			Draw a = draws.get(i);
			Draw b = other.draws.get(i);
			if (a.program == null || !a.onTarget || !b.onTarget || a.program != b.program || a.layout != b.layout || a.count != b.count) continue;
			if (matrixChanged(a, other, b, "ModelViewMat") || matrixChanged(a, other, b, "ProjMat")) return Float.POSITIVE_INFINITY;
			if (a.buffers.length == 0 || a.buffers[0] != null || b.buffers[0] != null || a.vertexBytes != b.vertexBytes) continue;
			long from = vertices.address + a.offsets[0];
			long to = other.vertices.address + b.offsets[0];
			if (equal(from, to, a.vertexBytes)) continue;
			if (a.layout.formats[0] != VK_FORMAT_R32G32B32_SFLOAT || a.layout.offsets[0] != 0 || a.buffers.length > 1) return Float.POSITIVE_INFINITY;
			for (long at = 0; at + 8 <= a.vertexBytes; at += a.layout.stride) {
				moved = Math.max(moved, Math.abs(memGetFloat(from + at) - memGetFloat(to + at)));
				moved = Math.max(moved, Math.abs(memGetFloat(from + at + 4) - memGetFloat(to + at + 4)));
			}
		}
		return moved;
	}

	private boolean matrixChanged(Draw a, DrawList other, Draw b, String name) {
		int offset = a.program.matrixOffset(name);
		return offset >= 0 && !equal(uniforms.address + a.uniforms + offset, other.uniforms.address + b.uniforms + offset, 64);
	}

	private static boolean equal(long a, long b, long size) {
		return memByteBuffer(a, (int) size).mismatch(memByteBuffer(b, (int) size)) < 0;
	}

	// ---- Repeating ----

	/** Joins draws that follow each other and differ only in their vertices. */
	private void join() {
		Draw last = null;
		for (Draw draw : draws) {
			if (!draw.onTarget) continue;
			if (last != null && fits(last, draw)) {
				last.count += draw.count;
				continue;
			}
			last = draw;
			if (draw.hasIndices() && draw.indices != null && draw.indices.quads) last = copyForJoining(draw);
			joined.add(last);
		}
	}

	/** Joining changes the count, and {@link #difference} needs the original one. */
	private static Draw copyForJoining(Draw from) {
		Draw draw = new Draw();
		draw.onTarget = true;
		draw.state = from.state;
		draw.program = from.program;
		draw.uniforms = from.uniforms;
		draw.units = from.units;
		draw.textures = from.textures;
		draw.samplerObjects = from.samplerObjects;
		draw.samplers = from.samplers;
		draw.textureChanges = from.textureChanges;
		draw.instanceX = from.instanceX;
		draw.instanceY = from.instanceY;
		draw.instanceZ = from.instanceZ;
		draw.attributeChanges = from.attributeChanges;
		draw.mode = from.mode;
		draw.count = from.count;
		draw.instances = from.instances;
		draw.first = from.first;
		draw.baseVertex = from.baseVertex;
		draw.layout = from.layout;
		draw.buffers = from.buffers;
		draw.versions = from.versions;
		draw.offsets = from.offsets;
		draw.vertexBytes = from.vertexBytes;
		draw.indexSize = from.indexSize;
		draw.indices = from.indices;
		draw.indexVersion = from.indexVersion;
		draw.indexOffset = from.indexOffset;
		return draw;
	}

	private boolean fits(Draw a, Draw b) {
		if (a.program == null || a.program != b.program || a.mode != GL_TRIANGLES || b.mode != GL_TRIANGLES || a.layout != b.layout) return false;
		if (a.indices == null || a.indices != b.indices || !a.indices.quads || a.indexSize != b.indexSize || a.indexOffset != 0 || b.indexOffset != 0) return false;
		if (a.instances != 1 || b.instances != 1 || a.baseVertex != 0 || b.baseVertex != 0 || a.count % 6 != 0 || b.count % 6 != 0) return false;
		if (a.buffers.length != 1 || a.buffers[0] != null || b.buffers[0] != null) return false;
		if (b.offsets[0] != a.offsets[0] + (long) a.count / 6 * 4 * a.layout.stride) return false;
		if ((long) (a.count + b.count) * a.indexSize > a.indices.size) return false;
		// 16-bit indices reach no further.
		if (a.indexSize == 2 && (a.count + b.count) / 6 * 4 > 65536) return false;
		return a.attributeChanges == b.attributeChanges && a.instanceX == b.instanceX && a.instanceY == b.instanceY && a.instanceZ == b.instanceZ
			&& Arrays.equals(a.textures, b.textures) && Arrays.equals(a.samplers, b.samplers) && Arrays.equals(a.units, b.units) && a.state.drawsLike(b.state)
			&& (a.program.uniformSize == 0 || equal(uniforms.address + a.uniforms, uniforms.address + b.uniforms, a.program.uniformSize));
	}

	/** Whether {@link #repeat} would draw what the code would draw now, as far as the list can tell. */
	public boolean isUsable() {
		if (problem != null || target == null || VkGl.drawFramebuffer != target || target.color != targetColor || target.width() != width || target.height() != height) return false;
		if (!target.complete() || GlPackSession.of(target) != null) return false;
		for (Draw draw : joined) {
			if (draw.program == null) continue;
			if (!draw.program.linked || draw.attributeChanges != VkGl.attributeChanges) return false;
			for (int i = 0; i < draw.textures.length; i++) {
				GlTexture texture = draw.textures[i];
				if (texture == null) continue;
				if (texture.image == null) return false;
				// The recorded code made this picture, and something else has replaced it since.
				if (texture.changes != draw.textureChanges[i] && written.contains(texture)) return false;
			}
			for (int i = 0; i < draw.buffers.length; i++) {
				if (draw.buffers[i] != null && (draw.buffers[i].version != draw.versions[i] || draw.buffers[i].buffer == 0)) return false;
			}
			if (draw.indices != null && (draw.indices.version != draw.indexVersion || draw.indices.buffer == 0)) return false;
		}
		return true;
	}

	/** Draws everything again. The state of OpenGL stays as it is. Only allowed right after {@link #isUsable}. */
	public void repeat() {
		if (joined.isEmpty()) return;
		GlState before = GlState.current();
		GlProgram boundProgram = VkGl.program;
		GlTexture[] units = VkGl.units.clone();
		GlTexture[] arrays = VkGl.arrayUnits.clone();
		GlTexture[] volumes = VkGl.volumeUnits.clone();
		SamplerState[] samplers = VkGl.samplers.clone();
		// Vertices need offsets that are multiples of four, which holds for all of them if it does for the start.
		long stream = 0;
		long streamOffset = 0;
		if (vertices.used > 0) {
			memCopy(vertices.address, Gpu.stream(vertices.used, 16), vertices.used);
			stream = Gpu.streamBuffer();
			streamOffset = Gpu.streamOffset();
		}
		try {
			for (Draw draw : joined) {
				draw.state.apply();
				if (draw.program == null) VkGl.glClear(draw.clearMask);
				else repeat(draw, stream, streamOffset);
			}
		} finally {
			before.apply();
			VkGl.program = boundProgram;
			System.arraycopy(units, 0, VkGl.units, 0, units.length);
			System.arraycopy(arrays, 0, VkGl.arrayUnits, 0, arrays.length);
			System.arraycopy(volumes, 0, VkGl.volumeUnits, 0, volumes.length);
			System.arraycopy(samplers, 0, VkGl.samplers, 0, samplers.length);
		}
	}

	private void repeat(Draw draw, long stream, long streamOffset) {
		GlProgram program = draw.program;
		VkGl.program = program;
		for (int i = 0; i < draw.textures.length; i++) {
			int unit = draw.units[i];
			if (unit < 0 || unit >= VkGl.TEXTURE_UNITS) continue;
			GlslTranslator.Sampler sampler = program.samplers.get(i);
			(sampler.isArray() ? VkGl.arrayUnits : sampler.isVolume() ? VkGl.volumeUnits : VkGl.units)[unit] = draw.textures[i];
			VkGl.samplers[unit] = draw.samplerObjects[i];
		}
		int[] units = program.samplerUnits;
		program.samplerUnits = draw.units;
		program.lend(uniforms.address + draw.uniforms, draw.instanceX, draw.instanceY, draw.instanceZ);
		try {
			if (!Draws.prepare(draw.layout, draw.mode, true)) return;
			for (int i = 0; i < draw.buffers.length; i++) {
				GlBuffer buffer = draw.buffers[i];
				if (buffer == null) Draws.bindVertices(i, stream, streamOffset + draw.offsets[i]);
				else Draws.bindVertices(i, buffer.buffer, buffer.offset + draw.offsets[i]);
			}
			if (!draw.hasIndices()) {
				vkCmdDraw(Gpu.mainCmd(), draw.count, draw.instances, draw.first, 0);
				return;
			}
			long from = draw.indices == null ? streamOffset + draw.indexOffset : draw.indices.offset + draw.indexOffset;
			Draws.bindIndices(draw.indices == null ? stream : draw.indices.buffer, draw.indexSize);
			vkCmdDrawIndexed(Gpu.mainCmd(), draw.count, draw.instances, (int) (from / draw.indexSize), draw.baseVertex, 0);
		} finally {
			program.takeBack();
			program.samplerUnits = units;
		}
	}
}
