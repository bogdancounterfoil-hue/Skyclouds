package com.example.skyclouds;

import org.joml.Matrix4f;

/** Допоміжне: дальня площина відсікання, щоб далекі хмари не обрізалися. */
final class Projection {
    private Projection() {}

    /** Відстань дальньої площини з матриці перспективи (стандартний OpenGL, глибина -1..1). */
    static float far(Matrix4f proj) {
        float a = proj.m22();
        float b = proj.m32();
        float d = a + 1.0f;
        if (Math.abs(d) < 1.0e-9f) return 1000.0f;
        float f = b / d;
        if (Float.isNaN(f) || f < 64.0f || f > 100000.0f) return 1000.0f;
        return f;
    }

    /**
     * Множник стиснення до камери, щоб об'єкт на відстані extent вліз у дальню площину.
     * Стиснення навколо камери зберігає кути, тож на екрані об'єкт виглядає так само,
     * а не зникає за межею відсікання.
     */
    static float scaleFor(float far, float extent) {
        float limit = far * 0.95f;
        return extent <= limit ? 1.0f : limit / extent;
    }
}
