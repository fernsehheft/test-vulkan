package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts;
import io.github.fernsehheft.pyroclast.mc1201.debug.FrameParts.Part;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.util.profiling.ProfilerFiller;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The game names the parts of the level for its own profiler, which also tells {@link FrameParts} where they begin. */
@Mixin(LevelRenderer.class)
abstract class DebugLevelMixin {
	@Inject(method = "renderLevel", at = @At("HEAD"))
	private void pyroclast$levelBegins(CallbackInfo ci) {
		FrameParts.push(Part.OTHER);
	}

	@Inject(method = "renderLevel", at = @At("RETURN"))
	private void pyroclast$levelEnds(CallbackInfo ci) {
		FrameParts.pop();
	}

	@WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V"), require = 0)
	private void pyroclast$partBegins(ProfilerFiller profiler, String name, Operation<Void> original) {
		original.call(profiler, name);
		FrameParts.change(switch (name) {
			case "terrain_setup", "compilechunks", "terrain", "translucent", "string" -> Part.TERRAIN;
			case "entities" -> Part.ENTITIES;
			case "blockentities" -> Part.BLOCK_ENTITIES;
			case "particles", "weather" -> Part.PARTICLES;
			default -> Part.OTHER;
		});
	}
}
