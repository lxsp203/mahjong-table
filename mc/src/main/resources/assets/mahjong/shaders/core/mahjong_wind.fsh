#version 150

// 牌桌方位火焰 —— 片元着色器
//
// 纯程序化：不用任何贴图，火焰形状由 UV + 时间 + 分形噪声算出来。
// 字由游戏字体单独绘制，这层只负责"火"，所以不需要采样器。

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
    for (int i = 0; i < 5; i++) {
        v += a * noise(p);
        p *= 2.0;
        a *= 0.5;
    }
    return v;
}

void main() {
    vec2 uv = vUV;
    float x = (uv.x - 0.5) * 2.0;   // -1 .. 1，左右
    float h = uv.y;                 //  0 .. 1，下到上

    // 火焰轮廓：下宽上尖
    float taper = 1.0 - h * 0.74;
    float core = 1.0 - smoothstep(0.0, taper, abs(x));

    // 向上流动的湍流，再套一层让火舌不规整
    vec2 p = vec2(x * 2.4, h * 3.6 - Time * 2.4);
    float n = fbm(p + vec2(0.0, fbm(p * 0.6) * 0.8));

    float flame = core * (0.28 + 1.35 * n);
    flame *= smoothstep(0.0, 0.12, h);          // 贴桌面收一点
    flame *= 1.0 - smoothstep(0.42, 1.0, h);    // 顶部淡出
    flame = max(flame, 0.0);

    // 绿火配色：余烬 → 外焰 → 芯部
    vec3 ember = vec3(0.02, 0.34, 0.12);
    vec3 hot = vec3(0.32, 1.00, 0.42);
    vec3 white = vec3(0.78, 1.00, 0.72);

    vec3 col = mix(ember, hot, smoothstep(0.05, 0.55, flame));
    col = mix(col, white, smoothstep(0.90, 1.40, flame));

    // 加法混合：颜色直接叠加，alpha 给满
    fragColor = vec4(col * flame * vColor.rgb * ColorModulator.rgb, 1.0);
}
