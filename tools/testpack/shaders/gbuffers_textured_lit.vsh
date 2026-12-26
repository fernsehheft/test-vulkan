#version 120
varying vec2 texcoord, lmcoord;
varying vec4 tint;
varying vec3 normal;
void main() {
    gl_Position = ftransform();
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).st;
    lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).st;
    tint = gl_Color;
    normal = normalize(gl_NormalMatrix * gl_Normal);
}
