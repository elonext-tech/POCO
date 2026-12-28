#version 300 es
// Metal/roughness shading under a fixed studio: sky, floor, a wide soft box above, a cool side light and a warm rim.
// The model brings no lights; nothing here depends on textures or on the network.
precision highp float;
in vec3 vNormal, vPos;
uniform vec4 uBase;       // linear colour, alpha
uniform vec4 uGlow;       // emissive colour and its strength
uniform vec4 uSurface;    // metallic, roughness, clear coat, coat roughness
uniform vec3 uEye;        // direction from the model to the camera (orthographic)
out vec4 color;

float box(vec3 d, vec3 to, float inner, float outer, float rough) {
    float w = 0.02 + rough * 0.7, a = dot(d, to);
    return smoothstep(outer - w, inner + w * 0.35, a);
}
// What a mirror pointing at d would see; rough surfaces see it blurred and dimmer. Same lights as the studio file.
vec3 studio(vec3 d, float rough) {
    float up = d.y * 0.5 + 0.5, fade = 1.0 / (1.0 + 3.0 * rough * rough);
    vec3 c = mix(vec3(0.030, 0.031, 0.036), vec3(0.17, 0.20, 0.26), smoothstep(0.15, 1.0, up));
    c += vec3(0.86, 0.93, 1.05) * 3.4 * fade * box(d, normalize(vec3(-0.35, 1.0, 0.55)), 0.96, 0.84, rough);
    c += vec3(0.95, 0.97, 1.00) * 3.0 * fade * box(d, normalize(vec3(-0.70, 0.75, -0.35)), 0.95, 0.80, rough);
    c += vec3(0.85, 0.90, 1.05) * 0.9 * fade * box(d, normalize(vec3(-1.0, 0.10, 0.45)), 0.97, 0.80, rough);
    c += vec3(1.0, 0.33, 0.08) * 0.55 * fade * box(d, normalize(vec3(1.0, -0.15, -0.85)), 0.985, 0.88, rough);
    return c;
}
vec3 fresnel(vec3 f0, float nv, float rough) { return f0 + (max(vec3(1.0 - rough), f0) - f0) * pow(1.0 - nv, 5.0); }

void main() {
    vec3 n = normalize(vNormal), v = uEye;
    if (dot(n, v) < 0.0) n = -n;                    // the materials are double sided
    float nv = clamp(dot(n, v), 0.0, 1.0), metal = uSurface.x, rough = max(uSurface.y, 0.06);
    vec3 f0 = mix(vec3(0.04), uBase.rgb, metal), r = reflect(-v, n);
    vec3 f = fresnel(f0, nv, rough);
    vec3 key = normalize(vec3(-0.45, 0.80, 0.55));
    vec3 diffuse = uBase.rgb * (1.0 - metal) * (0.10 + 0.05 * n.y + 0.75 * max(dot(n, key), 0.0));
    vec3 c = diffuse * (1.0 - f) + studio(r, rough) * f;
    float coat = uSurface.z;
    if (coat > 0.0) { float fc = coat * (0.04 + 0.96 * pow(1.0 - nv, 5.0)); c = c * (1.0 - fc) + studio(r, uSurface.w) * fc; }
    c = c * (2.51 * c + 0.03) / (c * (2.43 * c + 0.59) + 0.14);      // filmic curve
    // Lit parts keep the brand hue: above 1 the strength turns into a hotter core instead of clipping to yellow.
    if (uGlow.a > 0.0) c = c * 0.15 + mix(uGlow.rgb, vec3(1.0), max(uGlow.a - 1.0, 0.0) / (uGlow.a + 1.0)) * min(uGlow.a, 1.0);
    color = vec4(pow(clamp(c, 0.0, 1.0), vec3(1.0 / 2.2)), 1.0);
}
