#version 330 compatibility
uniform sampler2D colortex0;
uniform sampler2D colortex3;
uniform sampler2D colortex4;
uniform float underwater;
in vec2 texcoord;
/* RENDERTARGETS: 0,3 */
layout(location = 0) out vec4 color;
layout(location = 1) out vec3 history;
void main() {
    color = texture(colortex0, texcoord) + texture(colortex4, texcoord) * 0.3;
    color.rgb = mix(color.rgb, color.rgb * vec3(0.4, 0.7, 1.0), underwater);
    history = mix(color.rgb, texture(colortex3, texcoord).rgb, 0.5);
}
