package com.example.skyclouds;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

@Mod(SkyCloudsMod.MOD_ID)
public class SkyCloudsMod {
    public static final String MOD_ID = "skyclouds";

    public SkyCloudsMod(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, CloudConfig.SPEC);
    }
}
