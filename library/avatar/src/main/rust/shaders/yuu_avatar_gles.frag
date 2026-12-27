#version 300 es
// Stylized toon-rim Yuu avatar fragment shader (GLES 3.0 twin of yuu_avatar.frag):
// smooth two-band cel lighting + warm-cool hemisphere bounce + Fresnel rim
// highlight + subtle top sheen.
precision mediump float;
precision mediump sampler2D;

in vec3 vNormal;
in vec2 vUv;
in vec3 vWorld;

out vec4 outColor;

uniform vec3 uSunDir;
uniform vec3 uCamPos;
uniform sampler2D uAlbedo;

const vec3 SKY = vec3(0.45, 0.68, 0.94);

void main() {
    vec3 albedoCol = texture(uAlbedo, vUv).rgb;
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uCamPos - vWorld);
    vec3 keyDir = normalize(-uSunDir + vec3(0.25, 0.15, 0.55));

    float halfLambert = dot(n, keyDir) * 0.5 + 0.5;
    float toon = mix(0.58, 1.0, smoothstep(0.32, 0.68, halfLambert));
    vec3 hemi = mix(vec3(0.76, 0.78, 0.90), vec3(1.04, 1.01, 0.97), clamp(n.y * 0.5 + 0.5, 0.0, 1.0));

    vec3 h = normalize(keyDir + v);
    float spec = pow(max(dot(n, h), 0.0), 28.0) * 0.14;
    float rim = pow(1.0 - max(dot(n, v), 0.0), 3.0) * 0.34;
    vec3 rimCol = mix(vec3(0.72, 0.86, 1.0), vec3(1.0, 0.95, 0.88), clamp(n.y * 0.5 + 0.5, 0.0, 1.0));

    vec3 col = albedoCol * toon * hemi + rimCol * rim + vec3(spec);
    float dist = length(vWorld - uCamPos);
    float fog = 1.0 - exp(-dist * 0.015);
    outColor = vec4(mix(col, SKY, clamp(fog, 0.0, 0.35)), 1.0);
}
