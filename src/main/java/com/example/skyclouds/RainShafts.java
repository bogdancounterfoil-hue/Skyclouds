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
 * Стовпи дощу: прямі світло-сірі циліндри від низу хмари до землі, видно здалеку.
 * Є лише під суперкоміркою (один великий) і під шквальною лінією (низка стовпів уздовж неї).
 * Верх розчиняється в хмарі. Низ іде нижче за рівень землі: за межею прорисовки світу землі немає,
 * тож стовп сягає обрію. Поблизу завіса зникає, і далі працюють справжні краплі з RainRenderer.
 * Спалах блискавки підсвічує стовп.
 */
final class RainShafts {
    private static final int SEG = 22;       // сегментів по колу
    private static final int MAXSHAFTS = 12;
    private static VertexBuffer buffer;

    private static final class Desc {
        Storms.Cell cell;
        float xs;
        float zs;
        float r;
        float strength;
        int seed;
        boolean squall;
        double dx;
        double dz;
        double dist;
    }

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

        List<Desc> list = new ArrayList<>();
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            float amp = c.amp(time);
            if (amp <= 0.25f) continue;
            float strength = Mth.clamp((amp - 0.2f) / 0.4f, 0.0f, 1.0f);
            if (c.shafts) {
                Desc d = new Desc();
                d.cell = c;
                d.xs = c.coreX(time);
                d.zs = c.coreZ(time);
                d.r = c.coreRadius(time);
                d.strength = strength;
                d.seed = c.id;
                list.add(d);
            } else if (c.sq && c.stage >= 2) {
                float lh = c.lineHalf(time);
                float w = c.lineDepth(time);
                for (int n = -8; n <= 8; n++) {
                    float u = n * 260.0f;
                    if (Math.abs(u) > lh * 0.85f) continue;
                    float g = CloudRenderer.noise3(u * 0.004f + c.id * 0.31f, 8.1f, time * 0.0004f, 152);
                    if (g < 0.35f) continue;
                    float rad = 55.0f + 45.0f * h(c.id, n, 9);
                    float v = -0.35f * w + (h(c.id, n, 10) - 0.5f) * 0.3f * w + c.bow(u, lh);
                    Desc d = new Desc();
                    d.cell = c;
                    d.xs = c.cx + u * -c.nz + v * c.nx;
                    d.zs = c.cz + u * c.nx + v * c.nz;
                    d.r = rad;
                    d.strength = strength * Mth.clamp(0.55f + g * 0.6f, 0.0f, 1.0f);
                    d.seed = c.id * 31 + n;
                    d.squall = true;
                    list.add(d);
                }
            }
        }
        if (list.isEmpty()) return;
        for (Desc d : list) {
            d.dx = d.xs + ox - cam.x;
            d.dz = d.zs + oz - cam.z;
            d.dist = Math.sqrt(d.dx * d.dx + d.dz * d.dz);
        }
        list.sort((a, b) -> Double.compare(a.dist, b.dist));
        if (list.size() > MAXSHAFTS) list = list.subList(0, MAXSHAFTS);

        float far = Projection.far(proj);
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int quads = 0;

        for (Desc d : list) {
            Storms.Cell c = d.cell;
            float coreR = d.r;
            if (coreR < 12.0f) continue;
            float dist = (float) d.dist;
            if (dist - coreR > 12000.0f) continue;
            float k;
            if (d.squall) {
                k = Projection.remapScale(far, dist);
            } else {
                double cdx = c.cx + ox - cam.x;
                double cdz = c.cz + oz - cam.z;
                k = Projection.cellScale(far, (float) Math.sqrt(cdx * cdx + cdz * cdz), c);
            }

            float yTop = cloudBase - (c.sup ? 8.0f : 3.0f);
            // за межею прорисовки землі немає: опускаємо низ так, щоб стовп сягав обрію
            float yBot = Math.min(groundY, (float) cam.y - 0.25f * Math.max(0.0f, dist - 150.0f));
            float hgt = yTop - yBot;
            if (hgt < 10.0f) continue;

            float baseA = 0.88f * d.strength;
            float flash = c.flash;
            float lit = 0.84f + 0.16f * flash;
            int rr = Mth.clamp((int) (206.0f * (lit + 0.45f * flash)), 0, 255);
            int gg = Mth.clamp((int) (209.0f * (lit + 0.45f * flash)), 0, 255);
            int bl = Mth.clamp((int) (216.0f * (lit + 0.35f * flash)), 0, 255);

            float rx = (float) d.dx;
            float rz = (float) d.dz;
            float ry = -(float) cam.y;
            float yMid = yTop - Math.min(26.0f, hgt * 0.3f);

            for (int j = 0; j < SEG; j++) {
                float a0 = j * (Mth.TWO_PI / SEG);
                float a1 = (j + 1) * (Mth.TWO_PI / SEG);
                float n0 = 0.85f + 0.30f * CloudRenderer.noise3((float) Math.cos(a0) * 1.4f + d.seed * 0.37f,
                        (float) Math.sin(a0) * 1.4f, time * 0.0006f, 77);
                float n1 = 0.85f + 0.30f * CloudRenderer.noise3((float) Math.cos(a1) * 1.4f + d.seed * 0.37f,
                        (float) Math.sin(a1) * 1.4f, time * 0.0006f, 77);
                float x0 = (float) Math.cos(a0) * coreR * n0;
                float z0 = (float) Math.sin(a0) * coreR * n0;
                float x1 = (float) Math.cos(a1) * coreR * n1;
                float z1 = (float) Math.sin(a1) * coreR * n1;

                // стовп прямий: однакові верхній і нижній контури. Дві смуги на сегмент з різною прозорістю
                for (int sub = 0; sub < 2; sub++) {
                    float f0 = sub * 0.5f;
                    float f1 = f0 + 0.5f;
                    float streak = 0.80f + 0.20f * h(d.seed, j * 2 + sub, 5);
                    float a = baseA * streak;
                    float ax = Mth.lerp(f0, x0, x1);
                    float az = Mth.lerp(f0, z0, z1);
                    float bx = Mth.lerp(f1, x0, x1);
                    float bz = Mth.lerp(f1, z0, z1);

                    float fade0 = near(rx + ax, rz + az);
                    float fade1 = near(rx + bx, rz + bz);
                    int cTop = col(rr, gg, bl, 0.0f);
                    int cMid0 = col(rr, gg, bl, a * fade0);
                    int cMid1 = col(rr, gg, bl, a * fade1);
                    int cBot0 = col(rr, gg, bl, a * 0.9f * fade0);
                    int cBot1 = col(rr, gg, bl, a * 0.9f * fade1);

                    // верхній ярус: від прозорого до щільного
                    bb.addVertex((rx + ax) * k, (yTop + ry) * k, (rz + az) * k).setColor(cTop);
                    bb.addVertex((rx + bx) * k, (yTop + ry) * k, (rz + bz) * k).setColor(cTop);
                    bb.addVertex((rx + bx) * k, (yMid + ry) * k, (rz + bz) * k).setColor(cMid1);
                    bb.addVertex((rx + ax) * k, (yMid + ry) * k, (rz + az) * k).setColor(cMid0);
                    // нижній ярус
                    bb.addVertex((rx + ax) * k, (yMid + ry) * k, (rz + az) * k).setColor(cMid0);
                    bb.addVertex((rx + bx) * k, (yMid + ry) * k, (rz + bz) * k).setColor(cMid1);
                    bb.addVertex((rx + bx) * k, (yBot + ry) * k, (rz + bz) * k).setColor(cBot1);
                    bb.addVertex((rx + ax) * k, (yBot + ry) * k, (rz + az) * k).setColor(cBot0);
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
}
