package io.github.fernsehheft.pyroclast.mc1201.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.fernsehheft.pyroclast.mc1201.hud.HudParts;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ChatComponent.class)
abstract class ChatComponentMixin {
	@WrapMethod(method = "render")
	private void pyroclast$reuse(GuiGraphics graphics, int ticks, int mouseX, int mouseY, Operation<Void> original) {
		if (!HudParts.begin("chat")) return;
		original.call(graphics, ticks, mouseX, mouseY);
		HudParts.end("chat");
	}
}
