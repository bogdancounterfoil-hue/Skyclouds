package com.example.skyclouds;

import net.minecraft.util.Mth;

/**
 * Модель атмосфери: природні шторми з'являються не за кидком кубика, а там і тоді, де для цього є умови.
 * Усе детерміноване функціями (x, z, час), тому однакове в усіх гравців і після перезаходу.
 * <ul>
 *   <li>вологість повітряної маси: повільні "повітряні маси" + випаровування, що росте з теплом сезону;</li>
 *   <li>нагрів: сезон і час доби (найтепліше о ~15:00), звідси післяобідні грози;</li>
 *   <li>нестабільність (CAPE) = вологість x нагрів, плюс підйом на холодному фронті;</li>
 *   <li>зсув вітру: сильніший навесні й восени; суперкомірка потребує і CAPE, і зсуву;</li>
 *   <li>гелічність: закрутка низького рівня, потрібна для торнадо; сила EF з CAPE + зсуву + гелічності;</li>
 *   <li>холодні фронти: криві лінії, що йдуть світом; на них вишиковуються шквальні лінії.</li>
 * </ul>
 */
final class Atmosphere {
    static final float FRONT_SPEED = 0.34f;      // блоків за тік
    static final float FRONT_SPACING = 34000.0f; // відстань між фронтами, блоків (один фронт на ~4 доби)
    static final float FRONT_ANGLE = 0.95f;      // напрямок руху фронтів

    private Atmosphere() {}

    // ------------------------------------------------------------------ час і сезон

    static float dayTimeAt(float time) {
        return time + (float) (Seasons.dayTime - Seasons.gameTime);
    }

    /** 0 у середині січня, 1 у середині липня (плавно). */
    static float seasonal(float time) {
        long dt = (long) dayTimeAt(time);
        double ph = (GameCalendar.dayOfYear(dt) - 14) / (double) GameCalendar.YEAR * Math.PI * 2.0;
        return (float) (0.5 - 0.5 * Math.cos(ph));
    }

    /** 0..1, максимум о 15:00 ігрового часу, мінімум о 3:00. */
    static float diurnal(float time) {
        float tod = Math.floorMod((long) dayTimeAt(time), 24000L);
        return 0.5f + 0.5f * (float) Math.sin((tod - 3000.0f) / 24000.0f * Mth.TWO_PI);
    }

    // ------------------------------------------------------------------ шум

    private static float h(int a, int b, int c, int salt) {
        int v = a * 374761393 + b * 668265263 + c * 362437 + salt * 1274126177;
        v = (v ^ (v >>> 13)) * 1274126177;
        v ^= v >>> 16;
        return (v & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    private static float sm(float t) {
        return t * t * (3.0f - 2.0f * t);
    }

    /** Гладкий шум 0..1 у (x, z, t) з вузлами через 1.0 по кожній осі. */
    static float noise(float x, float z, float t, int salt) {
        int ix = Mth.floor(x);
        int iz = Mth.floor(z);
        int it = Mth.floor(t);
        float fx = sm(x - ix);
        float fz = sm(z - iz);
        float ft = sm(t - it);
        float a = Mth.lerp(fx, h(ix, iz, it, salt), h(ix + 1, iz, it, salt));
        float b = Mth.lerp(fx, h(ix, iz + 1, it, salt), h(ix + 1, iz + 1, it, salt));
        float c = Mth.lerp(fx, h(ix, iz, it + 1, salt), h(ix + 1, iz, it + 1, salt));
        float d = Mth.lerp(fx, h(ix, iz + 1, it + 1, salt), h(ix + 1, iz + 1, it + 1, salt));
        return Mth.lerp(ft, Mth.lerp(fz, a, b), Mth.lerp(fz, c, d));
    }

    private static float fbm(float x, float z, float t, int salt) {
        return 0.65f * noise(x, z, t, salt) + 0.35f * noise(x * 2.3f + 7.1f, z * 2.3f + 3.7f, t * 1.7f, salt + 5);
    }

    // ------------------------------------------------------------------ поля

    /** Вологість повітря 0..1.4: повітряні маси (змінюються за дні) помножені на випаровування за сезоном. */
    static float moisture(float x, float z, float time) {
        float air = fbm(x / 5200.0f, z / 5200.0f, time / 70000.0f, 11);
        float evap = 0.22f + 0.78f * (float) Math.pow(seasonal(time), 0.7);
        return evap * (0.25f + 1.15f * air);
    }

    /** Нестабільність (CAPE) 0..1: вологість x нагрів поверхні. Вночі й узимку мала, у літній полудень велика. */
    static float cape(float x, float z, float time) {
        float heat = (float) Math.pow(seasonal(time), 0.65) * (0.55f + 0.45f * diurnal(time));
        return Mth.clamp(moisture(x, z, time) * (0.15f + 0.85f * heat) * 0.95f, 0.0f, 1.0f);
    }

    /** Зсув вітру 0..1: сильніший у перехідні сезони (весна/осінь), коли фронти різкі. */
    static float shear(float x, float z, float time) {
        float s = seasonal(time);
        float trans = 1.0f - Math.abs(2.0f * s - 1.0f);        // 1 навесні/восени, 0 у розпал літа й зими
        float seas = 0.55f + 0.45f * trans;
        return Mth.clamp((0.12f + 0.95f * fbm(x / 7000.0f + 40.0f, z / 7000.0f, time / 90000.0f, 23)) * seas, 0.0f, 1.0f);
    }

    /** Закрутка нижніх шарів 0..1 (потрібна для торнадо). */
    static float helicity(float x, float z, float time) {
        return fbm(x / 3500.0f - 20.0f, z / 3500.0f + 11.0f, time / 40000.0f, 37);
    }

    private static float frontCoord(float x, float z, float time) {
        float nx = (float) Math.cos(FRONT_ANGLE);
        float nz = (float) Math.sin(FRONT_ANGLE);
        float along = -x * nz + z * nx;
        float wiggle = 1400.0f * (noise(along / 5000.0f, 0.0f, 0.0f, 51) - 0.5f);   // фронт кривий, не пряма лінія
        return x * nx + z * nz + wiggle - FRONT_SPEED * time;
    }

    /** Відстань (зі знаком, блоків) до найближчого холодного фронту. */
    static float frontDistance(float x, float z, float time) {
        float c = frontCoord(x, z, time);
        float k = Math.round(c / FRONT_SPACING);
        return c - k * FRONT_SPACING;
    }

    /** Сила фронту 0..1: відстань до лінії + контраст теплих/холодних мас (у розпал літа й зими слабший). */
    static float front(float x, float z, float time) {
        float d = frontDistance(x, z, time) / 900.0f;
        float near = (float) Math.exp(-d * d);
        float c = frontCoord(x, z, time);
        int k = Math.round(c / FRONT_SPACING);
        float strength = 0.45f + 0.55f * h(k, 7, 3, 61);                  // різні фронти різної сили
        float s = seasonal(time);
        float contrast = 0.45f + 0.55f * (1.0f - Math.abs(2.0f * s - 1.0f));
        return near * strength * contrast;
    }

    /** Ефективна нестабільність: CAPE плюс підйом повітря на фронті. */
    static float lift(float x, float z, float time) {
        return cape(x, z, time) + 0.30f * front(x, z, time);
    }

    // ------------------------------------------------------------------ умови для штормів

    /** Ймовірність появи звичайної грози в клітці за слот (0..1): росте разом із перевищенням порогу нестабільності. */
    static float stormPotential(float x, float z, float time) {
        float e = lift(x, z, time) - 0.26f;
        float convective = Mth.clamp(e * 2.4f, 0.0f, 1.0f);
        // фронтальні опади (взимку дощ чи сніг без грози): невеликі клітки з'являються й за низького CAPE, біля фронту частіше
        float frontal = Mth.clamp(0.55f + 0.30f * front(x, z, time), 0.0f, 0.85f);
        return Math.max(convective, frontal);
    }

    /** Суперкомірка потребує і високого CAPE, і сильного зсуву вітру. */
    static float supercellPotential(float x, float z, float time) {
        float e = Math.min(lift(x, z, time) - 0.48f, shear(x, z, time) - 0.40f);
        return Mth.clamp(e * 0.45f, 0.0f, 0.08f);
    }

    /** Шквальна лінія: потрібні фронт поруч і достатня нестабільність. */
    static float squallPotential(float x, float z, float time) {
        float f = front(x, z, time);
        float e = Math.min(f - 0.15f, lift(x, z, time) - 0.34f);
        return Mth.clamp(e * 0.80f, 0.0f, 0.06f);
    }

    /**
     * Тропічний циклон (ураган): потрібні найтепліший сезон, дуже вологе повітря і слабкий зсув вітру
     * (сильний зсув руйнує ураган). Дуже рідкісна подія: кілька на теплий сезон на великій площі.
     */
    static float hurricanePotential(float x, float z, float time) {
        float warm = seasonal(time) - 0.66f;
        float wet = moisture(x, z, time) - 0.78f;
        float calm = 0.42f - shear(x, z, time);
        float e = Math.min(warm * 1.5f, Math.min(wet, calm));
        return Mth.clamp(e * 1.4f, 0.0f, 0.5f);
    }

    /** Сила урагану, миль/год: чим вологіше й спокійніше повітря, тим він сильніший. */
    static float hurricanePeak(float x, float z, float time) {
        float q = Mth.clamp(hurricanePotential(x, z, time) / 0.35f, 0.0f, 1.0f);
        return 75.0f + 65.0f * q;
    }

    /** Чи може суперкомірка тут дати торнадо (є закрутка й енергія). */
    static boolean tornadic(float x, float z, float time) {
        return helicity(x, z, time) > 0.48f && lift(x, z, time) > 0.56f && shear(x, z, time) > 0.5f;
    }

    /** Сила торнадо EF 0..5 з умов: енергія, зсув і закрутка. */
    static int tornadoEF(float x, float z, float time) {
        float q = 0.5f * Math.min(1.0f, lift(x, z, time)) + 0.5f * shear(x, z, time)
                + 0.45f * (helicity(x, z, time) - 0.5f);
        return Mth.clamp((int) ((q - 0.42f) * 9.0f), 0, 5);
    }

    /** Ступінь шквалу 1..3 з нестабільності на лінії. */
    static int squallStage(float x, float z, float time) {
        float q = lift(x, z, time) + 0.2f * front(x, z, time);
        return q < 0.55f ? 1 : (q < 0.78f ? 2 : 3);
    }

    /** Напрямок руху фронту (одиничний вектор). */
    static float frontNx() {
        return (float) Math.cos(FRONT_ANGLE);
    }

    static float frontNz() {
        return (float) Math.sin(FRONT_ANGLE);
    }
}
