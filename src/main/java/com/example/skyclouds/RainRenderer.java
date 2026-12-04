package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Локальний дощ: падає тільки там, де над головою шторм, і рухається разом із хмарами.
 * Краплі стоять на сітці в світі, тому не "їздять" за гравцем. Вітер нахиляє краплі.
 */
final class RainRenderer {
    private static final int RADIUS = 26;      // радіус дощу навколо гравця, блоків
    private static final int COL = 2;          // крок колонок крапель у звичайний дощ
    private static final float FALL_H = 40.0f; // висота зони падіння над землею
    private static final float SPEED = 1.1f;   // швидкість падіння, блоків за тік
    private static final float LEN = 1.7f;     // довжина смужки
    private static final int NODE = 4;         // крок сітки інтенсивності
    private static final int G = (2 * RADIUS) / NODE + 5;

    private static final float[] GRID = new float[G * G];
    private static VertexBuffer buffer;
    private static long lastSound = -1L;

    private RainRenderer() {}

    static void render(ClientLevel level, Vec3 cam, double windX, double windZ, float time, double coverage,
                       int cloudBase, Matrix4f mv, Matrix4f proj, long gameTime) {
        float base = 1.0f - (float) coverage;
        // злива шквалу: густіше, довші й товщі краплі, сильніший нахил
        float heavy = Storms.squallRain((float) (cam.x - windX), (float) (cam.z - windZ), time);
        heavy = Math.max(heavy, Storms.tornadoRain((float) (cam.x - windX), (float) (cam.z - windZ), time));
        int step = heavy > 0.25f ? 1 : COL;
        float len = LEN + 2.6f * heavy;

        int gx0 = Mth.floor((cam.x - RADIUS - NODE) / NODE) * NODE;
        int gz0 = Mth.floor((cam.z - RADIUS - NODE) / NODE) * NODE;
        boolean any = false;
        for (int i = 0; i < G; i++) {
            float wx = gx0 + i * NODE;
            for (int j = 0; j < G; j++) {
                float wz = gz0 + j * NODE;
                float v = rainAt(wx, wz, windX, windZ, time, base);
                GRID[i * G + j] = v;
                if (v > 0.01f) any = true;
            }
        }

        playSound(level, cam, windX, windZ, time, base, gameTime, heavy);
        if (!any) return;

        // вітер нахиляє краплі: верх смужки зсунутий проти вітру
        float slantX = Mth.clamp((float) (-Wind.localX() * (14.0 + 20.0 * heavy + 18.0 * Wind.boost())), -7.0f, 7.0f);
        float slantZ = Mth.clamp((float) (-Wind.localZ() * (14.0 + 20.0 * heavy + 18.0 * Wind.boost())), -7.0f, 7.0f);

        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        int cx0 = Mth.floor((cam.x - RADIUS) / step) * step;
        int cz0 = Mth.floor((cam.z - RADIUS) / step) * step;
        int steps = (2 * RADIUS) / step + 2;
        float camX = (float) cam.x;
        float camZ = (float) cam.z;

        for (int a = 0; a < steps; a++) {
            int bx = cx0 + a * step;
            for (int c = 0; c < steps; c++) {
                int bz = cz0 + c * step;
                float px = bx + rnd(bx, bz, 1) * step;
                float pz = bz + rnd(bx, bz, 2) * step;
                float dx = px - camX;
                float dz = pz - camZ;
                float dist2 = dx * dx + dz * dz;
                if (dist2 > (float) (RADIUS * RADIUS) || dist2 < 1.0f) continue;

                float inten = sample(px, pz, gx0, gz0);
                if (inten <= 0.01f) continue;
                if (rnd(bx, bz, 3) > Math.min(1.0f, inten * (0.7f + 1.6f * heavy))) continue;

                int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, Mth.floor(px), Mth.floor(pz));
                float yBottom = (float) ground;
                if (yBottom + 2.0f > cloudBase) continue;

                float phase = rnd(bx, bz, 4);
                float f = (phase * FALL_H + time * SPEED) % FALL_H;
                float y0 = yBottom + FALL_H - f - len;
                if (y0 < yBottom) y0 = yBottom;
                float y1 = y0 + len;

                float dist = Mth.sqrt(dist2);
                float hw = (0.02f + 0.0028f * dist) * (1.0f + 0.6f * heavy);
                float perpX = -dz / dist * hw;
                float perpZ = dx / dist * hw;

                int alpha = (int) ((170.0f + 70.0f * heavy) * (0.5f + 0.5f * inten));
                int cBottom = (alpha << 24) | (200 << 16) | (215 << 8) | 235;
                int cTop = (200 << 16) | (215 << 8) | 235;  // прозорий верх смужки

                float ry0 = y0 - (float) cam.y;
                float ry1 = y1 - (float) cam.y;
                bb.addVertex(dx - perpX, ry0, dz - perpZ).setColor(cBottom);
                bb.addVertex(dx + perpX, ry0, dz + perpZ).setColor(cBottom);
                bb.addVertex(dx + perpX + slantX, ry1, dz + perpZ + slantZ).setColor(cTop);
                bb.addVertex(dx - perpX + slantX, ry1, dz - perpZ + slantZ).setColor(cTop);
            }
        }

        MeshData mesh = bb.build();
        if (mesh == null) return;

        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        RenderSystem.depthMask(false);
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, proj, RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.depthMask(true);
    }

    static void clear() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
    }

    /** Сила дощу 0..1 у світовій точці: потрібні і шторм, і справді густа хмара над нею. */
    static float rainAt(float wx, float wz, double windX, double windZ, float time, float base) {
        float xs = (float) (wx - windX);
        float zs = (float) (wz - windZ);
        float s = Storms.rainIntensity(xs, zs, time);
        if (s <= 0.02f) return 0.0f;
        float d = CloudRenderer.density(xs, zs, time, 4, s);
        float t = Mth.clamp((d - base) / 0.25f, 0.0f, 1.0f);
        float thick = Storms.smooth01((t - 0.2f) / 0.5f);
        return Mth.clamp((s - 0.08f) / 0.5f, 0.0f, 1.0f) * thick;
    }

    private static float sample(float px, float pz, int gx0, int gz0) {
        float fx = (px - gx0) / NODE;
        float fz = (pz - gz0) / NODE;
        int ix = Mth.clamp((int) fx, 0, G - 2);
        int iz = Mth.clamp((int) fz, 0, G - 2);
        float tx = Mth.clamp(fx - ix, 0.0f, 1.0f);
        float tz = Mth.clamp(fz - iz, 0.0f, 1.0f);
        float a = GRID[ix * G + iz];
        float b = GRID[(ix + 1) * G + iz];
        float c = GRID[ix * G + iz + 1];
        float d = GRID[(ix + 1) * G + iz + 1];
        return Mth.lerp(tz, Mth.lerp(tx, a, b), Mth.lerp(tx, c, d));
    }

    private static void playSound(ClientLevel level, Vec3 cam, double windX, double windZ, float time, float base,
                                  long gameTime, float heavy) {
        if (gameTime == lastSound || gameTime % 8L != 0L) return;
        lastSound = gameTime;
        float inten = rainAt((float) cam.x, (float) cam.z, windX, windZ, time, base);
        if (inten < 0.05f) return;
        BlockPos pos = BlockPos.containing(cam.x, cam.y, cam.z);
        if (level.canSeeSky(pos)) {
            level.playLocalSound(pos, SoundEvents.WEATHER_RAIN_ABOVE, SoundSource.WEATHER,
                    0.1f + 0.25f * inten + 0.55f * heavy, 1.0f, false);
        } else {
            level.playLocalSound(pos, SoundEvents.WEATHER_RAIN, SoundSource.WEATHER,
                    0.05f + 0.15f * inten + 0.35f * heavy, 1.0f, false);
        }
    }

    private static float rnd(int x, int z, int salt) {
        int h = x * 374761393 + z * 668265263 + salt * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }
}
