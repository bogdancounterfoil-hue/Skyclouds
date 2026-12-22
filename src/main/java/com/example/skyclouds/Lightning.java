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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Блискавки. Це не одна пряма лінія: розряд повзе поверхнею хмари вітками (у суперкомірки по самій
 * башті й ковадлу), а частина розрядів спускається до землі з відгалуженнями. Спалах підсвічує
 * хмару і стовпи дощу. Усе детерміноване: розряд визначається клітиною і часовим вікном, тому
 * не потребує збереження стану.
 */
final class Lightning {
    private static final int SLOT = 12;      // тіків у часовому вікні
    private static final int LIFE = 11;      // скільки тіків видно розряд
    private static final int MAXSEG = 220;

    private static final class Bolt {
        Storms.Cell cell;
        final float[] seg = new float[MAXSEG * 6];
        final float[] width = new float[MAXSEG];
        int n;
        float flash;
        boolean ground;       // розряд дістає землі
        float gx;             // де саме (відносно центру клітки)
        float gz;
    }

    private static final Map<Long, Bolt> CACHE = new HashMap<>();
    private static final List<Bolt> NOW = new ArrayList<>();
    private static VertexBuffer buffer;
    private static final java.util.HashSet<Long> HEARD = new java.util.HashSet<>();

    private static int rng;
    private static final float[] P = new float[3];

    private Lightning() {}

    static void clear() {
        CACHE.clear();
        NOW.clear();
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
    }

    /** Знаходить розряди, що видно зараз, і виставляє cell.flash. Викликати раз на кадр. */
    static void update(float time, int cloudBase, boolean enabled) {
        NOW.clear();
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            c.flash = 0.0f;
            if (!enabled) continue;
            float amp = c.amp(time);
            if (amp < 0.35f || c.rate <= 0.0f) continue;
            long slot1 = (long) Math.floor(time / SLOT);
            for (long slot = slot1 - 1; slot <= slot1; slot++) {
                float roll = hash(c.id, slot, 1);
                if (roll > c.rate * amp) continue;
                float start = (slot + hash(c.id, slot, 2)) * SLOT;
                float age = time - start;
                if (age < 0.0f || age >= LIFE) continue;
                float f = pulse(age);
                if (f <= 0.0f) continue;
                long key = ((long) c.id << 24) ^ slot;
                Bolt b = CACHE.get(key);
                if (b == null) {
                    if (CACHE.size() > 48) CACHE.clear();
                    b = generate(c, slot, time, cloudBase);
                    CACHE.put(key, b);
                }
                if (age < 3.0f && HEARD.add(key)) {
                    if (HEARD.size() > 400) HEARD.clear();
                    if (b.n > 0) Thunder.schedule(c.cx + b.seg[0], c.cz + b.seg[2], (long) start);
                    if (b.ground) {
                        float sx = c.cx + b.gx;
                        float sz = c.cz + b.gz;
                        ClientNet.sendStrike(sx + Wind.offsetX((long) time), sz + Wind.offsetZ((long) time),
                                Storms.rainIntensity(sx, sz, time));
                    }
                }
                b.flash = f;
                NOW.add(b);
                if (f > c.flash) c.flash = f;
            }
        }
    }

    /** Загальне підсвічування хмар поблизу камери від спалахів 0..1. */
    static float glow(Vec3 cam, float partial) {
        double ox = Wind.x(partial);
        double oz = Wind.z(partial);
        float best = 0.0f;
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (c.flash <= 0.0f) continue;
            double dx = c.cx + ox - cam.x;
            double dz = c.cz + oz - cam.z;
            float d = (float) Math.sqrt(dx * dx + dz * dz);
            float reach = c.radius * 2.5f + 400.0f;
            float v = c.flash * (1.0f - Storms.smooth01(d / reach));
            if (v > best) best = v;
        }
        return best;
    }

    /** Форма спалаху: різкий, короткий, з повторним імпульсом. */
    private static float pulse(float age) {
        if (age < 1.0f) return age;
        if (age < 3.0f) return 1.0f;
        if (age < 5.0f) return 0.25f;
        if (age < 7.5f) return 0.85f;
        return Math.max(0.0f, 0.5f - (age - 7.5f) * 0.14f);
    }

    // ---------------------------------------------------------------- генерація
    private static float next() {
        rng = rng * 1103515245 + 12345;
        return ((rng >>> 8) & 0xFFFF) / 65535.0f;
    }

    private static float hash(int id, long slot, int salt) {
        int h = id * 374761393 + (int) slot * 668265263 + salt * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    private static void add(Bolt b, float[] a, float[] c, float w) {
        if (b.n >= MAXSEG) return;
        int o = b.n * 6;
        b.seg[o] = a[0];
        b.seg[o + 1] = a[1];
        b.seg[o + 2] = a[2];
        b.seg[o + 3] = c[0];
        b.seg[o + 4] = c[1];
        b.seg[o + 5] = c[2];
        b.width[b.n] = w;
        b.n++;
    }

    private static Bolt generate(Storms.Cell c, long slot, float time, int cloudBase) {
        Bolt b = new Bolt();
        b.cell = c;
        rng = c.id * 31 + (int) slot * 7919 + 17;
        for (int i = 0; i < 3; i++) next();

        float R = c.curRadius(time);
        boolean toGround = next() < 0.4f;
        float groundY = 45.0f - cloudBase + c.drop();      // низ розряду відносно низу хмар

        if (c.sq) {
            float lh = c.lineHalf(time);
            float u = (next() * 2.0f - 1.0f) * lh * 0.85f;
            if (toGround) {
                SquallRenderer.surface(c, time, u, 0.15f + next() * 0.25f, P);
                channel(b, P, groundY, 1.0f, 2);
            } else {
                float p0 = next() < 0.5f ? 0.60f + next() * 0.30f : 0.05f + next() * 0.35f;
                crawlSq(b, c, time, u, p0, 18 + (int) (next() * 14), 1.0f, 2);
            }
        } else if (c.sup) {
            float ang = next() * Mth.TWO_PI;
            if (toGround) {
                // від краю низу хмари вниз до землі
                SupercellRenderer.hull(c, time, 0.12f + next() * 0.08f, ang, 1.0f, P);
                channel(b, P, groundY, 1.0f, 2);
            } else {
                float s = 0.30f + next() * 0.55f;
                crawl(b, c, time, s, ang, 16 + (int) (next() * 14), 1.0f, 2);
            }
        } else {
            float a = next() * Mth.TWO_PI;
            float d = next() * R * 0.55f;
            P[0] = (float) Math.cos(a) * d;
            P[1] = -1.0f;
            P[2] = (float) Math.sin(a) * d;
            if (toGround) {
                channel(b, P, groundY, 1.0f, 2);
            } else {
                flatCrawl(b, P, 16 + (int) (next() * 12), 1.0f, 2);
            }
        }
        if (toGround && b.n > 0) {
            // точка удару: кінець найнижчого сегмента
            float lowY = Float.MAX_VALUE;
            for (int i = 0; i < b.n; i++) {
                int o = i * 6;
                if (b.seg[o + 1] < lowY) { lowY = b.seg[o + 1]; b.gx = b.seg[o]; b.gz = b.seg[o + 2]; }
                if (b.seg[o + 4] < lowY) { lowY = b.seg[o + 4]; b.gx = b.seg[o + 3]; b.gz = b.seg[o + 5]; }
            }
            b.ground = lowY <= groundY + 6.0f;
        }
        return b;
    }

    /** Канал униз із відгалуженнями. */
    private static void channel(Bolt b, float[] from, float groundY, float w, int depth) {
        int steps = 12 + (int) (next() * 6);
        float x = from[0];
        float y = from[1];
        float z = from[2];
        float dy = (groundY - y) / steps;
        for (int i = 0; i < steps; i++) {
            float nx = x + (next() - 0.5f) * 14.0f;
            float nz = z + (next() - 0.5f) * 14.0f;
            float ny = y + dy * (0.7f + next() * 0.6f);
            add(b, new float[]{x, y, z}, new float[]{nx, ny, nz}, w);
            if (depth > 0 && next() < 0.22f && i < steps - 3) {
                float[] st = {nx, ny, nz};
                branchDown(b, st, w * 0.55f, depth - 1);
            }
            x = nx;
            y = ny;
            z = nz;
        }
    }

    private static void branchDown(Bolt b, float[] from, float w, int depth) {
        int steps = 4 + (int) (next() * 4);
        float x = from[0];
        float y = from[1];
        float z = from[2];
        float dirx = (next() - 0.5f) * 20.0f;
        float dirz = (next() - 0.5f) * 20.0f;
        for (int i = 0; i < steps; i++) {
            float nx = x + dirx * 0.35f + (next() - 0.5f) * 6.0f;
            float nz = z + dirz * 0.35f + (next() - 0.5f) * 6.0f;
            float ny = y - 5.0f - next() * 6.0f;
            add(b, new float[]{x, y, z}, new float[]{nx, ny, nz}, w);
            x = nx;
            y = ny;
            z = nz;
        }
    }

    /** Розряд повзе по поверхні башти й ковадла суперкомірки, розгалужуючись. */
    private static void crawl(Bolt b, Storms.Cell c, float time, float s0, float a0, int steps, float w, int depth) {
        float s = s0;
        float a = a0;
        float[] cur = new float[3];
        float[] nxt = new float[3];
        SupercellRenderer.hull(c, time, s, a, 1.03f, cur);
        float da = (next() < 0.5f ? -1.0f : 1.0f) * (0.07f + next() * 0.06f);
        for (int i = 0; i < steps; i++) {
            a += da + (next() - 0.5f) * 0.10f;
            s = Mth.clamp(s + (next() - 0.5f) * 0.10f, 0.06f, 0.98f);
            SupercellRenderer.hull(c, time, s, a, 1.03f, nxt);
            add(b, cur, nxt, w);
            if (depth > 0 && next() < 0.2f) {
                crawl(b, c, time, s, a, 4 + (int) (next() * 5), w * 0.55f, depth - 1);
            }
            cur[0] = nxt[0];
            cur[1] = nxt[1];
            cur[2] = nxt[2];
        }
    }

    /** Розряд повзе по поверхні шквальної хмари вздовж лінії, розгалужуючись. */
    private static void crawlSq(Bolt b, Storms.Cell c, float time, float u0, float p0, int steps, float w, int depth) {
        float u = u0;
        float p = p0;
        float[] cur = new float[3];
        float[] nxt = new float[3];
        SquallRenderer.surface(c, time, u, p, cur);
        float du = (next() < 0.5f ? -1.0f : 1.0f) * (18.0f + next() * 22.0f);
        float lo = p0 >= 0.5f ? 0.52f : 0.02f;
        float hi = p0 >= 0.5f ? 0.98f : 0.48f;
        for (int i = 0; i < steps; i++) {
            u += du * (0.7f + next() * 0.6f);
            p = Mth.clamp(p + (next() - 0.5f) * 0.08f, lo, hi);
            SquallRenderer.surface(c, time, u, p, nxt);
            add(b, cur, nxt, w);
            if (depth > 0 && next() < 0.2f) {
                crawlSq(b, c, time, u, p, 4 + (int) (next() * 5), w * 0.55f, depth - 1);
            }
            cur[0] = nxt[0];
            cur[1] = nxt[1];
            cur[2] = nxt[2];
        }
    }

    /** Розряд повзе під шаром звичайних хмар. */
    private static void flatCrawl(Bolt b, float[] from, int steps, float w, int depth) {
        float x = from[0];
        float z = from[2];
        float y = from[1];
        float ang = next() * Mth.TWO_PI;
        for (int i = 0; i < steps; i++) {
            ang += (next() - 0.5f) * 0.9f;
            float len = 6.0f + next() * 9.0f;
            float nx = x + (float) Math.cos(ang) * len;
            float nz = z + (float) Math.sin(ang) * len;
            float ny = y + (next() - 0.5f) * 1.5f;
            add(b, new float[]{x, y, z}, new float[]{nx, ny, nz}, w);
            if (depth > 0 && next() < 0.2f) {
                flatCrawl(b, new float[]{nx, ny, nz}, 4 + (int) (next() * 4), w * 0.55f, depth - 1);
            }
            x = nx;
            y = ny;
            z = nz;
        }
    }

    // ---------------------------------------------------------------- малювання
    static void render(Vec3 cam, float partial, int cloudBase, Matrix4f mv, Matrix4f proj) {
        if (NOW.isEmpty()) return;
        double ox = Wind.x(partial);
        double oz = Wind.z(partial);
        proj = Projection.extendFar(proj, 12000.0f);
        float far = Projection.far(proj);

        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int quads = 0;
        for (Bolt b : NOW) {
            Storms.Cell c = b.cell;
            double bx = c.cx + ox - cam.x;
            double bz = c.cz + oz - cam.z;
            float dist = (float) Math.sqrt(bx * bx + bz * bz);
            float k;
            if (c.sq && b.n > 0) {
                float sx = (float) bx + b.seg[0];
                float sy = cloudBase - c.drop() - (float) cam.y + b.seg[1];
                float sz = (float) bz + b.seg[2];
                k = Projection.remapScale(far, Mth.sqrt(sx * sx + sy * sy + sz * sz));
            } else {
                k = Projection.cellScale(far, dist, c);
            }
            float fl = b.flash;
            int coreA = (int) (255.0f * Math.min(1.0f, fl));
            int glowA = (int) (70.0f * fl);
            int coreC = (coreA << 24) | (236 << 16) | (240 << 8) | 255;
            int glowC = (glowA << 24) | (160 << 16) | (180 << 8) | 255;
            float by = cloudBase - c.drop() - (float) cam.y;

            for (int i = 0; i < b.n; i++) {
                int o = i * 6;
                float ax = (float) (bx + b.seg[o]) * k;
                float ay = (by + b.seg[o + 1]) * k;
                float az = (float) (bz + b.seg[o + 2]) * k;
                float cx = (float) (bx + b.seg[o + 3]) * k;
                float cy = (by + b.seg[o + 4]) * k;
                float cz = (float) (bz + b.seg[o + 5]) * k;

                float dx = cx - ax;
                float dy = cy - ay;
                float dz = cz - az;
                float mx = (ax + cx) * 0.5f;
                float my = (ay + cy) * 0.5f;
                float mz = (az + cz) * 0.5f;
                // перпендикуляр до відрізка й до напрямку погляду
                float sx = dy * mz - dz * my;
                float sy = dz * mx - dx * mz;
                float sz = dx * my - dy * mx;
                float sl = Mth.sqrt(sx * sx + sy * sy + sz * sz);
                if (sl < 1.0e-6f) continue;
                float mdist = Mth.sqrt(mx * mx + my * my + mz * mz);
                float hw = (0.30f * k + 0.0020f * mdist) * b.width[i];
                sx = sx / sl * hw;
                sy = sy / sl * hw;
                sz = sz / sl * hw;

                quad(bb, ax, ay, az, cx, cy, cz, sx, sy, sz, coreC);
                quad(bb, ax, ay, az, cx, cy, cz, sx * 3.2f, sy * 3.2f, sz * 3.2f, glowC);
                quads += 2;
            }
        }
        if (quads == 0) return;
        MeshData mesh = bb.build();
        if (mesh == null) return;
        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.depthMask(false);
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, proj, RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.depthMask(true);
    }

    private static void quad(BufferBuilder bb, float ax, float ay, float az, float cx, float cy, float cz,
                             float sx, float sy, float sz, int color) {
        bb.addVertex(ax - sx, ay - sy, az - sz).setColor(color);
        bb.addVertex(ax + sx, ay + sy, az + sz).setColor(color);
        bb.addVertex(cx + sx, cy + sy, cz + sz).setColor(color);
        bb.addVertex(cx - sx, cy - sy, cz - sz).setColor(color);
    }
}
