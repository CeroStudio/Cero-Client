#version 450
// After a change: glslc -O scene.vert -o scene.vert.spv (same thing for scene.frag).

layout(push_constant) uniform Draw {
    mat4 place;    // from the object to the picture
    vec4 turn[3];  // x, y, z: matrix of the normals. w: direction of the light, as long as it is strong
    vec4 color;
} draw;

layout(location = 0) in vec3 position;
layout(location = 1) in vec3 normal;
layout(location = 2) in vec2 uv;
layout(location = 3) in float shade;  // corners between blocks are darker
layout(location = 0) out vec3 out_normal;
layout(location = 1) centroid out vec2 out_uv;
layout(location = 2) out float out_shade;

void main() {
    gl_Position = draw.place * vec4(position, 1.0);
    out_normal = mat3(draw.turn[0].xyz, draw.turn[1].xyz, draw.turn[2].xyz) * normal;
    out_uv = uv;
    out_shade = shade;
}
