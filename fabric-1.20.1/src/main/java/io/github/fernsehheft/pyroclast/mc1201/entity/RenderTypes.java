package io.github.fernsehheft.pyroclast.mc1201.entity;

import com.mojang.blaze3d.vertex.VertexFormat;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;

public final class RenderTypes {
	/** The shaders of the game. Others may get values that differ between two entities. */
	private static final Set<Object> SHADERS = Collections.newSetFromMap(new IdentityHashMap<>());

	static {
		for (Field field : RenderStateShard.class.getDeclaredFields()) {
			if (!Modifier.isStatic(field.getModifiers()) || field.getType() != RenderStateShard.ShaderStateShard.class) continue;
			try {
				field.setAccessible(true);
				SHADERS.add(field.get(null));
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException(e);
			}
		}
	}

	private RenderTypes() {}

	public static GroupedType.Grouping grouping(RenderType type) {
		if (!(type instanceof RenderType.CompositeRenderType composite)) return GroupedType.Grouping.NONE;
		RenderType.CompositeState state = composite.state;
		if (!SHADERS.contains(state.shaderState)) return GroupedType.Grouping.NONE;
		for (RenderStateShard part : state.states) {
			if (!KnownRenderers.isFromGame(part.getClass())) return GroupedType.Grouping.NONE;
		}
		boolean anyOrder = state.transparencyState == RenderStateShard.NO_TRANSPARENCY && state.depthTestState == RenderStateShard.LEQUAL_DEPTH_TEST
			&& state.writeMaskState == RenderStateShard.COLOR_DEPTH_WRITE && state.outputState == RenderStateShard.MAIN_TARGET
			&& state.colorLogicState == RenderStateShard.NO_COLOR_LOGIC && type.mode() == VertexFormat.Mode.QUADS;
		return anyOrder ? GroupedType.Grouping.ANY_ORDER : GroupedType.Grouping.IN_ORDER;
	}
}
