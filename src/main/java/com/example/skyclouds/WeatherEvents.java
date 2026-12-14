package com.example.skyclouds;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Погода за розкладом (серверна). На початку кожної ігрової доби:
 *  - раз на 15 діб гарантовано щось відбувається (шквал, суперкомірка, суперкомірка з торнадо), день у вікні випадковий;
 *  - кожного дня ще невеликий шанс на додаткову подію;
 *  - на 50-й, 100-й, 150-й... добі великий (не 100%) шанс на рідкісний великий клин EF5 і вище (до ~300 миль/год).
 * Усе залежить лише від номера доби й зерна світу, тож після перезапуску розклад той самий, а зберігати нічого не треба.
 * Подія з'являється за ~1000-1500 блоків від гравця й іде на його місце на початок доби з розкидом 20-50 блоків.
 */
final class WeatherEvents {
    private WeatherEvents() {}

    private static MinecraftServer lastServer;
    private static long lastDay = Long.MIN_VALUE;
    private static boolean pending;       // гарантована подія є, а гравців не було

    static void tick(ServerLevel level) {
        MinecraftServer srv = level.getServer();
        long dt = level.getDayTime();
        long day = Math.floorDiv(dt, 24000L);
        long tod = Math.floorMod(dt, 24000L);
        if (srv != lastServer) {
            lastServer = srv;
            lastDay = tod < 3000L ? day - 1 : day;     // увійшли вранці: поточну добу ще обробимо
            pending = false;
        }
        if (day == lastDay) return;
        boolean forward = day > lastDay;
        lastDay = day;
        if (!forward) return;
        run(level, day);
    }

    static void force(ServerPlayer sp, int mode) {
        ServerLevel level = sp.serverLevel();
        Random rng = new Random(System.nanoTime());
        float clim = Climate.tornadoFactor(level, sp.getX(), sp.getZ());
        Plan p = mode == 1 ? planMega(rng, sp.getX(), sp.getZ()) : planRegular(rng, sp.getX(), sp.getZ(), clim, true);
        execute(level, p);
    }

    private static void run(ServerLevel level, long day) {
        List<ServerPlayer> ps = new ArrayList<>();
        for (Player p : level.players()) {
            if (p instanceof ServerPlayer sp && !sp.isSpectator()) ps.add(sp);
        }
        long w = Math.floorDiv(day, 15L);
        if (day == guaranteedDay(level.getSeed(), w)) pending = true;
        if (ps.isEmpty()) return;
        Plan plan = dayPlan(level.getSeed(), day, ps.size(), pending,
                i -> new double[] {ps.get(i).getX(), ps.get(i).getZ()},
                (x, z) -> Climate.tornadoFactor(level, x, z));
        pending = false;
        if (plan != null) execute(level, plan);
    }

    // ------------------------------------------------------------------ план доби

    /** Заплановане: kind 0 торнадо, 1 суперкомірка без торнадо, 2 шквал, 3 великий клин. */
    record Plan(int kind, int ef, int type, int stage, double tx, double tz, double dir) {}

    static long guaranteedDay(long seed, long w) {
        return w * 15L + new Random(seed ^ (w * 0x2545F4914F6CDD1DL)).nextInt(15);
    }

    /**
     * Що станеться в цю добу: null або план. Один і той самий код рахує і справжню подію, і прогноз,
     * тож вони завжди збігаються. {@code pending}: гарантована подія з минулих діб ще не відбулась.
     */
    static Plan dayPlan(long seed, long day, int players, boolean pending, java.util.function.IntFunction<double[]> posOf,
            java.util.function.DoubleBinaryOperator climOf) {
        long w = Math.floorDiv(day, 15L);
        boolean pend = pending || day == guaranteedDay(seed, w);
        Random rng = new Random(seed * 31L + day * 0x9E3779B97F4A7C15L);
        double[] pos = posOf.apply(rng.nextInt(Math.max(1, players)));
        if (day > 0 && day % 50L == 0L && rng.nextDouble() < 0.70) return planMega(rng, pos[0], pos[1]);
        if (pend) return planRegular(rng, pos[0], pos[1], (float) climOf.applyAsDouble(pos[0], pos[1]), true);
        if (rng.nextDouble() < 0.06) {
            return planRegular(rng, pos[0], pos[1], (float) climOf.applyAsDouble(pos[0], pos[1]), false);
        }
        return null;
    }

    // ------------------------------------------------------------------ події

    /** Звичайна подія: шквал, суперкомірка (з випадковим шансом на торнадо) або суперкомірка з гарантованим торнадо. */
    private static Plan planRegular(Random rng, double px, double pz, float clim, boolean guaranteed) {
        double wTornado = 0.38 * clim * (guaranteed ? 1.0 : 0.6);
        double wSuper = 0.24;
        double wSquall = 0.38 * (0.6 + 0.4 * (1.0 - Math.min(1.0, clim)));
        double u = rng.nextDouble() * (wTornado + wSuper + wSquall);
        double[] t = scatter(px, pz, rng);
        double dir = rng.nextDouble() * Math.PI * 2.0;
        if (u < wTornado) {
            return new Plan(0, pickEf(rng, clim), pickType(rng), 0, t[0], t[1], dir);
        } else if (u < wTornado + wSuper) {
            if (rng.nextDouble() < 0.35 * Math.min(1.0, clim + 0.2)) {
                return new Plan(0, pickEf(rng, clim), pickType(rng), 0, t[0], t[1], dir);
            }
            return new Plan(1, 0, 0, 0, t[0], t[1], dir);
        }
        return new Plan(2, 0, 0, rng.nextDouble() < 0.6 ? 2 : 3, t[0], t[1], dir);
    }

    /** Рідкісний великий клин: EF5, а іноді сильніший за шкалу (до ~300 миль/год). */
    private static Plan planMega(Random rng, double px, double pz) {
        double[] t = scatter(px, pz, rng);
        double dir = rng.nextDouble() * Math.PI * 2.0;
        return new Plan(3, rng.nextDouble() < 0.45 ? 6 : 5, 3, 0, t[0], t[1], dir);
    }

    private static void execute(ServerLevel level, Plan p) {
        long tick = level.getGameTime();
        double[] t = {p.tx(), p.tz()};
        double dir = p.dir();
        switch (p.kind()) {
            case 0, 3 -> tornado(tick, t, dir, p.ef(), p.type());
            case 1 -> {
                double d = distance(tick, 6000.0);
                int id = ServerSide.spawn(tick, 1, 0, t[0] - Math.cos(dir) * d, t[1] - Math.sin(dir) * d, 0.0, 0.0);
                ServerSide.aimStorm(tick, t[0], t[1], id);
            }
            default -> {
                double d = distance(tick, 6000.0);
                int id = ServerSide.spawn(tick, 3, p.stage(), t[0] - Math.cos(dir) * d, t[1] - Math.sin(dir) * d,
                        Math.cos(dir), Math.sin(dir));
                ServerSide.aimStorm(tick, t[0], t[1], id);
            }
        }
    }

    private static void tornado(long tick, double[] target, double dir, int ef, int type) {
        // відстань така, щоб торнадо дійшло, коли вже повністю сформоване (~7 хвилин при будь-якому вітрі)
        double d = distance(tick, 8500.0) + 400.0;
        double sx = target[0] - Math.cos(dir) * d;
        double sz = target[1] - Math.sin(dir) * d;
        int id = ServerSide.spawn(tick, 2, ef + 10 * type, sx, sz, target[0], target[1]);
        ServerSide.aimStorm(tick, target[0], target[1], id);
    }

    /** Скільки блоків шторм має пройти за ticks тіків при природній швидкості (вітер сильніший: далі). */
    private static double distance(long tick, double ticks) {
        double v = Math.max(0.15, Math.hypot(Wind.velXAt(tick), Wind.velZAt(tick)));
        return Math.max(1200.0, Math.min(6000.0, v * ticks));
    }

    /** Точка в радіусі 20-50 блоків від гравця. */
    private static double[] scatter(double px, double pz, Random rng) {
        double a = rng.nextDouble() * Math.PI * 2.0;
        double r = 20.0 + rng.nextDouble() * 30.0;
        return new double[] {px + Math.cos(a) * r, pz + Math.sin(a) * r};
    }

    private static int pickEf(Random rng, float clim) {
        double u = rng.nextDouble();
        int ef = u < 0.30 ? 0 : (u < 0.60 ? 1 : (u < 0.80 ? 2 : (u < 0.92 ? 3 : (u < 0.98 ? 4 : 5))));
        if (clim < 0.4f && ef > 0) ef--;     // у холодному кліматі слабше
        return ef;
    }

    /** Вид: канат, конус, труба, клин, хобот, сегментований; клин рідше за решту. */
    private static int pickType(Random rng) {
        double u = rng.nextDouble();
        return u < 0.22 ? 0 : (u < 0.42 ? 1 : (u < 0.60 ? 2 : (u < 0.72 ? 3 : (u < 0.86 ? 4 : 5))));
    }
}
