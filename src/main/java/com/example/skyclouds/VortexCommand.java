package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * /vortex summon  : призвати шторм над гравцем (формується ~2 хвилини з наявних хмар)
 * /vortex kill    : розсіяти всі шторми
 *
 * Це клієнтська команда: шторми видно тільки вам, вони не змінюють справжню погоду сервера.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class VortexCommand {
    private VortexCommand() {}

    @SubscribeEvent
    public static void onRegister(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("vortex")
                        .then(Commands.literal("summon").executes(ctx -> {
                            Minecraft mc = Minecraft.getInstance();
                            LocalPlayer player = mc.player;
                            if (player == null || mc.level == null) return 0;
                            long gameTime = mc.level.getGameTime();
                            double wind = gameTime * CloudConfig.WIND_SPEED.get();
                            Storms.summon(player.getX(), player.getZ(), gameTime, wind);
                            player.displayClientMessage(
                                    Component.literal("Шторм починає формуватися над вами, це займе близько двох хвилин."), false);
                            return 1;
                        }))
                        .then(Commands.literal("kill").executes(ctx -> {
                            Minecraft mc = Minecraft.getInstance();
                            LocalPlayer player = mc.player;
                            if (player == null || mc.level == null) return 0;
                            int n = Storms.kill(mc.level.getGameTime());
                            player.displayClientMessage(
                                    Component.literal("Шторми розсіюються (прикликаних: " + n
                                            + "). Природні шторми не з'являтимуться кілька хвилин."), false);
                            return 1;
                        })));
    }
}
