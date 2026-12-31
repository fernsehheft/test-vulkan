package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.*;

import io.github.fernsehheft.pyroclast.core.shaderpack.GameGlue;
import io.github.fernsehheft.pyroclast.core.shaderpack.GlslTransformer;
import io.github.fernsehheft.pyroclast.core.shaderpack.Glue;
import io.github.fernsehheft.pyroclast.core.shaderpack.GpuProgram;
import io.github.fernsehheft.pyroclast.core.shaderpack.PackRenderer;
import io.github.fernsehheft.pyroclast.core.shaderpack.ShaderPack;
import io.github.fernsehheft.pyroclast.core.shaderpack.UniformValues;
import io.github.fernsehheft.pyroclast.core.shaderpack.Upscaling;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

/**
 * Draws the world with a shader pack. Between {@link #begin} and {@link #finish}, everything that is drawn to the
 * framebuffer that was bound at the beginning goes to the programs of the pack instead of the bound OpenGL program.
 */
public final class GlPackSession {
	/**
	 * The program of a pack for a draw call.
	 *
	 * @param alphaReference pixels with less alpha are left out; -1 for none
	 * @param stage          see {@link io.github.fernsehheft.pyroclast.core.shaderpack.PackMacros#stage}
	 */
	public record Choice(String program, float alphaReference, int stage) {}

	/** What only the game knows. */
	public interface Game {
		/**
		 * @param program    the bound OpenGL program
		 * @param attributes names of the vertex attributes
		 * @param batched    whether the draw covers many sections of terrain
		 * @return null to leave the draw out
		 */
		Choice choose(int program, Set<String> attributes, boolean blends, boolean depthWrite, boolean batched);

		/** @return the OpenGL name of a texture, or 0 */
		int texture(String id);

		/** @return the OpenGL name of the texture with the light levels */
		int lightmap();
	}

	private record Key(String program, int glProgram, int layout, boolean batched, boolean shadow) {}

	private record Draw(GpuProgram program, GpuProgram.VertexInput input) {}

	private static final int VALUES_SIZE = 3 * 64 + 32;
	private static final String COMMON = """
		layout(@pyro_values@, std140) uniform pyro_Values {
		    mat4 pyro_ModelView;
		    mat4 pyro_Projection;
		    mat4 pyro_TextureMatrix0;
		    vec4 pyro_ColorModulator;
		    vec2 pyro_ScreenSize;
		    float pyro_LineWidth;
		};
		#define pyro_inLineWidth pyro_LineWidth
		""";
	private static final String OFFSETS = """
		layout(@pyro_offsets@, std430) readonly buffer pyro_Offsets { float pyro_offsets[]; };
		vec3 pyro_offset() { return vec3(pyro_offsets[gl_InstanceIndex * 3], pyro_offsets[gl_InstanceIndex * 3 + 1], pyro_offsets[gl_InstanceIndex * 3 + 2]); }
		""";
	private static final float[] NO_ENTITY_COLOR = new float[4];

	private static GlPackSession current;

	private final class World {
		final PackRenderer renderer;
		final Map<Key, Draw> draws = new HashMap<>();

		World(String dimension) {
			renderer = new PackRenderer(Gpu.context(), Gpu.commands(), Gpu.shaders(), Gpu.pipelineCache(), pack, dimension, values, GlPackSession.this::gameTexture);
		}
	}

	public final ShaderPack pack;
	public final UniformValues values = new UniformValues();
	private final Game game;
	private final Map<String, World> worlds = new HashMap<>();
	private final Binder binder = new Binder();
	private final int[] ids = {-1, -1, -1, 0};
	private World world;
	private GlFramebuffer target;

	// The draw that is being prepared.
	private Draw draw;
	private Choice choice;
	private GpuProgram.State state;
	private long valuesBuffer;
	private long valuesOffset;
	private long offsetsBuffer;
	private long offsetsOffset;

	public GlPackSession(ShaderPack pack, Game game) {
		this.pack = pack;
		this.game = game;
	}

	/** Compiles the passes for a dimension. Throws a ShaderPackException if the pack does not work. */
	public void prepare(String dimension) {
		world(dimension).renderer.compilePasses();
	}

	private World world(String dimension) {
		return worlds.computeIfAbsent(dimension, World::new);
	}

	private GpuProgram.Sampled gameTexture(String id) {
		boolean light = id.startsWith("minecraft:dynamic/lightmap") || id.startsWith("minecraft:dynamic/light_map");
		return sampled(VkGl.TEXTURES.get(light ? game.lightmap() : game.texture(id)));
	}

	private static GpuProgram.Sampled sampled(GlTexture texture) {
		if (texture == null || texture.image == null) return null;
		texture.useAsSampled();
		return new GpuProgram.Sampled(texture.view, texture.sampler(null), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
	}

	// ---- frame ----

	public static boolean isDrawing() {
		return current != null;
	}

	/** Ends the rendering of the pack, because something else has to happen on the command buffer. */
	static void endScope() {
		if (current != null) current.world.renderer.endScope();
	}

	/** The session that has to draw to a framebuffer, or null. */
	static GlPackSession of(GlFramebuffer framebuffer) {
		return current != null && current.target == framebuffer && current.world.renderer.isDrawing() ? current : null;
	}

	/** The renderer, ready for the next step of the frame. */
	public PackRenderer step() {
		RenderPasses.end();
		return world.renderer;
	}

	/**
	 * Starts a frame. The game's values and matrices are set in {@link #values}.
	 *
	 * @return false if this frame has to do without the pack, because the bound framebuffer has no image
	 */
	public boolean begin(String dimension, Upscaling upscaling, double seconds, float skyAngle, float red, float green, float blue) {
		World next = world(dimension);
		RenderPasses.end();
		GlFramebuffer bound = VkGl.State.framebuffer();
		// Some mods leave another framebuffer bound for a frame. What is drawn then is lost in OpenGL, too.
		if (bound.color == null || !bound.complete()) return false;
		target = bound;
		next.renderer.begin(target.width(), target.height(), upscaling, seconds, skyAngle, new float[] {red, green, blue, 1});
		world = next;
		current = this;
		return true;
	}

	/** Runs the last passes and puts the picture where the game expects it. */
	public void finish() {
		World done = world;
		// The image cannot change its state while the pack is still rendering.
		RenderPasses.end();
		stop();
		target.flushClear();
		target.color.useAsAttachment();
		done.renderer.finish(target.color.image, target.color.attachmentView(0, 0));
		Draws.forgetState();
	}

	private void stop() {
		if (current == this) current = null;
		world = null;
		Draws.forgetState();
	}

	/** Gives up in the middle of a frame, and frees everything. */
	public void close() {
		if (current == this) world.renderer.endScope();
		stop();
		worlds.values().forEach(w -> w.renderer.close());
		worlds.clear();
	}

	// ---- draws ----

	/**
	 * Decides how to draw with the current OpenGL state. The rest follows when the vertices are known.
	 *
	 * @return false if the pack does not draw this
	 */
	boolean prepare(GlProgram program, VertexLayout layout, int mode, boolean batched) {
		Set<String> names = new LinkedHashSet<>();
		for (GlslTranslator.Attribute a : program.attributes) {
			if (a.location() < layout.formats.length && layout.formats[a.location()] != VK_FORMAT_UNDEFINED && layout.bindings[a.location()] == 0) names.add(a.name());
		}
		if (!names.contains("Position")) return false;
		long blend = VkGl.State.blendKey();
		choice = game.choose(program.name, names, blend != 0, VkGl.State.depthWrite(), batched);
		if (choice == null) return false;
		Key key = new Key(choice.program, program.name, layout.id, batched, world.renderer.isShadow());
		draw = world.draws.get(key);
		if (draw == null) world.draws.put(key, draw = create(choice.program, program, layout, names, batched));
		if (draw.program == null) return false;

		boolean bias = VkGl.State.depthBias();
		state = new GpuProgram.State(draw.input, Pipelines.topology(mode), VkGl.State.cullMode() != VK_CULL_MODE_NONE, VkGl.State.depthTest(), VkGl.State.depthWrite(),
			VkGl.State.compareOp(), bias ? VkGl.State.biasUnits() : 0, bias ? VkGl.State.biasFactor() : 0,
			blend == 0 ? null : Pipelines.unpackBlend(blend), VkGl.State.colorMask(), VkGl.State.wireframe());
		// Transitions of images and buffer writes have to come before rendering starts.
		for (int unit : program.samplerUnits) {
			GlTexture texture = VkGl.State.texture(unit);
			if (texture != null && texture.image != null && !target.uses(texture)) texture.useAsSampled();
		}
		sampled(VkGl.TEXTURES.get(game.lightmap()));
		RenderPasses.leave();

		long address = Gpu.stream(VALUES_SIZE, Gpu.context().uniformAlignment);
		valuesBuffer = Gpu.streamBuffer();
		valuesOffset = Gpu.streamOffset();
		matrix(program, "ModelViewMat", address);
		matrix(program, "ProjMat", address + 64);
		matrix(program, "TextureMat", address + 128);
		int color = program.location("ColorModulator");
		if (color >= 0) program.read(color, address + 192);
		else for (int i = 0; i < 4; i++) memPutFloat(address + 192 + 4L * i, 1);
		memPutFloat(address + 208, target.width());
		memPutFloat(address + 212, target.height());
		memPutFloat(address + 216, 1);
		int width = program.location("LineWidth");
		if (width >= 0) program.read(width, address + 216);
		return true;
	}

	private static void matrix(GlProgram program, String name, long address) {
		int location = program.location(name);
		if (location >= 0) {
			program.read(location, address);
			return;
		}
		for (int i = 0; i < 16; i++) memPutFloat(address + 4L * i, i % 5 == 0 ? 1 : 0);
	}

	private Draw create(String name, GlProgram program, VertexLayout layout, Set<String> names, boolean batched) {
		StringBuilder inputs = new StringBuilder();
		List<Integer> attributes = new ArrayList<>();
		int texture = 0;
		int position = 0;
		for (GlslTranslator.Attribute a : program.attributes) {
			if (!names.contains(a.name())) continue;
			int format = layout.formats[a.location()];
			String input = GameGlue.input(a.location(), a.name(), VertexLayout.kind(format));
			if (input == null) continue;
			attributes.addAll(List.of(a.location(), format, layout.offsets[a.location()]));
			inputs.append(input);
			if (a.name().equals("UV0")) texture = layout.offsets[a.location()];
			if (a.name().equals("Position")) position = layout.offsets[a.location()];
		}
		List<Glue.Buffer> buffers = new ArrayList<>(List.of(new Glue.Buffer("pyro_values", Glue.BufferKind.UNIFORM)));
		if (batched) {
			buffers.add(new Glue.Buffer("pyro_offsets", Glue.BufferKind.STORAGE));
			inputs.append(OFFSETS);
		}
		boolean lines = program.location("LineWidth") >= 0 && names.contains("Normal") && world.renderer.dimension.exact("gbuffers_line") == null;
		// All formats of the game with a texture and a normal are for quads.
		boolean quads = names.contains("UV0") && names.contains("Normal") && layout.stride % 4 == 0;
		String id = "gl" + layout.id + "-" + String.join("", names) + (batched ? "-sections" : "");
		Glue glue = new GameGlue(id, COMMON, buffers, inputs.toString(), names, batched ? "pyro_inPosition + pyro_offset()" : "pyro_inPosition", batched, lines, quads,
			layout.stride, position, texture, program.samplerUnit("Sampler1") >= 0).create();
		return new Draw(world.renderer.geometry(name, glue), new GpuProgram.VertexInput(layout.stride, attributes));
	}

	/** The offsets of the sections of a batch. */
	void offsets(long buffer, long offset) {
		offsetsBuffer = buffer;
		offsetsOffset = offset;
	}

	/** Binds everything but the index buffer. */
	void bind(GlProgram program, long vertices, long offset) {
		binder.program = program;
		binder.vertices = vertices;
		world.renderer.use(draw.program, state, binder);
		ids[3] = choice.stage;
		float alpha = draw.program.alphaReference != null ? draw.program.alphaReference : choice.alphaReference;
		draw.program.push(world.renderer.cmd(), NO_ENTITY_COLOR, ids, alpha, (int) (offset / 4));
		try (MemoryStack stack = MemoryStack.stackPush()) {
			vkCmdBindVertexBuffers(world.renderer.cmd(), 0, stack.longs(vertices), stack.longs(offset));
		}
	}

	private final class Binder implements GpuProgram.Binder {
		GlProgram program;
		long vertices;

		@Override
		public void buffer(GlslTransformer.Resource resource, VkWriteDescriptorSet write, MemoryStack stack) {
			VkDescriptorBufferInfo.Buffer info = VkDescriptorBufferInfo.calloc(1, stack);
			switch (resource.name()) {
				case "pyro_values" -> info.buffer(valuesBuffer).offset(valuesOffset).range(VALUES_SIZE);
				case "pyro_offsets" -> info.buffer(offsetsBuffer).offset(offsetsOffset).range(VK_WHOLE_SIZE);
				default -> info.buffer(vertices).range(VK_WHOLE_SIZE);
			}
			write.pBufferInfo(info);
		}

		@Override
		public GpuProgram.Sampled texture(String name) {
			return switch (name) {
				case "gtexture", "texture", "tex", "gtex", "u_MainSampler" -> bound("Sampler0");
				case "Sampler1", "iris_overlay" -> bound("Sampler1");
				case "lightmap" -> sampled(VkGl.TEXTURES.get(game.lightmap()));
				default -> null;
			};
		}

		private GpuProgram.Sampled bound(String sampler) {
			GlTexture texture = VkGl.State.texture(program.samplerUnit(sampler));
			if (texture == null || target.uses(texture)) return null;
			GpuProgram.Sampled result = sampled(texture);
			float bias = world.renderer.mipBias();
			return result == null || bias == 0 ? result : new GpuProgram.Sampled(result.view(), texture.sampler(bias), result.layout());
		}
	}
}
