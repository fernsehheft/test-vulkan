package io.github.fernsehheft.pyroclast.mc1201.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL14.GL_FUNC_ADD;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK13.*;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkClearAttachment;
import org.lwjgl.vulkan.VkClearRect;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageBlit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The OpenGL functions Minecraft 1.20.1 calls, implemented on Vulkan.
 *
 * <p>{@code GlCallRedirector} rewrites the game's calls to LWJGL's OpenGL classes
 * into calls to the methods here with the same name and signature. No OpenGL
 * context exists and the OpenGL library is never loaded.
 */
@SuppressWarnings("unused") // Called from rewritten bytecode.
public final class VkGl {
	static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
	private static final int TEXTURE_UNITS = 32;
	private static final int MAX_ATTRIBUTES = 16;
	private static final int PROXY_TEXTURE_2D = 0x8064;

	private static final class VertexArray {
		GlBuffer elements;
		GlBuffer vertices;
		int stride;
		final int[] formats = new int[MAX_ATTRIBUTES];
		final int[] offsets = new int[MAX_ATTRIBUTES];
		final boolean[] enabled = new boolean[MAX_ATTRIBUTES];
		VertexLayout layout;

		VertexLayout layout() {
			if (layout == null) {
				int[] active = new int[MAX_ATTRIBUTES];
				for (int i = 0; i < MAX_ATTRIBUTES; i++) active[i] = enabled[i] ? formats[i] : VK_FORMAT_UNDEFINED;
				layout = VertexLayout.of(stride, active, offsets);
			}
			return layout;
		}
	}

	private static final NameTable<GlTexture> TEXTURES = new NameTable<>();
	private static final NameTable<GlBuffer> BUFFERS = new NameTable<>();
	private static final NameTable<VertexArray> VERTEX_ARRAYS = new NameTable<>();
	private static final NameTable<GlFramebuffer> FRAMEBUFFERS = new NameTable<>();
	private static final NameTable<GlProgram> PROGRAMS = new NameTable<>();
	private static final NameTable<GlProgram.GlShader> SHADERS = new NameTable<>();

	private static final GlFramebuffer DEFAULT_FRAMEBUFFER = new GlFramebuffer(0);
	private static final GlTexture[] units = new GlTexture[TEXTURE_UNITS];
	private static int activeUnit;
	private static GlBuffer arrayBuffer;
	private static final VertexArray DEFAULT_VERTEX_ARRAY = new VertexArray();
	private static VertexArray vertexArray = DEFAULT_VERTEX_ARRAY;
	private static GlFramebuffer drawFramebuffer = DEFAULT_FRAMEBUFFER;
	private static GlFramebuffer readFramebuffer = DEFAULT_FRAMEBUFFER;
	private static GlProgram program;

	private static int unpackAlignment = 4;
	private static int packAlignment = 4;
	private static int unpackRowLength;
	private static int unpackSkipRows;
	private static int unpackSkipPixels;
	private static int proxyWidth;

	private static boolean blend;
	private static int blendEquation = GL_FUNC_ADD;
	private static int srcRgb = GL_ONE;
	private static int dstRgb = GL_ZERO;
	private static int srcAlpha = GL_ONE;
	private static int dstAlpha = GL_ZERO;
	private static int colorMask = 0xF;
	private static boolean logicOpEnabled;
	private static int logicOp = GL_COPY;
	private static boolean wireframe;
	private static boolean cull;
	private static boolean depthTest;
	private static boolean depthMask = true;
	private static int depthFunction = GL_LESS;
	private static boolean polygonOffset;
	private static float offsetFactor;
	private static float offsetUnits;
	private static boolean scissorTest;
	private static final int[] scissor = new int[4];
	private static final int[] viewport = new int[4];
	private static final float[] clearColor = new float[4];
	private static float clearDepth = 1;

	/** Set while the game uploads vertices it draws exactly once. */
	private static boolean immediateUpload;
	private static GlTexture presentSource;
	private static int presentWidth;
	private static int presentHeight;
	private static long window;
	private static java.nio.file.Path cacheDirectory = java.nio.file.Path.of("pyroclast-cache");

	private VkGl() {}

	// ---- Hooks for the mixins ----

	public static void setCacheDirectory(java.nio.file.Path directory) {
		cacheDirectory = directory;
	}

	public static void setImmediateUpload(boolean immediate) {
		immediateUpload = immediate;
	}

	/** The texture that the next buffer swap shows. */
	public static void setPresentSource(int texture, int width, int height) {
		presentSource = TEXTURES.get(texture);
		presentWidth = width;
		presentHeight = height;
	}

	public static boolean isDefaultFramebufferBound() {
		return drawFramebuffer == DEFAULT_FRAMEBUFFER;
	}

	static VertexLayout vertexLayout(int vertexArray) {
		return VERTEX_ARRAYS.get(vertexArray).layout();
	}

	static GlBuffer buffer(int name) {
		return BUFFERS.get(name);
	}

	// ---- Window ----

	public static long glfwCreateWindow(int width, int height, CharSequence title, long monitor, long share) {
		GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
		return GLFW.glfwCreateWindow(width, height, title, monitor, 0L);
	}

	public static void glfwMakeContextCurrent(long handle) {
		if (handle == 0L || window != 0L) return;
		Gpu.init(handle, cacheDirectory);
		window = handle;
	}

	public static long glfwGetCurrentContext() {
		return window;
	}

	public static void glfwSwapInterval(int interval) {
		Gpu.swapchain().setVsync(interval != 0);
	}

	public static void glfwSwapBuffers(long handle) {
		Gpu.present(presentSource, presentWidth, presentHeight);
	}

	public static void glfwDestroyWindow(long handle) {
		if (handle == window) {
			Gpu.close();
			window = 0L;
		}
		GLFW.glfwDestroyWindow(handle);
	}

	public static GLCapabilities createCapabilities() {
		return null;
	}

	// ---- Queries ----

	public static int glGetError() {
		return GL_NO_ERROR;
	}

	public static String glGetString(int name) {
		return switch (name) {
			case GL_VENDOR -> Gpu.context().vendorName;
			case GL_RENDERER -> Gpu.context().deviceName;
			case GL_VERSION -> "Vulkan " + Gpu.context().apiVersion + " (Pyroclast, driver " + Gpu.context().driverVersion + ")";
			default -> "";
		};
	}

	public static int glGetInteger(int name) {
		return switch (name) {
			case GL_MAX_TEXTURE_SIZE -> Gpu.context().maxTextureSize;
			case GL_FRAMEBUFFER_BINDING -> drawFramebuffer.name;
			case GL_READ_FRAMEBUFFER_BINDING -> readFramebuffer.name;
			case GL_TEXTURE_BINDING_2D -> units[activeUnit] == null ? 0 : units[activeUnit].name;
			case GL_ACTIVE_TEXTURE -> GL_TEXTURE0 + activeUnit;
			case GL_CURRENT_PROGRAM -> program == null ? 0 : program.name;
			case GL_MAX_TEXTURE_IMAGE_UNITS -> TEXTURE_UNITS;
			default -> 0;
		};
	}

	// ---- State ----

	public static void glEnable(int capability) {
		set(capability, true);
	}

	public static void glDisable(int capability) {
		set(capability, false);
	}

	private static void set(int capability, boolean on) {
		switch (capability) {
			case GL_BLEND -> blend = on;
			case GL_DEPTH_TEST -> depthTest = on;
			case GL_CULL_FACE -> cull = on;
			case GL_SCISSOR_TEST -> scissorTest = on;
			case GL_POLYGON_OFFSET_FILL -> polygonOffset = on;
			case GL_COLOR_LOGIC_OP -> logicOpEnabled = on;
			default -> { }
		}
	}

	public static void glScissor(int x, int y, int width, int height) {
		scissor[0] = x;
		scissor[1] = y;
		scissor[2] = width;
		scissor[3] = height;
	}

	public static void glViewport(int x, int y, int width, int height) {
		viewport[0] = x;
		viewport[1] = y;
		viewport[2] = width;
		viewport[3] = height;
	}

	public static void glDepthFunc(int function) {
		depthFunction = function;
	}

	public static void glDepthMask(boolean write) {
		depthMask = write;
	}

	public static void glBlendFunc(int source, int destination) {
		glBlendFuncSeparate(source, destination, source, destination);
	}

	public static void glBlendFuncSeparate(int sourceRgb, int destinationRgb, int sourceAlpha, int destinationAlpha) {
		srcRgb = sourceRgb;
		dstRgb = destinationRgb;
		srcAlpha = sourceAlpha;
		dstAlpha = destinationAlpha;
	}

	public static void glBlendEquation(int equation) {
		blendEquation = equation;
	}

	public static void glLogicOp(int op) {
		logicOp = op;
	}

	public static void glColorMask(boolean r, boolean g, boolean b, boolean a) {
		colorMask = (r ? VK_COLOR_COMPONENT_R_BIT : 0) | (g ? VK_COLOR_COMPONENT_G_BIT : 0)
			| (b ? VK_COLOR_COMPONENT_B_BIT : 0) | (a ? VK_COLOR_COMPONENT_A_BIT : 0);
	}

	public static void glPolygonMode(int face, int mode) {
		wireframe = mode == GL_LINE;
	}

	public static void glPolygonOffset(float factor, float units) {
		offsetFactor = factor;
		offsetUnits = units;
	}

	// The game has no stencil attachment, so stencil state has nothing to act on.
	public static void glStencilFunc(int function, int reference, int mask) {}

	public static void glStencilMask(int mask) {}

	public static void glStencilOp(int stencilFail, int depthFail, int pass) {}

	public static void glClearStencil(int value) {}

	// ---- Clearing ----

	public static void glClearColor(float r, float g, float b, float a) {
		clearColor[0] = r;
		clearColor[1] = g;
		clearColor[2] = b;
		clearColor[3] = a;
	}

	public static void glClearDepth(double depth) {
		clearDepth = (float) depth;
	}

	public static void glClear(int mask) {
		GlFramebuffer fb = drawFramebuffer;
		if (!fb.complete()) return;
		boolean color = (mask & GL_COLOR_BUFFER_BIT) != 0 && fb.color != null && colorMask != 0;
		boolean depth = (mask & GL_DEPTH_BUFFER_BIT) != 0 && fb.depth != null && depthMask;
		if (!color && !depth) return;
		if (!scissorTest && !RenderPasses.isActive(fb)) {
			fb.deferClear(color, depth, clearColor, clearDepth);
			return;
		}
		int x = 0;
		int y = 0;
		int right = fb.width();
		int top = fb.height();
		if (scissorTest) {
			x = Math.max(0, scissor[0]);
			y = Math.max(0, scissor[1]);
			right = Math.min(right, scissor[0] + scissor[2]);
			top = Math.min(top, scissor[1] + scissor[3]);
			if (right <= x || top <= y) return;
		}
		RenderPasses.begin(fb);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkClearAttachment.Buffer attachments = VkClearAttachment.calloc((color ? 1 : 0) + (depth ? 1 : 0), stack);
			if (color) {
				attachments.get(0).aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).colorAttachment(0);
				for (int i = 0; i < 4; i++) attachments.get(0).clearValue().color().float32(i, clearColor[i]);
			}
			if (depth) {
				VkClearAttachment attachment = attachments.get(attachments.capacity() - 1).aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT);
				attachment.clearValue().depthStencil().depth(clearDepth);
			}
			VkClearRect.Buffer rect = VkClearRect.calloc(1, stack).layerCount(1);
			rect.rect().offset().set(x, y);
			rect.rect().extent().set(right - x, top - y);
			vkCmdClearAttachments(Gpu.mainCmd(), attachments, rect);
		}
	}

	// ---- Textures ----

	public static int glGenTextures() {
		return TEXTURES.add(GlTexture::new);
	}

	public static void glGenTextures(int[] names) {
		for (int i = 0; i < names.length; i++) names[i] = glGenTextures();
	}

	public static void glDeleteTextures(int name) {
		GlTexture texture = TEXTURES.remove(name);
		if (texture == null) return;
		for (int i = 0; i < TEXTURE_UNITS; i++) {
			if (units[i] == texture) units[i] = null;
		}
		if (presentSource == texture) presentSource = null;
		texture.destroy();
	}

	public static void glDeleteTextures(int[] names) {
		for (int name : names) glDeleteTextures(name);
	}

	public static void glActiveTexture(int unit) {
		activeUnit = unit - GL_TEXTURE0;
	}

	public static void glBindTexture(int target, int name) {
		units[activeUnit] = TEXTURES.get(name);
	}

	public static void glTexParameteri(int target, int parameter, int value) {
		glTexParameterf(target, parameter, value);
	}

	public static void glTexParameterf(int target, int parameter, float value) {
		if (units[activeUnit] != null) units[activeUnit].parameter(parameter, value);
	}

	public static int glGetTexLevelParameteri(int target, int level, int parameter) {
		if (target == PROXY_TEXTURE_2D) return proxyWidth;
		GlTexture texture = units[activeUnit];
		if (texture == null || texture.image == null) return 0;
		return switch (parameter) {
			case GL_TEXTURE_WIDTH -> Math.max(1, texture.width >> level);
			case GL_TEXTURE_HEIGHT -> Math.max(1, texture.height >> level);
			default -> 0;
		};
	}

	public static void glTexImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type,
									IntBuffer pixels) {
		if (target == PROXY_TEXTURE_2D) {
			proxyWidth = Math.max(width, height) <= Gpu.context().maxTextureSize ? width : 0;
			return;
		}
		GlTexture texture = units[activeUnit];
		if (texture == null || width <= 0 || height <= 0) return;
		texture.allocate(level, internalFormat, width, height);
		if (pixels != null) glTexSubImage2D(target, level, 0, 0, width, height, format, type, pixels);
	}

	public static void glTexSubImage2D(int target, int level, int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
		glTexSubImage2D(target, level, x, y, width, height, format, type, memAddress(pixels));
	}

	public static void glTexSubImage2D(int target, int level, int x, int y, int width, int height, int format, int type, long pixels) {
		GlTexture texture = units[activeUnit];
		if (texture == null) return;
		if (type != GL_UNSIGNED_BYTE && type != 0x8367 /* UNSIGNED_INT_8_8_8_8_REV */) throw new IllegalArgumentException("Unsupported pixel type " + type);
		int components = components(format);
		int row = unpackRowLength > 0 ? unpackRowLength : width;
		int rowBytes = GlslTranslator.align(row * components, unpackAlignment);
		long start = pixels + (long) unpackSkipRows * rowBytes + (long) unpackSkipPixels * components;
		texture.upload(level, x, y, width, height, components, start, row, unpackAlignment);
	}

	private static int components(int format) {
		return switch (format) {
			case GL_RED, GL_ALPHA, GL_LUMINANCE, GL_DEPTH_COMPONENT -> 1;
			case GL_RG, GL_LUMINANCE_ALPHA -> 2;
			case GL_RGB -> 3;
			case GL_RGBA -> 4;
			default -> throw new IllegalArgumentException("Unsupported pixel format 0x" + Integer.toHexString(format));
		};
	}

	public static void glGetTexImage(int target, int level, int format, int type, long pixels) {
		GlTexture texture = units[activeUnit];
		if (texture == null || texture.image == null) return;
		texture.download(level, 0, 0, Math.max(1, texture.width >> level), Math.max(1, texture.height >> level),
			components(format), format == GL_DEPTH_COMPONENT, pixels, packAlignment);
	}

	public static void glReadPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
		glReadPixels(x, y, width, height, format, type, memAddress(pixels));
	}

	public static void glReadPixels(int x, int y, int width, int height, int format, int type, long pixels) {
		GlTexture source = format == GL_DEPTH_COMPONENT ? readFramebuffer.depth : readFramebuffer.color;
		if (source == null || source.image == null) return;
		source.download(0, x, y, width, height, components(format), format == GL_DEPTH_COMPONENT, pixels, packAlignment);
	}

	public static void glPixelStorei(int parameter, int value) {
		switch (parameter) {
			case GL_UNPACK_ALIGNMENT -> unpackAlignment = value;
			case GL_PACK_ALIGNMENT -> packAlignment = value;
			case GL_UNPACK_ROW_LENGTH -> unpackRowLength = value;
			case GL_UNPACK_SKIP_ROWS -> unpackSkipRows = value;
			case GL_UNPACK_SKIP_PIXELS -> unpackSkipPixels = value;
			default -> { }
		}
	}

	public static void glCopyTexSubImage2D(int target, int level, int x, int y, int sourceX, int sourceY, int width, int height) {
		GlTexture texture = units[activeUnit];
		GlTexture source = texture != null && texture.isDepth() ? readFramebuffer.depth : readFramebuffer.color;
		if (texture == null || source == null) return;
		copy(source, sourceX, sourceY, sourceX + width, sourceY + height, texture, level, x, y, x + width, y + height, false);
	}

	/** Fixed-function pixel drawing does not exist in Vulkan, and no vanilla code path reaches this. */
	public static void glDrawPixels(int width, int height, int format, int type, long pixels) {
		throw new UnsupportedOperationException("glDrawPixels is not available with Pyroclast");
	}

	// ---- Framebuffers ----

	public static int glGenFramebuffers() {
		return FRAMEBUFFERS.add(GlFramebuffer::new);
	}

	public static void glDeleteFramebuffers(int name) {
		GlFramebuffer framebuffer = FRAMEBUFFERS.remove(name);
		if (framebuffer == null) return;
		if (RenderPasses.isActive(framebuffer)) RenderPasses.end();
		framebuffer.flushClear();
		if (drawFramebuffer == framebuffer) drawFramebuffer = DEFAULT_FRAMEBUFFER;
		if (readFramebuffer == framebuffer) readFramebuffer = DEFAULT_FRAMEBUFFER;
	}

	public static void glBindFramebuffer(int target, int name) {
		GlFramebuffer framebuffer = name == 0 ? DEFAULT_FRAMEBUFFER : FRAMEBUFFERS.get(name);
		if (framebuffer == null) framebuffer = DEFAULT_FRAMEBUFFER;
		if (target != GL_READ_FRAMEBUFFER) drawFramebuffer = framebuffer;
		if (target != GL_DRAW_FRAMEBUFFER) readFramebuffer = framebuffer;
	}

	public static void glFramebufferTexture2D(int target, int attachment, int textureTarget, int name, int level) {
		GlFramebuffer fb = target == GL_READ_FRAMEBUFFER ? readFramebuffer : drawFramebuffer;
		if (fb == DEFAULT_FRAMEBUFFER) return;
		if (level != 0) throw new IllegalArgumentException("Rendering to mip level " + level + " is not supported");
		if (RenderPasses.isActive(fb)) RenderPasses.end();
		fb.flushClear();
		if (attachment == GL_COLOR_ATTACHMENT0) fb.color = TEXTURES.get(name);
		else if (attachment == GL_DEPTH_ATTACHMENT || attachment == GL_DEPTH_STENCIL_ATTACHMENT) fb.depth = TEXTURES.get(name);
	}

	public static int glCheckFramebufferStatus(int target) {
		GlFramebuffer fb = target == GL_READ_FRAMEBUFFER ? readFramebuffer : drawFramebuffer;
		return fb == DEFAULT_FRAMEBUFFER || fb.complete() ? GL_FRAMEBUFFER_COMPLETE : GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT;
	}

	// The game only attaches textures. Renderbuffer names exist so that callers do not fail.
	public static int glGenRenderbuffers() {
		return 1;
	}

	public static void glDeleteRenderbuffers(int name) {}

	public static void glBindRenderbuffer(int target, int name) {}

	public static void glRenderbufferStorage(int target, int format, int width, int height) {}

	public static void glFramebufferRenderbuffer(int target, int attachment, int renderbufferTarget, int name) {
		throw new UnsupportedOperationException("Renderbuffers are not available with Pyroclast");
	}

	public static void glBlitFramebuffer(int x0, int y0, int x1, int y1, int dx0, int dy0, int dx1, int dy1, int mask, int filter) {
		if ((mask & GL_COLOR_BUFFER_BIT) != 0 && readFramebuffer.color != null && drawFramebuffer.color != null) {
			copy(readFramebuffer.color, x0, y0, x1, y1, drawFramebuffer.color, 0, dx0, dy0, dx1, dy1, filter == GL_LINEAR);
		}
		if ((mask & GL_DEPTH_BUFFER_BIT) != 0 && readFramebuffer.depth != null && drawFramebuffer.depth != null) {
			copy(readFramebuffer.depth, x0, y0, x1, y1, drawFramebuffer.depth, 0, dx0, dy0, dx1, dy1, false);
		}
	}

	private static void copy(GlTexture from, int x0, int y0, int x1, int y1, GlTexture to, int level, int dx0, int dy0, int dx1, int dy1,
							 boolean linear) {
		if (from.image == null || to.image == null || from == to) return;
		if (from.pendingClear != null) from.pendingClear.flushClear();
		if (to.pendingClear != null) to.pendingClear.flushClear();
		RenderPasses.end();
		VkCommandBuffer cmd = Gpu.mainCmd();
		from.prepareRead(cmd);
		to.prepareWrite(cmd);
		from.usedInFrame = to.usedInFrame = Gpu.frame();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
			region.srcSubresource().set(from.aspect(), 0, 0, 1);
			region.srcOffsets(0).set(clamp(x0, from.width), clamp(y0, from.height), 0);
			region.srcOffsets(1).set(clamp(x1, from.width), clamp(y1, from.height), 1);
			region.dstSubresource().set(to.aspect(), level, 0, 1);
			region.dstOffsets(0).set(clamp(dx0, to.width >> level), clamp(dy0, to.height >> level), 0);
			region.dstOffsets(1).set(clamp(dx1, to.width >> level), clamp(dy1, to.height >> level), 1);
			vkCmdBlitImage(cmd, from.image.handle, from.image.layout(), to.image.handle, to.image.layout(), region,
				linear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST);
		}
	}

	private static int clamp(int value, int max) {
		return Math.max(0, Math.min(value, max));
	}

	// ---- Shaders ----

	public static int glCreateShader(int type) {
		return SHADERS.add(name -> new GlProgram.GlShader(type == GL_VERTEX_SHADER));
	}

	public static void nglShaderSource(int shader, int count, long strings, long lengths) {
		StringBuilder source = new StringBuilder();
		for (int i = 0; i < count; i++) source.append(memUTF8(memGetAddress(strings + (long) i * Long.BYTES)));
		SHADERS.get(shader).source = source.toString();
	}

	/** Stages are compiled together when the program is linked, because their interfaces must match. */
	public static void glCompileShader(int shader) {}

	public static int glGetShaderi(int shader, int parameter) {
		return parameter == GL_COMPILE_STATUS ? GL_TRUE : 0;
	}

	public static String glGetShaderInfoLog(int shader, int length) {
		return "";
	}

	public static void glDeleteShader(int shader) {
		SHADERS.remove(shader);
	}

	public static int glCreateProgram() {
		return PROGRAMS.add(GlProgram::new);
	}

	public static void glAttachShader(int program, int shader) {
		PROGRAMS.get(program).shaders.add(SHADERS.get(shader));
	}

	public static void glBindAttribLocation(int program, int location, CharSequence name) {
		PROGRAMS.get(program).boundAttributes.put(name.toString(), location);
	}

	public static void glLinkProgram(int name) {
		GlProgram program = PROGRAMS.get(name);
		program.link();
		if (!program.linked) LOGGER.error("Could not translate shader program {}: {}", name, program.log);
	}

	public static int glGetProgrami(int name, int parameter) {
		GlProgram program = PROGRAMS.get(name);
		return parameter == GL_LINK_STATUS && program != null && program.linked ? GL_TRUE : 0;
	}

	public static String glGetProgramInfoLog(int name, int length) {
		return PROGRAMS.get(name).log;
	}

	public static void glDeleteProgram(int name) {
		GlProgram old = PROGRAMS.remove(name);
		if (old == null) return;
		if (program == old) program = null;
		old.destroy();
	}

	public static void glUseProgram(int name) {
		program = PROGRAMS.get(name);
	}

	public static int glGetUniformLocation(int name, CharSequence uniform) {
		GlProgram program = PROGRAMS.get(name);
		return program == null ? -1 : program.location(uniform.toString());
	}

	public static int glGetAttribLocation(int name, CharSequence attribute) {
		for (GlslTranslator.Attribute a : PROGRAMS.get(name).attributes) {
			if (a.name().contentEquals(attribute)) return a.location();
		}
		return -1;
	}

	public static void glUniform1i(int location, int value) {
		if (program == null) return;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			program.setInts(location, 1, 1, memAddress(stack.ints(value)));
		}
	}

	public static void glUniform1iv(int location, IntBuffer values) {
		if (program != null) program.setInts(location, 1, values.remaining(), memAddress(values));
	}

	public static void glUniform2iv(int location, IntBuffer values) {
		if (program != null) program.setInts(location, 2, values.remaining() / 2, memAddress(values));
	}

	public static void glUniform3iv(int location, IntBuffer values) {
		if (program != null) program.setInts(location, 3, values.remaining() / 3, memAddress(values));
	}

	public static void glUniform4iv(int location, IntBuffer values) {
		if (program != null) program.setInts(location, 4, values.remaining() / 4, memAddress(values));
	}

	public static void glUniform1fv(int location, FloatBuffer values) {
		if (program != null) program.setFloats(location, 1, values.remaining(), memAddress(values));
	}

	public static void glUniform2fv(int location, FloatBuffer values) {
		if (program != null) program.setFloats(location, 2, values.remaining() / 2, memAddress(values));
	}

	public static void glUniform3fv(int location, FloatBuffer values) {
		if (program != null) program.setFloats(location, 3, values.remaining() / 3, memAddress(values));
	}

	public static void glUniform4fv(int location, FloatBuffer values) {
		if (program != null) program.setFloats(location, 4, values.remaining() / 4, memAddress(values));
	}

	public static void glUniformMatrix2fv(int location, boolean transpose, FloatBuffer values) {
		if (program != null) program.setMatrix(location, 2, values.remaining() / 4, transpose, memAddress(values));
	}

	public static void glUniformMatrix3fv(int location, boolean transpose, FloatBuffer values) {
		if (program != null) program.setMatrix(location, 3, values.remaining() / 9, transpose, memAddress(values));
	}

	public static void glUniformMatrix4fv(int location, boolean transpose, FloatBuffer values) {
		if (program != null) program.setMatrix(location, 4, values.remaining() / 16, transpose, memAddress(values));
	}

	// ---- Buffers and vertex arrays ----

	public static int glGenBuffers() {
		return BUFFERS.add(GlBuffer::new);
	}

	public static void glDeleteBuffers(int name) {
		GlBuffer buffer = BUFFERS.remove(name);
		if (buffer == null) return;
		if (arrayBuffer == buffer) arrayBuffer = null;
		if (vertexArray.elements == buffer) vertexArray.elements = null;
		buffer.release();
	}

	public static void glBindBuffer(int target, int name) {
		if (target == GL_ARRAY_BUFFER) arrayBuffer = BUFFERS.get(name);
		else if (target == GL_ELEMENT_ARRAY_BUFFER) vertexArray.elements = BUFFERS.get(name);
		else throw new IllegalArgumentException("Unsupported buffer target 0x" + Integer.toHexString(target));
	}

	private static GlBuffer bound(int target) {
		return target == GL_ELEMENT_ARRAY_BUFFER ? vertexArray.elements : arrayBuffer;
	}

	public static void glBufferData(int target, ByteBuffer data, int usage) {
		GlBuffer buffer = bound(target);
		if (buffer == null) return;
		if (immediateUpload) buffer.streamData(memAddress(data), data.remaining());
		else buffer.data(memAddress(data), data.remaining());
	}

	public static void glBufferData(int target, long size, int usage) {
		GlBuffer buffer = bound(target);
		if (buffer != null) buffer.data(NULL, size);
	}

	public static ByteBuffer glMapBuffer(int target, int access) {
		return bound(target).map();
	}

	public static boolean glUnmapBuffer(int target) {
		bound(target).unmap();
		return true;
	}

	public static int glGenVertexArrays() {
		return VERTEX_ARRAYS.add(name -> new VertexArray());
	}

	public static void glDeleteVertexArrays(int name) {
		VertexArray old = VERTEX_ARRAYS.remove(name);
		if (old != null && old == vertexArray) vertexArray = DEFAULT_VERTEX_ARRAY;
	}

	public static void glBindVertexArray(int name) {
		VertexArray array = name == 0 ? null : VERTEX_ARRAYS.get(name);
		vertexArray = array == null ? DEFAULT_VERTEX_ARRAY : array;
	}

	public static void glEnableVertexAttribArray(int index) {
		vertexArray.enabled[index] = true;
		vertexArray.layout = null;
	}

	public static void glDisableVertexAttribArray(int index) {
		vertexArray.enabled[index] = false;
		vertexArray.layout = null;
	}

	public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long offset) {
		attribute(index, size, type, normalized, false, stride, offset);
	}

	public static void glVertexAttribIPointer(int index, int size, int type, int stride, long offset) {
		attribute(index, size, type, false, true, stride, offset);
	}

	/** All attributes of a vertex array come from the buffer that was bound last, as the game always sets them up. */
	private static void attribute(int index, int size, int type, boolean normalized, boolean integer, int stride, long offset) {
		vertexArray.vertices = arrayBuffer;
		vertexArray.stride = stride;
		vertexArray.formats[index] = VertexLayout.format(size, type, normalized, integer, stride - (int) offset);
		vertexArray.offsets[index] = (int) offset;
		vertexArray.layout = null;
	}

	// ---- Drawing ----

	public static void glDrawElements(int mode, int count, int type, long offset) {
		GlBuffer vertices = vertexArray.vertices;
		GlBuffer elements = vertexArray.elements;
		if (count <= 0 || vertices == null || elements == null || vertices.buffer == 0 || elements.buffer == 0) return;
		if (!Draws.prepare(vertexArray.layout(), mode, true)) return;
		Draws.bindVertices(vertices.buffer, vertices.offset);
		int indexSize = type == GL_UNSIGNED_INT ? 4 : type == GL_UNSIGNED_SHORT ? 2 : 0;
		if (indexSize == 0) throw new IllegalArgumentException("Unsupported index type " + type);
		// Buffer ranges start at multiples of the index size, so one binding serves every range of a buffer.
		Draws.bindIndices(elements.buffer, indexSize);
		vkCmdDrawIndexed(Gpu.mainCmd(), count, 1, (int) ((elements.offset + offset) / indexSize), 0, 0);
	}

	/** Reads the current state for {@link Draws}. */
	static final class State {
		private State() {}

		static GlProgram program() {
			return program;
		}

		static GlFramebuffer framebuffer() {
			return drawFramebuffer;
		}

		static GlTexture texture(int unit) {
			return units[unit];
		}

		static long blendKey() {
			// A logic op replaces blending.
			return blend && !logicOpEnabled ? Pipelines.packBlend(blendEquation, srcRgb, dstRgb, srcAlpha, dstAlpha) : 0;
		}

		static int colorMask() {
			return colorMask;
		}

		static int logicOp() {
			return logicOpEnabled ? Pipelines.logicOp(logicOp) : -1;
		}

		static boolean wireframe() {
			return wireframe;
		}

		static boolean cull() {
			return cull;
		}

		static boolean depthTest() {
			return depthTest;
		}

		static boolean depthWrite() {
			return depthTest && depthMask;
		}

		static int compareOp() {
			return Pipelines.compareOp(depthFunction);
		}

		static boolean depthBias() {
			return polygonOffset;
		}

		static float biasFactor() {
			return offsetFactor;
		}

		static float biasUnits() {
			return offsetUnits;
		}

		static boolean scissorTest() {
			return scissorTest;
		}

		static int[] scissor() {
			return scissor;
		}

		static int[] viewport() {
			return viewport;
		}
	}
}
