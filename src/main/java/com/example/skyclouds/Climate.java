package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Клімат місця: наскільки тут сприятливо для сильних гроз і торнадо. Рахується на сервері.
 *
 * Тепло й вологе повітря дає шанс на торнадо вищий, холод майже забороняє, пустеля суха, тож теж гірше.
 * Вологість беремо з води навколо (річки, озера, море випаровуються), а сезон поки сталий:
 * {@link #season()} це місце, куди потім підключиться зима, весна, літо й осінь.
 */
final class Climate {
    private Climate() {}

    /** Множник сезону 0..1.3. Поки завжди тепле літо; потім тут буде справжній календар. */
    static float season() {
        return 1.0f;
    }

    /** Частка води навколо точки 0..1 (випадкові проби на поверхні в радіусі ~130 блоків). */
    static float waterNearby(ServerLevel level, double x, double z) {
        java.util.Random r = new java.util.Random(Double.doubleToLongBits(x) * 31L + Double.doubleToLongBits(z));
        int water = 0;
        int seen = 0;
        for (int i = 0; i < 60; i++) {
            int bx = (int) Math.floor(x + (r.nextDouble() - 0.5) * 260.0);
            int bz = (int) Math.floor(z + (r.nextDouble() - 0.5) * 260.0);
            BlockPos probe = new BlockPos(bx, 64, bz);
            if (!level.hasChunkAt(probe)) continue;
            int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
            seen++;
            if (level.getBlockState(new BlockPos(bx, h - 1, bz)).getBlock() == Blocks.WATER) water++;
        }
        return seen == 0 ? 0.0f : water / (float) seen;
    }

    /** Схильність до торнадо 0..~1.4: тепло, вологість, сезон. */
    static float tornadoFactor(ServerLevel level, double x, double z) {
        Biome biome = level.getBiome(new BlockPos((int) Math.floor(x), 64, (int) Math.floor(z))).value();
        float temp = biome.getBaseTemperature();
        float warm;
        if (temp < 0.15f) warm = 0.10f;                              // сніг і крига
        else if (temp < 0.5f) warm = 0.10f + (temp - 0.15f) / 0.35f * 0.60f;   // холодні біоми
        else if (temp <= 1.1f) warm = 0.70f + (temp - 0.5f) / 0.6f * 0.30f;   // помірні й теплі: найкраще
        else warm = 0.70f;                                             // пустелі й савани сухіші
        float humid = 0.75f + Math.min(0.5f, waterNearby(level, x, z) * 2.5f);
        if (!biome.hasPrecipitation()) humid *= 0.7f;
        return Mth.clamp(warm * humid * season(), 0.05f, 1.4f);
    }
}
