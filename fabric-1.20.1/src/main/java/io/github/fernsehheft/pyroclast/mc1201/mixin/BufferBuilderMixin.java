package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferVertexConsumer;
import com.mojang.blaze3d.vertex.DefaultedVertexConsumer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.fernsehheft.pyroclast.mc1201.entity.CompactBuffer;
import io.github.fernsehheft.pyroclast.mc1201.entity.QuadMemory;
import io.github.fernsehheft.pyroclast.mc1201.shaders.BlockIdConsumer;
import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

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

	@ModifyVariable(method = "vertex(FFFFFFFFFIIFFF)V", at = @At("HEAD"), argsOnly = true, ordinal = 1)
	private int pyroclast$markVertex(int light) {
		return light | pyroclast$lightBits;
	}

	@Override
	public VertexConsumer uv2(int u, int v) {
		return uvShort((short) (u | pyroclast$lightBits & 0xffff), (short) (v | pyroclast$lightBits >>> 16), 2);
	}
}
