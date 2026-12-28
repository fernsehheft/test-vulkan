package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferVertexConsumer;
import com.mojang.blaze3d.vertex.DefaultedVertexConsumer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.fernsehheft.pyroclast.core.entity.QuadSorter;
import io.github.fernsehheft.pyroclast.core.entity.QuadWriter;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mc1201.entity.CompactBuffer;
import io.github.fernsehheft.pyroclast.mc1201.entity.FastSorting;
import io.github.fernsehheft.pyroclast.mc1201.entity.QuadMemory;
import io.github.fernsehheft.pyroclast.mc1201.entity.VertexPlan;
import io.github.fernsehheft.pyroclast.mc1201.shaders.BlockIdConsumer;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Vec3i;
import org.joml.Math;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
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
	@Shadow
	private VertexFormatElement currentElement;
	@Shadow
	private boolean fastFormat;
	@Shadow
	private boolean fullFormat;
	/** How to write single values fast, or null to leave it to the game. */
	@Unique
	private VertexPlan pyroclast$plan;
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
		return pyroclast$compact ? java.lang.Math.min(bytes, java.lang.Math.max(old * 2, old + pyroclast$needed)) : bytes;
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

	// ---- Single values. Each method does the same as the game's, but looks nothing up again. ----

	@Inject(method = "begin", at = @At("TAIL"))
	private void pyroclast$choosePlan(VertexFormat.Mode mode, VertexFormat format, CallbackInfo ci) {
		// Mods have buffers of their own that do something else with the values.
		pyroclast$plan = Shortcut.FAST_MODELS.isEnabled() && (Object) getClass() == BufferBuilder.class ? VertexPlan.of(format) : null;
	}

	/**
	 * Whether the next value is of this kind and surely fits. If not, the game's code takes it, ignores it or complains.
	 * It is too much for the buffer if a mod writes vertices without ending them.
	 */
	@Unique
	private boolean pyroclast$expects(byte kind) {
		return pyroclast$plan != null && currentElement != null && pyroclast$plan.kinds[elementIndex] == kind && nextElementByte <= buffer.capacity() - VertexPlan.LONGEST;
	}

	@Unique
	private long pyroclast$address() {
		return MemoryUtil.memAddress0(buffer) + nextElementByte;
	}

	@Unique
	private VertexConsumer pyroclast$next() {
		VertexPlan plan = pyroclast$plan;
		int element = elementIndex;
		int next = plan.next[element];
		nextElementByte += plan.advance[element];
		elementIndex = next;
		currentElement = plan.elements[next];
		if (defaultColorSet && currentElement.getUsage() == VertexFormatElement.Usage.COLOR) BufferVertexConsumer.super.color(defaultR, defaultG, defaultB, defaultA);
		return this;
	}

	@Unique
	private VertexConsumer pyroclast$position(float x, float y, float z) {
		long to = pyroclast$address();
		MemoryUtil.memPutFloat(to, x);
		MemoryUtil.memPutFloat(to + 4, y);
		MemoryUtil.memPutFloat(to + 8, z);
		return pyroclast$next();
	}

	@Override
	public VertexConsumer vertex(double x, double y, double z) {
		if (!pyroclast$expects(VertexPlan.POSITION)) return BufferVertexConsumer.super.vertex(x, y, z);
		return pyroclast$position((float) x, (float) y, (float) z);
	}

	@Override
	public VertexConsumer vertex(Matrix4f pose, float x, float y, float z) {
		if (!pyroclast$expects(VertexPlan.POSITION)) return BufferVertexConsumer.super.vertex(pose, x, y, z);
		return pyroclast$position(Math.fma(pose.m00(), x, Math.fma(pose.m10(), y, Math.fma(pose.m20(), z, pose.m30()))),
			Math.fma(pose.m01(), x, Math.fma(pose.m11(), y, Math.fma(pose.m21(), z, pose.m31()))),
			Math.fma(pose.m02(), x, Math.fma(pose.m12(), y, Math.fma(pose.m22(), z, pose.m32()))));
	}

	@Override
	public VertexConsumer color(float red, float green, float blue, float alpha) {
		if (defaultColorSet || !pyroclast$expects(VertexPlan.COLOR)) return BufferVertexConsumer.super.color(red, green, blue, alpha);
		MemoryUtil.memPutInt(pyroclast$address(), QuadWriter.packColor(red, green, blue, alpha));
		return pyroclast$next();
	}

	@Inject(method = "color(IIII)Lcom/mojang/blaze3d/vertex/VertexConsumer;", at = @At("HEAD"), cancellable = true)
	private void pyroclast$color(int red, int green, int blue, int alpha, CallbackInfoReturnable<VertexConsumer> cir) {
		if (defaultColorSet || !pyroclast$expects(VertexPlan.COLOR)) return;
		MemoryUtil.memPutInt(pyroclast$address(), red & 0xff | (green & 0xff) << 8 | (blue & 0xff) << 16 | alpha << 24);
		cir.setReturnValue(pyroclast$next());
	}

	@Override
	public VertexConsumer uv(float u, float v) {
		if (!pyroclast$expects(VertexPlan.TEXTURE)) return BufferVertexConsumer.super.uv(u, v);
		long to = pyroclast$address();
		MemoryUtil.memPutFloat(to, u);
		MemoryUtil.memPutFloat(to + 4, v);
		return pyroclast$next();
	}

	@Override
	public VertexConsumer uvShort(short u, short v, int index) {
		if (index != 1 && index != 2 || !pyroclast$expects(index == 1 ? VertexPlan.OVERLAY : VertexPlan.LIGHT)) return BufferVertexConsumer.super.uvShort(u, v, index);
		MemoryUtil.memPutInt(pyroclast$address(), u & 0xffff | v << 16);
		return pyroclast$next();
	}

	@Override
	public VertexConsumer normal(float x, float y, float z) {
		if (!pyroclast$expects(VertexPlan.NORMAL)) return BufferVertexConsumer.super.normal(x, y, z);
		MemoryUtil.memPutInt(pyroclast$address(), QuadWriter.packNormal(x, y, z));
		return pyroclast$next();
	}

	@Override
	public VertexConsumer normal(Matrix3f pose, float x, float y, float z) {
		return normal(Math.fma(pose.m00(), x, Math.fma(pose.m10(), y, pose.m20() * z)), Math.fma(pose.m01(), x, Math.fma(pose.m11(), y, pose.m21() * z)),
			Math.fma(pose.m02(), x, Math.fma(pose.m12(), y, pose.m22() * z)));
	}

	/** A quad of a block or item model. */
	@Override
	public void putBulkData(PoseStack.Pose pose, BakedQuad quad, float[] brightness, float red, float green, float blue, int[] lights, int overlay, boolean ownColors) {
		int[] corners = quad.getVertices();
		long to = pyroclast$plan != null && fastFormat && corners.length == 32 ? pyroclast$reserveQuads(1, format) : 0;
		if (to == 0) {
			BufferVertexConsumer.super.putBulkData(pose, quad, brightness, red, green, blue, lights, overlay, ownColors);
			return;
		}
		Vec3i side = quad.getDirection().getNormal();
		QuadWriter.block(to, fullFormat, pose.pose(), pose.normal(), corners, side.getX(), side.getY(), side.getZ(), brightness, red, green, blue, lights, overlay,
			pyroclast$lightBits, ownColors);
	}

	@Override
	public VertexConsumer uv2(int u, int v) {
		return uvShort((short) (u | pyroclast$lightBits & 0xffff), (short) (v | pyroclast$lightBits >>> 16), 2);
	}
}
