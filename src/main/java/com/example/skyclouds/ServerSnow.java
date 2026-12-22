package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Сніг на сервері: клієнт звітує, що тут іде сніг (сервер штормів не знає), а сервер насипає шари біля гравця.
 * Взимку замети можуть вирости на кілька блоків, влітку випадає лише тонкий шар, і він швидко тане.
 * Танення йде за календарем і не чіпає сніг у справді холодних біомах (там він лежить як у ванілі).
 */
final class ServerSnow {
    private static final java.util.Random RND = new java.util.Random();

    private ServerSnow() {}

    /** Скільки шарів (1/8 блока) уже лежить стовпчиком під позицією, рахуючи вниз. */
    private static int depth(ServerLevel level, BlockPos top) {
        int layers = 0;
        BlockPos.MutableBlockPos m = top.mutable();
        for (int i = 0; i < 80; i++) {
            BlockState st = level.getBlockState(m);
            if (st.is(Blocks.SNOW)) layers += st.getValue(SnowLayerBlock.LAYERS);
            else if (st.is(Blocks.SNOW_BLOCK)) layers += 8;
            else break;
            m.move(0, -1, 0);
        }
        return layers;
    }

    /** Сніг іде біля (x, z) із силою inten і бурею heavy. */
    // ігровий час останнього звіту про справжній снігопад: без нього сезонний покрив не росте
    static long lastFall = Long.MIN_VALUE / 2;

    static void fall(ServerLevel level, double x, double z, float inten, float heavy) {
        if (inten < 0.05f) return;
        lastFall = level.getGameTime();
        long dayTime = level.getDayTime();
        float winter = GameCalendar.winterness(dayTime);
        // максимальна глибина заметів у шарах: узимку під час бурі до ~7 блоків, влітку 1-2 шари
        float storm = Math.max(inten, heavy);
        // межа глибини в шарах: у сильну бурю до ~10 блоків, у кожної колонки своя (горби й замети)
        int baseCap = winter > 0.3f ? (int) (6.0f + 70.0f * winter * (0.2f + 0.8f * storm)) : 2;
        // скільки спроб покласти шар за звіт (раз на 2 с): сильна буря засипає будинок за кілька хвилин
        int tries = 20 + (int) (inten * 160.0f + heavy * 900.0f * Math.min(1.0f, winter * 1.3f));
        for (int k = 0; k < tries; k++) {
            int bx = (int) Math.floor(x + (RND.nextDouble() - 0.5) * 90.0);
            int bz = (int) Math.floor(z + (RND.nextDouble() - 0.5) * 90.0);
            BlockPos probe = new BlockPos(bx, 64, bz);
            if (!level.hasChunkAt(probe)) continue;
            int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
            BlockPos pos = new BlockPos(bx, h, bz);
            if (level.getBlockState(pos).is(Blocks.SNOW)) pos = pos.above();
            BlockPos below = pos.below();
            BlockState bs = level.getBlockState(below);
            if (!level.getBlockState(pos).isAir()) continue;
            if (level.getBlockState(below).getFluidState().isSource()) continue;
            int cap = Math.max(1, Math.round(baseCap * (0.35f + 1.3f * patch(bx, bz))));
            if (depth(level, below) >= cap) continue;
            if (bs.is(Blocks.SNOW)) {
                int l = bs.getValue(SnowLayerBlock.LAYERS);
                level.setBlock(below, l >= 7 ? Blocks.SNOW_BLOCK.defaultBlockState()
                        : bs.setValue(SnowLayerBlock.LAYERS, l + 1), 3);
            } else {
                BlockState layer = Blocks.SNOW.defaultBlockState();
                if (layer.canSurvive(level, pos)) level.setBlock(pos, layer, 3);
            }
        }
    }

    private static float hash2(int x, int z, int salt) {
        int h = x * 374761393 + z * 668265263 + salt * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    /** Гладкий шум 0..1 по землі (вузли через ~5 блоків): снігові горби й западини, а не рівна плита. */
    static float patch(int x, int z) {
        float fx = x / 5.0f;
        float fz = z / 5.0f;
        int ix = (int) Math.floor(fx);
        int iz = (int) Math.floor(fz);
        float tx = fx - ix;
        float tz = fz - iz;
        tx = tx * tx * (3.0f - 2.0f * tx);
        tz = tz * tz * (3.0f - 2.0f * tz);
        float a = hash2(ix, iz, 1) + (hash2(ix + 1, iz, 1) - hash2(ix, iz, 1)) * tx;
        float b = hash2(ix, iz + 1, 1) + (hash2(ix + 1, iz + 1, 1) - hash2(ix, iz + 1, 1)) * tx;
        return a + (b - a) * tz;
    }

    /** Скільки шарів (1/8 блока) лежить у цій колонці за календарем: десь 1, десь 2, 3 або 5. */
    static int baseLayers(float winter, int x, int z) {
        float b = winter > 0.92f ? 3.0f : (winter > 0.75f ? 2.0f : (winter > 0.45f ? 1.0f : 0.0f));
        if (b <= 0.0f) return 0;
        return Math.max(0, Math.round(b * (0.3f + 1.7f * patch(x, z))));
    }

    /**
     * Сезонний сніг в одній колонці будь-якого завантаженого чанка, а не тільки біля гравця:
     * взимку землю вкриває базовий шар, навесні й влітку замети тануть до цільової глибини.
     * settle = true: довести колонку до сезонного стану одразу (чанк щойно завантажився), інакше зробити один крок.
     */
    static void column(ServerLevel level, int x, int z, float winter, boolean settle) {
        int target = baseLayers(winter, x, z);
        float melt = Math.max(0.0f, 1.0f - winter * 1.5f);
        int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        BlockPos pos = new BlockPos(x, h, z);
        // однослойний сніг не має колізії й не рахується висотою: піднімаємося над ним
        if (level.getBlockState(pos).is(Blocks.SNOW)) pos = pos.above();
        BlockPos top = pos.below();
        BlockState topState = level.getBlockState(top);
        BlockState above = level.getBlockState(pos);
        // тепле біоми (пустеля, савана, джунглі) сніжного покриву не мають
        if (level.getBiome(pos).value().getBaseTemperature() >= 0.9f) return;
        int have = depth(level, top);
        if (have < target) {
            // сніг не з'являється з нізвідки: покрив росте лише поки десь у світі йде справжній снігопад
            if (settle || level.getGameTime() - lastFall > 4800L) return;
            if (!above.isAir() || topState.getFluidState().isSource()) return;
            if (topState.is(Blocks.SNOW) || topState.is(Blocks.SNOW_BLOCK)) {
                if (topState.is(Blocks.SNOW)) {
                    int l = topState.getValue(SnowLayerBlock.LAYERS);
                    level.setBlock(top, l >= 7 ? Blocks.SNOW_BLOCK.defaultBlockState()
                            : topState.setValue(SnowLayerBlock.LAYERS, Math.min(7, settle ? Math.max(l, target) : l + 1)), 3);
                }
                return;
            }
            BlockState layer = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, settle ? target : 1);
            if (layer.canSurvive(level, pos)) level.setBlock(pos, layer, 3);
        } else if (have > target) {
            if (level.getBiome(top).value().coldEnoughToSnow(top)) return;   // справжня зимова місцевість: лежить як у ванілі
            if (!settle && RND.nextFloat() > melt) return;
            int steps = settle ? 16 : 1;
            for (int i = 0; i < steps && depth(level, top) > target; i++) {
                int h2 = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                BlockPos t = new BlockPos(x, h2 - 1, z);
                BlockState st = level.getBlockState(t);
                if (st.is(Blocks.SNOW)) {
                    int l = st.getValue(SnowLayerBlock.LAYERS);
                    int cap2 = depth(level, t) - target;
                    int drop = settle ? Math.min(l, cap2) : 1;
                    level.setBlock(t, l - drop <= 0 ? Blocks.AIR.defaultBlockState()
                            : st.setValue(SnowLayerBlock.LAYERS, l - drop), 3);
                } else if (st.is(Blocks.SNOW_BLOCK)) {
                    level.setBlock(t, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 7), 3);
                } else {
                    break;
                }
            }
        }
    }
}
