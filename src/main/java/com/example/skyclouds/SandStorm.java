package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biomes;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Піщана буря (хабуб). Зароджується над великою пустелею (перевіряється біом гравця), далі це стіна пилу завдовжки
 * ~2600 блоків і заввишки ~500, що йде зі швидкістю 1 блок за секунду. Подія детермінована (клітинка 6000x6000 і 100-хвилинний слот),
 * тож усі гравці в одній пустелі бачать одну й ту саму бурю. Серед пилу видимість падає майже до нуля, сервер дає
 * сліпоту й сповільнення просто неба й насипає пісок; за стіною чи під дахом ефектів немає.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class SandStorm {
    static final float SPEED = 0.05f;        // блоків за тік (1 блок за секунду)
    static final float CELL = 6000.0f;
    static final float SLOT = 120000.0f;
    static final float START = 2800.0f;      // початкова відстань фронту від центру клітинки
    static final float DEPTH = 1100.0f;      // глибина пилової маси за фронтом
    static final float HALF = 1300.0f;       // півширина стіни
    static final float HEIGHT = 520.0f;

    static final class Ev {
        final float cx, cz, dx, dz, t0;

        Ev(float cx, float cz, float ang, float t0) {
            this.cx = cx;
            this.cz = cz;
            this.dx = (float) Math.cos(ang);
            this.dz = (float) Math.sin(ang);
            this.t0 = t0;
        }

        float front(float time) {
            return SPEED * (time - t0) - START;
        }

        boolean alive(float time) {
            return time < t0 + (2.0f * START + DEPTH + 400.0f) / SPEED && time > t0 - 4000.0f;
        }
    }

    static final List<Ev> EVENTS = new ArrayList<>();
    private static final Set<Long> SEEN = new HashSet<>();
    /** Скільки пилу навколо камери 0..1 (для туману). */
    static volatile float fog;
    /** Скільки пилу б'є по гравцю без захисту 0..1. */
    static volatile float hit;

    private SandStorm() {}

    static float rnd(long key, int salt) {
        long h = key * 0x9E3779B97F4A7C15L + salt * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        return (h & 0xFFFFFFL) / (float) 0xFFFFFF;
    }

    static void clear() {
        EVENTS.clear();
        SEEN.clear();
        fog = 0.0f;
        hit = 0.0f;
    }

    /** Густина пилу 0..1 у світовій точці (x, z) в момент time. */
    static float dustAt(Ev e, double x, double z, float time) {
        float rx = (float) (x - e.cx);
        float rz = (float) (z - e.cz);
        float along = rx * e.dx + rz * e.dz;
        float perp = -rx * e.dz + rz * e.dx;
        float behind = e.front(time) - along;
        if (behind < 0.0f) return 0.0f;
        float depth = Math.min(1.0f, behind / 60.0f)
                * (1.0f - Storms.smooth01((behind - DEPTH * 0.5f) / (DEPTH * 0.5f)));
        float edge = 1.0f - Storms.smooth01((Math.abs(perp) - HALF * 0.8f) / (HALF * 0.2f + 1.0f));
        return Mth.clamp(depth * edge, 0.0f, 1.0f);
    }

    private static boolean desert(ClientLevel lv, BlockPos pos) {
        var biome = lv.getBiome(pos);
        return biome.is(Biomes.DESERT) || biome.is(BiomeTags.IS_BADLANDS);
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel lv = mc.level;
        LocalPlayer p = mc.player;
        if (lv == null || p == null) {
            if (!EVENTS.isEmpty()) clear();
            return;
        }
        if (!CloudConfig.ENABLED.get()) {
            fog = 0.0f;
            hit = 0.0f;
            return;
        }
        long gt = lv.getGameTime();
        float time = (float) gt;
        if (gt % 20L == 0L && CloudConfig.SANDSTORMS.get() && desert(lv, p.blockPosition())) spawn(p.getX(), p.getZ(), time);
        EVENTS.removeIf(e -> !e.alive(time));
        float best = 0.0f;
        Ev bestEv = null;
        for (Ev e : EVENTS) {
            float d = dustAt(e, p.getX(), p.getZ(), time);
            if (d > best) {
                best = d;
                bestEv = e;
            }
        }
        float sheltered = 0.0f;
        if (bestEv != null && best > 0.0f) {
            sheltered = shelter(lv, p, bestEv) ? 1.0f : 0.0f;
        }
        fog += ((best * (1.0f - 0.65f * sheltered)) - fog) * 0.05f;
        hit = best * (1.0f - sheltered);
        if (fog < 0.002f) fog = 0.0f;
        if (gt % 20L == 0L && best > 0.03f) {
            ClientNet.sendSand(best, hit > 0.12f);
        }
    }

    /** Захист: дах над головою або суцільний блок з навітряного боку (звідки йде пил). */
    private static boolean shelter(ClientLevel lv, LocalPlayer p, Ev e) {
        BlockPos head = BlockPos.containing(p.getX(), p.getEyeY(), p.getZ());
        if (!lv.canSeeSky(head)) return true;
        for (int s = 1; s <= 3; s++) {
            int bx = (int) Math.floor(p.getX() - e.dx * s);
            int bz = (int) Math.floor(p.getZ() - e.dz * s);
            BlockPos feet = new BlockPos(bx, (int) Math.floor(p.getY()), bz);
            if (lv.getBlockState(feet).canOcclude() && lv.getBlockState(feet.above()).canOcclude()) return true;
        }
        return false;
    }

    private static void spawn(double px, double pz, float time) {
        int cxi = (int) Math.floor(px / CELL);
        int czi = (int) Math.floor(pz / CELL);
        long slotNow = (long) Math.floor(time / SLOT);
        float summer = Seasons.summer();
        float winter = Seasons.winter();
        float prob = 0.30f * (0.45f + 0.55f * summer) * (1.0f - 0.8f * winter);
        for (long slot = slotNow - 1; slot <= slotNow; slot++) {
            long key = (cxi * 73856093L) ^ (czi * 19349663L) ^ (slot * 83492791L);
            if (!SEEN.add(key)) continue;
            if (rnd(key, 1) >= prob) continue;
            float t0 = slot * SLOT + rnd(key, 2) * 25000.0f;
            Ev e = new Ev((cxi + 0.5f) * CELL + (rnd(key, 3) - 0.5f) * 1500.0f,
                    (czi + 0.5f) * CELL + (rnd(key, 4) - 0.5f) * 1500.0f, rnd(key, 5) * Mth.TWO_PI, t0);
            if (e.alive(time)) EVENTS.add(e);
        }
    }

    /** Команда /vortex summon sandstorm: буря з'являється попереду гравця й іде на нього. */
    static void summon(double px, double pz, float time) {
        float ang = (float) (Math.random() * Mth.TWO_PI);
        float dx = (float) Math.cos(ang);
        float dz = (float) Math.sin(ang);
        // фронт стартує на відстані START від центру проти руху; ставимо центр так, щоб на старті фронт був за 1500 блоків від гравця
        Ev e = new Ev((float) px + dx * (START - 1500.0f), (float) pz + dz * (START - 1500.0f), ang, time);
        EVENTS.add(e);
    }
}
