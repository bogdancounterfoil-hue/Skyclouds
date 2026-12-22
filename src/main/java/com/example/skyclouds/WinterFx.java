package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Зимові явища на клієнті: у морозні ранки (коли в повітрі туман) під відкритим небом літають блискучі
 * крижинки ("алмазний пил"). Поки йде сніг, їх немає.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class WinterFx {
    private WinterFx() {}

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel lv = mc.level;
        LocalPlayer p = mc.player;
        if (lv == null || p == null || mc.isPaused() || !CloudConfig.ICE_DUST.get()) return;
        float winter = Seasons.winter();
        if (winter < 0.4f) return;
        long gt = lv.getGameTime();
        float t = (float) gt;
        // під снігопадом крижинок немає
        if (Storms.rainIntensity((float) (p.getX() - Wind.offsetX((long) t)), (float) (p.getZ() - Wind.offsetZ((long) t)), t) > 0.05f) return;
        float mist = Seasons.mist();
        if (mist < 0.1f) return;
        // лише під чистим небом: під хмарами й опадами це були б "сніжинки з повітря", а не з хмар
        if (Storms.intensity((float) (p.getX() - Wind.offsetX((long) t)), (float) (p.getZ() - Wind.offsetZ((long) t)), t) > 0.04f) return;
        BlockPos pos = p.blockPosition();
        if (!lv.canSeeSky(pos)) return;
        int n = (int) (mist * winter * 3.0f);
        if (n <= 0 && Math.random() < mist * winter) n = 1;
        for (int i = 0; i < n; i++) {
            double x = p.getX() + (Math.random() - 0.5) * 20.0;
            double y = p.getY() + Math.random() * 5.0 - 1.0;
            double z = p.getZ() + (Math.random() - 0.5) * 20.0;
            lv.addParticle(ParticleTypes.SNOWFLAKE, x, y, z,
                    (Math.random() - 0.5) * 0.01, -0.005 - Math.random() * 0.01, (Math.random() - 0.5) * 0.01);
        }
    }
}
