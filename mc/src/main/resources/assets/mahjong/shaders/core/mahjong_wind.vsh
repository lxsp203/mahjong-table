#version 150

// 牌桌方位火焰 —— 顶点着色器
// UV0 当成本地火焰坐标用：(0,0) 是火苗底部中点，(1,1) 是右上（见 TableRenderer 的四边形）。

in vec3 Position;
in vec4 Color;
in vec2 UV0;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec4 vColor;
out vec2 vUV;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    vColor = Color;
    vUV = UV0;
}
