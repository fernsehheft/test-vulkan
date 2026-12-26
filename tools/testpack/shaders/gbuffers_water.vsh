#version 330 compatibility
in vec4 mc_Entity;
out VertexData {
    vec2 texcoord;
    vec2 lmcoord;
    vec4 tint;
    vec3 normal;
} vertex;
flat out int material;
void main() {
    gl_Position = ftransform();
    vertex.texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    vertex.lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    vertex.tint = gl_Color;
    vertex.normal = normalize(gl_NormalMatrix * gl_Normal);
    material = int(mc_Entity.x + 0.5);
}
