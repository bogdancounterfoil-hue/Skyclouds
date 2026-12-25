package com.example.skyclouds;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

/**
 * Погодний мод: хмари, шторми, торнадо. Клієнт малює, сервер (якщо мод на ньому є) змінює світ.
 * Рендер знаходиться в {@link CloudRenderer}, налаштування в {@link CloudConfig}.
 */
@Mod(SkyCloudsMod.MOD_ID)
public class SkyCloudsMod {
    public static final String MOD_ID = "skyclouds";

    public SkyCloudsMod(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, CloudConfig.SPEC);
        container.registerConfig(ModConfig.Type.COMMON, WorldConfig.SPEC);
        modBus.addListener(Net::register);
        ModBlocks.register(modBus);
        if (FMLEnvironment.dist == Dist.CLIENT) modBus.addListener(ClientBlocks::renderers);
        if (FMLEnvironment.dist == Dist.CLIENT) modBus.addListener(VolClouds::onShaders);
    }
}
