package com.example.skyclouds;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;

/**
 * Сезонний стан усього завантаженого світу, а не лише околиць гравця: сніг і лід (і їх танення) обробляються у
 * всіх завантажених чанках. Щойно чанк завантажується, його колонки доводяться до сезонного стану одразу
 * (щоб, переїхавши на інше місце, гравець не бачив там "літо"), далі стан підтримується випадковою вибіркою по чанках.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID)
public final class ServerSeason {
    private static final java.util.Random RND = new java.util.Random();
    private static final ArrayList<Long> LOADED = new ArrayList<>();
    private static final HashSet<Long> LOADED_SET = new HashSet<>();
    private static final ArrayDeque<Long> SETTLE = new ArrayDeque<>();
    private static int tickN;
    private static long lastDay = Long.MIN_VALUE;

    private ServerSeason() {}

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel sl) || sl.dimension() != Level.OVERWORLD) return;
        long p = event.getChunk().getPos().toLong();
        if (LOADED_SET.add(p)) {
            LOADED.add(p);
            SETTLE.add(p);
        }
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel sl) || sl.dimension() != Level.OVERWORLD) return;
        Long p = event.getChunk().getPos().toLong();
        if (LOADED_SET.remove(p)) {
            LOADED.remove(p);
            SETTLE.remove(p);
        }
    }

    @SubscribeEvent
    public static void onStopped(ServerStoppedEvent event) {
        LOADED.clear();
        LOADED_SET.clear();
        SETTLE.clear();
    }

    static void tick(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return;
        tickN++;
        long dayTime = level.getDayTime();
        // дату стрибком змінили: усі завантажені чанки доводимо до нового сезону (сніг тане, лід зникає)
        if (lastDay != Long.MIN_VALUE && Math.abs(dayTime - lastDay) > 2000L) {
            SETTLE.clear();
            for (Long c : LOADED) SETTLE.add(c);
        }
        lastDay = dayTime;
        float winter = GameCalendar.winterness(dayTime);
        float reach = ServerIce.reach(dayTime);
        boolean cool = ServerIce.cooling(dayTime);

        // 1) нові чанки: довести до сезонного стану (по одному раз на 2 тіки)
        if (tickN % 2 == 0 || SETTLE.size() > 8) {
            Long p = SETTLE.poll();
            if (p != null) settle(level, new ChunkPos(p), winter, reach, cool);
        }
        // 2) уже завантажений світ: випадкові колонки в усіх чанках
        if (LOADED.isEmpty()) return;
        int chunks = Math.min(LOADED.size(), 4);
        float[] cached = {-1.0f};
        for (int i = 0; i < chunks; i++) {
            ChunkPos cp = new ChunkPos(LOADED.get(RND.nextInt(LOADED.size())));
            if (level.getChunkSource().getChunkNow(cp.x, cp.z) == null) continue;
            for (int k = 0; k < 6; k++) {
                int x = cp.getMinBlockX() + RND.nextInt(16);
                int z = cp.getMinBlockZ() + RND.nextInt(16);
                if (WorldConfig.SEASONAL_SNOW.get()) ServerSnow.column(level, x, z, winter, false);
                cached[0] = -1.0f;
                if (WorldConfig.FREEZING_WATER.get()) ServerIce.column(level, x, z, reach, cool, cached);
                if (WorldConfig.DROUGHT.get()) ServerDrought.column(level, x, z, dayTime);
            }
        }
    }

    private static void settle(ServerLevel level, ChunkPos cp, float winter, float reach, boolean cool) {
        LevelChunk ch = level.getChunkSource().getChunkNow(cp.x, cp.z);
        if (ch == null) return;
        float[] cached = {-1.0f};
        for (int bx = 0; bx < 16; bx += 2) {
            for (int bz = 0; bz < 16; bz += 2) {
                cached[0] = -1.0f;   // відстань до берега ділимо на ділянку 2x2
                for (int dx = 0; dx < 2; dx++) {
                    for (int dz = 0; dz < 2; dz++) {
                        int x = cp.getMinBlockX() + bx + dx;
                        int z = cp.getMinBlockZ() + bz + dz;
                        if (WorldConfig.SEASONAL_SNOW.get()) ServerSnow.column(level, x, z, winter, true);
                    }
                }
            }
        }
    }
}
