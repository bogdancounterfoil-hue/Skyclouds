package com.example.skyclouds;

import java.util.ArrayList;
import java.util.List;

/**
 * Вітер. Невидимий сам по собі: він зсуває хмари й шторми, а дощ злегка нахиляє.
 *
 * Тепер вітер це детермінована функція ігрового часу: усі гравці на одному сервері бачать однакові зсуви хмар
 * (а отже, однакові шторми в одних і тих самих місцях світу). Зсув хмар це інтеграл швидкості від тіка 0,
 * який рахується кроками по 20 тіків і кешується. Ручне керування вітром (/vortex wind) передається як подія
 * з ігровим часом, тож воно теж однакове в усіх.
 *
 * Усе вимірюється в блоках і блоках за тік. Один тік це 1/20 секунди.
 */
public final class Wind {
    private static final int STEP = 20;
    private static double[] cumX = new double[2048];
    private static double[] cumZ = new double[2048];
    private static double[] nodeVX = new double[2048];
    private static double[] nodeVZ = new double[2048];
    private static int nodes;                    // скільки вузлів уже пораховано

    // події ручного вітру: {тік, швидкість (блоків/тік) або -1 для авто, швидкість на момент події}
    private static final List<double[]> EVENTS = new ArrayList<>();

    private static double curTime;               // поточний час (з часткою тіка)
    private static double boost;                 // 0..1: місцеве підсилення під суперкоміркою
    private static double torX;                  // вітер торнадо біля гравця (блоків за тік), плавно
    private static double torZ;

    private Wind() {}

    // ----------------------------------------------------------------------------------- детермінована частина

    private static double natural(double t) {
        double base = CloudConfig.WIND_SPEED.get();
        float n = CloudRenderer.noise3(0.5f, 0.5f, (float) t * 0.00006f, 41);
        return base * (0.3 + 2.7 * Storms.smooth01((n - 0.15f) / 0.7f));
    }

    private static double speedAt(double t) {
        for (int i = EVENTS.size() - 1; i >= 0; i--) {
            double[] e = EVENTS.get(i);
            if (e[0] <= t) {
                double target = e[1] >= 0.0 ? e[1] : natural(t);
                double k = Storms.smooth01((float) ((t - e[0]) / 300.0));
                return e[2] + (target - e[2]) * k;
            }
        }
        return natural(t);
    }

    private static double angleAt(double t) {
        float a = CloudRenderer.noise3(0.5f, 0.5f, (float) t * 0.00003f, 43);
        return (a - 0.5f) * 2.4;
    }

    private static void ensure(int k) {
        if (nodes == 0) {
            nodeVX[0] = Math.cos(angleAt(0.0)) * speedAt(0.0);
            nodeVZ[0] = Math.sin(angleAt(0.0)) * speedAt(0.0);
            cumX[0] = 0.0;
            cumZ[0] = 0.0;
            nodes = 1;
        }
        while (nodes <= k) {
            if (nodes >= nodeVX.length) {
                int n = nodeVX.length * 2;
                nodeVX = java.util.Arrays.copyOf(nodeVX, n);
                nodeVZ = java.util.Arrays.copyOf(nodeVZ, n);
                cumX = java.util.Arrays.copyOf(cumX, n);
                cumZ = java.util.Arrays.copyOf(cumZ, n);
            }
            double t = (double) nodes * STEP;
            double sp = speedAt(t);
            double an = angleAt(t);
            nodeVX[nodes] = Math.cos(an) * sp;
            nodeVZ[nodes] = Math.sin(an) * sp;
            cumX[nodes] = cumX[nodes - 1] + STEP * 0.5 * (nodeVX[nodes - 1] + nodeVX[nodes]);
            cumZ[nodes] = cumZ[nodes - 1] + STEP * 0.5 * (nodeVZ[nodes - 1] + nodeVZ[nodes]);
            nodes++;
        }
    }

    /** Зсув хмар по X у момент гри t (в тіках, може бути дробовим). Однаковий у всіх клієнтів. */
    public static double offsetX(double t) {
        return offset(t, true);
    }

    public static double offsetZ(double t) {
        return offset(t, false);
    }

    private static double offset(double t, boolean xAxis) {
        if (t < 0.0) t = 0.0;
        int k = (int) (t / STEP);
        if (k > 6_000_000) k = 6_000_000;   // запобіжник: ~4 доби реального часу гри
        ensure(k + 1);
        double f = t - (double) k * STEP;
        double[] cum = xAxis ? cumX : cumZ;
        double[] v = xAxis ? nodeVX : nodeVZ;
        return cum[k] + f * v[k] + 0.5 * (v[k + 1] - v[k]) / STEP * f * f;
    }

    private static double velocity(double t, boolean xAxis) {
        if (t < 0.0) t = 0.0;
        int k = (int) (t / STEP);
        ensure(k + 1);
        double f = (t - (double) k * STEP) / STEP;
        double[] v = xAxis ? nodeVX : nodeVZ;
        return v[k] + (v[k + 1] - v[k]) * f;
    }

    /** Подія ручного вітру: speed блоків за тік (або менше 0 = авто) з моменту tick. Однакова в усіх. */
    public static void addEvent(long tick, double speed) {
        double t = tick;
        if (!EVENTS.isEmpty()) t = Math.max(t, EVENTS.get(EVENTS.size() - 1)[0]);
        double prev = speedAt(t);
        EVENTS.add(new double[] {t, speed < 0.0 ? -1.0 : speed, prev});
        if (EVENTS.size() > 64) EVENTS.remove(0);   // найстаріші події забуваємо: зсув до них уже "застиг" у кеші
        int keep = (int) (t / STEP) + 1;
        if (nodes > keep) nodes = keep;
    }

    /** Новий світ або вихід із сервера: забути ручні події й кеш. */
    public static void resetWorld() {
        EVENTS.clear();
        nodes = 0;
        torX = 0.0;
        torZ = 0.0;
        boost = 0.0;
    }

    // ----------------------------------------------------------------------------------- решта

    /** Бажане підсилення вітру в точці камери; змінюється плавно. */
    public static void setBoost(double target) {
        boost += (target - boost) * 0.05;
    }

    /** Швидкість вітру біля гравця з урахуванням підсилення (блоків за тік). */
    public static double localX() {
        double vx = velX();
        double vz = velZ();
        double len = Math.sqrt(vx * vx + vz * vz);
        double dx = len > 1.0e-6 ? vx / len : 1.0;
        return vx * (1.0 + 2.0 * boost) + dx * 0.22 * boost + torX;
    }

    public static double localZ() {
        double vx = velX();
        double vz = velZ();
        double len = Math.sqrt(vx * vx + vz * vz);
        double dz = len > 1.0e-6 ? vz / len : 0.0;
        return vz * (1.0 + 2.0 * boost) + dz * 0.22 * boost + torZ;
    }

    /** Вітер торнадо: напрямок залежить від положення гравця відносно воронки. */
    public static void setTornado(double x, double z) {
        torX += (x - torX) * 0.06;
        torZ += (z - torZ) * 0.06;
    }

    /** Лишено для сумісності: хмари більше не гальмують біля торнадо. */
    public static void setSlow(double target) {}

    public static double boost() {
        return boost;
    }

    /** Просуває час вітру до поточного тіка гри. Викликати раз на кадр. */
    public static void update(long gameTime) {
        curTime = gameTime;
    }

    /** Зсув хмар по X з урахуванням частини тіка. */
    public static double x(float partial) {
        return offsetX(curTime + partial);
    }

    public static double z(float partial) {
        return offsetZ(curTime + partial);
    }

    /** Швидкість вітру (блоків за тік) у момент гри t. */
    public static double velXAt(double t) {
        return velocity(t, true);
    }

    public static double velZAt(double t) {
        return velocity(t, false);
    }

    public static double velX() {
        return velocity(curTime, true);
    }

    public static double velZ() {
        return velocity(curTime, false);
    }

    /** Поточна швидкість у блоках за тік. */
    public static double speed() {
        double vx = velX();
        double vz = velZ();
        return Math.sqrt(vx * vx + vz * vz);
    }

    public static boolean isAuto() {
        return EVENTS.isEmpty() || EVENTS.get(EVENTS.size() - 1)[1] < 0.0;
    }
}
