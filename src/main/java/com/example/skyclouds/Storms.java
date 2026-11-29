package com.example.skyclouds;

import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/**
 * Шторми різного розміру й тривалості.
 *
 * Кожен шторм це "клітина": центр, радіус і три фази життя: формування, пік, розсіювання.
 * Малі клітини живуть близько хвилини-двох, великі кілька хвилин, і дощ з них іде довше.
 *
 * Природні шторми не зберігаються в пам'яті: вони розкладені по світу детермінованим
 * шумом (клітка 600 блоків, часове вікно 7.5 хв), тому однакові в одному й тому ж місці
 * й часі та не потребують збереження. Прикликані командою зберігаються окремим списком.
 *
 * Координати тут "у просторі хмар": світова координата мінус зсув вітру,
 * тому шторми дрейфують разом із хмарами.
 */
public final class Storms {
    public enum Size {
        SMALL("малий", "~1.5 хв", 110.0f, 600.0f, 600.0f, 600.0f),
        MEDIUM("середній", "~4.5 хв", 220.0f, 1200.0f, 3000.0f, 1200.0f),
        LARGE("великий", "~11 хв", 450.0f, 2400.0f, 8000.0f, 2400.0f);

        public final String label;
        public final String duration;
        final float radius;
        final float form;
        final float hold;
        final float die;

        Size(String label, String duration, float radius, float form, float hold, float die) {
            this.label = label;
            this.duration = duration;
            this.radius = radius;
            this.form = form;
            this.hold = hold;
            this.die = die;
        }
    }

    private static final int CELL = 600;             // клітка природних штормів, блоків
    private static final int SLOT = 9000;            // часове вікно, тіків
    private static final int RANGE = 5;              // скільки кліток навколо камери перевіряти
    private static final float KILL_FADE = 600.0f;   // розсіювання після /vortex kill
    private static final float CALM_TICKS = 6000.0f; // скільки природних штормів немає після kill
    private static final float RECOVER_TICKS = 1200.0f;

    private static final class Cell {
        final float cx;
        final float cz;
        final float start;
        final float radius;
        final float form;
        final float hold;
        final float die;
        final float ph1;
        final float ph2;
        final boolean natural;
        float killAt = -1.0f;

        Cell(float cx, float cz, float start, float radius, float form, float hold, float die,
             float ph1, float ph2, boolean natural) {
            this.cx = cx;
            this.cz = cz;
            this.start = start;
            this.radius = radius;
            this.form = form;
            this.hold = hold;
            this.die = die;
            this.ph1 = ph1;
            this.ph2 = ph2;
            this.natural = natural;
        }

        float total() {
            return form + hold + die;
        }

        boolean finished(float time) {
            if (time > start + total()) return true;
            return killAt >= 0.0f && time > killAt + KILL_FADE;
        }

        /** Загальна сила клітини 0..1: росте під час формування, тримається на піку, слабшає. */
        float amp(float time) {
            float age = time - start;
            if (age <= 0.0f || age >= total()) return 0.0f;

            float grow = smooth01(age / form);
            float life = 1.0f - smooth01((age - form - hold) / die);
            if (killAt >= 0.0f) {
                life *= 1.0f - smooth01((time - killAt) / KILL_FADE);
            }
            if (natural) {
                life *= naturalFactor(time);
            }
            return grow * life;
        }

        /** Інтенсивність цієї клітини 0..1 у точці простору хмар. */
        float at(float xs, float zs, float time) {
            float amp = amp(time);
            if (amp <= 0.001f) return 0.0f;

            // у процесі формування шторм і росте в ширину, і густішає
            float grow = smooth01((time - start) / form);
            float r = radius * (0.35f + 0.65f * grow);
            float dx = xs - cx;
            float dz = zs - cz;
            float d2 = dx * dx + dz * dz;
            float lim = r * 1.5f;
            if (d2 >= lim * lim) return 0.0f;

            // нерівний, повільно "дихаючий" край
            float ang = (float) Math.atan2(dz, dx);
            float wob = 1.0f
                    + 0.22f * (float) Math.sin(3.0f * ang + ph1 + time * 0.0004f)
                    + 0.12f * (float) Math.sin(5.0f * ang + ph2 - time * 0.0003f);
            float dist = Mth.sqrt(d2);
            return (1.0f - smooth01(dist / (r * wob))) * amp;
        }
    }

    private static final List<Cell> SUMMONED = new ArrayList<>();
    private static final List<Cell> ACTIVE = new ArrayList<>();

    private static float killTime = -1.0f;
    private static boolean natural = true;
    private static boolean dirty = true;
    private static int lastKey = Integer.MIN_VALUE;
    private static int lastGx;
    private static int lastGz;
    private static float lastFreq = -1.0f;

    private Storms() {}

    public static void setNatural(boolean value) {
        if (value != natural) {
            natural = value;
            dirty = true;
        }
    }

    /** Призвати шторм у світових координатах. Він формується з наявних хмар. */
    public static void summon(Size size, double worldX, double worldZ, double windX, double windZ, long gameTime) {
        if (SUMMONED.size() >= 8) {
            SUMMONED.remove(0);
        }
        float ph1 = (float) (Math.random() * 6.2832);
        float ph2 = (float) (Math.random() * 6.2832);
        SUMMONED.add(new Cell((float) (worldX - windX), (float) (worldZ - windZ), (float) gameTime,
                size.radius, size.form, size.hold, size.die, ph1, ph2, false));
        dirty = true;
    }

    /** Розсіяти всі шторми. Повертає кількість прикликаних, що розсіюються. */
    public static int kill(long gameTime) {
        int n = 0;
        for (int i = 0; i < SUMMONED.size(); i++) {
            Cell c = SUMMONED.get(i);
            if (c.killAt < 0.0f) {
                c.killAt = (float) gameTime;
                n++;
            }
        }
        killTime = (float) gameTime;
        dirty = true;
        return n;
    }

    public static void clear() {
        SUMMONED.clear();
        ACTIVE.clear();
        killTime = -1.0f;
        dirty = true;
    }

    /**
     * Оновлює список активних штормів навколо камери. Викликати раз на кадр, перед будь-якими
     * запитами {@link #intensity}. Насправді перераховує раз на секунду або коли камера
     * перейшла в іншу клітку.
     */
    public static void prepare(float camXs, float camZs, float time, float frequency) {
        int key = (int) (time / 20.0f);
        int gx = Mth.floor(camXs / CELL);
        int gz = Mth.floor(camZs / CELL);
        if (!dirty && key == lastKey && gx == lastGx && gz == lastGz && frequency == lastFreq) {
            return;
        }
        dirty = false;
        lastKey = key;
        lastGx = gx;
        lastGz = gz;
        lastFreq = frequency;

        for (int i = SUMMONED.size() - 1; i >= 0; i--) {
            if (SUMMONED.get(i).finished(time)) {
                SUMMONED.remove(i);
            }
        }

        ACTIVE.clear();
        if (natural && frequency > 0.0f && naturalFactor(time) > 0.0f) {
            generateNatural(gx, gz, time, frequency);
        }
        for (int i = 0; i < SUMMONED.size(); i++) {
            Cell c = SUMMONED.get(i);
            if (time >= c.start - 40.0f) {
                ACTIVE.add(c);
            }
        }
    }

    private static void generateNatural(int gx, int gz, float time, float frequency) {
        int slot0 = (int) Math.floorDiv((long) time, (long) SLOT);
        for (int s = slot0 - 2; s <= slot0; s++) {
            for (int ix = gx - RANGE; ix <= gx + RANGE; ix++) {
                for (int iz = gz - RANGE; iz <= gz + RANGE; iz++) {
                    if (rnd(ix, iz, s, 1) > frequency) continue;

                    float start = (s + rnd(ix, iz, s, 2)) * SLOT;
                    float pick = rnd(ix, iz, s, 3);
                    Size size = pick < 0.45f ? Size.SMALL : (pick < 0.85f ? Size.MEDIUM : Size.LARGE);
                    float v = 0.75f + 0.5f * rnd(ix, iz, s, 4);
                    float total = (size.form + size.hold + size.die) * v;
                    if (time < start - 40.0f || time > start + total) continue;

                    float cx = (ix + rnd(ix, iz, s, 5)) * CELL;
                    float cz = (iz + rnd(ix, iz, s, 6)) * CELL;
                    float radius = size.radius * (0.8f + 0.4f * rnd(ix, iz, s, 7));
                    ACTIVE.add(new Cell(cx, cz, start, radius, size.form * v, size.hold * v, size.die * v,
                            rnd(ix, iz, s, 8) * 6.2832f, rnd(ix, iz, s, 9) * 6.2832f, true));
                }
            }
        }
    }

    /** Інтенсивність шторму 0..1 у точці простору хмар. */
    public static float intensity(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            float v = ACTIVE.get(i).at(xs, zs, time);
            if (v > best) best = v;
        }
        return best;
    }

    // результат останнього виклику warp
    static float warpX;
    static float warpZ;

    /**
     * Стягує навколишні хмари до центрів штормів, що формуються: точка (x, z) бере шум з місця,
     * яке лежить далі від центру. Тому хмари з околиць ніби затягує всередину шторму,
     * і він формується з них, а не просто з'являється. Результат у warpX і warpZ.
     */
    static void warp(float x, float z, float time) {
        float px = x;
        float pz = z;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            float reach = c.radius * 2.2f;
            float dx = px - c.cx;
            float dz = pz - c.cz;
            float d2 = dx * dx + dz * dz;
            if (d2 >= reach * reach) continue;
            float pull = 0.5f * c.amp(time);
            if (pull <= 0.001f) continue;
            float w = smooth01(1.0f - Mth.sqrt(d2) / reach);
            float k = 1.0f + pull * w;
            px = c.cx + dx * k;
            pz = c.cz + dz * k;
        }
        warpX = px;
        warpZ = pz;
    }

    public static int activeCount() {
        return ACTIVE.size();
    }

    public static float smooth01(float x) {
        float c = Mth.clamp(x, 0.0f, 1.0f);
        return c * c * (3.0f - 2.0f * c);
    }

    /** Множник природних штормів: після /vortex kill вони зникають, потім поступово повертаються. */
    private static float naturalFactor(float time) {
        if (killTime < 0.0f) return 1.0f;
        float dt = time - killTime;
        if (dt < KILL_FADE) return 1.0f - dt / KILL_FADE;
        if (dt < KILL_FADE + CALM_TICKS) return 0.0f;
        float r = (dt - KILL_FADE - CALM_TICKS) / RECOVER_TICKS;
        return r >= 1.0f ? 1.0f : r;
    }

    private static float rnd(int a, int b, int c, int salt) {
        int h = a * 374761393 + b * 668265263 + c * 362437 + salt * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }
}
