package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Діагностика на клієнті: повідомлення в чат (виклик лише з клієнтського коду). */
final class ClientDebug {
    private ClientDebug() {}

    /** Чи знає гра звук сирени (sounds.json знайдено й у ньому є запис). */
    static boolean soundKnown() {
        return Minecraft.getInstance().getSoundManager().getSoundEvent(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "siren")) != null;
    }

    static void say(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal("[Vortex] " + text), false);
    }
}
