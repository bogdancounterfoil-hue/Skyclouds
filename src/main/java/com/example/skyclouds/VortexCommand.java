package com.example.skyclouds;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

import java.util.Locale;

/**
 * /vortex summon storm [small|medium|large]   призвати шторм над гравцем
 * /vortex summon supercell                   суперкомірка: об'ємна грозова хмара зі стовпами дощу й блискавками
 * /vortex summon cyclone | squall | tornado   у меню, але ще не реалізовано
 * /vortex kill                                розсіяти всі шторми
 * /vortex wind [auto|швидкість]               показати чи задати вітер (блоків за секунду)
 *
 * Це клієнтська команда: шторми й вітер видно тільки вам, вони не змінюють справжню погоду сервера.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class VortexCommand {
    private VortexCommand() {}

    @SubscribeEvent
    public static void onRegister(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("vortex")
                        .then(Commands.literal("summon")
                                .then(Commands.literal("storm")
                                        .executes(ctx -> summonStorm(Storms.Size.MEDIUM))
                                        .then(Commands.literal("small")
                                                .executes(ctx -> summonStorm(Storms.Size.SMALL)))
                                        .then(Commands.literal("medium")
                                                .executes(ctx -> summonStorm(Storms.Size.MEDIUM)))
                                        .then(Commands.literal("large")
                                                .executes(ctx -> summonStorm(Storms.Size.LARGE))))
                                .then(Commands.literal("supercell").executes(ctx -> summonSupercell()))
                                .then(Commands.literal("cyclone").executes(ctx -> notReady("циклон")))
                                .then(Commands.literal("squall")
                                        .executes(ctx -> summonSquall(2))
                                        .then(Commands.literal("1").executes(ctx -> summonSquall(1)))
                                        .then(Commands.literal("2").executes(ctx -> summonSquall(2)))
                                        .then(Commands.literal("3").executes(ctx -> summonSquall(3)))
                                        .then(Commands.literal("line").executes(ctx -> summonSquall(1)))
                                        .then(Commands.literal("normal").executes(ctx -> summonSquall(2)))
                                        .then(Commands.literal("severe").executes(ctx -> summonSquall(3))))
                                .then(Commands.literal("tornado").executes(ctx -> notReady("торнадо"))))
                        .then(Commands.literal("kill").executes(ctx -> kill()))
                        .then(Commands.literal("wind")
                                .executes(ctx -> windInfo())
                                .then(Commands.literal("auto").executes(ctx -> windAuto()))
                                .then(Commands.argument("speed", DoubleArgumentType.doubleArg(0.0, 60.0))
                                        .executes(ctx -> windSet(DoubleArgumentType.getDouble(ctx, "speed"))))));
    }

    private static void say(String text) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            player.displayClientMessage(Component.literal(text), false);
        }
    }

    private static int summonStorm(Storms.Size size) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        long gameTime = mc.level.getGameTime();
        Storms.summon(size, player.getX(), player.getZ(), Wind.x(0.0f), Wind.z(0.0f), gameTime);
        say("Шторм (" + size.label + ", " + size.duration + ") починає формуватися над вами з наявних хмар.");
        return 1;
    }

    private static int summonSupercell() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        long gameTime = mc.level.getGameTime();
        // суперкомірка формується попереду, метрів за 650 за напрямком погляду, і дрейфує за вітром
        double yaw = Math.toRadians(player.getYRot());
        double sx = player.getX() - Math.sin(yaw) * 650.0;
        double sz = player.getZ() + Math.cos(yaw) * 650.0;
        Storms.summonSupercell(sx, sz, Wind.x(0.0f), Wind.z(0.0f), gameTime);
        say("Суперкомірка починає формуватися попереду, десь за 650 блоків. Вона росте з наявних хмар близько 2-3 хвилин "
                + "і живе приблизно 15 хвилин. Щоб вона швидше дійшла до вас, задайте вітер: /vortex wind 8");
        return 1;
    }

    private static int summonSquall(int stage) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        long gameTime = mc.level.getGameTime();

        // лінія рухається за вітром і йде на гравця; якщо вітру майже немає, робимо його помірним
        boolean raised = false;
        if (Wind.speed() * 20.0 < 5.0) {
            Wind.setOverride(8.0 / 20.0);
            raised = true;
        }
        double vx = Wind.velX();
        double vz = Wind.velZ();
        double len = Math.sqrt(vx * vx + vz * vz);
        double nx;
        double nz;
        if (len > 1.0e-5) {
            nx = vx / len;
            nz = vz / len;
        } else {
            double yaw = Math.toRadians(player.getYRot());
            nx = -Math.sin(yaw);
            nz = Math.cos(yaw);
        }
        // фронт стартує метрів за 600 від гравця проти вітру
        double sx = player.getX() - nx * 900.0;
        double sz = player.getZ() - nz * 900.0;
        Storms.summonSquall(stage, sx, sz, Wind.x(0.0f), Wind.z(0.0f), nx, nz, gameTime);

        String what = stage == 1 ? "1: хмарна лінія без дощу"
                : (stage == 2 ? "2: шквал із дощем і блискавками"
                : "3: сильний шквал, зриває листя з дерев");
        say("Шквальна лінія, стадія " + what + ". Вона формується метрів за 600 і рухається на вас за вітром."
                + (raised ? " Вітер був слабкий, тому я виставив 8 блоків/с (повернути: /vortex wind auto)." : ""));
        return 1;
    }

    private static int notReady(String name) {
        say("Цього ще немає: " + name + ". Пункт у меню вже є, функцію додамо пізніше.");
        return 0;
    }

    private static int kill() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return 0;
        int n = Storms.kill(mc.level.getGameTime());
        say("Шторми розсіюються (прикликаних: " + n + "). Природні шторми не з'являтимуться кілька хвилин.");
        return 1;
    }

    private static int windInfo() {
        say(String.format(Locale.ROOT, "Вітер: %.1f блоків/с (%s). Задати: /vortex wind <швидкість>, повернути авто: /vortex wind auto",
                Wind.speed() * 20.0, Wind.isAuto() ? "авто" : "вручну"));
        return 1;
    }

    private static int windSet(double blocksPerSecond) {
        Wind.setOverride(blocksPerSecond / 20.0);
        say(String.format(Locale.ROOT, "Вітер задано: %.1f блоків/с. Хмари й шторми плавно прискорюються чи гальмують.",
                blocksPerSecond));
        return 1;
    }

    private static int windAuto() {
        Wind.auto();
        say("Вітер знову змінюється сам.");
        return 1;
    }
}
