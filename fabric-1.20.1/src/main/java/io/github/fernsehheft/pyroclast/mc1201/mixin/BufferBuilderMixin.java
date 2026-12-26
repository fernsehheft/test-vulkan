package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferVertexConsumer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.mc1201.shaders.BlockIdConsumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Hides block numbers in light values while a shader pack needs them. */
@Mixin(BufferBuilder.class)
abstract class BufferBuilderMixin implements BlockIdConsumer, BufferVertexConsumer {
	@Unique
	private int pyroclast$lightBits;

	@Override
	public void pyroclast$setLightBits(int bits) {
		pyroclast$lightBits = bits;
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
