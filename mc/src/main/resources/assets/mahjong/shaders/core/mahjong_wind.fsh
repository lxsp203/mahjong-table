#version 150

// 方位字 + 绿火 —— 片元着色器
//
// 关键：火【烧在字本身这个面上】，不是另画一块火焰平面。
// 做法是把字形贴图的 alpha 当作"燃料"：
//   ink  = 笔画（1 = 字上，0 = 空）
//   burn = 笔画 × 向上流动的湍流噪声
// 结果是火只出现在笔画上、并且顺着笔画往上窜，字和火共用同一个四边形。

uniform sampler2D Sampler0;
uniform float Time;
uniform vec4 ColorModulator;

in vec4 vColor;
in vec2 vUV;

out vec4 fragColor;

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), u.x),
               mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), u.x), u.y);
}

float fbm(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 4; i++) {
        v += a * noise(p);
        p *= 2.0;
        a *= 0.5;
    }
    return v;
}

void main() {
    vec4 tex = texture(Sampler0, vUV);
    float ink = tex.a;                 // 字形：笔画处 1，背景 0

    // 图集是 2×2，还原成"单个字内部"的坐标
    float lx = fract(vUV.x * 2.0) - 0.5;   // -0.5 .. 0.5
    float ly = fract(vUV.y * 2.0);         //  0 顶 .. 1 底
    float h  = 1.0 - ly;                   //  0 底 .. 1 顶

    // 向上流动的湍流，再套一层让火舌不规整
    vec2 p = vec2(lx * 7.0, h * 4.5 - Time * 2.2);
    float n = fbm(p + vec2(0.0, fbm(p * 0.6) * 0.7));

    // 火只烧在笔画上
    float burn = ink * (0.30 + 1.5 * n);
    burn *= smoothstep(0.0, 0.22, h);      // 底部收一点，往上旺
    burn = max(burn, 0.0);

    // 配色：字是旧金色，火是余烬绿 → 亮绿
    vec3 gold  = vec3(0.86, 0.73, 0.43);
    vec3 ember = vec3(0.05, 0.42, 0.14);
    vec3 hot   = vec3(0.55, 1.00, 0.55);
    vec3 fire  = mix(ember, hot, clamp(burn, 0.0, 1.0));

    vec3 col = gold * ink * 0.80 + fire * burn * 0.95;

    float alpha = clamp(max(ink, burn), 0.0, 1.0);
    fragColor = vec4(col * ColorModulator.rgb * vColor.rgb, alpha * vColor.a);
}
