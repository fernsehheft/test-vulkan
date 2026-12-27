package io.github.fernsehheft.pyroclast.shaders;

import io.github.fernsehheft.pyroclast.backend.PackSession;
import io.github.fernsehheft.pyroclast.backend.VulkanDevice;
import io.github.fernsehheft.pyroclast.core.shaderpack.PackLibrary;
import io.github.fernsehheft.pyroclast.core.shaderpack.PackMacros;
import io.github.fernsehheft.pyroclast.core.shaderpack.ShaderPack;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Loads the shader pack that the player has chosen, and leads it through each frame. */
public final class Shaders {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
    private static final int MINECRAFT = 12111;

    private static @Nullable PackLibrary library;
    /** The choice has changed since the last frame. */
    private static boolean changed = true;
    private static long lastFrame;
    private static final Vector4f fog = new Vector4f();

    private Shaders() {}

    public static PackLibrary library() {
        if (library == null) library = new PackLibrary(FabricLoader.getInstance().getGameDir());
        return library;
    }

    public static Map<String, String> macros() {
        return PackMacros.create(VulkanDevice.context(), MINECRAFT);
    }

    /** Chooses a pack; it is loaded with the next frame of the world. */
    public static void select(String name, boolean enabled) {
        library().select(name, enabled);
        changed = true;
    }

    /** Loads the pack again from its files. */
    public static void reload() {
        changed = true;
    }

    /** Whether the world is drawn by a pack. */
    public static boolean isActive() {
        return VulkanDevice.packs() != null;
    }

    public static boolean isDrawing() {
        PackSession session = VulkanDevice.packs();
        return session != null && session.isDrawing();
    }

    /** The color of the fog in the current frame. */
    public static Vector4f fogColor() {
        return fog;
    }

    private static String dimension() {
        return Minecraft.getInstance().level.dimension().identifier().toString();
    }

    /** Called before each frame of the world. */
    public static void beforeFrame() {
        if (!changed) return;
        changed = false;
        Minecraft mc = Minecraft.getInstance();
        PackLibrary packs = library();
        boolean before = isActive();
        try {
            ShaderPack pack = packs.isEnabled() && packs.names().contains(packs.selected()) ? packs.open(packs.selected(), macros()) : null;
            BlockIds.load(pack);
            if (pack == null) {
                VulkanDevice.usePack(null, null);
            } else {
                long start = System.nanoTime();
                VulkanDevice.usePack(pack, dimension(), GameValues::constants);
                GameValues.load(pack);
                LOGGER.info("Loaded shader pack {} in {} ms", pack.name, (System.nanoTime() - start) / 1_000_000);
            }
        } catch (Exception e) {
            fail(packs.selected(), e);
        }
        // The meshes of the terrain contain the block numbers of the pack.
        if (before || isActive()) mc.levelRenderer.allChanged();
    }

    /** Goes on without a pack. */
    private static void fail(String name, Exception e) {
        LOGGER.error("Shader pack {} does not work", name, e);
        BlockIds.load(null);
        VulkanDevice.usePack(null, null);
        String message = String.valueOf(e.getMessage()).lines().findFirst().orElse("");
        Minecraft.getInstance().gui.getChat().addMessage(Component.literal("Pyroclast: the shader pack " + name + " does not work: "
                + message.substring(0, Math.min(message.length(), 300))).withStyle(ChatFormatting.RED));
    }

    /**
     * Starts a frame and draws the shadow map.
     *
     * @param entities draws the entities for the shadow map
     */
    public static void begin(Camera camera, float partialTick, Matrix4fc modelView, Matrix4fc projection, Vector4f fogColor, float skyAngle,
            RenderSection @Nullable [] sections, Runnable entities) {
        PackSession session = VulkanDevice.packs();
        if (session == null) return;
        try {
            long now = System.nanoTime();
            double seconds = lastFrame == 0 ? 0.016 : Math.min((now - lastFrame) / 1e9, 1);
            lastFrame = now;
            fog.set(fogColor);
            session.values.modelView.set(modelView);
            session.values.projection.set(projection);
            GameValues.update(session.values, camera, partialTick, fogColor);
            session.begin(dimension(), library().upscaling(), seconds, skyAngle, fogColor);
            Vec3 position = camera.position();
            if (sections != null && session.hasShadow()) {
                boolean drawEntities = session.pack.properties().flag("shadowEntities", true);
                session.drawShadow(sections, position.x, position.y, position.z, drawEntities ? entities : () -> {});
            }
            session.beginWorld();
        } catch (RuntimeException e) {
            giveUp(session, e);
        }
    }

    /** Called when everything opaque except the hand is drawn. */
    public static void beforeTranslucent(Runnable hand) {
        if (!isDrawing()) return;
        PackSession session = VulkanDevice.packs();
        try {
            session.beforeTranslucent(hand);
        } catch (RuntimeException e) {
            giveUp(session, e);
        }
    }

    public static void finish() {
        if (!isDrawing()) return;
        PackSession session = VulkanDevice.packs();
        try {
            session.finish();
        } catch (RuntimeException e) {
            giveUp(session, e);
        }
    }

    private static void giveUp(PackSession session, RuntimeException e) {
        fail(session.pack.name, e);
        Minecraft.getInstance().levelRenderer.allChanged();
    }
}
