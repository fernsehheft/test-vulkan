#version 120
#include "/lib/settings.glsl"

uniform sampler2D texture;
uniform sampler2D lightmap;

varying vec2 texcoord, lmcoord;
varying vec4 tint;
varying vec3 normal;
varying float material;

/* DRAWBUFFERS:012 */
void main() {
    vec4 color = texture2D(texture, texcoord) * vec4(tint.rgb * tint.a, 1.0);
    color.rgb *= texture2D(lightmap, lmcoord).rgb;
    gl_FragData[0] = color;
    gl_FragData[1] = vec4(lmcoord, material / 16.0, 1.0);
    gl_FragData[2] = vec4(normal * 0.5 + 0.5, 1.0);
}
