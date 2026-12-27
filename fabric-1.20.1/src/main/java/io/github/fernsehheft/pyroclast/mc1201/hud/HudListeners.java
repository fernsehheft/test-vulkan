package io.github.fernsehheft.pyroclast.mc1201.hud;

import java.util.IdentityHashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.gui.GuiGraphics;

/** Makes each listener for Fabric's HUD event a part of its own. Only used by code of Fabric API, which may be missing. */
public final class HudListeners {
	private static final Map<HudRenderCallback, String> NAMES = new IdentityHashMap<>();

	private HudListeners() {}

	/** The name of the part, or nothing if the listener has to run in every frame. */
	private static String name(HudRenderCallback listener) {
		String type = listener.getClass().getName();
		// The class of a lambda is made while the game runs, and the mod only has the one around it.
		int lambda = type.indexOf("$$Lambda");
		return HudParts.runsEveryFrame(lambda < 0 ? type : type.substring(0, lambda)) ? "" : "listener " + NAMES.size() + " " + type;
	}

	@SuppressWarnings("unused") // Called from code that HudWeaver changes.
	public static void call(HudRenderCallback listener, GuiGraphics graphics, float partialTick) {
		String name = NAMES.computeIfAbsent(listener, HudListeners::name);
		if (name.isEmpty()) {
			listener.onHudRender(graphics, partialTick);
			return;
		}
		if (!HudParts.begin(name)) return;
		listener.onHudRender(graphics, partialTick);
		HudParts.end(name);
	}
}
