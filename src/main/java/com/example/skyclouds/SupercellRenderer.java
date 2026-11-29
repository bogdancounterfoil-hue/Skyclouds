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
 * широкий плаский низ з опущеною "стіною", звужена башта висхідного потоку, що росте вгору,
 * і розпластане ковадло нагорі, зсунуте за вітром. Контур хвилястий (шум за кутом і висотою),
 * а на башті є спіральні смуги, як у фотографій суперкомірок.
 *
 * Це один невеликий меш (близько 1400 чотирикутників) на хмару, що перебудовується раз на кілька тіків,
 * тому коштує дешево.
 */
final class SupercellRenderer {
    static final float TOWER = 180.0f;   // висота башти при повному розвитку, блоків
    private static final int NR = 26;    // кільця по висоті
    private static final int NA = 56;    // сегменти по колу
    private static final int REBUILD = 5;
    private static final int MAX = 4;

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

    /** Хвилястість краю: множник радіуса. Смуги закручені, тому хмара виглядає такою, що обертається. */
    private static float wobble(float s, float ang, float time, int seed) {
        float n = CloudRenderer.noise3((float) Math.cos(ang) * 2.2f + s * 3.1f,
                (float) Math.sin(ang) * 2.2f + s * 2.3f, time * 0.0007f, 60 + seed);
        float band = 0.045f * (float) Math.sin(s * 40.0f + ang * 1.5f + time * 0.0025f);
        return 1.0f + (n - 0.5f) * 0.38f + band;
    }

    /** Висота башти для даного моменту (росте під час формування). */
    static float towerHeight(Storms.Cell c, float time) {
        return TOWER * (0.25f + 0.75f * c.grow(time));
    }

    /**
     * Точка на поверхні хмари в локальних координатах (відносно центру клітини, y від низу хмар).
     * Використовують і меш, і блискавки, щоб розряди повзли по самій хмарі.
     */
    static void hull(Storms.Cell c, float time, float s, float ang, float margin, float[] out) {
        float R = c.curRadius(time);
        float H = towerHeight(c, time);
        profile(s, TMP);
        float mult = wobble(s, ang, time, c.id & 15);
        float rr = TMP[0] * R * mult * margin;
        float yf = Mth.clamp(TMP[1], 0.0f, 1.0f);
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

    static void render(Vec3 cam, float partial, float time, int cloudBase, float shadeR, float shadeG,
                       float shadeB, Matrix4f modelView, Matrix4f projection) {
        // вибираємо найближчі суперкомірки
        List<Storms.Cell> list = new ArrayList<>();
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (c.sup && c.amp(time) > 0.01f) list.add(c);
        }
        if (list.isEmpty()) {
            if (!SLOTS.isEmpty()) clear();
            return;
        }
        double ox = Wind.x(partial);
        double oz = Wind.z(partial);
        list.sort((a, b) -> Double.compare(dist2(a, cam, ox, oz), dist2(b, cam, ox, oz)));
        if (list.size() > MAX) list = list.subList(0, MAX);

        // прибираємо слоти шторму, що зник
        for (int i = SLOTS.size() - 1; i >= 0; i--) {
            if (!list.contains(SLOTS.get(i).cell)) {
                Slot s = SLOTS.remove(i);
                if (s.buffer != null) s.buffer.close();
            }
        }

        float far = Projection.far(projection);
        long tick = (long) (time / REBUILD);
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
            if (slot.built != tick) {
                // не більше однієї перебудови за кадр, щоб не було стрибків часу кадру
                rebuild(slot, c, time);
                slot.built = tick;
            }
            if (!slot.has) continue;

            float amp = c.amp(time);
            double dx = c.cx + ox - cam.x;
            double dz = c.cz + oz - cam.z;
            float dist = (float) Math.sqrt(dx * dx + dz * dz);
            float extent = dist + 1.4f * c.curRadius(time) + towerHeight(c, time);
            float k = Projection.scaleFor(far, extent);

            float glow = 1.0f + 0.9f * c.flash;
            RenderSystem.setShaderColor(Math.min(1.6f, shadeR * glow), Math.min(1.6f, shadeG * glow),
                    Math.min(1.6f, shadeB * glow), Math.min(1.0f, amp * 4.0f));
            Matrix4f mv = new Matrix4f(modelView);
            mv.scale(k, k, k);
            mv.translate((float) dx, (float) (cloudBase - cam.y), (float) dz);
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

    private static void rebuild(Slot slot, Storms.Cell c, float time) {
        float R = c.curRadius(time);
        float H = towerHeight(c, time);
        int seed = c.id & 15;
        double vx = Wind.velX();
        double vz = Wind.velZ();
        double len = Math.sqrt(vx * vx + vz * vz);
        float wdx = len > 1.0e-6 ? (float) (vx / len) : 1.0f;
        float wdz = len > 1.0e-6 ? (float) (vz / len) : 0.0f;

        // вершини сітки (NR+1) x (NA+1): позиція й колір
        int rows = NR + 1;
        int cols = NA + 1;
        float[] px = new float[rows * cols];
        float[] py = new float[rows * cols];
        float[] pz = new float[rows * cols];
        int[] col = new int[rows * cols];
        float[] pr = new float[4];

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
            float height = 0.50f + 0.50f * Mth.clamp(yf + 0.1f, 0.0f, 1.0f);
            for (int j = 0; j < cols; j++) {
                float ang = (j % NA) * (Mth.TWO_PI / NA);
                float ca = (float) Math.cos(ang);
                float sa = (float) Math.sin(ang);
                float n = CloudRenderer.noise3(ca * 2.2f + s * 3.1f, sa * 2.2f + s * 2.3f, time * 0.0007f, 60 + seed);
                float mult = 1.0f + (n - 0.5f) * 0.38f + 0.045f * (float) Math.sin(s * 40.0f + ang * 1.5f + time * 0.0025f);
                float rr = pr[0] * R * mult;
                int idx = i * cols + j;
                px[idx] = rr * ca + wdx * tilt;
                py[idx] = pr[1] * H;
                pz[idx] = rr * sa + wdz * tilt;

                float dot = nr * ca * LX + ny * LY + nr * sa * LZ;
                float lit = 0.50f + 0.50f * Mth.clamp(dot, 0.0f, 1.0f);
                // опуклості ловлять світло, западини темніші
                float shade = lit * height * (0.80f + 0.35f * n);
                col[idx] = CloudRenderer.color(Mth.clamp(shade, 0.0f, 1.0f), 1.0f);
            }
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
