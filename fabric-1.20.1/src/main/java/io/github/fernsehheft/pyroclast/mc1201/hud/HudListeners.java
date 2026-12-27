package io.github.fernsehheft.pyroclast.mc1201.hud;

import java.util.IdentityHashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.gui.GuiGraphics;

/** Makes each listener for Fabric's HUD event a part of its own. Only used by code of Fabric API, which may be missing. */
public final class HudListeners {
	private static final Map<HudRenderCallback, String> NAMES = new IdentityHashMap<>();

	private HudListeners() {}

	@SuppressWarnings("unused") // Called from code that HudWeaver changes.
	public static void call(HudRenderCallback listener, GuiGraphics graphics, float partialTick) {
		String name = NAMES.computeIfAbsent(listener, l -> "listener " + NAMES.size() + " " + l.getClass().getName());
		if (!HudParts.begin(name)) return;
		listener.onHudRender(graphics, partialTick);
		HudParts.end(name);
	}
}
