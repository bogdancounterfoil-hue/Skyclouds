package com.example.skyclouds;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.Iterator;

/**
 * Невидимий вітер: змінюється в часі, підсилюється під час штормів/вихорів,
 * задає швидкість руху хмар, зсуває дощ і відхиляє частинки (наприклад, факели й дим).
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class WindSystem {
    private static double windOffsetBlocks = 0.0;
    private static long lastGameTime = Long.MIN_VALUE;
    private static float currentStrength = 0.35f; // 0.0 (штиль) .. 1.0+ (ураганний порив)

    private WindSystem() {}

    /** Поточна сила вітру (0.0..1.5+). */
    public static float strength() {
        return currentStrength;
    }

    /** Поточний накопичений зсув хмар по осі X у блоках. */
    public static double offsetBlocks() {
        return windOffsetBlocks;
    }

    /** Оновлює силу вітру й зсув хмар за тік. */
    public static void updateTick(ClientLevel level, long gameTime, Vec3 camPos) {
        if (gameTime == lastGameTime) return;
        lastGameTime = gameTime;

        float t = (float) gameTime;
        // Плавні зміни базового вітру + пориви
        float baseWave = CloudRenderer.noise3(
                (float) camPos.x * 0.0015f,
                (float) camPos.z * 0.0015f,
                t * 0.00045f,
                101
        );
        float gust = CloudRenderer.noise3(
                (float) camPos.x * 0.006f,
                (float) camPos.z * 0.006f,
                t * 0.0022f,
                202
        );

        float stormBoost = Storms.maxActiveIntensity(t) * 0.55f;
        float rawStrength = 0.12f + baseWave * 0.55f + Math.max(0.0f, gust - 0.55f) * 0.85f + stormBoost;
        currentStrength = Mth.clamp(rawStrength, 0.05f, 1.5f);

        double baseSpeed = CloudConfig.WIND_SPEED.get();
        double speedMultiplier = 0.35 + currentStrength * 2.15;
        windOffsetBlocks += baseSpeed * speedMultiplier;
    }

    /** Зсув хмар з урахуванням partialTick між тіками. */
    public static double interpolatedOffset(float partialTick) {
        double baseSpeed = CloudConfig.WIND_SPEED.get();
        double speedMultiplier = 0.35 + currentStrength * 2.15;
        return windOffsetBlocks + baseSpeed * speedMultiplier * partialTick;
    }

    public static void reset() {
        windOffsetBlocks = 0.0;
        lastGameTime = Long.MIN_VALUE;
        currentStrength = 0.35f;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.isPaused()) return;
        updateTick(mc.level, mc.level.getGameTime(), mc.player.position());
        affectWorldParticles(mc.level, mc.player.position(), mc.level.getGameTime());
    }

    /** Відхиляє частинки поблизу гравця (іскри/дим від факелів, вогню, димні партикли). */
    private static void affectWorldParticles(ClientLevel level, Vec3 playerPos, long gameTime) {
        if (currentStrength < 0.15f) return;

        BlockPos center = BlockPos.containing(playerPos);
        if (gameTime % 3L == 0L) {
            int radius = 10;
            for (int i = 0; i < 6; i++) {
                int ox = level.random.nextInt(radius * 2 + 1) - radius;
                int oy = level.random.nextInt(7) - 3;
                int oz = level.random.nextInt(radius * 2 + 1) - radius;
                BlockPos pos = center.offset(ox, oy, oz);
                var state = level.getBlockState(pos);
                if (state.is(net.minecraft.world.level.block.Blocks.TORCH)
                        || state.is(net.minecraft.world.level.block.Blocks.WALL_TORCH)
                        || state.is(net.minecraft.world.level.block.Blocks.SOUL_TORCH)
                        || state.is(net.minecraft.world.level.block.Blocks.SOUL_WALL_TORCH)
                        || state.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)
                        || state.is(net.minecraft.world.level.block.Blocks.SOUL_CAMPFIRE)) {
                    double px = pos.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 0.2;
                    double py = pos.getY() + 0.65;
                    double pz = pos.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 0.2;
                    level.addParticle(
                            ParticleTypes.SMOKE,
                            px,
                            py,
                            pz,
                            0.04 * currentStrength,
                            0.015,
                            0.01 * currentStrength
                    );
                }
            }
        }

        try {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            var engine = mc.particleEngine;
            var field = engine.getClass().getDeclaredField("particles");
            field.setAccessible(true);
            Object mapObj = field.get(engine);
            if (mapObj instanceof java.util.Map<?, ?> map) {
                double pushX = 0.018 * currentStrength;
                double pushZ = 0.005 * currentStrength;
                for (Object bucketObj : map.values()) {
                    if (bucketObj instanceof Iterable<?> bucket) {
                        Iterator<?> it = bucket.iterator();
                        while (it.hasNext()) {
                            Object pObj = it.next();
                            if (pObj instanceof Particle p) {
                                var xdField = Particle.class.getDeclaredField("xd");
                                var zdField = Particle.class.getDeclaredField("zd");
                                xdField.setAccessible(true);
                                zdField.setAccessible(true);
                                double xd = xdField.getDouble(p);
                                double zd = zdField.getDouble(p);
                                xdField.setDouble(p, xd + pushX * 0.25);
                                zdField.setDouble(p, zd + pushZ * 0.25);
                            }
                        }
                    }
                }
            }
        } catch (ReflectiveOperationException ignored) {
        }
    }
}
