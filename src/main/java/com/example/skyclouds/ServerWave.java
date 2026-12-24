package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Хвилі зі справжньої ванільної води. Фронт іде від моря вглиб суші за вітром, у кожній колонці вода росте від тонкого
 * шару до піку (рівні води 1-7, потім блоки), тримається й спадає. Висота води = рівень піку хвилі мінус висота
 * місцевості, тому хвиля сама зупиняється на пагорбах. Слабкі блоки знищуються назавжди, істот зносить.
 * Шторм дає хвилі до 1 блока, цунамі (команда /vortex tsunami або рідкісна природна) 3-8 блоків.
 */
final class ServerWave {
    private static final java.util.Random RND = new java.util.Random();
    private static final List<Wave> WAVES = new ArrayList<>();
    private static final int MAX_WAVES = 3;
    private static final int MAX_COLS = 7000;
    private static final Map<java.util.UUID, Long> COOLDOWN = new HashMap<>();

    private ServerWave() {}

    private static final class Col {
        int base;
        int born;
        double target;
        int life;
        int appliedFull = -1;
        int appliedTop = -1;
        int placed = 0;     // скільки клітинок від base зараз зайняті нами
    }

    private static final class Wave {
        double ox, oz, ux, uz, refY, hp;
        int width, maxDist, stepTicks, dist, step, idle;
        long startAt;
        boolean finishing;
        boolean destroy = true;
        final Map<Long, Col> cols = new HashMap<>();
    }

    // ------------------------------------------------------------------------------------ запуск

    /** Команда /vortex tsunami: напрямок за вітром гравця, якщо вітру нема, то проти погляду. */
    static void command(ServerPlayer sp, double height, int width) {
        ServerLevel level = sp.serverLevel();
        double[] w = ServerGust.windOf(sp.getUUID(), level.getGameTime());
        double dx, dz;
        if (w != null) {
            dx = w[0];
            dz = w[1];
        } else {
            Vec3 look = sp.getLookAngle();
            double l = Math.sqrt(look.x * look.x + look.z * look.z);
            dx = l < 1.0e-3 ? 1.0 : -look.x / l;
            dz = l < 1.0e-3 ? 0.0 : -look.z / l;
        }
        if (!spawn(level, sp, dx, dz, Math.max(0.5, Math.min(12.0, height)), Math.max(8, Math.min(80, width)), true, 0, true)) {
            sp.sendSystemMessage(Component.literal("No sea or lake found within 220 blocks of you in any direction."));
        } else {
            sp.sendSystemMessage(Component.literal("Tsunami: the wave is coming from the water toward you."));
        }
    }

    private static boolean isWater(ServerLevel level, int x, int z) {
        if (!level.hasChunkAt(new BlockPos(x, 64, z))) return false;
        int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
        return level.getBlockState(new BlockPos(x, h, z)).is(Blocks.WATER);
    }

    /**
     * Шукає воду проти напрямку руху від гравця, початок хвилі ставить на 30 блоків углиб води.
     * @param tryOther якщо в цьому напрямку води нема, перебирає інші через 45 градусів
     */
    private static boolean spawn(ServerLevel level, Player p, double dx, double dz, double hp, int width, boolean tsunami,
                                 int delay, boolean tryOther) {
        if (WAVES.size() >= MAX_WAVES) return false;
        int range = tsunami ? 220 : 70;
        for (int k = 0; k < (tryOther ? 8 : 1); k++) {
            double ang = (k == 0 ? 0 : ((k + 1) / 2) * (k % 2 == 1 ? 1 : -1)) * Math.PI / 4.0;
            double ux = dx * Math.cos(ang) - dz * Math.sin(ang);
            double uz = dx * Math.sin(ang) + dz * Math.cos(ang);
            int shore = -1;
            for (int t = 4; t <= range; t += 2) {
                if (isWater(level, (int) Math.floor(p.getX() - ux * t), (int) Math.floor(p.getZ() - uz * t))) {
                    shore = t;
                    break;
                }
            }
            if (shore < 0) continue;
            // вглиб води, але не далі, ніж вона є
            int sea = 0;
            for (int t = shore; t <= shore + 40; t += 2) {
                if (!isWater(level, (int) Math.floor(p.getX() - ux * t), (int) Math.floor(p.getZ() - uz * t))) break;
                sea = t - shore;
            }
            double back = shore + Math.max(4, sea);
            Wave w = new Wave();
            w.ox = p.getX() - ux * back;
            w.oz = p.getZ() - uz * back;
            w.ux = ux;
            w.uz = uz;
            w.hp = hp;
            w.width = width;
            w.maxDist = (int) back + (tsunami ? 160 : 36);
            w.stepTicks = tsunami ? 2 : 4;
            w.startAt = level.getGameTime() + delay;
            w.destroy = WorldConfig.WAVE_DESTRUCTION.get();
            int oy = level.getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(w.ox), (int) Math.floor(w.oz));
            w.refY = oy;
            WAVES.add(w);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------------------------ тік

    static void tick(ServerLevel level) {
        long now = level.getGameTime();
        if (now % 40L == 0L) naturalChecks(level, now);
        if (WAVES.isEmpty()) return;
        Iterator<Wave> it = WAVES.iterator();
        while (it.hasNext()) {
            Wave w = it.next();
            if (now < w.startAt) continue;
            if (now % w.stepTicks != 0L) continue;
            step(level, w);
            if (w.finishing && w.cols.isEmpty()) it.remove();
        }
    }

    private static void naturalChecks(ServerLevel level, long now) {
        for (Player p : level.players()) {
            if (WAVES.size() >= MAX_WAVES) return;
            double[] wd = ServerGust.windOf(p.getUUID(), now);
            Long cd = COOLDOWN.get(p.getUUID());
            if (wd != null && WorldConfig.WAVES.get() && wd[2] >= 0.15 && (cd == null || now - cd > 200L)) {
                if (RND.nextFloat() < Math.min(0.5, (wd[2] - 0.10) * 2.0)) {
                    double hp = Math.max(0.3, Math.min(1.0, 0.3 + wd[2] * 1.2));
                    if (spawn(level, p, wd[0], wd[1], hp, 14 + RND.nextInt(10), false, 0, false)) {
                        COOLDOWN.put(p.getUUID(), now);
                    }
                }
            }
            // рідкісне природне цунамі: раз на ~13 годин гри; попередження за 20 с
            if (WorldConfig.NATURAL_TSUNAMI.get() && now % 1200L == 0L && RND.nextInt(700) == 0) {
                double a = RND.nextDouble() * Math.PI * 2.0;
                if (spawn(level, p, Math.cos(a), Math.sin(a), 4.0 + RND.nextDouble() * 3.0, 40, true, 400, true)) {
                    p.sendSystemMessage(Component.literal("The sea is roaring and the water is rushing out... a tsunami is coming. Get to high ground!"));
                }
            }
        }
        if (COOLDOWN.size() > 64) COOLDOWN.clear();
    }

    private static double smooth(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return t * t * (3.0 - 2.0 * t);
    }

    /** Висота рельєфу без дерев, рослин і будівель: сканує вниз до природного ґрунту або води. */
    private static int ground(ServerLevel level, int x, int z) {
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
        int min = level.getMinBuildHeight() + 1;
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos(x, top, z);
        for (int i = 0; i < 90 && mp.getY() > min; i++) {
            BlockState st = level.getBlockState(mp);
            if (!st.getFluidState().isEmpty()) break;
            if (st.is(BlockTags.DIRT) || st.is(BlockTags.BASE_STONE_OVERWORLD) || st.is(BlockTags.SAND)
                    || st.is(Blocks.GRAVEL) || st.is(Blocks.SNOW_BLOCK) || st.is(BlockTags.TERRACOTTA)
                    || st.is(Blocks.SANDSTONE) || st.is(Blocks.CLAY)) break;
            mp.move(0, -1, 0);
        }
        return mp.getY() + 1;
    }

    private static void step(ServerLevel level, Wave w) {
        w.step++;
        boolean positive = false;
        if (!w.finishing) {
            w.dist++;
            double px = -w.uz, pz = w.ux;
            double hpNow = w.hp * (1.0 - 0.45 * Math.min(1.0, w.dist / (double) w.maxDist));
            for (int j = -w.width; j <= w.width; j++) {
                int x = (int) Math.round(w.ox + w.ux * w.dist + px * j);
                int z = (int) Math.round(w.oz + w.uz * w.dist + pz * j);
                long key = BlockPos.asLong(x, 0, z);
                if (w.cols.containsKey(key) || w.cols.size() >= MAX_COLS) continue;
                if (!level.hasChunkAt(new BlockPos(x, 64, z))) continue;
                int base = ground(level, x, z);
                double edge = 1.0 - smooth((Math.abs(j) / (double) w.width - 0.7) / 0.3);
                double target = Math.min(12.0, (w.refY + hpNow - base) * edge);
                if (target <= 0.12) continue;
                positive = true;
                Col c = new Col();
                c.base = base;
                c.born = w.step;
                c.target = target;
                c.life = 5 + (4 + (int) (w.hp * 2.0)) + 10;
                w.cols.put(key, c);
            }
            if (positive) w.idle = 0;
            else if (++w.idle > 8) w.finishing = true;
            if (w.dist >= w.maxDist) w.finishing = true;
        }
        Iterator<Map.Entry<Long, Col>> it = w.cols.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, Col> en = it.next();
            Col c = en.getValue();
            int x = BlockPos.getX(en.getKey());
            int z = BlockPos.getZ(en.getKey());
            int age = w.step - c.born;
            int hold = 4 + (int) (w.hp * 2.0);
            double f;
            if (age < 5) f = smooth(age / 5.0);
            else if (age < 5 + hold) f = 1.0;
            else f = 1.0 - smooth((age - 5 - hold) / 10.0);
            if (age >= c.life) {
                apply(level, w, x, z, c, 0.0);
                it.remove();
                continue;
            }
            apply(level, w, x, z, c, c.target * f);
        }
        push(level, w);
    }

    private static void apply(ServerLevel level, Wave w, int x, int z, Col c, double h) {
        int full = (int) Math.floor(h);
        double frac = h - full;
        int amount = (int) Math.round(frac * 9.0);      // висота верхнього шару у дев'ятих
        int topLevel = 0;                                // 0: шару нема
        if (amount >= 8) {
            full++;
        } else if (amount >= 1) {
            topLevel = 8 - amount;                       // рівень проточної води 1..7
        }
        if (full == c.appliedFull && topLevel == c.appliedTop) return;
        c.appliedFull = full;
        c.appliedTop = topLevel;
        int count = full + (topLevel > 0 ? 1 : 0);
        int upto = Math.max(count, c.placed);
        int placedNow = 0;
        boolean blocked = false;
        for (int i = 0; i < upto; i++) {
            BlockPos pos = new BlockPos(x, c.base + i, z);
            if (!level.hasChunkAt(pos)) break;
            BlockState cur = level.getBlockState(pos);
            if (i >= count || blocked) {
                if (i < c.placed && cur.is(Blocks.WATER)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                continue;
            }
            BlockState want = i < full ? Blocks.WATER.defaultBlockState()
                    : Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, topLevel);
            if (cur.equals(want)) {
                placedNow = i + 1;
                continue;
            }
            if (cur.isAir() || cur.is(Blocks.WATER) || cur.canBeReplaced()) {
                level.setBlock(pos, want, 3);
                placedNow = i + 1;
            } else if (w.destroy && destroyable(level, pos, cur, c.target)) {
                level.setBlock(pos, want, 3);
                placedNow = i + 1;
            } else {
                blocked = true;      // міцна перешкода: вище вода не тримається
            }
        }
        c.placed = placedNow;
    }

    private static boolean destroyable(ServerLevel level, BlockPos pos, BlockState st, double peak) {
        float hard = st.getDestroySpeed(level, pos);
        if (hard < 0.0f || st.hasBlockEntity()) return false;
        return hard <= 0.3 + 0.8 * peak;
    }

    /** Течія штовхає істот уздовж хвилі: тим сильніше, чим глибша вода в їхній колонці. */
    private static void push(ServerLevel level, Wave w) {
        for (Player p : level.players()) {
            AABB box = p.getBoundingBox().inflate(32.0, 16.0, 32.0);
            for (Entity e : level.getEntitiesOfClass(Entity.class, box)) {
                Col c = w.cols.get(BlockPos.asLong(e.getBlockX(), 0, e.getBlockZ()));
                if (c == null) continue;
                int top = c.base + Math.max(0, c.placed);
                double depth = top - e.getY();
                if (c.placed <= 0 || depth < 0.4 || e.getY() < c.base - 1.0) continue;
                double v = Math.min(0.35, 0.05 + 0.04 * c.placed);
                Vec3 m = e.getDeltaMovement();
                e.setDeltaMovement(m.x + w.ux * v, Math.max(m.y, c.placed >= 2 ? 0.06 : 0.0), m.z + w.uz * v);
                e.hurtMarked = true;
                if (c.placed >= 3 && RND.nextFloat() < 0.08f) e.hurt(level.damageSources().generic(), 1.5f);
            }
        }
    }
}
