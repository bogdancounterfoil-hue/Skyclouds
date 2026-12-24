package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * Лісові пожежі: відомі вогнища (до 160) розповзаються за вітром. Швидкість залежить від сили вітру й посухи,
 * вологий ґрунт (дощ) пригнічує. У сильний вітер і посуху вогонь кидає іскри на 6-14 блоків. Лише завантажені чанки.
 */
final class ServerWildfire {
    private static final java.util.Random RND = new java.util.Random();
    private static final int MAX_FRONTS = 160;
    private static final List<BlockPos> FRONTS = new ArrayList<>();
    // останній вітер біля кожного гравця: {x, z, ux, uz, s, час}
    private static final HashMap<UUID, double[]> WIND = new HashMap<>();

    private ServerWildfire() {}

    static void add(BlockPos pos) {
        if (FRONTS.size() >= MAX_FRONTS) return;
        if (!FRONTS.contains(pos)) FRONTS.add(pos.immutable());
    }

    static void wind(UUID id, double x, double z, double ux, double uz, double s, long now) {
        WIND.put(id, new double[] {x, z, ux, uz, s, now});
    }

    static void tick(ServerLevel level) {
        if (!WorldConfig.WILDFIRES.get()) {
            FRONTS.clear();
            return;
        }
        long now = level.getGameTime();
        if (now % 8L != 0L || FRONTS.isEmpty()) return;
        if (!level.getGameRules().getBoolean(GameRules.RULE_DOFIRETICK)) return;
        WIND.values().removeIf(w -> now - (long) w[5] > 200L);
        int budget = 24;
        Iterator<BlockPos> it = FRONTS.iterator();
        List<BlockPos> born = new ArrayList<>();
        while (it.hasNext() && budget-- > 0) {
            BlockPos f = it.next();
            if (!level.hasChunkAt(f) || !level.getBlockState(f).is(Blocks.FIRE)) {
                it.remove();
                continue;
            }
            double ux = 0.0, uz = 0.0, s = 0.0, best = 300.0 * 300.0;
            for (double[] w : WIND.values()) {
                double dx = w[0] - f.getX(), dz = w[1] - f.getZ();
                double d2 = dx * dx + dz * dz;
                if (d2 < best) {
                    best = d2;
                    ux = w[2];
                    uz = w[3];
                    s = w[4];
                }
            }
            float dry = Drought.at(level.getDayTime(), f.getX(), f.getZ());
            float wet = ServerDrought.wetness(f.getX(), f.getZ(), now);
            if (wet > 0.5f) continue;
            // у штиль вогонь повзе повільно й у випадковий бік
            if (s < 0.03) {
                double a = RND.nextDouble() * Math.PI * 2.0;
                ux = Math.cos(a);
                uz = Math.sin(a);
            }
            float chance = (float) Math.min(0.75, 0.10 + s * 3.5) * (0.45f + 1.1f * dry) * (1.0f - 1.2f * wet);
            if (RND.nextFloat() > chance) continue;
            int reach = 1 + RND.nextInt(2 + (int) Math.min(4, s * 25.0));
            boolean ember = s > 0.12 && dry > 0.35f && RND.nextFloat() < 0.10f * dry;
            if (ember) reach = 6 + RND.nextInt(9);
            BlockPos t = f.offset((int) Math.round(ux * reach) + RND.nextInt(3) - 1, RND.nextInt(3) - 1,
                    (int) Math.round(uz * reach) + RND.nextInt(3) - 1);
            if (!level.hasChunkAt(t) || !level.getBlockState(t).isAir()) continue;
            if (!Blocks.FIRE.defaultBlockState().canSurvive(level, t)) continue;
            boolean fuel = level.getBlockState(t.below()).isFlammable(level, t.below(), Direction.UP);
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (fuel) break;
                BlockPos n = t.relative(d);
                fuel = level.getBlockState(n).isFlammable(level, n, d.getOpposite());
            }
            if (!fuel) continue;
            level.setBlockAndUpdate(t, Blocks.FIRE.defaultBlockState());
            born.add(t);
        }
        for (BlockPos b : born) add(b);
    }
}
