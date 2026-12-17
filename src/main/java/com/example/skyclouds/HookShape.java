package com.example.skyclouds;

import net.minecraft.util.Mth;

/**
 * Форма «гака» суперкомірки з торнадо: коло дощу поступово витягується в краплю з хвостом, що тягнеться
 * до місця, де формується торнадо. Спільна для дощу, стовпів дощу, хмари й радара, тож усюди однакова.
 * Параметри лежать у статичних полях: викликати setup() перед dist() (усе в одному потоці рендера).
 */
final class HookShape {
    private HookShape() {}

    static float hx;
    static float hz;      // центр «голови»
    static float rh;      // радіус голови
    static float ux;
    static float uz;      // напрям хвоста (до торнадо)
    static float len;     // довжина осі хвоста від центру голови
    static float rt;      // півширина хвоста на кінці
    static float bend;    // вигин осі вбік
    static float k;       // розвиток гака 0..1
    // результат останнього dist()
    static float lastT;
    static float lastP;
    static float lastW;

    /** Наскільки розвинувся гак: від початку обертання плавно 0..1. */
    static float develop(Storms.Cell c, float time) {
        if (!c.tor || !c.sup) return 0.0f;
        return Storms.smooth01((c.rot(time) - 0.08f) / 0.8f) * Storms.smooth01(c.amp(time) / 0.4f);
    }

    static boolean setup(Storms.Cell c, float time) {
        k = develop(c, time);
        if (k < 0.02f) return false;
        float cx = c.coreX(time);
        float cz = c.coreZ(time);
        float dx = c.torX(time) - cx;
        float dz = c.torZ(time) - cz;
        float dc = (float) Math.sqrt(dx * dx + dz * dz);
        if (dc < 30.0f) return false;
        ux = dx / dc;
        uz = dz / dc;
        float R = c.coreRadius(time);
        rh = R * (1.0f - 0.30f * k);
        float back = 0.30f * R * k;                       // голова відсувається назад, форма витягується
        hx = cx - ux * back;
        hz = cz - uz * back;
        len = Math.max(1.0f, (dc + back - 0.10f * R) * Storms.smooth01(k / 0.9f));
        rt = Math.max(30.0f, R * (0.05f + 0.17f * k));    // спершу нитка, потім ширший хвіст
        bend = 0.20f * len * k;
        return true;
    }

    /** Відстань до форми в одиницях ширини в цій точці: 1 = край (як радіус R у кола). */
    static float dist(float xs, float zs) {
        float rx = xs - hx;
        float rz = zs - hz;
        float a = rx * ux + rz * uz;
        float p = -rx * uz + rz * ux;
        float t = Mth.clamp(a / len, 0.0f, 1.0f);
        float off = bend * 4.0f * t * (1.0f - t);
        float w = rh + (rt - rh) * Storms.smooth01((float) Math.pow(t, 0.75));
        float along = a < 0.0f ? a : (a > len ? a - len : 0.0f);
        float q = p - off;
        lastT = t;
        lastP = q;
        lastW = w;
        return (float) Math.sqrt(q * q + along * along) / w;
    }

    /** Відстань від центру ядра до краю форми вздовж променя (кут a), де dist = level. */
    static float boundary(float cx, float cz, float a, float level, float R) {
        float ca = (float) Math.cos(a);
        float sa = (float) Math.sin(a);
        float prev = 0.0f;
        for (float r = 0.15f * R; r < 3.6f * R; r += 0.08f * R) {
            if (dist(cx + ca * r, cz + sa * r) > level) {
                return Math.max(prev, r - 0.04f * R);
            }
            prev = r;
        }
        return 3.6f * R;
    }
}
