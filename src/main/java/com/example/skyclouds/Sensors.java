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
        return Math.max(Storms.tornadoMph(xs, zs, t), base + storm);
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
