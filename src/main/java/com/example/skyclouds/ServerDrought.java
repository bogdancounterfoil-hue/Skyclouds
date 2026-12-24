package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Посуха на сервері, одна випадкова колонка за виклик (викликає ServerSeason разом зі снігом і льодом):
 * трава й квіти всихають у кущі, газони зверху сохнуть у ґрунт (трава потім повертається сама, коли посуха мине),
 * а в розпал спекотного дня зрідка спалахує суха рослинність.
 */
final class ServerDrought {
    private static final java.util.Random RND = new java.util.Random();

    // вологість ґрунту після дощу по клітках 128x128 блоків: {вологість 0..1, ігровий час останнього оновлення}
    private static final java.util.HashMap<Long, float[]> WET = new java.util.HashMap<>();
    private static final float DRY_TICKS = 48000.0f;   // повністю вологий ґрунт висихає за дві ігрові доби

    private ServerDrought() {}

    private static long cellKey(double x, double z) {
        return (((long) Math.floor(x / 128.0)) << 32) ^ (((long) Math.floor(z / 128.0)) & 0xFFFFFFFFL);
    }

    private static float wetAt(double x, double z, long now) {
        float[] w = WET.get(cellKey(x, z));
        if (w == null) return 0.0f;
        return Math.max(0.0f, w[0] - (now - (long) w[1]) / DRY_TICKS);
    }

    static float wetness(double x, double z, long now) {
        return wetAt(x, z, now);
    }

    /** Звіт про дощ біля гравця (раз на ~2 с): мокрий ґрунт гасить посуху, хвилина зливи її ламає. */
    static void rain(ServerLevel level, double x, double z, float inten, float heavy) {
        long now = level.getGameTime();
        long key = cellKey(x, z);
        float cur = wetAt(x, z, now);
        float add = 0.02f * Math.min(1.0f, inten) * (0.5f + heavy);
        WET.put(key, new float[] {Math.min(1.0f, cur + add), now});
        if (WET.size() > 512) WET.values().removeIf(w -> w[0] - (now - (long) w[1]) / DRY_TICKS <= 0.0f);
    }

    static void column(ServerLevel level, int x, int z, long dayTime) {
        float d = Drought.at(dayTime, x, z);
        if (d < 0.3f) return;
        d *= 1.0f - wetAt(x, z, level.getGameTime());
        if (d < 0.3f) return;
        int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        BlockPos pos = new BlockPos(x, h, z);
        BlockPos below = pos.below();
        if (!level.canSeeSky(pos)) return;
        BlockState plant = level.getBlockState(pos);
        BlockState ground = level.getBlockState(below);

        // 1) дрібні рослини всихають
        if (plant.is(Blocks.SHORT_GRASS) || plant.is(Blocks.FERN) || plant.is(BlockTags.SMALL_FLOWERS)) {
            if (RND.nextFloat() < 0.18f * d && Blocks.DEAD_BUSH.defaultBlockState().canSurvive(level, pos)) {
                level.setBlock(pos, Blocks.DEAD_BUSH.defaultBlockState(), 3);
            }
            return;
        }
        // 2) оголений газон сохне в ґрунт
        if (d > 0.55f && plant.isAir() && ground.is(Blocks.GRASS_BLOCK) && RND.nextFloat() < 0.02f * d) {
            level.setBlock(below, Blocks.DIRT.defaultBlockState(), 3);
            return;
        }
        // 3) спека: суха рослинність іноді спалахує
        if (d > 0.75f && level.getGameRules().getBoolean(GameRules.RULE_DOFIRETICK)
                && Math.floorMod(dayTime, 24000L) > 3000L && Math.floorMod(dayTime, 24000L) < 11000L
                && RND.nextFloat() < 0.0007f * d) {
            BlockPos top = below;
            BlockState st = ground;
            if (plant.is(Blocks.DEAD_BUSH)) {
                top = pos;
                st = plant;
            }
            if (st.is(Blocks.DEAD_BUSH) || st.is(BlockTags.LEAVES)) {
                BlockPos fire = top.above();
                if (level.getBlockState(fire).isAir()) level.setBlockAndUpdate(fire, Blocks.FIRE.defaultBlockState());
            }
        }
    }
}
