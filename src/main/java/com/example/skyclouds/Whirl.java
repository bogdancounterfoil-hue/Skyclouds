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
    // висота підйому за силою торнадо EF0..EF5+: від, до (блоків над землею)
    private static final double[] H_LO = {35.0, 67.0, 85.0, 130.0, 150.0, 170.0, 185.0};
    private static final double[] H_HI = {45.0, 80.0, 100.0, 145.0, 165.0, 185.0, 205.0};

    /** Висота підйому для сили ef (дробове EF, 5..6 це EF5+); у межах діапазону свій для кожної істоти. */
    static double maxHeight(double ef, UUID id) {
        double e = Math.max(0.0, Math.min(6.0, ef));
        int i = Math.min(5, (int) e);
        double f = e - i;
        double lo = H_LO[i] + (H_LO[i + 1] - H_LO[i]) * f;
        double hi = H_HI[i] + (H_HI[i + 1] - H_HI[i]) * f;
        double u = ((id.hashCode() & 0xFFFF) / 65535.0);
        return lo + (hi - lo) * u;
    }

    /** Приблизний радіус видимої стінки воронки на висоті h над землею (rc = rbase*1.2+8). */
    static double wall(double rc, double h) {
        double rb = Math.max(0.8, (rc - 8.0) / 1.2);
        double rTip = Math.max(0.6, 0.6 * rb);
        double rTop = (22.0 + 2.0 * rb) * 1.2;
        double tv = Math.max(0.0, Math.min(1.0, h / 160.0));
        return Math.max(rTip, rTop * (0.30 + 0.70 * Math.pow(tv, 0.9)));
    }

    static void apply(Entity e, double k, double ef, double cx, double cz, double rc, double reach, double groundY,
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
        double h = e.getY() - groundY;
        double ring = wall(rc, Math.max(0.0, h)) * 1.12 + 3.0;      // летить по колу ПОЗА стінкою воронки
        double capR = ring + 25.0 + 8.0 * Math.min(5.0, ef);
        reach = Math.max(reach, capR + 20.0);
        if (d > reach || d < 0.01) return;
        double nx = dx / d;
        double nz = dz / d;
        double tx = nz;                 // дотична проти годинникової стрілки
        double tz = -nx;
        double kk = 1.0 - d / reach;
        double s = kk * kk * k * scale;
        double hmax = maxHeight(ef, id);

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
        if (d < capR) {
            // у зоні захоплення не втекти: швидкість різко підтягується до руху всередину й по колу
            double w = 0.18 + 0.30 * (1.0 - d / capR);
            double tsp = (0.35 + 0.06 * Math.min(5.0, ef)) * (scale > 1.0 ? 1.1 : 1.0);
            double rad = Math.max(-0.4, Math.min(0.45, (d - ring) * 0.12));   // до кільця: ззовні всередину, зсередини назовні
            double tvx = nx * rad + tx * tsp;
            double tvz = nz * rad + tz * tsp;
            vx += (tvx - vx) * w;
            vz += (tvz - vz) * w;
        }
        double vy = v.y;
        if (d < capR && h < hmax) {
            double lift = 1.0 - 0.5 * d / capR;
            vy = Math.min(0.5, v.y + 0.115 + 0.09 * lift * Math.max(0.3, Math.min(1.0, s * 3.0)) * (0.6 + 0.1 * k));
        } else if (h >= hmax) {
            vy = Math.min(v.y, 0.1);
        }
        e.setDeltaMovement(vx, vy, vz);
        e.hurtMarked = true;
    }
}
