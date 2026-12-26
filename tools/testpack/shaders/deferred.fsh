#version 120
#extension GL_EXT_gpu_shader4 : enable
#include "/lib/settings.glsl"
#include "/lib/space.glsl"

uniform sampler2D colortex0, colortex1, colortex2;
uniform sampler2D depthtex0;
#ifdef SHADOWS
uniform sampler2DShadow shadowtex1;
#endif
uniform mat4 gbufferProjectionInverse, gbufferModelViewInverse;
uniform mat4 shadowProjection, shadowModelView;
uniform vec3 shadowLightPosition;
uniform vec3 skyTint;
uniform float dayLight;
varying vec2 texcoord;

/* DRAWBUFFERS:0 */
void main() {
    vec4 color = texture2D(colortex0, texcoord);
    float depth = texture2D(depthtex0, texcoord).r;
    if (depth < 1.0 && depth > 0.56) {
        vec3 view = project(gbufferProjectionInverse, vec3(texcoord, depth) * 2.0 - 1.0);
        vec3 normal = texture2D(colortex2, texcoord).xyz * 2.0 - 1.0;
        float lit = clamp(dot(normal, normalize(shadowLightPosition)) * 4.0, 0.0, 1.0);
#ifdef SHADOWS
        vec3 player = (gbufferModelViewInverse * vec4(view + normal * 0.1, 1.0)).xyz;
        vec3 shadow = distortShadow(project(shadowProjection, (shadowModelView * vec4(player, 1.0)).xyz)) * 0.5 + 0.5;
        shadow.z -= 0.0005;
        if (all(lessThan(abs(shadow.xy - 0.5), vec2(0.5)))) lit *= shadow2D(shadowtex1, shadow).r;
#endif
        color.rgb *= mix(1.0 - SHADOW_STRENGTH * dayLight * texture2D(colortex1, texcoord).g, 1.0, lit);
    }
    gl_FragData[0] = color;
}
