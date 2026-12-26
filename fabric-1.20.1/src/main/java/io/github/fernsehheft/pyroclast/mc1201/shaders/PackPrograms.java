package io.github.fernsehheft.pyroclast.mc1201.shaders;

import com.mojang.blaze3d.systems.RenderSystem;
import io.github.fernsehheft.pyroclast.core.gl.GlPackSession;
import io.github.fernsehheft.pyroclast.core.shaderpack.PackMacros;
import io.github.fernsehheft.pyroclast.core.shaderpack.ShaderPack;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;

/** Finds the program of a pack for what the game draws. */
final class PackPrograms implements GlPackSession.Game {
	private final boolean clouds;
	private final boolean shadows;

	PackPrograms(ShaderPack pack) {
		clouds = !"off".equals(pack.properties().get("clouds"));
		shadows = pack.dimension(Shaders.dimension()).exact("shadow") != null;
	}

	@Override
	public GlPackSession.Choice choose(int program, Set<String> attributes, boolean blends, boolean depthWrite, boolean batched) {
		ShaderInstance shader = RenderSystem.getShader();
		// Mods can draw with programs that the game does not know.
		String name = shader != null && shader.getId() == program ? shader.getName() : "";
		Shaders.Stage stage = Shaders.stage;
		String result = stage == Shaders.Stage.SHADOW ? shadow(name, attributes, depthWrite, batched) : world(name, stage, attributes, blends, depthWrite, batched);
		if (result == null) return null;
		float alpha = switch (name) {
			case "rendertype_cutout_mipped" -> 0.5f;
			case "rendertype_solid", "rendertype_entity_solid", "rendertype_lines", "position", "position_color" -> -1;
			default -> attributes.contains("UV0") && stage != Shaders.Stage.SKY ? 0.1f : -1;
		};
		return new GlPackSession.Choice(result, alpha, PackMacros.stage(stageName(result)));
	}

	private static String shadow(String name, Set<String> attributes, boolean depthWrite, boolean terrain) {
		if (terrain) {
			return switch (name) {
				case "rendertype_solid" -> "shadow_solid";
				case "rendertype_cutout", "rendertype_cutout_mipped" -> "shadow_cutout";
				default -> "shadow_water";
			};
		}
		return switch (name) {
			case "rendertype_solid", "rendertype_cutout", "rendertype_cutout_mipped", "rendertype_translucent_moving_block", "rendertype_end_portal", "rendertype_end_gateway" -> "shadow_block";
			case "rendertype_entity_shadow", "rendertype_eyes", "rendertype_energy_swirl", "rendertype_crumbling" -> null;
			default -> attributes.contains("UV1") && depthWrite ? "shadow_entities" : null;
		};
	}

	private String world(String name, Shaders.Stage stage, Set<String> attributes, boolean blends, boolean depthWrite, boolean terrain) {
		boolean textured = attributes.contains("UV0");
		if (terrain) {
			return switch (name) {
				case "rendertype_solid" -> "gbuffers_terrain_solid";
				case "rendertype_cutout", "rendertype_cutout_mipped" -> "gbuffers_terrain_cutout";
				default -> "gbuffers_water";
			};
		}
		switch (stage) {
			case SKY -> {
				return textured ? "gbuffers_skytextured" : "gbuffers_skybasic";
			}
			case CLOUDS -> {
				return clouds ? "gbuffers_clouds" : null;
			}
			case WEATHER -> {
				return "gbuffers_weather";
			}
			case BORDER -> {
				return "gbuffers_textured";
			}
			default -> {}
		}
		String result = switch (name) {
			case "rendertype_solid", "rendertype_cutout", "rendertype_cutout_mipped", "rendertype_end_portal", "rendertype_end_gateway" -> "gbuffers_block";
			case "rendertype_translucent", "rendertype_translucent_moving_block", "rendertype_tripwire" -> "gbuffers_block_translucent";
			case "rendertype_eyes", "rendertype_energy_swirl" -> "gbuffers_spidereyes";
			case "rendertype_beacon_beam" -> "gbuffers_beaconbeam";
			case "rendertype_armor_glint", "rendertype_armor_entity_glint", "rendertype_glint", "rendertype_glint_direct", "rendertype_glint_translucent",
				"rendertype_entity_glint", "rendertype_entity_glint_direct" -> "gbuffers_armor_glint";
			case "rendertype_crumbling" -> "gbuffers_damagedblock";
			case "rendertype_lightning" -> "gbuffers_lightning";
			case "rendertype_lines" -> "gbuffers_line";
			case "particle" -> blends ? "gbuffers_particles_translucent" : "gbuffers_particles";
			// Real shadows replace the dark spots under entities.
			case "rendertype_entity_shadow" -> shadows ? null : "gbuffers_entities_translucent";
			// It only hides water inside of boats.
			case "rendertype_water_mask" -> "gbuffers_basic";
			default -> attributes.contains("UV1") || name.startsWith("rendertype_text") && textured ? blends ? "gbuffers_entities_translucent" : "gbuffers_entities"
				: !textured ? "gbuffers_basic" : attributes.contains("UV2") ? "gbuffers_textured_lit" : "gbuffers_textured";
		};
		boolean solid = result != null && (result.startsWith("gbuffers_entities") || result.startsWith("gbuffers_block"));
		return stage == Shaders.Stage.HAND && solid ? "gbuffers_hand" : result;
	}

	private static String stageName(String program) {
		return switch (program) {
			case "gbuffers_terrain_solid" -> "TERRAIN_SOLID";
			case "gbuffers_terrain_cutout" -> "TERRAIN_CUTOUT";
			case "gbuffers_water" -> "TERRAIN_TRANSLUCENT";
			case "gbuffers_skybasic", "gbuffers_skytextured" -> "SKY";
			case "gbuffers_clouds" -> "CLOUDS";
			case "gbuffers_weather" -> "RAIN_SNOW";
			case "gbuffers_hand" -> "HAND_SOLID";
			case "gbuffers_block" -> "BLOCK_ENTITIES";
			case "gbuffers_line" -> "OUTLINE";
			case "gbuffers_damagedblock" -> "DESTROY";
			default -> program.startsWith("gbuffers_particles") ? "PARTICLES" : program.startsWith("gbuffers_entities") ? "ENTITIES" : "NONE";
		};
	}

	@Override
	public int texture(String id) {
		ResourceLocation location = ResourceLocation.tryParse(id);
		if (location == null) return 0;
		AbstractTexture texture = Minecraft.getInstance().getTextureManager().getTexture(location, null);
		return texture == null ? 0 : texture.getId();
	}

	@Override
	public int lightmap() {
		return Minecraft.getInstance().gameRenderer.lightTexture().lightTexture.getId();
	}
}
