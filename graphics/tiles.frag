#version 450
layout(location = 0) out vec4 color;
layout(push_constant) uniform Frame { uint index; } frame;
void main() {
    uvec2 p = uvec2(gl_FragCoord.xy);
    uint tile = ((p.x / 32) ^ (p.y / 32)) & 1;
    color = vec4((p.x & 255) ^ (frame.index * 85), p.y & 255, tile * 255, 255) / 255.0;
}
