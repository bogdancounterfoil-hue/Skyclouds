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
        if (mode == 1) mega(level, sp, rng);
        else regular(level, sp, rng, true);
    }

    private static void run(ServerLevel level, long day) {
        long seed = level.getSeed();
        long w = Math.floorDiv(day, 15L);
        long guaranteedDay = w * 15L + new Random(seed ^ (w * 0x2545F4914F6CDD1DL)).nextInt(15);
        Random rng = new Random(seed * 31L + day * 0x9E3779B97F4A7C15L);

        List<ServerPlayer> ps = new ArrayList<>();
        for (Player p : level.players()) {
            if (p instanceof ServerPlayer sp && !sp.isSpectator()) ps.add(sp);
        }
        if (day == guaranteedDay) pending = true;
        if (ps.isEmpty()) return;
        ServerPlayer target = ps.get(rng.nextInt(ps.size()));

        if (day > 0 && day % 50L == 0L && rng.nextDouble() < 0.70) {
            mega(level, target, rng);
            pending = false;
            return;
        }
        if (pending) {
            pending = false;
            regular(level, target, rng, true);
            return;
        }
        if (rng.nextDouble() < 0.06) regular(level, target, rng, false);
    }

    // ------------------------------------------------------------------ події

    /** Звичайна подія: шквал, суперкомірка (з випадковим шансом на торнадо) або суперкомірка з гарантованим торнадо. */
    private static void regular(ServerLevel level, ServerPlayer sp, Random rng, boolean guaranteed) {
        double px = sp.getX();
        double pz = sp.getZ();
        float clim = Climate.tornadoFactor(level, px, pz);
        double wTornado = 0.38 * clim * (guaranteed ? 1.0 : 0.6);
        double wSuper = 0.24;
        double wSquall = 0.38 * (0.6 + 0.4 * (1.0 - Math.min(1.0, clim)));
        double u = rng.nextDouble() * (wTornado + wSuper + wSquall);
        double[] t = scatter(px, pz, rng);
        double dir = rng.nextDouble() * Math.PI * 2.0;
        long tick = level.getGameTime();
        if (u < wTornado) {
            tornado(tick, t, dir, pickEf(rng, clim), pickType(rng));
        } else if (u < wTornado + wSuper) {
            if (rng.nextDouble() < 0.35 * Math.min(1.0, clim + 0.2)) {
                tornado(tick, t, dir, pickEf(rng, clim), pickType(rng));
            } else {
                double d = distance(tick, 6000.0);
                double sx = t[0] - Math.cos(dir) * d;
                double sz = t[1] - Math.sin(dir) * d;
                int id = ServerSide.spawn(tick, 1, 0, sx, sz, 0.0, 0.0);
                ServerSide.aimStorm(tick, t[0], t[1], id);
            }
        } else {
            int stage = rng.nextDouble() < 0.6 ? 2 : 3;
            double d = distance(tick, 6000.0);
            double sx = t[0] - Math.cos(dir) * d;
            double sz = t[1] - Math.sin(dir) * d;
            int id = ServerSide.spawn(tick, 3, stage, sx, sz, Math.cos(dir), Math.sin(dir));
            ServerSide.aimStorm(tick, t[0], t[1], id);
        }
    }

    /** Рідкісний великий клин: EF5, а іноді сильніший за шкалу (до ~300 миль/год). */
    private static void mega(ServerLevel level, ServerPlayer sp, Random rng) {
        double[] t = scatter(sp.getX(), sp.getZ(), rng);
        tornado(level.getGameTime(), t, rng.nextDouble() * Math.PI * 2.0, rng.nextDouble() < 0.45 ? 6 : 5, 3);   // 6 тут: EF5+ з високою силою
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
