package com.example.skyclouds;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Налаштування світу (сервера): те, що змінює блоки й гравців. Файл skyclouds-common.toml у папці config
 * (на сервері лежить у його папці config, і діють саме його значення).
 */
public final class WorldConfig {
    private static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue SEASONAL_SNOW = B
            .comment("Snow covers the loaded world in winter and melts in spring")
            .define("seasonalSnow", true);

    public static final ModConfigSpec.BooleanValue FREEZING_WATER = B
            .comment("Rivers, lakes and seas freeze from the shore in winter and thaw in spring")
            .define("freezingWater", true);

    public static final ModConfigSpec.DoubleValue ICE_REACH = B
            .comment("How far ice grows from the shore compared to the default (0.1 = thin edge, 3 = almost everything)")
            .defineInRange("iceReach", 1.0, 0.1, 3.0);

    public static final ModConfigSpec.BooleanValue FLOODS = B
            .comment("Long heavy rain makes rivers and lakes overflow their banks, then the water recedes")
            .define("floods", true);

    public static final ModConfigSpec.IntValue FLOOD_SOURCES = B
            .comment("Most overflow water sources at one time (the bigger, the larger the flood)")
            .defineInRange("floodSources", 24, 0, 96);

    public static final ModConfigSpec.BooleanValue LIGHTNING_EFFECTS = B
            .comment("Lightning that reaches the ground hurts things nearby, sets them on fire, and can start fires on dry ground")
            .define("lightningEffects", true);

    public static final ModConfigSpec.BooleanValue WIND_TREES = B
            .comment("Violent wind snaps trees (about 75 mph and more)")
            .define("windBreaksTrees", true);

    public static final ModConfigSpec.BooleanValue FREEZING_RAIN = B
            .comment("Cold rain in late autumn and early spring slows players outside and ices up leaves")
            .define("freezingRain", true);

    public static final ModConfigSpec.BooleanValue SAND_DRIFTS = B
            .comment("Sandstorms pile sand near players (it blows away after the storm)")
            .define("sandDrifts", true);

    public static final ModConfigSpec.BooleanValue DROUGHT = B
            .comment("Summer droughts: grass and flowers wither, lawns turn to dirt, rare dry-season wildfires")
            .define("drought", true);

    public static final ModConfigSpec.BooleanValue WIND_PROJECTILES = B
            .comment("Strong wind carries arrows and thrown things and pushes elytra flyers")
            .define("windProjectiles", true);

    public static final ModConfigSpec.BooleanValue WILDFIRES = B
            .comment("Fires spread along the wind (faster in drought, stopped by rain) and throw embers")
            .define("wildfires", true);

    public static final ModConfigSpec.BooleanValue WAVES = B
            .comment("Storm waves of real water run onto the shore when the wind blows from the sea (up to 1 block)")
            .define("waves", true);

    public static final ModConfigSpec.BooleanValue NATURAL_TSUNAMI = B
            .comment("Rare natural tsunamis (about once per 13 hours of play), with a 20 second warning")
            .define("naturalTsunami", true);

    public static final ModConfigSpec.BooleanValue WAVE_DESTRUCTION = B
            .comment("Waves permanently destroy weak blocks (plants, glass, wood, ...). Blocks with inventories are never destroyed")
            .define("waveDestruction", true);

    public static final ModConfigSpec SPEC = B.build();

    private WorldConfig() {}
}
