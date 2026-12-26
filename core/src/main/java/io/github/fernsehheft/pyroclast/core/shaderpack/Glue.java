package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.List;
import java.util.Map;

/**
 * Connects a pack's program to what is drawn with it: GLSL code that supplies the values OpenGL shaders get from fixed
 * names such as {@code gl_Vertex}. It has to define pyro_Vertex, pyro_Color, pyro_Normal, pyro_TexCoord0 to 2 for the
 * vertex stage and the matrices pyro_ModelView, pyro_Projection and pyro_TextureMatrix0 for all stages.
 *
 * @param name             identifies the glue in caches
 * @param common           declarations for all stages; {@code @name@} stands for the binding of a resource
 * @param vertex           declarations for the vertex stage
 * @param resources        buffers that the code refers to
 * @param pulled           declarations that give the vertex stage access to the whole primitive
 * @param pulledResources  buffers of {@code pulled}
 * @param attributes       expressions for vertex attributes; those that contain "pyro_pull" need {@code pulled}
 * @param uniforms         expressions for uniforms that depend on the draw call
 * @param vertexValues     expressions for uniforms that really differ from vertex to vertex
 */
public record Glue(String name, String common, String vertex, List<Buffer> resources, String pulled, List<Buffer> pulledResources,
        Map<String, String> attributes, Map<String, String> uniforms, Map<String, String> vertexValues) {
    public enum BufferKind { UNIFORM, STORAGE, TEXEL, TEXTURE }

    public record Buffer(String name, BufferKind kind) {}

    /** A rectangle over the whole target, as OptiFine draws it: positions and texture coordinates from 0 to 1. */
    public static final Glue FULLSCREEN = new Glue("fullscreen", """
            #define pyro_ModelView mat4(1.0)
            #define pyro_Projection mat4(2.0,0.0,0.0,0.0, 0.0,2.0,0.0,0.0, 0.0,0.0,-1.0,0.0, -1.0,-1.0,0.0,1.0)
            #define pyro_TextureMatrix0 mat4(1.0)
            """, """
            #define pyro_Corner vec2(gl_VertexIndex & 1, gl_VertexIndex >> 1)
            #define pyro_Vertex vec4(pyro_Corner, 0.0, 1.0)
            #define pyro_Color vec4(1.0)
            #define pyro_Normal vec3(0.0, 0.0, 1.0)
            #define pyro_TexCoord0 vec4(pyro_Corner, 0.0, 1.0)
            #define pyro_TexCoord1 vec4(0.0, 0.0, 0.0, 1.0)
            #define pyro_TexCoord2 vec4(0.0, 0.0, 0.0, 1.0)
            """, List.of(), "", List.of(), Map.of(), Map.of(), Map.of());
}
