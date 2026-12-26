#version 120
uniform sampler2D texture;
uniform sampler2D lightmap;
uniform vec4 entityColor;
uniform int entityId;
varying vec2 texcoord, lmcoord;
varying vec4 tint;
varying vec3 normal;
/* DRAWBUFFERS:012 */
void main() {
    vec4 color = texture2D(texture, texcoord) * tint;
    color.rgb = mix(color.rgb, entityColor.rgb, entityColor.a);
    color.rgb *= texture2D(lightmap, lmcoord).rgb;
    gl_FragData[0] = color;
    gl_FragData[1] = vec4(lmcoord, 0.0, 1.0);
    gl_FragData[2] = vec4(normal * 0.5 + 0.5, 1.0);
}
