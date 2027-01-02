package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.util.shaderc.Shaderc.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Translates packs and lets the real compiler judge the result. Needs no graphics card. */
class ShaderPackTest {
    static final Map<String, String> MACROS = new java.util.HashMap<>(PackMacros.stages());

    static {
        MACROS.putAll(Map.of("MC_VERSION", "12111", "MC_GL_VERSION", "460", "MC_GLSL_VERSION", "460", "IS_IRIS", "", "MC_HAND_DEPTH", "0.125",
                "MC_RENDER_QUALITY", "1.0", "MC_SHADOW_QUALITY", "1.0"));
        for (String feature : PackMacros.FEATURES) MACROS.put("IRIS_FEATURE_" + feature, "");
    }

    private static final String MATRICES = """
            layout(@matrices@) uniform TestMatrices {
                mat4 pyro_ModelView; mat4 pyro_Projection; mat4 pyro_TextureMatrix0; vec4 pyro_ColorModulator; vec2 pyro_ScreenSize;
            };
            """;
    static final Glue TERRAIN = glue(true, false, "Position", "Color", "UV0", "UV2", "Normal");
    static final Glue ENTITIES = glue(false, false, "Position", "Color", "UV0", "UV1", "UV2", "Normal");
    static final Glue LINES = glue(false, true, "Position", "Color", "Normal", "LineWidth");

    /** What the mods supply for a vertex format. */
    private static Glue glue(boolean terrain, boolean lines, String... names) {
        StringBuilder inputs = new StringBuilder();
        for (int i = 0; i < names.length; i++) {
            String type = switch (names[i]) {
                case "Color" -> "vec4";
                case "UV0" -> "vec2";
                case "UV1", "UV2" -> "ivec2";
                case "LineWidth" -> "float";
                default -> "vec3";
            };
            inputs.append("layout(location = ").append(i).append(") in ").append(type).append(" pyro_in").append(names[i]).append(";\n");
        }
        boolean entity = List.of(names).contains("UV1");
        return new GameGlue("test", MATRICES, List.of(new Glue.Buffer("matrices", Glue.BufferKind.UNIFORM)), inputs.toString(), java.util.Set.of(names), "pyro_inPosition",
                terrain, lines, !lines, 32, 0, 16, entity).create();
    }

    private static Glue glueFor(String program) {
        return program.matches("gbuffers_(line|basic).*") ? LINES : program.matches(".*(entities|hand|block|spidereyes|glint).*") ? ENTITIES : TERRAIN;
    }

    static ShaderPack testPack(Map<String, String> options) throws IOException {
        Path path = Path.of("..", "tools", "testpack");
        assertTrue(PackFiles.isPack(path));
        return new ShaderPack("testpack", PackFiles.open(path), MACROS, options);
    }

    /** Returns the messages of all programs that do not compile. */
    static List<String> compileAll(ShaderPack pack, String dimensionId) {
        List<String> problems = new ArrayList<>();
        ShaderPack.Dimension dimension = pack.dimension(dimensionId);
        long compiler = shaderc_compiler_initialize();
        long options = shaderc_compile_options_initialize();
        shaderc_compile_options_set_target_env(options, shaderc_target_env_vulkan, shaderc_env_version_vulkan_1_2);
        for (ShaderPack.Program program : dimension.all()) {
            // Photon has these for something outside of the format, the loader never asks for them.
            if (program.replaced().endsWith("_voxels")) continue;
            boolean geometry = program.replaced().matches("(gbuffers|shadow(?!comp)).*");
            boolean compute = program.stages().containsKey(GlslTransformer.Stage.COMPUTE);
            List<Map<GlslTransformer.Stage, Preprocessor.Result>> variants = new ArrayList<>();
            if (compute) variants.add(Map.of(GlslTransformer.Stage.COMPUTE, program.stages().get(GlslTransformer.Stage.COMPUTE)));
            if (program.stages().containsKey(GlslTransformer.Stage.VERTEX)) {
                Map<GlslTransformer.Stage, Preprocessor.Result> stages = new java.util.EnumMap<>(program.stages());
                stages.remove(GlslTransformer.Stage.COMPUTE);
                variants.add(stages);
            }
            for (Map<GlslTransformer.Stage, Preprocessor.Result> stages : variants) {
                try {
                    GlslTransformer.transform(stages, geometry ? glueFor(program.replaced()) : Glue.FULLSCREEN, geometry).sources().forEach((stage, source) -> {
                        int kind = switch (stage) {
                            case VERTEX -> shaderc_glsl_vertex_shader;
                            case GEOMETRY -> shaderc_glsl_geometry_shader;
                            case FRAGMENT -> shaderc_glsl_fragment_shader;
                            case COMPUTE -> shaderc_glsl_compute_shader;
                        };
                        long result = io.github.fernsehheft.pyroclast.core.ShaderCompiler.toSpirv(compiler, source, kind, program.replaced() + "." + stage, options);
                        if (shaderc_result_get_compilation_status(result) != shaderc_compilation_status_success) {
                            String message = shaderc_result_get_error_message(result);
                            problems.add(message.lines().limit(4).reduce("", (a, b) -> a + b + "\n"));
                            write(program.replaced() + "." + stage, source);
                        }
                        shaderc_result_release(result);
                    });
                } catch (RuntimeException e) {
                    problems.add(program.replaced() + ": " + e);
                }
            }
        }
        shaderc_compile_options_release(options);
        shaderc_compiler_release(compiler);
        return problems;
    }

    private static void write(String name, String source) {
        try {
            Files.createDirectories(Path.of("build", "failed-shaders"));
            Files.writeString(Path.of("build", "failed-shaders", name + ".glsl"), source);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void everyProgramCompiles() throws IOException {
        assertEquals(List.of(), compileAll(testPack(Map.of()), "minecraft:overworld"));
        assertEquals(List.of(), compileAll(testPack(Map.of("SHADOWS", "false", "WAVING", "false", "TINT", "true")), "minecraft:overworld"));
    }

    /** What real packs need: structures between the stages, image qualifiers in old versions and the fog of old OpenGL. */
    @Test
    void oldAndUnusualCode() {
        String structure = "struct Cloud { float a; vec2 b; mat3 c[2]; };\n";
        Map<GlslTransformer.Stage, Preprocessor.Result> stages = Map.of(
                GlslTransformer.Stage.VERTEX, new Preprocessor.Result(structure + "flat out Cloud cloud; flat out mat2x4 m; out vec2 uv;\n"
                        + "writeonly uniform image2D colorimg3;\n"
                        + "void main() { cloud.a = gl_Fog.end; m = mat2x4(1.0); uv = vec2(0.5); gl_Position = ftransform(); }", 130, ""),
                GlslTransformer.Stage.FRAGMENT, new Preprocessor.Result(structure + "flat in Cloud cloud; flat in mat2x4 m; in vec2 uv; uniform vec3 fogColor;\n"
                        + "void main() { gl_FragData[0] = vec4(fogColor * gl_Fog.start, cloud.a + m[1].w + uv.x); }", 130, ""));
        GlslTransformer.Result result = GlslTransformer.transform(stages, Glue.FULLSCREEN, false);
        // One for a, one for b and three for each of the two matrices.
        assertTrue(result.sources().get(GlslTransformer.Stage.VERTEX).contains("layout(location = 8) flat out mat2x4 m;"));
        assertTrue(result.sources().get(GlslTransformer.Stage.VERTEX).contains("layout(location = 10) out vec2 uv;"));
        assertTrue(result.uniforms().stream().anyMatch(u -> u.name().equals("fogEnd")));
        long compiler = shaderc_compiler_initialize();
        long options = shaderc_compile_options_initialize();
        shaderc_compile_options_set_target_env(options, shaderc_target_env_vulkan, shaderc_env_version_vulkan_1_2);
        result.sources().forEach((stage, source) -> {
            int kind = stage == GlslTransformer.Stage.VERTEX ? shaderc_glsl_vertex_shader : shaderc_glsl_fragment_shader;
            long compiled = io.github.fernsehheft.pyroclast.core.ShaderCompiler.toSpirv(compiler, source, kind, "test", options);
            assertEquals(shaderc_compilation_status_success, shaderc_result_get_compilation_status(compiled), () -> shaderc_result_get_error_message(compiled) + source);
            shaderc_result_release(compiled);
        });
        shaderc_compile_options_release(options);
        shaderc_compiler_release(compiler);
    }

    /** The vertex buffer decides about the type of an attribute, whatever the game's shader declares. */
    @Test
    void attributesOfEveryKind() {
        long compiler = shaderc_compiler_initialize();
        long options = shaderc_compile_options_initialize();
        shaderc_compile_options_set_target_env(options, shaderc_target_env_vulkan, shaderc_env_version_vulkan_1_2);
        List<String> names = List.of("Position", "Color", "UV0", "UV1", "UV2", "Normal");
        ShaderPack.Program program = DefaultPrograms.geometry("gbuffers_damagedblock");
        for (String kind : List.of("", "i", "u")) {
            StringBuilder inputs = new StringBuilder();
            for (int i = 0; i < names.size(); i++) inputs.append(GameGlue.input(i, names.get(i), kind));
            Glue glue = new GameGlue("test" + kind, MATRICES, List.of(new Glue.Buffer("matrices", Glue.BufferKind.UNIFORM)), inputs.toString(),
                    java.util.Set.copyOf(names), "pyro_inPosition", true, false, true, 36, 0, 16, true).create();
            String source = GlslTransformer.transform(program.stages(), glue, true).sources().get(GlslTransformer.Stage.VERTEX);
            long result = io.github.fernsehheft.pyroclast.core.ShaderCompiler.toSpirv(compiler, source, shaderc_glsl_vertex_shader, "test" + kind, options);
            assertEquals(shaderc_compilation_status_success, shaderc_result_get_compilation_status(result), () -> shaderc_result_get_error_message(result) + source);
            shaderc_result_release(result);
        }
        shaderc_compile_options_release(options);
        shaderc_compiler_release(compiler);
        assertNull(GameGlue.input(0, "Other", ""));
    }

    /** Checks any other packs in a folder: -Ptestpacks=folder. */
    @Test
    void otherPacksCompile() throws IOException {
        String folder = System.getProperty("pyroclast.testpacks", "");
        org.junit.jupiter.api.Assumptions.assumeFalse(folder.isEmpty());
        List<String> problems = new ArrayList<>();
        try (var paths = Files.list(Path.of(folder))) {
            for (Path path : paths.filter(PackFiles::isPack).toList()) {
                ShaderPack pack = new ShaderPack(path.getFileName().toString(), PackFiles.open(path), MACROS, Map.of());
                for (String dimension : List.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end")) {
                    for (String problem : compileAll(pack, dimension)) problems.add(pack.name + " " + dimension + " " + problem);
                }
            }
        }
        assertEquals("", String.join("\n", problems));
    }

    @Test
    void optionsAndProfiles() throws IOException {
        ShaderPack pack = testPack(Map.of());
        assertEquals("true", pack.options.value("SHADOWS"));
        assertEquals("false", pack.options.value("TINT"));
        assertEquals("0.6", pack.options.value("SHADOW_STRENGTH"));
        assertEquals("2048", pack.options.value("shadowMapResolution"));
        assertEquals(List.of("LOW", "HIGH"), pack.profiles());
        assertNull(pack.dimension("minecraft:overworld").exact("composite2"));
        pack.applyProfile("LOW");
        assertEquals("LOW", pack.activeProfile());
        pack.options.set("TINT", "true");
        pack.options.set("shadowMapResolution", "4096");
        pack.reload();
        ShaderPack.Dimension dimension = pack.dimension("minecraft:overworld");
        assertNotNull(dimension.exact("composite2"));
        assertEquals(4096, dimension.settings.number("shadowMapResolution", 0));
        assertEquals("false", pack.properties().get("shadow.enabled"));
        assertEquals("Shadows", pack.translate("de_de", "option.SHADOWS"));
    }

    @Test
    void settingsComeFromThePrograms() throws IOException {
        ShaderPack pack = testPack(Map.of());
        ShaderPack.Dimension dimension = pack.dimension("minecraft:overworld");
        assertEquals("RGBA16F", dimension.settings.format(0));
        assertEquals("R11F_G11F_B10F", dimension.settings.format(3));
        assertFalse(dimension.settings.clears(3));
        assertTrue(dimension.settings.clears(0));
        assertArrayEquals(new int[] {0, 1, 2}, dimension.exact("gbuffers_water").targets());
        assertArrayEquals(new int[] {4}, dimension.exact("composite").targets());
        assertEquals("gbuffers_terrain", dimension.geometry("gbuffers_damagedblock").replaced());
        assertEquals("gbuffers_basic", dimension.geometry("gbuffers_skybasic").replaced());
        assertEquals(List.of("composite", "composite1"), dimension.passes("composite"));
        assertEquals(List.of("minecraft:water", "flowing_water"), pack.ids("block").get(10003));
        assertEquals(List.of("lava", "glowstone"), pack.ids("block").get(10004));
    }

    @Test
    void customUniforms() throws IOException {
        ShaderPack pack = testPack(Map.of());
        UniformValues values = new UniformValues();
        assertEquals(Map.of(), values.define(pack.properties()));
        values.projection.setPerspective(1, 1, 0.05f, 100);
        values.set("isEyeInWater", 0);
        values.update(0.05, 0, pack.dimension("minecraft:overworld").settings);
        assertEquals(1, values.number("dayLight"), 1e-6);
        assertEquals(0, values.number("underwater"), 1e-6);
        assertArrayEquals(new double[] {0.45, 0.65, 1}, java.util.Arrays.copyOf(values.get("skyTint"), 3), 1e-6);
        values.set("isEyeInWater", 1);
        values.update(0.25, 0, pack.dimension("minecraft:overworld").settings);
        assertTrue(values.number("underwater") > 0.5 && values.number("underwater") < 1);
    }

    /** At noon the sun is above and shadows fall straight down. */
    @Test
    void sunAndShadowMatrices() {
        UniformValues values = new UniformValues();
        values.projection.setPerspective(1, 1, 0.05f, 100);
        values.update(0.05, 0, new Settings());
        assertEquals(100, values.get("sunPosition")[1], 1e-3);
        assertEquals(0.25, values.number("sunAngle"), 1e-6);
        org.joml.Vector4f high = values.shadowModelView.transform(new org.joml.Vector4f(0, 50, 0, 1));
        org.joml.Vector4f low = values.shadowModelView.transform(new org.joml.Vector4f(0, 0, 0, 1));
        assertEquals(50, high.z - low.z, 1e-3);
        // The light and the shadow map agree at other times as well.
        for (float angle : new float[] {0.1f, 0.2f, 0.4f, 0.6f, 0.9f}) {
            values.update(0.05, angle, new Settings());
            double[] light = values.get("shadowLightPosition");
            org.joml.Vector4f toLight = values.shadowModelView.transform(new org.joml.Vector4f((float) light[0], (float) light[1], (float) light[2], 0));
            assertEquals(100, toLight.z, 0.01, "angle " + angle);
        }
    }

    @Test
    void preprocessor() {
        String text = Preprocessor.glsl("#version 330 core\n#define A 2\n#define MUL(x, y) ((x) * (y))\n#if A > 1 && defined(B)\nint b = MUL(A, 3);\n#elif 1\nno\n#endif\n",
                new java.util.HashMap<>(Map.of("B", ""))).text();
        assertTrue(text.replace(" ", "").contains("intb=((2)*(3));"), text);
        assertFalse(text.contains("no"), text);
        assertTrue(Preprocessor.condition("(1 << 3) == 8 && !defined FOO", Map.of()));
    }

    @Test
    void halves() {
        for (float f : new float[] {0, 1, -2, 0.5f, 65504, 6.1035156e-5f, 5.9604645e-8f, 0.333251953125f}) assertEquals(f, Half.toFloat(Half.fromFloat(f)));
        assertEquals(Float.POSITIVE_INFINITY, Half.toFloat(Half.fromFloat(70000)));
    }
}
