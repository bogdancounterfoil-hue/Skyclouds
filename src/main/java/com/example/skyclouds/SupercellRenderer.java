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
 * Суперкомірка: об'ємна грозова хмара. Це поверхня обертання навколо вертикальної осі:
 * широкий плаский низ з опущеною "стіною", башта висхідного потоку, що росте вгору,
 * і розпластане ковадло нагорі, зсунуте за вітром.
 *
 * Деталі: великі частки, "цвітна капуста" з дрібних клубів, гвинтові смуги на башті (хмара ніби
 * обертається) і плямисте світло-темне затінення. Колір сіро-білий, але помітно темніший за
 * звичайні хмари, щоб суперкомірка виділялася.
 */
final class SupercellRenderer {
    static final float TOWER = 300.0f;   // висота башти при повному розвитку, блоків
    private static final int NR = 84;    // кільця по висоті
    private static final int NA = 112;    // сегменти по колу
    private static final int REBUILD = 12;
    private static final int MAX = 3;

    // профіль: радіус (частка R) і висота (частка башти) опорних точок, від низу до верху
    private static final float[] PR = {0.00f, 0.35f, 0.70f, 0.68f, 0.52f, 0.46f, 0.48f, 0.55f, 0.80f, 1.00f, 0.92f, 0.55f, 0.22f, 0.00f};
    private static final float[] PY = {-0.06f, -0.02f, 0.02f, 0.07f, 0.14f, 0.30f, 0.50f, 0.68f, 0.80f, 0.86f, 0.92f, 0.97f, 1.00f, 1.02f};

    private static final float LX = 0.367f;
    private static final float LY = 0.892f;
    private static final float LZ = 0.262f;

    private static final class Slot {
        Storms.Cell cell;
        VertexBuffer buffer;
        long built = Long.MIN_VALUE;
        boolean has;
    }

    private static final List<Slot> SLOTS = new ArrayList<>();
    private static final float[] TMP = new float[4];

    private SupercellRenderer() {}

    static void clear() {
        for (Slot s : SLOTS) {
            if (s.buffer != null) s.buffer.close();
        }
        SLOTS.clear();
    }

    /** Точка профілю за параметром s 0..1 (Catmull-Rom): out[0]=радіус, out[1]=висота, out[2]=dr/ds, out[3]=dy/ds. */
    static void profile(float s, float[] out) {
        int n = PR.length - 1;
        float t = Mth.clamp(s, 0.0f, 1.0f) * n;
        int i = Math.min(n - 1, (int) t);
        float u = t - i;
        out[0] = cr(PR, i, u);
        out[1] = cr(PY, i, u);
        out[2] = crd(PR, i, u) * n;
        out[3] = crd(PY, i, u) * n;
        if (out[0] < 0.0f) out[0] = 0.0f;
    }

    private static float cr(float[] p, int i, float u) {
        float p0 = p[Math.max(0, i - 1)];
        float p1 = p[i];
        float p2 = p[i + 1];
        float p3 = p[Math.min(p.length - 1, i + 2)];
        return 0.5f * ((2.0f * p1) + (-p0 + p2) * u + (2.0f * p0 - 5.0f * p1 + 4.0f * p2 - p3) * u * u
                + (-p0 + 3.0f * p1 - 3.0f * p2 + p3) * u * u * u);
    }

    private static float crd(float[] p, int i, float u) {
        float p0 = p[Math.max(0, i - 1)];
        float p1 = p[i];
        float p2 = p[i + 1];
        float p3 = p[Math.min(p.length - 1, i + 2)];
        return 0.5f * ((-p0 + p2) + 2.0f * (2.0f * p0 - 5.0f * p1 + 4.0f * p2 - p3) * u
                + 3.0f * (-p0 + 3.0f * p1 - 3.0f * p2 + p3) * u * u);
    }

    // результат shape(): частки різного масштабу для затінення
    private static float lumpMid;
    private static float lumpFine;

    /**
     * Множник радіуса у точці поверхні. Три шари шуму: великі частки, клуби "цвітної капусти"
     * й дрібні горбики, плюс гвинтова смуга, що йде вгору по башті.
     */
    private static float shape(float s, float ang, float yf, float time, int seed) {
        float ca = (float) Math.cos(ang);
        float sa = (float) Math.sin(ang);
        float n1 = CloudRenderer.noise3(ca * 2.2f + s * 3.1f, sa * 2.2f + s * 2.3f, time * 0.0007f, 60 + seed);
        float n2 = CloudRenderer.noise3(ca * 5.5f + s * 11.0f, sa * 5.5f + s * 7.0f, time * 0.0012f, 80 + seed);
        float n3 = CloudRenderer.noise3(ca * 13.0f + s * 22.0f, sa * 13.0f + s * 14.0f, time * 0.0020f, 90 + seed);
        // округлі "кулі" з гострими западинами між ними замість гладкого шуму (мильність)
        n2 = CloudRenderer.billow(n2);
        n3 = CloudRenderer.billow(n3);
        lumpMid = n2;
        lumpFine = n3;

        // на башті й ковадлі клуби виразні, на низу гладші
        float bump = Storms.smooth01((yf - 0.08f) / 0.2f) * (1.0f - 0.5f * Storms.smooth01((yf - 0.9f) / 0.1f));
        // гвинтова смуга: трикутна хвиля вздовж s зі зсувом за кутом
        float ph = s * 15.0f + ang / Mth.TWO_PI * 2.0f + time * 0.0004f;
        float tri = Math.abs(ph - (float) Math.floor(ph) - 0.5f) * 2.0f;   // 0..1
        float helix = (tri - 0.5f) * 0.10f * Storms.smooth01((yf - 0.1f) / 0.15f)
                * (1.0f - Storms.smooth01((yf - 0.72f) / 0.12f));
        // яруси: горизонтальні виступи-"полиці" по башті, як у справжніх купчасто-дощових хмар
        float tier = 0.045f * (float) Math.sin(s * 38.0f + n1 * 6.0f) * Storms.smooth01((yf - 0.12f) / 0.2f)
                * (1.0f - Storms.smooth01((yf - 0.8f) / 0.15f));
        return 1.0f + (n1 - 0.5f) * 0.34f + (n2 - 0.78f) * 0.34f * bump + (n3 - 0.78f) * 0.12f * bump + helix + tier;
    }

    /** Висота башти для даного моменту (росте під час формування). */
    static float towerHeight(Storms.Cell c, float time) {
        return TOWER * (0.10f + 0.90f * c.grow(time));
    }

    /**
     * Точка на поверхні хмари в локальних координатах (відносно центру клітини, y від низу хмар).
     * Використовують і меш, і блискавки, щоб розряди повзли по самій хмарі.
     */
    static void hull(Storms.Cell c, float time, float s, float ang, float margin, float[] out) {
        float R = c.curRadius(time);
        float H = towerHeight(c, time);
        profile(s, TMP);
        float yf = Mth.clamp(TMP[1], 0.0f, 1.0f);
        float mult = shape(s, ang, yf, time, c.id & 15);
        float rr = TMP[0] * R * mult * margin;
        float tilt = yf * yf * 0.45f * R;
        double vx = Wind.velX();
        double vz = Wind.velZ();
        double len = Math.sqrt(vx * vx + vz * vz);
        float dx = len > 1.0e-6 ? (float) (vx / len) : 1.0f;
        float dz = len > 1.0e-6 ? (float) (vz / len) : 0.0f;
        out[0] = rr * (float) Math.cos(ang) + dx * tilt;
        out[1] = TMP[1] * H;
        out[2] = rr * (float) Math.sin(ang) + dz * tilt;
    }

    private static final java.util.HashMap<Integer, Float> WALL_Y = new java.util.HashMap<>();
    private static float cloudBaseNow = 150.0f;

    /** Світова висота низу хмари під торнадо (з останньої перебудови меша). */
    static float wallY(int id, float fallback) {
        Float y = WALL_Y.get(id);
        return y != null ? y : fallback;
    }

    static void render(Vec3 cam, float partial, float time, int cloudBase, float shadeR, float shadeG,
                       float shadeB, Matrix4f modelView, Matrix4f projection) {
        cloudBaseNow = cloudBase;
        List<Storms.Cell> list = new ArrayList<>();
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (c.sup && c.vis(time) > 0.01f) list.add(c);
        }
        if (list.isEmpty()) {
            if (!SLOTS.isEmpty()) clear();
            return;
        }
        double ox = Wind.x(partial);
        double oz = Wind.z(partial);
        list.sort((a, b) -> Double.compare(dist2(a, cam, ox, oz), dist2(b, cam, ox, oz)));
        if (list.size() > MAX) list = list.subList(0, MAX);

        for (int i = SLOTS.size() - 1; i >= 0; i--) {
            if (!list.contains(SLOTS.get(i).cell)) {
                Slot s = SLOTS.remove(i);
                if (s.buffer != null) s.buffer.close();
            }
        }

        projection = Projection.extendFar(projection, 12000.0f);
        float far = Projection.far(projection);
        long tick = (long) (time / REBUILD);
        boolean builtOne = false;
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
                // не більше однієї перебудови за кадр, щоб не було стрибків часу кадру
                rebuild(slot, c, time);
                slot.built = tick;
                builtOne = true;
            }
            if (!slot.has) continue;

            float amp = c.amp(time);
            double dx = c.cx + ox - cam.x;
            double dz = c.cz + oz - cam.z;
            float dist = (float) Math.sqrt(dx * dx + dz * dz);
            float k = Projection.cellScale(far, dist, c);

            // спалах блискавки підсвічує саму суперкомірку
            float glow = 1.0f + 1.0f * c.flash;
            RenderSystem.setShaderColor(Math.min(1.7f, shadeR * glow), Math.min(1.7f, shadeG * glow),
                    Math.min(1.7f, shadeB * glow), Math.min(1.0f, c.vis(time)));
            Matrix4f mv = new Matrix4f(modelView);
            mv.scale(k, k, k);
            mv.translate((float) dx, (float) (cloudBase - c.drop() - cam.y), (float) dz);
            slot.buffer.bind();
            slot.buffer.drawWithShader(mv, projection, RenderSystem.getShader());
            VertexBuffer.unbind();
        }
    }

    private static double dist2(Storms.Cell c, Vec3 cam, double ox, double oz) {
        double dx = c.cx + ox - cam.x;
        double dz = c.cz + oz - cam.z;
        return dx * dx + dz * dz;
    }

    /** Висота низу хмари на відстані ar від центру вздовж колонки j: перетин радіуса з рядами сітки. */
    private static float undersideY(float[] px, float[] py, float[] pz, int cols, int j, float ar) {
        int maxRow = (int) (NR * 0.35f);
        float prev = 0.0f;
        for (int i = 0; i < maxRow; i++) {
            int a = i * cols + j;
            int b = a + cols;
            float r0 = (float) Math.sqrt(px[a] * px[a] + pz[a] * pz[a]);
            float r1 = (float) Math.sqrt(px[b] * px[b] + pz[b] * pz[b]);
            if (r1 < r0) break;
            if (ar >= r0 && ar <= r1) {
                float t = r1 - r0 < 1.0e-3f ? 0.0f : (ar - r0) / (r1 - r0);
                return Mth.lerp(t, py[a], py[b]);
            }
        }
        return Float.NaN;
    }

    private static float rnd(int i, int salt) {
        int h = i * 374761393 + salt * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    /**
     * Фланговий ряд башт: невеликі купчасті вежі сходинками, що зменшуються від ядра до тилу
     * (як лінія башт на південно-західному фланзі справжньої суперкомірки).
     */
    private static void flankTowers(BufferBuilder bb, Storms.Cell c, float time, float R, float H, float wdx, float wdz) {
        final int ny = 10;
        final int na = 14;
        float gr = c.grow(time);
        if (gr < 0.3f) return;
        float k0 = Storms.smooth01((gr - 0.3f) / 0.5f);
        int n = 7;
        float[] px = new float[(ny + 1) * na];
        float[] py = new float[(ny + 1) * na];
        float[] pz = new float[(ny + 1) * na];
        int[] cl = new int[(ny + 1) * na];
        // фланг: праворуч від напрямку руху (за вітром), ряд іде по дузі в тил
        for (int k = 0; k < n; k++) {
            float f = (k + 0.3f + 0.4f * rnd(k, c.id)) / n;
            float ang = (float) Math.atan2(wdz, wdx) + Mth.PI * (0.55f + 0.85f * f);
            float dist = R * (0.80f + 0.45f * f);
            float hgt = H * (0.30f - 0.20f * f) * (0.75f + 0.5f * rnd(k, c.id + 5)) * k0;
            float rad = R * (0.14f - 0.05f * f) * (0.8f + 0.4f * rnd(k, c.id + 9)) * (0.5f + 0.5f * k0);
            float cx = dist * (float) Math.cos(ang);
            float cz = dist * (float) Math.sin(ang);
            float y0 = 0.0f;
            for (int r = 0; r <= ny; r++) {
                float t = (float) r / ny;
                float env = (float) Math.pow(Math.max(0.0f, 1.0f - Math.pow(t, 2.4f)), 0.5f);
                env *= 0.82f + 0.18f * (float) Math.sin(t * 24.0f + k * 2.0f);
                env *= (float) Math.sqrt(Storms.smooth01(t / 0.16f));   // закруглене дно: башта не "відкрита" знизу
                for (int a = 0; a < na; a++) {
                    float aa = a * (Mth.TWO_PI / na);
                    float ca = (float) Math.cos(aa);
                    float sa = (float) Math.sin(aa);
                    float b1 = CloudRenderer.billow(CloudRenderer.noise3(ca * 1.6f + k * 4.1f, sa * 1.6f + t * 4.5f, time * 0.0006f, 170 + (c.id & 7)));
                    float rr = rad * env * (0.70f + 0.40f * b1);
                    int idx = r * na + a;
                    px[idx] = cx + ca * rr + wdx * 0.25f * hgt * t * t;
                    py[idx] = y0 + t * hgt;
                    pz[idx] = cz + sa * rr + wdz * 0.25f * hgt * t * t;
                    float dotl = ca * LX + sa * LZ;
                    float light = Mth.clamp(0.5f + 0.5f * (0.7f * dotl * (1.0f - 0.5f * t) + LY * (0.3f + 0.7f * t)), 0.0f, 1.0f);
                    float tone = (0.40f + 0.44f * light) * (0.82f + 0.2f * t) * (0.78f + 0.22f * b1);
                    cl[idx] = CloudRenderer.color(Mth.clamp(tone, 0.12f, 0.92f), 1.0f);
                }
            }
            for (int r = 0; r < ny; r++) {
                for (int a = 0; a < na; a++) {
                    int a1 = (a + 1) % na;
                    int i0 = r * na + a;
                    int i1 = r * na + a1;
                    int i2 = (r + 1) * na + a1;
                    int i3 = (r + 1) * na + a;
                    bb.addVertex(px[i0], py[i0], pz[i0]).setColor(cl[i0]);
                    bb.addVertex(px[i1], py[i1], pz[i1]).setColor(cl[i1]);
                    bb.addVertex(px[i2], py[i2], pz[i2]).setColor(cl[i2]);
                    bb.addVertex(px[i3], py[i3], pz[i3]).setColor(cl[i3]);
                }
            }
        }
    }

    private static void rebuild(Slot slot, Storms.Cell c, float time) {
        float R = c.curRadius(time);
        float H = towerHeight(c, time);
        int seed = c.id & 15;
        double vx = Wind.velX();
        double vz = Wind.velZ();
        double len = Math.sqrt(vx * vx + vz * vz);
        float wdx = len > 1.0e-6 ? (float) (vx / len) : 1.0f;
        float wdz = len > 1.0e-6 ? (float) (vz / len) : 0.0f;

        float wallBest = 1.0e30f;
        float wallLow = 0.0f;
        int rows = NR + 1;
        int cols = NA + 1;
        float[] px = new float[rows * cols];
        float[] py = new float[rows * cols];
        float[] pz = new float[rows * cols];
        int[] col = new int[rows * cols];
        float[] pr = new float[4];

        float hookK = HookShape.develop(c, time);
        float hookX = 0.0f;
        float hookZ = 0.0f;
        if (hookK > 0.0f) {
            float hdx = c.torX(time) - c.cx;
            float hdz = c.torZ(time) - c.cz;
            float hl = (float) Math.sqrt(hdx * hdx + hdz * hdz);
            if (hl > 1.0f) {
                hookX = hdx / hl;
                hookZ = hdz / hl;
            } else {
                hookK = 0.0f;
            }
        }
        for (int i = 0; i < rows; i++) {
            float s = (float) i / NR;
            profile(s, pr);
            float yf = Mth.clamp(pr[1], 0.0f, 1.0f);
            float tilt = yf * yf * 0.45f * R;
            // нормаль профілю в площині (радіус, висота): (dy, -dr) нормалізована
            float nr = pr[3] * H;
            float ny = -pr[2] * R;
            float nl = Mth.sqrt(nr * nr + ny * ny);
            if (nl > 1.0e-4f) {
                nr /= nl;
                ny /= nl;
            } else {
                nr = 0.0f;
                ny = 1.0f;
            }
            if (i == 0) {
                nr = 0.0f;
                ny = -1.0f;
            } else if (i == NR) {
                nr = 0.0f;
                ny = 1.0f;
            }
            for (int j = 0; j < cols; j++) {
                float ang = (j % NA) * (Mth.TWO_PI / NA);
                float ca = (float) Math.cos(ang);
                float sa = (float) Math.sin(ang);
                float mult = shape(s, ang, yf, time, seed);
                if (hookK > 0.0f) {
                    float cosA = Math.max(0.0f, ca * hookX + sa * hookZ);
                    mult *= 1.0f + 0.18f * hookK * cosA * cosA;   // хмара плавно тягнеться в бік торнадо
                }
                float mid = lumpMid;
                float fine = lumpFine;
                float rr = pr[0] * R * mult;
                int idx = i * cols + j;
                px[idx] = rr * ca + wdx * tilt;
                py[idx] = pr[1] * H;
                pz[idx] = rr * sa + wdz * tilt;

                // низ не диск: звисаючі "мішки" (мамматуси), радіальні смуги і опущена стіна-хмара
                float baseW = 1.0f - Storms.smooth01(s / 0.24f);
                float pouch = 0.0f;
                if (baseW > 0.0f) {
                    float lx = px[idx];
                    float lz = pz[idx];
                    float rs = c.rotAngle(time) * 0.5f * (1.0f - Storms.smooth01((float) Math.sqrt(lx * lx + lz * lz) / (0.55f * R)));
                    if (rs != 0.0f) {
                        float cr = (float) Math.cos(rs);
                        float sr = (float) Math.sin(rs);
                        float tx = lx * cr - lz * sr;
                        lz = lx * sr + lz * cr;
                        lx = tx;
                    }
                    float pn = CloudRenderer.noise3(lx * 0.012f + seed * 3.1f, lz * 0.012f, time * 0.00018f, 95);
                    float pn2 = CloudRenderer.noise3(lx * 0.031f, lz * 0.031f + seed, time * 0.0003f, 96);
                    pouch = Storms.smooth01((pn - 0.48f) / 0.28f);
                    float wcx = (float) Math.cos(c.ph2) * 0.35f * R;
                    float wcz = (float) Math.sin(c.ph2) * 0.35f * R;
                    if (c.tor) {
                        // стіна-хмара йде за торнадо, а не стоїть на місці
                        wcx = c.torX(time) - c.cx;
                        wcz = c.torZ(time) - c.cz;
                    }
                    float ux = px[idx] - wcx;
                    float uz = pz[idx] - wcz;
                    float wd = (ux * ux + uz * uz) / (0.22f * R * 0.22f * R);
                    float wallDip = 70.0f * (float) Math.exp(-wd) * (0.4f + 0.6f * c.grow(time));
                    float calm = 1.0f;
                    if (c.tor) {
                        // під диском низ хмари гладкий, щоб диск сидів рівно на ній
                        float rr2 = (ux * ux + uz * uz) / (200.0f * 200.0f);
                        calm = 1.0f - c.rot(time) * (float) Math.exp(-rr2);
                    }
                    py[idx] -= baseW * ((pouch * 42.0f + pn2 * 14.0f) * calm * (0.3f + 0.7f * c.grow(time)) + wallDip);
                    if (c.tor && baseW > 0.5f) {
                        float dd = ux * ux + uz * uz;
                        if (dd < wallBest) {
                            wallBest = dd;
                            wallLow = py[idx];
                        }
                    }
                    pouch = Mth.clamp(pouch + wallDip / 90.0f, 0.0f, 1.0f) * baseW;
                }

                // світло: напрямок нормалі до сонця, опуклості світліші, западини темніші
                float dot = nr * ca * LX + ny * LY + nr * sa * LZ;
                float light = Mth.clamp(0.5f + 0.5f * dot, 0.0f, 1.0f);
                float lump = 0.50f + 0.52f * mid + 0.30f * (fine - 0.78f);
                float tone = (0.42f + 0.40f * light) * lump + 0.10f * yf;
                // низ і "стіна" темні, верх башти й ковадла світліші, але все темніше за звичайні хмари
                if (yf < 0.12f) tone *= 0.82f;
                tone *= 1.0f - 0.30f * pouch + 0.05f * (float) Math.sin(ang * 11.0f + s * 9.0f);
                col[idx] = CloudRenderer.color(Mth.clamp(tone, 0.12f, 0.92f), 1.0f);
            }
        }

        if (c.tor) {
            float ax = c.torX(time) - c.cx;
            float az = c.torZ(time) - c.cz;
            float ar = (float) Math.sqrt(ax * ax + az * az);
            float aa = (float) Math.atan2(az, ax);
            if (aa < 0.0f) aa += Mth.TWO_PI;
            float fj = aa / Mth.TWO_PI * NA;
            int j0 = Math.min(NA - 1, (int) fj);
            float fw = fj - j0;
            float y0 = undersideY(px, py, pz, cols, j0, ar);
            float y1 = undersideY(px, py, pz, cols, j0 + 1, ar);
            float yy = (Float.isNaN(y0) || Float.isNaN(y1)) ? wallLow : Mth.lerp(fw, y0, y1);
            WALL_Y.put(c.id, Float.valueOf(cloudBaseNow - c.drop() + yy));
        }
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i < NR; i++) {
            for (int j = 0; j < NA; j++) {
                int a = i * cols + j;
                int b = a + 1;
                int cc = a + cols + 1;
                int d = a + cols;
                bb.addVertex(px[a], py[a], pz[a]).setColor(col[a]);
                bb.addVertex(px[b], py[b], pz[b]).setColor(col[b]);
                bb.addVertex(px[cc], py[cc], pz[cc]).setColor(col[cc]);
                bb.addVertex(px[d], py[d], pz[d]).setColor(col[d]);
            }
        }
        flankTowers(bb, c, time, R, H, wdx, wdz);
        MeshData mesh = bb.build();
        if (mesh == null) {
            slot.has = false;
            return;
        }
        if (slot.buffer == null) {
            slot.buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        }
        slot.buffer.bind();
        slot.buffer.upload(mesh);
        VertexBuffer.unbind();
        slot.has = true;
    }
}
