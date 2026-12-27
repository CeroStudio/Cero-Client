#version 450

layout(push_constant) uniform Draw {
    mat4 place;
    vec4 turn[3];
    vec4 color;
} draw;

// What hides the rest is there or not: a pixel in between would hide it with nothing to show.
layout(constant_id = 0) const bool hides = true;
layout(set = 0, binding = 0) uniform sampler2D picture;
layout(location = 0) in vec3 normal;
layout(location = 1) centroid in vec2 uv;
layout(location = 2) in float shade;
layout(location = 0) out vec4 result;

void main() {
    // The colors are already multiplied by their opacity.
    vec4 color = texture(picture, uv) * draw.color;
    if (color.a < (hides ? 0.5 : 0.004)) discard;
    if (hides) color /= color.a;
    vec3 light = vec3(draw.turn[0].w, draw.turn[1].w, draw.turn[2].w);
    float facing = dot(normalize(gl_FrontFacing ? normal : -normal), light);
    result = vec4(color.rgb * shade * (1.0 - length(light) + max(facing, 0.0)), color.a);
}
