package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL33.*;
import static org.lwjgl.system.MemoryUtil.*;

import java.util.HashMap;
import java.util.Map;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The OpenGL functions other mods can call, with the parameters of the C functions. {@link GlFunctionTable} leads
 * LWJGL's calls here. The state is shared with {@link VkGl}, which the game's own classes use.
 *
 * <p>Mods see OpenGL 3.3 without extensions, so that they choose the simplest way they know. Whatever is not
 * supported has no effect. In particular, shaders that cannot be translated report success and draw nothing,
 * because many mods stop the game when a shader fails.
 */
@SuppressWarnings("unused") // Called through GlFunctionTable.
public final class GlApi {
	private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
	private static final int MAJOR = 3;
	private static final int MINOR = 3;
	private static final Map<String, Long> STRINGS = new HashMap<>();
	private static final Map<Integer, Integer> OTHER_TEXTURES = new HashMap<>();
	private static boolean warnedAbout3D;
	private static final NameTable<int[]> QUERIES = new NameTable<>();
	private static final NameTable<SamplerState> SAMPLERS = new NameTable<>();
	private static final Map<Integer, Integer> RUNNING_QUERIES = new HashMap<>();
	private static final Map<Integer, Boolean> OTHER_CAPABILITIES = new HashMap<>();
	private static float lineWidth = 1;
	private static float pointSize = 1;

	private GlApi() {}

	// ---- Queries ----

	/** Memory that stays valid, as callers expect. */
	private static long string(String text) {
		return STRINGS.computeIfAbsent(text, t -> memAddress(memUTF8(t)));
	}

	public static int glGetError() {
		return GL_NO_ERROR;
	}

	public static long glGetString(int name) {
		return switch (name) {
			case GL_VERSION -> string(MAJOR + "." + MINOR + ".0 Pyroclast on Vulkan " + Gpu.context().apiVersion);
			case GL_SHADING_LANGUAGE_VERSION -> string("3.30 Pyroclast");
			case GL_VENDOR -> string(Gpu.context().vendorName);
			case GL_RENDERER -> string(Gpu.context().deviceName);
			case GL_EXTENSIONS -> string("");
			default -> NULL;
		};
	}

	public static long glGetStringi(int name, int index) {
		return NULL;
	}

	/** Writes the values of a state variable and returns how many there are. */
	private static int get(int name, double[] v) {
		int count = 1;
		switch (name) {
			case GL_MAJOR_VERSION -> v[0] = MAJOR;
			case GL_MINOR_VERSION -> v[0] = MINOR;
			case GL_CONTEXT_PROFILE_MASK -> v[0] = GL_CONTEXT_CORE_PROFILE_BIT;
			case GL_VIEWPORT -> count = copy(VkGl.viewport, v);
			case GL_SCISSOR_BOX -> count = copy(VkGl.scissor, v);
			case GL_MAX_VIEWPORT_DIMS -> {
				v[0] = v[1] = Gpu.context().maxTextureSize;
				count = 2;
			}
			case GL_COLOR_CLEAR_VALUE -> count = copy(VkGl.clearColor, v);
			case 0x8005 /* GL_BLEND_COLOR */ -> count = copy(VkGl.blendColor, v);
			case GL_COLOR_WRITEMASK -> {
				for (int i = 0; i < 4; i++) v[i] = VkGl.colorMask >> i & 1;
				count = 4;
			}
			case GL_DEPTH_RANGE -> {
				v[1] = 1;
				count = 2;
			}
			case GL_ALIASED_LINE_WIDTH_RANGE, GL_SMOOTH_LINE_WIDTH_RANGE, GL_SMOOTH_POINT_SIZE_RANGE -> {
				v[0] = v[1] = 1;
				count = 2;
			}
			case GL_POLYGON_MODE -> {
				v[0] = v[1] = VkGl.wireframe ? GL_LINE : GL_FILL;
				count = 2;
			}
			case GL_DEPTH_CLEAR_VALUE -> v[0] = VkGl.clearDepth;
			case GL_STENCIL_CLEAR_VALUE -> v[0] = VkGl.clearStencil;
			case GL_DEPTH_FUNC -> v[0] = VkGl.depthFunction;
			case GL_DEPTH_WRITEMASK -> v[0] = VkGl.depthMask ? 1 : 0;
			case GL_BLEND_SRC, GL_BLEND_SRC_RGB -> v[0] = VkGl.srcRgb;
			case GL_BLEND_DST, GL_BLEND_DST_RGB -> v[0] = VkGl.dstRgb;
			case GL_BLEND_SRC_ALPHA -> v[0] = VkGl.srcAlpha;
			case GL_BLEND_DST_ALPHA -> v[0] = VkGl.dstAlpha;
			case GL_BLEND_EQUATION_RGB -> v[0] = VkGl.blendEquation;
			case GL_BLEND_EQUATION_ALPHA -> v[0] = VkGl.blendEquationAlpha;
			case GL_CULL_FACE_MODE -> v[0] = VkGl.cullFace;
			case GL_FRONT_FACE -> v[0] = VkGl.frontFace;
			case GL_LOGIC_OP_MODE -> v[0] = VkGl.logicOp;
			case GL_POLYGON_OFFSET_FACTOR -> v[0] = VkGl.offsetFactor;
			case GL_POLYGON_OFFSET_UNITS -> v[0] = VkGl.offsetUnits;
			case GL_LINE_WIDTH -> v[0] = lineWidth;
			case GL_POINT_SIZE -> v[0] = pointSize;
			case GL_STENCIL_FAIL -> v[0] = VkGl.stencil[0];
			case GL_STENCIL_PASS_DEPTH_FAIL -> v[0] = VkGl.stencil[1];
			case GL_STENCIL_PASS_DEPTH_PASS -> v[0] = VkGl.stencil[2];
			case GL_STENCIL_FUNC -> v[0] = VkGl.stencil[3];
			case GL_STENCIL_REF -> v[0] = VkGl.stencil[4];
			case GL_STENCIL_VALUE_MASK -> v[0] = VkGl.stencil[5];
			case GL_STENCIL_WRITEMASK -> v[0] = VkGl.stencil[6];
			case GL_STENCIL_BACK_FAIL -> v[0] = VkGl.stencil[7];
			case GL_STENCIL_BACK_PASS_DEPTH_FAIL -> v[0] = VkGl.stencil[8];
			case GL_STENCIL_BACK_PASS_DEPTH_PASS -> v[0] = VkGl.stencil[9];
			case GL_STENCIL_BACK_FUNC -> v[0] = VkGl.stencil[10];
			case GL_STENCIL_BACK_REF -> v[0] = VkGl.stencil[11];
			case GL_STENCIL_BACK_VALUE_MASK -> v[0] = VkGl.stencil[12];
			case GL_STENCIL_BACK_WRITEMASK -> v[0] = VkGl.stencil[13];
			case GL_VERTEX_ARRAY_BINDING -> v[0] = VkGl.vertexArrayName;
			case GL_ARRAY_BUFFER_BINDING -> v[0] = name(VkGl.arrayBuffer);
			case GL_ELEMENT_ARRAY_BUFFER_BINDING -> v[0] = name(VkGl.vertexArray.elements);
			case GL_PIXEL_PACK_BUFFER_BINDING -> v[0] = name(VkGl.packBuffer);
			case GL_PIXEL_UNPACK_BUFFER_BINDING -> v[0] = name(VkGl.unpackBuffer);
			case GL_UNIFORM_BUFFER_BINDING -> v[0] = name(VkGl.uniformBuffer);
			case GL_TRANSFORM_FEEDBACK_BUFFER_BINDING -> v[0] = name(Feedback.bound);
			case 0x8F36 /* GL_COPY_READ_BUFFER_BINDING */ -> v[0] = name(VkGl.copyReadBuffer);
			case 0x8F37 /* GL_COPY_WRITE_BUFFER_BINDING */ -> v[0] = name(VkGl.copyWriteBuffer);
			case GL_RENDERBUFFER_BINDING -> v[0] = VkGl.renderbuffer == null ? 0 : VkGl.renderbuffer.name;
			case GL_TEXTURE_BINDING_1D -> v[0] = OTHER_TEXTURES.getOrDefault(GL_TEXTURE_1D, 0);
			case GL_TEXTURE_BINDING_3D -> v[0] = VkGl.boundTexture(GL_TEXTURE_3D) == null ? 0 : VkGl.boundTexture(GL_TEXTURE_3D).name;
			case GL_TEXTURE_BINDING_CUBE_MAP -> v[0] = OTHER_TEXTURES.getOrDefault(GL_TEXTURE_CUBE_MAP, 0);
			case GL_TEXTURE_BINDING_2D_ARRAY -> v[0] = VkGl.boundTexture(GL_TEXTURE_2D_ARRAY) == null ? 0 : VkGl.boundTexture(GL_TEXTURE_2D_ARRAY).name;
			case GL_TEXTURE_BINDING_BUFFER -> v[0] = VkGl.bufferUnits[VkGl.activeUnit] == null ? 0 : VkGl.bufferUnits[VkGl.activeUnit].name;
			case GL_TEXTURE_BUFFER -> v[0] = name(VkGl.textureBuffer);
			case GL_MAX_TEXTURE_BUFFER_SIZE -> v[0] = (int) Math.min(1 << 27, Gpu.context().maxTexelBufferElements);
			case GL_SAMPLER_BINDING -> v[0] = SAMPLERS.name(VkGl.samplers[VkGl.activeUnit]);
			case GL_READ_BUFFER -> {
				int read = VkGl.readFramebuffer.readBuffer();
				v[0] = VkGl.readFramebuffer.name == 0 ? GL_BACK : read < 0 ? GL_NONE : GL_COLOR_ATTACHMENT0 + read;
			}
			case GL_UNPACK_ALIGNMENT -> v[0] = VkGl.unpackAlignment;
			case GL_UNPACK_ROW_LENGTH -> v[0] = VkGl.unpackRowLength;
			case GL_UNPACK_SKIP_ROWS -> v[0] = VkGl.unpackSkipRows;
			case GL_UNPACK_SKIP_PIXELS -> v[0] = VkGl.unpackSkipPixels;
			case GL_PACK_ALIGNMENT -> v[0] = VkGl.packAlignment;
			case GL_PACK_ROW_LENGTH -> v[0] = VkGl.packRowLength;
			case GL_PACK_SKIP_ROWS -> v[0] = VkGl.packSkipRows;
			case GL_PACK_SKIP_PIXELS -> v[0] = VkGl.packSkipPixels;
			case GL_MAX_3D_TEXTURE_SIZE, GL_MAX_ARRAY_TEXTURE_LAYERS -> v[0] = 2048;
			case GL_MAX_CUBE_MAP_TEXTURE_SIZE, GL_MAX_RECTANGLE_TEXTURE_SIZE, GL_MAX_RENDERBUFFER_SIZE -> v[0] = Gpu.context().maxTextureSize;
			case GL_MAX_TEXTURE_UNITS, GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS -> v[0] = 16;
			case GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS -> v[0] = VkGl.TEXTURE_UNITS;
			case GL_MAX_VERTEX_ATTRIBS -> v[0] = VertexArray.MAX_ATTRIBUTES;
			case GL_MAX_COLOR_ATTACHMENTS, GL_MAX_DRAW_BUFFERS -> v[0] = GlFramebuffer.MAX_COLORS;
			case GL_MAX_UNIFORM_BUFFER_BINDINGS -> v[0] = VkGl.UNIFORM_POINTS;
			case GL_MAX_UNIFORM_BLOCK_SIZE -> v[0] = 65536;
			case GL_MAX_VERTEX_UNIFORM_BLOCKS, GL_MAX_FRAGMENT_UNIFORM_BLOCKS, GL_MAX_COMBINED_UNIFORM_BLOCKS -> v[0] = Draws.MAX_BLOCKS;
			case GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT -> v[0] = Gpu.context().uniformAlignment;
			case GL_MAX_VERTEX_UNIFORM_COMPONENTS, GL_MAX_FRAGMENT_UNIFORM_COMPONENTS -> v[0] = 4096;
			case GL_MAX_VARYING_COMPONENTS, GL_MAX_TRANSFORM_FEEDBACK_INTERLEAVED_COMPONENTS -> v[0] = 64;
			case GL_MAX_TRANSFORM_FEEDBACK_SEPARATE_ATTRIBS, GL_MAX_TRANSFORM_FEEDBACK_SEPARATE_COMPONENTS -> v[0] = 4;
			case GL_MAX_ELEMENTS_INDICES, GL_MAX_ELEMENTS_VERTICES -> v[0] = 1 << 20;
			case GL_MAX_SAMPLES, GL_MAX_COLOR_TEXTURE_SAMPLES, GL_MAX_DEPTH_TEXTURE_SAMPLES -> v[0] = 1;
			case GL_NUM_EXTENSIONS, GL_CONTEXT_FLAGS, GL_SAMPLES, GL_SAMPLE_BUFFERS -> v[0] = 0;
			default -> {
				if (name >= GL_DRAW_BUFFER0 && name < GL_DRAW_BUFFER0 + GlFramebuffer.MAX_COLORS || name == GL_DRAW_BUFFER) {
					int buffer = VkGl.drawFramebuffer.drawBuffer(name == GL_DRAW_BUFFER ? 0 : name - GL_DRAW_BUFFER0);
					v[0] = VkGl.drawFramebuffer.name == 0 ? GL_BACK : buffer < 0 ? GL_NONE : GL_COLOR_ATTACHMENT0 + buffer;
				} else {
					int known = VkGl.glGetInteger(name);
					v[0] = known != 0 ? known : glIsEnabled(name) ? 1 : 0;
				}
			}
		}
		return count;
	}

	private static int name(GlBuffer buffer) {
		return buffer == null ? 0 : buffer.name;
	}

	private static int copy(int[] from, double[] to) {
		for (int i = 0; i < from.length; i++) to[i] = from[i];
		return from.length;
	}

	private static int copy(float[] from, double[] to) {
		for (int i = 0; i < from.length; i++) to[i] = from[i];
		return from.length;
	}

	public static void glGetIntegerv(int name, long target) {
		double[] v = new double[4];
		int count = get(name, v);
		for (int i = 0; i < count; i++) memPutInt(target + 4L * i, (int) (long) v[i]);
	}

	public static void glGetInteger64v(int name, long target) {
		if (name == GL_TIMESTAMP) {
			memPutLong(target, System.nanoTime());
			return;
		}
		double[] v = new double[4];
		int count = get(name, v);
		for (int i = 0; i < count; i++) memPutLong(target + 8L * i, (long) v[i]);
	}

	public static void glGetFloatv(int name, long target) {
		double[] v = new double[4];
		int count = get(name, v);
		for (int i = 0; i < count; i++) memPutFloat(target + 4L * i, (float) v[i]);
	}

	public static void glGetDoublev(int name, long target) {
		double[] v = new double[4];
		int count = get(name, v);
		for (int i = 0; i < count; i++) memPutDouble(target + 8L * i, v[i]);
	}

	public static void glGetBooleanv(int name, long target) {
		double[] v = new double[4];
		int count = get(name, v);
		for (int i = 0; i < count; i++) memPutByte(target + i, (byte) (v[i] != 0 ? 1 : 0));
	}

	public static void glGetIntegeri_v(int name, int index, long target) {
		boolean uniform = index >= 0 && index < VkGl.UNIFORM_POINTS;
		boolean feedback = index >= 0 && index < Feedback.POINTS;
		int value = 0;
		if (name == GL_UNIFORM_BUFFER_BINDING && uniform) value = name(VkGl.uniformBuffers[index]);
		else if (name == GL_TRANSFORM_FEEDBACK_BUFFER_BINDING && feedback) value = name(Feedback.buffers[index]);
		else if (name == GL_COLOR_WRITEMASK) {
			glGetIntegerv(name, target);
			return;
		}
		memPutInt(target, value);
	}

	// ---- State ----

	public static void glEnable(int capability) {
		VkGl.glEnable(capability);
		OTHER_CAPABILITIES.put(capability, true);
	}

	public static void glDisable(int capability) {
		VkGl.glDisable(capability);
		OTHER_CAPABILITIES.put(capability, false);
	}

	public static void glEnablei(int capability, int index) {
		if (index == 0) glEnable(capability);
	}

	public static void glDisablei(int capability, int index) {
		if (index == 0) glDisable(capability);
	}

	public static boolean glIsEnabled(int capability) {
		return switch (capability) {
			case GL_BLEND -> VkGl.blend;
			case GL_DEPTH_TEST -> VkGl.depthTest;
			case GL_CULL_FACE -> VkGl.cull;
			case GL_SCISSOR_TEST -> VkGl.scissorTest;
			case GL_POLYGON_OFFSET_FILL -> VkGl.polygonOffset;
			case GL_COLOR_LOGIC_OP -> VkGl.logicOpEnabled;
			case GL_STENCIL_TEST -> VkGl.stencilTest;
			case GL_RASTERIZER_DISCARD -> VkGl.rasterizerDiscard;
			default -> OTHER_CAPABILITIES.getOrDefault(capability, false);
		};
	}

	public static boolean glIsEnabledi(int capability, int index) {
		return glIsEnabled(capability);
	}

	public static void glScissor(int x, int y, int width, int height) {
		VkGl.glScissor(x, y, width, height);
	}

	public static void glViewport(int x, int y, int width, int height) {
		VkGl.glViewport(x, y, width, height);
	}

	public static void glDepthFunc(int function) {
		VkGl.glDepthFunc(function);
	}

	public static void glDepthMask(boolean write) {
		VkGl.glDepthMask(write);
	}

	public static void glDepthRange(double near, double far) {}

	public static void glBlendFunc(int source, int destination) {
		VkGl.glBlendFunc(source, destination);
	}

	public static void glBlendFuncSeparate(int sourceRgb, int destinationRgb, int sourceAlpha, int destinationAlpha) {
		VkGl.glBlendFuncSeparate(sourceRgb, destinationRgb, sourceAlpha, destinationAlpha);
	}

	public static void glBlendEquation(int equation) {
		VkGl.glBlendEquation(equation);
	}

	public static void glBlendEquationSeparate(int rgb, int alpha) {
		VkGl.blendEquation = rgb;
		VkGl.blendEquationAlpha = alpha;
	}

	public static void glBlendColor(float r, float g, float b, float a) {
		VkGl.blendColor[0] = r;
		VkGl.blendColor[1] = g;
		VkGl.blendColor[2] = b;
		VkGl.blendColor[3] = a;
	}

	public static void glLogicOp(int op) {
		VkGl.glLogicOp(op);
	}

	public static void glColorMask(boolean r, boolean g, boolean b, boolean a) {
		VkGl.glColorMask(r, g, b, a);
	}

	public static void glColorMaski(int index, boolean r, boolean g, boolean b, boolean a) {
		if (index == 0) VkGl.glColorMask(r, g, b, a);
	}

	public static void glPolygonMode(int face, int mode) {
		VkGl.glPolygonMode(face, mode);
	}

	public static void glPolygonOffset(float factor, float units) {
		VkGl.glPolygonOffset(factor, units);
	}

	public static void glCullFace(int face) {
		VkGl.cullFace = face;
	}

	public static void glFrontFace(int direction) {
		VkGl.frontFace = direction;
	}

	public static void glLineWidth(float width) {
		lineWidth = width;
	}

	public static void glPointSize(float size) {
		pointSize = size;
	}

	public static void glHint(int target, int mode) {}

	public static void glPixelStorei(int parameter, int value) {
		VkGl.glPixelStorei(parameter, value);
	}

	public static void glPixelStoref(int parameter, float value) {
		VkGl.glPixelStorei(parameter, (int) value);
	}

	public static void glStencilFunc(int function, int reference, int mask) {
		VkGl.glStencilFunc(function, reference, mask);
	}

	public static void glStencilFuncSeparate(int face, int function, int reference, int mask) {
		VkGl.stencilFunc(face, function, reference, mask);
	}

	public static void glStencilMask(int mask) {
		VkGl.glStencilMask(mask);
	}

	public static void glStencilMaskSeparate(int face, int mask) {
		if (face != GL_BACK) VkGl.stencil[6] = mask;
		if (face != GL_FRONT) VkGl.stencil[13] = mask;
	}

	public static void glStencilOp(int stencilFail, int depthFail, int pass) {
		VkGl.glStencilOp(stencilFail, depthFail, pass);
	}

	public static void glStencilOpSeparate(int face, int stencilFail, int depthFail, int pass) {
		VkGl.stencilOp(face, stencilFail, depthFail, pass);
	}

	// Commands reach the GPU in order and with the frame, so there is nothing to wait for.
	public static void glFlush() {}

	public static void glFinish() {}

	// ---- Clearing ----

	public static void glClearColor(float r, float g, float b, float a) {
		VkGl.glClearColor(r, g, b, a);
	}

	public static void glClearDepth(double depth) {
		VkGl.glClearDepth(depth);
	}

	public static void glClearStencil(int value) {
		VkGl.glClearStencil(value);
	}

	public static void glClear(int mask) {
		VkGl.glClear(mask);
	}

	public static void glClearBufferfv(int buffer, int index, long value) {
		if (buffer == GL_COLOR) {
			float[] color = new float[4];
			for (int i = 0; i < 4; i++) color[i] = memGetFloat(value + 4L * i);
			clearColor(index, color);
		} else if (buffer == GL_DEPTH) {
			clearDepthStencil(true, memGetFloat(value), false, 0);
		}
	}

	public static void glClearBufferiv(int buffer, int index, long value) {
		if (buffer == GL_COLOR) {
			float[] color = new float[4];
			for (int i = 0; i < 4; i++) color[i] = memGetInt(value + 4L * i);
			clearColor(index, color);
		} else if (buffer == GL_STENCIL) {
			clearDepthStencil(false, 0, true, memGetInt(value));
		}
	}

	public static void glClearBufferuiv(int buffer, int index, long value) {
		glClearBufferiv(buffer, index, value);
	}

	public static void glClearBufferfi(int buffer, int index, float depth, int stencil) {
		clearDepthStencil(true, depth, true, stencil);
	}

	private static void clearColor(int index, float[] color) {
		GlFramebuffer framebuffer = VkGl.drawFramebuffer;
		if (!framebuffer.complete() || index < 0 || index >= framebuffer.outputs || framebuffer.outputTexture(index) == null) return;
		DrawList.unsupported("it clears a single image");
		VkGl.clear(framebuffer, index, false, false, color);
	}

	private static void clearDepthStencil(boolean depth, float depthValue, boolean stencil, int stencilValue) {
		GlFramebuffer framebuffer = VkGl.drawFramebuffer;
		if (!framebuffer.complete() || framebuffer.depth == null) return;
		stencil &= framebuffer.depth.hasStencil();
		if (!depth && !stencil) return;
		float oldDepth = VkGl.clearDepth;
		int oldStencil = VkGl.clearStencil;
		VkGl.clearDepth = depthValue;
		VkGl.clearStencil = stencilValue;
		DrawList.unsupported("it clears a single image");
		VkGl.clear(framebuffer, -1, depth, stencil, null);
		VkGl.clearDepth = oldDepth;
		VkGl.clearStencil = oldStencil;
	}

	// ---- Textures ----

	private interface Create {
		int name();
	}

	private static void create(int count, long names, Create create) {
		for (int i = 0; i < count; i++) memPutInt(names + 4L * i, create.name());
	}

	private interface Delete {
		void name(int name);
	}

	private static void delete(int count, long names, Delete delete) {
		for (int i = 0; i < count; i++) delete.name(memGetInt(names + 4L * i));
	}

	private static GlTexture texture(int target) {
		return VkGl.boundTexture(target);
	}

	public static void glGenTextures(int count, long names) {
		create(count, names, VkGl::glGenTextures);
	}

	public static void glDeleteTextures(int count, long names) {
		delete(count, names, VkGl::glDeleteTextures);
	}

	public static boolean glIsTexture(int name) {
		return VkGl.TEXTURES.get(name) != null;
	}

	public static void glActiveTexture(int unit) {
		if (unit >= GL_TEXTURE0 && unit < GL_TEXTURE0 + VkGl.TEXTURE_UNITS) VkGl.glActiveTexture(unit);
	}

	public static void glBindTexture(int target, int name) {
		if (target == GL_TEXTURE_2D || target == GL_TEXTURE_BUFFER || target == GL_TEXTURE_2D_ARRAY || target == GL_TEXTURE_3D) VkGl.glBindTexture(target, name);
		else OTHER_TEXTURES.put(target, name);
	}

	public static void glTexParameteri(int target, int parameter, int value) {
		VkGl.glTexParameterf(target, parameter, value);
	}

	public static void glTexParameterf(int target, int parameter, float value) {
		VkGl.glTexParameterf(target, parameter, value);
	}

	public static void glTexParameteriv(int target, int parameter, long values) {
		if (parameter == GL_TEXTURE_SWIZZLE_RGBA) {
			for (int i = 0; i < 4; i++) VkGl.glTexParameterf(target, GL_TEXTURE_SWIZZLE_R + i, memGetInt(values + 4L * i));
		} else if (parameter != GL_TEXTURE_BORDER_COLOR) {
			VkGl.glTexParameterf(target, parameter, memGetInt(values));
		}
	}

	public static void glTexParameterfv(int target, int parameter, long values) {
		if (parameter != GL_TEXTURE_BORDER_COLOR) VkGl.glTexParameterf(target, parameter, memGetFloat(values));
	}

	public static void glGetTexParameteriv(int target, int parameter, long values) {
		GlTexture texture = texture(target);
		memPutInt(values, texture == null ? 0 : texture.parameter(parameter));
	}

	public static void glGetTexParameterfv(int target, int parameter, long values) {
		GlTexture texture = texture(target);
		memPutFloat(values, texture == null ? 0 : texture.parameter(parameter));
	}

	public static void glGetTexLevelParameteriv(int target, int level, int parameter, long values) {
		memPutInt(values, VkGl.glGetTexLevelParameteri(target, level, parameter));
	}

	public static void glGetTexLevelParameterfv(int target, int level, int parameter, long values) {
		memPutFloat(values, VkGl.glGetTexLevelParameteri(target, level, parameter));
	}

	public static void glTexBuffer(int target, int internalFormat, int buffer) {
		VkGl.texBuffer(target, internalFormat, buffer, 0, -1);
	}

	public static void glTexBufferRange(int target, int internalFormat, int buffer, long offset, long size) {
		if (offset % Gpu.context().texelBufferAlignment == 0) VkGl.texBuffer(target, internalFormat, buffer, offset, size);
	}

	public static void glTexImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, long pixels) {
		VkGl.texImage2D(target, level, internalFormat, width, height, format, type, pixels);
	}

	public static void glTexSubImage2D(int target, int level, int x, int y, int width, int height, int format, int type, long pixels) {
		VkGl.texSubImage2D(target, level, x, y, width, height, format, type, pixels);
	}

	public static void glTexStorage2D(int target, int levels, int internalFormat, int width, int height) {
		GlTexture texture = texture(target);
		if (target == GL_TEXTURE_2D && texture != null && width > 0 && height > 0 && levels > 0) texture.allocateLevels(internalFormat, width, height, levels);
	}

	public static void glTexImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, long pixels) {
		GlTexture texture = layered(target, depth);
		if (texture == null || width <= 0 || height <= 0 || depth <= 0) return;
		texture.allocateArray(level, internalFormat, width, height, depth);
		if (pixels != NULL || VkGl.unpackBuffer != null) VkGl.texSubImageLayers(texture, level, 0, 0, 0, width, height, depth, format, type, pixels);
	}

	public static void glTexSubImage3D(int target, int level, int x, int y, int z, int width, int height, int depth, int format, int type, long pixels) {
		GlTexture texture = texture(target);
		if (texture != null) VkGl.texSubImageLayers(texture, level, x, y, z, width, height, depth, format, type, pixels);
	}

	public static void glTexStorage3D(int target, int levels, int internalFormat, int width, int height, int depth) {
		GlTexture texture = layered(target, depth);
		if (texture != null && width > 0 && height > 0 && depth > 0 && levels > 0) texture.allocateLevels(internalFormat, width, height, depth, levels);
	}

	private static GlTexture layered(int target, int depth) {
		// The proxy targets have no texture.
		if (target != GL_TEXTURE_3D || depth > 1) return texture(target);
		if (!warnedAbout3D) LOGGER.warn("A mod uses a 3D texture with a depth of 1, which Pyroclast does not support. It stays empty.");
		warnedAbout3D = true;
		return null;
	}

	public static void glCompressedTexImage2D(int target, int level, int internalFormat, int width, int height, int border, int size, long pixels) {
		GlTexture texture = texture(target);
		if (texture == null || width <= 0 || height <= 0) return;
		texture.allocate(level, internalFormat, width, height);
		glCompressedTexSubImage2D(target, level, 0, 0, width, height, internalFormat, size, pixels);
	}

	public static void glCompressedTexSubImage2D(int target, int level, int x, int y, int width, int height, int format, int size, long pixels) {
		GlTexture texture = texture(target);
		int blockSize = switch (format) {
			case 0x83F0, 0x83F1 -> 8;
			case 0x83F2, 0x83F3 -> 16;
			default -> 0;
		};
		if (texture == null || blockSize == 0 || width <= 0 || height <= 0) return;
		int expected = (width + 3) / 4 * ((height + 3) / 4) * blockSize;
		if (size < expected) return;
		if (VkGl.unpackBuffer != null) {
			if (pixels < 0 || pixels + expected > VkGl.unpackBuffer.size) return;
			pixels += VkGl.unpackBuffer.host();
		}
		if (pixels == NULL) return;
		long decoded = nmemAllocChecked(4L * width * height);
		try {
			PixelFormats.decodeS3tc(format, pixels, width, height, decoded);
			texture.upload(level, x, y, width, height, new PixelFormats.Pixels(GL_RGBA, GL_UNSIGNED_BYTE), decoded, 4 * width);
		} finally {
			nmemFree(decoded);
		}
	}

	public static void glGetTexImage(int target, int level, int format, int type, long pixels) {
		VkGl.glGetTexImage(target, level, format, type, pixels);
	}

	public static void glReadPixels(int x, int y, int width, int height, int format, int type, long pixels) {
		VkGl.glReadPixels(x, y, width, height, format, type, pixels);
	}

	public static void glCopyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
		GlTexture texture = texture(target);
		if (texture == null || width <= 0 || height <= 0) return;
		texture.allocate(level, internalFormat, width, height);
		VkGl.glCopyTexSubImage2D(target, level, 0, 0, x, y, width, height);
	}

	public static void glCopyTexSubImage2D(int target, int level, int x, int y, int sourceX, int sourceY, int width, int height) {
		VkGl.glCopyTexSubImage2D(target, level, x, y, sourceX, sourceY, width, height);
	}

	public static void glGenerateMipmap(int target) {
		GlTexture texture = texture(target);
		if (texture != null) texture.generateMipmaps();
	}

	public static void glGenSamplers(int count, long names) {
		create(count, names, () -> SAMPLERS.add(n -> new SamplerState()));
	}

	public static void glDeleteSamplers(int count, long names) {
		delete(count, names, name -> {
			SamplerState sampler = SAMPLERS.remove(name);
			for (int i = 0; sampler != null && i < VkGl.TEXTURE_UNITS; i++) {
				if (VkGl.samplers[i] == sampler) VkGl.samplers[i] = null;
			}
		});
	}

	public static boolean glIsSampler(int name) {
		return SAMPLERS.get(name) != null;
	}

	public static void glBindSampler(int unit, int sampler) {
		if (unit >= 0 && unit < VkGl.TEXTURE_UNITS) VkGl.samplers[unit] = SAMPLERS.get(sampler);
	}

	public static void glSamplerParameteri(int sampler, int parameter, int value) {
		glSamplerParameterf(sampler, parameter, value);
	}

	public static void glSamplerParameterf(int sampler, int parameter, float value) {
		SamplerState state = SAMPLERS.get(sampler);
		if (state != null) state.set(parameter, value);
	}

	// ---- Framebuffers ----

	public static void glGenFramebuffers(int count, long names) {
		create(count, names, VkGl::glGenFramebuffers);
	}

	public static void glDeleteFramebuffers(int count, long names) {
		delete(count, names, VkGl::glDeleteFramebuffers);
	}

	public static boolean glIsFramebuffer(int name) {
		return VkGl.FRAMEBUFFERS.get(name) != null;
	}

	public static void glBindFramebuffer(int target, int name) {
		VkGl.glBindFramebuffer(target, name);
	}

	public static int glCheckFramebufferStatus(int target) {
		return VkGl.glCheckFramebufferStatus(target);
	}

	public static void glFramebufferTexture2D(int target, int attachment, int textureTarget, int name, int level) {
		VkGl.glFramebufferTexture2D(target, attachment, textureTarget, name, level);
	}

	public static void glFramebufferTexture(int target, int attachment, int name, int level) {
		VkGl.glFramebufferTexture2D(target, attachment, GL_TEXTURE_2D, name, level);
	}

	public static void glFramebufferTextureLayer(int target, int attachment, int name, int level, int layer) {
		VkGl.framebufferLayer(target, attachment, name, level, layer);
	}

	public static void glDrawBuffer(int buffer) {
		if (VkGl.drawFramebuffer.name != 0) VkGl.drawFramebuffer.setDrawBuffers(new int[] {drawBuffer(buffer)});
	}

	public static void glDrawBuffers(int count, long buffers) {
		if (VkGl.drawFramebuffer.name == 0 || count < 0 || count > GlFramebuffer.MAX_COLORS) return;
		int[] indices = new int[count];
		for (int i = 0; i < count; i++) indices[i] = drawBuffer(memGetInt(buffers + 4L * i));
		VkGl.drawFramebuffer.setDrawBuffers(indices);
	}

	private static int drawBuffer(int buffer) {
		int index = buffer - GL_COLOR_ATTACHMENT0;
		return index >= 0 && index < GlFramebuffer.MAX_COLORS ? index : -1;
	}

	public static void glReadBuffer(int buffer) {
		if (VkGl.readFramebuffer.name != 0) VkGl.readFramebuffer.setReadBuffer(drawBuffer(buffer));
	}

	public static void glGetFramebufferAttachmentParameteriv(int target, int attachment, int parameter, long values) {
		GlFramebuffer framebuffer = target == GL_READ_FRAMEBUFFER ? VkGl.readFramebuffer : VkGl.drawFramebuffer;
		boolean color = attachment >= GL_COLOR_ATTACHMENT0 && attachment < GL_COLOR_ATTACHMENT0 + GlFramebuffer.MAX_COLORS;
		boolean depth = attachment == GL_DEPTH_ATTACHMENT || attachment == GL_STENCIL_ATTACHMENT || attachment == GL_DEPTH_STENCIL_ATTACHMENT;
		GlFramebuffer.Attachment a = color || depth ? framebuffer.attachment(color ? attachment - GL_COLOR_ATTACHMENT0 : -1) : null;
		if (a != null && attachment == GL_STENCIL_ATTACHMENT && !a.texture().hasStencil()) a = null;
		if (a == null) {
			memPutInt(values, 0); // GL_NONE
			return;
		}
		boolean isTexture = VkGl.TEXTURES.get(a.texture().name) == a.texture();
		memPutInt(values, switch (parameter) {
			case GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE -> isTexture ? GL_TEXTURE : GL_RENDERBUFFER;
			case GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME -> a.texture().name;
			case GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL -> a.level();
			case GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LAYER -> a.layer();
			case GL_FRAMEBUFFER_ATTACHMENT_COLOR_ENCODING -> GL_LINEAR;
			case GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE, GL_FRAMEBUFFER_ATTACHMENT_GREEN_SIZE, GL_FRAMEBUFFER_ATTACHMENT_BLUE_SIZE,
				GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE -> color ? 8 : 0;
			case GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE -> depth ? 32 : 0;
			case GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE -> a.texture().hasStencil() ? 8 : 0;
			default -> 0;
		});
	}

	public static void glGenRenderbuffers(int count, long names) {
		create(count, names, VkGl::glGenRenderbuffers);
	}

	public static void glDeleteRenderbuffers(int count, long names) {
		delete(count, names, VkGl::glDeleteRenderbuffers);
	}

	public static boolean glIsRenderbuffer(int name) {
		return VkGl.RENDERBUFFERS.get(name) != null;
	}

	public static void glBindRenderbuffer(int target, int name) {
		VkGl.glBindRenderbuffer(target, name);
	}

	public static void glRenderbufferStorage(int target, int format, int width, int height) {
		VkGl.glRenderbufferStorage(target, format, width, height);
	}

	/** Multisampling is not supported, so a single sample has to do. */
	public static void glRenderbufferStorageMultisample(int target, int samples, int format, int width, int height) {
		VkGl.glRenderbufferStorage(target, format, width, height);
	}

	public static void glGetRenderbufferParameteriv(int target, int parameter, long values) {
		GlTexture r = VkGl.renderbuffer;
		memPutInt(values, r == null ? 0 : switch (parameter) {
			case GL_RENDERBUFFER_WIDTH -> r.width;
			case GL_RENDERBUFFER_HEIGHT -> r.height;
			case GL_RENDERBUFFER_INTERNAL_FORMAT -> r.internalFormat;
			default -> 0;
		});
	}

	public static void glFramebufferRenderbuffer(int target, int attachment, int renderbufferTarget, int name) {
		VkGl.glFramebufferRenderbuffer(target, attachment, renderbufferTarget, name);
	}

	public static void glBlitFramebuffer(int x0, int y0, int x1, int y1, int dx0, int dy0, int dx1, int dy1, int mask, int filter) {
		VkGl.glBlitFramebuffer(x0, y0, x1, y1, dx0, dy0, dx1, dy1, mask, filter);
	}

	// ---- Shaders ----

	public static int glCreateShader(int type) {
		return VkGl.glCreateShader(type);
	}

	public static void glShaderSource(int shader, int count, long strings, long lengths) {
		VkGl.nglShaderSource(shader, count, strings, lengths);
	}

	public static void glCompileShader(int shader) {}

	public static void glDeleteShader(int shader) {
		VkGl.glDeleteShader(shader);
	}

	public static boolean glIsShader(int shader) {
		return VkGl.SHADERS.get(shader) != null;
	}

	public static void glGetShaderiv(int shader, int parameter, long values) {
		GlProgram.GlShader s = VkGl.SHADERS.get(shader);
		memPutInt(values, s == null ? 0 : switch (parameter) {
			case GL_COMPILE_STATUS -> GL_TRUE;
			case GL_SHADER_TYPE -> s.type;
			case GL_SHADER_SOURCE_LENGTH -> s.source.length() + 1;
			default -> 0;
		});
	}

	public static void glGetShaderInfoLog(int shader, int size, long length, long target) {
		write("", size, length, target);
	}

	public static void glGetShaderSource(int shader, int size, long length, long target) {
		GlProgram.GlShader s = VkGl.SHADERS.get(shader);
		write(s == null ? "" : s.source, size, length, target);
	}

	/** Writes text as far as it fits, with a zero at the end. */
	private static void write(String text, int size, long length, long target) {
		int count = 0;
		if (size > 0 && target != NULL) {
			count = Math.min(text.length(), size - 1);
			for (int i = 0; i < count; i++) memPutByte(target + i, (byte) text.charAt(i));
			memPutByte(target + count, (byte) 0);
		}
		if (length != NULL) memPutInt(length, count);
	}

	public static int glCreateProgram() {
		return VkGl.glCreateProgram();
	}

	public static void glDeleteProgram(int program) {
		VkGl.glDeleteProgram(program);
	}

	public static boolean glIsProgram(int program) {
		return VkGl.PROGRAMS.get(program) != null;
	}

	public static void glAttachShader(int program, int shader) {
		VkGl.glAttachShader(program, shader);
	}

	public static void glDetachShader(int program, int shader) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		if (p != null) p.shaders.remove(VkGl.SHADERS.get(shader));
	}

	public static void glBindAttribLocation(int program, int location, long name) {
		VkGl.glBindAttribLocation(program, location, memUTF8(name));
	}

	public static void glBindFragDataLocation(int program, int location, long name) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		if (p != null) p.boundOutputs.put(memUTF8(name), location);
	}

	public static int glGetFragDataLocation(int program, long name) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		return p == null ? -1 : p.boundOutputs.getOrDefault(memUTF8(name), 0);
	}

	public static void glTransformFeedbackVaryings(int program, int count, long names, int mode) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		if (p == null) return;
		String[] outputs = new String[count];
		for (int i = 0; i < count; i++) outputs[i] = memUTF8(memGetAddress(names + 8L * i));
		p.feedback = count == 0 ? null : new GlslTranslator.Feedback(java.util.List.of(outputs), mode == GL_INTERLEAVED_ATTRIBS);
	}

	public static void glLinkProgram(int program) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		if (p == null) return;
		p.link();
		if (!p.linked) LOGGER.warn("A mod uses a shader that Pyroclast cannot translate. What it draws will be missing: {}", p.log);
	}

	public static void glValidateProgram(int program) {}

	public static void glUseProgram(int program) {
		VkGl.glUseProgram(program);
	}

	public static void glGetProgramiv(int program, int parameter, long values) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		memPutInt(values, p == null ? 0 : switch (parameter) {
			case GL_LINK_STATUS, GL_VALIDATE_STATUS -> GL_TRUE;
			case GL_ATTACHED_SHADERS -> p.shaders.size();
			case GL_ACTIVE_UNIFORMS -> p.uniformCount();
			case GL_ACTIVE_ATTRIBUTES -> p.attributes.size();
			case GL_ACTIVE_UNIFORM_BLOCKS -> p.blocks.size();
			case GL_ACTIVE_UNIFORM_MAX_LENGTH, GL_ACTIVE_ATTRIBUTE_MAX_LENGTH, GL_ACTIVE_UNIFORM_BLOCK_MAX_NAME_LENGTH -> 256;
			default -> 0;
		});
	}

	public static void glGetProgramInfoLog(int program, int size, long length, long target) {
		write("", size, length, target);
	}

	public static int glGetAttribLocation(int program, long name) {
		return VkGl.glGetAttribLocation(program, memUTF8(name));
	}

	public static void glGetActiveAttrib(int program, int index, int size, long length, long count, long type, long name) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		if (p == null || index < 0 || index >= p.attributes.size()) return;
		GlslTranslator.Attribute a = p.attributes.get(index);
		UniformType known = UniformType.byName(a.type());
		memPutInt(count, 1);
		memPutInt(type, known == null ? GL_FLOAT_VEC4 : known.glType());
		write(a.name(), size, length, name);
	}

	public static int glGetUniformLocation(int program, long name) {
		return VkGl.glGetUniformLocation(program, memUTF8(name));
	}

	public static void glGetActiveUniform(int program, int index, int size, long length, long count, long type, long name) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		if (p == null || index < 0 || index >= p.uniformCount()) return;
		memPutInt(count, p.uniformLength(index));
		memPutInt(type, p.uniformGlType(index));
		write(p.uniformName(index), size, length, name);
	}

	public static void glGetUniformfv(int program, int location, long values) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		if (p != null) p.read(location, values);
	}

	public static void glGetUniformiv(int program, int location, long values) {
		glGetUniformfv(program, location, values);
	}

	public static int glGetUniformBlockIndex(int program, long name) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		String text = memUTF8(name);
		if (p != null) {
			for (int i = 0; i < p.blocks.size(); i++) {
				if (p.blocks.get(i).name().equals(text)) return i;
			}
		}
		return GL_INVALID_INDEX;
	}

	public static void glUniformBlockBinding(int program, int block, int point) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		if (p != null && block >= 0 && block < p.blockPoints.length && point >= 0 && point < VkGl.UNIFORM_POINTS) p.blockPoints[block] = point;
	}

	public static void glGetActiveUniformBlockiv(int program, int block, int parameter, long values) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		if (p == null || block < 0 || block >= p.blockPoints.length) return;
		memPutInt(values, switch (parameter) {
			case GL_UNIFORM_BLOCK_BINDING -> p.blockPoints[block];
			case GL_UNIFORM_BLOCK_DATA_SIZE -> p.blocks.get(block).size();
			case GL_UNIFORM_BLOCK_NAME_LENGTH -> p.blocks.get(block).name().length() + 1;
			default -> 0;
		});
	}

	public static void glGetActiveUniformBlockName(int program, int block, int size, long length, long name) {
		GlProgram p = VkGl.PROGRAMS.get(program);
		if (p != null && block >= 0 && block < p.blocks.size()) write(p.blocks.get(block).name(), size, length, name);
	}

	private static void floats(int location, float... values) {
		if (VkGl.program == null) return;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkGl.program.setFloats(location, values.length, 1, memAddress(stack.floats(values)));
		}
	}

	private static void ints(int location, int... values) {
		if (VkGl.program == null) return;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkGl.program.setInts(location, values.length, 1, memAddress(stack.ints(values)));
		}
	}

	public static void glUniform1f(int location, float x) {
		floats(location, x);
	}

	public static void glUniform2f(int location, float x, float y) {
		floats(location, x, y);
	}

	public static void glUniform3f(int location, float x, float y, float z) {
		floats(location, x, y, z);
	}

	public static void glUniform4f(int location, float x, float y, float z, float w) {
		floats(location, x, y, z, w);
	}

	public static void glUniform1i(int location, int x) {
		ints(location, x);
	}

	public static void glUniform2i(int location, int x, int y) {
		ints(location, x, y);
	}

	public static void glUniform3i(int location, int x, int y, int z) {
		ints(location, x, y, z);
	}

	public static void glUniform4i(int location, int x, int y, int z, int w) {
		ints(location, x, y, z, w);
	}

	public static void glUniform1ui(int location, int x) {
		ints(location, x);
	}

	public static void glUniform2ui(int location, int x, int y) {
		ints(location, x, y);
	}

	public static void glUniform3ui(int location, int x, int y, int z) {
		ints(location, x, y, z);
	}

	public static void glUniform4ui(int location, int x, int y, int z, int w) {
		ints(location, x, y, z, w);
	}

	public static void glUniform1fv(int location, int count, long values) {
		if (VkGl.program != null) VkGl.program.setFloats(location, 1, count, values);
	}

	public static void glUniform2fv(int location, int count, long values) {
		if (VkGl.program != null) VkGl.program.setFloats(location, 2, count, values);
	}

	public static void glUniform3fv(int location, int count, long values) {
		if (VkGl.program != null) VkGl.program.setFloats(location, 3, count, values);
	}

	public static void glUniform4fv(int location, int count, long values) {
		if (VkGl.program != null) VkGl.program.setFloats(location, 4, count, values);
	}

	public static void glUniform1iv(int location, int count, long values) {
		if (VkGl.program != null) VkGl.program.setInts(location, 1, count, values);
	}

	public static void glUniform2iv(int location, int count, long values) {
		if (VkGl.program != null) VkGl.program.setInts(location, 2, count, values);
	}

	public static void glUniform3iv(int location, int count, long values) {
		if (VkGl.program != null) VkGl.program.setInts(location, 3, count, values);
	}

	public static void glUniform4iv(int location, int count, long values) {
		if (VkGl.program != null) VkGl.program.setInts(location, 4, count, values);
	}

	public static void glUniform1uiv(int location, int count, long values) {
		glUniform1iv(location, count, values);
	}

	public static void glUniform2uiv(int location, int count, long values) {
		glUniform2iv(location, count, values);
	}

	public static void glUniform3uiv(int location, int count, long values) {
		glUniform3iv(location, count, values);
	}

	public static void glUniform4uiv(int location, int count, long values) {
		glUniform4iv(location, count, values);
	}

	public static void glUniformMatrix2fv(int location, int count, boolean transpose, long values) {
		if (VkGl.program != null) VkGl.program.setMatrix(location, 2, count, transpose, values);
	}

	public static void glUniformMatrix3fv(int location, int count, boolean transpose, long values) {
		if (VkGl.program != null) VkGl.program.setMatrix(location, 3, count, transpose, values);
	}

	public static void glUniformMatrix4fv(int location, int count, boolean transpose, long values) {
		if (VkGl.program != null) VkGl.program.setMatrix(location, 4, count, transpose, values);
	}

	// ---- Buffers ----

	public static void glGenBuffers(int count, long names) {
		create(count, names, VkGl::glGenBuffers);
	}

	public static void glDeleteBuffers(int count, long names) {
		delete(count, names, VkGl::glDeleteBuffers);
	}

	public static boolean glIsBuffer(int name) {
		return VkGl.BUFFERS.get(name) != null;
	}

	public static void glBindBuffer(int target, int name) {
		VkGl.glBindBuffer(target, name);
	}

	public static void glBindBufferBase(int target, int index, int name) {
		glBindBufferRange(target, index, name, 0, Long.MAX_VALUE);
	}

	public static void glBindBufferRange(int target, int index, int name, long offset, long size) {
		VkGl.glBindBuffer(target, name);
		if (target == GL_UNIFORM_BUFFER && index >= 0 && index < VkGl.UNIFORM_POINTS) {
			VkGl.uniformBuffers[index] = VkGl.BUFFERS.get(name);
			VkGl.uniformOffsets[index] = offset;
			VkGl.uniformSizes[index] = size;
		} else if (target == GL_TRANSFORM_FEEDBACK_BUFFER && index >= 0 && index < Feedback.POINTS) {
			Feedback.buffers[index] = VkGl.BUFFERS.get(name);
			Feedback.offsets[index] = offset;
			Feedback.sizes[index] = size;
		}
	}

	public static void glBufferData(int target, long size, long data, int usage) {
		data(VkGl.bound(target), size, data);
	}

	private static void data(GlBuffer buffer, long size, long data) {
		if (buffer != null && size >= 0) buffer.data(data, size);
	}

	public static void glBufferSubData(int target, long offset, long size, long data) {
		GlBuffer buffer = VkGl.bound(target);
		if (buffer != null) buffer.subData(offset, size, data);
	}

	public static void glGetBufferSubData(int target, long offset, long size, long data) {
		read(VkGl.bound(target), offset, size, data);
	}

	private static void read(GlBuffer buffer, long offset, long size, long data) {
		if (buffer != null && offset >= 0 && size > 0 && offset + size <= buffer.size) memCopy(buffer.host() + offset, data, size);
	}

	public static void glCopyBufferSubData(int from, int to, long readOffset, long writeOffset, long size) {
		copy(VkGl.bound(from), VkGl.bound(to), readOffset, writeOffset, size);
	}

	private static void copy(GlBuffer source, GlBuffer target, long readOffset, long writeOffset, long size) {
		if (source != null && target != null && source != target) source.copyTo(target, readOffset, writeOffset, size);
	}

	public static long glMapBuffer(int target, int access) {
		return map(VkGl.bound(target), access);
	}

	private static long map(GlBuffer buffer, int access) {
		return buffer == null ? NULL : buffer.map(0, buffer.size, access != GL_READ_ONLY, false);
	}

	public static long glMapBufferRange(int target, long offset, long length, int access) {
		return map(VkGl.bound(target), offset, length, access);
	}

	private static long map(GlBuffer buffer, long offset, long length, int access) {
		if (buffer == null) return NULL;
		boolean overwrite = (access & GL_MAP_INVALIDATE_BUFFER_BIT) != 0
			|| (access & GL_MAP_INVALIDATE_RANGE_BIT) != 0 && offset == 0 && length == buffer.size;
		return buffer.map(offset, length, (access & GL_MAP_WRITE_BIT) != 0, overwrite);
	}

	/** Everything written to a mapping arrives when it is unmapped. */
	public static void glFlushMappedBufferRange(int target, long offset, long length) {}

	public static boolean glUnmapBuffer(int target) {
		return VkGl.glUnmapBuffer(target);
	}

	public static void glGetBufferParameteriv(int target, int parameter, long values) {
		GlBuffer buffer = VkGl.bound(target);
		memPutInt(values, buffer == null ? 0 : switch (parameter) {
			case GL_BUFFER_SIZE -> (int) buffer.size;
			case GL_BUFFER_MAPPED -> buffer.mapping() != NULL ? 1 : 0;
			case GL_BUFFER_USAGE -> GL_STATIC_DRAW;
			case GL_BUFFER_ACCESS -> GL_READ_WRITE;
			default -> 0;
		});
	}

	public static void glGetBufferPointerv(int target, int parameter, long values) {
		GlBuffer buffer = VkGl.bound(target);
		memPutAddress(values, buffer == null ? NULL : buffer.mapping());
	}

	// ---- Vertex arrays ----

	public static void glGenVertexArrays(int count, long names) {
		create(count, names, VkGl::glGenVertexArrays);
	}

	public static void glDeleteVertexArrays(int count, long names) {
		delete(count, names, VkGl::glDeleteVertexArrays);
	}

	public static boolean glIsVertexArray(int name) {
		return VkGl.VERTEX_ARRAYS.get(name) != null;
	}

	public static void glBindVertexArray(int name) {
		VkGl.glBindVertexArray(name);
	}

	public static void glEnableVertexAttribArray(int index) {
		VkGl.glEnableVertexAttribArray(index);
	}

	public static void glDisableVertexAttribArray(int index) {
		VkGl.glDisableVertexAttribArray(index);
	}

	public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long offset) {
		VkGl.glVertexAttribPointer(index, size, type, normalized, stride, offset);
	}

	public static void glVertexAttribIPointer(int index, int size, int type, int stride, long offset) {
		VkGl.glVertexAttribIPointer(index, size, type, stride, offset);
	}

	public static void glVertexAttribDivisor(int index, int divisor) {
		VkGl.vertexArray.source(index, index);
		VkGl.vertexArray.divisor(index, divisor);
	}

	public static void glVertexAttrib1f(int index, float x) {
		VkGl.attribute(index, x, 0, 0, 1);
	}

	public static void glVertexAttrib1fv(int index, long values) {
		VkGl.attribute(index, memGetFloat(values), 0f, 0f, 1f);
	}

	public static void glVertexAttribI1i(int index, int x) {
		VkGl.attribute(index, x, 0, 0, 1);
	}

	public static void glVertexAttribI1iv(int index, long values) {
		VkGl.attribute(index, memGetInt(values), 0f, 0f, 1f);
	}

	public static void glVertexAttribI1ui(int index, int x) {
		VkGl.attribute(index, x, 0, 0, 1);
	}

	public static void glVertexAttribI1uiv(int index, long values) {
		VkGl.attribute(index, memGetInt(values), 0f, 0f, 1f);
	}

	public static void glVertexAttrib2f(int index, float x, float y) {
		VkGl.attribute(index, x, y, 0, 1);
	}

	public static void glVertexAttrib2fv(int index, long values) {
		VkGl.attribute(index, memGetFloat(values), memGetFloat(values + 4), 0, 1);
	}

	public static void glVertexAttribI2i(int index, int x, int y) {
		VkGl.attribute(index, x, y, 0, 1);
	}

	public static void glVertexAttribI2iv(int index, long values) {
		VkGl.attribute(index, memGetInt(values), memGetInt(values + 4), 0, 1);
	}

	public static void glVertexAttribI2ui(int index, int x, int y) {
		VkGl.attribute(index, x, y, 0, 1);
	}

	public static void glVertexAttribI2uiv(int index, long values) {
		VkGl.attribute(index, memGetInt(values), memGetInt(values + 4), 0, 1);
	}

	public static void glVertexAttrib3f(int index, float x, float y, float z) {
		VkGl.attribute(index, x, y, z, 1);
	}

	public static void glVertexAttrib3fv(int index, long values) {
		VkGl.attribute(index, memGetFloat(values), memGetFloat(values + 4), memGetFloat(values + 8), 1);
	}

	public static void glVertexAttribI3i(int index, int x, int y, int z) {
		VkGl.attribute(index, x, y, z, 1);
	}

	public static void glVertexAttribI3iv(int index, long values) {
		VkGl.attribute(index, memGetInt(values), memGetInt(values + 4), memGetInt(values + 8), 1);
	}

	public static void glVertexAttribI3ui(int index, int x, int y, int z) {
		VkGl.attribute(index, x, y, z, 1);
	}

	public static void glVertexAttribI3uiv(int index, long values) {
		VkGl.attribute(index, memGetInt(values), memGetInt(values + 4), memGetInt(values + 8), 1);
	}

	public static void glVertexAttrib4f(int index, float x, float y, float z, float w) {
		VkGl.attribute(index, x, y, z, w);
	}

	public static void glVertexAttrib4fv(int index, long values) {
		VkGl.attribute(index, memGetFloat(values), memGetFloat(values + 4), memGetFloat(values + 8), memGetFloat(values + 12));
	}

	public static void glVertexAttribI4i(int index, int x, int y, int z, int w) {
		VkGl.attribute(index, x, y, z, w);
	}

	public static void glVertexAttribI4iv(int index, long values) {
		VkGl.attribute(index, memGetInt(values), memGetInt(values + 4), memGetInt(values + 8), memGetInt(values + 12));
	}

	public static void glVertexAttribI4ui(int index, int x, int y, int z, int w) {
		VkGl.attribute(index, x, y, z, w);
	}

	public static void glVertexAttribI4uiv(int index, long values) {
		VkGl.attribute(index, memGetInt(values), memGetInt(values + 4), memGetInt(values + 8), memGetInt(values + 12));
	}

	// ---- Buffers and vertex arrays by name ----

	// Newer than the version we report, but mods use these functions as soon as they have an address, and here all do.

	public static void glCreateBuffers(int count, long names) {
		glGenBuffers(count, names);
	}

	public static void glNamedBufferData(int name, long size, long data, int usage) {
		data(VkGl.BUFFERS.get(name), size, data);
	}

	public static void glNamedBufferSubData(int name, long offset, long size, long data) {
		GlBuffer buffer = VkGl.BUFFERS.get(name);
		if (buffer != null) buffer.subData(offset, size, data);
	}

	public static void glGetNamedBufferSubData(int name, long offset, long size, long data) {
		read(VkGl.BUFFERS.get(name), offset, size, data);
	}

	public static void glCopyNamedBufferSubData(int from, int to, long readOffset, long writeOffset, long size) {
		copy(VkGl.BUFFERS.get(from), VkGl.BUFFERS.get(to), readOffset, writeOffset, size);
	}

	public static long glMapNamedBuffer(int name, int access) {
		return map(VkGl.BUFFERS.get(name), access);
	}

	public static long glMapNamedBufferRange(int name, long offset, long length, int access) {
		return map(VkGl.BUFFERS.get(name), offset, length, access);
	}

	/** Everything written to a mapping arrives when it is unmapped. */
	public static void glFlushMappedNamedBufferRange(int name, long offset, long length) {}

	public static boolean glUnmapNamedBuffer(int name) {
		GlBuffer buffer = VkGl.BUFFERS.get(name);
		if (buffer != null) buffer.unmap();
		return true;
	}

	public static void glCreateVertexArrays(int count, long names) {
		glGenVertexArrays(count, names);
	}

	private static VertexArray vertexArray(int name) {
		VertexArray array = name == 0 ? null : VkGl.VERTEX_ARRAYS.get(name);
		return array == null ? VkGl.DEFAULT_VERTEX_ARRAY : array;
	}

	public static void glEnableVertexArrayAttrib(int name, int index) {
		vertexArray(name).enable(index, true);
	}

	public static void glDisableVertexArrayAttrib(int name, int index) {
		vertexArray(name).enable(index, false);
	}

	public static void glVertexArrayElementBuffer(int name, int buffer) {
		vertexArray(name).elements = VkGl.BUFFERS.get(buffer);
	}

	public static void glVertexArrayVertexBuffer(int name, int binding, int buffer, long offset, int stride) {
		vertexArray(name).buffer(binding, VkGl.BUFFERS.get(buffer), offset, stride);
	}

	public static void glVertexArrayBindingDivisor(int name, int binding, int divisor) {
		vertexArray(name).divisor(binding, divisor);
	}

	public static void glVertexArrayAttribBinding(int name, int index, int binding) {
		vertexArray(name).source(index, binding);
	}

	public static void glVertexArrayAttribFormat(int name, int index, int size, int type, boolean normalized, int offset) {
		vertexArray(name).format(index, size, type, normalized, false, offset);
	}

	public static void glVertexArrayAttribIFormat(int name, int index, int size, int type, int offset) {
		vertexArray(name).format(index, size, type, false, true, offset);
	}

	public static void glBindVertexBuffer(int binding, int buffer, long offset, int stride) {
		VkGl.vertexArray.buffer(binding, VkGl.BUFFERS.get(buffer), offset, stride);
	}

	public static void glVertexBindingDivisor(int binding, int divisor) {
		VkGl.vertexArray.divisor(binding, divisor);
	}

	public static void glVertexAttribBinding(int index, int binding) {
		VkGl.vertexArray.source(index, binding);
	}

	public static void glVertexAttribFormat(int index, int size, int type, boolean normalized, int offset) {
		VkGl.vertexArray.format(index, size, type, normalized, false, offset);
	}

	public static void glVertexAttribIFormat(int index, int size, int type, int offset) {
		VkGl.vertexArray.format(index, size, type, false, true, offset);
	}

	// ---- Drawing ----

	public static void glDrawArrays(int mode, int first, int count) {
		VkGl.drawArrays(mode, first, count, 1);
	}

	public static void glDrawArraysInstanced(int mode, int first, int count, int instances) {
		VkGl.drawArrays(mode, first, count, instances);
	}

	public static void glMultiDrawArrays(int mode, long firsts, long counts, int draws) {
		for (int i = 0; i < draws; i++) VkGl.drawArrays(mode, memGetInt(firsts + 4L * i), memGetInt(counts + 4L * i), 1);
	}

	public static void glDrawElements(int mode, int count, int type, long offset) {
		VkGl.drawElements(mode, count, type, offset, 1, 0);
	}

	public static void glDrawElementsBaseVertex(int mode, int count, int type, long offset, int baseVertex) {
		VkGl.drawElements(mode, count, type, offset, 1, baseVertex);
	}

	public static void glDrawRangeElements(int mode, int start, int end, int count, int type, long offset) {
		VkGl.drawElements(mode, count, type, offset, 1, 0);
	}

	public static void glDrawRangeElementsBaseVertex(int mode, int start, int end, int count, int type, long offset, int baseVertex) {
		VkGl.drawElements(mode, count, type, offset, 1, baseVertex);
	}

	public static void glDrawElementsInstanced(int mode, int count, int type, long offset, int instances) {
		VkGl.drawElements(mode, count, type, offset, instances, 0);
	}

	public static void glDrawElementsInstancedBaseVertex(int mode, int count, int type, long offset, int instances, int baseVertex) {
		VkGl.drawElements(mode, count, type, offset, instances, baseVertex);
	}

	public static void glMultiDrawElements(int mode, long counts, int type, long offsets, int draws) {
		for (int i = 0; i < draws; i++) VkGl.drawElements(mode, memGetInt(counts + 4L * i), type, memGetAddress(offsets + 8L * i), 1, 0);
	}

	public static void glMultiDrawElementsBaseVertex(int mode, long counts, int type, long offsets, int draws, long baseVertices) {
		for (int i = 0; i < draws; i++) {
			VkGl.drawElements(mode, memGetInt(counts + 4L * i), type, memGetAddress(offsets + 8L * i), 1, memGetInt(baseVertices + 4L * i));
		}
	}

	public static void glBeginTransformFeedback(int mode) {
		Feedback.begin();
	}

	public static void glEndTransformFeedback() {
		Feedback.end();
	}

	// Mods only see these with a newer OpenGL version, but some call them anyway.
	public static void glPauseTransformFeedback() {
		Feedback.pause(true);
	}

	public static void glResumeTransformFeedback() {
		Feedback.pause(false);
	}

	// ---- Queries of the GPU ----

	public static void glGenQueries(int count, long names) {
		create(count, names, () -> QUERIES.add(n -> new int[1]));
	}

	public static void glDeleteQueries(int count, long names) {
		delete(count, names, QUERIES::remove);
	}

	public static boolean glIsQuery(int name) {
		return QUERIES.get(name) != null;
	}

	public static void glBeginQuery(int target, int name) {
		RUNNING_QUERIES.put(target, name);
		int[] query = QUERIES.get(name);
		// Nothing is measured. Whatever a mod asks about counts as visible, so that it is drawn.
		if (query != null) query[0] = target == GL_SAMPLES_PASSED || target == GL_ANY_SAMPLES_PASSED ? 1 : 0;
	}

	public static void glEndQuery(int target) {
		RUNNING_QUERIES.remove(target);
	}

	public static void glQueryCounter(int name, int target) {}

	public static void glGetQueryiv(int target, int parameter, long values) {
		memPutInt(values, parameter == GL_CURRENT_QUERY ? RUNNING_QUERIES.getOrDefault(target, 0) : 32);
	}

	private static int queryResult(int name, int parameter) {
		int[] query = QUERIES.get(name);
		return parameter == GL_QUERY_RESULT_AVAILABLE ? 1 : query == null ? 0 : query[0];
	}

	public static void glGetQueryObjectiv(int name, int parameter, long values) {
		memPutInt(values, queryResult(name, parameter));
	}

	public static void glGetQueryObjectuiv(int name, int parameter, long values) {
		memPutInt(values, queryResult(name, parameter));
	}

	public static void glGetQueryObjecti64v(int name, int parameter, long values) {
		memPutLong(values, queryResult(name, parameter));
	}

	public static void glGetQueryObjectui64v(int name, int parameter, long values) {
		memPutLong(values, queryResult(name, parameter));
	}

	public static void glBeginConditionalRender(int name, int mode) {}

	public static void glEndConditionalRender() {}

	// Buffers keep their old contents for draws already made, so no mod has to wait for the GPU.
	public static long glFenceSync(int condition, int flags) {
		return 1;
	}

	public static boolean glIsSync(long sync) {
		return sync == 1;
	}

	public static void glDeleteSync(long sync) {}

	public static int glClientWaitSync(long sync, int flags, long timeout) {
		return GL_ALREADY_SIGNALED;
	}

	public static void glWaitSync(long sync, int flags, long timeout) {}

	public static void glGetSynciv(long sync, int parameter, int size, long length, long values) {
		if (length != NULL) memPutInt(length, 1);
		memPutInt(values, parameter == GL_SYNC_STATUS ? GL_SIGNALED : parameter == GL_OBJECT_TYPE ? GL_SYNC_FENCE : 0);
	}
}
