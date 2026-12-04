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

    static void render(ClientLevel lv, Vec3 cam, double windX, double windZ, float time,
                       Matrix4f mv, Matrix4f proj) {
        float inten = Storms.hailAt((float) (cam.x - windX), (float) (cam.z - windZ), time);
        level = inten;
        if (inten <= 0.02f) return;
        BlockPos cp = BlockPos.containing(cam.x, cam.y, cam.z);
        if (!lv.canSeeSky(cp)) return;
        float ground = lv.getHeight(Heightmap.Types.MOTION_BLOCKING, cp.getX(), cp.getZ());
        int n = (int) (MAXN * inten);
        double wx = Wind.localX();
        double wz = Wind.localZ();
        double wsp = Math.sqrt(wx * wx + wz * wz);
        float tilt = (float) Math.min(1.6, wsp * 7.0 + 0.12);
        float dirX = wsp > 1.0e-6 ? (float) (wx / wsp) : 0.0f;
        float dirZ = wsp > 1.0e-6 ? (float) (wz / wsp) : 0.0f;

        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int quads = 0;
        float camX = (float) cam.x;
        float camZ = (float) cam.z;
        float span = 2.0f * RANGE;
        for (int i = 0; i < n; i++) {
            float hx = rnd(i, 1) * span;
            float hz = rnd(i, 2) * span;
            // світові крапки, що обгортаються навколо гравця: не їздять разом із ним
            float lx = ((hx - camX) % span + span) % span - RANGE;
            float lz = ((hz - camZ) % span + span) % span - RANGE;
            float f = (rnd(i, 3) * FALL + time * SPEED) % FALL;
            float h = FALL - f;                       // висота над землею
            float dx = lx - dirX * tilt * h;
            float dz = lz - dirZ * tilt * h;
            float dist = Mth.sqrt(dx * dx + dz * dz);
            if (dist < 1.5f) continue;
            float sz = 0.10f + 0.07f * rnd(i, 4);
            float inv = sz / dist;
            float px = -dz * inv;
            float pz = dx * inv;
            float y = ground + h - (float) cam.y;
            float len = 0.45f + 0.2f * rnd(i, 5);
            int g = 225 + (int) (rnd(i, 6) * 30.0f);
            int top = ((int) (150.0f * inten) << 24) | (g << 16) | (g << 8) | 255;
            int bot = ((int) (235.0f * inten) << 24) | (g << 16) | (g << 8) | 255;
            float sx = -dirX * tilt * len;
            float sz2 = -dirZ * tilt * len;
            bb.addVertex(dx - px, y, dz - pz).setColor(bot);
            bb.addVertex(dx + px, y, dz + pz).setColor(bot);
            bb.addVertex(dx + px + sx, y + len, dz + pz + sz2).setColor(top);
            bb.addVertex(dx - px + sx, y + len, dz - pz + sz2).setColor(top);
            quads++;
        }
        if (quads == 0) return;
        MeshData mesh = bb.build();
        if (mesh == null) return;
        if (buffer == null) buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        RenderSystem.depthMask(false);
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, proj, RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.depthMask(true);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel lv = mc.level;
        if (lv == null || mc.player == null || mc.isPaused() || level <= 0.15f) return;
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
