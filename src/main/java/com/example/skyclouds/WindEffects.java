package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.BlockPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Queue;

/**
 * Вітер зносить частинки: полум'я й дим факелів, вогнища, іскри, бризки.
 * Поля частинок беруться через reflection один раз і кешуються, тому це дешево.
 * Якщо щось не знайдено, ефект просто вимикається і гру не ламає.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class WindEffects {
    private static final double PUSH = 0.045;    // прискорення частинки на 1 блок/тік вітру
    private static final double SHELTER = 0.25;  // у закритому місці вітер слабший
    private static final double MAX_ACCEL = 0.01;

    private static boolean failed;
    private static Field particlesField;
    private static Field xdField;
    private static Field zdField;

    private WindEffects() {}

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (failed || !CloudConfig.ENABLED.get() || !CloudConfig.WIND_PARTICLES.get()) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || mc.isPaused()) return;

        double vx = Wind.localX();
        double vz = Wind.localZ();
        if (vx * vx + vz * vz < 1.0e-6) return;

        BlockPos pos = BlockPos.containing(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ());
        double k = level.canSeeSky(pos) ? 1.0 : SHELTER;
        double ax = clamp(vx * PUSH * k);
        double az = clamp(vz * PUSH * k);

        try {
            ParticleEngine engine = mc.particleEngine;
            if (particlesField == null) {
                particlesField = ParticleEngine.class.getDeclaredField("particles");
                particlesField.setAccessible(true);
                xdField = Particle.class.getDeclaredField("xd");
                zdField = Particle.class.getDeclaredField("zd");
                xdField.setAccessible(true);
                zdField.setAccessible(true);
            }
            Object map = particlesField.get(engine);
            if (!(map instanceof Map<?, ?> m)) return;
            for (Object q : m.values()) {
                if (!(q instanceof Queue<?> queue)) continue;
                for (Object o : queue) {
                    if (o instanceof Particle p) {
                        xdField.setDouble(p, xdField.getDouble(p) + ax);
                        zdField.setDouble(p, zdField.getDouble(p) + az);
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed = true;
        }
    }

    private static double clamp(double v) {
        return Math.max(-MAX_ACCEL, Math.min(MAX_ACCEL, v));
    }
}
