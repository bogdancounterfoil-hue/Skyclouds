package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Серверна частина піщаної бурі: сліпота й сповільнення просто неба та наметений пісок (до 2 блоків) біля гравця.
 * Намети запам'ятовуються й розвіюються за хвилину-дві після бурі; природний пісок пустелі не чіпаємо.
 */
final class ServerSand {
    private static final java.util.Random RND = new java.util.Random();
    private static final Map<ResourceKey<Level>, Set<Long>> PLACED = new HashMap<>();
    private static final Map<ResourceKey<Level>, Long> LAST = new HashMap<>();
    private static int tickCounter;

    private ServerSand() {}

    static void hit(ServerPlayer sp, float inten, boolean exposed) {
        ServerLevel level = sp.serverLevel();
        inten = Math.max(0.0f, Math.min(1.0f, inten));
        if (exposed && inten > 0.12f) {
            sp.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, inten > 0.6f ? 2 : 1, false, false));
            if (inten > 0.45f) sp.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 60, 0, false, false));
        }
        if (WorldConfig.SAND_DRIFTS.get()) bury(level, sp.getX(), sp.getZ(), inten);
    }

    private static void bury(ServerLevel level, double x, double z, float inten) {
        if (inten < 0.15f) return;
        LAST.put(level.dimension(), level.getGameTime());
        Set<Long> placed = PLACED.computeIfAbsent(level.dimension(), k -> new HashSet<>());
        if (placed.size() > 20000) return;
        int cap = inten > 0.6f ? 2 : 1;
        int tries = 4 + (int) (inten * 14.0f);
        for (int k = 0; k < tries; k++) {
            int bx = (int) Math.floor(x + (RND.nextDouble() - 0.5) * 90.0);
            int bz = (int) Math.floor(z + (RND.nextDouble() - 0.5) * 90.0);
            if (!level.hasChunkAt(new BlockPos(bx, 64, bz))) continue;
            int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
            BlockPos pos = new BlockPos(bx, h, bz);
            BlockPos below = pos.below();
            if (!level.getBlockState(pos).isAir()) continue;
            if (!level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)) continue;
            // не вище cap наметених блоків поспіль
            int count = 0;
            BlockPos q = below;
            while (count <= cap && placed.contains(q.asLong())) {
                count++;
                q = q.below();
            }
            if (count >= cap) continue;
            level.setBlock(pos, Blocks.SAND.defaultBlockState(), 3);
            placed.add(pos.asLong());
        }
    }

    /** Розвіювання: коли бурі давно немає, наметений пісок поступово зникає. */
    static void tick(ServerLevel level) {
        if (++tickCounter % 100 != 0) return;
        Set<Long> placed = PLACED.get(level.dimension());
        if (placed == null || placed.isEmpty()) return;
        Long last = LAST.get(level.dimension());
        if (last != null && level.getGameTime() - last < 1500L) return;
        int removed = 0;
        for (Iterator<Long> it = placed.iterator(); it.hasNext() && removed < 60; ) {
            long l = it.next();
            BlockPos p = BlockPos.of(l);
            if (level.hasChunkAt(p) && level.getBlockState(p).is(Blocks.SAND)) {
                level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
            }
            it.remove();
            removed++;
        }
    }
}
