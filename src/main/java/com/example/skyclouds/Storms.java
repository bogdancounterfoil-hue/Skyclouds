package com.example.skyclouds;

import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/**
 * Шторми. Всі координати тут задані в "просторі хмар": світова X мінус зсув вітру,
 * тому шторм дрейфує разом із хмарами.
 *
 * Природні шторми це повільні великі області шуму, які самі наростають і розсіюються.
 * Прикликані (/vortex summon) формуються близько двох хвилин з існуючих хмар.
 */
public final class Storms {
    private static final float FORM_TICKS = 2400.0f;     // ~2 хв формування
    private static final float DIE_TICKS = 600.0f;       // ~30 с розсіювання
    private static final float CALM_TICKS = 6000.0f;     // ~5 хв без природних штормів після kill
    private static final float RECOVER_TICKS = 1200.0f;  // ~1 хв плавного повернення

    private static final class Summoned {
        final float cx;
        final float cz;
        final float start;
        float end = -1.0f;

        Summoned(float cx, float cz, float start) {
            this.cx = cx;
            this.cz = cz;
            this.start = start;
        }
    }

    private static final List<Summoned> LIST = new ArrayList<>();
    private static float killTime = -1.0f;
    private static boolean natural = true;

    private Storms() {}

    public static void setNatural(boolean value) {
        natural = value;
    }

    /** Призвати шторм у світових координатах; він почне формуватися з наявних хмар. */
    public static void summon(double worldX, double worldZ, long gameTime, double windBlocks) {
        if (LIST.size() >= 8) {
            LIST.remove(0);
        }
        LIST.add(new Summoned((float) (worldX - windBlocks), (float) worldZ, (float) gameTime));
    }

    /** Розсіяти всі шторми. Повертає кількість штормів, що розсіюються. */
    public static int kill(long gameTime) {
        int n = 0;
        for (Summoned s : LIST) {
            if (s.end < 0.0f) {
                s.end = (float) gameTime;
                n++;
            }
        }
        killTime = (float) gameTime;
        return n;
    }

    public static void tick(long gameTime) {
        for (int i = LIST.size() - 1; i >= 0; i--) {
            Summoned s = LIST.get(i);
            if (s.end >= 0.0f && gameTime - s.end > DIE_TICKS) {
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

    /** Інтенсивність шторму 0..1 у точці простору хмар. */
    public static float intensity(float xs, float zs, float time) {
        float best = 0.0f;

        if (natural) {
            float f = naturalFactor(time);
            if (f > 0.0f) {
                float n = CloudRenderer.noise3(xs * 0.0025f, zs * 0.0025f, time * 0.00012f, 21);
                best = smooth01((n - 0.66f) / 0.14f) * f;
            }
        }

        for (int i = 0; i < LIST.size(); i++) {
            Summoned s = LIST.get(i);
            float age = time - s.start;
            if (age < 0.0f) continue;
            float grow = smooth01(age / FORM_TICKS);
            float life = 1.0f;
            if (s.end >= 0.0f) {
                life = 1.0f - smooth01((time - s.end) / DIE_TICKS);
            }
            if (grow <= 0.0f || life <= 0.0f) continue;

            float radius = 90.0f + 260.0f * grow;
            float dx = xs - s.cx;
            float dz = zs - s.cz;
            float dist = Mth.sqrt(dx * dx + dz * dz);
            // нерівні краї
            float wob = 0.8f + 0.4f * CloudRenderer.noise3(xs * 0.01f, zs * 0.01f, time * 0.0004f, 31);
            float v = (1.0f - smooth01(dist / (radius * wob))) * grow * life;
            if (v > best) best = v;
        }
        return best;
    }
}
