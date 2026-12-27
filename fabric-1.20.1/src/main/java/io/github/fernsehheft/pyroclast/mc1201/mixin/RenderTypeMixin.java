package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.entity.GroupedType;
import io.github.fernsehheft.pyroclast.mc1201.entity.RenderTypes;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(RenderType.class)
abstract class RenderTypeMixin implements GroupedType {
	@Unique
	private Grouping pyroclast$grouping;
	@Unique
	private boolean pyroclast$much;

	@Override
	public boolean pyroclast$isMuch() {
		return pyroclast$much;
	}

	@Override
	public void pyroclast$setMuch(boolean much) {
		pyroclast$much = much;
	}

	@Override
	public Grouping pyroclast$grouping() {
		if (pyroclast$grouping == null) pyroclast$grouping = RenderTypes.grouping((RenderType) (Object) this);
		return pyroclast$grouping;
	}
}
