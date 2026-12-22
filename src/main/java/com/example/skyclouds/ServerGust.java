package com.example.skyclouds;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Сильний вітер зносить стріли, тризуби, сніжки й яйця поблизу гравців. Клієнт раз на пів секунди повідомляє
 * вітер біля себе (блоків за тік), сервер підштовхує снаряди в радіусі 80 блоків навколо нього.
 */
final class ServerGust {
    private static final Map<UUID, double[]> G = new HashMap<>();

    private ServerGust() {}

    static void set(UUID id, double vx, double vz, double fx, double fz, long tick) {
        G.put(id, new double[] {vx, vz, tick, fx, fz});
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
                for (net.minecraft.world.entity.Mob mob : level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, mb)) {
                    if (mob.isInWater() || mob.isPassenger() || mob.isNoGravity()) continue;
                    if (!level.canSeeSky(mob.blockPosition())) continue;
                    Vec3 m = mob.getDeltaMovement();
                    mob.setDeltaMovement(m.x + g[3] * 2.0, m.y, m.z + g[4] * 2.0);
                    mob.hurtMarked = true;
                }
            }
            if (s < 0.04) continue;
            // прискорення за тік: слабке в звичайний вітер, відчутне в шторм (двічі, бо раз на 2 тіки)
            double a = Math.min(0.035, s * 0.05) * 2.0;
            double ax = g[0] / s * a;
            double az = g[1] / s * a;
            AABB box = p.getBoundingBox().inflate(80.0, 60.0, 80.0);
            for (AbstractArrow e : level.getEntitiesOfClass(AbstractArrow.class, box)) push(e, ax, az);
            for (ThrowableProjectile e : level.getEntitiesOfClass(ThrowableProjectile.class, box)) push(e, ax, az);
        }
    }

    private static void push(net.minecraft.world.entity.Entity e, double ax, double az) {
        Vec3 m = e.getDeltaMovement();
        if (m.lengthSqr() < 0.05) return;   // стріла, що встромилась, не рухається
        e.setDeltaMovement(m.x + ax, m.y, m.z + az);
        e.hurtMarked = true;
    }
}
