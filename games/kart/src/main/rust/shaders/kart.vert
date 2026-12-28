#version 450
// Stylized PBR + Clearcoat + Emissive + Skybox + Particle vertex shader (Vulkan).
layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec3 inColor;
layout(location = 3) in vec2 inUv;
layout(location = 4) in vec4 inMat;

layout(location = 0) out vec3 vWorld;
layout(location = 1) out vec3 vNormal;
layout(location = 2) out vec3 vColor;
layout(location = 3) out vec2 vUv;
layout(location = 4) out vec4 vMat;

layout(set = 0, binding = 0) uniform Ubo {
    mat4 viewProj;
    vec4 sunDirTime;
    vec4 camPosUnderwater;
    vec4 skyColorFog;
} ubo;

void main() {
    vWorld = inPos;
    vNormal = inNormal;
    vColor = inColor;
    vUv = inUv;
    vMat = inMat;
    vec4 clip = ubo.viewProj * vec4(inPos, 1.0);
    // Vulkan Y flip: NDC Y points down; CULL_NONE in pipeline preserves winding.
    clip.y = -clip.y;
    gl_Position = clip;
}
