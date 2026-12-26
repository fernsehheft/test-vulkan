package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.vulkan.VK10.VK_FORMAT_R8G8B8A8_UINT;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import io.github.fernsehheft.pyroclast.core.shaderpack.GameGlue;
import io.github.fernsehheft.pyroclast.core.shaderpack.Glue;
import io.github.fernsehheft.pyroclast.core.shaderpack.GpuProgram;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Describes the vertices and uniform buffers of the game's pipelines to the programs of shader packs. */
final class PackGlue {
    private static final String TRANSFORMS = """
            layout(@DynamicTransforms@, std140) uniform pyro_DynamicTransforms {
                mat4 pyro_ModelView;
                vec4 pyro_ColorModulator;
                vec3 pyro_ModelOffset;
                mat4 pyro_TextureMatrix0;
            };
            """;
    private static final String SECTION = """
            layout(@ChunkSection@, std140) uniform pyro_ChunkSection {
                mat4 pyro_ModelView;
                float pyro_ChunkVisibility;
                ivec2 pyro_TextureSize;
                ivec3 pyro_ChunkPosition;
            };
            #define pyro_ColorModulator vec4(1.0)
            #define pyro_TextureMatrix0 mat4(1.0)
            """;
    private static final String PROJECTION = """
            layout(@Projection@, std140) uniform pyro_ProjectionBlock { mat4 pyro_Projection; };
            """;
    private static final String GLOBALS = """
            layout(@Globals@, std140) uniform pyro_Globals {
                ivec3 pyro_CameraBlockPos;
                vec3 pyro_CameraOffset;
                vec2 pyro_ScreenSize;
            };
            """;
    /** The game keeps only the cell and the direction of each cloud face. */
    private static final String CLOUDS = """
            layout(@CloudInfo@, std140) uniform pyro_CloudInfo { vec4 pyro_CloudColor; vec3 pyro_CloudOffset; vec3 pyro_CellSize; };
            layout(@CloudFaces@) uniform isamplerBuffer pyro_CloudFaces;
            const vec3 pyro_cloudCorners[24] = vec3[](
                vec3(1, 0, 0), vec3(1, 0, 1), vec3(0, 0, 1), vec3(0, 0, 0), vec3(0, 1, 0), vec3(0, 1, 1), vec3(1, 1, 1), vec3(1, 1, 0),
                vec3(0, 0, 0), vec3(0, 1, 0), vec3(1, 1, 0), vec3(1, 0, 0), vec3(1, 0, 1), vec3(1, 1, 1), vec3(0, 1, 1), vec3(0, 0, 1),
                vec3(0, 0, 1), vec3(0, 1, 1), vec3(0, 1, 0), vec3(0, 0, 0), vec3(1, 0, 0), vec3(1, 1, 0), vec3(1, 1, 1), vec3(1, 0, 1));
            const vec3 pyro_cloudNormals[6] = vec3[](vec3(0, -1, 0), vec3(0, 1, 0), vec3(0, 0, -1), vec3(0, 0, 1), vec3(-1, 0, 0), vec3(1, 0, 0));
            const float pyro_cloudShades[6] = float[](0.7, 1.0, 0.8, 0.8, 0.9, 0.9);
            ivec3 pyro_cloudFace() {
                int i = gl_VertexIndex / 4 * 3;
                return ivec3(texelFetch(pyro_CloudFaces, i).r, texelFetch(pyro_CloudFaces, i + 1).r, texelFetch(pyro_CloudFaces, i + 2).r);
            }
            vec4 pyro_cloudVertex() {
                ivec3 face = pyro_cloudFace();
                vec2 cell = vec2(face.x << 1 | (face.z & 128) >> 7, face.y << 1 | (face.z & 64) >> 6);
                int corner = gl_VertexIndex % 4;
                vec3 position = pyro_cloudCorners[(face.z & 7) * 4 + ((face.z & 16) != 0 ? 3 - corner : corner)];
                return vec4((position + vec3(cell.x, 0.0, cell.y)) * pyro_CellSize + pyro_CloudOffset, 1.0);
            }
            vec4 pyro_cloudColor() {
                int flags = pyro_cloudFace().z;
                return pyro_CloudColor * vec4(vec3((flags & 32) != 0 ? 1.0 : pyro_cloudShades[flags & 7]), 1.0);
            }
            #define pyro_Vertex pyro_cloudVertex()
            #define pyro_Color pyro_cloudColor()
            #define pyro_Normal pyro_cloudNormals[pyro_cloudFace().z & 7]
            """;

    record Result(Glue glue, GpuProgram.VertexInput input, boolean pulls) {}

    private PackGlue() {}

    private static boolean has(RenderPipeline info, String uniform) {
        return info.getUniforms().stream().anyMatch(u -> u.name().equals(uniform));
    }

    /**
     * @param batched    whether positions of sections come from the array that {@link TerrainRenderer} fills
     * @param widenLines false if the program draws lines in its own way
     */
    static Result create(RenderPipeline info, boolean batched, boolean widenLines) {
        VertexFormat format = info.getVertexFormat();
        List<Glue.Buffer> buffers = new ArrayList<>();
        StringBuilder common = new StringBuilder();
        StringBuilder vertex = new StringBuilder();
        List<Integer> attributes = new ArrayList<>();
        boolean terrain = has(info, "ChunkSection");
        boolean clouds = has(info, "CloudInfo");
        List<String> names = format.getElementAttributeNames();
        boolean lines = widenLines && names.contains("LineWidth") && names.contains("Normal");

        common.append(terrain ? SECTION : TRANSFORMS).append(PROJECTION);
        buffers.add(new Glue.Buffer(terrain ? "ChunkSection" : "DynamicTransforms", Glue.BufferKind.UNIFORM));
        buffers.add(new Glue.Buffer("Projection", Glue.BufferKind.UNIFORM));
        if (terrain || lines) {
            common.append(GLOBALS);
            buffers.add(new Glue.Buffer("Globals", Glue.BufferKind.UNIFORM));
        }
        for (int i = 0; i < names.size(); i++) attribute(format, i, vertex, attributes);

        String position = null;
        if (clouds) {
            buffers.add(new Glue.Buffer("CloudInfo", Glue.BufferKind.UNIFORM));
            buffers.add(new Glue.Buffer("CloudFaces", Glue.BufferKind.TEXEL));
            vertex.append(CLOUDS);
        } else {
            if (batched) {
                buffers.add(new Glue.Buffer(ShaderTranslator.SECTIONS, Glue.BufferKind.STORAGE));
                vertex.append("layout(@").append(ShaderTranslator.SECTIONS).append("@, std430) readonly buffer pyro_Sections { ivec4 pyro_sections[]; };\n");
            }
            String section = batched ? "pyro_sections[gl_InstanceIndex].xyz" : "pyro_ChunkPosition";
            position = terrain ? "pyro_inPosition + vec3(" + section + " - pyro_CameraBlockPos) + pyro_CameraOffset" : "pyro_inPosition";
        }
        int stride = format.getVertexSize();
        boolean pulls = info.getVertexFormatMode() == VertexFormat.Mode.QUADS && names.contains("Position") && names.contains("UV0") && stride % 4 == 0;
        String name = format.getElementsMask() + "-" + stride + (batched ? "-sections" : terrain ? "-section" : clouds ? "-clouds" : "");
        Glue glue = new GameGlue(name, common.toString(), buffers, vertex.toString(), new HashSet<>(names), position, terrain, lines, pulls, stride,
                format.getOffset(VertexFormatElement.POSITION), format.getOffset(VertexFormatElement.UV0), info.getSamplers().contains("Sampler1")).create();
        return new Result(glue, new GpuProgram.VertexInput(stride, attributes), pulls);
    }

    /** Declares pyro_inPosition and so on. The locations are the same as in {@link VulkanPipeline}. */
    private static void attribute(VertexFormat format, int i, StringBuilder glsl, List<Integer> attributes) {
        VertexFormatElement element = format.getElements().get(i);
        String name = "pyro_in" + format.getElementAttributeNames().get(i);
        int offset = format.getOffset(element);
        int count = element.count();
        int bytes = VulkanConst.byteLocation(format, i);
        if (bytes >= 0) {
            StringBuilder joined = new StringBuilder();
            for (int c = 0; c < count; c++) {
                String part = name + c;
                attributes.addAll(List.of(bytes + c, VK_FORMAT_R8G8B8A8_UINT, offset + 4 * c));
                glsl.append("layout(location = ").append(bytes + c).append(") in uvec4 ").append(part).append(";\n");
                joined.append(c == 0 ? "" : ", ").append("uintBitsToFloat(").append(part).append(".x | ").append(part).append(".y << 8 | ")
                        .append(part).append(".z << 16 | ").append(part).append(".w << 24)");
            }
            glsl.append("#define ").append(name).append(' ').append(count == 1 ? "float" : "vec" + count).append('(').append(joined).append(")\n");
            return;
        }
        boolean roomForFour = offset + 4 * element.type().size() <= format.getVertexSize();
        attributes.addAll(List.of(i, VulkanConst.vertexFormat(element, roomForFour), offset));
        boolean normalized = element.usage() == VertexFormatElement.Usage.NORMAL || element.usage() == VertexFormatElement.Usage.COLOR;
        String prefix = switch (element.type()) {
            case FLOAT -> "";
            case UBYTE, USHORT -> normalized ? "" : "u";
            case BYTE, SHORT -> normalized ? "" : "i";
            case UINT -> "u";
            case INT -> "i";
        };
        String type = count > 1 ? prefix + "vec" + count : prefix.equals("u") ? "uint" : prefix.equals("i") ? "int" : "float";
        glsl.append("layout(location = ").append(i).append(") in ").append(type).append(' ').append(name).append(";\n");
    }
}
