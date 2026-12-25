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
            .defineInRange("cloudDistance", 2400, 0, 4000);

    public static final ModConfigSpec.IntValue HEIGHT = B
            .comment("Cloud base height")
            .defineInRange("cloudBaseHeight", 150, 70, 320);

    public static final ModConfigSpec.DoubleValue COVERAGE = B
            .comment("Sky coverage (0.1 - 0.9)")
            .defineInRange("coverage", 0.5, 0.1, 0.9);

    public static final ModConfigSpec.DoubleValue WIND_SPEED = B
            .comment("Base wind speed in blocks per tick. The real wind changes over time between 0.3x and 3x of this value")
            .defineInRange("windSpeed", 0.05, 0.0, 2.0);

    public static final ModConfigSpec.BooleanValue VOLUMETRIC = B
            .comment("Volumetric clouds drawn by a shader in fair weather (heavier on the GPU, falls back to normal clouds if the shader fails).")
            .define("volumetricCloudsOn", true);

    public static final ModConfigSpec.DoubleValue VOL_SCALE = B
            .comment("Resolution of the volumetric clouds relative to the screen (0.35 - 1.0). 0.5 = four times fewer pixels (faster, grainier), 0.7 = balanced, 1.0 = sharpest")
            .defineInRange("volumetricResolution", 0.7, 0.35, 1.0);

    public static final ModConfigSpec.IntValue VOL_QUALITY = B
            .comment("Volumetric cloud quality 1-3 (ray steps 18/26/36). Lower = faster")
            .defineInRange("volumetricQualityLevel", 2, 1, 3);

    public static final ModConfigSpec.BooleanValue NATURAL_STORMS = B
            .comment("Storms form on their own from clouds. Summoned storms (/vortex summon) work either way")
            .define("naturalStorms", true);

    public static final ModConfigSpec.DoubleValue STORM_FREQUENCY = B
            .comment("How often natural storms appear (0 = never, 1 = very often)")
            .defineInRange("stormFrequency", 0.7, 0.0, 1.0);

    public static final ModConfigSpec.BooleanValue NATURAL_SEVERE = B
            .comment("Supercells (some with tornadoes) and squall lines form on their own")
            .define("naturalSevere", true);

    public static final ModConfigSpec.DoubleValue SEVERE_FREQUENCY = B
            .comment("How often natural supercells and squall lines appear (0 = never, 1 = often)")
            .defineInRange("severeFrequency", 0.6, 0.0, 1.0);

    public static final ModConfigSpec.BooleanValue TORNADO_DAMAGE = B
            .comment("Tornadoes strip blocks near the player by wind speed (client side only) and scour grass")
            .define("tornadoDamage", true);

    public static final ModConfigSpec.BooleanValue NO_VANILLA_WEATHER = B
            .comment("Hide vanilla Minecraft rain, thunder and their sounds on the client (the mod draws its own weather)")
            .define("removeVanillaWeather", true);

    public static final ModConfigSpec.BooleanValue RAIN = B
            .comment("Draw rain (and play rain sound) under storm clouds")
            .define("rain", true);

    public static final ModConfigSpec.IntValue HORIZON_DISTANCE = B
            .comment("How far (blocks) the cheap horizon cloud layer reaches; 0 = off")
            .defineInRange("skyRange", 10000, 0, 16000);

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

    public static final ModConfigSpec.BooleanValue NATURAL_HURRICANES = B
            .comment("Hurricanes can form on their own in the warmest, most humid weeks of summer")
            .define("naturalHurricanes", true);

    public static final ModConfigSpec.BooleanValue RAINBOWS = B
            .comment("Rainbows when the sun is low and it rains on the opposite side of the sky")
            .define("rainbows", true);

    public static final ModConfigSpec.BooleanValue SANDSTORMS = B
            .comment("Sandstorms can roll over deserts and badlands")
            .define("sandstorms", true);

    public static final ModConfigSpec.BooleanValue MORNING_MIST = B
            .comment("Mist in the early morning")
            .define("morningMist", true);

    public static final ModConfigSpec.BooleanValue BODY_TEMPERATURE = B
            .comment("Body temperature system (hot and cold damage, the square next to the hotbar)")
            .define("bodyTemperature", true);

    public static final ModConfigSpec.BooleanValue ICE_DUST = B
            .comment("Sparkling ice crystals in the air on freezing winter mornings")
            .define("iceDust", true);

    public static final ModConfigSpec SPEC = B.build();

    private CloudConfig() {}
}
