#version 150

// 牌桌方位火焰 —— 片元着色器
// 纯程序化：不用贴图，火焰形状由 UV + 时间 + 分形噪声算出来。
// 配色是"绿火"：底焰暗绿、外焰纯绿、芯部偏黄绿，接近幽灵火/铜锈火的感觉。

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
    float taper = 1.0 - h * 0.72;
    float core = 1.0 - smoothstep(0.0, taper, abs(x));

    // 向上流动的湍流（再套一层噪声，让火舌不规整）
    float t = Time;
    vec2 p = vec2(x * 2.3, h * 3.4 - t * 2.6);
    float n = fbm(p + vec2(0.0, fbm(p * 0.6) * 0.8));

    float flame = core * (0.30 + 1.30 * n);
    flame *= smoothstep(0.0, 0.10, h);          // 贴桌面的地方收一点
    flame *= 1.0 - smoothstep(0.45, 1.0, h);    // 顶部淡出
    flame = max(flame, 0.0);

    // 绿火配色：余烬 → 外焰 → 芯部
    vec3 ember = vec3(0.02, 0.35, 0.12);
    vec3 hot = vec3(0.35, 1.00, 0.45);
    vec3 white = vec3(0.80, 1.00, 0.75);

    vec3 col = mix(ember, hot, smoothstep(0.05, 0.55, flame));
    col = mix(col, white, smoothstep(0.85, 1.35, flame));

    // 加法混合，alpha 给满，颜色直接叠加
    fragColor = vec4(col * flame * vColor.rgb * ColorModulator.rgb, 1.0);
}
