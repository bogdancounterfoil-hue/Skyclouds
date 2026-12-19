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

    private static int tickCounter;

    /** Танення: раз на 2 с біля кожного гравця, тим швидше, чим тепліше за календарем. */
    static void tick(ServerLevel level) {
        if (++tickCounter % 40 != 0) return;
        float winter = GameCalendar.winterness(level.getDayTime());
        float melt = 1.0f - winter * 1.5f;                       // взимку 0, навесні й восени повільно, влітку швидко
        if (melt <= 0.02f) return;
        for (ServerPlayer sp : level.players()) {
            int n = 12 + (int) (melt * 40.0f);
            for (int k = 0; k < n; k++) {
                int bx = (int) Math.floor(sp.getX() + (RND.nextDouble() - 0.5) * 140.0);
                int bz = (int) Math.floor(sp.getZ() + (RND.nextDouble() - 0.5) * 140.0);
                BlockPos probe = new BlockPos(bx, 64, bz);
                if (!level.hasChunkAt(probe)) continue;
                int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
                BlockPos top = new BlockPos(bx, h - 1, bz);
                BlockState st = level.getBlockState(top);
                if (!st.is(Blocks.SNOW) && !(st.is(Blocks.SNOW_BLOCK) && level.getBlockState(top.below()).is(Blocks.SNOW_BLOCK))) continue;
                if (level.getBiome(top).value().coldEnoughToSnow(top)) continue;   // справжня зимова місцевість
                if (RND.nextFloat() > melt) continue;
                if (st.is(Blocks.SNOW)) {
                    int l = st.getValue(SnowLayerBlock.LAYERS);
                    level.setBlock(top, l <= 1 ? Blocks.AIR.defaultBlockState() : st.setValue(SnowLayerBlock.LAYERS, l - 1), 3);
                } else {
                    level.setBlock(top, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 7), 3);
                }
            }
        }
    }
}
