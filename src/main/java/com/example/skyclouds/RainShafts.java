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

/**
 * Завіси дощу, видно здалеку. Це "водоспад": світло-сірі й темно-сірі смуги, що переливаються
 * й повільно течуть униз. Є лише під суперкоміркою (кілька вкладених оболонок, що заповнюють
 * більшу частину низу хмари) і під шквальною лінією (суцільна стіна вздовж усієї лінії).
 * Верх розчиняється в хмарі, низ іде нижче за землю, щоб сягати обрію. Поблизу завіса зникає.
 */
final class RainShafts {
    private static final int SEG = 40;       // точок по колу оболонки
    private static final int TIERS = 10;     // ярусів по висоті (для переливів)
    private static final int MAXP = 256;     // точок контуру
    private static final float WALL_STEP = 48.0f;

    private static VertexBuffer buffer;

    // робочі масиви контуру
    private static final float[] PX = new float[MAXP];   // відносно камери
    private static final float[] PZ = new float[MAXP];
    private static final float[] PK = new float[MAXP];   // стиснення до дальньої площини
    private static final float[] PA = new float[MAXP];   // прозорість
    private static final float[] PB = new float[MAXP];   // нижня межа
    private static final float[] PP = new float[MAXP];   // фаза переливу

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

    /** Поблизу камери завіса зникає, щоб не закривати огляд. */
    private static float near(float rx, float rz) {
        float d = Mth.sqrt(rx * rx + rz * rz);
        return Storms.smooth01((d - 2.0f) / 10.0f);
    }

    static void render(Vec3 cam, float partial, float time, int cloudBase, int groundY,
                       Matrix4f mv, Matrix4f proj) {
        double ox = Wind.x(partial);
        double oz = Wind.z(partial);
        proj = Projection.extendFar(proj, 12000.0f);   // стовпи на справжніх відстанях, як суперкомірка й торнадо
        float far = Projection.far(proj);
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int quads = 0;

        // усередині зони дощу завіси не видно зовсім: там лише дощ і туман
        // невидимість зсередини рахується для кожної замкненої завіси окремо (див. emit): ззовні вони завжди видимі
        float outside = 1.0f;
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            float amp = c.amp(time);
            if (amp <= 0.06f) continue;
            float strength = Mth.clamp((amp - 0.05f) / 0.25f, 0.0f, 1.0f) * outside;
            if (c.tor) {
                // коли торнадо сформувалось, стовпи дощу зникають, лишається звичайний дощ
                strength *= 1.0f - Storms.smooth01((c.prog(time) - 0.35f) / 0.4f);
                if (strength <= 0.01f) continue;
            }
            if (c.sup) {
                quads += shells(bb, c, strength, cam, ox, oz, time, cloudBase, groundY, far);
            } else if (c.sq && c.stage >= 2) {
                quads += wall(bb, c, strength, cam, ox, oz, time, cloudBase, groundY, far);
            } else if (c.cy) {
                quads += cyclone(bb, c, strength, cam, ox, oz, time, cloudBase, groundY, far);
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

    /** Стовп дощу поступово спускається від хмари до землі й густішає; кожен має свій момент. */
    private static float descent(float amp, float stagger) {
        return Storms.smooth01((amp - 0.10f - 0.20f * stagger) / 0.40f);
    }

    private static float groundFor(float cameraY, int groundY, float dist) {
        return Math.min(groundY, cameraY - 0.25f * Math.max(0.0f, dist - 150.0f));
    }

    /** Суперкомірка: вкладені оболонки завіси, разом вони заповнюють основну частину низу хмари. */
    private static int shells(BufferBuilder bb, Storms.Cell c, float strength, Vec3 cam, double ox, double oz,
                              float time, int cloudBase, int groundY, float far) {
        float coreR = c.coreRadius(time);
        if (coreR < 12.0f) return 0;
        float cxr = (float) (c.coreX(time) + ox - cam.x);
        float czr = (float) (c.coreZ(time) + oz - cam.z);
        double cdx = c.cx + ox - cam.x;
        double cdz = c.cz + oz - cam.z;
        float k = Projection.cellScale(far, (float) Math.sqrt(cdx * cdx + cdz * cdz), c);
        float yTop = cloudBase - c.drop() - 10.0f;
        float[] fr = {1.0f};   // один шар, але непрозорий
        boolean hooked = c.tor && HookShape.setup(c, time);
        int quads = 0;
        for (int s = 0; s < fr.length; s++) {
            for (int i = 0; i < SEG; i++) {
                float a = i * (Mth.TWO_PI / SEG) + c.rotAngle(time) * (1.0f - 0.3f * s);
                float ca = (float) Math.cos(a);
                float sa = (float) Math.sin(a);
                float n = 0.80f + 0.40f * CloudRenderer.noise3(ca * 1.3f + c.id * 0.37f + s * 3.0f, sa * 1.3f,
                        time * 0.0003f, 77);
                float rad = coreR * 1.2f * fr[s] * n;
                if (hooked) {
                    // стовпи дощу йдуть по краплі з хвостом до торнадо
                    HookShape.setup(c, time);
                    rad = HookShape.boundary(c.coreX(time), c.coreZ(time), a, 1.2f * n, coreR) * fr[s];
                }
                float rx = cxr + ca * rad;
                float rz = czr + sa * rad;
                float d = Mth.sqrt(rx * rx + rz * rz);
                PX[i] = rx;
                PZ[i] = rz;
                PK[i] = Projection.remapNear(far, d);   // стовпи стоять на справжніх відстанях і не біжать за гравцем
                PA[i] = 1.0f * strength * near(rx, rz) * (0.95f + 0.05f * h(c.id, i + s * 64, 5));
                float dsc = descent(c.amp(time), h(c.id + s * 5, i, 21));
                PB[i] = yTop + (groundFor((float) cam.y, groundY, d) - yTop) * dsc;
                PA[i] *= 0.30f + 0.70f * dsc;
                PP[i] = h(c.id + s * 7, i, 9) * 1.5f;
            }
            quads += emit(bb, SEG, true, yTop, cam, time, c.flash);
        }
        return quads;
    }

    /**
     * Циклон: суцільні завіси дощу, а не окремі стовпи: два кільця стіни ока (внутрішнє й зовнішнє, як оболонки
     * суперкомірки) і дві спіральні смуги. Кожна смуга це стрічка з двома краями, а прозорість у кожній точці береться
     * з реального дощу циклона, тому розривів-"виделки" немає там, де дощ суцільний, і завіса тоншає разом із дощем.
     */
    private static int cyclone(BufferBuilder bb, Storms.Cell c, float strength, Vec3 cam, double ox, double oz,
                               float time, int cloudBase, int groundY, float far) {
        float gate = Storms.smooth01((c.grow(time) - 0.30f) / 0.3f);
        if (gate <= 0.01f) return 0;
        float re = c.cyEye(time);
        float R = c.curRadius(time);
        float cxr = (float) (c.cx + ox - cam.x);
        float czr = (float) (c.cz + oz - cam.z);
        float yTop = cloudBase - c.drop() - 10.0f;
        float rot = c.cyRot(time);
        int quads = 0;
        // 0,1: кільця стіни ока; 2,3: спіральні смуги
        for (int part = 0; part < 4; part++) {
            int m = 0;
            boolean closed;
            if (part < 2) {
                final int N = 40;
                float rr = (part == 0 ? 1.35f : 2.05f) * re;
                for (int i = 0; i < N && m < MAXP; i++) {
                    float a = i * (Mth.TWO_PI / N);
                    m = cyPoint(c, cam, ox, oz, cxr, czr, rr * (0.96f + 0.08f * h(c.id + part, i, 3)), a, strength * gate,
                            1.0f, time, groundY, yTop, far, m);
                }
                closed = true;
            } else {
                // смуга: центральна лінія спіралі й зсув убік на ±w, іде вперед одним краєм і назад іншим
                final int N = 22;
                float r0 = 2.3f * re;
                float r1 = Math.min(0.85f * R, 12.0f * re);
                float armOff = (part - 2) * Mth.PI;
                float wid = Mth.clamp(0.35f * re, 45.0f, 110.0f);
                for (int side = 0; side < 2 && m < MAXP; side++) {
                    for (int k = 0; k < N && m < MAXP; k++) {
                        int idx = side == 0 ? k : N - 1 - k;
                        float rr = r0 + (r1 - r0) * idx / (N - 1.0f);
                        float a = rot - 1.3f * (float) Math.log(rr / re) + armOff;
                        // ширина стрічки в радіальному напрямку
                        float rrs = rr + (side == 0 ? -wid : wid);
                        float fade = Storms.smooth01(idx / 3.0f) * Storms.smooth01((N - 1 - idx) / 3.0f);
                        m = cyPoint(c, cam, ox, oz, cxr, czr, rrs, a, strength * gate * fade, 1.0f, time, groundY, yTop, far, m);
                    }
                }
                closed = true;
            }
            if (m >= 3) quads += emit(bb, m, closed, yTop, cam, time, c.flash);
        }
        return quads;
    }

    /** Точка циклонної завіси: положення, прозорість із реального дощу, нижня межа. */
    private static int cyPoint(Storms.Cell c, Vec3 cam, double ox, double oz, float cxr, float czr, float rr, float a,
                               float strength, float widthScale, float time, int groundY, float yTop, float far, int m) {
        float rx = cxr + (float) Math.cos(a) * rr;
        float rz = czr + (float) Math.sin(a) * rr;
        float rain = c.cyRain((float) (rx + cam.x - ox), (float) (rz + cam.z - oz), time);
        float d = Mth.sqrt(rx * rx + rz * rz);
        PX[m] = rx;
        PZ[m] = rz;
        PK[m] = Projection.remapScale(far, d);
        PA[m] = 0.9f * strength * Mth.clamp(rain * 1.2f, 0.0f, 1.0f) * near(rx, rz) * (0.85f + 0.15f * h(c.id, m, 5));
        PB[m] = groundFor((float) cam.y, groundY, d);
        PP[m] = h(c.id + 7, m, 9) * 1.5f;
        return m + 1;
    }

    /**
     * Шквал: замкнений заокруглений контур дощу (передня грань, задня й круглі торці), щоб збоку
     * теж були стовпи дощу, а не плоска хмара з двома смугами.
     */
    private static int wall(BufferBuilder bb, Storms.Cell c, float strength, Vec3 cam, double ox, double oz,
                            float time, int cloudBase, int groundY, float far) {
        float lh = c.lineHalf(time);
        float w = c.lineDepth(time);
        float U = lh * 0.94f;
        int n = Math.min(100, Math.max(2, (int) Math.ceil(2.0f * U / WALL_STEP)));
        float step = 2.0f * U / n;
        float yTop = cloudBase - c.drop() - 8.0f;
        float vf0 = -0.05f * w;
        float vf1 = -0.85f * w;
        float vc = 0.5f * (vf0 + vf1);
        float hwv = 0.5f * (vf0 - vf1);
        int CAP = 9;
        int m = 0;
        // 0: передня лінія, 1: торець +U, 2: задня лінія, 3: торець -U
        for (int part = 0; part < 4; part++) {
            int cnt = (part % 2 == 0) ? n + 1 : CAP;
            for (int i = 0; i < cnt; i++) {
                float u;
                float v;
                if (part == 0) {
                    u = -U + i * step;
                    v = vf0;
                } else if (part == 2) {
                    u = U - i * step;
                    v = vf1;
                } else {
                    float th = (i + 1) * Mth.PI / (CAP + 1);
                    float sgn = part == 1 ? 1.0f : -1.0f;
                    u = sgn * (U + hwv * 0.75f * (float) Math.sin(th));
                    v = vc + sgn * hwv * (float) Math.cos(th);
                }
                if (m >= MAXP) break;
                float vb = v + c.bow(Mth.clamp(u, -lh, lh), lh);
                float xs = c.cx + u * -c.nz + vb * c.nx;
                float zs = c.cz + u * c.nx + vb * c.nz;
                float rx = (float) (xs + ox - cam.x);
                float rz = (float) (zs + oz - cam.z);
                float d = Mth.sqrt(rx * rx + rz * rz);
                float mu = 1.0f - 0.45f * Storms.smooth01((Math.abs(u) - lh * 0.6f) / (lh * 0.4f));
                PX[m] = rx;
                PZ[m] = rz;
                PK[m] = Projection.remapScale(far, d);
                PA[m] = 0.97f * strength * mu * (0.88f + 0.12f * h(c.id, m, 41))
                        * Storms.smooth01((d - 8.0f) / 60.0f);
                float dsc = descent(c.amp(time), h(c.id, m / 3, 77));
                PB[m] = yTop + (groundFor((float) cam.y, groundY, d) - yTop) * dsc;
                PA[m] *= 0.30f + 0.70f * dsc;
                PP[m] = h(c.id + part * 13, i, 11) * 1.5f;
                m++;
            }
        }
        return emit(bb, m, true, yTop, cam, time, c.flash);
    }

    /**
     * Смуга завіси по контуру PX/PZ: ярус за ярусом, колір переливається від світло-сірого до
     * темно-сірого й зсувається вниз із часом, а фаза в кожній колонці своя.
     */
    private static int emit(BufferBuilder bb, int n, boolean closed, float yTop, Vec3 cam, float time, float flash) {
        float ry = -(float) cam.y;
        float avgBot = 0.0f;
        for (int i = 0; i < n; i++) avgBot += PB[i];
        avgBot /= n;
        float hgt = yTop - avgBot;
        if (hgt < 10.0f) return 0;
        float period = Math.max(90.0f, 2.5f * hgt / TIERS);
        float inv = 1.0f / period;
        float fall = time * 0.0065f;
        int segs = closed ? n : n - 1;
        int quads = 0;
        if (closed) {
            // камера (0,0) усередині контуру: завіса поступово зникає за кілька блоків від стінки, зовні видима повністю
            boolean in = false;
            float minD2 = Float.MAX_VALUE;
            for (int i = 0, j = n - 1; i < n; j = i++) {
                float xi = PX[i], zi = PZ[i], xj = PX[j], zj = PZ[j];
                if ((zi > 0.0f) != (zj > 0.0f) && 0.0f < (xj - xi) * (0.0f - zi) / (zj - zi) + xi) in = !in;
                float ex = xj - xi, ez = zj - zi;
                float l2 = ex * ex + ez * ez;
                float u = l2 > 1.0e-4f ? Mth.clamp(-(xi * ex + zi * ez) / l2, 0.0f, 1.0f) : 0.0f;
                float qx = xi + ex * u, qz = zi + ez * u;
                minD2 = Math.min(minD2, qx * qx + qz * qz);
            }
            if (in) {
                float k = Storms.smooth01(Mth.sqrt(minD2) / 8.0f);
                for (int i = 0; i < n; i++) PA[i] *= 1.0f - k;
            }
        }

        for (int i = 0; i < segs; i++) {
            int j = closed ? (i + 1) % n : i + 1;
            if (PA[i] < 0.004f && PA[j] < 0.004f) continue;
            for (int t = 0; t < TIERS; t++) {
                float f0 = (float) t / TIERS;
                float f1 = (float) (t + 1) / TIERS;
                float yi0 = yTop + (PB[i] - yTop) * f0;
                float yi1 = yTop + (PB[i] - yTop) * f1;
                float yj0 = yTop + (PB[j] - yTop) * f0;
                float yj1 = yTop + (PB[j] - yTop) * f1;
                float ai0 = t == 0 ? 0.0f : PA[i];
                float aj0 = t == 0 ? 0.0f : PA[j];
                int ci0 = col(yi0, PP[i], inv, fall, flash, ai0);
                int cj0 = col(yj0, PP[j], inv, fall, flash, aj0);
                int ci1 = col(yi1, PP[i], inv, fall, flash, PA[i]);
                int cj1 = col(yj1, PP[j], inv, fall, flash, PA[j]);
                bb.addVertex(PX[i] * PK[i], (yi0 + ry) * PK[i], PZ[i] * PK[i]).setColor(ci0);
                bb.addVertex(PX[j] * PK[j], (yj0 + ry) * PK[j], PZ[j] * PK[j]).setColor(cj0);
                bb.addVertex(PX[j] * PK[j], (yj1 + ry) * PK[j], PZ[j] * PK[j]).setColor(cj1);
                bb.addVertex(PX[i] * PK[i], (yi1 + ry) * PK[i], PZ[i] * PK[i]).setColor(ci1);
                quads++;
            }
        }
        return quads;
    }

    private static int col(float y, float phase, float inv, float fall, float flash, float alpha) {
        // фаза зростає з часом, тож візерунок зсувається вниз
        float ph = (y * inv + fall + phase) * Mth.TWO_PI;
        float m = 0.5f + 0.34f * (float) Math.sin(ph) + 0.16f * (float) Math.sin(ph * 2.3f + 1.7f);
        m = Mth.clamp(m, 0.0f, 1.0f);
        float fl = 1.0f + 0.45f * flash;
        boolean snow = Seasons.snowing(Seasons.gameTime);
        int r = Mth.clamp((int) ((snow ? 170.0f + 78.0f * m : 108.0f + 108.0f * m) * fl), 0, 255);
        int g = Mth.clamp((int) ((snow ? 174.0f + 76.0f * m : 111.0f + 108.0f * m) * fl), 0, 255);
        int b = Mth.clamp((int) ((snow ? 186.0f + 69.0f * m : 120.0f + 106.0f * m) * fl), 0, 255);
        int a = Mth.clamp((int) (alpha * 255.0f), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
