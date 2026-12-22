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
        if (s < 0.04) return;
        // елітри: вітер несе в бік потоку, у шторм відчутно
        if (p.isFallFlying() && lv.canSeeSky(p.blockPosition())) {
            double k = Math.min(0.03, s * 0.04) / s;
            p.setDeltaMovement(p.getDeltaMovement().add(vx * k, 0.0, vz * k));
        }
        if (lv.getGameTime() % 10L != 0L) return;
        MinecraftServer srv = mc.getSingleplayerServer();
        if (srv != null) {
            final UUID id = p.getUUID();
            srv.execute(() -> ServerGust.set(id, vx, vz, srv.overworld().getGameTime()));
        } else if (ClientNet.serverHasMod) {
            PacketDistributor.sendToServer(new Net.GustPayload((float) vx, (float) vz));
        }
    }
}
