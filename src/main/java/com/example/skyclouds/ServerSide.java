package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Серверна частина (одиночна гра теж її має, у вбудованому сервері): команди, спільний журнал штормів і вітру,
 * зміни світу на прохання клієнтів з перевіркою. Жодного клієнтського коду.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID)
public final class ServerSide {
    private ServerSide() {}

    private static final class Entry {
        final long tick;
        final boolean wind;
        final CustomPacketPayload payload;

        Entry(long tick, boolean wind, CustomPacketPayload payload) {
            this.tick = tick;
            this.wind = wind;
            this.payload = payload;
        }
    }

    private static final List<Entry> LOG = new ArrayList<>();
    private static int nextId = 100000;
    private static final long KEEP = 50000L;
    private static final Map<UUID, long[]> BUDGET = new HashMap<>();
    private static final Map<Integer, Long> PULLED = new HashMap<>();

    private static boolean allowed(ServerPlayer p) {
        MinecraftServer srv = p.getServer();
        return p.hasPermissions(2) || (srv != null && srv.isSingleplayerOwner(p.getGameProfile()));
    }

    /** Не більше ~40 пакетів змін світу на секунду від одного гравця. */
    private static boolean budget(ServerPlayer p) {
        long sec = p.level().getGameTime() / 20L;
        long[] b = BUDGET.computeIfAbsent(p.getUUID(), k -> new long[] {-1L, 0L});
        if (b[0] != sec) {
            b[0] = sec;
            b[1] = 0L;
        }
        return ++b[1] <= 40L;
    }

    /** Призвати шторм від імені сервера (події за розкладом). */
    static int spawn(long tick, int kind, int param, double x, double z, double a, double b) {
        int id = nextId++;
        float ph1 = (float) (Math.random() * 6.2832);
        float ph2 = kind == 3 ? 0.0f : (float) (Math.random() * 6.2832);
        log(tick, false, new Net.SummonPayload((byte) kind, param, id, x, z, a, b, ph1, ph2, tick));
        return id;
    }

    static void aimStorm(long tick, double x, double z, int id) {
        log(tick, false, new Net.AimPayload(tick, x, z, id));
    }

    private static void log(long tick, boolean wind, CustomPacketPayload payload) {
        LOG.add(new Entry(tick, wind, payload));
        PacketDistributor.sendToAllPlayers(payload);
        if (LOG.size() > 200) LOG.remove(0);
    }

    // ------------------------------------------------------------------------------------ команди

    static void onRequest(Net.RequestPayload r, Player player) {
        if (!(player instanceof ServerPlayer sp)) return;
        if (!allowed(sp)) {
            sp.sendSystemMessage(Component.literal("You need operator permissions to use /vortex commands."));
            return;
        }
        if (r.kind() == 9) {
            WeatherEvents.force(sp, r.param());
            return;
        }
        if (r.kind() == 10) {
            ServerWave.command(sp, r.param() / 10.0, (int) r.a());
            return;
        }
        long tick = sp.level().getGameTime();
        if (Math.abs(r.x() - sp.getX()) > 4000.0 || Math.abs(r.z() - sp.getZ()) > 4000.0) return;
        float ph1 = (float) (Math.random() * 6.2832);
        float ph2 = (float) (Math.random() * 6.2832);
        switch (r.kind()) {
            case 0, 1, 3 -> {
                int id = nextId++;
                float p2 = r.kind() == 3 ? 0.0f : ph2;
                log(tick, false, new Net.SummonPayload(r.kind(), r.param(), id, r.x(), r.z(), r.a(), r.b(), ph1, p2, tick));
            }
            case 2 -> {
                int id = nextId++;
                log(tick, false, new Net.SummonPayload((byte) 2, Math.max(0, Math.min(6, r.param() % 10)) + 10 * Math.max(0, Math.min(5, r.param() / 10)), id, r.x(), r.z(),
                        r.a(), r.b(), ph1, 0.0f, tick));
            }
            case 7 -> log(tick, false, new Net.AimPayload(tick, r.a(), r.b(), -1));
            case 8 -> {
                int id = nextId++;
                log(tick, false, new Net.SummonPayload((byte) 4, 0, id, r.x(), r.z(), 0.0, 0.0, ph1, 0.0f, tick));
            }
            case 4 -> {
                // старі прикликані шторми вже не потрібні новим гравцям
                LOG.removeIf(e -> !e.wind);
                log(tick, false, new Net.KillPayload(tick));
            }
            case 5 -> log(tick, true, new Net.WindPayload(tick, Math.max(0.0, Math.min(3.0, r.speed()))));
            case 6 -> log(tick, true, new Net.WindPayload(tick, -1.0));
            default -> { }
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) return;
        PacketDistributor.sendToPlayer(sp, new Net.Hello());
        long now = sp.level().getGameTime();
        LOG.removeIf(e -> !e.wind && now - e.tick > KEEP);
        for (Entry e : LOG) {
            PacketDistributor.sendToPlayer(sp, e.payload);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        BUDGET.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        ServerLevel level = event.getServer().overworld();
        if (level != null) {
            ServerDamage.healTick(level);
            WeatherEvents.tick(level);
            ServerSand.tick(level);
            ServerSeason.tick(level);
            ServerFlood.tick(level);
            ServerGust.tick(level);
            ServerWildfire.tick(level);
            ServerWave.tick(level);
        }
    }

    // ------------------------------------------------------------------------------------ зміни світу

    static void onGust(Net.GustPayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        double vx = Math.max(-3.0, Math.min(3.0, p.vx()));
        double vz = Math.max(-3.0, Math.min(3.0, p.vz()));
        double fx = Math.max(-0.05, Math.min(0.05, p.fx()));
        double fz = Math.max(-0.05, Math.min(0.05, p.fz()));
        ServerGust.set(sp.getUUID(), vx, vz, fx, fz, Math.max(0.0f, Math.min(1.5f, p.hail())), sp.level().getGameTime());
    }

    static void onHang(Net.HangPayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        ServerDamage.hangingWind(sp.serverLevel(), sp.getX(), sp.getY(), sp.getZ(), Math.min(p.mph(), 200.0f));
    }

    static void onScour(Net.ScourPayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        ServerLevel sl = sp.serverLevel();
        int n = 0;
        for (double[] it : p.items()) {
            if (++n > 64) break;
            double cx = it[0];
            double cz = it[1];
            if (Math.abs(cx - sp.getX()) > 200.0 || Math.abs(cz - sp.getZ()) > 200.0) continue;
            float rs = (float) Math.max(0.0, Math.min(40.0, it[2]));
            int samples = (int) Math.max(0.0, Math.min(80.0, it[3]));
            float core = (float) Math.max(0.0, Math.min(12.0, it[4]));
            if (rs > 0.0f && samples > 0) ServerDamage.scourServer(sl, cx, cz, rs, samples);
            if (core > 0.0f) ServerDamage.coreServer(sl, cx, cz, core);
        }
    }

    private static final java.util.Map<java.util.UUID, Long> LAST_TEMP_HURT = new java.util.HashMap<>();

    /** Жара або мороз: раз на 2 с шкода, у холоді ще й візуальне обмерзання як від порошкового снігу. */
    static void onTemp(Net.TempPayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        applyTemp(sp, p.state());
    }

    static void applyTemp(ServerPlayer sp, int state) {
        if (state == 0 || sp.isCreative() || sp.isSpectator()) return;
        long now = sp.serverLevel().getGameTime();
        Long last = LAST_TEMP_HURT.get(sp.getUUID());
        if (last != null && now - last < 40L) return;
        LAST_TEMP_HURT.put(sp.getUUID(), now);
        if (state < 0) {
            sp.setTicksFrozen(Math.min(sp.getTicksRequiredToFreeze() + 20, sp.getTicksFrozen() + 60));
            sp.hurt(sp.damageSources().freeze(), 1.0f);
        } else {
            sp.hurt(sp.damageSources().onFire(), 1.0f);
        }
    }

    static void onSand(Net.SandPayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        ServerSand.hit(sp, p.inten(), p.exposed());
    }

    static void onStrike(Net.StrikePayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        if (Math.abs(p.x() - sp.getX()) > 90.0 || Math.abs(p.z() - sp.getZ()) > 90.0) return;
        ServerLightning.strike(sp.serverLevel(), p.x(), p.z(), Math.max(0.0f, Math.min(1.0f, p.wet())));
    }

    static void onRain(Net.RainPayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        ServerFlood.rain(sp, Math.max(0.0f, Math.min(1.0f, p.inten())), Math.max(0.0f, Math.min(1.0f, p.heavy())), p.freezing());
    }

    static void onSnow(Net.SnowPayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        ServerSnow.fall(sp.serverLevel(), sp.getX(), sp.getZ(), Math.max(0.0f, Math.min(1.0f, p.inten())),
                Math.max(0.0f, Math.min(1.0f, p.heavy())));
    }

    static void onSensor(Net.SensorPayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        ServerLevel sl = sp.serverLevel();
        BlockPos pos = BlockPos.of(p.pos());
        if (Math.abs(pos.getX() - sp.getX()) > 64.0 || Math.abs(pos.getZ() - sp.getZ()) > 64.0) return;
        if (!sl.hasChunkAt(pos)) return;
        BlockState st = sl.getBlockState(pos);
        int power = Math.max(0, Math.min(15, p.power()));
        if (st.is(ModBlocks.ANEMOMETER.get())) {
            if (st.getValue(AnemometerBlock.POWER) != power) {
                sl.setBlock(pos, st.setValue(AnemometerBlock.POWER, power), 3);
            }
        } else if (st.is(ModBlocks.DETECTOR.get())) {
            int v = power > 0 ? 15 : 0;
            if (st.getValue(TornadoDetectorBlock.POWER) != v) {
                sl.setBlock(pos, st.setValue(TornadoDetectorBlock.POWER, v), 3);
            }
        }
    }

    static void onBlocks(Net.BlocksPayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        ServerLevel sl = sp.serverLevel();
        int count = Math.min(p.pos().length, 256);
        for (int i = 0; i < count; i++) {
            BlockPos pos = BlockPos.of(p.pos()[i]);
            if (Math.abs(pos.getX() - sp.getX()) > 128.0 || Math.abs(pos.getZ() - sp.getZ()) > 128.0) continue;
            if (!sl.hasChunkAt(pos)) continue;
            BlockState st = sl.getBlockState(pos);
            Block expected = BuiltInRegistries.BLOCK.byId(p.expected()[i]);
            if (st.getBlock() != expected || st.isAir()) continue;
            // тільки те, що вітер взагалі може зірвати (без бедроку, команд-блоків тощо)
            if (BlockWind.threshold(st) >= BlockWind.NEVER) continue;
            sl.setBlock(pos, Blocks.AIR.defaultBlockState(), 18);
            ServerDamage.dropDependents(sl, pos);
        }
    }

    static void onPull(Net.PullPayload p, Player player) {
        if (!(player instanceof ServerPlayer sp) || !budget(sp)) return;
        if (Math.abs(p.cx() - sp.getX()) > 300.0 || Math.abs(p.cz() - sp.getZ()) > 300.0) return;
        long now = sp.level().getGameTime();
        Long last = PULLED.get(p.cell());
        if (last != null && now - last < 2L) return;   // кілька гравців не множать силу
        PULLED.put(p.cell(), now);
        if (PULLED.size() > 64) PULLED.clear();
        ServerLevel sl = sp.serverLevel();
        float reach = Math.min(p.reach(), 200.0f);
        float k = Math.max(0.4f, Math.min(2.4f, p.k()));
        AABB box = new AABB(p.cx() - reach, p.y() - 80.0, p.cz() - reach, p.cx() + reach, p.y() + 140.0, p.cz() + reach);
        for (LivingEntity e : sl.getEntitiesOfClass(LivingEntity.class, box)) {
            if (e instanceof Player || !e.isAlive()) continue;
            if (!sl.canSeeSky(e.blockPosition())) continue;
            double gy = sl.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    net.minecraft.util.Mth.floor(e.getX()), net.minecraft.util.Mth.floor(e.getZ()));
            Whirl.apply(e, k, Storms.efFromMph(k * 120.0f), p.cx(), p.cz(), p.rc(), reach, gy, now, 1.6);
        }
    }
}
