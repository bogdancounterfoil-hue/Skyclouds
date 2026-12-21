package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Стіна піщаної бурі: клубчаста стіна пилу, що кипить і перекочується (форма змінюється щокадру, а не статичний стовп).
 * Верх нависає вперед, низ розлітається хмарою по землі, ззаду друга, світліша стіна дає глибину.
 */
final class SandStormRenderer {
    private static final int NU = 60;     // колонок уздовж стіни
    private static final int NY = 16;     // рядів по висоті
    private static VertexBuffer buffer;

    private SandStormRenderer() {}

    static void clear() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
    }

    private static int argb(float r, float g, float b, float a) {
        int ia = Mth.clamp((int) (a * 255.0f), 0, 255);
        int ir = Mth.clamp((int) (r * 255.0f), 0, 255);
        int ig = Mth.clamp((int) (g * 255.0f), 0, 255);
        int ib = Mth.clamp((int) (b * 255.0f), 0, 255);
        return (ia << 24) | (ir << 16) | (ig << 8) | ib;
    }

    static void render(ClientLevel level, Vec3 cam, float partial, float time, Matrix4f mv, Matrix4f proj) {
        if (SandStorm.EVENTS.isEmpty()) {
            clear();
            return;
        }
        float far = Projection.far(proj);
        float br = Mth.clamp(Mth.cos(level.getTimeOfDay(partial) * Mth.TWO_PI) * 2.0f + 0.5f, 0.22f, 1.0f);
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int quads = 0;
        for (SandStorm.Ev e : SandStorm.EVENTS) {
            quads += wall(bb, level, cam, e, time, far, br, 0.0f, 1.0f, 1.0f, 11);
            quads += wall(bb, level, cam, e, time, far, br, -170.0f, 1.12f, 0.72f, 37);
        }
        if (quads == 0) return;
        MeshData mesh = bb.build();
        if (mesh == null) return;
        if (buffer == null) buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.depthMask(false);
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, proj, RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.depthMask(true);
    }

    /** Одна шарувата стіна. back зсуває її назад від фронту, hMul множить висоту, aMul прозорість. */
    private static int wall(BufferBuilder bb, ClientLevel level, Vec3 cam, SandStorm.Ev e, float time, float far, float br,
                            float back, float hMul, float aMul, int seed) {
        float front = e.front(time) + back;
        // відстань до найближчої точки стіни: далекі не малюємо
        float rx = (float) (cam.x - e.cx);
        float rz = (float) (cam.z - e.cz);
        float along = rx * e.dx + rz * e.dz;
        if (along > front + SandStorm.DEPTH) return 0;          // ми вже за стіною
        if (front - along > 4800.0f) return 0;                  // занадто далеко
        float px = -e.dz;     // напрямок уздовж стіни
        float pz = e.dx;
        int gy = level.getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(cam.x), (int) Math.floor(cam.z));
        float yb = gy - 40.0f;
        float[][] vx = new float[NU + 1][NY + 1];
        float[][] vy = new float[NU + 1][NY + 1];
        float[][] vz = new float[NU + 1][NY + 1];
        int[][] cl = new int[NU + 1][NY + 1];
        float tt = time * 0.011f;
        for (int i = 0; i <= NU; i++) {
            float u = -SandStorm.HALF + 2.0f * SandStorm.HALF * i / NU;
            float round = (float) Math.sqrt(Math.max(0.0f, 1.0f - (u / SandStorm.HALF) * (u / SandStorm.HALF)));
            float hv = 0.70f + 0.30f * CloudRenderer.noise3(u * 0.004f, seed * 3.1f, time * 0.0004f, 200 + seed);
            float height = SandStorm.HEIGHT * hMul * hv * (0.25f + 0.75f * round);
            for (int j = 0; j <= NY; j++) {
                float t = (float) j / NY;
                // клуби, що піднімаються: шум зсувається вгору з часом
                float n1 = CloudRenderer.billow(CloudRenderer.noise3(u * 0.011f, t * 2.4f - tt, seed * 1.7f, 201 + seed));
                float n2 = CloudRenderer.billow(CloudRenderer.noise3(u * 0.027f + 9.0f, t * 5.5f - tt * 1.8f, seed * 2.3f, 202 + seed));
                float off = 90.0f * (n1 - 0.6f) + 28.0f * (n2 - 0.6f);
                off += 0.34f * height * (float) Math.pow(t, 2.2);                    // верх нависає вперед
                off += 300.0f * (float) Math.pow(1.0f - t, 3.0) * (0.6f + 0.4f * n1);   // низ розтікається хмарою вперед
                off += 35.0f * (float) Math.sin(time * 0.008f + u * 0.017f + t * 4.0f);
                float al = front + off;
                float wx = e.cx + e.dx * al + px * u;
                float wz = e.cz + e.dz * al + pz * u;
                float wy = yb + t * (height + 40.0f);
                float rxx = wx - (float) cam.x;
                float ryy = wy - (float) cam.y;
                float rzz = wz - (float) cam.z;
                float d = Mth.sqrt(rxx * rxx + ryy * ryy + rzz * rzz);
                float k = Projection.remapScale(far, d);
                vx[i][j] = rxx * k;
                vy[i][j] = ryy * k;
                vz[i][j] = rzz * k;
                // колір: низ світліше-оранжевий, верх темніше-коричневий; прожилки з шуму; верх прозоріший
                float tone = (0.62f + 0.38f * n1) * (0.80f + 0.20f * n2);
                float r = (0.86f - 0.30f * t) * tone * br;
                float g = (0.62f - 0.27f * t) * tone * br;
                float b = (0.34f - 0.17f * t) * tone * br;
                float alpha = (j == 0 ? 0.0f : 0.94f) * (1.0f - 0.45f * t * t) * aMul
                        * Storms.smooth01(round / 0.15f);
                cl[i][j] = argb(r, g, b, alpha);
            }
        }
        int q = 0;
        for (int i = 0; i < NU; i++) {
            for (int j = 0; j < NY; j++) {
                bb.addVertex(vx[i][j], vy[i][j], vz[i][j]).setColor(cl[i][j]);
                bb.addVertex(vx[i + 1][j], vy[i + 1][j], vz[i + 1][j]).setColor(cl[i + 1][j]);
                bb.addVertex(vx[i + 1][j + 1], vy[i + 1][j + 1], vz[i + 1][j + 1]).setColor(cl[i + 1][j + 1]);
                bb.addVertex(vx[i][j + 1], vy[i][j + 1], vz[i][j + 1]).setColor(cl[i][j + 1]);
                q++;
            }
        }
        return q;
    }
}
