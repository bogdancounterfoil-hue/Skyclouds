package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Прибирає ванільний дощ і грозу на клієнті: рівні дощу й грози тримаються на нулі, тож ванільні
 * краплі, звуки дощу, потемніння неба й ванільні спалахи грози не малюються. Власні дощ і блискавки мода
 * від цього не залежать. Сервер нічого про це не знає.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class VanillaWeather {
    private VanillaWeather() {}

    private static void clear() {
        if (!CloudConfig.ENABLED.get() || !CloudConfig.NO_VANILLA_WEATHER.get()) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        // setRainLevel виставляє і поточне, і попереднє значення, тож інтерполяції між кадрами немає
        level.setRainLevel(0.0f);
        level.setThunderLevel(0.0f);
    }

    @SubscribeEvent
    public static void onPre(ClientTickEvent.Pre event) {
        clear();
    }

    @SubscribeEvent
    public static void onPost(ClientTickEvent.Post event) {
        clear();
    }
}
