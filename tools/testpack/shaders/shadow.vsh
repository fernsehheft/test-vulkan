#version 120
#include "/lib/settings.glsl"
#include "lib/space.glsl"
varying vec2 texcoord;
varying vec4 tint;
void main() {
    gl_Position = ftransform();
    gl_Position.xyz = distortShadow(gl_Position.xyz);
    texcoord = gl_MultiTexCoord0.st;
    tint = gl_Color;
}
