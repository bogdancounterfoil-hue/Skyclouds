package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;

/**
 * Дії торнадо у світі (лише клієнт):
 *  - висота землі під торнадо для малювання воронки;
 *  - коли воронка вже торкнулася землі, вітер зриває блоки, чий поріг (BlockWind) нижчий за швидкість вітру
 *    в цій точці; зривається лише відкрите небу (бункер під землею чи під товстим дахом у безпеці);
 *  - сліди: трава під торнадо стає звичайною землею, дрібні рослини зникають;
 *  - зірвані блоки крутяться навколо торнадо кубиками з їхньою текстурою й через кілька секунд зникають.
 *
 * Блоки змінюються лише в локальній копії світу гравця. Усе зірване пам'ятаємо й прибираємо знову,
 * коли сервер надсилає чанк заново.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class TornadoEffects {
    private static final int MAX = 360;           // кубиків-уламків одночасно
    private static final int RECORDS_MAX = 80000; // скільки змін пам'ятаємо
    private static final float VIEW = 150.0f;     // далі цієї відстані від гравця блоки не чіпаємо

    private static final HashMap<Integer, Float> GROUND = new HashMap<>();

    // уламки
    private static final float[] X = new float[MAX];
    private static final float[] Y = new float[MAX];
    private static final float[] Z = new float[MAX];
    private static final float[] PX = new float[MAX];
    private static final float[] PY = new float[MAX];
    private static final float[] PZ = new float[MAX];
    private static final float[] SX = new float[MAX];   // де блок стояв
    private static final float[] SY = new float[MAX];
    private static final float[] SZ = new float[MAX];
    private static final float[] ANG = new float[MAX];
    private static final float[] RAD0 = new float[MAX];
    private static final float[] ORB = new float[MAX];
    private static final float[] RISE = new float[MAX];
    private static final float[] SIZE = new float[MAX];
    private static final float[] YAW = new float[MAX];
    private static final float[] SPIN = new float[MAX];
    private static final int[] AGE = new int[MAX];
    private static final int[] LIFE = new int[MAX];
    private static final int[] CELL = new int[MAX];
    private static final int[] TYPE = new int[MAX];     // 0 блок, 1 патичок, 2 пилюка
    private static TextureAtlasSprite logSprite;
    private static TextureAtlasSprite dustSprite;
    private static TextureAtlasSprite graySprite;
    private static final ArrayList<float[]> TRAIL = new ArrayList<>();   // {x, z, радіус}
    private static final HashMap<Integer, float[]> LAST_TRAIL = new HashMap<>();
    private static int trailCursor;
    private static final int[] COLOR = new int[MAX];
    private static final TextureAtlasSprite[] SPRITE = new TextureAtlasSprite[MAX];
    private static int count;

    private static final class Rec {
        final long pos;
        final Block orig;
        final boolean dirt;

        Rec(long pos, Block orig, boolean dirt) {
            this.pos = pos;
            this.orig = orig;
            this.dirt = dirt;
        }
    }

    private static final ArrayList<Rec> RECORDS = new ArrayList<>();
    private static int cursor;
    private static long lastTime = -1L;
    private static VertexBuffer buffer;

    private static final int[] DX = {1, -1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, 1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, 1, -1};

    private TornadoEffects() {}

    private static long tickCount;
    private static int lastRemoved;

    /** Рядки для /vortex tornadoinfo: що зараз робить торнадо. */
    static java.util.List<String> info(Minecraft mc, float time) {
        java.util.List<String> out = new ArrayList<>();
        out.add("turned to dirt: " + ServerDamage.dirtDone + ", blocks torn off: " + removedDone + ", effect ticks: " + tickCount + ", block changes: " + RECORDS.size() + ", trail: " + TRAIL.size()
                + ", debris: " + count + ", damage: " + CloudConfig.TORNADO_DAMAGE.get());
        double ox = Wind.x(0.0f);
        double oz = Wind.z(0.0f);
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (!c.tor) continue;
            double dx = c.torX(time) + ox - mc.player.getX();
            double dz = c.torZ(time) + oz - mc.player.getZ();
            out.add(String.format(java.util.Locale.ROOT, "EF%.1f, distance %.0f, touchdown %.2f, wind %.0f mph, rotation %.2f, ground %s",
                    c.efNow(time), Math.sqrt(dx * dx + dz * dz), c.prog(time), c.torMph(time), c.rot(time), GROUND.get(c.id)));
        }
        return out;
    }

    static void clear() {
        count = 0;
        GROUND.clear();
        logSprite = null;
        dustSprite = null;
        graySprite = null;
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
    }

    /** Висота землі під торнадо; поки чанк не завантажений, беремо рівень гравця. */
    static float groundY(Storms.Cell c, Vec3 cam) {
        Float g = GROUND.get(c.id);
        return g != null ? g : (float) cam.y - 1.0f;
    }

    /** Коливання кінчика воронки (так само рахує і рендер). */
    static float sway(Storms.Cell c, float time, float rbase, boolean z) {
        return z ? 6.0f * (float) Math.cos(time * 0.0033f + c.id * 0.7f) : 6.0f * (float) Math.sin(time * 0.004f + c.id);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || mc.isPaused()) return;

        long now = level.getGameTime();
        if (lastTime >= 0L && now < lastTime - 100L) {
            RECORDS.clear();
            TRAIL.clear();
            LAST_TRAIL.clear();
            cursor = 0;
            count = 0;
            GROUND.clear();
        }
        lastTime = now;
        ClientNet.flush();
        tickCount++;
        reapply(level);
        moveDebris(now);
        if (!CloudConfig.ENABLED.get()) return;
        float time = (float) now;
        double ox = Wind.x(0.0f);
        double oz = Wind.z(0.0f);
        double px = mc.player.getX();
        double pz = mc.player.getZ();

        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (!c.tor) continue;
            float prog = c.prog(time);
            if (prog <= 0.0f) continue;
            float rbase = Math.max(c.torBaseRadius(time), 0.8f);
            double wx = c.torX(time) + ox;
            double wz = c.torZ(time) + oz;
            BlockPos gp = new BlockPos(Mth.floor(wx), 64, Mth.floor(wz));
            if (level.hasChunkAt(gp)) {
                float h = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, gp.getX(), gp.getZ());
                Float old = GROUND.get(c.id);
                GROUND.put(c.id, old == null ? h : old + (h - old) * 0.25f);
            } else if (!GROUND.containsKey(c.id)) {
                GROUND.put(c.id, (float) mc.player.getY());
            }

            boolean touched = prog >= 0.97f;
            // слабкий вітер працює вже під обертанням і під час опускання воронки: листя й дрібниці зриваються раніше
            if (!CloudConfig.TORNADO_DAMAGE.get() || (!touched && c.rot(time) < 0.4f)) continue;
            double cx = wx + sway(c, time, rbase, false);
            double cz = wz + sway(c, time, rbase, true);
            if (touched) addTrail(c, cx, cz, rbase);
            double ddx = cx - px;
            double ddz = cz - pz;
            double pd = Math.sqrt(ddx * ddx + ddz * ddz);
            if (pd > VIEW + 140.0) continue;
            float rs0 = rbase * 1.6f + 1.5f;
            int samp0 = Mth.clamp((int) (rs0 * rs0 * 0.18f), 6, 40);
            if (touched) scour(level, cx, cz, rs0, samp0, px, pz, c.efNow(time), c);
            wind(mc, level, c, cx, cz, time, px, pz, now);
            if (!touched) continue;
            ambient(mc, level, c, cx, cz, time, rbase);
            grayParticles(level, c, cx, cz, time, rbase);
            pull(mc, level, c, cx, cz, time, rbase, now);
        }
        trailTick(level, px, pz);
        if (CloudConfig.TORNADO_DAMAGE.get()) windTick(mc, level, time, px, pz, now);
        if (CloudConfig.TORNADO_DAMAGE.get()) {
            for (int i = 0; i < Storms.activeSize(); i++) {
                Storms.Cell c = Storms.active(i);
                if (c.cy) cycloneTick(mc, level, c, time, ox, oz, px, pz, now);
            }
        }
    }

    /** Вітер циклону навколо гравця: зриває листя й слабкі блоки, б'є вікна, ламає картини й рамки. */
    private static void cycloneTick(Minecraft mc, ClientLevel level, Storms.Cell c, float time, double ox, double oz,
                                    double px, double pz, long now) {
        float pdx = (float) (px - ox) - c.cx;
        float pdz = (float) (pz - oz) - c.cz;
        float mphP = c.cyMph(Mth.sqrt(pdx * pdx + pdz * pdz), time);
        if (mphP < 45.0f) return;
        int removed = 0;
        int samples = 10 + (int) (mphP * 0.12f);
        int events = 0;
        for (int s = 0; s < samples && removed < 2; s++) {
            double a = Math.random() * 6.2831853;
            double r = VIEW * Math.sqrt(Math.random());
            double x = px + Math.cos(a) * r;
            double z = pz + Math.sin(a) * r;
            float cdx = (float) (x - ox) - c.cx;
            float cdz = (float) (z - oz) - c.cz;
            float mph = c.cyMph(Mth.sqrt(cdx * cdx + cdz * cdz), time) * (0.8f + 0.4f * (float) Math.random());
            if (mph < 45.0f) continue;
            int bx = Mth.floor(x);
            int bz = Mth.floor(z);
            if (!level.hasChunkAt(new BlockPos(bx, 64, bz))) continue;
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) - 1;
            if (top <= level.getMinBuildHeight()) continue;
            int by = top - (int) (Math.random() * Math.random() * 4.0);
            BlockPos pos = new BlockPos(bx, by, bz);
            BlockState st = level.getBlockState(pos);
            if (st.isAir()) continue;
            float limit = BlockWind.threshold(st);
            if (mph < limit) continue;
            if (by < top && !exposed(level, pos)) continue;
            if (terrainSkip(st, by, top, bx, bz)) continue;
            if (Math.random() > 0.35) continue;
            if (!BlockWind.isSoft(limit) && events < 2 && Math.random() < 0.4) {
                level.levelEvent(2001, pos, Block.getId(st));
                events++;
            }
            record(pos, st.getBlock(), false);
            setReal(level, pos, Blocks.AIR.defaultBlockState(), st.getBlock());
            removedDone++;
            removed++;
        }
        // картини й рамки на відкритих стінах
        if (now % 10L == 0L && mphP >= 60.0f) {
            MinecraftServer srv = mc.getSingleplayerServer();
            if (srv != null) {
                final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim = level.dimension();
                final double fx = px;
                final double fy = mc.player.getY();
                final double fz = pz;
                final float fm = mphP;
                srv.execute(() -> ServerDamage.hangingWind(srv.getLevel(dim), fx, fy, fz, fm));
            } else if (ClientNet.serverHasMod) {
                ClientNet.queueHang(mphP);
            }
        }
    }

    /**
     * Звичайний вітер (не торнадо): якщо швидкість досить велика (шквал, /vortex wind 100), він зриває листя й слабкі
     * блоки так само, як торнадо, але з порогом за реальною силою вітру в цій точці. Прикриті блоки (не відкриті небу) стоять.
     */
    private static void windTick(Minecraft mc, ClientLevel level, float time, double px, double pz, long now) {
        float base = (float) (Wind.speed() * 20.0 * 2.237);
        float mphP = base + Storms.windBoost((float) (px - Wind.offsetX((long) time)), (float) (pz - Wind.offsetZ((long) time)), time) * 60.0f;
        if (mphP < 25.0f) return;
        int removed = 0;
        int samples = 8 + (int) Math.min(60.0f, mphP * 0.15f);
        for (int s = 0; s < samples && removed < 3; s++) {
            double a = Math.random() * 6.2831853;
            double r = VIEW * Math.sqrt(Math.random());
            double x = px + Math.cos(a) * r;
            double z = pz + Math.sin(a) * r;
            float mph = mphP * (0.85f + 0.3f * (float) Math.random());
            int bx = Mth.floor(x);
            int bz = Mth.floor(z);
            if (!level.hasChunkAt(new BlockPos(bx, 64, bz))) continue;
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) - 1;
            if (top <= level.getMinBuildHeight()) continue;
            int by = top - (int) (Math.random() * Math.random() * 4.0);
            BlockPos pos = new BlockPos(bx, by, bz);
            BlockState st = level.getBlockState(pos);
            if (st.isAir()) continue;
            float limit = BlockWind.threshold(st);
            if (mph < limit) continue;
            if (by < top && !exposed(level, pos)) continue;
            if (terrainSkip(st, by, top, bx, bz)) continue;
            if (Math.random() > 0.3) continue;
            record(pos, st.getBlock(), false);
            setReal(level, pos, Blocks.AIR.defaultBlockState(), st.getBlock());
            removedDone++;
            removed++;
        }
        if (now % 10L == 0L && mphP >= 60.0f) {
            MinecraftServer srv = mc.getSingleplayerServer();
            if (srv != null) {
                final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim = level.dimension();
                final double fx = px;
                final double fy = mc.player.getY();
                final double fz = pz;
                final float fm = mphP;
                srv.execute(() -> ServerDamage.hangingWind(srv.getLevel(dim), fx, fy, fz, fm));
            } else if (ClientNet.serverHasMod) {
                ClientNet.queueHang(mphP);
            }
        }
    }

    /** Слід запам'ятовується, щоб трава стала землею й там, де чанки завантажаться пізніше. */
    private static void addTrail(Storms.Cell c, double x, double z, float rbase) {
        float[] last = LAST_TRAIL.get(c.id);
        if (last != null) {
            float dx = (float) x - last[0];
            float dz = (float) z - last[1];
            if (dx * dx + dz * dz < 25.0f) return;
        }
        LAST_TRAIL.put(c.id, new float[] {(float) x, (float) z});
        TRAIL.add(new float[] {(float) x, (float) z, rbase * 1.6f + 1.5f});
        if (TRAIL.size() > 6000) {
            TRAIL.remove(0);
            if (trailCursor > 0) trailCursor--;
        }
    }

    private static void trailTick(ClientLevel level, double px, double pz) {
        int n = TRAIL.size();
        if (n == 0) return;
        for (int k = 0; k < 16; k++) {
            if (trailCursor >= n) trailCursor = 0;
            float[] t = TRAIL.get(trailCursor++);
            if (Math.abs(t[0] - px) > VIEW + 20.0 || Math.abs(t[1] - pz) > VIEW + 20.0) continue;
            scour(level, t[0], t[1], t[2], 5, px, pz, 0.0f, null);
        }
    }

    /** Слід: трава під торнадо стає землею, дрібні рослини зникають. */
    private static void scour(ClientLevel level, double cx, double cz, float rs, int samples,
                              double px, double pz, float ef, Storms.Cell cell) {
        final MinecraftServer srv = Minecraft.getInstance().getSingleplayerServer();
        if (srv != null) {
            // в одиночній грі землю роблять прямо на сервері: без привидів і без залежності від клієнтських висотних карт
            final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim = level.dimension();
            final double fx = cx;
            final double fz = cz;
            final float fr = rs;
            final int fn = samples;
            // у смузі, де проходить сама воронка (EF1+), поверхня стає темним ґрунтом суцільною смугою
            // ширина смуги росте разом із воронкою (на початку 1-2 блоки) і так само вужчає наприкінці
            final float coreW = Math.max(0.0f, (rs - 1.5f) / 1.6f * 1.25f);
            final float core = (cell != null && ef >= 1.0f && coreW >= 0.7f) ? coreW : 0.0f;
            srv.execute(() -> {
                ServerLevel sl = srv.getLevel(dim);
                ServerDamage.scourServer(sl, fx, fz, fr, fn);
                if (core > 0.0f) ServerDamage.coreServer(sl, fx, fz, core);
            });
            return;
        }
        if (ClientNet.serverHasMod) {
            // виділений сервер: просимо його зробити слід (пакети збираються й летять раз на тік)
            final float coreW2 = Math.max(0.0f, (rs - 1.5f) / 1.6f * 1.25f);
            final float core2 = (cell != null && ef >= 1.0f && coreW2 >= 0.7f) ? coreW2 : 0.0f;
            if (Math.abs(cx - px) <= VIEW + 20.0 && Math.abs(cz - pz) <= VIEW + 20.0) {
                ClientNet.queueScour(cx, cz, rs, samples, core2);
            }
            return;
        }
        for (int s = 0; s < samples; s++) {
            double a = Math.random() * 6.2831853;
            double r = Math.sqrt(Math.random()) * rs;
            double x = cx + Math.cos(a) * r;
            double z = cz + Math.sin(a) * r;
            if (Math.abs(x - px) > VIEW || Math.abs(z - pz) > VIEW) continue;
            BlockPos probe = new BlockPos(Mth.floor(x), 64, Mth.floor(z));
            if (!level.hasChunkAt(probe)) continue;
            int by = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, probe.getX(), probe.getZ()) - 1;
            if (by <= level.getMinBuildHeight()) continue;
            BlockPos pos = new BlockPos(probe.getX(), by, probe.getZ());
            BlockState st = level.getBlockState(pos);
            if (st.is(Blocks.GRASS_BLOCK) || st.is(Blocks.PODZOL) || st.is(Blocks.MYCELIUM)) {
                record(pos, st.getBlock(), true);
                setReal(level, pos, Blocks.DIRT.defaultBlockState(), st.getBlock());
                ServerDamage.dirtDone++;
            }
            // рослини на землі й над нею
            BlockPos up = pos.above();
            BlockState us = level.getBlockState(up);
            if (!us.isAir() && BlockWind.isSoft(BlockWind.threshold(us))) {
                record(up, us.getBlock(), false);
                setReal(level, up, Blocks.AIR.defaultBlockState(), us.getBlock());
            }
        }
    }

    /** Вітер зриває блоки, чий поріг нижчий за швидкість вітру в цій точці. */
    private static void wind(Minecraft mc, ClientLevel level, Storms.Cell c, double cx, double cz, float time,
                             double px, double pz, long now) {
        float peak = c.peakMph(time);
        float ef = Math.max(0.0f, c.efNow(time));
        float rc = c.torBaseRadius(time) * 1.2f + 8.0f + (1.0f - Storms.smooth01(c.prog(time))) * (14.0f + 26.0f * c.rot(time));
        // де ще вітер сильніший за 50 миль/год
        float reach = Math.min(200.0f, rc * (float) Math.pow(Math.max(1.0f, peak / 50.0f), 0.6667));
        int samples = 70 + (int) (45.0f * ef);
        int maxRemove = 4 + (int) (5.0f * ef);
        int removed = 0;
        int events = 0;
        for (int s = 0; s < samples && removed < maxRemove; s++) {
            double a = Math.random() * 6.2831853;
            double r = reach * Math.pow(Math.random(), 1.7);
            double x = cx + Math.cos(a) * r;
            double z = cz + Math.sin(a) * r;
            if (Math.abs(x - px) > VIEW || Math.abs(z - pz) > VIEW) continue;
            float mph = c.mphAt((float) r, time) * (0.85f + 0.3f * (float) Math.random());
            if (mph < 45.0f) continue;

            int bx = Mth.floor(x);
            int bz = Mth.floor(z);
            if (!level.hasChunkAt(new BlockPos(bx, 64, bz))) continue;
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) - 1;
            if (top <= level.getMinBuildHeight()) continue;
            // не лише верхній блок: вікна й листя всередині крони теж (до 10 блоків униз від верху колонки)
            int by = top - (int) (Math.random() * Math.random() * 10.0);
            BlockPos pos = new BlockPos(bx, by, bz);
            BlockState st = level.getBlockState(pos);
            if (st.isAir()) continue;
            float limit = BlockWind.threshold(st);
            if (mph < limit) continue;
            if (by < top && !exposed(level, pos)) continue;   // верхній блок колонки відкритий небу за визначенням
            if (terrainSkip(st, by, top, bx, bz)) continue;
            // чим сильніший вітер за поріг блоку, тим певніше він зривається
            if (Math.random() > Math.min(1.0f, 0.45f + 0.9f * (mph / Math.max(1.0f, limit) - 1.0f))) continue;

            boolean soft = BlockWind.isSoft(limit);
            TextureAtlasSprite sprite = null;
            int tint = -1;
            if (!soft) {
                sprite = mc.getBlockRenderer().getBlockModelShaper().getParticleIcon(st);
                tint = mc.getBlockColors().getColor(st, level, pos, 0);
                if (events < 2 && Math.random() < 0.25) {
                    level.levelEvent(2001, pos, Block.getId(st));
                    events++;
                }
            }
            record(pos, st.getBlock(), false);
            setReal(level, pos, Blocks.AIR.defaultBlockState(), st.getBlock());
            removedDone++;
            if (sprite != null) {
                spawn(c, bx + 0.5f, by + 0.5f, bz + 0.5f, (float) cx, (float) cz, mph, sprite, tint);
            }
            removed++;
        }
    }

    private static TextureAtlasSprite sprite(Minecraft mc, Block b) {
        return mc.getBlockRenderer().getBlockModelShaper().getParticleIcon(b.defaultBlockState());
    }

    /** Патички й коричнева пилюка, що літають навколо торнадо. */
    private static void ambient(Minecraft mc, ClientLevel level, Storms.Cell c, double cx, double cz, float time,
                                float rbase) {
        if (logSprite == null) logSprite = sprite(mc, Blocks.OAK_LOG);
        if (dustSprite == null) dustSprite = sprite(mc, Blocks.COARSE_DIRT);
        if (graySprite == null) graySprite = sprite(mc, Blocks.WHITE_CONCRETE);
        Float gy = GROUND.get(c.id);
        float g = gy != null ? gy : (float) mc.player.getY();
        float rc = rbase * 1.2f + 8.0f;
        float mph = c.torMph(time);
        int dust = 3 + (int) (mph / 60.0f);
        for (int k = 0; k < dust + 1; k++) {
            boolean stick = k == 0 && Math.random() < 0.7;
            double a = Math.random() * 6.2831853;
            double r = rc * (0.3 + Math.random() * 1.6);
            float x = (float) (cx + Math.cos(a) * r);
            float z = (float) (cz + Math.sin(a) * r);
            if (count >= MAX) remove(0);
            int i = count++;
            X[i] = PX[i] = SX[i] = x;
            Y[i] = PY[i] = SY[i] = g + (float) Math.random() * 2.0f;
            Z[i] = PZ[i] = SZ[i] = z;
            CELL[i] = c.id;
            ANG[i] = (float) a;
            RAD0[i] = (float) r;
            float ring0 = (float) Whirl.wall(rc, 0.0) * 1.12f + 3.0f;
            ORB[i] = ring0 + (float) Math.random() * (rc * 0.4f + 6.0f);   // пил і гілки крутяться поза стінкою
            TYPE[i] = stick ? 1 : 2;
            RISE[i] = stick ? 0.30f + (float) Math.random() * 0.30f : 0.12f + (float) Math.random() * 0.25f;
            SIZE[i] = stick ? 0.45f + (float) Math.random() * 0.45f : 0.12f + (float) Math.random() * 0.18f;
            YAW[i] = (float) (Math.random() * 6.28);
            SPIN[i] = (float) (Math.random() - 0.5) * 0.5f;
            AGE[i] = 0;
            LIFE[i] = stick ? 60 + (int) (Math.random() * 80) : 50 + (int) (Math.random() * 60);
            SPRITE[i] = stick ? logSprite : dustSprite;
            COLOR[i] = stick ? 0xFFFFFF : 0xE0C8A8;
        }
    }

    /** Сірі частинки (конденсат і дрібний пил), що летять від воронки по всій її висоті. */
    private static void grayParticles(ClientLevel level, Storms.Cell c, double cx, double cz, float time, float rbase) {
        Float gy = GROUND.get(c.id);
        if (gy == null || graySprite == null) return;
        for (int k = 0; k < 3; k++) {
            double a = Math.random() * 6.2831853;
            float h = (float) (Math.random() * Math.random() * 70.0);
            float r0 = rbase * (1.0f + 0.04f * h) + 0.5f;
            if (count >= MAX) remove(0);
            int i = count++;
            X[i] = PX[i] = SX[i] = (float) (cx + Math.cos(a) * r0);
            Y[i] = PY[i] = SY[i] = gy + h;
            Z[i] = PZ[i] = SZ[i] = (float) (cz + Math.sin(a) * r0);
            CELL[i] = c.id;
            ANG[i] = (float) a;
            RAD0[i] = r0;
            ORB[i] = r0 + 1.5f + (float) Math.random() * (3.0f + rbase * 1.2f);
            TYPE[i] = 2;
            RISE[i] = 0.08f + (float) Math.random() * 0.2f;
            SIZE[i] = 0.10f + (float) Math.random() * 0.16f;
            YAW[i] = (float) (Math.random() * 6.28);
            SPIN[i] = (float) (Math.random() - 0.5) * 0.4f;
            AGE[i] = 0;
            LIFE[i] = 35 + (int) (Math.random() * 45);
            SPRITE[i] = graySprite;
            int g = 0x70 + (int) (Math.random() * 0x40);
            COLOR[i] = (g << 16) | (g << 8) | g;
        }
    }

    /** Торнадо затягує гравця й мобів, що стоять під відкритим небом (у творчості й спостерігачі не чіпаються). */
    private static void pull(Minecraft mc, ClientLevel level, Storms.Cell c, double cx, double cz, float time,
                             float rbase, long now) {
        float rc = rbase * 1.2f + 8.0f;
        float efn = Math.max(0.0f, c.efNow(time));
        float reach = Math.max(55.0f + 12.0f * efn, (float) Whirl.wall(rc, 160.0) * 1.12f + 75.0f + 8.0f * Math.min(5.0f, efn));
        Player pl = mc.player;
        if (!pl.isCreative() && !pl.isSpectator() && level.canSeeSky(pl.blockPosition())) {
            double gy = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(pl.getX()), Mth.floor(pl.getZ()));
            Whirl.apply(pl, Math.max(0.4, Math.min(2.4, c.torMph(time) / 120.0)), c.efNow(time), cx, cz, rc, reach, gy, now, 1.0);
        }
        if (now % 2L != 0L) return;
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null) {
            if (ClientNet.serverHasMod) {
                ClientNet.queuePull(c.id, now, cx, cz, rc, reach, (float) Math.max(0.4, Math.min(2.4, c.torMph(time) / 120.0)), pl.getY());
            }
            return;
        }
        final double fcx = cx;
        final double fcz = cz;
        final float fr = rc;
        final float freach = reach;
        final float ftime = time;
        final double gyy = pl.getY();
        server.execute(() -> {
            ServerLevel sl = server.getLevel(level.dimension());
            if (sl == null) return;
            AABB box = new AABB(fcx - freach, gyy - 80.0, fcz - freach, fcx + freach, gyy + 140.0, fcz + freach);
            for (LivingEntity e : sl.getEntitiesOfClass(LivingEntity.class, box)) {
                if (e instanceof Player || !e.isAlive()) continue;
                if (!sl.canSeeSky(e.blockPosition())) continue;
                double gy = sl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(e.getX()), Mth.floor(e.getZ()));
                Whirl.apply(e, Math.max(0.4, Math.min(2.4, c.torMph(ftime) / 120.0)), c.efNow(ftime), fcx, fcz, fr, freach, gy, sl.getGameTime(), 1.6);
            }
        });
    }

    /**
     * Сила, що діє за тік на тіло на (x, z): всередину, по колу проти годинникової стрілки і вгору.
     * Починає ледь тягнути здалеку (reach), плавно посилюється ближче; біля воронки не втекти.
     */
    private static double[] force(Storms.Cell c, double cx, double cz, double x, double z, float time,
                                  float rc, float reach) {
        double dx = cx - x;
        double dz = cz - z;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d > reach || d < 0.01) return null;
        double k = 1.0 - d / reach;
        double s = k * k * Math.max(0.4, Math.min(2.4, c.torMph(time) / 120.0));
        double nx = dx / d;
        double nz = dz / d;
        double lift = 1.0 - d / (reach * 0.35);
        double up = lift > 0.0 ? 0.08 * s * lift : 0.0;
        double in = 0.12 * s;
        double tg = 0.06 * s;
        return new double[] {nx * in + nz * tg, nz * in - nx * tg, up};
    }

    /**
     * Блок відкритий вітру: поруч є повітря, з якого видно небо. Тому ґрунт під землею, стіни підземного
     * бункера та все під товстим дахом у безпеці; зривається лише зовнішня оболонка.
     */
    private static final java.util.Set<Long> DUG = new java.util.HashSet<>();

    /**
     * Природний ґрунт торнадо не копає вглиб: порода (камінь) не зривається зовсім, а верхній шар землі
     * лише дуже рідко (у кожній колонці щонайбільше один блок за все життя шляху). Слід робить scour.
     */
    private static boolean terrainSkip(BlockState st, int by, int top, int bx, int bz) {
        if (BlockWind.isRock(st)) return true;
        if (!BlockWind.isTopsoil(st)) return false;
        if (by < top) return true;
        if (Math.random() > 0.01) return true;
        long key = ((long) bx << 32) ^ (bz & 0xFFFFFFFFL);
        if (DUG.size() > 40000) DUG.clear();
        return !DUG.add(key);
    }

    private static boolean exposed(ClientLevel level, BlockPos pos) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int k = 0; k < 6; k++) {
            m.set(pos.getX() + DX[k], pos.getY() + DY[k], pos.getZ() + DZ[k]);
            BlockState n = level.getBlockState(m);
            if ((n.isAir() || !n.canOcclude()) && level.canSeeSky(m)) return true;
        }
        return false;
    }

    static boolean exposedPublic(ClientLevel level, BlockPos pos) {
        return exposed(level, pos);
    }

    /** Град розбиває скляну панель: по-справжньому на сервері, тож вона не повертається після перезаходу. */
    static void hailBreak(ClientLevel level, BlockPos pos, BlockState st) {
        record(pos, st.getBlock(), false);
        setReal(level, pos, Blocks.AIR.defaultBlockState(), st.getBlock());
        level.levelEvent(2001, pos, Block.getId(st));
    }

    private static int removedDone;

    /**
     * Змінює блок по-справжньому: в одиночній грі й на сервері (інакше лишаються блоки-привиди, у яких
     * застрягаєш), і одразу в клієнтському світі. Без викидання предметів і оновлення сусідів.
     */
    private static void setReal(ClientLevel level, BlockPos pos, BlockState state, Block expected) {
        MinecraftServer srv = Minecraft.getInstance().getSingleplayerServer();
        if (srv != null) {
            final BlockPos p = pos.immutable();
            final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim = level.dimension();
            srv.execute(() -> {
                ServerLevel sl = srv.getLevel(dim);
                if (sl == null || !sl.hasChunkAt(p)) return;
                if (sl.getBlockState(p).getBlock() != expected) return;
                sl.setBlock(p, state, 18);
                if (state.isAir()) ServerDamage.dropDependents(sl, p);
            });
        }
        else if (ClientNet.serverHasMod && state.isAir()) {
            ClientNet.queueBlock(pos, expected);
        }
        level.setBlock(pos, state, 18);
    }

    private static void record(BlockPos pos, Block orig, boolean dirt) {
        RECORDS.add(new Rec(pos.asLong(), orig, dirt));
        if (RECORDS.size() > RECORDS_MAX) {
            RECORDS.remove(0);
            if (cursor > 0) cursor--;
        }
    }

    /** Знову прибирає (або перетворює) те, що торнадо вже зірвало, якщо чанк завантажився заново. */
    private static void reapply(ClientLevel level) {
        int n = RECORDS.size();
        if (n == 0) return;
        for (int k = 0; k < 48; k++) {
            if (cursor >= n) cursor = 0;
            Rec r = RECORDS.get(cursor++);
            BlockPos pos = BlockPos.of(r.pos);
            if (!level.hasChunkAt(pos)) continue;
            BlockState st = level.getBlockState(pos);
            if (st.getBlock() != r.orig) continue;
            level.setBlock(pos, r.dirt ? Blocks.DIRT.defaultBlockState() : Blocks.AIR.defaultBlockState(), 18);
        }
    }

    // ------------------------------------------------------------------ уламки

    private static void spawn(Storms.Cell c, float x, float y, float z, float tcx, float tcz, float mph,
                              TextureAtlasSprite sprite, int tint) {
        if (count >= MAX) remove(0);
        int i = count++;
        X[i] = PX[i] = SX[i] = x;
        Y[i] = PY[i] = SY[i] = y;
        Z[i] = PZ[i] = SZ[i] = z;
        CELL[i] = c.id;
        TYPE[i] = 0;
        float dx = x - tcx;
        float dz = z - tcz;
        ANG[i] = (float) Math.atan2(dz, dx);
        RAD0[i] = Mth.sqrt(dx * dx + dz * dz);
        ORB[i] = 0.9f + (float) Math.random() * 1.1f;   // множник до живого радіуса воронки (росте разом із торнадо)
        RISE[i] = 0.25f + (float) Math.random() * 0.25f + mph * 0.0015f;
        SIZE[i] = 0.30f + (float) Math.random() * 0.20f;
        YAW[i] = (float) (Math.random() * 6.28);
        SPIN[i] = (float) (Math.random() - 0.5) * 0.7f;
        AGE[i] = 0;
        LIFE[i] = 70 + (int) (Math.random() * 90);
        SPRITE[i] = sprite;
        COLOR[i] = tint == -1 ? 0xFFFFFF : (tint & 0xFFFFFF);
    }

    private static void remove(int i) {
        int l = count - 1;
        if (i != l) {
            X[i] = X[l]; Y[i] = Y[l]; Z[i] = Z[l];
            PX[i] = PX[l]; PY[i] = PY[l]; PZ[i] = PZ[l];
            SX[i] = SX[l]; SY[i] = SY[l]; SZ[i] = SZ[l];
            ANG[i] = ANG[l]; RAD0[i] = RAD0[l]; ORB[i] = ORB[l]; RISE[i] = RISE[l];
            SIZE[i] = SIZE[l]; YAW[i] = YAW[l]; SPIN[i] = SPIN[l];
            AGE[i] = AGE[l]; LIFE[i] = LIFE[l]; CELL[i] = CELL[l]; TYPE[i] = TYPE[l]; COLOR[i] = COLOR[l]; SPRITE[i] = SPRITE[l];
        }
        count--;
    }

    private static void moveDebris(long now) {
        if (count == 0) return;
        float time = (float) now;
        double ox = Wind.x(0.0f);
        double oz = Wind.z(0.0f);
        for (int i = count - 1; i >= 0; i--) {
            Storms.Cell c = null;
            for (int k = 0; k < Storms.activeSize(); k++) {
                Storms.Cell q = Storms.active(k);
                if (q.id == CELL[i]) {
                    c = q;
                    break;
                }
            }
            AGE[i]++;
            if (c == null || AGE[i] >= LIFE[i]) {
                remove(i);
                continue;
            }
            PX[i] = X[i];
            PY[i] = Y[i];
            PZ[i] = Z[i];
            float tcx = (float) (c.torX(time) + ox);
            float tcz = (float) (c.torZ(time) + oz);
            float mph = c.torMph(time);
            float age = AGE[i];
            float blend = Storms.smooth01(age / 25.0f);
            float late = Storms.smooth01((age - LIFE[i] * 0.6f) / (LIFE[i] * 0.4f));
            float orbit;
            if (TYPE[i] == 0) {
                // уламки крутяться навколо справжньої воронки: радіус береться з її поточної ширини
                Float g0 = GROUND.get(c.id);
                float hh = Math.max(0.0f, Y[i] - (g0 != null ? g0 : SY[i]));
                float rcw = Math.max(c.torBaseRadius(time), 0.8f) * 1.2f + 8.0f;
                float mult = 0.95f + 0.6f * (ORB[i] - 0.9f);   // 0.95..1.62 від видимої стінки
                orbit = (float) (Whirl.wall(rcw, hh) * 1.08 + 2.0) * mult + age * 0.05f + late * 25.0f;
            } else {
                orbit = ORB[i] + age * 0.05f + late * 25.0f;
            }
            float rad = Mth.lerp(blend, RAD0[i], orbit);
            ANG[i] += (0.07f + mph * 0.0011f) / (1.0f + rad * 0.04f);
            X[i] = tcx + (float) Math.cos(ANG[i]) * rad;
            Z[i] = tcz + (float) Math.sin(ANG[i]) * rad;
            Y[i] = SY[i] + age * RISE[i] * (1.0f - 0.4f * late);
            YAW[i] += SPIN[i];
        }
    }

    static void render(Vec3 cam, float partial, Matrix4f mv, Matrix4f proj) {
        if (count == 0) return;
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        int n = 0;
        for (int i = 0; i < count; i++) {
            if (SPRITE[i] == null) continue;
            float x = Mth.lerp(partial, PX[i], X[i]) - (float) cam.x;
            float y = Mth.lerp(partial, PY[i], Y[i]) - (float) cam.y;
            float z = Mth.lerp(partial, PZ[i], Z[i]) - (float) cam.z;
            float fade = Mth.clamp((LIFE[i] - AGE[i]) / 20.0f, 0.0f, 1.0f);
            float s = SIZE[i] * (0.3f + 0.7f * fade);
            if (TYPE[i] == 1) {
                box(bb, x, y, z, 0.05f * fade, 0.05f * fade, SIZE[i] * (0.3f + 0.7f * fade), YAW[i] + SPIN[i] * partial,
                        YAW[i] * 0.9f, COLOR[i], SPRITE[i]);
            } else {
                SquallDamage.cube(bb, x, y, z, s, YAW[i] + SPIN[i] * partial, YAW[i] * 0.7f, COLOR[i], SPRITE[i]);
            }
            n++;
        }
        if (n == 0) return;
        MeshData mesh = bb.build();
        if (mesh == null) return;
        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        RenderSystem.depthMask(true);
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_BLOCKS);
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, proj, RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
    }

    private static final float[] BX = new float[8];
    private static final float[] BY = new float[8];
    private static final float[] BZ = new float[8];
    private static final int[][] BF = {{0, 1, 3, 2}, {4, 6, 7, 5}, {0, 4, 5, 1}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 5, 7, 3}};

    /** Довгий вузький брусок (патичок) із півосями hx, hy, hz, повернутий на yaw навколо Y і pitch навколо X. */
    private static void box(BufferBuilder bb, float x, float y, float z, float hx, float hy, float hz, float yaw,
                            float pitch, int rgb, TextureAtlasSprite spr) {
        float cy = (float) Math.cos(yaw);
        float sy = (float) Math.sin(yaw);
        float cp = (float) Math.cos(pitch);
        float sp = (float) Math.sin(pitch);
        for (int i = 0; i < 8; i++) {
            float lx = (i & 1) == 0 ? -hx : hx;
            float ly = (i & 2) == 0 ? -hy : hy;
            float lz = (i & 4) == 0 ? -hz : hz;
            float y1 = ly * cp - lz * sp;
            float z1 = ly * sp + lz * cp;
            BX[i] = x + lx * cy + z1 * sy;
            BY[i] = y + y1;
            BZ[i] = z + (-lx * sy + z1 * cy);
        }
        int c = 0xFF000000 | rgb;
        for (int f = 0; f < 6; f++) {
            for (int k = 0; k < 4; k++) {
                int v = BF[f][k];
                float u = (k == 1 || k == 2) ? spr.getU1() : spr.getU0();
                float w = k >= 2 ? spr.getV1() : spr.getV0();
                bb.addVertex(BX[v], BY[v], BZ[v]).setUv(u, w).setColor(c);
            }
        }
    }
}
