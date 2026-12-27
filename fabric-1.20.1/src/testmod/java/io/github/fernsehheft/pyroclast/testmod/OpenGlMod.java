package io.github.fernsehheft.pyroclast.testmod;

import static org.lwjgl.opengl.GL33C.*;

import com.mojang.blaze3d.pipeline.RenderTarget;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.ARBInstancedArrays;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws like a mod that calls OpenGL itself. It works the same with the original renderer, so the pictures can be
 * compared. Every tile shows another group of functions.
 */
public final class OpenGlMod {
	private static final Logger LOGGER = LoggerFactory.getLogger("testmod");
	private static final String VERTEX = """
		#version 150 core
		in vec2 Position;
		in vec4 Color;
		in vec2 Shift;
		uniform vec4 Area;
		layout(std140) uniform Tint {
			vec4 tint;
			float strength;
		};
		out vec2 uv;
		out vec4 color;
		void main() {
			gl_Position = vec4(Area.xy + (Position + Shift) * Area.zw, 0.0, 1.0);
			uv = Position;
			color = mix(Color, tint, strength);
		}
		""";
	private static final String FRAGMENT = """
		#version 150 core
		uniform sampler2D Picture;
		uniform float Alpha;
		uniform float Level;
		in vec2 uv;
		in vec4 color;
		out vec4 result;
		void main() {
			result = vec4(textureLod(Picture, uv, Level).rgb, Alpha) * color;
		}
		""";
	private static final String FEEDBACK = """
		#version 150 core
		in vec4 Value;
		out vec4 moved;
		out float sum;
		void main() {
			moved = Value * 2.0 + vec4(gl_VertexID);
			sum = Value.x + Value.y;
		}
		""";

	private static final String TEXELS_VERTEX = """
		#version 150 core
		uniform samplerBuffer Corners;
		void main() {
			gl_Position = vec4(texelFetch(Corners, gl_VertexID).xy, 0.0, 1.0);
		}
		""";
	private static final String TEXELS_FRAGMENT = """
		#version 150 core
		uniform usamplerBuffer Values;
		out vec4 result;
		void main() {
			result = vec4(texelFetch(Values, int(gl_FragCoord.x))) / 255.0;
		}
		""";

	private static final String NAMED_VERTEX = """
		#version 150
		in vec2 Corner;
		in vec4 Tone;
		out vec4 tone;
		void main() {
			tone = Tone;
			gl_Position = vec4(Corner, 0.0, 1.0);
		}
		""";
	private static final String NAMED_FRAGMENT = """
		#version 150
		in vec4 tone;
		out vec4 color;
		void main() {
			color = tone;
		}
		""";
	private static final String LAYERS_VERTEX = """
		#version 150 core
		void main() {
			gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
		}
		""";
	private static final String LAYERS_FRAGMENT = """
		#version 150 core
		#ifdef NEVER_DEFINED
		uniform sampler3D Unused;
		#endif
		uniform sampler2DArray Layers;
		out vec4 result;
		void main() {
			result = vec4(texture(Layers, vec3(1.25, 0.5, 0.0)).rgb + texelFetch(Layers, ivec3(0, 0, 1), 0).rgb, 1.0);
		}
		""";

	private static final String VOLUME_VERTEX = """
		#version 150 core
		in vec4 Tone;
		in ivec2 Shift;
		in vec4 Unset;
		flat out vec4 tone;
		void main() {
			tone = vec4(Tone.x, float(Shift.y) / 10.0, Unset.x, Unset.w);
			gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
		}
		""";
	private static final String VOLUME_FRAGMENT = """
		#version 150 core
		uniform sampler3D Volume;
		uniform float Depth;
		flat in vec4 tone;
		out vec4 result;
		void main() {
			result = Depth < 0.0 ? tone : texture(Volume, vec3(0.5, 0.5, Depth));
		}
		""";

	static boolean active;
	/** How many frames this has drawn in. */
	static int frames;
	private static boolean checked;
	private static int program;
	private static int vertexArray;
	private static int vertices;
	private static int shifts;
	private static int bytes;
	private static int picture;
	private static int packed;
	private static int offscreen;
	private static int offscreenColor;
	private static int offscreenDepth;
	private static int tint;
	private static int area;
	private static int alpha;
	private static int level;

	private OpenGlMod() {}

	/** After everything else in the frame. */
	public static void afterFrame(Minecraft mc) {
		if (!active) return;
		frames++;
		int oldProgram = glGetInteger(GL_CURRENT_PROGRAM);
		int oldArray = glGetInteger(GL_VERTEX_ARRAY_BINDING);
		int oldTexture = glGetInteger(GL_ACTIVE_TEXTURE);
		glActiveTexture(GL_TEXTURE0);
		int oldPicture = glGetInteger(GL_TEXTURE_BINDING_2D);
		boolean oldDepth = glIsEnabled(GL_DEPTH_TEST);
		boolean oldCull = glIsEnabled(GL_CULL_FACE);
		boolean oldBlend = glIsEnabled(GL_BLEND);
		if (program == 0) create();
		RenderTarget target = mc.getMainRenderTarget();

		glDisable(GL_SCISSOR_TEST);
		glDisable(GL_DEPTH_TEST);
		glDisable(GL_CULL_FACE);
		glColorMask(true, true, true, true);
		glUseProgram(program);
		glBindVertexArray(vertexArray);
		glBindBufferRange(GL_UNIFORM_BUFFER, 3, tint, 0, 32);
		offscreen();

		glBindFramebuffer(GL_FRAMEBUFFER, target.frameBufferId);
		glViewport(0, 0, target.width, target.height);
		glEnable(GL_BLEND);
		glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
		glBindTexture(GL_TEXTURE_2D, picture);
		tile(0, 0.5f, 0);
		glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
		tile(1, 1, 0);
		glDrawElements(GL_TRIANGLES, 6, GL_UNSIGNED_SHORT, 0);
		// A smaller mipmap level, and byte indices.
		tile(2, 1, 1);
		glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, bytes);
		glDrawElements(GL_TRIANGLES, 6, GL_UNSIGNED_BYTE, 0);
		glBindTexture(GL_TEXTURE_2D, packed);
		tile(3, 1, 0);
		glDrawArrays(GL_TRIANGLE_FAN, 4, 4);
		tile(4, 1, 0);
		glDrawArrays(GL_LINE_LOOP, 4, 4);
		glBindTexture(GL_TEXTURE_2D, mc.getTextureManager().getTexture(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).getId());
		tile(5, 1, 0);
		glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
		glBindTexture(GL_TEXTURE_2D, offscreenColor);
		tile(6, 1, 0);
		glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
		// Several instances, each moved by its own attribute.
		glBindTexture(GL_TEXTURE_2D, picture);
		tile(7, 1, 0);
		glUniform4f(area, -0.9f + 3 * 0.45f, -0.9f, 0.1f, 0.15f);
		int shift = glGetAttribLocation(program, "Shift");
		glEnableVertexAttribArray(shift);
		glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, 4);
		glDisableVertexAttribArray(shift);
		glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, shorts);

		glEnable(GL_SCISSOR_TEST);
		glScissor(400, 300, 80, 60);
		glClearColor(1, 0.5f, 0, 1);
		glClear(GL_COLOR_BUFFER_BIT);
		glDisable(GL_SCISSOR_TEST);
		glBindFramebuffer(GL_FRAMEBUFFER, target.frameBufferId);
		if (!checked) {
			checked = true;
			check();
		}

		glBindVertexArray(oldArray);
		glBindBufferBase(GL_UNIFORM_BUFFER, 3, 0);
		glBindBuffer(GL_ARRAY_BUFFER, 0);
		glUseProgram(oldProgram);
		glBindTexture(GL_TEXTURE_2D, oldPicture);
		glActiveTexture(oldTexture);
		set(GL_DEPTH_TEST, oldDepth);
		set(GL_CULL_FACE, oldCull);
		set(GL_BLEND, oldBlend);
	}

	private static int shorts;

	private static void set(int capability, boolean on) {
		if (on) glEnable(capability);
		else glDisable(capability);
	}

	/** Eight tiles in two rows. */
	private static void tile(int index, float opacity, float mipmap) {
		glUniform4f(area, -0.9f + index % 4 * 0.45f, index < 4 ? 0.3f : -0.6f, 0.4f, 0.5f);
		glUniform1f(alpha, opacity);
		glUniform1f(level, mipmap);
	}

	/** Draws a triangle into its own framebuffer where the stencil allows it, with depth in a renderbuffer. */
	private static void offscreen() {
		glBindFramebuffer(GL_FRAMEBUFFER, offscreen);
		glViewport(0, 0, 64, 64);
		glDisable(GL_BLEND);
		glClearColor(0, 0, 0.5f, 1);
		glClearStencil(0);
		glStencilMask(0xFF);
		glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT | GL_STENCIL_BUFFER_BIT);
		glEnable(GL_STENCIL_TEST);
		glBindTexture(GL_TEXTURE_2D, picture);
		glUniform1f(alpha, 1);
		glUniform1f(level, 0);
		glColorMask(false, false, false, false);
		glStencilFunc(GL_ALWAYS, 1, 0xFF);
		glStencilOp(GL_KEEP, GL_KEEP, GL_REPLACE);
		glUniform4f(area, -0.5f, -0.5f, 1, 1);
		glDrawArrays(GL_TRIANGLES, 0, 3);
		glColorMask(true, true, true, true);
		glStencilFunc(GL_EQUAL, 1, 0xFF);
		glStencilOp(GL_KEEP, GL_KEEP, GL_KEEP);
		glUniform4f(area, -1, -1, 2, 2);
		glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
		glDisable(GL_STENCIL_TEST);
	}

	// ---- Results that can be read back ----

	private static void expect(String what, boolean right, Object got) {
		if (right) LOGGER.info("[testmod] OpenGL mod: {} is right", what);
		else LOGGER.error("[testmod] OpenGL mod: {} is wrong: {}", what, got);
	}

	private static void check() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			ByteBuffer pixel = stack.calloc(4);
			glPixelStorei(GL_PACK_ALIGNMENT, 4);
			glReadPixels(440, 330, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
			expect("clear in a scissor rectangle", (pixel.get(0) & 255) == 255 && Math.abs((pixel.get(1) & 255) - 128) <= 1 && pixel.get(2) == 0,
				Integer.toHexString(pixel.getInt(0)));
			glReadPixels(440, 330, 1, 1, GL_BGRA, GL_UNSIGNED_BYTE, pixel);
			expect("reading as BGRA", pixel.get(0) == 0 && (pixel.get(2) & 255) == 255, Integer.toHexString(pixel.getInt(0)));

			// Through a pixel buffer.
			int buffer = glGenBuffers();
			glBindBuffer(GL_PIXEL_PACK_BUFFER, buffer);
			glBufferData(GL_PIXEL_PACK_BUFFER, 16, GL_STREAM_READ);
			glReadPixels(440, 330, 2, 2, GL_RGBA, GL_UNSIGNED_BYTE, 0);
			long fence = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
			int state = glClientWaitSync(fence, GL_SYNC_FLUSH_COMMANDS_BIT, 1_000_000_000L);
			glDeleteSync(fence);
			ByteBuffer mapped = glMapBufferRange(GL_PIXEL_PACK_BUFFER, 0, 16, GL_MAP_READ_BIT);
			expect("reading into a buffer", mapped != null && (mapped.get(12) & 255) == 255 && mapped.get(14) == 0 && state != GL_WAIT_FAILED, mapped);
			glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
			glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
			glDeleteBuffers(buffer);

			glBindTexture(GL_TEXTURE_2D, picture);
			ByteBuffer pixels = stack.malloc(64);
			glGetTexImage(GL_TEXTURE_2D, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
			boolean same = true;
			for (int i = 0; i < 16; i++) same &= pixels.getInt(4 * i) == pictureColor(i);
			expect("texture contents", same, Integer.toHexString(pixels.getInt(0)));
			expect("texture size", glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH) == 4, "");

			copies(stack);
			feedback(stack);
			texels(stack);
			layers(stack);
			volume(stack);
			// The original renderer offers these only with a newer version of OpenGL.
			if (FabricLoader.getInstance().isModLoaded("pyroclast")) byName(stack);
			expect("version", glGetInteger(GL_MAJOR_VERSION) >= 3 && glGetString(GL_VERSION) != null, glGetString(GL_VERSION));
			expect("no error", glGetError() == GL_NO_ERROR, "");
		}
		if (FabricLoader.getInstance().isModLoaded("pyroclast")) {
			// Real drivers would end the process, so only our own implementation gets to see these.
			GL11.glBegin(GL11.GL_TRIANGLES);
			GL11.glVertex3f(0, 0, 0);
			GL11.glEnd();
			GL43C.glDispatchCompute(1, 1, 1);
			int broken = glCreateProgram();
			int shader = glCreateShader(GL_GEOMETRY_SHADER);
			glShaderSource(shader, "not a shader");
			glCompileShader(shader);
			glAttachShader(broken, shader);
			glLinkProgram(broken);
			glUseProgram(broken);
			glDrawArrays(GL_TRIANGLES, 0, 3);
			glTexImage3D(GL_TEXTURE_3D, 0, GL_RGBA8, 4, 4, 4, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
			LOGGER.info("[testmod] OpenGL mod: unsupported calls returned");
		}
	}

	private static void copies(MemoryStack stack) {
		int from = glGenBuffers();
		int to = glGenBuffers();
		glBindBuffer(GL_COPY_READ_BUFFER, from);
		glBufferData(GL_COPY_READ_BUFFER, stack.ints(1, 2, 3, 4), GL_STATIC_DRAW);
		glBindBuffer(GL_COPY_WRITE_BUFFER, to);
		glBufferData(GL_COPY_WRITE_BUFFER, 16, GL_STATIC_DRAW);
		glCopyBufferSubData(GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, 4, 8, 8);
		int[] result = new int[2];
		glGetBufferSubData(GL_COPY_WRITE_BUFFER, 8, result);
		expect("copy between buffers", result[0] == 2 && result[1] == 3, result[0]);
		glDeleteBuffers(from);
		glDeleteBuffers(to);
	}

	/** Moves values with a shader and reads them back, as GPU particles do. */
	private static void feedback(MemoryStack stack) {
		int p = glCreateProgram();
		int shader = glCreateShader(GL_VERTEX_SHADER);
		glShaderSource(shader, FEEDBACK);
		glCompileShader(shader);
		glAttachShader(p, shader);
		glTransformFeedbackVaryings(p, new CharSequence[] {"moved", "sum"}, GL_INTERLEAVED_ATTRIBS);
		glLinkProgram(p);
		int array = glGenVertexArrays();
		glBindVertexArray(array);
		int input = glGenBuffers();
		glBindBuffer(GL_ARRAY_BUFFER, input);
		glBufferData(GL_ARRAY_BUFFER, stack.floats(1, 2, 3, 4, 5, 6, 7, 8), GL_STATIC_DRAW);
		int value = glGetAttribLocation(p, "Value");
		glEnableVertexAttribArray(value);
		glVertexAttribPointer(value, 4, GL_FLOAT, false, 16, 0);
		int output = glGenBuffers();
		glBindBufferBase(GL_TRANSFORM_FEEDBACK_BUFFER, 0, output);
		glBufferData(GL_TRANSFORM_FEEDBACK_BUFFER, 40, GL_DYNAMIC_COPY);
		glUseProgram(p);
		glEnable(GL_RASTERIZER_DISCARD);
		glBeginTransformFeedback(GL_POINTS);
		glDrawArrays(GL_POINTS, 0, 2);
		glEndTransformFeedback();
		glDisable(GL_RASTERIZER_DISCARD);
		FloatBuffer result = stack.callocFloat(10);
		glGetBufferSubData(GL_TRANSFORM_FEEDBACK_BUFFER, 0, result);
		expect("transform feedback", result.get(0) == 2 && result.get(3) == 8 && result.get(4) == 3 && result.get(5) == 11 && result.get(9) == 11,
			result.get(0) + " " + result.get(4) + " " + result.get(5) + " " + result.get(9));
		glBindBufferBase(GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
		glDeleteBuffers(output);
		glDeleteBuffers(input);
		glBindVertexArray(vertexArray);
		glDeleteVertexArrays(array);
		glDeleteProgram(p);
	}

	/** Reads positions and colors from buffer textures, as mods with their own terrain do. */
	private static void texels(MemoryStack stack) {
		int p = program(TEXELS_VERTEX, TEXELS_FRAGMENT);
		int array = glGenVertexArrays();
		glBindVertexArray(array);
		int corners = glGenBuffers();
		glBindBuffer(GL_TEXTURE_BUFFER, corners);
		glBufferData(GL_TEXTURE_BUFFER, stack.floats(-1, -1, 3, -1, -1, 3), GL_STATIC_DRAW);
		int values = glGenBuffers();
		glBindBuffer(GL_TEXTURE_BUFFER, values);
		glBufferData(GL_TEXTURE_BUFFER, 64 * 4, GL_DYNAMIC_DRAW);
		int cornerTexture = glGenTextures();
		int valueTexture = glGenTextures();
		glActiveTexture(GL_TEXTURE1);
		glBindTexture(GL_TEXTURE_BUFFER, cornerTexture);
		glTexBuffer(GL_TEXTURE_BUFFER, GL_RG32F, corners);
		glActiveTexture(GL_TEXTURE0);
		glBindTexture(GL_TEXTURE_BUFFER, valueTexture);
		glTexBuffer(GL_TEXTURE_BUFFER, GL_RGBA8UI, values);
		// Changed after it was attached.
		ByteBuffer data = stack.malloc(64 * 4);
		for (int i = 0; i < 64; i++) data.putInt(0xFF000000 | i << 16 | 2 * i << 8 | 3 * i);
		glBufferSubData(GL_TEXTURE_BUFFER, 0, data.flip());
		glUseProgram(p);
		glUniform1i(glGetUniformLocation(p, "Corners"), 1);
		glUniform1i(glGetUniformLocation(p, "Values"), 0);
		glBindFramebuffer(GL_FRAMEBUFFER, offscreen);
		glViewport(0, 0, 64, 64);
		glDisable(GL_BLEND);
		glDrawArrays(GL_TRIANGLES, 0, 3);
		ByteBuffer pixel = stack.calloc(4);
		glReadPixels(20, 30, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
		expect("buffer texture", pixel.getInt(0) == (0xFF000000 | 20 << 16 | 40 << 8 | 60), Integer.toHexString(pixel.getInt(0)));
		glBindTexture(GL_TEXTURE_BUFFER, 0);
		glActiveTexture(GL_TEXTURE1);
		glBindTexture(GL_TEXTURE_BUFFER, 0);
		glActiveTexture(GL_TEXTURE0);
		glBindBuffer(GL_TEXTURE_BUFFER, 0);
		glDeleteTextures(cornerTexture);
		glDeleteTextures(valueTexture);
		glDeleteBuffers(corners);
		glDeleteBuffers(values);
		glBindVertexArray(vertexArray);
		glDeleteVertexArrays(array);
		glDeleteProgram(p);
	}

	/** An array of textures, with one layer uploaded and one drawn to, and a sampler object. */
	private static void layers(MemoryStack stack) {
		int p = program(LAYERS_VERTEX, LAYERS_FRAGMENT);
		int array = glGenVertexArrays();
		glBindVertexArray(array);
		int texture = glGenTextures();
		glBindTexture(GL_TEXTURE_2D_ARRAY, texture);
		glTexImage3D(GL_TEXTURE_2D_ARRAY, 0, GL_RGBA8, 2, 1, 3, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
		glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
		glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
		glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
		ByteBuffer redGreen = stack.malloc(8);
		redGreen.putInt(0, 0xFF0000FF).putInt(4, 0xFF00FF00);
		glTexSubImage3D(GL_TEXTURE_2D_ARRAY, 0, 0, 0, 0, 2, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, redGreen);
		int framebuffer = glGenFramebuffers();
		glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
		glFramebufferTextureLayer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, texture, 0, 1);
		glClearBufferfv(GL_COLOR, 0, stack.floats(0, 0, 1, 1));
		glUseProgram(p);
		glBindFramebuffer(GL_FRAMEBUFFER, offscreen);
		glViewport(0, 0, 64, 64);
		glDisable(GL_BLEND);
		glDrawArrays(GL_TRIANGLES, 0, 3);
		ByteBuffer pixel = stack.calloc(4);
		glReadPixels(20, 30, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
		expect("array of textures", pixel.getInt(0) == 0xFFFFFF00, Integer.toHexString(pixel.getInt(0)));
		// The original renderer's OpenGL 3.2 has no sampler objects.
		if (FabricLoader.getInstance().isModLoaded("pyroclast")) {
			int sampler = glGenSamplers();
			glSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
			glSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
			glSamplerParameteri(sampler, GL_TEXTURE_WRAP_S, GL_REPEAT);
			glBindSampler(0, sampler);
			glDrawArrays(GL_TRIANGLES, 0, 3);
			glReadPixels(20, 30, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
			expect("sampler object", pixel.getInt(0) == 0xFFFF00FF, Integer.toHexString(pixel.getInt(0)));
			glDeleteSamplers(sampler);
		}
		glBindTexture(GL_TEXTURE_2D_ARRAY, 0);
		glDeleteTextures(texture);
		glDeleteFramebuffers(framebuffer);
		glBindVertexArray(vertexArray);
		glDeleteVertexArrays(array);
		glDeleteProgram(p);
	}

	/** Values for attributes without an array, and a 3D texture. */
	private static void volume(MemoryStack stack) {
		int p = program(VOLUME_VERTEX, VOLUME_FRAGMENT);
		int array = glGenVertexArrays();
		glBindVertexArray(array);
		int tone = glGetAttribLocation(p, "Tone");
		int shift = glGetAttribLocation(p, "Shift");
		glVertexAttrib2f(tone, 1, 0.5f);
		glVertexAttribI2i(shift, 3, 2);
		int texture = glGenTextures();
		glBindTexture(GL_TEXTURE_3D, texture);
		glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
		glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
		glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE);
		ByteBuffer slices = stack.malloc(8);
		slices.putInt(0, 0xFF0000FF).putInt(4, 0xFF00FF00);
		glTexImage3D(GL_TEXTURE_3D, 0, GL_RGBA8, 1, 1, 2, 0, GL_RGBA, GL_UNSIGNED_BYTE, slices);
		glUseProgram(p);
		glUniform1i(glGetUniformLocation(p, "Volume"), 0);
		glBindFramebuffer(GL_FRAMEBUFFER, offscreen);
		glViewport(0, 0, 64, 64);
		glDisable(GL_BLEND);
		ByteBuffer pixel = stack.calloc(4);
		int depth = glGetUniformLocation(p, "Depth");
		glUniform1f(depth, -1);
		glDrawArrays(GL_TRIANGLES, 0, 3);
		glReadPixels(20, 30, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
		expect("attribute values", pixel.getInt(0) == 0xFF0033FF, Integer.toHexString(pixel.getInt(0)));
		glVertexAttrib4f(tone, 0, 0, 0, 1);
		glDrawArrays(GL_TRIANGLES, 0, 3);
		glReadPixels(20, 30, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
		expect("changed attribute value", pixel.getInt(0) == 0xFF003300, Integer.toHexString(pixel.getInt(0)));
		glVertexAttribI2i(shift, 0, 0);
		glUniform1f(depth, 1);
		glDrawArrays(GL_TRIANGLES, 0, 3);
		glReadPixels(20, 30, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
		expect("3D texture", pixel.getInt(0) == 0xFF00FF00, Integer.toHexString(pixel.getInt(0)));
		glUniform1f(depth, 0.5f);
		glDrawArrays(GL_TRIANGLES, 0, 3);
		glReadPixels(20, 30, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
		int red = pixel.get(0) & 0xFF;
		int green = pixel.get(1) & 0xFF;
		expect("3D texture between two slices", Math.abs(red - 128) < 3 && Math.abs(green - 128) < 3, red + " " + green);
		glBindTexture(GL_TEXTURE_3D, 0);
		glDeleteTextures(texture);
		glBindVertexArray(vertexArray);
		glDeleteVertexArrays(array);
		glDeleteProgram(p);
	}

	// ---- Setup ----

	/** Buffers and vertex arrays that are changed without being bound, two attributes of different places in one buffer. */
	private static void byName(MemoryStack stack) {
		int p = program(NAMED_VERTEX, NAMED_FRAGMENT);
		int buffer = GL45C.glCreateBuffers();
		GL45C.glNamedBufferData(buffer, 3 * 12, GL_STATIC_DRAW);
		ByteBuffer data = stack.malloc(3 * 12);
		float[] corners = {-1, -1, 3, -1, -1, 3};
		for (int i = 0; i < 3; i++) data.putFloat(corners[2 * i]).putFloat(corners[2 * i + 1]).putInt(0xFF3C2814);
		GL45C.glNamedBufferSubData(buffer, 0, data.flip());
		int array = GL45C.glCreateVertexArrays();
		GL45C.glVertexArrayVertexBuffer(array, 3, buffer, 0, 12);
		int[] locations = {glGetAttribLocation(p, "Corner"), glGetAttribLocation(p, "Tone")};
		GL45C.glVertexArrayAttribFormat(array, locations[0], 2, GL_FLOAT, false, 0);
		GL45C.glVertexArrayAttribFormat(array, locations[1], 4, GL_UNSIGNED_BYTE, true, 8);
		for (int location : locations) {
			GL45C.glVertexArrayAttribBinding(array, location, 3);
			GL45C.glEnableVertexArrayAttrib(array, location);
		}
		glUseProgram(p);
		glBindVertexArray(array);
		glBindFramebuffer(GL_FRAMEBUFFER, offscreen);
		glViewport(0, 0, 64, 64);
		glDisable(GL_BLEND);
		glDrawArrays(GL_TRIANGLES, 0, 3);
		ByteBuffer pixel = stack.calloc(4);
		glReadPixels(20, 30, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
		expect("objects by name", pixel.getInt(0) == 0xFF3C2814, Integer.toHexString(pixel.getInt(0)));
		glBindVertexArray(vertexArray);
		glDeleteVertexArrays(array);
		glDeleteBuffers(buffer);
		glDeleteProgram(p);
	}

	private static int program(String vertex, String fragment) {
		int p = glCreateProgram();
		for (int type : new int[] {GL_VERTEX_SHADER, GL_FRAGMENT_SHADER}) {
			int shader = glCreateShader(type);
			glShaderSource(shader, type == GL_VERTEX_SHADER ? vertex : fragment);
			glCompileShader(shader);
			if (glGetShaderi(shader, GL_COMPILE_STATUS) == 0) LOGGER.error("OpenGL mod: {}", glGetShaderInfoLog(shader));
			glAttachShader(p, shader);
			glDeleteShader(shader);
		}
		glLinkProgram(p);
		if (glGetProgrami(p, GL_LINK_STATUS) == 0) LOGGER.error("OpenGL mod: {}", glGetProgramInfoLog(p));
		return p;
	}

	private static int pictureColor(int i) {
		return (i % 4 + i / 4) % 2 == 0 ? 0xFF000000 | i * 16 : 0xFF000000 | i * 16 << 16 | 0xFF00;
	}

	private static void create() {
		program = program(VERTEX, FRAGMENT);
		area = glGetUniformLocation(program, "Area");
		alpha = glGetUniformLocation(program, "Alpha");
		level = glGetUniformLocation(program, "Level");
		glUniformBlockBinding(program, glGetUniformBlockIndex(program, "Tint"), 3);
		glUseProgram(program);
		glUniform1i(glGetUniformLocation(program, "Picture"), 0);

		vertexArray = glGenVertexArrays();
		glBindVertexArray(vertexArray);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			ByteBuffer data = stack.malloc(8 * 12);
			int[] colors = {0xFFFFFFFF, 0xFF8080FF, 0xFF80FF80, 0xFFFFFFFF};
			// The corners for a strip, and then in a circle.
			for (int corner : new int[] {0, 1, 2, 3, 0, 1, 3, 2}) {
				data.putFloat(corner & 1).putFloat(corner >> 1).putInt(colors[corner]);
			}
			vertices = glGenBuffers();
			glBindBuffer(GL_ARRAY_BUFFER, vertices);
			glBufferData(GL_ARRAY_BUFFER, data.flip(), GL_STATIC_DRAW);
			attribute("Position", 2, GL_FLOAT, false, 12, 0);
			attribute("Color", 4, GL_UNSIGNED_BYTE, true, 12, 8);
			shifts = glGenBuffers();
			glBindBuffer(GL_ARRAY_BUFFER, shifts);
			glBufferData(GL_ARRAY_BUFFER, stack.floats(0, 0, 1.2f, 0.3f, 2.4f, 0, 3.6f, 0.3f), GL_STATIC_DRAW);
			int shift = glGetAttribLocation(program, "Shift");
			attribute("Shift", 2, GL_FLOAT, false, 8, 0);
			// The original renderer's OpenGL 3.2 only has this as an extension.
			if (FabricLoader.getInstance().isModLoaded("pyroclast")) glVertexAttribDivisor(shift, 1);
			else ARBInstancedArrays.glVertexAttribDivisorARB(shift, 1);
			glDisableVertexAttribArray(shift);
			bytes = glGenBuffers();
			glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, bytes);
			glBufferData(GL_ELEMENT_ARRAY_BUFFER, stack.bytes((byte) 0, (byte) 1, (byte) 2, (byte) 2, (byte) 1, (byte) 3), GL_STATIC_DRAW);
			shorts = glGenBuffers();
			glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, shorts);
			glBufferData(GL_ELEMENT_ARRAY_BUFFER, stack.shorts((short) 0, (short) 1, (short) 2, (short) 2, (short) 1, (short) 3), GL_STATIC_DRAW);
			tint = glGenBuffers();
			glBindBuffer(GL_UNIFORM_BUFFER, tint);
			glBufferData(GL_UNIFORM_BUFFER, stack.floats(1, 1, 0, 1, 0.25f, 0, 0, 0), GL_STATIC_DRAW);

			glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
			glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
			glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
			glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
			// Different in every corner, so that a wrong orientation is visible.
			ByteBuffer pixels = stack.malloc(64);
			for (int i = 0; i < 16; i++) pixels.putInt(pictureColor(i));
			picture = texture(GL_RGBA8, 4, 4, GL_RGBA, GL_UNSIGNED_BYTE, pixels.flip(), GL_NEAREST_MIPMAP_NEAREST);
			glGenerateMipmap(GL_TEXTURE_2D);

			// A format without a direct counterpart, from a buffer.
			int source = glGenBuffers();
			glBindBuffer(GL_PIXEL_UNPACK_BUFFER, source);
			glBufferData(GL_PIXEL_UNPACK_BUFFER, stack.shorts((short) 0xF800, (short) 0x07E0, (short) 0x001F, (short) 0xFFFF), GL_STATIC_DRAW);
			packed = glGenTextures();
			glBindTexture(GL_TEXTURE_2D, packed);
			glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB8, 2, 2, 0, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, 0);
			filter(GL_NEAREST);
			glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
			glDeleteBuffers(source);
		}

		offscreenColor = texture(GL_RGBA8, 64, 64, GL_RGBA, GL_UNSIGNED_BYTE, null, GL_NEAREST);
		offscreenDepth = glGenRenderbuffers();
		glBindRenderbuffer(GL_RENDERBUFFER, offscreenDepth);
		glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, 64, 64);
		offscreen = glGenFramebuffers();
		glBindFramebuffer(GL_FRAMEBUFFER, offscreen);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, offscreenColor, 0);
		glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, offscreenDepth);
		if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) LOGGER.error("[testmod] OpenGL mod: framebuffer is incomplete");
	}

	private static int texture(int internalFormat, int width, int height, int format, int type, ByteBuffer pixels, int minFilter) {
		int texture = glGenTextures();
		glBindTexture(GL_TEXTURE_2D, texture);
		glTexImage2D(GL_TEXTURE_2D, 0, internalFormat, width, height, 0, format, type, pixels);
		filter(minFilter);
		return texture;
	}

	private static void filter(int minFilter) {
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, minFilter);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
	}

	private static void attribute(String name, int size, int type, boolean normalized, int stride, int offset) {
		int location = glGetAttribLocation(program, name);
		glEnableVertexAttribArray(location);
		glVertexAttribPointer(location, size, type, normalized, stride, offset);
	}
}
