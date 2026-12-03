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
 * Шквальна лінія: гігантська смуга хмар завдовжки кілька кілометрів. Спереду нижня "полиця"
 * (арочна хмара) зі світлим валиком на краю, за нею темна основа, вище широкий світліший шар,
 * що росте до тилу. Поперечний переріз це замкнений контур, розтягнутий уздовж лінії, з шумом по довжині.
 *
 * Лінія довга, тому її вершини щокадру стискаються радіально до дальньої площини
 * ({@link Projection#remapScale}), і далекі частини не обрізаються.
 */
final class SquallRenderer {
    private static final int NU = 130;       // сегментів уздовж лінії
    private static final int M = 9;          // точок упоперек на низ і верх
    private static final int K = 2 * M + 2;  // точок у контурі
    private static final int REBUILD = 10;
    private static final int MAX = 2;

    private static final float LX = 0.367f;
    private static final float LY = 0.892f;
    private static final float LZ = 0.262f;

    private static final class Slot {
        Storms.Cell cell;
        float[] px = new float[(NU + 1) * K];
        float[] py = new float[(NU + 1) * K];
        float[] pz = new float[(NU + 1) * K];
        int[] col = new int[(NU + 1) * K];
        long built = Long.MIN_VALUE;
        boolean has;
    }

    private static final List<Slot> SLOTS = new ArrayList<>();
    private static VertexBuffer buffer;

    private static final float[] RV = new float[K];
    private static final float[] RY = new float[K];
    private static final float[] FB = new float[M];
    private static final float[] YB = new float[M];
    private static final float[] YT = new float[M];

    private SquallRenderer() {}

    static void clear() {
        SLOTS.clear();
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
    }

    /** Контур поперечного перерізу в точці u уздовж лінії. Результат у RV (поперек) і RY (висота). */
    private static void ring(Storms.Cell c, float time, float u, float lh, float w) {
        float e = 1.0f - Math.abs(u) / lh;
        float tp = Storms.smooth01(e / 0.30f);                 // 0 на краях, 1 всередині
        float off = c.id * 0.37f;
        float nA = CloudRenderer.noise3(u * 0.010f + off, 1.3f, time * 0.0006f, 120);
        float nB = CloudRenderer.noise3(u * 0.022f + off, 5.1f, time * 0.0010f, 121);
        float wl = w * (0.35f + 0.65f * tp);
        float wb = wl * 1.7f;   // позаду стовпів дощу хмара тягнеться ще далі, а не обривається одразу
        float gr = 0.30f + 0.70f * c.grow(time);   // хмара росте й товщає, а не просто проявляється
        float bow = c.bow(u, lh);

        for (int i = 0; i < M; i++) {
            float f = (float) i / (M - 1);
            float nC = CloudRenderer.noise3(u * 0.012f + off, f * 3.0f, time * 0.0005f, 122);
            float nD = CloudRenderer.noise3(u * 0.05f + off, f * 5.0f + 9.0f, time * 0.0007f, 123);
            float yb = Mth.lerp(Storms.smooth01(f), -11.0f, 5.0f) * tp + (nC - 0.5f) * 9.0f * tp
                    + (nD - 0.5f) * 5.0f * tp * (1.0f - f);
            float tail = 1.0f - 0.55f * Storms.smooth01((f - 0.45f) / 0.55f);   // хвіст тоншає
            float thick = (14.0f + 62.0f * (float) Math.pow(Storms.smooth01(f * 1.1f), 0.8)) * tail * tp * (0.75f + 0.5f * nB) * gr
                    + 2.0f * (1.0f - tp);
            float roll = f < 0.2f ? 5.0f * (nA - 0.5f) * (1.0f - f / 0.2f) * tp : 0.0f;
            FB[i] = f;
            YB[i] = yb;
            YT[i] = yb + thick + roll;
            RV[i] = wl - (wl + wb) * f + bow;
            RY[i] = yb;
        }
        RV[M] = -wb * 1.08f + bow;
        RY[M] = 0.5f * (YB[M - 1] + YT[M - 1]);
        for (int j = 0; j < M; j++) {
            int i = M - 1 - j;
            RV[M + 1 + j] = wl - (wl + wb) * FB[i] + bow;
            RY[M + 1 + j] = YT[i];
        }
        RV[2 * M + 1] = wl * 1.10f + 6.0f * tp + bow;
        RY[2 * M + 1] = 0.5f * (YB[0] + YT[0]) + 1.0f;
    }

    /**
     * Точка на поверхні хмари в локальних координатах (відносно центру клітини, y від низу хмар).
     * u уздовж лінії, p 0..1 по контуру (0..0.45 низ, 0.5 тил, 0.55..0.95 верх, 1 фронт).
     */
    static void surface(Storms.Cell c, float time, float u, float p, float[] out) {
        float lh = c.lineHalf(time);
        float w = c.lineDepth(time);
        ring(c, time, u, lh, w);
        float idx = Mth.clamp(p, 0.0f, 0.9999f) * K;
        int i0 = (int) idx;
        int i1 = (i0 + 1) % K;
        float t = idx - i0;
        float v = Mth.lerp(t, RV[i0], RV[i1]);
        float y = Mth.lerp(t, RY[i0], RY[i1]);
        out[0] = u * -c.nz + v * c.nx;
        out[1] = y;
        out[2] = u * c.nx + v * c.nz;
    }

    static void render(Vec3 cam, float partial, float time, int cloudBase, float sr, float sg, float sb,
                       Matrix4f mv, Matrix4f proj) {
        List<Storms.Cell> list = new ArrayList<>();
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (c.sq && c.amp(time) > 0.01f) list.add(c);
        }
        if (list.isEmpty()) {
            if (!SLOTS.isEmpty()) clear();
            return;
        }
        double ox = Wind.x(partial);
        double oz = Wind.z(partial);
        list.sort((a, b) -> Double.compare(d2(a, cam, ox, oz), d2(b, cam, ox, oz)));
        if (list.size() > MAX) list = list.subList(0, MAX);

        for (int i = SLOTS.size() - 1; i >= 0; i--) {
            if (!list.contains(SLOTS.get(i).cell)) SLOTS.remove(i);
        }

        float far = Projection.far(proj);
        long tick = (long) (time / REBUILD);
        boolean builtOne = false;
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int quads = 0;
        float maxFlash = 0.0f;
        float maxAmp = 0.0f;

        for (Storms.Cell c : list) {
            Slot slot = null;
            for (Slot s : SLOTS) {
                if (s.cell == c) {
                    slot = s;
                    break;
                }
            }
            if (slot == null) {
                slot = new Slot();
                slot.cell = c;
                SLOTS.add(slot);
            }
            if (slot.built != tick && !builtOne) {
                rebuild(slot, c, time);
                slot.built = tick;
                builtOne = true;
            }
            if (!slot.has) continue;
            maxFlash = Math.max(maxFlash, c.flash);
            maxAmp = Math.max(maxAmp, c.amp(time));

            float bx = (float) (c.cx + ox - cam.x);
            float by = (float) (cloudBase - c.drop() - cam.y);
            float bz = (float) (c.cz + oz - cam.z);
            for (int k = 0; k < NU; k++) {
                for (int p = 0; p < K; p++) {
                    int p1 = (p + 1) % K;
                    int a = k * K + p;
                    int b = k * K + p1;
                    int d = (k + 1) * K + p;
                    int e = (k + 1) * K + p1;
                    vert(bb, slot, a, bx, by, bz, far);
                    vert(bb, slot, b, bx, by, bz, far);
                    vert(bb, slot, e, bx, by, bz, far);
                    vert(bb, slot, d, bx, by, bz, far);
                    quads++;
                }
            }
        }
        if (quads == 0) return;
        MeshData mesh = bb.build();
        if (mesh == null) return;
        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        float glow = 1.0f + 1.0f * maxFlash;
        RenderSystem.setShaderColor(Math.min(1.7f, sr * glow), Math.min(1.7f, sg * glow),
                Math.min(1.7f, sb * glow), Mth.clamp(maxAmp * 1.8f, 0.0f, 1.0f));
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, proj, RenderSystem.getShader());
        VertexBuffer.unbind();
    }

    private static void vert(BufferBuilder bb, Slot s, int i, float bx, float by, float bz, float far) {
        float x = bx + s.px[i];
        float y = by + s.py[i];
        float z = bz + s.pz[i];
        float d = Mth.sqrt(x * x + y * y + z * z);
        float k = Projection.remapScale(far, d);
        bb.addVertex(x * k, y * k, z * k).setColor(s.col[i]);
    }

    private static double d2(Storms.Cell c, Vec3 cam, double ox, double oz) {
        double dx = c.cx + ox - cam.x;
        double dz = c.cz + oz - cam.z;
        return dx * dx + dz * dz;
    }

    private static void rebuild(Slot s, Storms.Cell c, float time) {
        float lh = c.lineHalf(time);
        float w = c.lineDepth(time);
        float stageLight = c.stage <= 1 ? 1.12f : 1.0f;
        for (int k = 0; k <= NU; k++) {
            float u = -lh + 2.0f * lh * k / NU;
            ring(c, time, u, lh, w);
            for (int p = 0; p < K; p++) {
                int idx = k * K + p;
                float v = RV[p];
                float y = RY[p];
                s.px[idx] = u * -c.nz + v * c.nx;
                s.py[idx] = y;
                s.pz[idx] = u * c.nx + v * c.nz;

                // нормаль контуру в площині (поперек, висота)
                int pp = (p - 1 + K) % K;
                int pn = (p + 1) % K;
                float tv = RV[pn] - RV[pp];
                float ty = RY[pn] - RY[pp];
                float nv = -ty;
                float ny = tv;
                float nl = Mth.sqrt(nv * nv + ny * ny);
                if (nl > 1.0e-4f) {
                    nv /= nl;
                    ny /= nl;
                } else {
                    nv = 0.0f;
                    ny = 1.0f;
                }
                float dot = nv * (c.nx * LX + c.nz * LZ) + ny * LY;
                float light = Mth.clamp(0.5f + 0.5f * dot, 0.0f, 1.0f);
                float lump = 0.78f + 0.40f * CloudRenderer.noise3(u * 0.03f, p * 0.9f, time * 0.0004f, 140)
                        + 0.10f * (CloudRenderer.noise3(u * 0.09f, p * 1.7f, time * 0.0005f, 141) - 0.5f);

                float tone;
                if (p < M) {
                    float f = (float) p / (M - 1);
                    tone = (0.33f + 0.12f * light + 0.12f * (1.0f - f)) * lump;          // темна основа
                } else if (p == M) {
                    tone = 0.52f * lump;                                                  // тил
                } else if (p < 2 * M + 1) {
                    float f = (float) (M - 1 - (p - M - 1)) / (M - 1);
                    float lip = Storms.smooth01(1.0f - f / 0.25f);
                    tone = (0.56f + 0.30f * light + 0.22f * lip) * lump;                  // верх, світлий валик спереду
                } else {
                    tone = 0.86f * lump;                                                  // фронтальний валик
                }
                if (c.stage <= 1) {
                    // перша стадія: світла хмарна лінія, лише трохи темніша знизу
                    tone = tone * 0.40f + 0.60f * 0.93f;
                }
                s.col[idx] = CloudRenderer.color(Mth.clamp(tone * stageLight, 0.12f, 0.98f), 1.0f);
            }
        }
        s.has = true;
    }
}
