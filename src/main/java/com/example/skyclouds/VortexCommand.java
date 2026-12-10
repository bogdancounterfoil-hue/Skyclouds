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
 * /vortex aim <нік | x z>                    спрямувати прикликані шторми до гравця чи координат
 * /vortex kill                                розсіяти всі шторми
 * /vortex wind [auto|швидкість]               показати чи задати вітер (блоків за секунду)
 *
 * Якщо на сервері є мод, команди виконує сервер (потрібні права оператора) і шторми однакові в усіх гравців;
 * інакше вони локальні й видні тільки вам.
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
                                .then(Commands.literal("squall")
                                        .executes(ctx -> summonSquall(2))
                                        .then(Commands.literal("1").executes(ctx -> summonSquall(1)))
                                        .then(Commands.literal("2").executes(ctx -> summonSquall(2)))
                                        .then(Commands.literal("3").executes(ctx -> summonSquall(3)))
                                        .then(Commands.literal("line").executes(ctx -> summonSquall(1)))
                                        .then(Commands.literal("normal").executes(ctx -> summonSquall(2)))
                                        .then(Commands.literal("severe").executes(ctx -> summonSquall(3))))
                                .then(Commands.literal("tornado")
                                        .executes(ctx -> summonTornado(2, 0))
                                        .then(Commands.argument("ef", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 6))
                                                .executes(ctx -> summonTornado(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "ef"), 0))
                                                .then(Commands.literal("rope").executes(ctx -> summonTornado(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "ef"), 0)))
                                                .then(Commands.literal("cone").executes(ctx -> summonTornado(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "ef"), 1)))
                                                .then(Commands.literal("stovepipe").executes(ctx -> summonTornado(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "ef"), 2)))
                                                .then(Commands.literal("wedge").executes(ctx -> summonTornado(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "ef"), 3)))
                                                .then(Commands.literal("elephant").executes(ctx -> summonTornado(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "ef"), 4)))
                                                .then(Commands.literal("segmented").executes(ctx -> summonTornado(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "ef"), 5))))))
                        .then(Commands.literal("event")
                                .executes(ctx -> forceEvent(0))
                                .then(Commands.literal("mega").executes(ctx -> forceEvent(1))))
                        .then(Commands.literal("kill").executes(ctx -> kill()))
                        .then(Commands.literal("aim")
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg(-3.0e7, 3.0e7))
                                        .then(Commands.argument("z", DoubleArgumentType.doubleArg(-3.0e7, 3.0e7))
                                                .executes(ctx -> aim(DoubleArgumentType.getDouble(ctx, "x"),
                                                        DoubleArgumentType.getDouble(ctx, "z")))))
                                .then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .executes(ctx -> aimPlayer(com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player")))))
                        .then(Commands.literal("debug").executes(ctx -> debug()))
                        .then(Commands.literal("blockwind").executes(ctx -> blockWind()))
                        .then(Commands.literal("tornadoinfo").executes(ctx -> tornadoInfo()))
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

    private static int forceEvent(int mode) {
        if (!ClientNet.request(9, mode, 0.0, 0.0, 0.0, 0.0, 0.0)) {
            say("Події за розкладом працюють лише з модом на сервері (в одиночній грі це завжди так).");
            return 0;
        }
        say(mode == 1 ? "Запущено рідкісну подію (великий клин) прямо на вас." : "Запущено випадкову подію за розкладом: вона піде на ваші координати.");
        return 1;
    }

    private static int aimPlayer(String name) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return 0;
        for (net.minecraft.world.entity.player.Player p : mc.level.players()) {
            if (p.getGameProfile().getName().equalsIgnoreCase(name)) {
                return aim(p.getX(), p.getZ());
            }
        }
        say("Гравця " + name + " не знайдено поруч (його має бути видно у вашому світі).");
        return 0;
    }

    private static int aim(double x, double z) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        if (!ClientNet.request(7, 0, player.getX(), player.getZ(), x, z, 0.0)) {
            long t = mc.level.getGameTime();
            Storms.aim(x, z, t, Wind.offsetX(t), Wind.offsetZ(t), Wind.velXAt(t), Wind.velZAt(t));
        }
        say("Прикликані шторми поїхали до точки " + Math.round(x) + ", " + Math.round(z) + " і зупиняться біля неї.");
        return 1;
    }

    private static int summonStorm(Storms.Size size) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        long gameTime = mc.level.getGameTime();
        if (!ClientNet.request(0, size.ordinal(), player.getX(), player.getZ(), 0.0, 0.0, 0.0)) {
            Storms.summon(size, player.getX(), player.getZ(), Wind.x(0.0f), Wind.z(0.0f), gameTime);
        }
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
        double sx = player.getX() - Math.sin(yaw) * 1500.0;
        double sz = player.getZ() + Math.cos(yaw) * 1500.0;
        if (!ClientNet.request(1, 0, sx, sz, 0.0, 0.0, 0.0)) {
            Storms.summonSupercell(sx, sz, Wind.x(0.0f), Wind.z(0.0f), gameTime);
        }
        say("Суперкомірка починає формуватися попереду, десь за 1500 блоків. Вона росте з наявних хмар близько 4 хвилин "
                + "і живе приблизно 15 хвилин. Щоб вона швидше дійшла до вас, задайте вітер: /vortex wind 8");
        return 1;
    }

    private static int summonTornado(int ef, int type) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        long gameTime = mc.level.getGameTime();
        double yaw = Math.toRadians(player.getYRot());
        double sx = player.getX() - Math.sin(yaw) * 1030.0;
        double sz = player.getZ() + Math.cos(yaw) * 1030.0;
        if (!ClientNet.request(2, ef + 10 * type, sx, sz, player.getX(), player.getZ(), 0.0)) {
            Storms.summonTornado(ef, type, sx, sz, Wind.x(0.0f), Wind.z(0.0f), player.getX(), player.getZ(), gameTime, -1, 0.0f);
        }
        say("Суперкомірка з торнадо EF" + ef + " формується попереду. Приблизно через 3-4 хвилини всередині почнеться обертання, "
                + "далі з'явиться диск і воронка, яка опуститься і вже не зникне. Торнадо буде десь за 700 блоків; "
                + "щоб воно дійшло, задайте вітер: /vortex wind 8");
        return 1;
    }

    private static int tornadoInfo() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return 0;
        for (String line : TornadoEffects.info(mc, (float) mc.level.getGameTime())) {
            say(line);
        }
        return 1;
    }

    private static int blockWind() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit)) {
            say("Наведіть приціл на блок.");
            return 0;
        }
        net.minecraft.world.level.block.state.BlockState st = mc.level.getBlockState(hit.getBlockPos());
        float t = BlockWind.threshold(st);
        say(t >= BlockWind.NEVER ? "Цей блок вітер не зриває."
                : String.format(Locale.ROOT, "Блок зривається при %.0f миль/год (%s).", t, BlockWind.efClass(t)));
        return 1;
    }

    private static int summonSquall(int stage) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        long gameTime = mc.level.getGameTime();

        boolean raised = false;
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
        // фронт стартує блоків за 1500 від гравця проти вітру
        double sx = player.getX() - nx * 1500.0;
        double sz = player.getZ() - nz * 1500.0;
        if (!ClientNet.request(3, stage, sx, sz, nx, nz, 0.0)) {
            Storms.summonSquall(stage, sx, sz, Wind.x(0.0f), Wind.z(0.0f), nx, nz, gameTime);
        }

        String what = stage == 1 ? "1: хмарна лінія без дощу"
                : (stage == 2 ? "2: шквал із дощем і блискавками"
                : "3: сильний шквал, зриває листя з дерев");
        say("Шквальна лінія, стадія " + what + ". Вона формується з хмар десь за 1500 блоків і повільно йде на вас; на дорогу піде кілька хвилин."
                + (raised ? " Вітер був слабкий, тому я виставив 8 блоків/с (повернути: /vortex wind auto)." : ""));
        return 1;
    }

    private static int debug() {
        float k = Projection.scaleFor(CloudRenderer.debugFar, CloudRenderer.debugFarExtent);
        say(String.format(Locale.ROOT,
                "Дальня площина: %.0f. Шар поблизу: %s, дальній: %s (стиснення x%.2f), горизонт: %s. Дальність: %d, горизонт: %d.",
                CloudRenderer.debugFar, CloudRenderer.debugNear ? "є" : "немає", CloudRenderer.debugFarLayer ? "є" : "немає",
                k, CloudRenderer.debugHorizon ? "є" : "немає", CloudConfig.FAR_DISTANCE.get(), CloudConfig.HORIZON_DISTANCE.get()));
        return 1;
    }

    private static int notReady(String name) {
        say("Цього ще немає: " + name + ". Пункт у меню вже є, функцію додамо пізніше.");
        return 0;
    }

    private static int kill() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return 0;
        if (ClientNet.request(4, 0, mc.player.getX(), mc.player.getZ(), 0.0, 0.0, 0.0)) {
            say("Шторми розсіюються. Природні шторми не з'являтимуться кілька хвилин.");
            return 1;
        }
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
        Minecraft mc = Minecraft.getInstance();
        if (!ClientNet.request(5, 0, mc.player.getX(), mc.player.getZ(), 0.0, 0.0, blocksPerSecond / 20.0)) {
            Wind.addEvent(mc.level.getGameTime(), blocksPerSecond / 20.0);
        }
        say(String.format(Locale.ROOT, "Вітер задано: %.1f блоків/с. Хмари й шторми плавно прискорюються чи гальмують.",
                blocksPerSecond));
        return 1;
    }

    private static int windAuto() {
        Minecraft mc = Minecraft.getInstance();
        if (!ClientNet.request(6, 0, mc.player.getX(), mc.player.getZ(), 0.0, 0.0, 0.0)) {
            Wind.addEvent(mc.level.getGameTime(), -1.0);
        }
        say("Вітер знову змінюється сам.");
        return 1;
    }
}
