package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Glue for the vertex formats of the game.
 *
 * @param name           identifies the vertex format and the buffers
 * @param common         declares pyro_ModelView, pyro_Projection, pyro_TextureMatrix0 and pyro_ColorModulator, for lines pyro_ScreenSize too
 * @param buffers        buffers of all declarations
 * @param inputs         declares pyro_inPosition and so on
 * @param names          the attributes that the vertices have: Position, Color, UV0, UV1, UV2, Normal
 * @param position       GLSL for the position, or null if {@code inputs} defines pyro_Vertex, pyro_Color and pyro_Normal
 * @param terrain        whether the light values contain numbers of blocks
 * @param lines          whether the vertices are ends of lines that have to be widened to rectangles
 * @param quads          whether every four vertices are a quad
 * @param stride         bytes per vertex
 * @param positionOffset where the position is in a vertex
 * @param textureOffset  where the texture coordinates are in a vertex
 * @param overlay        whether the texture Sampler1 holds the colors for hurt and flashing entities
 */
public record GameGlue(String name, String common, List<Glue.Buffer> buffers, String inputs, Set<String> names, String position, boolean terrain,
        boolean lines, boolean quads, int stride, int positionOffset, int textureOffset, boolean overlay) {
    /** The vertex buffer as a storage buffer. */
    public static final String VERTICES = "pyro_vertices";

    /** Finds the corners of the quad that a vertex belongs to. STRIDE, POSITION and TEXTURE count in units of four bytes. */
    private static final String PULL = """
            layout(@pyro_vertices@, std430) readonly buffer pyro_Vertices { uint pyro_pullData[]; };
            uint pyro_pullAt(int corner) {
                return pyro_vertexBase + uint(gl_BaseVertex + (gl_VertexIndex - gl_BaseVertex) / 4 * 4 + corner) * STRIDEu;
            }
            vec3 pyro_pullPosition(int corner) {
                uint i = pyro_pullAt(corner) + POSITIONu;
                return vec3(uintBitsToFloat(pyro_pullData[i]), uintBitsToFloat(pyro_pullData[i + 1u]), uintBitsToFloat(pyro_pullData[i + 2u]));
            }
            vec2 pyro_pullTexture(int corner) {
                uint i = pyro_pullAt(corner) + TEXTUREu;
                return vec2(uintBitsToFloat(pyro_pullData[i]), uintBitsToFloat(pyro_pullData[i + 1u]));
            }
            vec2 pyro_pullMiddle() {
                return (pyro_pullTexture(0) + pyro_pullTexture(1) + pyro_pullTexture(2) + pyro_pullTexture(3)) * 0.25;
            }
            vec4 pyro_pullTangent() {
                vec3 p = pyro_pullPosition(0);
                vec2 t = pyro_pullTexture(0);
                vec3 e1 = pyro_pullPosition(1) - p;
                vec3 e2 = pyro_pullPosition(2) - p;
                vec2 d1 = pyro_pullTexture(1) - t;
                vec2 d2 = pyro_pullTexture(2) - t;
                float side = d1.x * d2.y - d2.x * d1.y < 0.0 ? -1.0 : 1.0;
                vec3 tangent = (d2.y * e1 - d1.y * e2) * side;
                vec3 bitangent = (d1.x * e2 - d2.x * e1) * side;
                float size = length(tangent);
                if (!(size > 0.0)) return vec4(1.0, 0.0, 0.0, 1.0);
                tangent /= size;
                return vec4(tangent, dot(cross(tangent, pyro_Normal), bitangent) < 0.0 ? -1.0 : 1.0);
            }
            vec3 pyro_pullToMiddle() {
                vec3 middle = (pyro_pullPosition(0) + pyro_pullPosition(1) + pyro_pullPosition(2) + pyro_pullPosition(3)) * 0.25;
                return (floor(middle - pyro_Normal * 0.01) + 0.5 - pyro_inPosition) * 64.0;
            }
            """;
    /** Widens a line to a rectangle, as the game's own shader does. */
    private static final String LINES = """
            vec4 pyro_lineVertex() {
                mat4 toScreen = pyro_Projection * mat4(mat3(255.0 / 256.0)) * pyro_ModelView;
                vec4 from = toScreen * vec4(pyro_inPosition, 1.0);
                vec4 to = toScreen * vec4(pyro_inPosition + pyro_inNormal, 1.0);
                vec2 direction = normalize((to.xy / to.w - from.xy / from.w) * pyro_ScreenSize);
                vec2 offset = vec2(-direction.y, direction.x) * pyro_inLineWidth / pyro_ScreenSize;
                if (offset.x < 0.0) offset = -offset;
                from.xy += (gl_VertexIndex % 2 == 0 ? offset : -offset) * from.w;
                return inverse(pyro_Projection * pyro_ModelView) * from;
            }
            """;
    /**
     * Declares a vertex attribute such as pyro_inPosition.
     *
     * @param name of the attribute: Position, Color, UV0, UV1, UV2 or Normal
     * @param kind what the vertex buffer supplies: "" for float, "i" for int or "u" for unsigned int. The declarations of the
     *             game's shaders are no help: rendertype_crumbling declares the integers of UV2 as float and never reads them.
     * @return null for other attributes, which packs cannot use
     */
    public static String input(int location, String name, String kind) {
        String type = switch (name) {
            case "Position", "Normal" -> "vec3";
            case "Color" -> "vec4";
            case "UV0" -> "vec2";
            case "UV1", "UV2" -> "ivec2";
            default -> null;
        };
        if (type == null) return null;
        String supplied = kind + type.substring(type.indexOf("vec"));
        String declaration = "layout(location = " + location + ") in " + supplied + " pyro_";
        if (supplied.equals(type)) return declaration + "in" + name + ";\n";
        return declaration + "raw" + name + ";\n#define pyro_in" + name + " " + type + "(pyro_raw" + name + ")\n";
    }

    public Glue create() {
        List<Glue.Buffer> resources = new ArrayList<>(buffers);
        StringBuilder vertex = new StringBuilder(inputs);
        if (position != null) {
            if (lines) vertex.append(LINES);
            String normal = !names.contains("Normal") ? "vec3(0.0, 0.0, 1.0)" : lines ? "vec3(0.0, 1.0, 0.0)" : "pyro_inNormal";
            vertex.append("#define pyro_Vertex ").append(lines ? "pyro_lineVertex()" : "vec4(" + position + ", 1.0)").append('\n');
            vertex.append("#define pyro_Color ").append(names.contains("Color") ? "(pyro_inColor * pyro_ColorModulator)" : "pyro_ColorModulator").append('\n');
            vertex.append("#define pyro_Normal ").append(normal).append('\n');
        }
        vertex.append("#define pyro_TexCoord0 ").append(names.contains("UV0") ? "vec4(pyro_inUV0, 0.0, 1.0)" : "vec4(0.0, 0.0, 0.0, 1.0)").append('\n');
        // The upper halves of the light values hold the number of the block.
        String light = names.contains("UV2") ? "vec2(pyro_inUV2 & 255)" : "vec2(240.0)";
        vertex.append("#define pyro_TexCoord1 vec4(").append(light).append(", 0.0, 1.0)\n#define pyro_TexCoord2 pyro_TexCoord1\n");

        String pulled = !quads ? "" : PULL.replace("STRIDE", String.valueOf(stride / 4))
                .replace("POSITION", String.valueOf(positionOffset / 4)).replace("TEXTURE", String.valueOf(textureOffset / 4));

        Map<String, String> attributes = new HashMap<>();
        attributes.put("mc_Entity", terrain ? "vec4(float(((pyro_inUV2.x >> 8) & 255) | ((pyro_inUV2.y >> 8) & 255) << 8) - 1.0, 0.0, 0.0, 1.0)" : "vec4(-1.0, 0.0, 0.0, 1.0)");
        attributes.put("mc_midTexCoord", quads ? "vec4(pyro_pullMiddle(), 0.0, 1.0)" : "pyro_TexCoord0");
        attributes.put("at_tangent", quads ? "pyro_pullTangent()" : "vec4(1.0, 0.0, 0.0, 1.0)");
        attributes.put("at_midBlock", terrain && quads ? "vec4(pyro_pullToMiddle(), 0.0)" : "vec4(0.0)");
        attributes.put("vaPosition", "pyro_Vertex.xyz");
        attributes.put("vaColor", "pyro_Color");
        attributes.put("vaNormal", "pyro_Normal");
        attributes.put("vaUV0", "pyro_TexCoord0.xy");
        attributes.put("vaUV2", "pyro_TexCoord1.xy");
        if (names.contains("LineWidth")) attributes.put("vaLineWidth", "pyro_inLineWidth");

        Map<String, String> uniforms = new HashMap<>();
        uniforms.put("entityId", "pyro_drawIds.x");
        uniforms.put("blockEntityId", "pyro_drawIds.y");
        uniforms.put("currentRenderedItemId", "pyro_drawIds.z");
        uniforms.put("renderStage", "pyro_drawIds.w");
        uniforms.put("modelViewMatrix", "pyro_ModelView");
        uniforms.put("modelViewMatrixInverse", "inverse(pyro_ModelView)");
        uniforms.put("projectionMatrix", "pyro_Projection");
        uniforms.put("projectionMatrixInverse", "inverse(pyro_Projection)");
        uniforms.put("normalMatrix", "transpose(inverse(mat3(pyro_ModelView)))");
        uniforms.put("textureMatrix", "pyro_TextureMatrix0");
        uniforms.put("colorModulator", "pyro_ColorModulator");
        uniforms.put("chunkOffset", "vec3(0.0)");
        uniforms.put("alphaTestRef", "pyro_alphaReference");

        Map<String, String> vertexValues = new HashMap<>();
        boolean hasOverlay = overlay && names.contains("UV1");
        if (hasOverlay) {
            resources.add(new Glue.Buffer("Sampler1", Glue.BufferKind.TEXTURE));
            vertex.append("layout(@Sampler1@) uniform sampler2D pyro_overlay;\n")
                    .append("vec4 pyro_entityColor() { vec4 c = texelFetch(pyro_overlay, pyro_inUV1, 0); return vec4(c.rgb, 1.0 - c.a); }\n");
            vertexValues.put("entityColor", "pyro_entityColor()");
        } else {
            uniforms.put("entityColor", "vec4(0.0)");
        }
        return new Glue(name + (lines ? "-lines" : "") + (quads ? "-quads" : "") + (hasOverlay ? "-overlay" : ""), common, vertex.toString(), resources, pulled,
                List.of(new Glue.Buffer(VERTICES, Glue.BufferKind.STORAGE)), attributes, uniforms, vertexValues);
    }
}
