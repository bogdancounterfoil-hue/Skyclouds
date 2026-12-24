package com.example.skyclouds;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;

/**
 * Мережа мода. Мод необов'язковий для сервера: гравці без нього теж можуть зайти (канали optional),
 * а мод без серверної частини працює як раніше, лише локально.
 *
 * Сервер: приймає команди (/vortex summon, kill, wind), веде спільний журнал подій і розсилає його всім,
 * а також застосовує зміни світу, які просить клієнт (зривання блоків, слід, затягування мобів).
 * Клієнти малюють шторми самі: вони детерміновані за часом гри (див. Wind).
 */
public final class Net {
    private Net() {}

    private static ResourceLocation loc(String path) {
        return ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, path);
    }

    /** Сервер каже клієнту, що має мод. */
    public record Hello() implements CustomPacketPayload {
        public static final Type<Hello> TYPE = new Type<>(loc("hello"));
        public static final StreamCodec<FriendlyByteBuf, Hello> CODEC = StreamCodec.unit(new Hello());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Створено шторм. kind: 0 шторм, 1 суперкомірка, 2 торнадо, 3 шквал, 4 циклон. */
    public record SummonPayload(byte kind, int param, int id, double wx, double wz, double ax, double az,
                                float ph1, float ph2, long tick) implements CustomPacketPayload {
        public static final Type<SummonPayload> TYPE = new Type<>(loc("summon"));
        public static final StreamCodec<FriendlyByteBuf, SummonPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeByte(p.kind);
                    b.writeInt(p.param);
                    b.writeInt(p.id);
                    b.writeDouble(p.wx);
                    b.writeDouble(p.wz);
                    b.writeDouble(p.ax);
                    b.writeDouble(p.az);
                    b.writeFloat(p.ph1);
                    b.writeFloat(p.ph2);
                    b.writeLong(p.tick);
                },
                b -> new SummonPayload(b.readByte(), b.readInt(), b.readInt(), b.readDouble(), b.readDouble(),
                        b.readDouble(), b.readDouble(), b.readFloat(), b.readFloat(), b.readLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record KillPayload(long tick) implements CustomPacketPayload {
        public static final Type<KillPayload> TYPE = new Type<>(loc("kill"));
        public static final StreamCodec<FriendlyByteBuf, KillPayload> CODEC = StreamCodec.of(
                (b, p) -> b.writeLong(p.tick), b -> new KillPayload(b.readLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Ручний вітер з моменту tick (блоків за тік; менше 0 = авто). */
    public record WindPayload(long tick, double speed) implements CustomPacketPayload {
        public static final Type<WindPayload> TYPE = new Type<>(loc("wind"));
        public static final StreamCodec<FriendlyByteBuf, WindPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeLong(p.tick);
                    b.writeDouble(p.speed);
                },
                b -> new WindPayload(b.readLong(), b.readDouble()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Шторми спрямовано до точки світу. */
    public record AimPayload(long tick, double x, double z, int id) implements CustomPacketPayload {
        public static final Type<AimPayload> TYPE = new Type<>(loc("aim"));
        public static final StreamCodec<FriendlyByteBuf, AimPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeLong(p.tick);
                    b.writeDouble(p.x);
                    b.writeDouble(p.z);
                    b.writeInt(p.id);
                },
                b -> new AimPayload(b.readLong(), b.readDouble(), b.readDouble(), b.readInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Вітер дме на гравця зі швидкістю mph: сервер може зламати картини поруч. */
    public record HangPayload(float mph) implements CustomPacketPayload {
        public static final Type<HangPayload> TYPE = new Type<>(loc("hang"));
        public static final StreamCodec<FriendlyByteBuf, HangPayload> CODEC = StreamCodec.of(
                (b, p) -> b.writeFloat(p.mph), b -> new HangPayload(b.readFloat()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Вітер біля гравця (блоків за тік): сервер зносить ним стріли й метальні снаряди поруч. */
    public record GustPayload(float vx, float vz, float fx, float fz, float hail) implements CustomPacketPayload {
        public static final Type<GustPayload> TYPE = new Type<>(loc("gust"));
        public static final StreamCodec<FriendlyByteBuf, GustPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeFloat(p.vx);
                    b.writeFloat(p.vz);
                    b.writeFloat(p.fx);
                    b.writeFloat(p.fz);
                    b.writeFloat(p.hail);
                }, b -> new GustPayload(b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Клієнт просить виконати команду. kind: 0..3 як у SummonPayload, 4 kill, 5 wind <speed>, 6 wind auto, 7 aim (a, b = точка), 8 циклон. */
    public record RequestPayload(byte kind, int param, double x, double z, double a, double b, double speed)
            implements CustomPacketPayload {
        public static final Type<RequestPayload> TYPE = new Type<>(loc("request"));
        public static final StreamCodec<FriendlyByteBuf, RequestPayload> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeByte(p.kind);
                    buf.writeInt(p.param);
                    buf.writeDouble(p.x);
                    buf.writeDouble(p.z);
                    buf.writeDouble(p.a);
                    buf.writeDouble(p.b);
                    buf.writeDouble(p.speed);
                },
                buf -> new RequestPayload(buf.readByte(), buf.readInt(), buf.readDouble(), buf.readDouble(),
                        buf.readDouble(), buf.readDouble(), buf.readDouble()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Слід торнадо: кожен запис {cx, cz, радіус, проби, радіус ядра}. */
    public record ScourPayload(List<double[]> items) implements CustomPacketPayload {
        public static final Type<ScourPayload> TYPE = new Type<>(loc("scour"));
        public static final StreamCodec<FriendlyByteBuf, ScourPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeVarInt(p.items.size());
                    for (double[] it : p.items) {
                        for (int i = 0; i < 5; i++) b.writeDouble(it[i]);
                    }
                },
                b -> {
                    int n = Math.min(b.readVarInt(), 64);
                    List<double[]> list = new ArrayList<>();
                    for (int k = 0; k < n; k++) {
                        double[] it = new double[5];
                        for (int i = 0; i < 5; i++) it[i] = b.readDouble();
                        list.add(it);
                    }
                    return new ScourPayload(list);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Зірвані вітром блоки: позиція, очікуваний блок (id реєстру), що зробити (0 прибрати). */
    public record BlocksPayload(long[] pos, int[] expected) implements CustomPacketPayload {
        public static final Type<BlocksPayload> TYPE = new Type<>(loc("blocks"));
        public static final StreamCodec<FriendlyByteBuf, BlocksPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeVarInt(p.pos.length);
                    for (int i = 0; i < p.pos.length; i++) {
                        b.writeLong(p.pos[i]);
                        b.writeVarInt(p.expected[i]);
                    }
                },
                b -> {
                    int n = Math.min(b.readVarInt(), 256);
                    long[] pos = new long[n];
                    int[] exp = new int[n];
                    for (int i = 0; i < n; i++) {
                        pos[i] = b.readLong();
                        exp[i] = b.readVarInt();
                    }
                    return new BlocksPayload(pos, exp);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Клієнт звітує про крайню температуру: +1 нестерпний жар, -1 замерзання. */
    public record TempPayload(byte state) implements CustomPacketPayload {
        public static final Type<TempPayload> TYPE = new Type<>(loc("temp"));
        public static final StreamCodec<FriendlyByteBuf, TempPayload> CODEC = StreamCodec.of(
                (b, p) -> b.writeByte(p.state), b -> new TempPayload(b.readByte()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Клієнт повідомляє: тут піщана буря із силою inten; exposed це чи гравець без захисту. */
    public record SandPayload(float inten, boolean exposed) implements CustomPacketPayload {
        public static final Type<SandPayload> TYPE = new Type<>(loc("sand"));
        public static final StreamCodec<FriendlyByteBuf, SandPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeFloat(p.inten);
                    b.writeBoolean(p.exposed);
                },
                b -> new SandPayload(b.readFloat(), b.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Клієнт повідомляє: тут іде сніг із такою силою (0..1) і такою зливою/бурею (0..1). */
    public record SnowPayload(float inten, float heavy) implements CustomPacketPayload {
        public static final Type<SnowPayload> TYPE = new Type<>(loc("snow"));
        public static final StreamCodec<FriendlyByteBuf, SnowPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeFloat(p.inten);
                    b.writeFloat(p.heavy);
                },
                b -> new SnowPayload(b.readFloat(), b.readFloat()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Клієнт повідомляє: блискавка вдарила в землю тут (x, z), де вологість опадів wet 0..1. */
    public record StrikePayload(double x, double z, float wet) implements CustomPacketPayload {
        public static final Type<StrikePayload> TYPE = new Type<>(loc("strike"));
        public static final StreamCodec<FriendlyByteBuf, StrikePayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeDouble(p.x);
                    b.writeDouble(p.z);
                    b.writeFloat(p.wet);
                },
                b -> new StrikePayload(b.readDouble(), b.readDouble(), b.readFloat()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Клієнт повідомляє: тут іде дощ із силою inten, зливою heavy; freezing = холодний дощ. */
    public record RainPayload(float inten, float heavy, boolean freezing) implements CustomPacketPayload {
        public static final Type<RainPayload> TYPE = new Type<>(loc("rain"));
        public static final StreamCodec<FriendlyByteBuf, RainPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeFloat(p.inten);
                    b.writeFloat(p.heavy);
                    b.writeBoolean(p.freezing);
                },
                b -> new RainPayload(b.readFloat(), b.readFloat(), b.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Показання анемометра: позиція блока й рівень редстоун-сигналу 0..15. */
    public record SensorPayload(long pos, int power) implements CustomPacketPayload {
        public static final Type<SensorPayload> TYPE = new Type<>(loc("sensor"));
        public static final StreamCodec<FriendlyByteBuf, SensorPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeLong(p.pos);
                    b.writeVarInt(p.power);
                },
                b -> new SensorPayload(b.readLong(), b.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Затягування мобів торнадо: центр, радіуси й коефіцієнт сили. */
    public record PullPayload(int cell, long tick, double cx, double cz, float rc, float reach, float k, double y)
            implements CustomPacketPayload {
        public static final Type<PullPayload> TYPE = new Type<>(loc("pull"));
        public static final StreamCodec<FriendlyByteBuf, PullPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeInt(p.cell);
                    b.writeLong(p.tick);
                    b.writeDouble(p.cx);
                    b.writeDouble(p.cz);
                    b.writeFloat(p.rc);
                    b.writeFloat(p.reach);
                    b.writeFloat(p.k);
                    b.writeDouble(p.y);
                },
                b -> new PullPayload(b.readInt(), b.readLong(), b.readDouble(), b.readDouble(), b.readFloat(),
                        b.readFloat(), b.readFloat(), b.readDouble()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("1").optional();
        r.playToClient(Hello.TYPE, Hello.CODEC, (p, ctx) -> ctx.enqueueWork(ClientNet::onHello));
        r.playToClient(SummonPayload.TYPE, SummonPayload.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ClientNet.onSummon(p)));
        r.playToClient(KillPayload.TYPE, KillPayload.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ClientNet.onKill(p)));
        r.playToClient(WindPayload.TYPE, WindPayload.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ClientNet.onWind(p)));
        r.playToClient(AimPayload.TYPE, AimPayload.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ClientNet.onAim(p)));
        r.playToServer(HangPayload.TYPE, HangPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onHang(p, ctx.player())));
        r.playToServer(GustPayload.TYPE, GustPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onGust(p, ctx.player())));
        r.playToServer(RequestPayload.TYPE, RequestPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onRequest(p, ctx.player())));
        r.playToServer(ScourPayload.TYPE, ScourPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onScour(p, ctx.player())));
        r.playToServer(BlocksPayload.TYPE, BlocksPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onBlocks(p, ctx.player())));
        r.playToServer(SensorPayload.TYPE, SensorPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onSensor(p, ctx.player())));
        r.playToServer(SandPayload.TYPE, SandPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onSand(p, ctx.player())));
        r.playToServer(StrikePayload.TYPE, StrikePayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onStrike(p, ctx.player())));
        r.playToServer(RainPayload.TYPE, RainPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onRain(p, ctx.player())));
        r.playToServer(TempPayload.TYPE, TempPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onTemp(p, ctx.player())));
        r.playToServer(SnowPayload.TYPE, SnowPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onSnow(p, ctx.player())));
        r.playToServer(PullPayload.TYPE, PullPayload.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> ServerSide.onPull(p, ctx.player())));
    }
}
