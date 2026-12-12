package com.example.skyclouds;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Як торнадо крутить гравців і мобів: затягує до воронки, закручує, піднімає на помірну висоту
 * (залежить від сили), а потім відкидає в бік по дотичній. Піднятий не вище за кілька десятків блоків
 * і ніколи не летить у небо: після викиду кілька секунд діє лише інерція й гравітація, падіння б'є.
 */
final class Whirl {
    private Whirl() {}

    private static final Map<UUID, Long> COOL = new ConcurrentHashMap<>();

    /**
     * @param k       сила 0.4..2.4 (швидкість вітру / 120)
     * @param rc      радіус ядра воронки
     * @param reach   де торнадо починає тягнути
     * @param groundY висота землі під тілом
     * @param scale   1 для гравця, більше для легших мобів
     */
    static void apply(Entity e, double k, double cx, double cz, double rc, double reach, double groundY,
                      long now, double scale) {
        UUID id = e.getUUID();
        Long until = COOL.get(id);
        if (until != null) {
            if (now < until) return;
            COOL.remove(id);
        }
        double dx = cx - e.getX();
        double dz = cz - e.getZ();
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d > reach || d < 0.01) return;
        double nx = dx / d;
        double nz = dz / d;
        double tx = nz;                 // дотична проти годинникової стрілки
        double tz = -nx;
        double kk = 1.0 - d / reach;
        double s = kk * kk * k * scale;
        double h = e.getY() - groundY;
        double capR = rc * 1.6 + 6.0;                    // зона захоплення навколо воронки
        double hmax = 8.0 + 6.0 * Math.max(0.4, Math.min(2.4, k));   // до ~10 блоків при слабкому і ~22 при EF5

        Vec3 v = e.getDeltaMovement();
        if (d < capR && h >= hmax * 0.9) {
            // закрутило достатньо: викидає в бік, назовні й по колу
            double ox = -nx * 0.75 + tx * 0.65;
            double oz = -nz * 0.75 + tz * 0.65;
            double len = Math.sqrt(ox * ox + oz * oz);
            double sp = (0.85 + 0.25 * k) * (scale > 1.0 ? 1.1 : 1.0);
            e.setDeltaMovement(ox / len * sp, 0.12, oz / len * sp);
            e.hurtMarked = true;
            COOL.put(id, now + 100L);
            if (COOL.size() > 256) COOL.clear();
            return;
        }
        double in = 0.12 * s;
        double tg = 0.06 * s * (1.0 + 2.0 * Math.min(1.0, h / hmax));   // вище закручує сильніше
        double vx = Math.max(-0.9, Math.min(0.9, v.x + nx * in + tx * tg));
        double vz = Math.max(-0.9, Math.min(0.9, v.z + nz * in + tz * tg));
        double vy = v.y;
        if (d < capR * 1.4 && h < hmax) {
            double lift = 1.0 - d / (capR * 1.4);
            vy = Math.min(0.55, v.y + 0.09 * s * lift + 0.03 * lift);
        } else if (h >= hmax) {
            vy = Math.min(v.y, 0.1);
        }
        e.setDeltaMovement(vx, vy, vz);
        e.hurtMarked = true;
    }
}
