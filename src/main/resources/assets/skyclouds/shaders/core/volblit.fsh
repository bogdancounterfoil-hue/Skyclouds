#version 150

uniform sampler2D Src;

in vec2 ndc;
out vec4 fragColor;

void main() {
    fragColor = texture(Src, ndc * 0.5 + 0.5);
}
