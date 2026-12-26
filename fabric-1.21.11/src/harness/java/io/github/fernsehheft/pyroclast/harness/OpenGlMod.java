package io.github.fernsehheft.pyroclast.harness;

import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import java.nio.ByteBuffer;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws like a mod that calls OpenGL itself. It works the same with the original renderer, so the pictures can be
 * compared.
 */
public final class OpenGlMod {
    private static final Logger LOGGER = LoggerFactory.getLogger("Harness");
    private static final String VERTEX = """
            #version 150 core
            in vec2 Position;
            in vec2 UV;
            in vec4 Color;
            uniform vec4 Area;
            out vec2 uv;
            out vec4 color;
            void main() {
                gl_Position = vec4(Area.xy + Position * Area.zw, 0.0, 1.0);
                uv = UV;
                color = Color;
            }
            """;
    private static final String FRAGMENT = """
            #version 150 core
            uniform sampler2D Picture;
            uniform float Alpha;
            in vec2 uv;
            in vec4 color;
            out vec4 result;
            void main() {
                result = vec4(texture(Picture, uv).rgb, Alpha) * color;
            }
            """;

    static boolean active;
    private static int program;
    private static int vertexArray;
    private static int picture;
    private static int area;
    private static int alpha;
    private static boolean checked;

    private OpenGlMod() {}

    /** After the world, before the user interface. */
    public static void afterWorld(Minecraft mc) {
        if (!active) return;
        begin(mc);
        // Half transparent over the world, with the mod's own texture.
        GlStateManager._bindTexture(picture);
        quad(-0.9f, -0.2f, 0.6f, 0.8f, 0.5f);
        end();
    }

    /** After everything else in the frame. */
    public static void afterFrame(Minecraft mc) {
        if (!active) return;
        begin(mc);
        // The game's own texture with all blocks.
        GlTexture blocks = (GlTexture) mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTexture();
        GlStateManager._bindTexture(blocks.glId());
        quad(0.3f, -0.2f, 0.6f, 0.8f, 1);

        GlStateManager._enableScissorTest();
        GlStateManager._scissorBox(400, 300, 80, 60);
        GL11C.glClearColor(1, 0.5f, 0, 1);
        GL11C.glClear(GL11C.GL_COLOR_BUFFER_BIT);
        GlStateManager._disableScissorTest();

        if (!checked) {
            checked = true;
            check("clear", 440, 330, 255, 128, 0);
            check("outside of the clear", 440, 390, -1, -1, -1);
            if (RenderSystem.getDevice().getBackendName().equals("Vulkan")) {
                // Real drivers without these would end the process, so only our own implementation gets to see them.
                GL11.glBegin(GL11.GL_TRIANGLES);
                GL11.glVertex3f(0, 0, 0);
                GL11.glEnd();
                GL43C.glDispatchCompute(1, 1, 1);
                LOGGER.info("OpenGL mod: unsupported calls returned");
            }
        }
        end();
        insidePass(mc);
    }

    /** Calls OpenGL while a render pass of the game is open, after it was set up and before it draws. */
    private static void insidePass(Minecraft mc) {
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Test",
                mc.getMainRenderTarget().getColorTextureView(), OptionalInt.empty())) {
            pass.setPipeline(RenderPipelines.ENTITY_OUTLINE_BLIT);
            pass.bindTexture("InSampler", mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView(),
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.enableScissor(500, 20, 100, 60);
            int framebuffer = ((GlTexture) mc.getMainRenderTarget().getColorTexture()).getFbo(((GlDevice) RenderSystem.getDevice()).directStateAccess(), null);
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            GlStateManager._enableScissorTest();
            GlStateManager._scissorBox(480, 10, 140, 80);
            GL11C.glClearColor(0, 0, 1, 1);
            GL11C.glClear(GL11C.GL_COLOR_BUFFER_BIT);
            pass.draw(0, 3);
        }
    }

    private static void check(String what, int x, int y, int r, int g, int b) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer pixel = stack.calloc(4);
            GL11C.glReadPixels(x, y, 1, 1, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixel);
            int red = pixel.get(0) & 255, green = pixel.get(1) & 255, blue = pixel.get(2) & 255;
            boolean orange = red == 255 && Math.abs(green - 128) <= 1 && blue == 0;
            boolean ok = r < 0 ? !orange : orange;
            if (ok) LOGGER.info("OpenGL mod: {} is right", what);
            else LOGGER.error("OpenGL mod: {} is wrong: {} {} {}", what, red, green, blue);
        }
    }

    private static void begin(Minecraft mc) {
        if (program == 0) create();
        RenderTarget target = mc.getMainRenderTarget();
        int framebuffer = ((GlTexture) target.getColorTexture()).getFbo(((GlDevice) RenderSystem.getDevice()).directStateAccess(), target.getDepthTexture());
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GlStateManager._viewport(0, 0, target.width, target.height);
        GlStateManager._disableScissorTest();
        GlStateManager._disableDepthTest();
        GlStateManager._disableCull();
        GlStateManager._colorMask(true, true, true, true);
        GlStateManager._enableBlend();
        GlStateManager._blendFuncSeparate(GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA, GL11C.GL_ONE, GL11C.GL_ZERO);
        GlStateManager._glUseProgram(program);
        GlStateManager._glBindVertexArray(vertexArray);
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
        // The game uses sampler objects, which would win over the texture's own settings.
        GL33C.glBindSampler(0, 0);
    }

    private static void end() {
        GlStateManager._bindTexture(0);
        GlStateManager._disableBlend();
        GlStateManager._glBindVertexArray(0);
        GlStateManager._glUseProgram(0);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
    }

    private static void quad(float x, float y, float width, float height, float opacity) {
        GL20C.glUniform4f(area, x, y, width, height);
        GL20C.glUniform1f(alpha, opacity);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLE_STRIP, 0, 4);
        // The same again in small, with indices.
        GL20C.glUniform4f(area, x, y - 0.4f, width / 2, height / 3);
        GL11C.glDrawElements(GL11C.GL_TRIANGLES, 6, GL11C.GL_UNSIGNED_SHORT, 0);
    }

    private static void create() {
        program = GL20C.glCreateProgram();
        for (int type : new int[] {GL20C.GL_VERTEX_SHADER, GL20C.GL_FRAGMENT_SHADER}) {
            int shader = GL20C.glCreateShader(type);
            GL20C.glShaderSource(shader, type == GL20C.GL_VERTEX_SHADER ? VERTEX : FRAGMENT);
            GL20C.glCompileShader(shader);
            if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) LOGGER.error("OpenGL mod: {}", GL20C.glGetShaderInfoLog(shader));
            GL20C.glAttachShader(program, shader);
            GL20C.glDeleteShader(shader);
        }
        GL20C.glLinkProgram(program);
        if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == 0) LOGGER.error("OpenGL mod: {}", GL20C.glGetProgramInfoLog(program));
        area = GL20C.glGetUniformLocation(program, "Area");
        alpha = GL20C.glGetUniformLocation(program, "Alpha");
        GlStateManager._glUseProgram(program);
        GL20C.glUniform1i(GL20C.glGetUniformLocation(program, "Picture"), 0);

        vertexArray = GL30C.glGenVertexArrays();
        GlStateManager._glBindVertexArray(vertexArray);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer vertices = stack.malloc(4 * 20);
            int[] colors = {0xFFFFFFFF, 0xFF8080FF, 0xFF80FF80, 0xFFFFFFFF};
            for (int i = 0; i < 4; i++) {
                float x = i & 1;
                float y = i >> 1;
                vertices.putFloat(x).putFloat(y).putFloat(x).putFloat(1 - y).putInt(colors[i]);
            }
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, GL15C.glGenBuffers());
            GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, vertices.flip(), GL15C.GL_STATIC_DRAW);
            GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, GL15C.glGenBuffers());
            GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, stack.shorts((short) 0, (short) 1, (short) 2, (short) 2, (short) 1, (short) 3), GL15C.GL_STATIC_DRAW);
        }
        attribute("Position", 2, GL11C.GL_FLOAT, false, 0);
        attribute("UV", 2, GL11C.GL_FLOAT, false, 8);
        attribute("Color", 4, GL11C.GL_UNSIGNED_BYTE, true, 16);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);

        picture = GL11C.glGenTextures();
        GlStateManager._bindTexture(picture);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Different in every corner, so that a wrong orientation is visible.
            ByteBuffer pixels = stack.malloc(4 * 4 * 4);
            for (int i = 0; i < 16; i++) pixels.putInt((i % 4 + i / 4) % 2 == 0 ? 0xFF000000 | i * 16 : 0xFF000000 | i * 16 << 16 | 0xFF00);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, 4, 4, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels.flip());
        }
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
    }

    private static void attribute(String name, int size, int type, boolean normalized, int offset) {
        int location = GL20C.glGetAttribLocation(program, name);
        GL20C.glEnableVertexAttribArray(location);
        GL20C.glVertexAttribPointer(location, size, type, normalized, 20, offset);
    }
}
