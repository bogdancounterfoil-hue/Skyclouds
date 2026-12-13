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

    /** Діагностика звуку: чи є файл і окремий пробний запуск як звуку інтерфейсу (без позиції). */
    static void soundTest() {
        Minecraft mc = Minecraft.getInstance();
        boolean file = mc.getResourceManager().getResource(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "sounds/siren.ogg"))
                .isPresent();
        say("файл sounds/siren.ogg: " + (file ? "Є" : "НЕМАЄ"));
        mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                ModBlocks.SIREN_SOUND.get(), 1.0f, 1.0f));
        say("пробний запуск як звук інтерфейсу (без позиції) виконано");
    }

    static void say(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal("[Vortex] " + text), false);
    }
}
