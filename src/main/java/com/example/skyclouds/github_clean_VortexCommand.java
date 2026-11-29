package com.example.skyclouds;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * /vortex summon [storm|squall|cyclone|tornado] : призвати явище над гравцем
 * /vortex kill                                  : розсіяти активні явища
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class VortexCommand {
    private VortexCommand() {}

    @SubscribeEvent
    public static void onRegister(RegisterClientCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> summonNode = Commands.literal("summon")
                .executes(ctx -> executeSummon(ctx.getSource(), Storms.EventType.STORM));

        for (Storms.EventType type : Storms.EventType.values()) {
            String name = type.name().toLowerCase();
            summonNode.then(Commands.literal(name)
                    .executes(ctx -> executeSummon(ctx.getSource(), type)));
        }

        event.getDispatcher().register(
                Commands.literal("vortex")
                        .then(summonNode)
                        .then(Commands.literal("kill").executes(ctx -> {
                            Minecraft mc = Minecraft.getInstance();
                            LocalPlayer player = mc.player;
                            if (player == null || mc.level == null) return 0;
                            int n = Storms.kill(mc.level.getGameTime());
                            player.displayClientMessage(
                                    Component.literal("Явища розсіюються (активних було: " + n
                                            + "). Природні шторми не з'являтимуться кілька хвилин."), false);
                            return 1;
                        })));
    }

    private static int executeSummon(CommandSourceStack source, Storms.EventType type) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;

        long gameTime = mc.level.getGameTime();
        WindSystem.updateTick(mc.level, gameTime, player.position());
        double wind = WindSystem.offsetBlocks();
        Storms.summon(type, player.getX(), player.getZ(), gameTime, wind);

        String label = switch (type) {
            case STORM -> "Шторм";
            case SQUALL -> "Шквал";
            case CYCLONE -> "Циклон";
            case TORNADO -> "Торнадо";
        };
        player.displayClientMessage(
                Component.literal(label + " починає формуватися над вами."), false);
        return 1;
    }
}
