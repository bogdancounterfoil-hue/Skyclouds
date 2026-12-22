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
 * Обрійний шар: дуже далекі хмари (кілька кілометрів) однією поверхнею з прозорістю, без стінок і
 * об'єму. Знизу далекі хмари виглядають саме так, тож цього досить, а коштує це мало.
 * Малюється стисненим до камери, щоб не обрізатися дальньою площиною, і без запису глибини.
 *
 * Перебудова йде частинами протягом кількох кадрів (по кілька рядків сітки за кадр), тому
 * не дає підвисань. Далекі хмари мають контрастніше затінення й різкіші краї, ніж раніше,
 * і блякнуть до обрію, як у повітряній перспективі.
 */
final class HorizonRenderer {
    private static final int REBUILD_TICKS = 600;
    private static final int FRAMES = 14;        // за скільки кадрів будується меш

    private static VertexBuffer buffer;      // низ
    private static VertexBuffer topBuffer;   // верх із баштами
    private static boolean has;
    private static int bAx = Integer.MIN_VALUE;
    private static int bAz = Integer.MIN_VALUE;
    private static int bStep = -1;
    private static int bRc = -1;
    private static int bInner = -1;
    private static double bCov = -1;
    private static long bSlot = Long.MIN_VALUE;
    private static double bWx;
    private static double bWz;

    // задача, що будується
    private static boolean building;
    private static int jAx;
    private static int jAz;
    private static int jStep;
    private static int jRc;
    private static int jInner;
    private static double jCov;
    private static long jSlot;
    private static double jWx;
    private static double jWz;
    private static long jTime;
    private static int jRow;
    private static float[] jAlpha;
    private static float[] jShade;
    private static float[] jY;

    private HorizonRenderer() {}

    static boolean has() {
        return has;
    }

    static void clear() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        if (topBuffer != null) {
            topBuffer.close();
            topBuffer = null;
        }
        has = false;
        building = false;
        bAx = Integer.MIN_VALUE;
        bRc = -1;
    }

    /** Повертає true, якщо цього кадру була робота над мешем (щоб не будувати щось важке ще й тут). */
    static boolean update(Vec3 cam, double wx, double wz, long gameTime, int horizon, int inner, double coverage,
                          int cloudBase) {
        if (horizon <= 0 || horizon <= inner + 200) {
            clear();
            return false;
        }
        if (building) {
            advance();
            return true;
        }
        int step = Math.max(80, horizon / 75);
        int rc = horizon / step;
        int snap = step * 4;
        int ax = Math.floorDiv(Mth.floor(cam.x), snap) * snap;
        int az = Math.floorDiv(Mth.floor(cam.z), snap) * snap;
        long slot = gameTime / REBUILD_TICKS;
        int innerQ = inner / 50 * 50;
        if (has && ax == bAx && az == bAz && step == bStep && rc == bRc && innerQ == bInner && coverage == bCov
                && slot == bSlot) {
            return false;
        }
        int size = 2 * rc + 1;
        jAx = ax;
        jAz = az;
        jStep = step;
        jRc = rc;
        jInner = innerQ;
        jCov = coverage;
        jSlot = slot;
        jWx = wx;
        jWz = wz;
        jTime = gameTime;
        jRow = 0;
        if (jAlpha == null || jAlpha.length != size * size) {
            jAlpha = new float[size * size];
            jShade = new float[size * size];
            jY = new float[size * size];
        }
        building = true;
        advance();
        return true;
    }

    private static void advance() {
        int size = 2 * jRc + 1;
        int rows = Math.max(4, size / FRAMES + 1);
        int end = Math.min(size, jRow + rows);
        float base = 1.0f - (float) jCov;
        float time = (float) jTime;
        float radius = jRc * (float) jStep;
        float ramp = Math.max(1.0f, 0.2f * (radius - jInner));

        for (int i = jRow; i < end; i++) {
            float lx = (i - jRc) * (float) jStep;
            for (int j = 0; j < size; j++) {
                float lz = (j - jRc) * (float) jStep;
                int idx = i * size + j;
                float dist = Mth.sqrt(lx * lx + lz * lz);
                if (dist > radius || dist < jInner - 1.0f) {
                    jAlpha[idx] = 0.0f;
                    jShade[idx] = 0.8f;
                    jY[idx] = 0.0f;
                    continue;
                }
                float xs = (float) (jAx + lx - jWx);
                float zs = (float) (jAz + lz - jWz);
                float s = Storms.intensity(xs, zs, time);
                float d = CloudRenderer.density(xs, zs, time, 64, s);
                float t = Mth.clamp((d - base) / 0.20f, 0.0f, 1.0f);
                float a = Storms.smooth01(Mth.clamp(t * 1.3f, 0.0f, 1.0f));
                a *= Storms.smooth01((dist - jInner) / ramp);
                a *= 1.0f - Storms.smooth01((dist - radius * 0.82f) / (radius * 0.18f));
                jAlpha[idx] = a * 0.92f;

                // контрастне затінення: великі "плями" світла й тіні, шторм темний
                float lump = CloudRenderer.noise3(xs * 0.0045f, zs * 0.0045f, time * 0.0003f, 31);
                float shade = 0.92f - 0.30f * t - 0.34f * Math.min(1.0f, s) + (lump - 0.5f) * 0.34f;
                // повітряна перспектива: далеке блякне до світлого
                float haze = 0.35f * (dist / radius);
                shade = shade + (0.90f - shade) * haze;
                shade = Mth.clamp(shade, 0.15f, 1.0f);
                jShade[idx] = shade;
                // башти: на обрії хмари високі (сотні блоків), тож видно силует, а не плаский настил
                float tower = CloudRenderer.noise3(xs * 0.0016f, zs * 0.0016f, time * 0.00025f, 41);
                float fine = CloudRenderer.noise3(xs * 0.006f, zs * 0.006f, time * 0.0005f, 42);
                float bl = CloudRenderer.billow(CloudRenderer.noise3(xs * 0.0035f, zs * 0.0035f, time * 0.0003f, 43));
                float tall = 50.0f + 230.0f * tower * tower * (0.55f + 0.45f * fine) * (0.55f + 0.45f * bl);
                jY[idx] = a * tall * (0.35f + 0.65f * Math.min(1.0f, dist / radius)) + 3.0f * a;
            }
        }
        jRow = end;
        if (jRow >= size) {
            finish();
            building = false;
        }
    }

    private static void finish() {
        int size = 2 * jRc + 1;
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        BufferBuilder tb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int[] belly = new int[size * size];
        int[] top = new int[size * size];
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                int idx = i * size + j;
                int iL = i > 0 ? idx - size : idx;
                int iR = i < size - 1 ? idx + size : idx;
                int jL = j > 0 ? idx - 1 : idx;
                int jR = j < size - 1 ? idx + 1 : idx;
                float gx = (jY[iR] - jY[iL]) / (2.0f * jStep);
                float gz = (jY[jR] - jY[jL]) / (2.0f * jStep);
                float inv = 1.0f / Mth.sqrt(gx * gx + 1.0f + gz * gz);
                float lit = Mth.clamp((0.892f - gx * 0.367f - gz * 0.262f) * inv, 0.0f, 1.0f);
                float sh = jShade[idx];
                top[idx] = CloudRenderer.color(Math.min(0.88f, sh * (0.62f + 0.30f * lit)), jAlpha[idx]);
                belly[idx] = CloudRenderer.color(sh * 0.80f, jAlpha[idx]);
            }
        }
        for (int i = 0; i < size - 1; i++) {
            float x0 = (i - jRc) * (float) jStep;
            float x1 = x0 + jStep;
            for (int j = 0; j < size - 1; j++) {
                int a = i * size + j;
                int b = a + size;
                int c = b + 1;
                int d = a + 1;
                if (jAlpha[a] < 0.02f && jAlpha[b] < 0.02f && jAlpha[c] < 0.02f && jAlpha[d] < 0.02f) continue;
                float z0 = (j - jRc) * (float) jStep;
                float z1 = z0 + jStep;
                tb.addVertex(x0, jY[a], z0).setColor(top[a]);
                tb.addVertex(x1, jY[b], z0).setColor(top[b]);
                tb.addVertex(x1, jY[c], z1).setColor(top[c]);
                tb.addVertex(x0, jY[d], z1).setColor(top[d]);
                bb.addVertex(x0, -0.12f * jY[a], z0).setColor(belly[a]);
                bb.addVertex(x1, -0.12f * jY[b], z0).setColor(belly[b]);
                bb.addVertex(x1, -0.12f * jY[c], z1).setColor(belly[c]);
                bb.addVertex(x0, -0.12f * jY[d], z1).setColor(belly[d]);
            }
        }
        MeshData mesh = bb.build();
        MeshData topMesh = tb.build();
        if (mesh == null || topMesh == null) {
            has = false;
        } else {
            if (buffer == null) {
                buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            }
            buffer.bind();
            buffer.upload(mesh);
            VertexBuffer.unbind();
            if (topBuffer == null) {
                topBuffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            }
            topBuffer.bind();
            topBuffer.upload(topMesh);
            VertexBuffer.unbind();
            has = true;
        }
        bAx = jAx;
        bAz = jAz;
        bStep = jStep;
        bRc = jRc;
        bInner = jInner;
        bCov = jCov;
        bSlot = jSlot;
        bWx = jWx;
        bWz = jWz;
    }

    static void draw(Vec3 cam, double wx, double wz, int cloudBase, Matrix4f modelView, Matrix4f projection) {
        if (!has || buffer == null) return;
        float far = Projection.far(projection);
        float k = Projection.scaleFor(far, bRc * bStep * 1.05f + 200.0f);
        Matrix4f mv = new Matrix4f(modelView);
        mv.scale(k, k, k);
        mv.translate((float) (bAx + (wx - bWx) - cam.x), (float) (cloudBase - cam.y),
                (float) (bAz + (wz - bWz) - cam.z));
        boolean below = cam.y < cloudBase;
        if (below && topBuffer != null) drawBuf(topBuffer, mv, projection);
        drawBuf(buffer, mv, projection);
        if (!below && topBuffer != null) drawBuf(topBuffer, mv, projection);
    }

    private static void drawBuf(VertexBuffer b, Matrix4f mv, Matrix4f projection) {
        b.bind();
        b.drawWithShader(mv, projection, RenderSystem.getShader());
        VertexBuffer.unbind();
    }
}
