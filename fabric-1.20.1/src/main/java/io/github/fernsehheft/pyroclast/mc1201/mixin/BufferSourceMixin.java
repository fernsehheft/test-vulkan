package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.mc1201.entity.EntityGroups;
import io.github.fernsehheft.pyroclast.mc1201.entity.GroupingSource;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MultiBufferSource.BufferSource.class)
abstract class BufferSourceMixin implements GroupingSource {
	@Shadow
	@Final
	protected Map<RenderType, BufferBuilder> fixedBuffers;
	@Shadow
	protected Optional<RenderType> lastState;
	@Shadow
	@Final
	protected Set<BufferBuilder> startedBuffers;
	/** Only the source for the world has one. */
	@Unique
	private EntityGroups pyroclast$groups;

	@Shadow
	public abstract void endLastBatch();

	@Override
	public EntityGroups pyroclast$groups() {
		if (pyroclast$groups == null) pyroclast$groups = new EntityGroups();
		return pyroclast$groups;
	}

	@Override
	public boolean pyroclast$hasWaiting() {
		return !startedBuffers.isEmpty();
	}

	@Inject(method = "getBuffer", at = @At("HEAD"), cancellable = true)
	private void pyroclast$collect(RenderType type, CallbackInfoReturnable<VertexConsumer> cir) {
		// The buffers that the game keeps for some types already collect everything.
		if (pyroclast$groups == null || fixedBuffers.containsKey(type) || !pyroclast$groups.accepts(type)) return;
		if (lastState.isPresent()) {
			// A buffer that the game keeps is drawn later anyway. Ending it here would draw the groups for every item with a shadow.
			if (!EntityGroups.learning || !fixedBuffers.containsKey(lastState.get())) endLastBatch();
			else lastState = Optional.empty();
		}
		cir.setReturnValue(pyroclast$groups.buffer(type));
	}

	/** Whether something is in a buffer of the game that it does not keep, and so has to be drawn when it is asked for. */
	@Unique
	private boolean pyroclast$hasOwn() {
		return lastState.isPresent() && !fixedBuffers.containsKey(lastState.get());
	}

	@Inject(method = {"endLastBatch", "endBatch()V"}, at = @At("HEAD"), cancellable = true)
	private void pyroclast$drawGroups(CallbackInfo ci) {
		if (pyroclast$groups == null) return;
		if (!pyroclast$hasOwn() && pyroclast$groups.canWait()) ci.cancel();
		else pyroclast$groups.flush();
	}

	@Inject(method = "endBatch(Lnet/minecraft/client/renderer/RenderType;)V", at = @At("HEAD"), cancellable = true)
	private void pyroclast$drawGroups(RenderType type, CallbackInfo ci) {
		if (pyroclast$groups == null) return;
		if (!fixedBuffers.containsKey(type) && !pyroclast$hasOwn() && pyroclast$groups.canWait()) {
			ci.cancel();
			return;
		}
		pyroclast$groups.beginBufferDraw();
		if (!fixedBuffers.containsKey(type)) pyroclast$groups.flush();
	}

	@Inject(method = "endBatch(Lnet/minecraft/client/renderer/RenderType;)V", at = @At("RETURN"))
	private void pyroclast$drawn(RenderType type, CallbackInfo ci) {
		if (pyroclast$groups != null) pyroclast$groups.endBufferDraw();
	}
}
