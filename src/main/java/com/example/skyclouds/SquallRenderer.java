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
    private static final int REBUILD = 14;
    private static final int MAX = 2;

    // вежі (купчасто-дощові башти) і ковадло над лінією шквалу, стадії 2-3
    private static final int MAXT = 28;      // найбільше башт
    private static final int NYT = 12;       // кілець по висоті башти
    private static final int NAT = 18;       // точок по колу башти
    private static final int NUA = 44;       // ковадло: сегментів уздовж лінії
    private static final int NVA = 9;        // ковадло: сегментів упоперек
    private static final int TV = MAXT * (NYT + 1) * NAT;    // вершин у баштах
    private static final int AV = (NUA + 1) * (NVA + 1);     // вершин в одній поверхні ковадла

    private static final float LX = 0.367f;
    private static final float LY = 0.892f;
    private static final float LZ = 0.262f;

    private static final class Slot {
        Storms.Cell cell;
        float[] px = new float[(NU + 1) * K];
        float[] py = new float[(NU + 1) * K];
        float[] pz = new float[(NU + 1) * K];
        int[] col = new int[(NU + 1) * K];
        float[] ex = new float[TV + 2 * AV];
        float[] ey = new float[TV + 2 * AV];
        float[] ez = new float[TV + 2 * AV];
        int[] ec = new int[TV + 2 * AV];
        int towers;          // скільки башт побудовано
        boolean anvil;       // чи є ковадло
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
        float gr = 0.10f + 0.90f * c.grow(time);   // хмара росте й товщає, а не просто проявляється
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
            if (c.sq && c.vis(time) > 0.01f) list.add(c);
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
            maxAmp = Math.max(maxAmp, c.vis(time));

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
            quads += drawTowers(bb, slot, bx, by, bz, far);
        }
        if (quads == 0) return;
        MeshData mesh = bb.build();
        if (mesh == null) return;
        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        float glow = 1.0f + 1.0f * maxFlash;
        RenderSystem.setShaderColor(Math.min(1.7f, sr * glow), Math.min(1.7f, sg * glow),
                Math.min(1.7f, sb * glow), Mth.clamp(maxAmp, 0.0f, 1.0f));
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

    private static void evert(BufferBuilder bb, Slot s, int i, float bx, float by, float bz, float far) {
        float x = bx + s.ex[i];
        float y = by + s.ey[i];
        float z = bz + s.ez[i];
        float d = Mth.sqrt(x * x + y * y + z * z);
        float k = Projection.remapScale(far, d);
        bb.addVertex(x * k, y * k, z * k).setColor(s.ec[i]);
    }

    private static int drawTowers(BufferBuilder bb, Slot s, float bx, float by, float bz, float far) {
        int q = 0;
        for (int t = 0; t < s.towers; t++) {
            int b0 = t * (NYT + 1) * NAT;
            for (int r = 0; r < NYT; r++) {
                for (int a = 0; a < NAT; a++) {
                    int a1 = (a + 1) % NAT;
                    evert(bb, s, b0 + r * NAT + a, bx, by, bz, far);
                    evert(bb, s, b0 + r * NAT + a1, bx, by, bz, far);
                    evert(bb, s, b0 + (r + 1) * NAT + a1, bx, by, bz, far);
                    evert(bb, s, b0 + (r + 1) * NAT + a, bx, by, bz, far);
                    q++;
                }
            }
        }
        if (s.anvil) {
            for (int surf = 0; surf < 2; surf++) {
                int b0 = TV + surf * AV;
                for (int i = 0; i < NUA; i++) {
                    for (int j = 0; j < NVA; j++) {
                        int a = b0 + i * (NVA + 1) + j;
                        evert(bb, s, a, bx, by, bz, far);
                        evert(bb, s, a + 1, bx, by, bz, far);
                        evert(bb, s, a + NVA + 2, bx, by, bz, far);
                        evert(bb, s, a + NVA + 1, bx, by, bz, far);
                        q++;
                    }
                }
            }
        }
        return q;
    }

    private static float rn(int i, int salt) {
        int h = i * 374761393 + salt * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    /**
     * Верхня частина зрілого шквалу: ряд купчасто-дощових башт з "цвітною капустою" і ковадло, що розтікається
     * над ними. Стадія 2: нижчі башти й тонше ковадло; стадія 3: високі башти, що пробивають ковадло.
     */
    private static void buildTowers(Slot s, Storms.Cell c, float time, float lh, float w) {
        s.towers = 0;
        s.anvil = false;
        if (c.stage < 2) return;
        float sf = (c.stage >= 3 ? 1.0f : 0.62f) * Storms.smooth01((c.grow(time) - 0.25f) / 0.6f);
        if (sf <= 0.02f) return;
        boolean big = c.stage >= 3;
        int nT = big ? MAXT : 16;
        float anvilH = (big ? 300.0f : 190.0f) * sf;
        float wb = w * 1.7f;
        for (int k = 0; k < nT; k++) {
            float uu = -lh * 0.86f + 1.72f * lh * (k + 0.5f + 0.7f * (rn(k, c.id) - 0.5f)) / nT;
            float e = 1.0f - Math.abs(uu) / lh;
            float edge = Storms.smooth01(e / 0.30f);
            float pick = rn(k, c.id + 91);
            float hgt = (big ? 130.0f + 250.0f * pick * pick : 70.0f + 110.0f * pick * pick) * sf;
            // найвищі башти пробивають ковадло: "купол над ковадлом"
            if (big && pick > 0.82f) hgt = anvilH + 30.0f + 55.0f * (pick - 0.82f) / 0.18f * sf;
            hgt *= 0.35f + 0.65f * edge;
            if (hgt < 25.0f) continue;
            float rad = (48.0f + 85.0f * rn(k, c.id + 17)) * (big ? 1.0f : 0.8f) * (0.5f + 0.5f * edge);
            float vv = -w * (0.05f + 0.55f * rn(k, c.id + 53));
            float y0 = 26.0f * edge + 4.0f;
            int b0 = s.towers * (NYT + 1) * NAT;
            for (int r = 0; r <= NYT; r++) {
                float t = (float) r / NYT;
                // профіль: широка основа, куполоподібний верх (півколо до кінчика)
                float env = (float) Math.pow(Math.max(0.0f, 1.0f - Math.pow(t, 2.6f)), 0.5f);
                env *= 0.80f + 0.20f * (float) Math.sin(t * 27.0f + k * 1.7f);   // яруси-горби
                float lean = -0.20f * hgt * t * t;     // нахил назад за напрямком руху лінії
                for (int a = 0; a < NAT; a++) {
                    float ang = a * (Mth.TWO_PI / NAT);
                    float ca = (float) Math.cos(ang);
                    float sa = (float) Math.sin(ang);
                    float n1 = CloudRenderer.noise3(ca * 1.5f + k * 5.3f, sa * 1.5f + t * 5.0f, time * 0.0005f, 150);
                    float n2 = CloudRenderer.noise3(ca * 3.2f + k * 2.1f, sa * 3.2f + t * 9.0f, time * 0.0008f, 151);
                    float b1 = CloudRenderer.billow(n1);
                    float rr = rad * env * (0.72f + 0.36f * b1 + 0.18f * (n2 - 0.5f));
                    float lu = uu + ca * rr;                 // у локальних координатах лінії
                    float lv = vv + lean + sa * rr;
                    int idx = b0 + r * NAT + a;
                    float y = y0 + t * hgt;
                    s.ex[idx] = lu * -c.nz + lv * c.nx;
                    s.ey[idx] = y;
                    s.ez[idx] = lu * c.nx + lv * c.nz;
                    // світло: нормаль у площині лінії, нахил до верху
                    float wx2 = ca * -c.nz + sa * c.nx;      // горизонтальна нормаль у світі
                    float wz2 = ca * c.nx + sa * c.nz;
                    float dotl = wx2 * LX + wz2 * LZ;
                    float light = Mth.clamp(0.5f + 0.5f * (0.75f * dotl * (1.0f - 0.5f * t) + LY * (0.25f + 0.75f * t)), 0.0f, 1.0f);
                    float tone = (0.44f + 0.50f * light) * (0.80f + 0.22f * t) * (0.80f + 0.20f * b1);
                    if (c.stage <= 1) tone = 0.9f;
                    float al = Storms.smooth01(t / 0.10f);
                    s.ec[idx] = CloudRenderer.color(Mth.clamp(tone, 0.2f, 0.99f), al);
                }
            }
            s.towers++;
        }
        if (s.towers == 0) return;
        // ковадло: плоский лист, що розтікається за вітром (вперед і назад над баштами), з тонкими волокнистими краями
        s.anvil = true;
        float vMin = -wb * 1.9f;
        float vMax = w * (big ? 2.2f : 1.4f);
        float uMax = lh * 1.02f;
        for (int i = 0; i <= NUA; i++) {
            float u = -uMax + 2.0f * uMax * i / NUA;
            float eu = Storms.smooth01((1.0f - Math.abs(u) / uMax) / 0.16f);
            for (int j = 0; j <= NVA; j++) {
                float f = (float) j / NVA;
                float v = Mth.lerp(f, vMin, vMax);
                float ev = Storms.smooth01(Math.min(f, 1.0f - f) / 0.22f);
                float ea = (float) Math.sqrt(eu * ev);
                float n1 = CloudRenderer.billow(CloudRenderer.noise3(u * 0.020f + c.id, v * 0.020f, time * 0.0003f, 160));
                float n2 = CloudRenderer.noise3(u * 0.06f + c.id * 3.0f, v * 0.06f, time * 0.0004f, 161);
                float thick = (7.0f + 16.0f * n1) * ea * sf;
                float yTop = anvilH + 5.0f * n1 * ea + 2.0f * (n2 - 0.5f);
                float yBot = yTop - thick - 6.0f * Math.max(0.0f, n2 - 0.55f) * ea;   // мамати: пухирі вниз
                float al = (float) Math.pow(ea, 0.8f) * 0.92f * (big ? 1.0f : 0.85f);
                int ti = TV + i * (NVA + 1) + j;
                int bi = TV + AV + i * (NVA + 1) + j;
                float x = u * -c.nz + v * c.nx;
                float z = u * c.nx + v * c.nz;
                s.ex[ti] = x; s.ey[ti] = yTop; s.ez[ti] = z;
                s.ex[bi] = x; s.ey[bi] = yBot; s.ez[bi] = z;
                float topTone = 0.90f + 0.08f * n1 - 0.10f * (1.0f - ea);
                float botTone = 0.60f + 0.16f * (1.0f - n1) + 0.18f * (1.0f - ea);   // низ у тіні, до країв світлішає
                s.ec[ti] = CloudRenderer.color(Mth.clamp(topTone, 0.3f, 0.99f), al);
                s.ec[bi] = CloudRenderer.color(Mth.clamp(botTone, 0.3f, 0.95f), al);
            }
        }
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
        buildTowers(s, c, time, lh, w);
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
