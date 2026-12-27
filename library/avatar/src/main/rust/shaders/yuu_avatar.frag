#version 450
// Stylized toon-rim Yuu avatar fragment shader (Vulkan):
// smooth two-band cel lighting + warm-cool hemisphere bounce + Fresnel rim
// highlight + subtle top sheen so characters pop cleanly on every background.
layout(location = 0) in vec3 vNormal;
layout(location = 1) in vec2 vUv;
layout(location = 2) in vec3 vWorld;

layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 0) uniform Ubo {
    mat4 viewProj;
    vec3 sunDir;
    vec3 camPos;
    mat4 bones[32];
} ubo;

layout(set = 0, binding = 1) uniform sampler2D albedo;

const vec3 SKY = vec3(0.45, 0.68, 0.94);

void main() {
    vec3 albedoCol = texture(albedo, vUv).rgb;
    vec3 n = normalize(vNormal);
    vec3 v = normalize(ubo.camPos - vWorld);
    vec3 keyDir = normalize(-ubo.sunDir + vec3(0.25, 0.15, 0.55));

    // Smooth cel-wrapped diffuse so shadows stay soft and sculptural.
    float halfLambert = dot(n, keyDir) * 0.5 + 0.5;
    float toon = mix(0.58, 1.0, smoothstep(0.32, 0.68, halfLambert));

    // Warm top / soft lavender-cool underside hemisphere ambient.
    vec3 hemi = mix(vec3(0.76, 0.78, 0.90), vec3(1.04, 1.01, 0.97), clamp(n.y * 0.5 + 0.5, 0.0, 1.0));

    // Subtle specular sheen + crisp Fresnel rim highlight.
    vec3 h = normalize(keyDir + v);
    float spec = pow(max(dot(n, h), 0.0), 28.0) * 0.14;
    float rim = pow(1.0 - max(dot(n, v), 0.0), 3.0) * 0.34;
    vec3 rimCol = mix(vec3(0.72, 0.86, 1.0), vec3(1.0, 0.95, 0.88), clamp(n.y * 0.5 + 0.5, 0.0, 1.0));

    vec3 col = albedoCol * toon * hemi + rimCol * rim + vec3(spec);
    float dist = length(vWorld - ubo.camPos);
    float fog = 1.0 - exp(-dist * 0.015);
    outColor = vec4(mix(col, SKY, clamp(fog, 0.0, 0.35)), 1.0);
}
