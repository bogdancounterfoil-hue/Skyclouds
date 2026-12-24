package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.server.MinecraftServer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.UUID;

/** Вітер біля гравця: зносить його на елітрах і повідомляє серверу, щоб той зносив стріли й снаряди. */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class WindGusts {
    private WindGusts() {}

    private static long lastHowl;

    /** Звуки вітру й бризки на воді: вітер у листі й проводах, скрип дерева, піна на хвилях. */
    private static void ambient(ClientLevel lv, LocalPlayer p, double s, double vx, double vz, boolean sky, long gt) {
        if (s < 0.09) return;
        net.minecraft.util.RandomSource rnd = lv.random;
        float k = Storms.smooth01((float) ((s - 0.09) / 0.30));
        if (gt - lastHowl >= 110L) {
            lastHowl = gt;
            lv.playLocalSound(p.blockPosition(), ModBlocks.WIND_HOWL_SOUND.get(), net.minecraft.sounds.SoundSource.WEATHER,
                    (0.15f + 0.85f * k) * (sky ? 1.0f : 0.35f), 0.85f + 0.3f * rnd.nextFloat(), false);
        }
        if (gt % 20L == 0L && s >= 0.16 && rnd.nextFloat() < 0.30f * k + 0.1f) {
            for (int i = 0; i < 8; i++) {
                net.minecraft.core.BlockPos q = p.blockPosition().offset(rnd.nextInt(29) - 14, rnd.nextInt(9) - 3, rnd.nextInt(29) - 14);
                net.minecraft.world.level.block.state.BlockState st = lv.getBlockState(q);
                if (st.is(net.minecraft.tags.BlockTags.LOGS) || st.is(net.minecraft.tags.BlockTags.PLANKS)) {
                    lv.playLocalSound(q, ModBlocks.CREAK_SOUND.get(), net.minecraft.sounds.SoundSource.BLOCKS,
                            0.25f + 0.45f * k, 0.7f + 0.4f * rnd.nextFloat(), false);
                    break;
                }
            }
        }
        // піна й бризки зривають із води
        if (s >= 0.12 && gt % 2L == 0L) {
            double dx = vx / s;
            double dz = vz / s;
            for (int i = 0; i < 6; i++) {
                int x = (int) Math.floor(p.getX()) + rnd.nextInt(37) - 18;
                int z = (int) Math.floor(p.getZ()) + rnd.nextInt(37) - 18;
                int h = lv.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z);
                net.minecraft.core.BlockPos q = new net.minecraft.core.BlockPos(x, h - 1, z);
                if (!lv.getFluidState(q).is(net.minecraft.tags.FluidTags.WATER)) continue;
                lv.addParticle(net.minecraft.core.particles.ParticleTypes.SPLASH, x + 0.5, h + 0.05, z + 0.5,
                        dx * 0.25 * k, 0.12 + 0.1 * rnd.nextDouble(), dz * 0.25 * k);
            }
        }
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel lv = mc.level;
        LocalPlayer p = mc.player;
        if (lv == null || p == null || mc.isPaused() || !CloudConfig.ENABLED.get()) return;
        final double vx = Wind.localX();
        final double vz = Wind.localZ();
        double s = Math.sqrt(vx * vx + vz * vz);
        long gt = lv.getGameTime();
        boolean sky = lv.canSeeSky(p.blockPosition());
        // вітер, що тягне по землі (зони найсильнішого вітру торнадо, шквалів, циклонів)
        double fx = 0.0;
        double fz = 0.0;
        if (WorldConfig.WIND_PROJECTILES.get()) {
            float xs = (float) (p.getX() - Wind.offsetX(gt));
            float zs = (float) (p.getZ() - Wind.offsetZ(gt));
            Storms.drag(xs, zs, (float) gt);
            float f = Storms.smooth01((Storms.dragMph - 55.0f) / 90.0f);
            if (f > 0.0f && !p.isInWater() && !p.isFallFlying() && !p.getAbilities().flying && !p.isPassenger()) {
                double a = 0.04 * f * (sky ? 1.0 : 0.2) * (p.isShiftKeyDown() ? 0.35 : 1.0);
                fx = Storms.dragX * a;
                fz = Storms.dragZ * a;
                // тягне горизонтально, не піднімає: у стрибку несе, потім падає
                p.setDeltaMovement(p.getDeltaMovement().add(fx, 0.0, fz));
            }
        }
        // елітри: вітер несе в бік потоку, у шторм відчутно
        if (s >= 0.04 && p.isFallFlying() && sky) {
            double k = Math.min(0.03, s * 0.04) / s;
            p.setDeltaMovement(p.getDeltaMovement().add(vx * k, 0.0, vz * k));
        }
        ambient(lv, p, s, vx, vz, sky, gt);
        if (gt % 10L != 0L) return;
        final float hail = Math.min(1.5f, Storms.hailAt((float) (p.getX() - Wind.offsetX(gt)), (float) (p.getZ() - Wind.offsetZ(gt)), (float) gt));
        if (s < 0.04 && fx == 0.0 && fz == 0.0 && hail < 0.35f) return;
        MinecraftServer srv = mc.getSingleplayerServer();
        final double sfx = fx;
        final double sfz = fz;
        if (srv != null) {
            final UUID id = p.getUUID();
            srv.execute(() -> ServerGust.set(id, vx, vz, sfx, sfz, hail, srv.overworld().getGameTime()));
        } else if (ClientNet.serverHasMod) {
            PacketDistributor.sendToServer(new Net.GustPayload((float) vx, (float) vz, (float) fx, (float) fz, hail));
        }
    }
}
