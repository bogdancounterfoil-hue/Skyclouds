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
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Matrix4f;

/**
 * Град перед формуванням торнадо: білі крижинки падають швидко й під нахилом вітру, зрідка розбивають
 * скляну панель (по-справжньому, тож після перезаходу вона не повертається).
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
final class Hail {
    private static final int RANGE = 22;        // радіус граду навколо гравця
    private static final int MAXN = 420;
    private static final float FALL = 60.0f;
    private static final float SPEED = 2.2f;
    private static VertexBuffer buffer;
    private static float level;                 // сила граду в точці гравця, 0..1

    private Hail() {}

    static void clear() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        level = 0.0f;
    }

    private static float rnd(int i, int salt) {
        int h = i * 374761393 + salt * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    private static final float FALL_T = FALL / SPEED;   // тіків падіння
    private static final float LIE_T = 55.0f;            // тіків лежить на землі
    private static final float CYCLE = FALL_T + LIE_T;
    private static final float[] SHADE = {1.0f, 0.55f, 0.82f, 0.68f};   // верх, низ, бічні грані

    private static void cube(BufferBuilder bb, float x, float y, float z, float h, int r, int g, int b, int a) {
        int top = col(r, g, b, a, 1.0f);
        int bot = col(r, g, b, a, 0.5f);
        int s1 = col(r, g, b, a, 0.82f);
        int s2 = col(r, g, b, a, 0.66f);
        float x0 = x - h, x1 = x + h, y0 = y - h, y1 = y + h, z0 = z - h, z1 = z + h;
        quad(bb, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, top);
        quad(bb, x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0, bot);
        quad(bb, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, s1);
        quad(bb, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, s1);
        quad(bb, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, s2);
        quad(bb, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, s2);
    }

    private static int col(int r, int g, int b, int a, float m) {
        return (a << 24) | ((int) (r * m) << 16) | ((int) (g * m) << 8) | (int) (b * m);
    }

    private static void quad(BufferBuilder bb, float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz, int c) {
        bb.addVertex(ax, ay, az).setColor(c);
        bb.addVertex(bx, by, bz).setColor(c);
        bb.addVertex(cx, cy, cz).setColor(c);
        bb.addVertex(dx, dy, dz).setColor(c);
    }

    /** Град: дрібні сині кубики падають, трохи лежать на землі й зникають. */
    static void render(ClientLevel lv, Vec3 cam, double windX, double windZ, float time,
                       Matrix4f mv, Matrix4f proj) {
        float inten = Storms.hailAt((float) (cam.x - windX), (float) (cam.z - windZ), time);
        inten = Math.min(1.0f, inten * (1.0f + 0.6f * Seasons.winter()));   // узимку град сильніший
        level = inten;
        if (inten <= 0.02f || StormFog.inside() > 0.5f) return;
        BlockPos cp = BlockPos.containing(cam.x, cam.y, cam.z);
        if (!lv.canSeeSky(cp)) return;
        int n = (int) (MAXN * inten);
        double wx = Wind.localX();
        double wz = Wind.localZ();
        double wsp = Math.sqrt(wx * wx + wz * wz);
        float tilt = (float) Math.min(1.2, wsp * 5.0 + 0.08);
        float dirX = wsp > 1.0e-6 ? (float) (wx / wsp) : 0.0f;
        float dirZ = wsp > 1.0e-6 ? (float) (wz / wsp) : 0.0f;

        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int quads = 0;
        float camX = (float) cam.x;
        float camZ = (float) cam.z;
        float span = 2.0f * RANGE;
        for (int i = 0; i < n; i++) {
            float tt = rnd(i, 3) * CYCLE + time;
            int cyc = (int) Math.floor(tt / CYCLE);
            float ph = tt - cyc * CYCLE;
            int salt = 1 + (cyc & 1023) * 7;
            float hx = rnd(i, salt) * span;
            float hz = rnd(i, salt + 1) * span;
            // світові точки, що обгортаються навколо гравця: не їздять разом із ним
            float lx = ((hx - camX) % span + span) % span - RANGE;
            float lz = ((hz - camZ) % span + span) % span - RANGE;
            float h;
            int alpha = 255;
            if (ph < FALL_T) {
                h = FALL * (1.0f - ph / FALL_T);
            } else {
                h = 0.0f;
                float lie = ph - FALL_T;
                alpha = (int) (255.0f * (1.0f - Storms.smooth01((lie - (LIE_T - 18.0f)) / 18.0f)));
                if (alpha <= 4) continue;
            }
            float dx = lx - dirX * tilt * h;
            float dz = lz - dirZ * tilt * h;
            if (dx * dx + dz * dz < 2.0f) continue;
            int gx = Mth.floor(camX + dx);
            int gz = Mth.floor(camZ + dz);
            if (!lv.hasChunkAt(new BlockPos(gx, 64, gz))) continue;
            float ground = lv.getHeight(Heightmap.Types.MOTION_BLOCKING, gx, gz);
            float half = 0.055f + 0.03f * rnd(i, 4);
            float y = ground + h + half - (float) cam.y;
            int g = 175 + (int) (rnd(i, 6) * 40.0f);
            cube(bb, dx, y, dz, half, g - 45, g - 5, 255, alpha);
            quads += 6;
        }
        if (quads == 0) return;
        MeshData mesh = bb.build();
        if (mesh == null) return;
        if (buffer == null) buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        RenderSystem.depthMask(true);
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, proj, RenderSystem.getShader());
        VertexBuffer.unbind();
    }

    /** Кам'яні удари градин: біля гравця, під дахом глухіші. */
    private static void hailSound(ClientLevel lv, double px, double py, double pz) {
        if (level <= 0.05f || !CloudConfig.ENABLED.get()) return;
        if (!lv.canSeeSky(BlockPos.containing(px, py, pz))) {
            // під дахом: рідкі глухі удари по даху
            if (Math.random() < 0.35 * level) {
                lv.playLocalSound(px, py + 2.0, pz, ModBlocks.HAIL_SOUND.get(), SoundSource.WEATHER,
                        0.25f + 0.35f * level, 0.65f + 0.15f * (float) Math.random(), false);
            }
            return;
        }
        // у середньому до ~3 ударів за тік при сильному граді, у випадкових точках навколо
        float expect = 0.2f + 2.8f * level;
        int n = (int) expect;
        if (Math.random() < expect - n) n++;
        for (int i = 0; i < n; i++) {
            double ang = Math.random() * Math.PI * 2.0;
            double r = 1.5 + Math.random() * 11.0;
            lv.playLocalSound(px + Math.cos(ang) * r, py, pz + Math.sin(ang) * r, ModBlocks.HAIL_SOUND.get(),
                    SoundSource.WEATHER, 0.35f + 0.55f * level * (float) Math.random(),
                    0.85f + 0.4f * (float) Math.random(), false);
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel lv = mc.level;
        if (lv == null || mc.player == null || mc.isPaused()) return;
        hailSound(lv, mc.player.getX(), mc.player.getY(), mc.player.getZ());
        if (level <= 0.15f) return;
        if (!CloudConfig.ENABLED.get() || !CloudConfig.TORNADO_DAMAGE.get()) return;
        double px = mc.player.getX();
        double pz = mc.player.getZ();
        // кілька випадкових точок навколо: рідкісна панель скла під відкритим небом розбивається
        int tries = 2 + (int) (4.0f * level);
        for (int k = 0; k < tries; k++) {
            int bx = Mth.floor(px + (Math.random() * 2.0 - 1.0) * 40.0);
            int bz = Mth.floor(pz + (Math.random() * 2.0 - 1.0) * 40.0);
            if (!lv.hasChunkAt(new BlockPos(bx, 64, bz))) continue;
            int top = lv.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) - 1;
            for (int d = 0; d < 7; d++) {
                BlockPos pos = new BlockPos(bx, top - d, bz);
                BlockState st = lv.getBlockState(pos);
                if (st.isAir()) continue;
                boolean pane = st.getBlock() instanceof IronBarsBlock && !st.is(Blocks.IRON_BARS);
                if (pane) {
                    if (Math.random() < 0.05 * level && TornadoEffects.exposedPublic(lv, pos)) {
                        TornadoEffects.hailBreak(lv, pos, st);
                    }
                }
                break;
            }
        }
    }
}
