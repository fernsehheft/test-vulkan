package io.github.fernsehheft.pyroclast.backend;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import io.github.fernsehheft.pyroclast.core.PackedVertices;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Rewrites Minecraft's desktop GLSL into Vulkan GLSL. OpenGL matches shader
 * inputs, outputs and resources by name when linking; Vulkan needs explicit
 * numbers, so both stages of a pipeline are translated together.
 *
 * <p>The input must already be preprocessed, so that every declaration that is
 * still in the text is really active.
 */
final class ShaderTranslator {
    enum ResourceKind { UNIFORM_BUFFER, STORAGE_BUFFER, TEXEL_BUFFER, SAMPLER }

    record Resource(String name, ResourceKind kind, int binding) {}

    record Result(String vertex, String fragment, List<Resource> resources) {}

    private static final Pattern BLOCK = Pattern.compile("layout\\s*\\(\\s*std140\\s*\\)\\s*uniform\\s+(\\w+)\\s*\\{");
    private static final Pattern OPAQUE = Pattern.compile("(?m)^\\s*uniform\\s+(?:(?:low|medium|high)p\\s+)?([iu]?sampler\\w+)\\s+(\\w+)\\s*;");
    private static final Pattern INTERFACE = Pattern.compile(
            "(?m)^[ \\t]*((?:(?:flat|smooth|noperspective|centroid)\\s+)*)(in|out)\\s+(?:(?:low|medium|high)p\\s+)?(\\w+)\\s+(\\w+)\\s*;");
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*#version.*$");
    private static final Pattern LINE = Pattern.compile("(?m)^\\s*#line.*$");
    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");
    /** Words that are free in GLSL 330 but reserved in Vulkan GLSL 450. */
    private static final Pattern RESERVED = Pattern.compile("\\b(sampler|sample|buffer|shared|patch|texture2D)\\b(?!\\s*\\()");

    /** Per-section data of terrain that is drawn in batches: xyz is the position, w the visibility as float bits. */
    static final String SECTIONS = "pyroclast_Sections";
    /** The particles of a batch, and what changes with each frame. */
    static final String PARTICLES = "pyroclast_Particles";
    static final String PARTICLE_FRAME = "pyroclast_ParticleFrame";
    private static final Pattern SECTION_BLOCK = Pattern.compile("uniform\\s+ChunkSection\\s*\\{[^}]*\\}\\s*;");

    private final Map<String, Resource> resources = new LinkedHashMap<>();
    private final Map<String, Integer> varyings = new HashMap<>();

    static Result translate(String vertex, String fragment, VertexFormat attributes) {
        ShaderTranslator t = new ShaderTranslator();
        String vs = t.vertex(t.common(vertex), attributes);
        String fs = t.fragment(t.common(fragment));
        return new Result(vs, fs, List.copyOf(t.resources.values()));
    }

    /**
     * Translates a terrain pipeline so that one draw call can cover many sections. The two values that differ between
     * sections come from an array instead of the ChunkSection block. Returns null if the shaders don't use that block.
     */
    static @Nullable Result translateBatched(String vertex, String fragment, VertexFormat attributes) {
        return translateBatched(vertex, fragment, attributes, false);
    }

    /** The same for {@link PackedVertices}. Returns null if the shader needs something that they do not have. */
    static @Nullable Result translatePacked(String vertex, String fragment, VertexFormat attributes) {
        Map<String, String> inputs = new HashMap<>(Map.of("Position", "vec3", "Color", "vec4", "UV0", "vec2", "UV2", "ivec2"));
        StringBuilder rest = new StringBuilder();
        Matcher m = INTERFACE.matcher(vertex);
        while (m.find()) {
            if (!m.group(2).equals("in")) continue;
            String name = m.group(4);
            boolean known = m.group(3).equals(inputs.remove(name));
            if (!known && Pattern.compile("\\b" + name + "\\b").matcher(vertex.substring(m.end())).find()) return null;
            m.appendReplacement(rest, m.group(3) + " " + name + ";");
        }
        m.appendTail(rest);
        for (Map.Entry<String, String> missing : inputs.entrySet()) rest.insert(0, missing.getValue() + " " + missing.getKey() + ";\n");
        return translateBatched(rest.toString(), fragment, attributes, true);
    }

    private static final Pattern SAMPLED = Pattern.compile("\\(\\s*UseRgss\\s*==\\s*1\\s*\\?[^:;]*:\\s*sampleNearest\\s*(\\([^;]*?TextureSize\\s*\\))\\s*\\)");

    /**
     * A terrain shader that reads textures faster, for the setting without texture filtering. The game's shader has the
     * graphics card compute the mipmap level from two gradients, which takes several times as long as giving it the level.
     * Returns null if the shader is not the game's.
     */
    static @Nullable String withPlainTextures(String fragment) {
        Matcher sampled = SAMPLED.matcher(fragment);
        Matcher main = MAIN.matcher(fragment);
        if (!main.find() || !sampled.find(main.end()) || !fragment.contains("textureGrad")) return null;
        return fragment.substring(0, main.start()) + """
                vec4 pyroclast_sample(sampler2D source, vec2 uv, vec2 pixelSize) {
                    vec2 du = dFdx(uv), dv = dFdy(uv);
                    vec2 texelScreenSize = sqrt(du * du + dv * dv);
                    vec2 texels = uv / pixelSize;
                    vec2 center = round(texels) - 0.5;
                    vec2 offset = clamp((texels - center - 0.5) * pixelSize / texelScreenSize + 0.5, 0.0, 1.0);
                    du /= pixelSize;
                    dv /= pixelSize;
                    return textureLod(source, (center + offset) * pixelSize, 0.5 * log2(max(max(dot(du, du), dot(dv, dv)), 1e-9)));
                }
                """ + fragment.substring(main.start(), sampled.start()) + "pyroclast_sample" + sampled.group(1) + fragment.substring(sampled.end());
    }

    private static @Nullable Result translateBatched(String vertex, String fragment, VertexFormat attributes, boolean packed) {
        Matcher vertexBlock = SECTION_BLOCK.matcher(vertex);
        if (!vertexBlock.find()) return null;
        ShaderTranslator t = new ShaderTranslator();
        String vs = renameSectionValues(vertex, vertexBlock, "pyroclast_sections[gl_InstanceIndex].xyz",
                "intBitsToFloat(pyroclast_sections[gl_InstanceIndex].w)",
                "\nflat out ivec3 pyroclast_position;\nflat out float pyroclast_visibility;\n");
        vs = t.common(vs);
        int binding = t.bind(SECTIONS, ResourceKind.STORAGE_BUFFER);
        vs = vs.replaceFirst("#version 450\n", "#version 450\nlayout(std430, binding = " + binding + ") readonly buffer "
                + SECTIONS + " { ivec4 pyroclast_sections[]; };\n");
        vs = t.vertex(vs, attributes).replace("    pyroclast_main();", """
                    pyroclast_position = pyroclast_sections[gl_InstanceIndex].xyz;
                    pyroclast_visibility = intBitsToFloat(pyroclast_sections[gl_InstanceIndex].w);
                    pyroclast_main();""".stripIndent().indent(4).stripTrailing());

        if (packed) {
            vs = vs.replaceFirst("#version 450\n", """
                    #version 450
                    layout(location = 0) in uvec4 pyroclast_packedPosition;
                    layout(location = 1) in vec4 pyroclast_packedColor;
                    layout(location = 2) in uvec2 pyroclast_packedTexture;
                    """).replace("    pyroclast_main();", """
                        Position = vec3(pyroclast_packedPosition.xyz) * %s - %s;
                        Color = pyroclast_packedColor;
                        UV0 = vec2(pyroclast_packedTexture) * %s;
                        UV2 = ivec2(pyroclast_packedPosition.w & 0xffu, pyroclast_packedPosition.w >> 8);
                        pyroclast_main();""".formatted(1f / PackedVertices.STEPS, (float) PackedVertices.REACH, 1f / 65536).stripIndent().indent(4).stripTrailing());
        }

        Matcher fragmentBlock = SECTION_BLOCK.matcher(fragment);
        String fs = !fragmentBlock.find() ? fragment : renameSectionValues(fragment, fragmentBlock, "pyroclast_position", "pyroclast_visibility",
                "\nflat in ivec3 pyroclast_position;\nflat in float pyroclast_visibility;\n");
        fs = t.fragment(t.common(fs));
        return new Result(vs, fs, List.copyOf(t.resources.values()));
    }

    /**
     * Translates a particle pipeline so that the vertex shader computes the corners. Returns null if the shader reads
     * anything that the array does not have.
     */
    static @Nullable Result translateParticles(String vertex, String fragment, VertexFormat attributes) {
        Map<String, String> inputs = new HashMap<>(Map.of("Position", "vec3", "UV0", "vec2", "Color", "vec4", "UV2", "ivec2"));
        StringBuilder rest = new StringBuilder();
        Matcher m = INTERFACE.matcher(vertex);
        while (m.find()) {
            if (!m.group(2).equals("in")) continue;
            if (!m.group(3).equals(inputs.remove(m.group(4)))) return null;
            m.appendReplacement(rest, m.group(3) + " " + m.group(4) + ";");
        }
        m.appendTail(rest);
        for (String missing : inputs.keySet()) {
            rest.insert(0, inputs.get(missing) + " " + missing + ";\n");
        }
        ShaderTranslator t = new ShaderTranslator();
        String vs = t.common(rest.toString());
        vs = vs.replaceFirst("#version 450\n", """
                #version 450
                struct pyroclast_Particle { vec4 before; vec4 now; vec4 texture; uint color; uint light; float turnedBefore; float turned; };
                layout(std430, binding = %d) readonly buffer %s { pyroclast_Particle pyroclast_particles[]; };
                layout(std430, binding = %d) readonly buffer %s { vec4 pyroclast_offset; vec4 pyroclast_right; vec4 pyroclast_up; };
                """.formatted(t.bind(PARTICLES, ResourceKind.STORAGE_BUFFER), PARTICLES, t.bind(PARTICLE_FRAME, ResourceKind.STORAGE_BUFFER), PARTICLE_FRAME));
        vs = t.vertex(vs, attributes).replace("    pyroclast_main();", """
                    pyroclast_Particle particle_ = pyroclast_particles[gl_VertexIndex >> 2];
                    int corner_ = gl_VertexIndex & 3;
                    vec4 center_ = mix(particle_.before, particle_.now, pyroclast_offset.w);
                    vec2 side_ = vec2(corner_ < 2 ? 1.0 : -1.0, corner_ == 1 || corner_ == 2 ? 1.0 : -1.0) * center_.w;
                    if (particle_.turned != 0.0) {
                        float angle_ = mix(particle_.turnedBefore, particle_.turned, pyroclast_offset.w);
                        side_ = vec2(side_.x * cos(angle_) - side_.y * sin(angle_), side_.x * sin(angle_) + side_.y * cos(angle_));
                    }
                    Position = center_.xyz + pyroclast_offset.xyz + pyroclast_right.xyz * side_.x + pyroclast_up.xyz * side_.y;
                    UV0 = vec2(corner_ < 2 ? particle_.texture.z : particle_.texture.x, corner_ == 1 || corner_ == 2 ? particle_.texture.y : particle_.texture.w);
                    Color = unpackUnorm4x8(particle_.color);
                    UV2 = ivec2(particle_.light & 0xffffu, particle_.light >> 16);
                    pyroclast_main();""".stripIndent().indent(4).stripTrailing());
        return new Result(vs, t.fragment(t.common(fragment)), List.copyOf(t.resources.values()));
    }

    private static String renameSectionValues(String source, Matcher block, String position, String visibility, String declarations) {
        String members = replaceSectionValues(block.group(), "pyroclast_unusedPosition", "pyroclast_unusedVisibility");
        return source.substring(0, block.start()) + members + declarations
                + replaceSectionValues(source.substring(block.end()), position, visibility);
    }

    private static String replaceSectionValues(String source, String position, String visibility) {
        return source.replaceAll("\\bChunkPosition\\b", position).replaceAll("\\bChunkVisibility\\b", visibility);
    }

    private String common(String source) {
        source = VERSION.matcher(source).replaceAll("");
        source = LINE.matcher(source).replaceAll("");
        source = RESERVED.matcher(source).replaceAll("$1_");
        source = BLOCK.matcher(source).replaceAll(m ->
                "layout(std140, binding = " + bind(m.group(1), ResourceKind.UNIFORM_BUFFER) + ") uniform " + m.group(1) + " {");
        source = OPAQUE.matcher(source).replaceAll(m -> {
            ResourceKind kind = m.group(1).endsWith("Buffer") ? ResourceKind.TEXEL_BUFFER : ResourceKind.SAMPLER;
            return "layout(binding = " + bind(m.group(2), kind) + ") uniform " + m.group(1) + " " + m.group(2) + ";";
        });
        return "#version 450\n" + source;
    }

    private int bind(String name, ResourceKind kind) {
        Resource r = resources.computeIfAbsent(name, n -> new Resource(n, kind, resources.size()));
        if (r.kind() != kind) throw new VulkanException("Shader resource " + name + " has a different type in each stage");
        return r.binding();
    }

    private String vertex(String source, VertexFormat attributes) {
        int[] next = {0};
        source = INTERFACE.matcher(source).replaceAll(m -> {
            String type = m.group(3);
            String name = m.group(4);
            if (m.group(2).equals("in")) {
                int location = attributes.getElementAttributeNames().indexOf(name);
                // OpenGL feeds a constant to attributes that the vertex format lacks.
                if (location < 0) return "const " + type + " " + name + " = " + type + "(0);";
                int bytes = VulkanConst.byteLocation(attributes, location);
                if (bytes >= 0) return joinFloats(type, name, bytes, attributes.getElements().get(location).count());
                String fed = attributeType(attributes.getElements().get(location), type);
                if (fed.equals(type)) return "layout(location = " + location + ") in " + type + " " + name + ";";
                // OpenGL tolerates a shader that reads integers as floats, Vulkan does not.
                return "layout(location = " + location + ") in " + fed + " pyroclast_in_" + name + ";\n"
                        + type + " " + name + " = " + type + "(pyroclast_in_" + name + ");";
            }
            int location = next[0];
            next[0] += slots(type);
            varyings.put(name, location);
            return "layout(location = " + location + ") " + m.group(1) + "out " + type + " " + name + ";";
        });
        source = source.replaceAll("\\bgl_VertexID\\b", "gl_VertexIndex").replaceAll("\\bgl_InstanceID\\b", "gl_InstanceIndex");
        Matcher main = MAIN.matcher(source);
        if (!main.find()) throw new VulkanException("Vertex shader has no main function");
        // OpenGL clips depth to -w..w, Vulkan to 0..w. "invariant" keeps passes
        // that redraw the same geometry with an EQUAL depth test exact.
        return main.replaceFirst("invariant gl_Position;\nvoid pyroclast_main()") + """

                void main() {
                    pyroclast_main();
                    gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;
                }
                """;
    }

    private String fragment(String source) {
        int[] nextOutput = {0};
        return INTERFACE.matcher(source).replaceAll(m -> {
            String type = m.group(3);
            String name = m.group(4);
            if (m.group(2).equals("out")) {
                return "layout(location = " + nextOutput[0]++ + ") out " + type + " " + name + ";";
            }
            Integer location = varyings.get(name);
            if (location == null) return "const " + type + " " + name + " = " + type + "(0);";
            return "layout(location = " + location + ") " + m.group(1) + "in " + type + " " + name + ";";
        });
    }

    private static String joinFloats(String type, String name, int location, int count) {
        StringBuilder inputs = new StringBuilder();
        StringBuilder values = new StringBuilder();
        for (int i = 0; i < count; i++) {
            String input = "pyroclast_in_" + name + i;
            inputs.append("layout(location = ").append(location + i).append(") in uvec4 ").append(input).append(";\n");
            values.append(i == 0 ? "" : ", ").append("uintBitsToFloat(").append(input).append(".x | ").append(input).append(".y << 8 | ")
                    .append(input).append(".z << 16 | ").append(input).append(".w << 24)");
        }
        return inputs + type + " " + name + " = " + type + "(" + values + ");";
    }

    /** The declared type with the component type that the vertex data really has. */
    private static String attributeType(VertexFormatElement element, String declared) {
        boolean normalized = element.usage() == VertexFormatElement.Usage.NORMAL || element.usage() == VertexFormatElement.Usage.COLOR;
        String prefix = switch (element.type()) {
            case FLOAT -> "";
            case UBYTE, USHORT -> normalized ? "" : "u";
            case BYTE, SHORT -> normalized ? "" : "i";
            case UINT -> "u";
            case INT -> "i";
        };
        int vector = declared.indexOf("vec");
        if (vector >= 0) return prefix + declared.substring(vector);
        return switch (prefix) {
            case "u" -> "uint";
            case "i" -> "int";
            default -> "float";
        };
    }

    private static int slots(String type) {
        return switch (type) {
            case "mat2" -> 2;
            case "mat3" -> 3;
            case "mat4" -> 4;
            default -> 1;
        };
    }

    private ShaderTranslator() {}
}
