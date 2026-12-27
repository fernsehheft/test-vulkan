package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferVertexConsumer;
import com.mojang.blaze3d.vertex.DefaultedVertexConsumer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.fernsehheft.pyroclast.core.entity.QuadSorter;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mc1201.entity.CompactBuffer;
import io.github.fernsehheft.pyroclast.mc1201.entity.FastSorting;
import io.github.fernsehheft.pyroclast.mc1201.entity.QuadMemory;
import io.github.fernsehheft.pyroclast.mc1201.shaders.BlockIdConsumer;
import java.nio.ByteBuffer;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Hides block numbers in light values while a shader pack needs them, and lets whole quads be written at once. */
@Mixin(BufferBuilder.class)
abstract class BufferBuilderMixin extends DefaultedVertexConsumer implements BlockIdConsumer, BufferVertexConsumer, QuadMemory, CompactBuffer {
	@Shadow
	private ByteBuffer buffer;
	@Shadow
	private VertexFormat format;
	@Shadow
	private VertexFormat.Mode mode;
	@Shadow
	private int nextElementByte;
	@Shadow
	private int elementIndex;
	@Shadow
	private int vertices;
	@Shadow
	private boolean building;
	@Shadow
	private int renderedBufferPointer;
	@Shadow
	private Vector3f[] sortingPoints;
	@Shadow
	private VertexSorting sorting;
	@Unique
	private int pyroclast$lightBits;
	@Unique
	private boolean pyroclast$compact;
	@Unique
	private int pyroclast$needed;

	@Override
	public void pyroclast$growSlowly() {
		pyroclast$compact = true;
	}

	@Override
	public int pyroclast$capacity() {
		return buffer.capacity();
	}

	@Override
	public int pyroclast$used() {
		return vertices * format.getVertexSize();
	}

	@Override
	public void pyroclast$free() {
		// The game takes the memory from this allocator, see MemoryTracker.
		if (buffer != null) MemoryUtil.getAllocator(false).free(MemoryUtil.memAddress0(buffer));
		buffer = null;
	}

	@ModifyVariable(method = "ensureCapacity", at = @At("HEAD"), argsOnly = true)
	private int pyroclast$remember(int bytes) {
		pyroclast$needed = bytes;
		return bytes;
	}

	@ModifyArg(method = "ensureCapacity", index = 1, at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/platform/MemoryTracker;resize(Ljava/nio/ByteBuffer;I)Ljava/nio/ByteBuffer;"))
	private int pyroclast$grow(int bytes) {
		int old = buffer.capacity();
		return pyroclast$compact ? Math.min(bytes, Math.max(old * 2, old + pyroclast$needed)) : bytes;
	}

	@Override
	public void pyroclast$setLightBits(int bits) {
		pyroclast$lightBits = bits;
	}

	@Shadow
	private void ensureCapacity(int bytes) {
		throw new AssertionError();
	}

	@Override
	public long pyroclast$reserveQuads(int quads, VertexFormat wanted) {
		if (!building || mode != VertexFormat.Mode.QUADS || format != wanted || elementIndex != 0 || defaultColorSet) return 0;
		// The game always keeps room for one more vertex.
		int size = format.getVertexSize();
		ensureCapacity((quads * 4 + 1) * size);
		long address = MemoryUtil.memAddress0(buffer) + nextElementByte;
		nextElementByte += quads * 4 * size;
		vertices += quads * 4;
		return address;
	}

	@Override
	public int pyroclast$lightBits() {
		return pyroclast$lightBits;
	}

	@ModifyVariable(method = "setQuadSorting", at = @At("HEAD"), argsOnly = true)
	private VertexSorting pyroclast$sortFaster(VertexSorting wanted) {
		return FastSorting.of(wanted);
	}

	@Inject(method = "makeQuadSortingPoints", at = @At("HEAD"), cancellable = true)
	private void pyroclast$readMiddles(CallbackInfoReturnable<Vector3f[]> cir) {
		if (!Shortcut.FAST_MODELS.isEnabled()) return;
		Vector3f[] middles = new Vector3f[vertices / 4];
		int vertex = format.getVertexSize();
		long first = MemoryUtil.memAddress0(buffer) + renderedBufferPointer;
		for (int i = 0; i < middles.length; i++) {
			long opposite = first + 2L * vertex;
			middles[i] = new Vector3f((MemoryUtil.memGetFloat(first) + MemoryUtil.memGetFloat(opposite)) / 2,
				(MemoryUtil.memGetFloat(first + 4) + MemoryUtil.memGetFloat(opposite + 4)) / 2,
				(MemoryUtil.memGetFloat(first + 8) + MemoryUtil.memGetFloat(opposite + 8)) / 2);
			first += 4L * vertex;
		}
		cir.setReturnValue(middles);
	}

	@Inject(method = "putSortedQuadIndices", at = @At("HEAD"), cancellable = true)
	private void pyroclast$writeIndices(VertexFormat.IndexType type, CallbackInfo ci) {
		if (sortingPoints == null || !(sorting instanceof FastSorting)) return;
		QuadSorter.writeIndices(sorting.sort(sortingPoints), MemoryUtil.memAddress0(buffer) + nextElementByte, type == VertexFormat.IndexType.INT);
		ci.cancel();
	}

	@ModifyVariable(method = "vertex(FFFFFFFFFIIFFF)V", at = @At("HEAD"), argsOnly = true, ordinal = 1)
	private int pyroclast$markVertex(int light) {
		return light | pyroclast$lightBits;
	}

	@Override
	public VertexConsumer uv2(int u, int v) {
		return uvShort((short) (u | pyroclast$lightBits & 0xffff), (short) (v | pyroclast$lightBits >>> 16), 2);
	}
}
