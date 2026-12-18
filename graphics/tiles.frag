#version 450
layout(location = 0) out vec4 color;
layout(push_constant) uniform Frame { uint index; } frame;
void main() {
    uvec2 p = uvec2(gl_FragCoord.xy);
    if (frame.index >= 3) {
        vec2 uv = gl_FragCoord.xy / vec2(1280.0,800.0);
        float t = float(frame.index-3) * 6.2831853 / 720.0;
        vec3 glow = mix(vec3(.025,.05,.12),vec3(.09,.07,.24),uv.x);
        for (int i=0; i<5; ++i) {
            float k = float(i);
            float y = .48 + .19*sin(uv.x*6.28 + t*2. + .4*k)
                        + .105*cos(uv.x*9.42 - t*3. + .25*k);
            float d = abs(uv.y - y);
            vec3 ink = mix(vec3(.04,.90,.83),vec3(.64,.29,1.),k*.25);
            glow += ink*(.14*exp(-16.*d) + .72*exp(-270.*d));
        }
        color = vec4(glow,1.0);
        return;
    }
    uint tile = ((p.x / 32) ^ (p.y / 32)) & 1;
    color = vec4((p.x & 255) ^ (frame.index * 85), p.y & 255, tile * 255, 255) / 255.0;
}
