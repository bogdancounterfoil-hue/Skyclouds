package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/** Квадратик температури біля хотбара: білий комфорт, тепліше жовтий, помаранчевий, червоний; холодніше блакитний, синій, темно-синій. */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class TemperatureHud {
    private TemperatureHud() {}

    @SubscribeEvent
    public static void onGui(RenderGuiLayerEvent.Post event) {
        if (!event.getName().equals(VanillaGuiLayers.HOTBAR)) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.isSpectator() || !CloudConfig.ENABLED.get() || !CloudConfig.BODY_TEMPERATURE.get()) return;
        GuiGraphics g = event.getGuiGraphics();
        int x = g.guiWidth() / 2 + 96;
        int y = g.guiHeight() - 20;
        g.fill(x - 1, y - 1, x + 10, y + 10, 0xFF202020);
        g.fill(x, y, x + 9, y + 9, Temperature.color(Temperature.body));
    }
}
