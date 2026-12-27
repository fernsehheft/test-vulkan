package io.github.fernsehheft.pyroclast.mc1201.mixin;

import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Part;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells {@link FrameParts} when entities do their work in a tick. The blocks at the end of the same method count for themselves. */
@Mixin(ClientLevel.class)
abstract class DebugEntitiesMixin {
	@Inject(method = "tickEntities", at = @At("HEAD"))
	private void pyroclast$entitiesBegin(CallbackInfo ci) {
		FrameParts.push(Part.ENTITY_TICKS);
	}

	@Inject(method = "tickEntities", at = @At("RETURN"))
	private void pyroclast$entitiesEnd(CallbackInfo ci) {
		FrameParts.pop();
	}
}
