#version 150

uniform sampler2D Src;

in vec2 ndc;
out vec4 fragColor;

void main() {
    vec2 uv = ndc * 0.5 + 0.5;
    vec2 px = 1.0 / vec2(textureSize(Src, 0));
    // м'яке розмиття 5 точок: прибирає зернистість променів
    vec4 c = texture(Src, uv) * 0.36;
    c += texture(Src, uv + vec2(px.x, 0.0) * 1.1) * 0.16;
    c += texture(Src, uv - vec2(px.x, 0.0) * 1.1) * 0.16;
    c += texture(Src, uv + vec2(0.0, px.y) * 1.1) * 0.16;
    c += texture(Src, uv - vec2(0.0, px.y) * 1.1) * 0.16;
    fragColor = c;
}
