#version 450
layout(location = 0) out vec4 color;
void main() {
    uvec2 p = uvec2(gl_FragCoord.xy);
    uint tile = ((p.x / 32) ^ (p.y / 32)) & 1;
    color = vec4(p.x, p.y, tile * 255, 255) / 255.0;
}
