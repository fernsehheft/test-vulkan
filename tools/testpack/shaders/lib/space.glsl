vec3 project(mat4 m, vec3 p) {
    vec4 h = m * vec4(p, 1.0);
    return h.xyz / h.w;
}

vec3 distortShadow(vec3 p) {
    float factor = length(p.xy) * 0.85 + 0.15;
    return vec3(p.xy / factor, p.z * 0.2);
}
