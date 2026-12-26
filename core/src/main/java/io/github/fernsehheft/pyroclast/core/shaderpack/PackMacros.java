package io.github.fernsehheft.pyroclast.core.shaderpack;

import io.github.fernsehheft.pyroclast.core.VulkanContext;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The macros that packs use to find out what they run on. */
public final class PackMacros {
    /** In the order of their numbers. */
    private static final List<String> STAGES = List.of("NONE", "SKY", "SUNSET", "CUSTOM_SKY", "SUN", "MOON", "STARS", "VOID", "TERRAIN_SOLID",
            "TERRAIN_CUTOUT_MIPPED", "TERRAIN_CUTOUT", "ENTITIES", "BLOCK_ENTITIES", "DESTROY", "OUTLINE", "DEBUG", "HAND_SOLID", "TERRAIN_TRANSLUCENT",
            "TRIPWIRE", "PARTICLES", "CLOUDS", "RAIN_SNOW", "WORLD_BORDER", "HAND_TRANSLUCENT");

    private PackMacros() {}

    public static int stage(String name) {
        return Math.max(0, STAGES.indexOf(name));
    }

    static Map<String, String> stages() {
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < STAGES.size(); i++) result.put("MC_RENDER_STAGE_" + STAGES.get(i), String.valueOf(i));
        return result;
    }

    /** @param minecraft for example 12111 for 1.21.11 */
    public static Map<String, String> create(VulkanContext ctx, int minecraft) {
        Map<String, String> result = new HashMap<>();
        result.put("MC_VERSION", String.valueOf(minecraft));
        // Programs are translated, so what counts is the newest GLSL that a pack may use.
        result.put("MC_GL_VERSION", "460");
        result.put("MC_GLSL_VERSION", "460");
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        result.put(os.contains("win") ? "MC_OS_WINDOWS" : os.contains("mac") ? "MC_OS_MAC" : "MC_OS_LINUX", "");
        String vendor = ctx.vendorName.toUpperCase(Locale.ROOT);
        String gpu = ctx.deviceName.toUpperCase(Locale.ROOT);
        String known = vendor.contains("NVIDIA") ? "NVIDIA" : vendor.contains("AMD") ? "AMD" : vendor.contains("INTEL") ? "INTEL" : vendor.contains("MESA") ? "MESA" : "OTHER";
        result.put("MC_GL_VENDOR_" + known, "");
        result.put("MC_GL_RENDERER_" + (gpu.contains("GEFORCE") ? "GEFORCE" : gpu.contains("RADEON") ? "RADEON" : gpu.contains("INTEL") ? "INTEL" : "OTHER"), "");
        result.put("MC_RENDER_QUALITY", "1.0");
        result.put("MC_SHADOW_QUALITY", "1.0");
        result.put("MC_HAND_DEPTH", "0.125");
        result.putAll(stages());
        result.put("PYROCLAST", "");
        // Packs test for Iris to find out whether they may use extensions of the format, such as more color buffers.
        result.put("IS_IRIS", "");
        result.put("IRIS_VERSION", "10800");
        for (String feature : FEATURES) result.put("IRIS_FEATURE_" + feature, "");
        return result;
    }

    /** Extensions of the format that packs can ask for. */
    static final List<String> FEATURES = List.of("SEPARATE_HARDWARE_SAMPLERS", "PER_BUFFER_BLENDING", "COMPUTE_SHADERS", "CUSTOM_IMAGES", "SSBO");
}
