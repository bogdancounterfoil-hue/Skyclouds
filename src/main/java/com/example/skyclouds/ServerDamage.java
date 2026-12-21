package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Зміни світу від торнадо на стороні сервера (одиночна гра й виділений сервер): тут немає жодного клієнтського коду.
 */
final class ServerDamage {
    private static final int[] DX = {1, -1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, 1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, 1, -1};
    static int dirtDone;

    private ServerDamage() {}

    // що вже перетворено на землю (позиція, серверний тік): трава не відростає перші 5 хвилин
    private static final long[] SC_POS = new long[30000];
    private static final long[] SC_T = new long[30000];
    private static int scN;
    private static int scNext;
    private static int scHeal;
    private static final long REGROW = 6000L;


    /** Суцільне коло темного ґрунту (coarse dirt) під самою воронкою: без шахматного розсіювання. */
    static void coreServer(ServerLevel sl, double cx, double cz, float r) {
        if (sl == null) return;
        int ir = (int) Math.ceil(r);
        int x0 = Mth.floor(cx);
        int z0 = Mth.floor(cz);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -ir; dx <= ir; dx++) {
            for (int dz = -ir; dz <= ir; dz++) {
                if (dx * dx + dz * dz > r * r) continue;
                int x = x0 + dx;
                int z = z0 + dz;
                m.set(x, 64, z);
                if (!sl.hasChunkAt(m)) continue;
                int y = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                m.set(x, y, z);
                BlockState st = sl.getBlockState(m);
                if (st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.DIRT) || st.is(Blocks.PODZOL) || st.is(Blocks.MYCELIUM)) {
                    sl.setBlock(m, Blocks.COARSE_DIRT.defaultBlockState(), 18);
                }
            }
        }
    }

    static void scourServer(ServerLevel sl, double cx, double cz, float rs, int samples) {
        if (sl == null) return;
        long now = sl.getGameTime();
        for (int s = 0; s < samples; s++) {
            double a = Math.random() * 6.2831853;
            double r = Math.sqrt(Math.random()) * rs;
            int bx = Mth.floor(cx + Math.cos(a) * r);
            int bz = Mth.floor(cz + Math.sin(a) * r);
            BlockPos probe = new BlockPos(bx, 64, bz);
            if (!sl.hasChunkAt(probe)) continue;
            int by = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz) - 1;
            if (by <= sl.getMinBuildHeight()) continue;
            BlockPos pos = new BlockPos(bx, by, bz);
            BlockState st = sl.getBlockState(pos);
            if (st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.PODZOL) || st.is(Blocks.MYCELIUM)) {
                sl.setBlock(pos, Blocks.DIRT.defaultBlockState(), 18);
                SC_POS[scNext] = pos.asLong();
                SC_T[scNext] = now;
                scNext = (scNext + 1) % SC_POS.length;
                if (scN < SC_POS.length) scN++;
                dirtDone++;
            }
            BlockPos up = pos.above();
            BlockState us = sl.getBlockState(up);
            if (!us.isAir() && BlockWind.isSoft(BlockWind.threshold(us))) {
                sl.setBlock(up, Blocks.AIR.defaultBlockState(), 18);
            }
        }
    }

    /** Звичайна трава швидко відростає на землі поруч із травою; поки слід свіжий, повертаємо землю. */
    static void healServer(ServerLevel sl) {
        if (sl == null || scN == 0) return;
        long now = sl.getGameTime();
        for (int k = 0; k < 40; k++) {
            if (scHeal >= scN) scHeal = 0;
            BlockPos pos = BlockPos.of(SC_POS[scHeal]);
            if (now - SC_T[scHeal] < REGROW && sl.hasChunkAt(pos) && sl.getBlockState(pos).is(Blocks.GRASS_BLOCK)) {
                sl.setBlock(pos, Blocks.DIRT.defaultBlockState(), 18);
            }
            scHeal++;
        }
    }


    /** Те, що трималося на зірваному блоці (смолоскипи, таблички, кнопки, рослини), теж падає. */
    static void dropDependents(ServerLevel sl, BlockPos p) {
        for (int k = 0; k < 6; k++) {
            BlockPos np = p.offset(DX[k], DY[k], DZ[k]);
            BlockState n = sl.getBlockState(np);
            if (n.isAir()) continue;
            if (!n.canSurvive(sl, np)) sl.setBlock(np, Blocks.AIR.defaultBlockState(), 18);
        }
    }


    /** Вітер циклону ламає картини й рамки на відкритих стінах поруч (x, y, z) з імовірністю від швидкості. */
    static void hangingWind(ServerLevel sl, double x, double y, double z, float mph) {
        if (sl == null || mph < 60.0f) return;
        windTrees(sl, x, z, mph);
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(x - 40.0, y - 30.0, z - 40.0, x + 40.0, y + 30.0, z + 40.0);
        float p = Math.min(0.25f, (mph - 55.0f) / 100.0f * 0.12f);
        for (net.minecraft.world.entity.decoration.HangingEntity e :
                sl.getEntitiesOfClass(net.minecraft.world.entity.decoration.HangingEntity.class, box)) {
            if (!sl.canSeeSky(e.blockPosition())) continue;
            if (Math.random() < p) e.hurt(sl.damageSources().generic(), 4.0f);
        }
    }

    /**
     * Дуже сильний вітер ламає дерева: стовбур ламається на висоті 1-2 блоків над землею, верхівка й листя падають
     * предметами (дерево, паличка, саджанець). Потрібен відкритий стовбур під небом, вітер від ~75 миль/год.
     */
    static void windTrees(ServerLevel sl, double x, double z, float mph) {
        if (!WorldConfig.WIND_TREES.get() || mph < 75.0f) return;
        float p = Math.min(0.5f, (mph - 70.0f) / 150.0f);
        for (int k = 0; k < 4; k++) {
            if (Math.random() > p) continue;
            int bx = (int) Math.floor(x + (Math.random() - 0.5) * 90.0);
            int bz = (int) Math.floor(z + (Math.random() - 0.5) * 90.0);
            if (!sl.hasChunkAt(new BlockPos(bx, 64, bz))) continue;
            int h = sl.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, bx, bz);
            BlockPos log = null;
            for (int i = 0; i < 28; i++) {
                BlockPos t = new BlockPos(bx, h - 1 - i, bz);
                BlockState s = sl.getBlockState(t);
                if (s.is(net.minecraft.tags.BlockTags.LOGS)) {
                    log = t;
                    break;
                }
                if (!s.is(net.minecraft.tags.BlockTags.LEAVES) && !s.isAir()) break;
            }
            if (log == null) continue;
            BlockPos base = log;
            while (sl.getBlockState(base.below()).is(net.minecraft.tags.BlockTags.LOGS)) base = base.below();
            if (!sl.getBlockState(base.below()).is(net.minecraft.tags.BlockTags.DIRT)) continue;   // справжнє дерево на ґрунті
            int snap = base.getY() + 1 + (int) (Math.random() * 2.0);
            int broken = 0;
            for (int yy = snap; yy < snap + 30 && broken < 60; yy++) {
                BlockPos c = new BlockPos(bx, yy, bz);
                if (sl.getBlockState(c).is(net.minecraft.tags.BlockTags.LOGS)) {
                    sl.destroyBlock(c, true);
                    broken++;
                }
            }
            // листя навколо верхньої частини
            for (int dx = -3; dx <= 3 && broken < 120; dx++) {
                for (int dz = -3; dz <= 3 && broken < 120; dz++) {
                    for (int yy = snap + 1; yy < snap + 22 && broken < 120; yy++) {
                        BlockPos c = new BlockPos(bx + dx, yy, bz + dz);
                        if (sl.getBlockState(c).is(net.minecraft.tags.BlockTags.LEAVES) && Math.random() < 0.75) {
                            sl.destroyBlock(c, true);
                            broken++;
                        }
                    }
                }
            }
        }
    }

    /** Раз на тік сервера: свіжий слід тимчасово не відростає. */
    static void healTick(ServerLevel sl) {
        if (scN > 0) healServer(sl);
    }

    /**
     * Сила, що діє за тік на тіло на (x, z): всередину, по колу проти годинникової стрілки і вгору.
     * k це відношення сили вітру до 120 миль/год (обмежене 0.4..1.6).
     */
    static double[] force(double k, double cx, double cz, double x, double z, double reach) {
        double dx = cx - x;
        double dz = cz - z;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d > reach || d < 0.01) return null;
        double kk = 1.0 - d / reach;
        double s = kk * kk * k;
        double nx = dx / d;
        double nz = dz / d;
        double lift = 1.0 - d / (reach * 0.35);
        double up = lift > 0.0 ? 0.08 * s * lift : 0.0;
        double in = 0.12 * s;
        double tg = 0.06 * s;
        return new double[] {nx * in + nz * tg, nz * in - nx * tg, up};
    }
}
