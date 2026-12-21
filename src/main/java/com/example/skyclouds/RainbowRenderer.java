package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Райдуга. З'являється, коли сонце низько (до ~38 над обрієм), дощ іде у протилежній від сонця стороні, а над
 * нами й навколо сонця дощу й хмар уже немає. Дуга лежить на колі 42 навколо точки, протилежної сонцю
 * (як у житті), семи смугами від червоної (зовні) до фіолетової (всередині).
 */
final class RainbowRenderer {
    private static final float[][] COL = {
            {1.00f, 0.15f, 0.10f}, {1.00f, 0.55f, 0.10f}, {1.00f, 0.95f, 0.20f}, {0.20f, 0.85f, 0.30f},
            {0.20f, 0.80f, 0.95f}, {0.25f, 0.35f, 1.00f}, {0.55f, 0.20f, 0.85f}};
    private static final int SEG = 96;
    private static final float BAND = (float) Math.toRadians(0.55);
    private static final float OUTER = (float) Math.toRadians(43.0);
    private static VertexBuffer buffer;
    private static float cur;

    private RainbowRenderer() {}

    static void clear() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        cur = 0.0f;
    }

    private static int argb(float r, float g, float b, float a) {
        int ia = Mth.clamp((int) (a * 255.0f), 0, 255);
        int ir = Mth.clamp((int) (r * 255.0f), 0, 255);
        int ig = Mth.clamp((int) (g * 255.0f), 0, 255);
        int ib = Mth.clamp((int) (b * 255.0f), 0, 255);
        return (ia << 24) | (ir << 16) | (ig << 8) | ib;
    }

    /** Наскільки райдузі зараз пора 0..1 (сонце, дощ навпроти, чисте небо). */
    private static float target(ClientLevel level, Vec3 cam, float partial, float time, double sunY, double sinT) {
        if (sunY < 0.05 || sunY > 0.62) return 0.0f;
        double elev = Mth.clamp((float) ((sunY - 0.05) / 0.10), 0.0f, 1.0f)
                * (1.0 - Mth.clamp((float) ((sunY - 0.50) / 0.12), 0.0f, 1.0f));
        if (Seasons.snowing(Seasons.gameTime) || SandStorm.fog > 0.05f) return 0.0f;
        double ox = Wind.offsetX((long) time);
        double oz = Wind.offsetZ((long) time);
        float px = (float) (cam.x - ox);
        float pz = (float) (cam.z - oz);
        float own = Storms.rainIntensity(px, pz, time);
        if (own > 0.3f) return 0.0f;
        // дощ у стороні, протилежній сонцю (вісь x: сонце на сході або заході)
        float side = sinT >= 0.0 ? 1.0f : -1.0f;
        float rain = 0.0f;
        float sunCloud = Storms.intensity(px, pz, time);
        for (int i = 0; i < 3; i++) {
            float d = 600.0f + 900.0f * i;
            rain = Math.max(rain, Storms.rainIntensity(px + side * d, pz, time));
            sunCloud = Math.max(sunCloud, Storms.intensity(px - side * (250.0f + 500.0f * i), pz, time));
        }
        float v = Storms.smooth01(rain / 0.45f) * (1.0f - Storms.smooth01(own / 0.3f))
                * (1.0f - Storms.smooth01(sunCloud / 0.5f)) * (float) elev;
        return v;
    }

    static void render(ClientLevel level, Vec3 cam, float partial, float time, Matrix4f mv, Matrix4f proj) {
        double th = level.getTimeOfDay(partial) * Mth.TWO_PI;
        double cosT = Math.cos(th);
        double sinT = Math.sin(th);
        float t = target(level, cam, partial, time, cosT, sinT);
        cur += (t - cur) * 0.03f;
        if (cur < 0.01f) {
            if (t <= 0.0f && buffer != null) clear();
            return;
        }
        float far = Projection.far(proj);
        float R = Math.min(far * 0.92f, 700.0f);
        // точка, протилежна сонцю, і базис кола
        double ax = sinT;
        double ay = -cosT;
        double ux = 0.0;
        double uz = 1.0;
        double vx = ay;
        double vy = -ax;
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int quads = 0;
        for (int band = 0; band < 7; band++) {
            double a0 = OUTER - band * BAND;
            double a1 = a0 - BAND;
            int col = 0;
            for (int s = 0; s < SEG; s++) {
                double f0 = s * (Math.PI * 2.0 / SEG);
                double f1 = (s + 1) * (Math.PI * 2.0 / SEG);
                float[] p0 = pt(ax, ay, vx, vy, ux, uz, a0, f0, R);
                float[] p1 = pt(ax, ay, vx, vy, ux, uz, a0, f1, R);
                float[] p2 = pt(ax, ay, vx, vy, ux, uz, a1, f1, R);
                float[] p3 = pt(ax, ay, vx, vy, ux, uz, a1, f0, R);
                if (p0[1] < -0.04f * R && p3[1] < -0.04f * R && p1[1] < -0.04f * R && p2[1] < -0.04f * R) continue;
                float e0 = edge(p0[1] / R);
                float e1 = edge(p1[1] / R);
                float[] c = COL[band];
                float al = 0.30f * cur;
                int c0 = argb(c[0], c[1], c[2], al * e0);
                int c1 = argb(c[0], c[1], c[2], al * e1);
                bb.addVertex((float) p0[0], p0[1], p0[2]).setColor(c0);
                bb.addVertex((float) p1[0], p1[1], p1[2]).setColor(c1);
                bb.addVertex((float) p2[0], p2[1], p2[2]).setColor(c1);
                bb.addVertex((float) p3[0], p3[1], p3[2]).setColor(c0);
                quads++;
            }
        }
        if (quads == 0) return;
        MeshData mesh = bb.build();
        if (mesh == null) return;
        if (buffer == null) buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, proj, RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.depthMask(true);
    }

    /** Плавне згасання біля обрію. */
    private static float edge(float y) {
        return Storms.smooth01((y + 0.03f) / 0.09f);
    }

    /** Точка на колі: A cos(a) + (u cos f + v sin f) sin(a); u=(0,0,1), v=(vx,vy,0). Повертає (x, y, z) відносно камери. */
    private static float[] pt(double ax, double ay, double vx, double vy, double ux, double uz,
                              double a, double f, float R) {
        double ca = Math.cos(a);
        double sa = Math.sin(a);
        double cf = Math.cos(f);
        double sf = Math.sin(f);
        double x = ax * ca + (ux * cf + vx * sf) * sa;
        double y = ay * ca + (vy * sf) * sa;
        double z = (uz * cf) * sa;
        return new float[]{(float) (x * R), (float) (y * R), (float) (z * R)};
    }
}
