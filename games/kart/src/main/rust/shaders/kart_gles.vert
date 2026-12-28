#version 300 es
// Stylized PBR + Clearcoat + Emissive + Skybox + Particle vertex shader (GLES 3.0).
// No Vulkan Y flip: OpenGL NDC Y already points up.
layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec3 inColor;
layout(location = 3) in vec2 inUv;
layout(location = 4) in vec4 inMat;

out vec3 vWorld;
out vec3 vNormal;
out vec3 vColor;
out vec2 vUv;
out vec4 vMat;

uniform mat4 uViewProj;

void main() {
    vWorld = inPos;
    vNormal = inNormal;
    vColor = inColor;
    vUv = inUv;
    vMat = inMat;
    gl_Position = uViewProj * vec4(inPos, 1.0);
}
