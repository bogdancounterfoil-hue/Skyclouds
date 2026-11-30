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
            .comment("Base wind speed in blocks per tick. The real wind changes over time between 0.3x and 3x of this value")
            .defineInRange("windSpeed", 0.05, 0.0, 2.0);

    public static final ModConfigSpec.BooleanValue NATURAL_STORMS = B
            .comment("Storms form on their own from clouds. Summoned storms (/vortex summon) work either way")
            .define("naturalStorms", true);

    public static final ModConfigSpec.DoubleValue STORM_FREQUENCY = B
            .comment("How often natural storms appear (0 = never, 1 = very often)")
            .defineInRange("stormFrequency", 0.7, 0.0, 1.0);

    public static final ModConfigSpec.BooleanValue RAIN = B
            .comment("Draw rain (and play rain sound) under storm clouds")
            .define("rain", true);

    public static final ModConfigSpec.IntValue HORIZON_DISTANCE = B
            .comment("How far (blocks) the cheap horizon cloud layer reaches; 0 = off")
            .defineInRange("horizonRange", 6000, 0, 12000);

    public static final ModConfigSpec.BooleanValue RAIN_SHAFTS = B
            .comment("Draw light-grey rain columns under storms, visible from far away")
            .define("rainShafts", true);

    public static final ModConfigSpec.BooleanValue LIGHTNING = B
            .comment("Draw branching lightning on and under storm clouds")
            .define("lightning", true);

    public static final ModConfigSpec.BooleanValue SQUALL_DAMAGE = B
            .comment("Severe squalls (stage 3) strip leaves from trees near the player (client side only)")
            .define("squallDamage", true);

    public static final ModConfigSpec.BooleanValue WIND_PARTICLES = B
            .comment("Wind pushes particles (torch flames, smoke, sparks)")
            .define("windParticles", true);

    public static final ModConfigSpec SPEC = B.build();

    private CloudConfig() {}
}
