package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.ArrayList;

/**
 * Грім синхронний зі спалахом: світло видно одразу, а звук іде зі швидкістю звуку (близько 17 блоків за тік),
 * тож далека блискавка гримить із запізненням. Поблизу додається різкий тріск, здалеку довгий розкат.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class Thunder {
    private static final float SOUND_SPEED = 17.0f;   // блоків за тік
    private static final int MAX_WAIT = 300;          // тіків, після яких грім уже не грає

    private static final class Pending {
        float xs;
        float zs;
        long start;
        long rumbleAt = -1L;
        float rumbleVol;
        float rumblePitch;
        float rumbleDx;
        float rumbleDz;
    }

    private static final ArrayList<Pending> LIST = new ArrayList<>();

    private Thunder() {}

    static void clear() {
        LIST.clear();
    }

    /** Блискавка спалахнула в точці (xs, zs) простору хмар. */
    static void schedule(float xs, float zs, long startTick) {
        if (LIST.size() > 24) LIST.remove(0);
        Pending p = new Pending();
        p.xs = xs;
        p.zs = zs;
        p.start = startTick;
        LIST.add(p);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || mc.isPaused() || LIST.isEmpty()) return;
        long now = level.getGameTime();
        double px = mc.player.getX();
        double py = mc.player.getY();
        double pz = mc.player.getZ();
        double ox = Wind.x(0.0f);
        double oz = Wind.z(0.0f);

        for (int i = LIST.size() - 1; i >= 0; i--) {
            Pending p = LIST.get(i);
            long age = now - p.start;
            if (age > MAX_WAIT + 40 || age < -5) {
                LIST.remove(i);
                continue;
            }
            if (p.rumbleAt >= 0L) {
                if (now >= p.rumbleAt) {
                    level.playLocalSound(px + p.rumbleDx, py + 8.0, pz + p.rumbleDz,
                            SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.WEATHER, p.rumbleVol, p.rumblePitch, false);
                    LIST.remove(i);
                }
                continue;
            }
            double dx = p.xs + ox - px;
            double dz = p.zs + oz - pz;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (age * SOUND_SPEED < dist) continue;   // звук ще в дорозі

            float nx = dist > 1.0e-3 ? (float) (dx / dist) : 1.0f;
            float nz = dist > 1.0e-3 ? (float) (dz / dist) : 0.0f;
            float place = (float) Math.min(dist, 24.0);
            float vol = Mth.clamp(3.2f - (float) dist / 1100.0f, 0.7f, 3.2f);
            float pitch = Mth.clamp(1.0f - (float) dist / 6000.0f, 0.55f, 1.0f) * (0.92f + 0.16f * (float) Math.random());
            if (dist < 260.0) {
                level.playLocalSound(px + nx * place, py + 8.0, pz + nz * place,
                        SoundEvents.LIGHTNING_BOLT_IMPACT, SoundSource.WEATHER, 2.0f + 2.0f * (1.0f - (float) dist / 260.0f),
                        0.9f + 0.2f * (float) Math.random(), false);
            }
            level.playLocalSound(px + nx * place, py + 8.0, pz + nz * place,
                    SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.WEATHER, vol, pitch, false);
            if (dist > 450.0) {
                // довгий розкат: другий, нижчий і тихіший удар услід
                p.rumbleAt = now + 14 + (long) (Math.random() * 12.0);
                p.rumbleVol = vol * 0.6f;
                p.rumblePitch = pitch * 0.72f;
                p.rumbleDx = nx * place;
                p.rumbleDz = nz * place;
            } else {
                LIST.remove(i);
            }
        }
    }
}
