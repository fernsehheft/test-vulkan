#version 120
uniform sampler2D colortex0;
uniform sampler2D noisetex;
varying vec2 texcoord;
void main() {
    vec3 color = texture2D(colortex0, texcoord).rgb;
    color += (texture2D(noisetex, gl_FragCoord.xy / 256.0).r - 0.5) / 255.0;
    gl_FragColor = vec4(color, 1.0);
}
