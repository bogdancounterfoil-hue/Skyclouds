package com.example.skyclouds;

import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/**
 * Система погодних осередків у просторі хмар:
 * - STORM: звичайний або великий затяжний шторм із дощем
 * - SQUALL: короткий шквальний осередок (~1 хв)
 * - CYCLONE: великий вихровий циклон із широкою хмарною зоною
 * - TORNADO: щільний локальний вихор/торнадо
 */
public final class Storms {
    public enum EventType {
        STORM,
        SQUALL,
        CYCLONE,
        TORNADO
    }

    private static final float DIE_TICKS = 600.0f;       // ~30 с розсіювання
    private static final float CALM_TICKS = 6000.0f;     // ~5 хв паузи природних штормів після kill
    private static final float RECOVER_TICKS = 1200.0f;  // ~1 хв плавного відновлення

    private static final class ActiveEvent {
        final EventType type;
        final float cx;
        final float cz;
        final float start;
        final float formTicks;
        final float sustainTicks;
        final float baseRadius;
        final float maxRadius;
        final float strengthScale;
        float end = -1.0f;

        ActiveEvent(EventType type, float cx, float cz, float start,
                    float formTicks, float sustainTicks, float baseRadius, float maxRadius,
                    float strengthScale) {
            this.type = type;
            this.cx = cx;
            this.cz = cz;
            this.start = start;
            this.formTicks = formTicks;
            this.sustainTicks = sustainTicks;
            this.baseRadius = baseRadius;
            this.maxRadius = maxRadius;
            this.strengthScale = strengthScale;
        }
    }

    private static final List<ActiveEvent> LIST = new ArrayList<>();
    private static float killTime = -1.0f;
    private static boolean natural = true;

    private Storms() {}

    public static void setNatural(boolean value) {
        natural = value;
    }

    /** Зручний виклик звичайного шторму. */
    public static void summon(double worldX, double worldZ, long gameTime, double windBlocks) {
        summon(EventType.STORM, worldX, worldZ, gameTime, windBlocks);
    }

    /** Призвати конкретний тип явища з різним розміром і тривалістю. */
    public static void summon(EventType type, double worldX, double worldZ, long gameTime, double windBlocks) {
        if (LIST.size() >= 10) {
            LIST.remove(0);
        }

        float cx = (float) (worldX - windBlocks);
        float cz = (float) worldZ;
        float start = (float) gameTime;

        long seed = (gameTime * 31L) ^ (long) (worldX * 13.0) ^ (long) (worldZ * 17.0);
        float roll = pseudoRandom(seed);

        ActiveEvent ev;
        switch (type) {
            case SQUALL -> {
                float dur = 900.0f + roll * 600.0f; // 45..75 сек
                float rad = 55.0f + roll * 55.0f;   // 55..110 блоків
                ev = new ActiveEvent(type, cx, cz, start, 180.0f, dur, rad * 0.6f, rad, 0.85f);
            }
            case CYCLONE -> {
                float dur = 3600.0f + roll * 2400.0f;
                float rMax = 280.0f + roll * 180.0f;
                ev = new ActiveEvent(type, cx, cz, start, 1600.0f, dur, 140.0f, rMax, 1.25f);
            }
            case TORNADO -> {
                float dur = 2200.0f + roll * 1400.0f;
                float rMax = 110.0f + roll * 70.0f;
                ev = new ActiveEvent(type, cx, cz, start, 700.0f, dur, 35.0f, rMax, 1.35f);
            }
            default -> {
                boolean bigStorm = roll > 0.45f;
                float dur = bigStorm ? (3000.0f + roll * 2400.0f) : (900.0f + roll * 500.0f);
                float rMax = bigStorm ? (260.0f + roll * 140.0f) : (85.0f + roll * 55.0f);
                float form = bigStorm ? 1800.0f : 300.0f;
                ev = new ActiveEvent(EventType.STORM, cx, cz, start, form, dur, rMax * 0.45f, rMax, bigStorm ? 1.15f : 0.9f);
            }
        }
        LIST.add(ev);
    }

    public static int kill(long gameTime) {
        int n = 0;
        for (ActiveEvent s : LIST) {
            if (s.end < 0.0f) {
                s.end = (float) gameTime;
                n++;
            }
        }
        killTime = (float) gameTime;
        return n;
    }

    public static void tick(long gameTime) {
        float now = (float) gameTime;
        for (int i = LIST.size() - 1; i >= 0; i--) {
            ActiveEvent s = LIST.get(i);
            float maxAge = s.formTicks + s.sustainTicks;
            if (s.end < 0.0f && now - s.start >= maxAge) {
                s.end = now;
            }
            if (s.end >= 0.0f && now - s.end > DIE_TICKS) {
                LIST.remove(i);
            }
        }
    }

    public static void clear() {
        LIST.clear();
        killTime = -1.0f;
    }

    public static float smooth01(float x) {
        float c = Mth.clamp(x, 0.0f, 1.0f);
        return c * c * (3.0f - 2.0f * c);
    }

    private static float naturalFactor(float time) {
        if (killTime < 0.0f) return 1.0f;
        float dt = time - killTime;
        if (dt < DIE_TICKS) return 1.0f - dt / DIE_TICKS;
        if (dt < DIE_TICKS + CALM_TICKS) return 0.0f;
        float r = (dt - DIE_TICKS - CALM_TICKS) / RECOVER_TICKS;
        return r >= 1.0f ? 1.0f : r;
    }

    public static float maxActiveIntensity(float time) {
        float best = 0.0f;
        for (ActiveEvent s : LIST) {
            float age = time - s.start;
            if (age < 0.0f) continue;
            float grow = smooth01(age / s.formTicks);
            float life = 1.0f;
            if (s.end >= 0.0f) {
                life = 1.0f - smooth01((time - s.end) / DIE_TICKS);
            }
            float v = grow * life * s.strengthScale;
            if (v > best) best = v;
        }
        return Mth.clamp(best, 0.0f, 1.5f);
    }

    /** Інтенсивність негоди 0..1.35 у точці простору хмар. */
    public static float intensity(float xs, float zs, float time) {
        float best = 0.0f;

        if (natural) {
            float f = naturalFactor(time);
            if (f > 0.0f) {
                float n = CloudRenderer.noise3(xs * 0.0028f, zs * 0.0028f, time * 0.00016f, 21);
                float patch = CloudRenderer.noise3(xs * 0.0075f, zs * 0.0075f, time * 0.00045f, 41);
                float combined = n * 0.72f + patch * 0.28f;
                best = smooth01((combined - 0.64f) / 0.16f) * f;
            }
        }

        for (int i = 0; i < LIST.size(); i++) {
            ActiveEvent s = LIST.get(i);
            float age = time - s.start;
            if (age < 0.0f) continue;

            float grow = smooth01(age / s.formTicks);
            float life = 1.0f;
            if (s.end >= 0.0f) {
                life = 1.0f - smooth01((time - s.end) / DIE_TICKS);
            }
            if (grow <= 0.0f || life <= 0.0f) continue;

            float radius = s.baseRadius + (s.maxRadius - s.baseRadius) * grow;
            float dx = xs - s.cx;
            float dz = zs - s.cz;

            if (s.type == EventType.CYCLONE || s.type == EventType.TORNADO) {
                float swirl = (s.type == EventType.TORNADO ? 0.012f : 0.0045f) * grow;
                float cos = Mth.cos(swirl * 25.0f);
                float sin = Mth.sin(swirl * 25.0f);
                float rdx = dx * cos - dz * sin;
                float rdz = dx * sin + dz * cos;
                dx = rdx;
                dz = rdz;
            }

            float dist = Mth.sqrt(dx * dx + dz * dz);
            float wob = 0.85f + 0.30f * CloudRenderer.noise3(xs * 0.012f, zs * 0.012f, time * 0.00045f, 31);
            float v = (1.0f - smooth01(dist / Math.max(1.0f, radius * wob))) * grow * life * s.strengthScale;
            if (v > best) best = v;
        }
        return best;
    }

    private static float pseudoRandom(long x) {
        x ^= (x >>> 33);
        x *= 0xff51afd7ed558ccdL;
        x ^= (x >>> 33);
        x *= 0xc4ceb9fe1a85ec53L;
        x ^= (x >>> 33);
        return (x & 0xFFFFFFL) / (float) 0xFFFFFFL;
    }
}
