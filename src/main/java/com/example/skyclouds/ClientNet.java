package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/**
 * Клієнтська сторона мережі. Якщо сервер не має мода (serverHasMod = false), усе працює локально, як раніше.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
final class ClientNet {
    static boolean serverHasMod;

    private static final List<double[]> SCOUR = new ArrayList<>();
    private static final List<long[]> BLOCKS = new ArrayList<>();   // {pos, expected block id}
    private static Net.PullPayload pull;

    private ClientNet() {}

    static void onHello() {
        serverHasMod = true;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        serverHasMod = false;
        SCOUR.clear();
        BLOCKS.clear();
        pull = null;
        Wind.resetWorld();
        Storms.clear();
    }

    static void onSummon(Net.SummonPayload p) {
        double wx = Wind.offsetX(p.tick());
        double wz = Wind.offsetZ(p.tick());
        switch (p.kind()) {
            case 0 -> {
                Storms.Size[] sizes = Storms.Size.values();
                int sp = p.param() % 100;
                if (p.param() >= 100) Seasons.forceSnow(p.tick(), 12000L);   // сніговий шторм: опади сніг
                Storms.Size size = sizes[Math.max(0, Math.min(sizes.length - 1, sp))];
                Storms.summon(size, p.wx(), p.wz(), wx, wz, p.tick(), p.id(), p.ph1(), p.ph2());
            }
            case 1 -> Storms.summonSupercell(p.wx(), p.wz(), wx, wz, p.tick(), p.id(), p.ph1(), p.ph2());
            case 2 -> Storms.summonTornado(p.param() % 10, p.param() / 10, p.wx(), p.wz(), wx, wz, p.ax(), p.az(), p.tick(), p.id(), p.ph1());
            case 4 -> Storms.summonCyclone(p.wx(), p.wz(), wx, wz, p.tick(), p.id(), p.ph1());
            case 3 -> Storms.summonSquall(p.param(), p.wx(), p.wz(), wx, wz, p.ax(), p.az(), p.tick(), p.id());
            default -> { }
        }
    }

    static void onKill(Net.KillPayload p) {
        Storms.kill(p.tick());
    }

    static void onAim(Net.AimPayload p) {
        double t = p.tick();
        Storms.aim(p.id(), p.x(), p.z(), p.tick());
    }

    static void onWind(Net.WindPayload p) {
        Wind.addEvent(p.tick(), p.speed());
    }

    // ------------------------------------------------------------------ відправка

    /** Просить сервер виконати команду. false: сервер без мода, робимо локально. */
    static boolean request(int kind, int param, double x, double z, double a, double b, double speed) {
        if (!serverHasMod) return false;
        PacketDistributor.sendToServer(new Net.RequestPayload((byte) kind, param, x, z, a, b, speed));
        return true;
    }

    static void queueScour(double cx, double cz, float rs, int samples, float core) {
        if (SCOUR.size() < 48) SCOUR.add(new double[] {cx, cz, rs, samples, core});
    }

    static void queueBlock(BlockPos pos, Block expected) {
        if (BLOCKS.size() < 200) BLOCKS.add(new long[] {pos.asLong(), BuiltInRegistries.BLOCK.getId(expected)});
    }

    private static float hang;

    /** Звіт про піщану бурю: в одиночній грі напряму у вбудований сервер. */
    static void sendSand(float inten, boolean exposed) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        net.minecraft.server.MinecraftServer srv = mc.getSingleplayerServer();
        if (srv != null) {
            final java.util.UUID id = mc.player.getUUID();
            srv.execute(() -> {
                net.minecraft.server.level.ServerPlayer sp = srv.getPlayerList().getPlayer(id);
                if (sp != null) ServerSand.hit(sp, inten, exposed);
            });
        } else if (serverHasMod) {
            PacketDistributor.sendToServer(new Net.SandPayload(inten, exposed));
        }
    }

    /** Звіт про крайню температуру: в одиночній грі напряму у вбудований сервер. */
    static void sendTemp(byte state) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        net.minecraft.server.MinecraftServer srv = mc.getSingleplayerServer();
        if (srv != null) {
            final java.util.UUID id = mc.player.getUUID();
            srv.execute(() -> {
                net.minecraft.server.level.ServerPlayer sp = srv.getPlayerList().getPlayer(id);
                if (sp != null) ServerSide.applyTemp(sp, state);
            });
        } else if (serverHasMod) {
            PacketDistributor.sendToServer(new Net.TempPayload(state));
        }
    }

    /** Звіт про сніг: у сервері з модом пакетом, в одиночній грі напряму у вбудований сервер. */
    static void sendSnow(float inten, float heavy) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        net.minecraft.server.MinecraftServer srv = mc.getSingleplayerServer();
        if (srv != null) {
            final double x = mc.player.getX();
            final double z = mc.player.getZ();
            final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim = mc.level.dimension();
            srv.execute(() -> {
                net.minecraft.server.level.ServerLevel sl = srv.getLevel(dim);
                if (sl != null) ServerSnow.fall(sl, x, z, inten, heavy);
            });
        } else if (serverHasMod) {
            PacketDistributor.sendToServer(new Net.SnowPayload(inten, heavy));
        }
    }

    /** Блискавка вдарила в землю: в одиночній грі напряму у сервер, інакше пакетом. Далекі удари не звітуються. */
    static void sendStrike(double x, double z, float wet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (Math.abs(x - mc.player.getX()) > 80.0 || Math.abs(z - mc.player.getZ()) > 80.0) return;
        net.minecraft.server.MinecraftServer srv = mc.getSingleplayerServer();
        if (srv != null) {
            final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim = mc.level.dimension();
            srv.execute(() -> {
                net.minecraft.server.level.ServerLevel sl = srv.getLevel(dim);
                if (sl != null) ServerLightning.strike(sl, x, z, wet);
            });
        } else if (serverHasMod) {
            PacketDistributor.sendToServer(new Net.StrikePayload(x, z, wet));
        }
    }

    /** Звіт про дощ (для повеней і холодного дощу). */
    static void sendRain(float inten, float heavy, boolean freezing) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        net.minecraft.server.MinecraftServer srv = mc.getSingleplayerServer();
        if (srv != null) {
            final java.util.UUID id = mc.player.getUUID();
            srv.execute(() -> {
                net.minecraft.server.level.ServerPlayer sp = srv.getPlayerList().getPlayer(id);
                if (sp != null) ServerFlood.rain(sp, inten, heavy, freezing);
            });
        } else if (serverHasMod) {
            PacketDistributor.sendToServer(new Net.RainPayload(inten, heavy, freezing));
        }
    }

    static void queueHang(float mph) {
        hang = Math.max(hang, mph);
    }

    static void queuePull(int cell, long tick, double cx, double cz, float rc, float reach, float k, double y) {
        pull = new Net.PullPayload(cell, tick, cx, cz, rc, reach, k, y);
    }

    /** Раз на тік: усе накопичене відправляється одним-трьома пакетами. */
    static void flush() {
        if (!serverHasMod) {
            SCOUR.clear();
            BLOCKS.clear();
            pull = null;
            return;
        }
        if (!SCOUR.isEmpty()) {
            PacketDistributor.sendToServer(new Net.ScourPayload(new ArrayList<>(SCOUR)));
            SCOUR.clear();
        }
        if (!BLOCKS.isEmpty()) {
            long[] pos = new long[BLOCKS.size()];
            int[] exp = new int[BLOCKS.size()];
            for (int i = 0; i < pos.length; i++) {
                pos[i] = BLOCKS.get(i)[0];
                exp[i] = (int) BLOCKS.get(i)[1];
            }
            PacketDistributor.sendToServer(new Net.BlocksPayload(pos, exp));
            BLOCKS.clear();
        }
        if (pull != null) {
            PacketDistributor.sendToServer(pull);
            pull = null;
        }
        if (hang > 0.0f) {
            PacketDistributor.sendToServer(new Net.HangPayload(hang));
            hang = 0.0f;
        }
    }
}
