package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import io.github.fernsehheft.pyroclast.mc1201.SectionMeshes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(BufferBuilder.RenderedBuffer.class)
abstract class RenderedBufferMixin implements SectionMeshes.Sided {
	@Unique
	private int[] pyroclast$sides;

	@Override
	public void pyroclast$setSides(int[] sides) {
		pyroclast$sides = sides;
	}

	@Override
	public int[] pyroclast$sides() {
		return pyroclast$sides;
	}
}
