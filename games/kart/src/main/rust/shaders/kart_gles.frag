#version 300 es
// Stylized PBR + Clearcoat + Rim + Emissive + Atmospheric Fog + Shadows + Particles (GLES 3.0).
precision highp float;
precision mediump sampler2D;

in vec3 vWorld;
in vec3 vNormal;
in vec3 vColor;
in vec2 vUv;
in vec4 vMat;

out vec4 outColor;

uniform vec3 uSunDir;
uniform vec3 uCamPos;
uniform vec3 uSkyColor;
uniform float uTime;
uniform float uUnderwater;
uniform float uFogDensity;
uniform sampler2D uAtlas;

vec4 sampleAtlas(vec2 uv, float texFlag, float time) {
    if (texFlag > 1.5 && texFlag < 2.5) {
        vec2 grid = vec2(4.0, 2.0);
        vec2 cell = floor(uv * grid);
        vec2 local = fract(uv * grid);
        local.y = fract(local.y - time * 1.85);
        local = 0.03 + local * 0.94;
        return texture(uAtlas, (cell + local) / grid);
    }
    if (texFlag > 2.5) {
        vec2 grid = vec2(4.0, 2.0);
        vec2 cell = floor(uv * grid);
        vec2 local = fract(uv * grid);
        local.x = fract(local.x + sin(time * 1.4 + local.y * 6.283) * 0.04);
        local.y = fract(local.y + time * 0.18);
        local = 0.03 + local * 0.94;
        return texture(uAtlas, (cell + local) / grid);
    }
    return texture(uAtlas, uv);
}

void main() {
    float texFlag = vMat.w;
    float underwater = clamp(uUnderwater, 0.0, 1.0);

    // Mode -3: Emissive GPU particle billboard.
    if (texFlag < -2.5) {
        float sprA = texture(uAtlas, vUv).a;
        float alpha = sprA * clamp(vMat.x, 0.0, 1.0);
        if (alpha < 0.01) discard;
        vec3 glow = vColor * (1.0 + vMat.z * 0.75);
        outColor = vec4(glow, alpha);
        return;
    }

    // Mode -2: Grounded soft radial contact shadow decal.
    if (texFlag < -1.5) {
        float sprA = texture(uAtlas, vUv).a;
        float alpha = sprA * clamp(vMat.x, 0.0, 0.85);
        if (alpha < 0.01) discard;
        outColor = vec4(vColor, alpha);
        return;
    }

    // Mode -1: Per-biome unlit Skybox Dome (bypasses distance fog).
    if (texFlag < -0.5) {
        outColor = vec4(vColor, 1.0);
        return;
    }

    // Default: Stylized PBR + Clearcoat + Hemisphere + Fresnel Rim + Emissive + Fog.
    vec3 N = normalize(length(vNormal) > 0.001 ? vNormal : vec3(0.0, 1.0, 0.0));
    vec3 V = normalize(uCamPos - vWorld);
    vec3 L = normalize(-uSunDir);
    vec3 H = normalize(L + V);

    vec3 albedo = vColor;
    if (texFlag > 0.5) {
        vec3 texRgb = sampleAtlas(vUv, texFlag, uTime).rgb;
        albedo *= mix(vec3(1.0), texRgb * 1.18, 0.82);
    }

    float wrap = clamp((dot(N, L) + 0.28) / 1.28, 0.0, 1.0);
    vec3 skyAmb = mix(vec3(0.92, 0.90, 0.84), uSkyColor, 0.45);
    vec3 groundAmb = vec3(0.22, 0.25, 0.34);
    vec3 hemi = mix(groundAmb, skyAmb, N.y * 0.5 + 0.5);

    float rough = clamp(vMat.x, 0.08, 1.0);
    float coat = clamp(vMat.y, 0.0, 1.0);
    float ndoth = max(dot(N, H), 0.0);
    float ndotv = max(dot(N, V), 0.001);

    float shininess = mix(84.0, 8.0, rough * rough);
    float baseSpec = pow(ndoth, shininess) * mix(0.42, 0.05, rough);
    float clearcoatSpec = pow(ndoth, 112.0) * coat * 0.85;
    float rim = pow(1.0 - ndotv, 3.0) * (0.16 + 0.32 * coat);
    vec3 rimCol = mix(uSkyColor, vec3(1.0), 0.52) * rim;

    vec3 lit = albedo * (hemi * 0.50 + vec3(1.0, 0.96, 0.88) * wrap * 0.74)
        + vec3(1.0, 0.98, 0.94) * (baseSpec + clearcoatSpec)
        + rimCol;

    if (underwater > 0.01) {
        float c1 = sin(vWorld.x * 0.52 + uTime * 2.3) * cos(vWorld.z * 0.52 - uTime * 1.8);
        float caustic = (0.5 + 0.5 * c1) * 0.16 * underwater;
        lit = mix(lit, lit * vec3(0.55, 0.88, 1.08) + vec3(0.06, 0.28, 0.40) * caustic, underwater * 0.72);
    }

    lit += vColor * vMat.z * 1.25;

    float dist = length(vWorld - uCamPos);
    vec3 fogCol = mix(uSkyColor, vec3(0.06, 0.36, 0.58), underwater * 0.78);
    float fogK = uFogDensity * (1.0 + underwater * 1.85);
    float fog = clamp(1.0 - exp(-dist * fogK), 0.0, 1.0);
    outColor = vec4(mix(lit, fogCol, fog), 1.0);
}
