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
            }
        }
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
            double cdx = c.cx + ox - cam.x;
            double cdz = c.cz + oz - cam.z;
            float k = Projection.cellScale(far, (float) Math.sqrt(cdx * cdx + cdz * cdz), c);

            float yTop = cloudBase - (c.sup ? 8.0f : 3.0f);
            // за межею прорисовки землі немає: опускаємо низ так, щоб стовп сягав обрію
            float yBot = Math.min(groundY, (float) cam.y - 0.25f * Math.max(0.0f, dist - 150.0f));
            float hgt = yTop - yBot;
            if (hgt < 10.0f) continue;

            float baseA = 1.0f * d.strength;
            float flash = c.flash;
            float lit = 0.88f + 0.12f * flash;
            int rr = Mth.clamp((int) (214.0f * (lit + 0.45f * flash)), 0, 255);
            int gg = Mth.clamp((int) (217.0f * (lit + 0.45f * flash)), 0, 255);
            int bl = Mth.clamp((int) (224.0f * (lit + 0.35f * flash)), 0, 255);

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
                    float streak = 0.90f + 0.10f * h(d.seed, j * 2 + sub, 5);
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
                    int cBot0 = col(rr, gg, bl, a * fade0);
                    int cBot1 = col(rr, gg, bl, a * fade1);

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
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (!c.sq || c.stage < 2) continue;
            float amp = c.amp(time);
            if (amp <= 0.25f) continue;
            quads += wall(bb, c, Mth.clamp((amp - 0.2f) / 0.4f, 0.0f, 1.0f), cam, ox, oz, time, cloudBase, groundY, far);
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


    private static final float WALL_STEP = 48.0f;

    /** Суцільна стіна дощу вздовж усієї шквальної лінії: передня й задня грані без проміжків. */
    private static int wall(BufferBuilder bb, Storms.Cell c, float strength, Vec3 cam, double ox, double oz,
                            float time, int cloudBase, int groundY, float far) {
        float lh = c.lineHalf(time);
        float w = c.lineDepth(time);
        float uMax = lh * 1.0f;
        int n = Math.max(2, (int) Math.ceil(2.0f * uMax / WALL_STEP));
        float step = 2.0f * uMax / n;
        float yTop = cloudBase - 3.0f;
        float ry = -(float) cam.y;
        float flash = c.flash;
        float lit = 0.88f + 0.12f * flash;
        int rr = Mth.clamp((int) (214.0f * (lit + 0.45f * flash)), 0, 255);
        int gg = Mth.clamp((int) (217.0f * (lit + 0.45f * flash)), 0, 255);
        int bl = Mth.clamp((int) (224.0f * (lit + 0.35f * flash)), 0, 255);
        int quads = 0;
        float[] vf = {-0.05f * w, -0.85f * w};

        for (int face = 0; face < 2; face++) {
            float px0 = 0, pz0 = 0, pa0 = 0, pk0 = 1, pyb0 = 0;
            for (int i = 0; i <= n; i++) {
                float u = -uMax + i * step;
                float mu = 1.0f - Storms.smooth01((Math.abs(u) - lh * 0.72f) / (lh * 0.30f));
                float v = vf[face] + c.bow(u, lh);
                float xs = c.cx + u * -c.nz + v * c.nx;
                float zs = c.cz + u * c.nx + v * c.nz;
                float rx = (float) (xs + ox - cam.x);
                float rz = (float) (zs + oz - cam.z);
                float d = Mth.sqrt(rx * rx + rz * rz);
                float k = Projection.remapScale(far, d);
                float streak = 0.88f + 0.12f * h(c.id, i, 41 + face);
                float a = 0.97f * strength * mu * streak * Storms.smooth01((d - 50.0f) / 160.0f);
                float yBot = Math.min(groundY, (float) cam.y - 0.25f * Math.max(0.0f, d - 150.0f));
                if (i > 0 && (a > 0.004f || pa0 > 0.004f) && yTop - yBot > 10.0f) {
                    float yMidP = yTop - Math.min(26.0f, (yTop - pyb0) * 0.3f);
                    float yMid = yTop - Math.min(26.0f, (yTop - yBot) * 0.3f);
                    int cT = col(rr, gg, bl, 0.0f);
                    int cA = col(rr, gg, bl, pa0);
                    int cB = col(rr, gg, bl, a);
                    bb.addVertex(px0 * pk0, (yTop + ry) * pk0, pz0 * pk0).setColor(cT);
                    bb.addVertex(rx * k, (yTop + ry) * k, rz * k).setColor(cT);
                    bb.addVertex(rx * k, (yMid + ry) * k, rz * k).setColor(cB);
                    bb.addVertex(px0 * pk0, (yMidP + ry) * pk0, pz0 * pk0).setColor(cA);
                    bb.addVertex(px0 * pk0, (yMidP + ry) * pk0, pz0 * pk0).setColor(cA);
                    bb.addVertex(rx * k, (yMid + ry) * k, rz * k).setColor(cB);
                    bb.addVertex(rx * k, (yBot + ry) * k, rz * k).setColor(cB);
                    bb.addVertex(px0 * pk0, (pyb0 + ry) * pk0, pz0 * pk0).setColor(cA);
                    quads += 2;
                }
                px0 = rx;
                pz0 = rz;
                pa0 = a;
                pk0 = k;
                pyb0 = yBot;
            }
        }
        return quads;
    }

    /** Поблизу камери завіса зникає: там справжні краплі. dx, dz: відстань від камери до точки. */
    private static float near(float dx, float dz) {
        float d = Mth.sqrt(dx * dx + dz * dz);
        return Storms.smooth01((d - 40.0f) / 120.0f);
    }

    private static int col(int r, int g, int b, float alpha) {
        int a = Mth.clamp((int) (alpha * 255.0f), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
