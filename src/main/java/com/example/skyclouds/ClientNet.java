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
                Storms.Size size = sizes[Math.max(0, Math.min(sizes.length - 1, p.param()))];
                Storms.summon(size, p.wx(), p.wz(), wx, wz, p.tick(), p.id(), p.ph1(), p.ph2());
            }
            case 1 -> Storms.summonSupercell(p.wx(), p.wz(), wx, wz, p.tick(), p.id(), p.ph1(), p.ph2());
            case 2 -> Storms.summonTornado(p.param(), p.wx(), p.wz(), wx, wz, p.ax(), p.az(), p.tick(), p.id(), p.ph1());
            case 3 -> Storms.summonSquall(p.param(), p.wx(), p.wz(), wx, wz, p.ax(), p.az(), p.tick(), p.id());
            default -> { }
        }
    }

    static void onKill(Net.KillPayload p) {
        Storms.kill(p.tick());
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
    }
}
