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
    /**
     * Радіальне стиснення для довгих об'єктів (шквальна лінія): множник d'/d для точки на відстані d.
     * Близькі точки лишаються на місці, далекі плавно стискаються до дальньої площини. Кути зберігаються,
     * а неперервність і порядок за глибиною теж, тож лінія завдовжки в кілька кілометрів не обрізається.
     */
    static float remapScale(float far, float d) {
        float d0 = far * 0.55f;
        float dmax = far * 0.95f;
        if (d <= d0 || d < 1.0e-3f) return 1.0f;
        float x = (d - d0) / (dmax - d0);
        return (d0 + (dmax - d0) * x / (1.0f + x)) / d;
    }

    /**
     * Те саме радіальне стиснення, але лише в самому краю дальньої площини (від 0.80 до 0.97 її відстані):
     * так торнадо на будь-якій видимій відстані стоїть там, де воно є насправді, і не «втікає» при наближенні.
     */
    static float remapNear(float far, float d) {
        float d0 = far * 0.80f;
        float dmax = far * 0.97f;
        if (d <= d0 || d < 1.0e-3f) return 1.0f;
        float x = (d - d0) / (dmax - d0);
        return (d0 + (dmax - d0) * x / (1.0f + x)) / d;
    }

    /**
     * Копія матриці перспективи з дальньою площиною на far блоків (ближня лишається та сама): так суперкомірка
     * малюється на справжній відстані й при наближенні росте й зміщується як справжня, а не «втікає» як скайбокс.
     */
    static Matrix4f extendFar(Matrix4f proj, float farWanted) {
        float a = proj.m22();
        float b = proj.m32();
        if (Math.abs(a - 1.0f) < 1.0e-9f || Math.abs(a + 1.0f) < 1.0e-9f) return proj;
        float n = b / (a - 1.0f);
        float f = b / (a + 1.0f);
        if (!(n > 1.0e-3f) || !(f > n) || f >= farWanted || Float.isNaN(f)) return proj;
        float d = farWanted - n;
        Matrix4f m = new Matrix4f(proj);
        m.m22(-(farWanted + n) / d);
        m.m32(-2.0f * farWanted * n / d);
        return m;
    }

    static float cellScale(float far, float centerDist, Storms.Cell c) {
        return scaleFor(far, centerDist + 1.5f * c.radius + 250.0f + (c.sup ? SupercellRenderer.TOWER : 0.0f));
    }

    static float scaleFor(float far, float extent) {
        float limit = far * 0.95f;
        return extent <= limit ? 1.0f : limit / extent;
    }
}
