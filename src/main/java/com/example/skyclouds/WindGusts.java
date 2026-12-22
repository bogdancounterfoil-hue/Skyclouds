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
        if (gt % 10L != 0L) return;
        if (s < 0.04 && fx == 0.0 && fz == 0.0) return;
        MinecraftServer srv = mc.getSingleplayerServer();
        final double sfx = fx;
        final double sfz = fz;
        if (srv != null) {
            final UUID id = p.getUUID();
            srv.execute(() -> ServerGust.set(id, vx, vz, sfx, sfz, srv.overworld().getGameTime()));
        } else if (ClientNet.serverHasMod) {
            PacketDistributor.sendToServer(new Net.GustPayload((float) vx, (float) vz, (float) fx, (float) fz));
        }
    }
}
