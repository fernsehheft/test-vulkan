package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = RenderSystem.class, remap = false)
public interface RenderSystemAccessor {
	@Accessor(value = "shaderLightDirections", remap = false)
	static Vector3f[] pyroclast$lights() {
		throw new AssertionError();
	}
}
