package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/** Клієнтські вимірювання вітру в точці світу (шторми живуть на клієнті, тому датчики рахуються тут). */
public final class Sensors {
    private Sensors() {}

    /** Вітер у милях/год у точці блока. */
    public static float mph(Level level, BlockPos pos) {
        long t = level.getGameTime();
        float xs = (float) (pos.getX() + 0.5 - Wind.offsetX(t));
        float zs = (float) (pos.getZ() + 0.5 - Wind.offsetZ(t));
        float base = (float) (Wind.speed() * 20.0 * 2.237);
        float storm = Storms.windBoost(xs, zs, t) * 60.0f;
        float raw = Math.max(Storms.tornadoMph(xs, zs, t), base + storm);
        return raw * shelter(level, pos);
    }

    /**
     * Колізія вітру: 1.0 на відкритому місці, менше, якщо датчик під дахом або затулений блоками з навітряного боку.
     * Вітер "прогулюється" проти напрямку руху на 14 блоків; кожен суцільний блок на шляху послаблює потік,
     * а щільна стіна поруч майже глушить його. Дах над датчиком теж глушить.
     */
    public static float shelter(Level level, BlockPos pos) {
        float f = 1.0f;
        // дах: небо над блоком закрите
        if (!level.canSeeSky(pos.above())) f *= 0.12f;
        double vx = Wind.velX();
        double vz = Wind.velZ();
        double len = Math.sqrt(vx * vx + vz * vz);
        if (len < 1.0e-6) return f;
        double dx = -vx / len;
        double dz = -vz / len;
        float block = 0.0f;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        double cx = pos.getX() + 0.5;
        double cz = pos.getZ() + 0.5;
        for (int s = 1; s <= 14; s++) {
            m.set((int) Math.floor(cx + dx * s), pos.getY(), (int) Math.floor(cz + dz * s));
            if (isSolid(level, m)) block += 1.0f / (1.0f + 0.25f * s);
            m.set(m.getX(), pos.getY() + 1, m.getZ());
            if (isSolid(level, m)) block += 0.5f / (1.0f + 0.25f * s);
        }
        return f * (float) Math.max(0.1, Math.exp(-0.55 * block));
    }

    private static boolean isSolid(Level level, BlockPos p) {
        if (!level.hasChunkAt(p)) return false;
        return level.getBlockState(p).canOcclude();
    }

    /** Чи є торнадо ближче за {@code range} блоків. */
    public static boolean tornadoNear(Level level, BlockPos pos, float range) {
        long t = level.getGameTime();
        float xs = (float) (pos.getX() + 0.5 - Wind.offsetX(t));
        float zs = (float) (pos.getZ() + 0.5 - Wind.offsetZ(t));
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (!c.tor || c.prog(t) < 0.05f) continue;
            float dx = xs - c.torX(t);
            float dz = zs - c.torZ(t);
            if (dx * dx + dz * dz < range * range) return true;
        }
        return false;
    }
}
