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
    static void fall(ServerLevel level, double x, double z, float inten, float heavy) {
        if (inten < 0.05f) return;
        long dayTime = level.getDayTime();
        float winter = GameCalendar.winterness(dayTime);
        // максимальна глибина заметів у шарах: узимку під час бурі до ~7 блоків, влітку 1-2 шари
        int cap = winter > 0.3f ? (int) (6.0f + 50.0f * winter * (0.3f + 0.7f * Math.max(inten, heavy))) : 2;
        int tries = 6 + (int) (inten * 20.0f + heavy * 20.0f);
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

    /** Скільки шарів снігу має лежати всюди за календарем (0 = ні, 1..3). Сніг більших заметів приносять бурі (fall). */
    static int baseLayers(float winter) {
        return winter > 0.92f ? 3 : (winter > 0.75f ? 2 : (winter > 0.45f ? 1 : 0));
    }

    /**
     * Сезонний сніг в одній колонці будь-якого завантаженого чанка, а не тільки біля гравця:
     * взимку землю вкриває базовий шар, навесні й влітку замети тануть до цільової глибини.
     * settle = true: довести колонку до сезонного стану одразу (чанк щойно завантажився), інакше зробити один крок.
     */
    static void column(ServerLevel level, int x, int z, float winter, boolean settle) {
        int target = baseLayers(winter);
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
