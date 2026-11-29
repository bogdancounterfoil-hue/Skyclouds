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
 * Обрійний шар: дуже далекі хмари (кілька кілометрів) однією м'якою поверхнею з прозорістю,
 * без стінок і об'єму. Знизу далекі хмари виглядають саме так, тож цього досить, а коштує це мало:
 * сітка груба, перебудова раз на 30 секунд. Малюється стисненим до камери, щоб не обрізатися
 * дальньою площиною, і без запису глибини, тож не заважає ближчим шарам.
 */
final class HorizonRenderer {
    private static final int REBUILD_TICKS = 600;

    private static VertexBuffer buffer;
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

    private HorizonRenderer() {}

    static boolean has() {
        return has;
    }

    static void clear() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        has = false;
        bAx = Integer.MIN_VALUE;
        bRc = -1;
    }

    /** Повертає true, якщо перебудував меш (щоб викликач не перебудовував щось ще в цьому кадрі). */
    static boolean update(Vec3 cam, double wx, double wz, long gameTime, int horizon, int inner, double coverage,
                          int cloudBase) {
        if (horizon <= 0 || horizon <= inner + 200) {
            clear();
            return false;
        }
        int step = Math.max(64, horizon / 48);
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
        rebuild(ax, az, step, rc, innerQ, wx, wz, (float) coverage, gameTime, cloudBase);
        bAx = ax;
        bAz = az;
        bStep = step;
        bRc = rc;
        bInner = innerQ;
        bCov = coverage;
        bSlot = slot;
        bWx = wx;
        bWz = wz;
        return true;
    }

    static void draw(Vec3 cam, double wx, double wz, int cloudBase, Matrix4f modelView, Matrix4f projection) {
        if (!has || buffer == null) return;
        float far = Projection.far(projection);
        float k = Projection.scaleFor(far, bRc * bStep * 1.05f + 200.0f);
        Matrix4f mv = new Matrix4f(modelView);
        mv.scale(k, k, k);
        mv.translate((float) (bAx + (wx - bWx) - cam.x), (float) (cloudBase - cam.y),
                (float) (bAz + (wz - bWz) - cam.z));
        buffer.bind();
        buffer.drawWithShader(mv, projection, RenderSystem.getShader());
        VertexBuffer.unbind();
    }

    private static void rebuild(int ax, int az, int step, int rc, int inner, double wx, double wz, float coverage,
                                long gameTime, int cloudBase) {
        int size = 2 * rc + 1;
        float base = 1.0f - coverage;
        float time = (float) gameTime;
        float radius = rc * (float) step;
        float ramp = Math.max(1.0f, 0.2f * (radius - inner));

        float[] alpha = new float[size * size];
        int[] color = new int[size * size];
        float[] yy = new float[size * size];

        for (int i = 0; i < size; i++) {
            float lx = (i - rc) * (float) step;
            for (int j = 0; j < size; j++) {
                float lz = (j - rc) * (float) step;
                int idx = i * size + j;
                float dist = Mth.sqrt(lx * lx + lz * lz);
                if (dist > radius || dist < inner - 1.0f) {
                    alpha[idx] = 0.0f;
                    color[idx] = CloudRenderer.color(0.8f, 0.0f);
                    continue;
                }
                float xs = (float) (ax + lx - wx);
                float zs = (float) (az + lz - wz);
                float s = Storms.intensity(xs, zs, time);
                float d = CloudRenderer.density(xs, zs, time, 64, s);
                float t = Mth.clamp((d - base) / 0.28f, 0.0f, 1.0f);
                float a = Storms.smooth01(t);
                a *= Storms.smooth01((dist - inner) / ramp);
                a *= 1.0f - Storms.smooth01((dist - radius * 0.8f) / (radius * 0.2f));
                alpha[idx] = a * 0.88f;
                // далекі хмари світліші й сірішають до обрію; шторм темніший
                float shade = 0.90f - 0.26f * t - 0.30f * Math.min(1.0f, s);
                shade = Mth.clamp(shade, 0.15f, 1.0f);
                color[idx] = CloudRenderer.color(shade, alpha[idx]);
                yy[idx] = 3.0f + 10.0f * a;
            }
        }

        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i < size - 1; i++) {
            float x0 = (i - rc) * (float) step;
            float x1 = x0 + step;
            for (int j = 0; j < size - 1; j++) {
                int a = i * size + j;
                int b = a + size;
                int c = b + 1;
                int d = a + 1;
                if (alpha[a] < 0.02f && alpha[b] < 0.02f && alpha[c] < 0.02f && alpha[d] < 0.02f) continue;
                float z0 = (j - rc) * (float) step;
                float z1 = z0 + step;
                bb.addVertex(x0, yy[a], z0).setColor(color[a]);
                bb.addVertex(x1, yy[b], z0).setColor(color[b]);
                bb.addVertex(x1, yy[c], z1).setColor(color[c]);
                bb.addVertex(x0, yy[d], z1).setColor(color[d]);
            }
        }
        MeshData mesh = bb.build();
        if (mesh == null) {
            has = false;
            return;
        }
        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        }
        buffer.bind();
        buffer.upload(mesh);
        VertexBuffer.unbind();
        has = true;
    }
}
