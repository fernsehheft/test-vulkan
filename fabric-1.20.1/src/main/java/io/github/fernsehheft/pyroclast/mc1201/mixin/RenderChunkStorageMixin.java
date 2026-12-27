package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.fernsehheft.pyroclast.mc1201.SectionSet;
import java.util.LinkedHashSet;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.client.renderer.LevelRenderer$RenderChunkStorage")
abstract class RenderChunkStorageMixin {
	@WrapOperation(method = "<init>", at = @At(value = "NEW", target = "(I)Ljava/util/LinkedHashSet;"))
	private LinkedHashSet<LevelRenderer.RenderChunkInfo> pyroclast$compactSet(int capacity,
			Operation<LinkedHashSet<LevelRenderer.RenderChunkInfo>> original) {
		return new SectionSet(capacity);
	}
}
