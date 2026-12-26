#version 330 compatibility
uniform sampler2D colortex0;
const bool colortex0MipmapEnabled = true;
in vec2 texcoord;
/* RENDERTARGETS: 4 */
out vec4 bloom;
void main() {
    bloom = vec4(max(textureLod(colortex0, texcoord, 4.0).rgb - 0.7, 0.0), 1.0);
}
