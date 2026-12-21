package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Замерзання водойм узимку, як у житті: лід росте від берега до центру, а навесні тане теж від берега.
 * Межа льоду залежить від того, наскільки холодно за календарем:
 * під час похолодання (до середини січня) замерзає все, що ближче до берега за "досяг" R;
 * під час потепління (після середини січня) тане все, що ближче до берега за 1200-R, тож центр тане останнім.
 * Відстань до берега міряється променями по поверхні води (до 96 блоків); якщо берега не видно, вважаємо водойму
 * відкритою (300 блоків), така замерзає лише в найлютіші морози. Тепле біоми (пустеля, савана, джунглі) не замерзають.
 */
final class ServerIce {
    private static final java.util.Random RND = new java.util.Random();
    private static final int MAX_SCAN = 96;
    private static final int STEP = 3;
    private static final float OPEN_WATER = 300.0f;
    private static final float FULL = 1200.0f;
    private static final int RAYS = 12;
    private static final double[] DX = new double[RAYS];
    private static final double[] DZ = new double[RAYS];

    static {
        for (int i = 0; i < RAYS; i++) {
            DX[i] = Math.cos(i * Math.PI * 2.0 / RAYS);
            DZ[i] = Math.sin(i * Math.PI * 2.0 / RAYS);
        }
    }

    private static int tick;

    private ServerIce() {}

    /** Скільки блоків від берега вже замерзло цієї пори (0 = нічого, FULL = усе). */
    static float reach(long dayTime) {
        float c = GameCalendar.winterness(dayTime);
        return Math.max(0.0f, c - 0.30f) / 0.70f * FULL;
    }

    /** true, якщо зараз пора похолодання (до пікового холоду середини січня). */
    static boolean cooling(long dayTime) {
        double ph = (GameCalendar.dayOfYear(dayTime) - 14) / (double) GameCalendar.YEAR * Math.PI * 2.0;
        // перед піком ph у (-pi,0) -> sin < 0
        return Math.sin(ph) < 0.0;
    }

    private static boolean isWaterish(BlockState st) {
        return st.is(Blocks.ICE) || (st.is(Blocks.WATER) && st.getFluidState().isSource());
    }

    /** Відстань від цієї водної клітини до берега (блоків) за променями. */
    static float shoreDistance(ServerLevel level, int x, int y, int z) {
        float best = OPEN_WATER;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int r = 0; r < RAYS; r++) {
            for (int d = STEP; d <= MAX_SCAN && d < best; d += STEP) {
                int px = x + (int) Math.round(DX[r] * d);
                int pz = z + (int) Math.round(DZ[r] * d);
                m.set(px, y, pz);
                if (!level.hasChunkAt(m)) break;           // невідомо: не рахуємо берегом
                if (!isWaterish(level.getBlockState(m))) {
                    best = d;
                    break;
                }
            }
        }
        return best;
    }

    static void tick(ServerLevel level) {
        if (++tick % 4 != 0) return;
        long dayTime = level.getDayTime();
        float reach = reach(dayTime);
        boolean cool = cooling(dayTime);
        float winter = GameCalendar.winterness(dayTime);
        // поза зимою й без льоду: нічого рахувати
        boolean thaw = !cool && winter < 0.99f;
        if (cool && reach <= 0.0f) return;
        if (!cool && !thaw) return;
        for (ServerPlayer sp : level.players()) {
            for (int k = 0; k < 10; k++) {
                int x = (int) Math.floor(sp.getX() + (RND.nextDouble() - 0.5) * 150.0);
                int z = (int) Math.floor(sp.getZ() + (RND.nextDouble() - 0.5) * 150.0);
                BlockPos probe = new BlockPos(x, 64, z);
                if (!level.hasChunkAt(probe)) continue;
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                BlockPos pos = new BlockPos(x, top, z);
                BlockState st = level.getBlockState(pos);
                if (!level.getBlockState(pos.above()).isAir() && !level.getBlockState(pos.above()).is(Blocks.SNOW)) continue;
                boolean water = st.is(Blocks.WATER) && st.getFluidState().isSource();
                boolean ice = st.is(Blocks.ICE);
                if (!water && !ice) continue;
                // тепле біоми не замерзають
                if (level.getBiome(pos).value().getBaseTemperature() >= 0.9f) {
                    continue;
                }
                float dist = shoreDistance(level, x, top, z);
                if (cool) {
                    if (water && dist <= reach) {
                        level.setBlock(pos, Blocks.ICE.defaultBlockState(), 3);
                    }
                } else if (ice) {
                    // тане від берега: лишається лід, що далі за (FULL - reach)
                    if (dist <= FULL - reach) {
                        level.setBlock(pos, Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 0), 3);
                    }
                }
            }
        }
    }
}
