package com.example.skyclouds;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class CloudConfig {
    private static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue ENABLED = B
            .comment("Enable mod clouds")
            .define("enabled", true);

    public static final ModConfigSpec.IntValue RADIUS = B
            .comment("Detailed cloud radius in cells (1 cell = 6 blocks). Lower = faster")
            .defineInRange("radiusCells", 28, 8, 64);

    public static final ModConfigSpec.IntValue FAR_DISTANCE = B
            .comment("Distance in blocks to which low-detail distant clouds are drawn. 0 = off. Lower = faster")
            .defineInRange("farDistance", 1000, 0, 2000);

    public static final ModConfigSpec.IntValue HEIGHT = B
            .comment("Cloud base height")
            .defineInRange("cloudBaseHeight", 150, 70, 320);

    public static final ModConfigSpec.DoubleValue COVERAGE = B
            .comment("Sky coverage (0.1 - 0.9)")
            .defineInRange("coverage", 0.5, 0.1, 0.9);

    public static final ModConfigSpec.DoubleValue WIND_SPEED = B
            .comment("Wind speed, blocks per tick")
            .defineInRange("windSpeed", 0.05, 0.0, 2.0);

    public static final ModConfigSpec.BooleanValue NATURAL_STORMS = B
            .comment("Storms form on their own from clouds. Summoned storms (/vortex summon) work either way")
            .define("naturalStorms", true);

    public static final ModConfigSpec.BooleanValue RAIN = B
            .comment("Draw rain (and play rain sound) under storm clouds")
            .define("rain", true);

    public static final ModConfigSpec SPEC = B.build();

    private CloudConfig() {}
}
