package io.github.fernsehheft.pyroclast.mc1201.entity;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;

/** Finds out which entities are drawn only by code of the game. Mods may draw at once instead of filling buffers. */
public final class KnownRenderers {
	private static final Map<Class<?>, Boolean> CLASSES = new IdentityHashMap<>();

	private KnownRenderers() {}

	public static boolean isKnown(Object renderer) {
		if (!isFromGame(renderer.getClass())) return false;
		if (renderer instanceof LivingEntityRenderer<?, ?> living) {
			List<? extends RenderLayer<?, ?>> layers = living.layers;
			for (int i = 0, n = layers.size(); i < n; i++) {
				if (!isFromGame(layers.get(i).getClass())) return false;
			}
		}
		return true;
	}

	public static boolean isFromGame(Class<?> type) {
		return CLASSES.computeIfAbsent(type, t -> t.getName().startsWith("net.minecraft.") || t.getName().startsWith("com.mojang."));
	}
}
