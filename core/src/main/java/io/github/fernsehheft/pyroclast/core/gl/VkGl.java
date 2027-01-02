package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL33.*;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.core.VulkanImage;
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
	static final int TEXTURE_UNITS = 32;
	static final int UNIFORM_POINTS = 32;
	private static int draws;
	private static final int PROXY_TEXTURE_2D = 0x8064;

	static final NameTable<GlTexture> TEXTURES = new NameTable<>();
	static final NameTable<GlTexture> RENDERBUFFERS = new NameTable<>();
	static final NameTable<GlBuffer> BUFFERS = new NameTable<>();
	static final NameTable<VertexArray> VERTEX_ARRAYS = new NameTable<>();
	static final NameTable<GlFramebuffer> FRAMEBUFFERS = new NameTable<>();
	static final NameTable<GlProgram> PROGRAMS = new NameTable<>();
	static final NameTable<GlProgram.GlShader> SHADERS = new NameTable<>();

	static final GlFramebuffer DEFAULT_FRAMEBUFFER = new GlFramebuffer(0);
	static final GlTexture[] units = new GlTexture[TEXTURE_UNITS];
	/** Sampler objects, which replace the settings of the texture in the same unit. */
	static final SamplerState[] samplers = new SamplerState[TEXTURE_UNITS];
	/** Buffer textures have a binding of their own in every unit. */
	static final GlTexture[] bufferUnits = new GlTexture[TEXTURE_UNITS];
	/** So do arrays of textures. */
	static final GlTexture[] arrayUnits = new GlTexture[TEXTURE_UNITS];
	static final GlTexture[] volumeUnits = new GlTexture[TEXTURE_UNITS];
	static int activeUnit;
	static GlBuffer arrayBuffer;
	static final VertexArray DEFAULT_VERTEX_ARRAY = new VertexArray();
	static VertexArray vertexArray = DEFAULT_VERTEX_ARRAY;
	static int vertexArrayName;
	static GlFramebuffer drawFramebuffer = DEFAULT_FRAMEBUFFER;
	static GlFramebuffer readFramebuffer = DEFAULT_FRAMEBUFFER;
	static GlProgram program;
	static GlTexture renderbuffer;
	static GlBuffer packBuffer;
	static GlBuffer unpackBuffer;
	static GlBuffer copyReadBuffer;
	static GlBuffer copyWriteBuffer;
	static GlBuffer uniformBuffer;
	static GlBuffer textureBuffer;
	static final GlBuffer[] uniformBuffers = new GlBuffer[UNIFORM_POINTS];
	static final long[] uniformOffsets = new long[UNIFORM_POINTS];
	static final long[] uniformSizes = new long[UNIFORM_POINTS];

	static int unpackAlignment = 4;
	static int packAlignment = 4;
	static int unpackRowLength;
	static int unpackSkipRows;
	static int unpackSkipPixels;
	private static int unpackImageHeight;
	private static int unpackSkipImages;
	static int packRowLength;
	static int packSkipRows;
	static int packSkipPixels;
	static int proxyWidth;

	static boolean blend;
	static int blendEquation = GL_FUNC_ADD;
	static int blendEquationAlpha = GL_FUNC_ADD;
	static final float[] blendColor = new float[4];
	static int srcRgb = GL_ONE;
	static int dstRgb = GL_ZERO;
	static int srcAlpha = GL_ONE;
	static int dstAlpha = GL_ZERO;
	static int colorMask = 0xF;
	static boolean logicOpEnabled;
	static int logicOp = GL_COPY;
	static boolean wireframe;
	static boolean cull;
	static int cullFace = GL_BACK;
	static int frontFace = GL_CCW;
	static boolean rasterizerDiscard;
	static boolean stencilTest;
	/** For front and then back faces: the three operations, function, reference, read mask, write mask. */
	static final int[] stencil = {GL_KEEP, GL_KEEP, GL_KEEP, GL_ALWAYS, 0, -1, -1, GL_KEEP, GL_KEEP, GL_KEEP, GL_ALWAYS, 0, -1, -1};
	static int clearStencil;
	static boolean depthTest;
	static boolean depthMask = true;
	static int depthFunction = GL_LESS;
	static boolean polygonOffset;
	static float offsetFactor;
	static float offsetUnits;
	static boolean scissorTest;
	static final int[] scissor = new int[4];
	static final int[] viewport = new int[4];
	static final float[] clearColor = new float[4];
	static float clearDepth = 1;

	/** Set while the game uploads vertices it draws exactly once. */
	static boolean immediateUpload;
	static GlTexture presentSource;
	static int presentWidth;
	static int presentHeight;
	static long window;
	static java.nio.file.Path cacheDirectory = java.nio.file.Path.of("pyroclast-cache");

	private VkGl() {}

	// ---- Hooks for the mixins ----

	public static void setCacheDirectory(java.nio.file.Path directory) {
		cacheDirectory = directory;
	}

	public static void setImmediateUpload(boolean immediate) {
		immediateUpload = immediate;
	}

	/** Says that an index buffer is for quads: 0, 1, 2, 2, 3, 0 and so on, however often it is filled. */
	public static void markQuadIndices(int buffer) {
		GlBuffer indices = BUFFERS.get(buffer);
		if (indices != null) indices.quads = true;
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

	// ---- Working together with an engine that records into the same command buffer ----

	/** Gives an image that belongs to someone else an OpenGL name. Deleting the name leaves the image alone. */
	public static int adoptTexture(VulkanImage image) {
		int name = TEXTURES.add(GlTexture::new);
		TEXTURES.get(name).adopt(image);
		return name;
	}

	/** Makes OpenGL forget an adopted image. */
	public static void releaseTexture(int name) {
		glDeleteTextures(name);
	}

	/** Gives a buffer of the game an OpenGL name. */
	public static int adoptBuffer(VulkanBuffer memory, long base, long size) {
		int name = BUFFERS.add(GlBuffer::new);
		BUFFERS.get(name).adopt(memory, base, size);
		return name;
	}

	/** Makes OpenGL forget an adopted buffer. */
	public static void releaseBuffer(int name) {
		glDeleteBuffers(name);
	}

	/**
	 * Sets what to call before the first command of OpenGL work after {@link #suspend}: it ends the render pass of
	 * the owner of the command buffer.
	 */
	public static void setExternalScope(Runnable enter) {
		Gpu.setExternalScope(enter);
	}

	/** The name of the 2D texture bound to a unit, or 0. */
	public static int textureName(int unit) {
		return unit < TEXTURE_UNITS && units[unit] != null ? units[unit].name : 0;
	}

	/** Finishes all OpenGL work, so that someone else can record into the command buffer. */
	public static void suspend() {
		Gpu.suspend();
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
		return GlFunctionTable.install(GlApi.class);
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
			case GL_STENCIL_TEST -> stencilTest = on;
			case GL_RASTERIZER_DISCARD -> rasterizerDiscard = on;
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
		blendEquation = blendEquationAlpha = equation;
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

	public static void glStencilFunc(int function, int reference, int mask) {
		stencilFunc(GL_FRONT_AND_BACK, function, reference, mask);
	}

	static void stencilFunc(int face, int function, int reference, int mask) {
		for (int at = face == GL_BACK ? 7 : 0; at < (face == GL_FRONT ? 7 : 14); at += 7) {
			stencil[at + 3] = function;
			stencil[at + 4] = reference;
			stencil[at + 5] = mask;
		}
	}

	public static void glStencilMask(int mask) {
		stencil[6] = stencil[13] = mask;
	}

	public static void glStencilOp(int stencilFail, int depthFail, int pass) {
		stencilOp(GL_FRONT_AND_BACK, stencilFail, depthFail, pass);
	}

	static void stencilOp(int face, int stencilFail, int depthFail, int pass) {
		for (int at = face == GL_BACK ? 7 : 0; at < (face == GL_FRONT ? 7 : 14); at += 7) {
			stencil[at] = stencilFail;
			stencil[at + 1] = depthFail;
			stencil[at + 2] = pass;
		}
	}

	public static void glClearStencil(int value) {
		clearStencil = value;
	}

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
		DrawList.clear(mask);
		boolean color = (mask & GL_COLOR_BUFFER_BIT) != 0 && colorMask != 0;
		boolean depth = (mask & GL_DEPTH_BUFFER_BIT) != 0 && fb.depth != null && depthMask;
		boolean stencil = (mask & GL_STENCIL_BUFFER_BIT) != 0 && fb.depth != null && fb.depth.hasStencil() && VkGl.stencil[6] != 0;
		if (!scissorTest && !stencil && fb.outputs == 1 && !RenderPasses.isActive(fb)
			&& (fb.color == null || !VertexLayout.isInteger(fb.color.format))) {
			if (color && fb.color != null || depth) fb.deferClear(color, depth, clearColor, clearDepth);
			return;
		}
		if (color) {
			for (int i = 0; i < fb.outputs; i++) {
				if (fb.outputTexture(i) != null) clear(fb, i, false, false, clearColor);
			}
		}
		if (depth || stencil) clear(fb, -1, depth, stencil, clearColor);
	}

	/** Clears one color output, or depth and stencil when {@code output} is negative, within the scissor rectangle. */
	static void clear(GlFramebuffer fb, int output, boolean depth, boolean stencil, float[] color) {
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
			VkClearAttachment.Buffer attachments = VkClearAttachment.calloc(1, stack);
			if (output >= 0) {
				attachments.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).colorAttachment(output);
				boolean integer = VertexLayout.isInteger(fb.outputTexture(output).format);
				for (int i = 0; i < 4; i++) {
					if (integer) attachments.clearValue().color().int32(i, (int) color[i]);
					else attachments.clearValue().color().float32(i, color[i]);
				}
			} else {
				attachments.aspectMask((depth ? VK_IMAGE_ASPECT_DEPTH_BIT : 0) | (stencil ? VK_IMAGE_ASPECT_STENCIL_BIT : 0));
				attachments.clearValue().depthStencil().set(clearDepth, clearStencil);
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
			if (bufferUnits[i] == texture) bufferUnits[i] = null;
			if (arrayUnits[i] == texture) arrayUnits[i] = null;
			if (volumeUnits[i] == texture) volumeUnits[i] = null;
		}
		if (presentSource == texture) presentSource = null;
		texture.setTexels(null);
		texture.destroy();
	}

	public static void glDeleteTextures(int[] names) {
		for (int name : names) glDeleteTextures(name);
	}

	public static void glActiveTexture(int unit) {
		activeUnit = unit - GL_TEXTURE0;
	}

	public static void glBindTexture(int target, int name) {
		if (target == GL_TEXTURE_2D) units[activeUnit] = TEXTURES.get(name);
		else if (target == GL_TEXTURE_BUFFER) bufferUnits[activeUnit] = TEXTURES.get(name);
		else if (target == GL_TEXTURE_2D_ARRAY) arrayUnits[activeUnit] = TEXTURES.get(name);
		else if (target == GL_TEXTURE_3D) {
			GlTexture texture = volumeUnits[activeUnit] = TEXTURES.get(name);
			// A texture is of the kind it is first bound as.
			if (texture != null && texture.image == null) texture.volume = true;
		}
	}

	/** The texture that calls for this target mean, or null. */
	static GlTexture boundTexture(int target) {
		return switch (target) {
			case GL_TEXTURE_2D -> units[activeUnit];
			case GL_TEXTURE_2D_ARRAY -> arrayUnits[activeUnit];
			case GL_TEXTURE_3D -> volumeUnits[activeUnit];
			default -> null;
		};
	}

	static void texBuffer(int target, int internalFormat, int name, long offset, long length) {
		GlTexture texture = bufferUnits[activeUnit];
		if (target != GL_TEXTURE_BUFFER || texture == null) return;
		GlBuffer buffer = BUFFERS.get(name);
		texture.setTexels(buffer == null ? null : new TexelBuffer(buffer, internalFormat, offset, length));
	}

	public static void glTexParameteri(int target, int parameter, int value) {
		glTexParameterf(target, parameter, value);
	}

	public static void glTexParameterf(int target, int parameter, float value) {
		GlTexture texture = boundTexture(target);
		if (texture != null) texture.parameter(parameter, value);
	}

	public static int glGetTexLevelParameteri(int target, int level, int parameter) {
		if (target == PROXY_TEXTURE_2D) return proxyWidth;
		GlTexture texture = boundTexture(target);
		if (texture == null || texture.image == null) return 0;
		return switch (parameter) {
			case GL_TEXTURE_WIDTH -> Math.max(1, texture.width >> level);
			case GL_TEXTURE_HEIGHT -> Math.max(1, texture.height >> level);
			case GL_TEXTURE_INTERNAL_FORMAT -> texture.internalFormat;
			case GL_TEXTURE_DEPTH -> Math.max(1, texture.volume ? texture.layers >> level : texture.layers);
			case GL_TEXTURE_RED_SIZE, GL_TEXTURE_GREEN_SIZE, GL_TEXTURE_BLUE_SIZE, GL_TEXTURE_ALPHA_SIZE ->
				!texture.isDepth() && parameter - GL_TEXTURE_RED_SIZE < texture.components() ? 8 : 0;
			case GL_TEXTURE_DEPTH_SIZE -> texture.isDepth() ? 32 : 0;
			case GL_TEXTURE_STENCIL_SIZE -> texture.hasStencil() ? 8 : 0;
			default -> 0;
		};
	}

	public static void glTexImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type,
									IntBuffer pixels) {
		texImage2D(target, level, internalFormat, width, height, format, type, memAddressSafe(pixels));
	}

	static void texImage2D(int target, int level, int internalFormat, int width, int height, int format, int type, long pixels) {
		if (target == PROXY_TEXTURE_2D) {
			proxyWidth = Math.max(width, height) <= Gpu.context().maxTextureSize ? width : 0;
			return;
		}
		if (target != GL_TEXTURE_2D) return;
		GlTexture texture = units[activeUnit];
		if (texture == null || width <= 0 || height <= 0) return;
		texture.allocate(level, internalFormat, width, height);
		if (pixels != NULL || unpackBuffer != null) texSubImage2D(target, level, 0, 0, width, height, format, type, pixels);
	}

	public static void glTexSubImage2D(int target, int level, int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
		texSubImage2D(target, level, x, y, width, height, format, type, memAddress(pixels));
	}

	public static void glTexSubImage2D(int target, int level, int x, int y, int width, int height, int format, int type, long pixels) {
		texSubImage2D(target, level, x, y, width, height, format, type, pixels);
	}

	static void texSubImage2D(int target, int level, int x, int y, int width, int height, int format, int type, long pixels) {
		GlTexture texture = units[activeUnit];
		if (target != GL_TEXTURE_2D || texture == null || width <= 0 || height <= 0) return;
		PixelFormats.Pixels from = new PixelFormats.Pixels(format, type);
		int row = GlslTranslator.align((unpackRowLength > 0 ? unpackRowLength : width) * from.size, unpackAlignment);
		long start = (long) unpackSkipRows * row + (long) unpackSkipPixels * from.size;
		long end = start + (long) (height - 1) * row + (long) width * from.size;
		pixels = resolve(unpackBuffer, pixels, end);
		if (pixels != NULL) texture.upload(level, x, y, width, height, from, pixels + start, row);
	}

	static void texSubImageLayers(GlTexture texture, int level, int x, int y, int layer, int width, int height, int count, int format, int type, long pixels) {
		if (texture == null || width <= 0 || height <= 0 || count <= 0) return;
		PixelFormats.Pixels from = new PixelFormats.Pixels(format, type);
		int row = GlslTranslator.align((unpackRowLength > 0 ? unpackRowLength : width) * from.size, unpackAlignment);
		long image = (long) row * (unpackImageHeight > 0 ? unpackImageHeight : height);
		long start = unpackSkipImages * image + (long) unpackSkipRows * row + (long) unpackSkipPixels * from.size;
		pixels = resolve(unpackBuffer, pixels, start + (count - 1) * image + (long) (height - 1) * row + (long) width * from.size);
		if (pixels == NULL) return;
		for (int i = 0; i < count; i++) texture.upload(level, x, y, layer + i, width, height, from, pixels + start + i * image, row);
	}

	/** Turns an offset into the bound pixel buffer into an address. Returns NULL when the buffer is too small. */
	private static long resolve(GlBuffer buffer, long pixels, long length) {
		if (buffer == null) return pixels;
		return pixels < 0 || pixels + length > buffer.size ? NULL : buffer.host() + pixels;
	}

	public static void glGetTexImage(int target, int level, int format, int type, long pixels) {
		GlTexture texture = units[activeUnit];
		if (target != GL_TEXTURE_2D || texture == null || texture.image == null) return;
		download(texture, level, 0, 0, Math.max(1, texture.width >> level), Math.max(1, texture.height >> level), format, type, pixels);
	}

	public static void glReadPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
		glReadPixels(x, y, width, height, format, type, memAddress(pixels));
	}

	public static void glReadPixels(int x, int y, int width, int height, int format, int type, long pixels) {
		boolean depth = format == GL_DEPTH_COMPONENT || format == GL_DEPTH_STENCIL;
		GlTexture source = depth ? readFramebuffer.depth : readFramebuffer.readTexture();
		if (source == null || source.image == null || width <= 0 || height <= 0) return;
		download(source, depth ? readFramebuffer.depthLevel() : readFramebuffer.readLevel(), x, y, width, height, format, type, pixels);
	}

	private static void download(GlTexture source, int level, int x, int y, int width, int height, int format, int type, long pixels) {
		PixelFormats.Pixels to = new PixelFormats.Pixels(format, type);
		int row = GlslTranslator.align((packRowLength > 0 ? packRowLength : width) * to.size, packAlignment);
		long start = (long) packSkipRows * row + (long) packSkipPixels * to.size;
		pixels = resolve(packBuffer, pixels, start + (long) (height - 1) * row + (long) width * to.size);
		if (pixels == NULL) return;
		source.download(level, x, y, width, height, to, pixels + start, row);
		if (packBuffer != null) packBuffer.changedOnHost();
	}

	public static void glPixelStorei(int parameter, int value) {
		switch (parameter) {
			case GL_UNPACK_ALIGNMENT -> unpackAlignment = value;
			case GL_PACK_ALIGNMENT -> packAlignment = value;
			case GL_UNPACK_ROW_LENGTH -> unpackRowLength = value;
			case GL_UNPACK_SKIP_ROWS -> unpackSkipRows = value;
			case GL_UNPACK_SKIP_PIXELS -> unpackSkipPixels = value;
			case GL_UNPACK_IMAGE_HEIGHT -> unpackImageHeight = value;
			case GL_UNPACK_SKIP_IMAGES -> unpackSkipImages = value;
			case GL_PACK_ROW_LENGTH -> packRowLength = value;
			case GL_PACK_SKIP_ROWS -> packSkipRows = value;
			case GL_PACK_SKIP_PIXELS -> packSkipPixels = value;
			default -> { }
		}
	}

	public static void glCopyTexSubImage2D(int target, int level, int x, int y, int sourceX, int sourceY, int width, int height) {
		GlTexture texture = units[activeUnit];
		GlTexture source = texture != null && texture.isDepth() ? readFramebuffer.depth : readFramebuffer.readTexture();
		if (target != GL_TEXTURE_2D || texture == null || source == null) return;
		copy(source, texture.isDepth() ? readFramebuffer.depthLevel() : readFramebuffer.readLevel(), sourceX, sourceY, sourceX + width, sourceY + height, texture, level, x, y, x + width, y + height, false);
	}

	/** Fixed-function pixel drawing does not exist in Vulkan, and no vanilla code path reaches this. */
	public static void glDrawPixels(int width, int height, int format, int type, long pixels) {}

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
		attach(fb, attachment, textureTarget == GL_TEXTURE_2D ? TEXTURES.get(name) : null, level, 0);
	}

	static void framebufferLayer(int target, int attachment, int name, int level, int layer) {
		GlFramebuffer fb = target == GL_READ_FRAMEBUFFER ? readFramebuffer : drawFramebuffer;
		GlTexture texture = TEXTURES.get(name);
		if (fb == DEFAULT_FRAMEBUFFER || texture != null && (layer < 0 || layer >= Math.max(1, texture.layers))) return;
		attach(fb, attachment, texture, level, layer);
	}

	private static void attach(GlFramebuffer fb, int attachment, GlTexture texture, int level, int layer) {
		if (texture != null && texture.volume) texture = null; // Drawing to 3D textures is not supported.
		if (attachment >= GL_COLOR_ATTACHMENT0 && attachment < GL_COLOR_ATTACHMENT0 + GlFramebuffer.MAX_COLORS) {
			fb.attach(attachment - GL_COLOR_ATTACHMENT0, texture, level, layer);
		} else if (attachment == GL_DEPTH_ATTACHMENT || attachment == GL_DEPTH_STENCIL_ATTACHMENT) {
			fb.attach(-1, texture, level, layer);
		}
	}

	public static int glCheckFramebufferStatus(int target) {
		GlFramebuffer fb = target == GL_READ_FRAMEBUFFER ? readFramebuffer : drawFramebuffer;
		return fb == DEFAULT_FRAMEBUFFER || fb.complete() ? GL_FRAMEBUFFER_COMPLETE : GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT;
	}

	public static int glGenRenderbuffers() {
		return RENDERBUFFERS.add(GlTexture::new);
	}

	public static void glDeleteRenderbuffers(int name) {
		GlTexture old = RENDERBUFFERS.remove(name);
		if (old == null) return;
		if (renderbuffer == old) renderbuffer = null;
		detach(old);
		old.destroy();
	}

	public static void glBindRenderbuffer(int target, int name) {
		renderbuffer = RENDERBUFFERS.get(name);
	}

	public static void glRenderbufferStorage(int target, int format, int width, int height) {
		if (renderbuffer == null || width <= 0 || height <= 0) return;
		renderbuffer.allocateLevels(format, width, height, 1);
	}

	public static void glFramebufferRenderbuffer(int target, int attachment, int renderbufferTarget, int name) {
		GlFramebuffer fb = target == GL_READ_FRAMEBUFFER ? readFramebuffer : drawFramebuffer;
		if (fb != DEFAULT_FRAMEBUFFER) attach(fb, attachment, RENDERBUFFERS.get(name), 0, 0);
	}

	/** OpenGL takes deleted images off the bound framebuffers only. */
	private static void detach(GlTexture texture) {
		for (int i = -1; i < GlFramebuffer.MAX_COLORS; i++) {
			GlFramebuffer.Attachment draw = drawFramebuffer.attachment(i);
			if (draw != null && draw.texture() == texture) drawFramebuffer.attach(i, null, 0);
			GlFramebuffer.Attachment read = readFramebuffer.attachment(i);
			if (read != null && read.texture() == texture) readFramebuffer.attach(i, null, 0);
		}
	}

	public static void glBlitFramebuffer(int x0, int y0, int x1, int y1, int dx0, int dy0, int dx1, int dy1, int mask, int filter) {
		if ((mask & GL_COLOR_BUFFER_BIT) != 0 && readFramebuffer.readTexture() != null) {
			for (int i = 0; i < drawFramebuffer.outputs; i++) {
				if (drawFramebuffer.outputTexture(i) == null) continue;
				copy(readFramebuffer.readTexture(), readFramebuffer.readLevel(), x0, y0, x1, y1,
					drawFramebuffer.outputTexture(i), drawFramebuffer.output(i).level(), dx0, dy0, dx1, dy1, filter == GL_LINEAR);
			}
		}
		if ((mask & GL_DEPTH_BUFFER_BIT) != 0 && readFramebuffer.depth != null && drawFramebuffer.depth != null) {
			copy(readFramebuffer.depth, readFramebuffer.depthLevel(), x0, y0, x1, y1, drawFramebuffer.depth, drawFramebuffer.depthLevel(), dx0, dy0, dx1, dy1, false);
		}
	}

	static void copy(GlTexture from, int fromLevel, int x0, int y0, int x1, int y1, GlTexture to, int level, int dx0, int dy0, int dx1, int dy1,
							 boolean linear) {
		if (from.image == null || to.image == null || from == to || from.isDepth() != to.isDepth()) return;
		if (fromLevel >= from.levels || level >= to.levels || from.isDepth() && from.format != to.format) return;
		DrawList.touches(from);
		DrawList.touches(to);
		if (from.pendingClear != null) from.pendingClear.flushClear();
		if (to.pendingClear != null) to.pendingClear.flushClear();
		RenderPasses.end();
		VkCommandBuffer cmd = Gpu.mainCmd();
		from.prepareRead(cmd);
		to.prepareWrite(cmd);
		from.usedInFrame = to.usedInFrame = Gpu.frame();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
			region.srcSubresource().set(from.aspect(), fromLevel, 0, 1);
			region.srcOffsets(0).set(clamp(x0, from.width >> fromLevel), clamp(y0, from.height >> fromLevel), 0);
			region.srcOffsets(1).set(clamp(x1, from.width >> fromLevel), clamp(y1, from.height >> fromLevel), 1);
			region.dstSubresource().set(to.aspect(), level, 0, 1);
			region.dstOffsets(0).set(clamp(dx0, to.width >> level), clamp(dy0, to.height >> level), 0);
			region.dstOffsets(1).set(clamp(dx1, to.width >> level), clamp(dy1, to.height >> level), 1);
			vkCmdBlitImage(cmd, from.image.handle, from.image.layout(), to.image.handle, to.image.layout(), region,
				linear && !from.isDepth() ? VK_FILTER_LINEAR : VK_FILTER_NEAREST);
		}
	}

	private static int clamp(int value, int max) {
		return Math.max(0, Math.min(value, max));
	}

	// ---- Shaders ----

	public static int glCreateShader(int type) {
		return SHADERS.add(name -> new GlProgram.GlShader(type));
	}

	public static void nglShaderSource(int shader, int count, long strings, long lengths) {
		GlProgram.GlShader target = SHADERS.get(shader);
		if (target == null) return;
		StringBuilder source = new StringBuilder();
		for (int i = 0; i < count; i++) {
			long string = memGetAddress(strings + (long) i * Long.BYTES);
			int length = lengths == NULL ? -1 : memGetInt(lengths + 4L * i);
			source.append(length < 0 ? memUTF8(string) : memUTF8(string, length));
		}
		target.source = source.toString();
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
		if (PROGRAMS.get(program) != null && SHADERS.get(shader) != null) PROGRAMS.get(program).shaders.add(SHADERS.get(shader));
	}

	public static void glBindAttribLocation(int program, int location, CharSequence name) {
		if (PROGRAMS.get(program) != null) PROGRAMS.get(program).boundAttributes.put(name.toString(), location);
	}

	public static void glLinkProgram(int name) {
		GlProgram program = PROGRAMS.get(name);
		if (program == null) return;
		program.link();
		if (!program.linked) LOGGER.error("Could not translate shader program {}: {}", name, program.log);
	}

	public static int glGetProgrami(int name, int parameter) {
		GlProgram program = PROGRAMS.get(name);
		return parameter == GL_LINK_STATUS && program != null && program.linked ? GL_TRUE : 0;
	}

	public static String glGetProgramInfoLog(int name, int length) {
		return PROGRAMS.get(name) == null ? "" : PROGRAMS.get(name).log;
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
		if (PROGRAMS.get(name) == null) return -1;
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
		if (packBuffer == buffer) packBuffer = null;
		if (unpackBuffer == buffer) unpackBuffer = null;
		if (copyReadBuffer == buffer) copyReadBuffer = null;
		if (copyWriteBuffer == buffer) copyWriteBuffer = null;
		if (uniformBuffer == buffer) uniformBuffer = null;
		if (textureBuffer == buffer) textureBuffer = null;
		for (int i = 0; i < UNIFORM_POINTS; i++) {
			if (uniformBuffers[i] == buffer) uniformBuffers[i] = null;
		}
		Feedback.forget(buffer);
		vertexArray.detach(buffer);
		buffer.release();
	}

	public static void glBindBuffer(int target, int name) {
		GlBuffer buffer = BUFFERS.get(name);
		switch (target) {
			case GL_ARRAY_BUFFER -> arrayBuffer = buffer;
			case GL_ELEMENT_ARRAY_BUFFER -> vertexArray.elements = buffer;
			case GL_PIXEL_PACK_BUFFER -> packBuffer = onHost(buffer);
			case GL_PIXEL_UNPACK_BUFFER -> unpackBuffer = onHost(buffer);
			case GL_COPY_READ_BUFFER -> copyReadBuffer = buffer;
			case GL_COPY_WRITE_BUFFER -> copyWriteBuffer = buffer;
			case GL_UNIFORM_BUFFER -> uniformBuffer = onHost(buffer);
			case GL_TEXTURE_BUFFER -> textureBuffer = buffer;
			case GL_TRANSFORM_FEEDBACK_BUFFER -> Feedback.bound = buffer;
			default -> { }
		}
	}

	static GlBuffer onHost(GlBuffer buffer) {
		if (buffer != null) buffer.useOnHost();
		return buffer;
	}

	/** The buffer bound to a target, or null. */
	static GlBuffer bound(int target) {
		return switch (target) {
			case GL_ARRAY_BUFFER -> arrayBuffer;
			case GL_ELEMENT_ARRAY_BUFFER -> vertexArray.elements;
			case GL_PIXEL_PACK_BUFFER -> packBuffer;
			case GL_PIXEL_UNPACK_BUFFER -> unpackBuffer;
			case GL_COPY_READ_BUFFER -> copyReadBuffer;
			case GL_COPY_WRITE_BUFFER -> copyWriteBuffer;
			case GL_UNIFORM_BUFFER -> uniformBuffer;
			case GL_TEXTURE_BUFFER -> textureBuffer;
			case GL_TRANSFORM_FEEDBACK_BUFFER -> Feedback.bound;
			default -> null;
		};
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
		GlBuffer buffer = bound(target);
		if (buffer == null) return null;
		// Whoever only writes to a buffer mapped like this replaces all of it.
		long address = buffer.map(0, buffer.size, access != GL_READ_ONLY, access == GL_WRITE_ONLY);
		return address == NULL ? null : memByteBuffer(address, (int) buffer.size);
	}

	public static boolean glUnmapBuffer(int target) {
		if (bound(target) != null) bound(target).unmap();
		return true;
	}

	public static int glGenVertexArrays() {
		return VERTEX_ARRAYS.add(name -> new VertexArray());
	}

	public static void glDeleteVertexArrays(int name) {
		VertexArray old = VERTEX_ARRAYS.remove(name);
		if (old != null && old == vertexArray) glBindVertexArray(0);
	}

	public static void glBindVertexArray(int name) {
		VertexArray array = name == 0 ? null : VERTEX_ARRAYS.get(name);
		vertexArray = array == null ? DEFAULT_VERTEX_ARRAY : array;
		vertexArrayName = array == null ? 0 : name;
	}

	public static void glEnableVertexAttribArray(int index) {
		vertexArray.enable(index, true);
	}

	public static void glDisableVertexAttribArray(int index) {
		vertexArray.enable(index, false);
	}

	public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long offset) {
		attribute(index, size, type, normalized, false, stride, offset);
	}

	public static void glVertexAttribIPointer(int index, int size, int type, int stride, long offset) {
		attribute(index, size, type, false, true, stride, offset);
	}

	private static void attribute(int index, int size, int type, boolean normalized, boolean integer, int stride, long offset) {
		vertexArray.attribute(index, arrayBuffer, size, type, normalized, integer, stride, offset);
	}

	// ---- Drawing ----

	public static void glDrawElements(int mode, int count, int type, long offset) {
		drawElements(mode, count, type, offset, 1, 0);
	}

	static void drawElements(int mode, int count, int type, long offset, int instances, int baseVertex) {
		GlBuffer elements = vertexArray.elements;
		if (count <= 0 || instances <= 0 || elements == null || offset < 0) return;
		int indexSize = type == GL_UNSIGNED_INT ? 4 : type == GL_UNSIGNED_SHORT ? 2 : type == GL_UNSIGNED_BYTE ? 1 : 0;
		if (indexSize == 0 || offset + (long) count * indexSize > elements.size) return;
		if (mode > GL_TRIANGLE_FAN || mode == GL_LINE_LOOP || indexSize == 1 || offset % indexSize != 0) {
			long indices = elements.host() + offset;
			drawIndices(mode, count, instances, baseVertex, i -> indexSize == 4 ? memGetInt(indices + 4L * i)
				: indexSize == 2 ? memGetShort(indices + 2L * i) & 0xFFFF : memGetByte(indices + i) & 0xFF);
			return;
		}
		elements.sync();
		if (elements.buffer == 0 || !vertexArray.prepareBuffers()) return;
		DrawList.draw(mode, count, instances, 0, baseVertex, vertexArray, elements, indexSize, offset);
		draw(mode, count, instances, () -> {
			// Buffer ranges start at multiples of the index size, so one binding serves every range of a buffer.
			// Preparing the draw can move the buffer.
			int first = (int) ((elements.offset + offset) / indexSize);
			Draws.bindIndices(elements.buffer, indexSize);
			vkCmdDrawIndexed(Gpu.mainCmd(), count, instances, first, baseVertex, 0);
		});
	}

	static void drawArrays(int mode, int first, int count, int instances) {
		if (count <= 0 || instances <= 0 || first < 0) return;
		if (mode > GL_TRIANGLE_FAN || mode == GL_LINE_LOOP) {
			drawIndices(mode, count, instances, 0, i -> first + i);
			return;
		}
		if (!vertexArray.prepareBuffers()) return;
		DrawList.draw(mode, count, instances, first, 0, vertexArray, null, 0, 0);
		draw(mode, count, instances, () -> vkCmdDraw(Gpu.mainCmd(), count, instances, first, 0));
	}

	/** Draws the modes Vulkan lacks as lists of lines or triangles. */
	private static void drawIndices(int mode, int count, int instances, int baseVertex, java.util.function.IntUnaryOperator index) {
		int[] pattern;
		int step;
		int primitives;
		switch (mode) {
			case GL_LINE_LOOP -> {
				pattern = new int[] {0, 1};
				step = 1;
				primitives = count;
			}
			case GL_QUADS -> {
				pattern = new int[] {0, 1, 3, 1, 2, 3};
				step = 4;
				primitives = count / 4;
			}
			case GL_QUAD_STRIP -> {
				pattern = new int[] {0, 1, 3, 0, 3, 2};
				step = 2;
				primitives = (count - 2) / 2;
			}
			case GL_POINTS, GL_LINES, GL_LINE_STRIP, GL_TRIANGLES, GL_TRIANGLE_STRIP, GL_TRIANGLE_FAN, GL_POLYGON -> {
				pattern = new int[] {0};
				step = 1;
				primitives = count;
			}
			default -> {
				return;
			}
		}
		int total = primitives * pattern.length;
		if (total <= 0 || !vertexArray.prepareBuffers()) return;
		int newMode = mode == GL_LINE_LOOP ? GL_LINES : mode == GL_QUADS || mode == GL_QUAD_STRIP ? GL_TRIANGLES : mode == GL_POLYGON ? GL_TRIANGLE_FAN : mode;
		draw(newMode, total, instances, () -> {
			long target = Gpu.stream(4L * total, 4);
			for (int p = 0; p < primitives; p++) {
				for (int i = 0; i < pattern.length; i++) {
					memPutInt(target + 4L * (p * pattern.length + i), index.applyAsInt((p * step + pattern[i]) % count));
				}
			}
			long buffer = Gpu.streamBuffer();
			int first = (int) (Gpu.streamOffset() / 4);
			Draws.bindIndices(buffer, 4);
			vkCmdDrawIndexed(Gpu.mainCmd(), total, instances, first, baseVertex, 0);
		});
	}

	/** Changes with every new value of {@link #attributeFloats} and {@link #attributeInts}. */
	static int attributeChanges;
	private static final float[] attributeFloats = new float[4 * VertexArray.MAX_ATTRIBUTES];
	private static final int[] attributeInts = new int[4 * VertexArray.MAX_ATTRIBUTES];

	static {
		for (int i = 0; i < VertexArray.MAX_ATTRIBUTES; i++) {
			attributeFloats[4 * i + 3] = 1;
			attributeInts[4 * i + 3] = 1;
		}
	}

	/** glVertexAttrib: the value of an attribute while no array is enabled for it. */
	static void attribute(int index, float x, float y, float z, float w) {
		if (index < 0 || index >= VertexArray.MAX_ATTRIBUTES) return;
		int at = 4 * index;
		if (attributeFloats[at] == x && attributeFloats[at + 1] == y && attributeFloats[at + 2] == z && attributeFloats[at + 3] == w) return;
		attributeFloats[at] = x;
		attributeFloats[at + 1] = y;
		attributeFloats[at + 2] = z;
		attributeFloats[at + 3] = w;
		attributeChanges++;
	}

	/** glVertexAttribI, for shaders that declare the attribute as an integer. */
	static void attribute(int index, int x, int y, int z, int w) {
		if (index < 0 || index >= VertexArray.MAX_ATTRIBUTES) return;
		int at = 4 * index;
		if (attributeInts[at] == x && attributeInts[at + 1] == y && attributeInts[at + 2] == z && attributeInts[at + 3] == w) return;
		attributeInts[at] = x;
		attributeInts[at + 1] = y;
		attributeInts[at + 2] = z;
		attributeInts[at + 3] = w;
		attributeChanges++;
	}

	/** How many draws there have been, to find out if some code draws. It may overflow. */
	public static int draws() {
		return draws;
	}

	/** Identifies what is drawn to. */
	public static Object drawTarget() {
		return drawFramebuffer;
	}

	/** State that applies to all draws, whatever they look like. */
	public static int drawFlags() {
		return colorMask | (polygonOffset ? 16 : 0) | (wireframe ? 32 : 0) | (logicOpEnabled ? 64 : 0) | (rasterizerDiscard ? 128 : 0);
	}

	/** Whether only a part of the target is drawn to. */
	public static boolean isClipped() {
		return scissorTest || stencilTest;
	}

	private static void draw(int mode, int count, int instances, Runnable command) {
		draws++;
		DrawList.drawing();
		VertexLayout layout = vertexArray.layout();
		if (Feedback.active()) Feedback.draw(vertexArray, mode, count, instances, command);
		if (!Draws.prepare(layout, mode, true)) return;
		vertexArray.bindBuffers();
		command.run();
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
			return unit >= 0 && unit < TEXTURE_UNITS ? units[unit] : null;
		}

		static GlTexture textureArray(int unit) {
			return unit >= 0 && unit < TEXTURE_UNITS ? arrayUnits[unit] : null;
		}

		static GlTexture textureVolume(int unit) {
			return unit >= 0 && unit < TEXTURE_UNITS ? volumeUnits[unit] : null;
		}

		/** Values of the attributes that no array is enabled for, see {@link VkGl#attribute}. */
		static float[] attributeFloats() {
			return attributeFloats;
		}

		static int[] attributeInts() {
			return attributeInts;
		}

		static SamplerState sampler(int unit) {
			return unit >= 0 && unit < TEXTURE_UNITS ? samplers[unit] : null;
		}

		static TexelBuffer texels(int unit) {
			return unit >= 0 && unit < TEXTURE_UNITS && bufferUnits[unit] != null ? bufferUnits[unit].texels : null;
		}

		static int cullMode() {
			if (!cull) return VK_CULL_MODE_NONE;
			return cullFace == GL_FRONT ? VK_CULL_MODE_FRONT_BIT : cullFace == GL_BACK ? VK_CULL_MODE_BACK_BIT : VK_CULL_MODE_FRONT_AND_BACK;
		}

		static boolean frontFaceClockwise() {
			return frontFace == GL_CW;
		}

		static boolean rasterizerDiscard() {
			return rasterizerDiscard;
		}

		static boolean stencilTest() {
			return stencilTest;
		}

		static int[] stencil() {
			return stencil;
		}

		static float[] blendColor() {
			return blendColor;
		}

		static GlBuffer uniformBuffer(int point) {
			return uniformBuffers[point];
		}

		static long uniformOffset(int point) {
			return uniformOffsets[point];
		}

		static long uniformSize(int point) {
			return uniformSizes[point];
		}

		static long blendKey() {
			// A logic op replaces blending.
			return blend && !logicOpEnabled ? Pipelines.packBlend(blendEquation, blendEquationAlpha, srcRgb, dstRgb, srcAlpha, dstAlpha) : 0;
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
