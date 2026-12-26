#version 330 compatibility
uniform sampler2D gtexture;
uniform sampler2D lightmap;
uniform sampler2D depthtex1;
uniform float viewWidth, viewHeight, near, far;
in VertexData {
    vec2 texcoord;
    vec2 lmcoord;
    vec4 tint;
    vec3 normal;
} vertex;
flat in int material;
/* RENDERTARGETS: 0,1,2 */
layout(location = 0) out vec4 color;
layout(location = 1) out vec4 light;
layout(location = 2) out vec4 normalOut;

float linearDepth(float depth) {
    return 2.0 * near * far / (far + near - (depth * 2.0 - 1.0) * (far - near));
}

void main() {
    color = texture(gtexture, vertex.texcoord) * vertex.tint;
    color.rgb *= texture(lightmap, vertex.lmcoord).rgb;
    if (material == 10003) {
        float behind = linearDepth(texture(depthtex1, gl_FragCoord.xy / vec2(viewWidth, viewHeight)).r) - linearDepth(gl_FragCoord.z);
        color.a = clamp(0.4 + behind * 0.05, 0.4, 0.95);
    }
    light = vec4(vertex.lmcoord, material == 10003 ? 0.2 : 0.0, 1.0);
    normalOut = vec4(vertex.normal * 0.5 + 0.5, 1.0);
}
