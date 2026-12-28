#version 300 es
// ELONEXT 3D: one mesh of the official model. Units and axes are the model's (y up).
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
uniform mat4 uModel, uViewProj;
uniform mat3 uNormal;
out vec3 vNormal, vPos;
void main() {
    vec4 p = uModel * vec4(aPos, 1.0);
    vPos = p.xyz;
    vNormal = uNormal * aNormal;
    gl_Position = uViewProj * p;
}
