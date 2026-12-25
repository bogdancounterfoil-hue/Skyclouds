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
                                .then(Commands.literal("cyclone").executes(ctx -> summonCyclone()))
                                .then(Commands.literal("hurricane").executes(ctx -> summonCyclone()))
                                .then(Commands.literal("snow").executes(ctx -> summonSnow()))
                                .then(Commands.literal("sandstorm").executes(ctx -> summonSandstorm()))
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
                                        .then(Commands.argument("ef", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 5))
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
                        .then(Commands.literal("tsunami")
                                .executes(ctx -> tsunami(5.0, 40))
                                .then(Commands.argument("height", DoubleArgumentType.doubleArg(0.5, 12.0))
                                        .executes(ctx -> tsunami(DoubleArgumentType.getDouble(ctx, "height"), 40))
                                        .then(Commands.argument("width", com.mojang.brigadier.arguments.IntegerArgumentType.integer(8, 80))
                                                .executes(ctx -> tsunami(DoubleArgumentType.getDouble(ctx, "height"),
                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "width"))))))
                        .then(Commands.literal("kill").executes(ctx -> kill()))
                        .then(Commands.literal("aim")
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg(-3.0e7, 3.0e7))
                                        .then(Commands.argument("z", DoubleArgumentType.doubleArg(-3.0e7, 3.0e7))
                                                .executes(ctx -> aim(DoubleArgumentType.getDouble(ctx, "x"),
                                                        DoubleArgumentType.getDouble(ctx, "z")))))
                                .then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .executes(ctx -> aimPlayer(com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player")))))
                        .then(Commands.literal("date")
                                .then(Commands.literal("winter").executes(ctx -> setDate(0, 15)))
                                .then(Commands.literal("spring").executes(ctx -> setDate(3, 15)))
                                .then(Commands.literal("summer").executes(ctx -> setDate(6, 15)))
                                .then(Commands.literal("autumn").executes(ctx -> setDate(9, 15)))
                                .then(Commands.argument("month", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 12))
                                        .then(Commands.argument("day", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 31))
                                                .executes(ctx -> setDate(
                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "month") - 1,
                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "day"))))))
                        .then(Commands.literal("volclouds")
                                .executes(ctx -> volStatus())
                                .then(Commands.literal("on").executes(ctx -> volSet(true)))
                                .then(Commands.literal("off").executes(ctx -> volSet(false)))
                                .then(Commands.literal("scale")
                                        .then(Commands.argument("value", DoubleArgumentType.doubleArg(0.35, 1.0))
                                                .executes(ctx -> volScale(DoubleArgumentType.getDouble(ctx, "value")))))
                                .then(Commands.argument("quality", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3))
                                        .executes(ctx -> volQuality(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "quality")))))
                        .then(Commands.literal("atmo").executes(ctx -> atmo()))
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

    private static int volStatus() {
        say("Volumetric clouds: " + (CloudConfig.VOLUMETRIC.get() ? "ON" : "off") + ", quality " + CloudConfig.VOL_QUALITY.get()
                + ", " + VolClouds.status() + ". Used only in fair weather (no active storms).");
        return 1;
    }

    private static int volSet(boolean on) {
        CloudConfig.VOLUMETRIC.set(on);
        say("Volumetric clouds " + (on ? "ON" : "off") + ". " + VolClouds.status());
        return 1;
    }

    private static int volScale(double v) {
        CloudConfig.VOL_SCALE.set(v);
        say("Volumetric cloud resolution: " + v + " of the screen (1.0 = full, lower = faster)");
        return 1;
    }

    private static int volQuality(int q) {
        CloudConfig.VOL_QUALITY.set(q);
        say("Volumetric cloud quality: " + q);
        return 1;
    }

    private static int tsunami(double height, int width) {
        if (!ClientNet.request(10, (int) Math.round(height * 10.0), 0.0, 0.0, width, 0.0, 0.0)) {
            say("Tsunamis only work with the mod on the server (always true in singleplayer).");
            return 0;
        }
        say("Tsunami requested: height " + height + " blocks, width " + (2 * width + 1) + ". It runs from the nearest water along the wind.");
        return 1;
    }

    private static int forceEvent(int mode) {
        if (!ClientNet.request(9, mode, 0.0, 0.0, 0.0, 0.0, 0.0)) {
            say("Scheduled events only work with the mod on the server (always true in singleplayer).");
            return 0;
        }
        say(mode == 1 ? "Rare event started (a large wedge) right on you." : "Random scheduled event started: it is heading to your coordinates.");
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
        say("Player " + name + " was not found nearby (they must be visible in your world).");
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
        say("Summoned storms are heading to " + Math.round(x) + ", " + Math.round(z) + " and will stop near it.");
        return 1;
    }

    /** Умови атмосфери над гравцем зараз: з них природа вирішує, чи з'явиться шторм. */
    private static int atmo() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        float t = (float) mc.level.getGameTime();
        float x = (float) (player.getX() - Wind.offsetX(t));
        float z = (float) (player.getZ() - Wind.offsetZ(t));
        say(String.format(Locale.ROOT,
                "Moisture %.2f, instability (CAPE) %.2f, wind shear %.2f, helicity %.2f, cold front %.2f (%.0f blocks away).",
                Atmosphere.moisture(x, z, t), Atmosphere.cape(x, z, t), Atmosphere.shear(x, z, t),
                Atmosphere.helicity(x, z, t), Atmosphere.front(x, z, t), Atmosphere.frontDistance(x, z, t)));
        say(String.format(Locale.ROOT,
                "Storm potential %.2f, supercell %.3f, squall line %.3f, tornado-capable: %s. Ice reaches %.0f blocks from shore.",
                Atmosphere.stormPotential(x, z, t), Atmosphere.supercellPotential(x, z, t),
                Atmosphere.squallPotential(x, z, t), Atmosphere.tornadic(x, z, t) ? "yes" : "no",
                ServerIce.reach(mc.level.getDayTime())));
        return 1;
    }

    private static int summonSandstorm() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        SandStorm.summon(player.getX(), player.getZ(), (float) mc.level.getGameTime());
        say("A sandstorm wall appears about 1500 blocks away and moves toward you at 1 block per second. "
                + "Hide inside a building or behind a wall when it arrives.");
        return 1;
    }

    /** Перемотує календар на місяць/день цього ж або наступного року, не міняючи час доби (/time add, потрібні права оператора). */
    private static int setDate(int month, int day) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        int[] md = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        int yd = 0;
        for (int m = 0; m < month; m++) yd += md[m];
        yd += Math.min(day, md[month]) - 1;
        long dayTime = mc.level.getDayTime();
        long cur = GameCalendar.worldDay(dayTime);
        long target = Math.floorMod((long) yd - 59L - cur, (long) GameCalendar.YEAR);
        if (target == 0L) {
            say("It is already that date: " + GameCalendar.describe(dayTime));
            return 1;
        }
        player.connection.sendCommand("time add " + (target * 24000L));
        say("Date set to " + (month + 1) + "/" + Math.min(day, md[month]) + " (this uses /time add, so it needs operator permissions).");
        return 1;
    }

    private static int summonSnow() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        long gameTime = mc.level.getGameTime();
        Storms.Size size = Storms.Size.LARGE;
        if (!ClientNet.request(0, size.ordinal() + 100, player.getX(), player.getZ(), 0.0, 0.0, 0.0)) {
            Storms.summon(size, player.getX(), player.getZ(), Wind.x(0.0f), Wind.z(0.0f), gameTime);
            Seasons.forceSnow(gameTime, 12000L);
        }
        float w = Seasons.winter();
        say(w > 0.3f ? "A snowstorm is forming above you. Snow will pile up in drifts."
                : "Snow is coming. It is not winter, so only a thin layer will fall and it will melt soon.");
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
        say("A storm (" + size.label + ", " + size.duration + ") starts forming above you from the existing clouds.");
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
        say("A supercell starts forming ahead, about 1500 blocks away. It grows from the existing clouds for about 4 minutes "
                + "and lives for roughly 15 minutes. To make it arrive faster, set the wind: /vortex wind 8");
        return 1;
    }

    private static int summonCyclone() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return 0;
        long gameTime = mc.level.getGameTime();
        // ураган великий (радіус ~2400 блоків): починається за ~3000 блоків попереду за напрямком погляду
        double yaw = Math.toRadians(player.getYRot());
        double sx = player.getX() - Math.sin(yaw) * 3000.0;
        double sz = player.getZ() + Math.cos(yaw) * 3000.0;
        if (!ClientNet.request(8, 0, sx, sz, 0.0, 0.0, 0.0)) {
            Storms.summonCyclone(sx, sz, Wind.x(0.0f), Wind.z(0.0f), gameTime, -1, 0.0f);
        }
        say("A hurricane starts as a small white cloud about 3000 blocks ahead. It grows for about 10 minutes, "
                + "then develops spiral rain bands and an eye, and lives for roughly 20 minutes. "
                + "To make it arrive faster, set the wind: /vortex wind 8");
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
        say("A supercell with an EF" + ef + " tornado is forming ahead. In about 3-4 minutes rotation will start inside it, "
                + "then a disc and a funnel will appear, descend and stay. The tornado will be about 700 blocks away; "
                + "to make it arrive, set the wind: /vortex wind 8");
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
            say("Look at a block.");
            return 0;
        }
        net.minecraft.world.level.block.state.BlockState st = mc.level.getBlockState(hit.getBlockPos());
        float t = BlockWind.threshold(st);
        say(t >= BlockWind.NEVER ? "Wind cannot tear this block off."
                : String.format(Locale.ROOT, "This block is torn off at %.0f mph (%s).", t, BlockWind.efClass(t)));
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

        String what = stage == 1 ? "1: cloud line without rain"
                : (stage == 2 ? "2: squall with rain and lightning"
                : "3: severe squall, strips leaves off trees");
        say("Squall line, stage " + what + ". It forms from the clouds about 1500 blocks away and slowly approaches you; it will take a few minutes."
                + (raised ? " The wind was weak, so I set it to 8 blocks/s (revert: /vortex wind auto)." : ""));
        return 1;
    }

    private static int debug() {
        float k = Projection.scaleFor(CloudRenderer.debugFar, CloudRenderer.debugFarExtent);
        say(String.format(Locale.ROOT,
                "Far plane: %.0f. Near layer: %s, far layer: %s (compression x%.2f), horizon: %s. Distance: %d, horizon: %d.",
                CloudRenderer.debugFar, CloudRenderer.debugNear ? "yes" : "no", CloudRenderer.debugFarLayer ? "yes" : "no",
                k, CloudRenderer.debugHorizon ? "yes" : "no", CloudConfig.FAR_DISTANCE.get(), CloudConfig.HORIZON_DISTANCE.get()));
        return 1;
    }

    private static int notReady(String name) {
        say("Not available yet: " + name + ".");
        return 0;
    }

    private static int kill() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return 0;
        if (ClientNet.request(4, 0, mc.player.getX(), mc.player.getZ(), 0.0, 0.0, 0.0)) {
            say("Storms are dissipating. Natural storms will not appear for a few minutes.");
            return 1;
        }
        int n = Storms.kill(mc.level.getGameTime());
        say("Storms are dissipating (summoned: " + n + "). Natural storms will not appear for a few minutes.");
        return 1;
    }

    private static int windInfo() {
        say(String.format(Locale.ROOT, "Wind: %.1f blocks/s (%s). Set: /vortex wind <speed>, back to automatic: /vortex wind auto",
                Wind.speed() * 20.0, Wind.isAuto() ? "auto" : "manual"));
        return 1;
    }

    private static int windSet(double blocksPerSecond) {
        Minecraft mc = Minecraft.getInstance();
        if (!ClientNet.request(5, 0, mc.player.getX(), mc.player.getZ(), 0.0, 0.0, blocksPerSecond / 20.0)) {
            Wind.addEvent(mc.level.getGameTime(), blocksPerSecond / 20.0);
        }
        say(String.format(Locale.ROOT, "Wind set: %.1f blocks/s. Clouds and storms smoothly speed up or slow down.",
                blocksPerSecond));
        return 1;
    }

    private static int windAuto() {
        Minecraft mc = Minecraft.getInstance();
        if (!ClientNet.request(6, 0, mc.player.getX(), mc.player.getZ(), 0.0, 0.0, 0.0)) {
            Wind.addEvent(mc.level.getGameTime(), -1.0);
        }
        say("The wind changes on its own again.");
        return 1;
    }
}
