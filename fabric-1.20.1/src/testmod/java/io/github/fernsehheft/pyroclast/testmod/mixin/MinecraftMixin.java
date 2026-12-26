package io.github.fernsehheft.pyroclast.testmod.mixin;

import io.github.fernsehheft.pyroclast.testmod.OpenGlMod;
import io.github.fernsehheft.pyroclast.testmod.TestDriver;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Inject(method = "tick", at = @At("TAIL"))
	private void testmod$tick(CallbackInfo ci) {
		TestDriver.tick((Minecraft) (Object) this);
	}

	@Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;unbindWrite()V"))
	private void testmod$openGl(boolean renderLevel, CallbackInfo ci) {
		OpenGlMod.afterFrame((Minecraft) (Object) this);
	}

	@Inject(method = "runTick", at = @At("TAIL"))
	private void testmod$frame(boolean renderLevel, CallbackInfo ci) {
		TestDriver.frame();
	}
}
