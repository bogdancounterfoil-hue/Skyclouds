package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Вітер і град навколо гравців. Клієнт раз на пів секунди повідомляє вітер, зону тягнення й град біля себе,
 * а сервер: зносить стріли й снаряди, тягне мобів, гойдає й трощить човни, розбиває скло градом
 * і гонить вогонь за вітром (основа для лісових пожеж).
 */
final class ServerGust {
    // {vx, vz, tick, fx, fz, hail}
    private static final Map<UUID, double[]> G = new HashMap<>();
    private static final Random RND = new Random();

    private ServerGust() {}

    static void set(UUID id, double vx, double vz, double fx, double fz, double hail, long tick) {
        G.put(id, new double[] {vx, vz, tick, fx, fz, hail});
    }

    static void tick(ServerLevel level) {
        if (G.isEmpty()) return;
        long now = level.getGameTime();
        if (now % 2L != 0L || !WorldConfig.WIND_PROJECTILES.get()) return;
        Iterator<Map.Entry<UUID, double[]>> it = G.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, double[]> en = it.next();
            double[] g = en.getValue();
            if (now - (long) g[2] > 60L) {
                it.remove();
                continue;
            }
            double s = Math.sqrt(g[0] * g[0] + g[1] * g[1]);
            Player p = level.getPlayerByUUID(en.getKey());
            if (p == null || p.level() != level) continue;
            // моби: той самий поштовх по землі, що й гравця (у зонах найсильнішого вітру), але не під дахом і не у воді
            if (now - (long) g[2] <= 25L && g[3] * g[3] + g[4] * g[4] > 1.0e-8) {
                AABB mb = p.getBoundingBox().inflate(48.0, 16.0, 48.0);
                for (Mob mob : level.getEntitiesOfClass(Mob.class, mb)) {
                    if (mob.isInWater() || mob.isPassenger() || mob.isNoGravity()) continue;
                    if (!level.canSeeSky(mob.blockPosition())) continue;
                    Vec3 m = mob.getDeltaMovement();
                    mob.setDeltaMovement(m.x + g[3] * 2.0, m.y, m.z + g[4] * 2.0);
                    mob.hurtMarked = true;
                }
            }
            if (now % 10L == 0L && now - (long) g[2] <= 25L) {
                if (g[5] > 0.35) hailOnGlass(level, p, g[5]);
                if (s >= 0.08) fireWind(level, p, g[0] / s, g[1] / s, s);
            }
            if (s < 0.04) continue;
            // прискорення за тік: слабке в звичайний вітер, відчутне в шторм (двічі, бо раз на 2 тіки)
            double a = Math.min(0.035, s * 0.05) * 2.0;
            double ax = g[0] / s * a;
            double az = g[1] / s * a;
            AABB box = p.getBoundingBox().inflate(80.0, 60.0, 80.0);
            for (AbstractArrow e : level.getEntitiesOfClass(AbstractArrow.class, box)) push(e, ax, az);
            for (ThrowableProjectile e : level.getEntitiesOfClass(ThrowableProjectile.class, box)) push(e, ax, az);
            // човни: вітер жене їх, на хвилях гойдає, а в шторм вони швидко зношуються
            if (s >= 0.06) {
                for (Boat b : level.getEntitiesOfClass(Boat.class, p.getBoundingBox().inflate(64.0, 24.0, 64.0))) {
                    if (!b.isInWater()) continue;
                    Vec3 m = b.getDeltaMovement();
                    double bob = 0.025 * Math.sin(now * 0.31 + b.getId());
                    b.setDeltaMovement(m.x + ax * 3.0, m.y + bob * Math.min(1.0, s * 8.0), m.z + az * 3.0);
                    b.hurtMarked = true;
                    if (s >= 0.22 && RND.nextFloat() < 0.012f) b.hurt(level.damageSources().generic(), 5.0f);
                }
            }
        }
    }

    private static void push(Entity e, double ax, double az) {
        Vec3 m = e.getDeltaMovement();
        if (m.lengthSqr() < 0.05) return;   // стріла, що встромилась, не рухається
        e.setDeltaMovement(m.x + ax, m.y, m.z + az);
        e.hurtMarked = true;
    }

    private static boolean glassy(BlockState st) {
        return st.getBlock() instanceof TransparentBlock || st.getBlock() instanceof StainedGlassPaneBlock
                || st.is(Blocks.GLASS_PANE);
    }

    /** Град б'є скло й шибки, відкриті небу, у радіусі 20 блоків від гравця. */
    private static void hailOnGlass(ServerLevel level, Player p, double hail) {
        int tries = hail > 0.8 ? 4 : 2;
        for (int i = 0; i < tries; i++) {
            int x = (int) Math.floor(p.getX()) + RND.nextInt(41) - 20;
            int z = (int) Math.floor(p.getZ()) + RND.nextInt(41) - 20;
            if (!level.hasChunkAt(new BlockPos(x, 64, z))) continue;
            int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
            BlockPos pos = new BlockPos(x, h, z);
            if (!glassy(level.getBlockState(pos))) continue;
            if (RND.nextFloat() < 0.35f * hail) level.destroyBlock(pos, false);
        }
    }

    /**
     * Основа лісових пожеж: вогонь у вітер перекидається за вітром на 1-3 блоки на горючі блоки
     * (листя, дошки, суха трава, кущі). Лише навколо гравців, вибірково, без сканування світу.
     */
    private static void fireWind(ServerLevel level, Player p, double ux, double uz, double s) {
        if (!level.getGameRules().getBoolean(GameRules.RULE_DOFIRETICK)) return;
        for (int i = 0; i < 40; i++) {
            int x = (int) Math.floor(p.getX()) + RND.nextInt(65) - 32;
            int z = (int) Math.floor(p.getZ()) + RND.nextInt(65) - 32;
            if (!level.hasChunkAt(new BlockPos(x, 64, z))) continue;
            int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
            BlockPos fire = null;
            for (int dy = 0; dy <= 1 && fire == null; dy++) {
                BlockPos q = new BlockPos(x, h + dy, z);
                if (level.getBlockState(q).is(Blocks.FIRE)) fire = q;
            }
            if (fire == null) continue;
            float chance = (float) Math.min(0.6, s * 3.0) * (1.0f + 0.8f * Drought.at(level.getDayTime(), x, z));
            if (RND.nextFloat() > chance) continue;
            int k = 1 + RND.nextInt(3);
            BlockPos t = fire.offset((int) Math.round(ux * k), RND.nextInt(3) - 1, (int) Math.round(uz * k));
            if (!level.getBlockState(t).isAir() || !Blocks.FIRE.defaultBlockState().canSurvive(level, t)) continue;
            boolean fuel = level.getBlockState(t.below()).isFlammable(level, t.below(), Direction.UP);
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (fuel) break;
                BlockPos n = t.relative(d);
                fuel = level.getBlockState(n).isFlammable(level, n, d.getOpposite());
            }
            if (fuel) level.setBlockAndUpdate(t, Blocks.FIRE.defaultBlockState());
        }
    }
}
