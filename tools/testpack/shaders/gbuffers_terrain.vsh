#version 120
#include "/lib/settings.glsl"

attribute vec4 mc_Entity;
attribute vec4 mc_midTexCoord;
attribute vec4 at_tangent;

uniform mat4 gbufferModelView, gbufferModelViewInverse;
uniform vec3 cameraPosition;
uniform float frameTimeCounter;

varying vec2 texcoord, lmcoord;
varying vec4 tint;
varying vec3 normal;
varying float material;

void main() {
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).st;
    lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).st;
    tint = gl_Color;
    normal = normalize(gl_NormalMatrix * gl_Normal);
    material = max(mc_Entity.x - 10000.0, 0.0);
    vec4 position = gbufferModelViewInverse * (gl_ModelViewMatrix * gl_Vertex);
#ifdef WAVING
    bool top = gl_MultiTexCoord0.t < mc_midTexCoord.t;
    if (mc_Entity.x == 10002.0 || mc_Entity.x == 10001.0 && top) {
        vec3 world = position.xyz + cameraPosition;
        position.xz += sin(frameTimeCounter * 2.0 + world.x * 0.7 + world.z) * 0.05;
    }
#endif
    gl_Position = gl_ProjectionMatrix * (gbufferModelView * position);
}
