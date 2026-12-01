package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.material.FogType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;

/**
 * Серпанок під сильною грозою: коли ви стоїте під дощовим стовпом великої грози чи суперкомірки,
 * видимість вдалину різко падає, ніби все потонуло в зливі.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class StormFog {
    private static final float TARGET_FAR = 36.0f;   // дальність видимості в повну зливу, блоків
    private static float factor;

    private StormFog() {}

    /** Викликається раз на кадр: target 0..1 це бажана сила серпанку, змінюється плавно. */
    static void update(float target) {
        factor += (target - factor) * 0.04f;
        if (factor < 0.002f) factor = 0.0f;
    }

    static void reset() {
        factor = 0.0f;
    }

    /** У зливі туман темно-сірий, а не блакитний: крізь нього майже нічого не видно. */
    @SubscribeEvent
    public static void onFogColor(ViewportEvent.ComputeFogColor event) {
        if (factor <= 0.01f || !CloudConfig.ENABLED.get()) return;
        float t = Mth.clamp(factor * 1.5f, 0.0f, 1.0f);
        float avg = (event.getRed() + event.getGreen() + event.getBlue()) / 3.0f;
        float lum = Mth.clamp(avg / 0.7f, 0.2f, 1.0f);
        float gray = 0.26f * lum;
        event.setRed(Mth.lerp(t, event.getRed(), gray));
        event.setGreen(Mth.lerp(t, event.getGreen(), gray * 1.02f));
        event.setBlue(Mth.lerp(t, event.getBlue(), gray * 1.10f));
    }

    @SubscribeEvent
    public static void onFog(ViewportEvent.RenderFog event) {
        if (factor <= 0.01f || !CloudConfig.ENABLED.get()) return;
        if (event.getMode() != FogRenderer.FogMode.FOG_TERRAIN) return;
        if (Minecraft.getInstance().level == null) return;
        if (event.getType() != FogType.NONE) return;
        float far = event.getFarPlaneDistance();
        if (far <= TARGET_FAR) return;
        float nf = far + (TARGET_FAR - far) * factor;
        event.setFarPlaneDistance(nf);
        event.setNearPlaneDistance(Math.min(event.getNearPlaneDistance(), nf * 0.1f));
        // без cancel NeoForge ігнорує змінені значення туману
        event.setCanceled(true);
    }
}
