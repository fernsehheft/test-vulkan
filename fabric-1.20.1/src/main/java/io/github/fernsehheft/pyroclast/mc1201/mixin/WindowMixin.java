package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.mojang.blaze3d.platform.Window;
import io.github.fernsehheft.pyroclast.core.gl.VkGl;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import net.fabricmc.loader.api.FabricLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Window.class)
abstract class WindowMixin {
	@Inject(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;setBootErrorCallback()V"))
	private void pyroclast$prepare(CallbackInfo ci) {
		VkGl.setCacheDirectory(FabricLoader.getInstance().getGameDir().resolve(".pyroclast"));
		EngineOptions.load(FabricLoader.getInstance().getConfigDir());
	}
}
