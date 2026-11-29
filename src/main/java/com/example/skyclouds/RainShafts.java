package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * Стовпи дощу: світло-сірі завіси від низу хмари до землі, видно здалеку. Є лише під великими
 * грозами й суперкоміркою. Вертикальні смуги мають різну прозорість, верх розчиняється в хмарі.
 * Низ іде нижче за рівень землі: за межею прорисовки світу землі немає, тож стовп вгрузає в обрій.
 * Поблизу завіса зникає, і далі працюють справжні краплі з RainRenderer.
 * Спалах блискавки підсвічує стовп.
 */
final class RainShafts {
    private static final int SEG = 22;       // сегментів по колу
    private static final int MAXCELLS = 8;
    private static VertexBuffer buffer;

    private RainShafts() {}

    static void clear() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
    }

    private static float h(int a, int b, int salt) {
        int x = a * 374761393 + b * 668265263 + salt * 1274126177;
        x = (x ^ (x >>> 13)) * 1274126177;
        x ^= x >>> 16;
        return (x & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    static void render(Vec3 cam, float partial, float time, int cloudBase, int groundY,
                       Matrix4f mv, Matrix4f proj) {
        double ox = Wind.x(partial);
        double oz = Wind.z(partial);

        List<Storms.Cell> list = new ArrayList<>();
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (c.shafts && c.amp(time) > 0.25f) list.add(c);
        }
        if (list.isEmpty()) return;
        list.sort((a, b) -> Double.compare(d2(a, cam, ox, oz, time), d2(b, cam, ox, oz, time)));
        if (list.size() > MAXCELLS) list = list.subList(0, MAXCELLS);

        float far = Projection.far(proj);
        double vx = Wind.velX();
        double vz = Wind.velZ();
        double len = Math.sqrt(vx * vx + vz * vz);
        float wdx = len > 1.0e-6 ? (float) (vx / len) : 1.0f;
        float wdz = len > 1.0e-6 ? (float) (vz / len) : 0.0f;

        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int quads = 0;

        for (Storms.Cell c : list) {
            float amp = c.amp(time);
            float coreR = c.coreRadius(time);
            if (coreR < 12.0f) continue;
            double dxc = c.cx + ox - cam.x;
            double dzc = c.cz + oz - cam.z;
            float centerDist = (float) Math.sqrt(dxc * dxc + dzc * dzc);
            double dx = c.coreX(time) + ox - cam.x;
            double dz = c.coreZ(time) + oz - cam.z;
            float dist = (float) Math.sqrt(dx * dx + dz * dz);
            if (dist - coreR > 7000.0f) continue;
            // однаковий множник стиснення з самою хмарою, щоб глибина збігалася
            float k = Projection.cellScale(far, centerDist, c);

            float yTop = cloudBase - (c.sup ? 8.0f : 4.0f);
            // за межею прорисовки землі немає: опускаємо низ так, щоб стовп сягав обрію
            float yBot = Math.min(groundY, (float) cam.y - 0.25f * Math.max(0.0f, dist - 150.0f));
            float hgt = yTop - yBot;
            if (hgt < 10.0f) continue;
            float lean = 0.10f * Math.min(hgt, 120.0f);

            float strength = Mth.clamp((amp - 0.2f) / 0.4f, 0.0f, 1.0f);
            float baseA = 0.78f * strength;
            float flash = c.flash;
            float lit = 0.80f + 0.20f * flash;
            int rr = Mth.clamp((int) (200.0f * (lit + 0.50f * flash)), 0, 255);
            int gg = Mth.clamp((int) (205.0f * (lit + 0.50f * flash)), 0, 255);
            int bl = Mth.clamp((int) (216.0f * (lit + 0.40f * flash)), 0, 255);

            float rx = (float) dx;
            float rz = (float) dz;
            float ry = -(float) cam.y;
            float yMid = yTop - Math.min(26.0f, hgt * 0.3f);
            float tMid = (yTop - yMid) / hgt;

            for (int j = 0; j < SEG; j++) {
                float a0 = j * (Mth.TWO_PI / SEG);
                float a1 = (j + 1) * (Mth.TWO_PI / SEG);
                float n0 = 0.78f + 0.44f * CloudRenderer.noise3((float) Math.cos(a0) * 1.4f + c.id * 0.37f,
                        (float) Math.sin(a0) * 1.4f, time * 0.0006f, 77);
                float n1 = 0.78f + 0.44f * CloudRenderer.noise3((float) Math.cos(a1) * 1.4f + c.id * 0.37f,
                        (float) Math.sin(a1) * 1.4f, time * 0.0006f, 77);
                float rt0 = coreR * 0.80f * n0;
                float rt1 = coreR * 0.80f * n1;
                float rb0 = coreR * 1.15f * n0;
                float rb1 = coreR * 1.15f * n1;
                float ca0 = (float) Math.cos(a0);
                float sa0 = (float) Math.sin(a0);
                float ca1 = (float) Math.cos(a1);
                float sa1 = (float) Math.sin(a1);

                for (int sub = 0; sub < 2; sub++) {
                    float f0 = sub * 0.5f;
                    float f1 = f0 + 0.5f;
                    float streak = 0.62f + 0.38f * h(c.id, j * 2 + sub, 5);
                    float a = baseA * streak;

                    float tx0 = Mth.lerp(f0, ca0 * rt0, ca1 * rt1);
                    float tz0 = Mth.lerp(f0, sa0 * rt0, sa1 * rt1);
                    float tx1 = Mth.lerp(f1, ca0 * rt0, ca1 * rt1);
                    float tz1 = Mth.lerp(f1, sa0 * rt0, sa1 * rt1);
                    float bx0 = Mth.lerp(f0, ca0 * rb0, ca1 * rb1) + wdx * lean;
                    float bz0 = Mth.lerp(f0, sa0 * rb0, sa1 * rb1) + wdz * lean;
                    float bx1 = Mth.lerp(f1, ca0 * rb0, ca1 * rb1) + wdx * lean;
                    float bz1 = Mth.lerp(f1, sa0 * rb0, sa1 * rb1) + wdz * lean;
                    float mx0 = Mth.lerp(tMid, tx0, bx0);
                    float mz0 = Mth.lerp(tMid, tz0, bz0);
                    float mx1 = Mth.lerp(tMid, tx1, bx1);
                    float mz1 = Mth.lerp(tMid, tz1, bz1);

                    float fadeM0 = near((float) dx + mx0, (float) dz + mz0);
                    float fadeM1 = near((float) dx + mx1, (float) dz + mz1);
                    float fadeB0 = near((float) dx + bx0, (float) dz + bz0);
                    float fadeB1 = near((float) dx + bx1, (float) dz + bz1);

                    int cTop = col(rr, gg, bl, 0.0f);
                    int cMid0 = col(rr, gg, bl, a * fadeM0);
                    int cMid1 = col(rr, gg, bl, a * fadeM1);
                    int cBot0 = col(rr, gg, bl, a * 0.85f * fadeB0);
                    int cBot1 = col(rr, gg, bl, a * 0.85f * fadeB1);

                    // верхній ярус: від прозорого до щільного
                    bb.addVertex((rx + tx0) * k, (yTop + ry) * k, (rz + tz0) * k).setColor(cTop);
                    bb.addVertex((rx + tx1) * k, (yTop + ry) * k, (rz + tz1) * k).setColor(cTop);
                    bb.addVertex((rx + mx1) * k, (yMid + ry) * k, (rz + mz1) * k).setColor(cMid1);
                    bb.addVertex((rx + mx0) * k, (yMid + ry) * k, (rz + mz0) * k).setColor(cMid0);
                    // нижній ярус
                    bb.addVertex((rx + mx0) * k, (yMid + ry) * k, (rz + mz0) * k).setColor(cMid0);
                    bb.addVertex((rx + mx1) * k, (yMid + ry) * k, (rz + mz1) * k).setColor(cMid1);
                    bb.addVertex((rx + bx1) * k, (yBot + ry) * k, (rz + bz1) * k).setColor(cBot1);
                    bb.addVertex((rx + bx0) * k, (yBot + ry) * k, (rz + bz0) * k).setColor(cBot0);
                    quads += 2;
                }
            }
        }
        if (quads == 0) return;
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

    /** Поблизу камери завіса зникає: там справжні краплі. dx, dz: відстань від камери до точки. */
    private static float near(float dx, float dz) {
        float d = Mth.sqrt(dx * dx + dz * dz);
        return Storms.smooth01((d - 30.0f) / 90.0f);
    }

    private static int col(int r, int g, int b, float alpha) {
        int a = Mth.clamp((int) (alpha * 255.0f), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static double d2(Storms.Cell c, Vec3 cam, double ox, double oz, float time) {
        double dx = c.coreX(time) + ox - cam.x;
        double dz = c.coreZ(time) + oz - cam.z;
        return dx * dx + dz * dz;
    }
}
