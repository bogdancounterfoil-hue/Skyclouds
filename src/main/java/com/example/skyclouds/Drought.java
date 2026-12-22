package com.example.skyclouds;

/**
 * Посуха: чисто функція (дні, x, z), без клієнтських класів, тож однакова на сервері й у клієнті.
 * Потрібні розпал літа і суха повітряна маса; маса змінюється за кілька діб, тому посуха триває днями.
 */
final class Drought {
    private Drought() {}

    private static float h(int a, int b, int c, int salt) {
        int v = a * 374761393 + b * 668265263 + c * 362437 + salt * 1274126177;
        v = (v ^ (v >>> 13)) * 1274126177;
        v ^= v >>> 16;
        return (v & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    private static float sm(float t) {
        return t * t * (3.0f - 2.0f * t);
    }

    private static float noise(float x, float z, float t, int salt) {
        int ix = (int) Math.floor(x);
        int iz = (int) Math.floor(z);
        int it = (int) Math.floor(t);
        float fx = sm(x - ix);
        float fz = sm(z - iz);
        float ft = sm(t - it);
        float a = lerp(fx, h(ix, iz, it, salt), h(ix + 1, iz, it, salt));
        float b = lerp(fx, h(ix, iz + 1, it, salt), h(ix + 1, iz + 1, it, salt));
        float c = lerp(fx, h(ix, iz, it + 1, salt), h(ix + 1, iz, it + 1, salt));
        float d = lerp(fx, h(ix, iz + 1, it + 1, salt), h(ix + 1, iz + 1, it + 1, salt));
        return lerp(ft, lerp(fz, a, b), lerp(fz, c, d));
    }

    private static float lerp(float t, float a, float b) {
        return a + (b - a) * t;
    }

    private static float clamp01(float v) {
        return v < 0.0f ? 0.0f : (v > 1.0f ? 1.0f : v);
    }

    /** Сила посухи 0..1 у точці світу. */
    static float at(long dayTime, double x, double z) {
        double ph = (GameCalendar.dayOfYear(dayTime) - 14) / (double) GameCalendar.YEAR * Math.PI * 2.0;
        float season = (float) (0.5 - 0.5 * Math.cos(ph));
        float hot = sm(clamp01((season - 0.62f) / 0.22f));
        if (hot <= 0.0f) return 0.0f;
        float day = dayTime / 24000.0f;
        float air = 0.65f * noise((float) x / 4000.0f, (float) z / 4000.0f, day / 9.0f, 91)
                + 0.35f * noise((float) x / 1700.0f + 5.0f, (float) z / 1700.0f, day / 4.0f, 92);
        float dry = sm(clamp01((0.50f - air) / 0.22f));
        return hot * dry;
    }
}
