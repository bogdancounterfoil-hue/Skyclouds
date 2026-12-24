package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * Малює торнадо суперкомірки:
 *  1. диск обертання під стіною-хмарою, схожий на пилку: край із нахиленими зубцями, що крутиться;
 *  2. тонка темно-сіра воронка, що опускається з центру диска, розширюється біля хмари і хитається;
 *  3. напівпрозора оболонка навколо воронки;
 *  4. пилова спідниця біля землі, що крутиться (з'являється, коли воронка вже майже торкається землі).
 *
 * Колір диска й воронки той самий: темно-сірий, темніший за хмари. Мережа перебудовується щокадру
 * (кілька сотень чотирикутників), позиції відносно камери, а далекі торнадо стискаються до камери
 * так само, як хмари, щоб їх не обрізала дальня площина.
 */
final class TornadoRenderer {
    private static final int SEG = 28;        // сегментів воронки по колу
    private static final int RINGS = 30;      // кілець по висоті
    private static final int TEETH = 26;      // зубців диска
    private static final int PER = 5;         // точок на зубець
    private static final int MAX = 2;         // скільки торнадо малюємо одночасно

    private static VertexBuffer buffer;

    private TornadoRenderer() {}

    static void clear() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
    }

    static void render(Vec3 cam, float partial, float time, int cloudBase, float shadeR, float shadeG,
                       float shadeB, Matrix4f modelView, Matrix4f projection) {
        List<Storms.Cell> list = new ArrayList<>();
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (c.tor && c.rot(time) > 0.004f) list.add(c);
        }
        if (list.isEmpty()) return;
        double ox = Wind.x(partial);
        double oz = Wind.z(partial);
        list.sort((a, b) -> Double.compare(d2(a, cam, ox, oz, time), d2(b, cam, ox, oz, time)));
        if (list.size() > MAX) list = list.subList(0, MAX);

        projection = Projection.extendFar(projection, 12000.0f);   // воронка малюється на справжній відстані: без радіального стискання вершин, що рвало її
        float far = Projection.far(projection);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.depthMask(true);
        for (Storms.Cell c : list) {
            draw(c, cam, ox, oz, time, cloudBase, shadeR, shadeG, shadeB, modelView, projection, far);
        }
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    private static double d2(Storms.Cell c, Vec3 cam, double ox, double oz, float time) {
        double dx = c.torX(time) + ox - cam.x;
        double dz = c.torZ(time) + oz - cam.z;
        return dx * dx + dz * dz;
    }

    /** Прогрес появи зубця 0..1: кожен має свій момент, тож диск збирається шматками. */
    private static float tp(float rot, float th, int tooth) {
        float thr = 0.50f * th + 0.35f * (tooth / (float) TEETH);
        return Storms.smooth01((rot * 1.3f - thr) / 0.35f);
    }

    private static float toothRnd(int tooth, int id) {
        int h = tooth * 374761393 + id * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFF) / 65535.0f;
    }

    private static int argbBlue(float v, float alpha) {
        int r = Mth.clamp((int) (v * 0.94f * 255.0f), 0, 255);
        int g = Mth.clamp((int) (v * 0.97f * 255.0f), 0, 255);
        int b = Mth.clamp((int) (v * 1.12f * 255.0f), 0, 255);
        int a = Mth.clamp((int) (alpha * 255.0f), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int argb(float v, float alpha, float warm) {
        int r = Mth.clamp((int) ((v + warm) * 255.0f), 0, 255);
        int g = Mth.clamp((int) (v * 255.0f), 0, 255);
        int b = Mth.clamp((int) ((v - warm * 0.8f) * 255.0f), 0, 255);
        int a = Mth.clamp((int) (alpha * 255.0f), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static void draw(Storms.Cell c, Vec3 cam, double ox, double oz, float time, int cloudBase,
                             float shadeR, float shadeG, float shadeB, Matrix4f modelView, Matrix4f projection,
                             float far) {
        double tx = c.torX(time) + ox - cam.x;
        double tz = c.torZ(time) + oz - cam.z;
        float dist = (float) Math.sqrt(tx * tx + tz * tz);
        if (dist > 12000.0f) return;
        // той самий масштаб, що й у самої суперкомірки, інакше хмара за глибиною перекриває диск і верх воронки
        double cdx = c.cx + ox - cam.x;
        double cdz = c.cz + oz - cam.z;
        float k = Projection.cellScale(far, (float) Math.sqrt(cdx * cdx + cdz * cdz), c);
        float clipY = terrainClip(cam, tx, tz, dist);   // лінія, нижче якої воронку закриває рельєф
        float rot = c.rot(time);
        float prog = c.prog(time);
        float spin = c.rotAngle(time);
        // швидкість обертання за силою: EF0 повільно, але помітно; EF3 і вище однакова
        float spinK = 4.0f + 7.7f * Math.min(c.torEF, 3.0f) / 3.0f;
        float yb = SupercellRenderer.wallY(c.id, cloudBase + c.wallBase(time)) - (float) cam.y;   // низ стіни-хмари
        float yG = (float) (TornadoEffects.groundY(c, cam) - cam.y);       // земля під торнадо
        if (yG > yb - 8.0f) yG = yb - 8.0f;

        // блискавка всередині торнадо: власні спалахи зсередини воронки (раз на ~1.5-3 с, здвоєні) плюс відблиск розрядів поруч
        float iph = time * 0.0105f + c.id * 0.37f;
        float ifr = iph - (float) Math.floor(iph);
        float ipulse = ifr < 0.12f ? (float) Math.sin(ifr / 0.12f * Mth.PI) * (0.65f + 0.35f * (float) Math.sin(time * 2.1f)) : 0.0f;
        float jph = time * 0.0163f + c.id * 0.71f;
        float jfr = jph - (float) Math.floor(jph);
        float jpulse = jfr < 0.07f ? (float) Math.sin(jfr / 0.07f * Mth.PI) * 0.6f : 0.0f;
        float inner = Math.max(ipulse, jpulse) * Mth.clamp(c.torEF / 3.0f, 0.25f, 1.0f) * (CloudConfig.LIGHTNING.get() ? 1.0f : 0.0f);
        float glow = Math.max(c.flash, inner);
        float flash = 1.0f + 0.8f * c.flash + 1.5f * inner;
        float capUp = 0.28f * glow;
        // диск ховається за стовпами дощу, коли дивишся ззовні кільця дощу
        float coreR = Math.max(12.0f, c.coreRadius(time));
        float vdx = (float) (c.coreX(time) + ox - cam.x);
        float vdz = (float) (c.coreZ(time) + oz - cam.z);
        float vd = (float) Math.sqrt(vdx * vdx + vdz * vdz);
        float shafts = Storms.smooth01((c.amp(time) - 0.25f) / 0.4f);
        float discVis = 1.0f - shafts * (1.0f - Storms.smooth01((coreR - vd) / (coreR * 0.15f)));
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int quads = 0;
        float fx = (float) tx;
        float fz = (float) tz;

        // ------------------------------------------------ диск із зубцями-пилкою
        {
            float discT = Storms.smooth01((rot - 0.35f) / 0.65f);          // диск з'являється пізно: коли стовпи дощу вже давно опустилися
            float fade = discT * discVis;   // диск проступає поступово
            float rd = (55.0f + 100.0f * discT) * (0.35f + 0.65f * fade) * (0.9f + 0.1f * (float) Math.sin(time * 0.01f + c.id));
            float y0 = yb - 6.0f;
            int m = TEETH * PER;
            int cols = m + 1;
            float[] px = new float[3 * cols];
            float[] py = new float[3 * cols];
            float[] pz = new float[3 * cols];
            int[] col = new int[3 * cols];
            float[] fr = {0.0f, 0.55f, 1.0f};
            for (int f = 0; f < 3; f++) {
                for (int j = 0; j < cols; j++) {
                    int jj = j % m;
                    int tooth = jj / PER;
                    float u = (jj % PER) / (float) PER;                     // 0..1 вздовж зубця
                    float th = toothRnd(tooth, c.id);                       // кожен зубець трохи інший
                    float pt = tp(discT, th, tooth);                          // зубці проступають по черзі, а не всі разом
                    float ang = jj * (Mth.TWO_PI / m) + spin * 1.3f;
                    // повільний підйом і різкий спад: зубці нахилені, як у пилки, у бік обертання
                    float edge = rd * (0.30f + 0.70f * pt) * (0.74f + 0.26f * u) * (0.82f + 0.30f * th)
                            * (1.0f + 0.05f * (float) Math.sin(jj * 1.7f + time * 0.02f));
                    float r = edge * fr[f];
                    float lead = 0.18f * u * fr[f];                         // нахил зубця
                    float a2 = ang + lead;
                    int idx = f * cols + j;
                    px[idx] = fx + r * (float) Math.cos(a2);
                    pz[idx] = fz + r * (float) Math.sin(a2);
                    py[idx] = y0 - (f == 0 ? 6.0f : (f == 1 ? 3.0f : 0.5f)) * rot * (0.75f + 0.5f * th);
                    // темніше в центрі, світліше й прозоріше до рваного краю; сіро-синій відтінок, як у хмари
                    // колір воронки: світло-сірий, трохи темніший до центру
                    // колір і непрозорість як у нижньої хмари суперкомірки
                    float tone = 0.40f;   // один колір для всього диска, трохи світліший за хмару
                    float al = fade * pt;
                    col[idx] = argbBlue(Math.min(0.7f + capUp, tone * flash), al);
                }
            }
            quads += grid(bb, 3, cols, px, py, pz, col);

            // стінка диска: пилка, що звисає вниз із краю; кожен зубець повільно росте за обертанням і різко обривається
            float[] cx2 = new float[2 * cols];
            float[] cy2 = new float[2 * cols];
            float[] cz2 = new float[2 * cols];
            int[] cc2 = new int[2 * cols];
            for (int j = 0; j < cols; j++) {
                int jj = j % m;
                float u = (jj % PER) / (float) PER;
                float th = toothRnd(jj / PER, c.id);
                int e = 2 * cols + j;         // краю відповідає рядок f = 2
                cx2[j] = px[e];
                cy2[j] = py[e] + 1.5f * rot;
                cz2[j] = pz[e];
                cc2[j] = argbBlue(0.40f * flash, fade * tp(discT, th, jj / PER));
                float lead = 0.18f * u;       // кінчик зубця загнутий у бік обертання
                float dx0 = px[e] - fx;
                float dz0 = pz[e] - fz;
                float cl = (float) Math.cos(lead);
                float sl = (float) Math.sin(lead);
                cx2[cols + j] = fx + (dx0 * cl - dz0 * sl) * 0.97f;
                cz2[cols + j] = fz + (dx0 * sl + dz0 * cl) * 0.97f;
                cy2[cols + j] = py[e] + 0.3f * rot - 1.2f * rot * (0.5f + 0.8f * th);   // не звисає вниз: плаский рваний край
                // низ клаптя майже розчиняється: рваний шлейф замість твердого краю
                cc2[cols + j] = argbBlue(0.40f, 0.0f);
            }
            quads += grid(bb, 2, cols, cx2, cy2, cz2, cc2);
        }
        // диск малюємо стиснутим разом із хмарою (інакше хмара перекриє його), а воронку, пил і оболонку
        // у справжніх відстанях: тоді торнадо не «біжить» від гравця, а відстань і паралакс правдиві
        flush(bb, quads, k, shadeR, shadeG, shadeB, modelView, projection);
        bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        quads = 0;
        remapFar = far;
        remapK = k;
        remapYG = yG;
        remapYB = yb;
        // ------------------------------------------------ воронка (rope)
        float fxTip = fx;
        float fzTip = fz;
        if (prog > 0.015f) {
            float yTop = yb + 20.0f;                 // верх заходить у диск і ховається в ньому, обриву від хмари нема
            float yTip = yb - prog * (yb - yG);
            float len = yTop - yTip;
            float rbase = Math.max(c.torBaseRadius(time), 0.8f);
            float rTip = Math.max(0.6f, rbase * 0.6f);
            // тонка при формуванні, ширшає разом із набором швидкості
            float widen = 0.25f + 0.75f * Storms.smooth01(c.growFrac(time) / 0.85f);
            int ty = Mth.clamp(c.torType, 0, 5);
            float rTop = ((4.0f + 18.0f * rot * widen) + rbase * 2.0f) * Mth.lerp(Storms.smooth01(c.efNow(time) / 2.5f), 1.0f, new float[]{1.0f, 1.25f, 1.3f, 1.7f, 0.95f, 1.2f}[ty]);
            float swayX = TornadoEffects.sway(c, time, rbase, false);
            float swayZ = TornadoEffects.sway(c, time, rbase, true);
            fxTip = fx + swayX;
            fzTip = fz + swayZ;
            // після формування воронка світло-сіра й суцільна; поки опускається, темна й тонка
            float formed = Storms.smooth01((prog - 0.6f) / 0.4f);
            int cols = SEG + 1;
            float[] px = new float[(RINGS + 1) * cols];
            float[] py = new float[(RINGS + 1) * cols];
            float[] pz = new float[(RINGS + 1) * cols];
            int[] col = new int[(RINGS + 1) * cols];
            float[] lcx = new float[RINGS + 1];
            float[] lcz = new float[RINGS + 1];
            float[] lrad = new float[RINGS + 1];
            for (int i = 0; i <= RINGS; i++) {
                float t = (float) i / RINGS;
                float tv = Math.min(1.0f, t * len / Math.max(1.0f, yb - yTip));
                float rad;
                switch (ty) {
                    case 1 -> rad = rTip + (rTop - rTip) * (float) Math.pow(tv, 1.15);                 // конус: рівномірно звужується
                    case 2 -> rad = Math.max(rTip, rTop * 0.5f) * (0.9f + 0.1f * tv)                   // труба: однакова ширина
                            + (rTop - rTop * 0.5f) * (float) Math.pow(tv, 5.0) ;
                    case 3 -> rad = Math.max(rTip, rTop * (0.42f + 0.58f * (float) Math.pow(tv, 0.8))); // клин: широкий
                    case 5 -> rad = rTip + (rTop - rTip) * (float) Math.pow(tv, 1.6);
                    default -> rad = rTip + (rTop - rTip) * (float) Math.pow(tv, 2.4);                 // канат і хобот
                }
                float s = (float) Math.pow(1.0f - t, 1.6);
                // повільний плавний вигин канату
                float vis = Math.max(1.0f, yb - yTip);
                float curl = (ty == 4 ? 0.17f : 0.05f) * vis * (float) Math.sin(t * len / vis * 3.6f + time * 0.0025f + c.id) * (float) Math.min(1.0f, t * 6.0f);
                float cxm = fx + swayX * s + curl;
                float czm = fz + swayZ * s + 0.45f * curl * (float) Math.cos(t * 3.0f + time * 0.002f);
                float y = yTip + t * len;
                lcx[i] = cxm;
                lcz[i] = czm;
                lrad[i] = rad;
                for (int j = 0; j < cols; j++) {
                    int jj = j % SEG;
                    float base = jj * (Mth.TWO_PI / SEG);
                    float ang = base - spinK * 0.9f * spin + t * 3.0f;
                    float n = 1.0f + 0.07f * (float) Math.sin(ang * 3.0f + t * 6.0f) + 0.05f * (float) Math.sin(ang * 5.0f - t * 11.0f + time * 0.01f);
                    int idx = i * cols + j;
                    px[idx] = cxm + (float) Math.cos(base) * rad * n;
                    pz[idx] = czm + (float) Math.sin(base) * rad * n;
                    py[idx] = y;
                    // плавний об'ємний градієнт: світліша середина, темніші краї (за кутом до погляду),
                    // а вгору до хмари поступово темніє
                    float vx = -px[idx];
                    float vy = -y;
                    float vz = -pz[idx];
                    float vl = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
                    float facing = vl > 1.0e-3f
                            ? Math.abs(((float) Math.cos(base) * vx + (float) Math.sin(base) * vz) / vl) : 1.0f;
                    float face = Storms.smooth01(facing / 0.95f);
                    float body = Mth.lerp(face, 0.36f, 0.66f);
                    body *= 1.0f - 0.28f * Storms.smooth01((t - 0.25f) / 0.75f);
                    body += 0.012f * (float) Math.sin(ang * 2.0f + t * 5.0f);
                    float tone = Mth.lerp(formed, 0.30f + 0.12f * face, body);   // сірий
                    float gap = ty == 5 ? 0.10f + 0.90f * Storms.smooth01(0.5f + 1.3f * (float) Math.sin(t * 22.0f + time * 0.004f + c.id)) : 1.0f;
                    float a = gap * Mth.lerp(formed, 0.60f + 0.37f * Mth.clamp(t * 5.0f, 0.0f, 1.0f), 1.0f);
                    col[idx] = argb(Math.min(0.75f + capUp, tone * flash), a, 0.0f);
                }
            }
            fadeRows(col, py, RINGS + 1, cols, clipY);
            quads += grid(bb, RINGS + 1, cols, px, py, pz, col);

            // зовнішня рвана оболонка: широка, прозора, крутиться проти внутрішньої
            if (formed > 0.05f) {
                int sr = RINGS / 2;
                float[] qx = new float[(sr + 1) * cols];
                float[] qy = new float[(sr + 1) * cols];
                float[] qz = new float[(sr + 1) * cols];
                int[] qc = new int[(sr + 1) * cols];
                for (int i = 0; i <= sr; i++) {
                    int src = Math.min(RINGS, i * 2 + 1);
                    float t = (float) src / RINGS;
                    for (int j = 0; j < cols; j++) {
                        int jj = j % SEG;
                        float base = jj * (Mth.TWO_PI / SEG);
                        float ang = base + spinK * 0.6f * spin - t * 2.0f;
                        float wob = 1.0f + 0.22f * (float) Math.sin(ang * 4.0f + t * 9.0f) + 0.12f * (float) Math.sin(ang * 7.0f - t * 5.0f);
                        float rr = lrad[src] * (1.45f + 0.35f * (1.0f - t)) * wob + 1.5f;
                        int idx = i * cols + j;
                        qx[idx] = lcx[src] + (float) Math.cos(base) * rr;
                        qz[idx] = lcz[src] + (float) Math.sin(base) * rr;
                        qy[idx] = yTip + t * len;
                        float fall = Mth.clamp(t * 5.0f, 0.0f, 1.0f) * (1.0f - 0.5f * t);
                        float a = 0.22f * formed * fall * (0.55f + 0.45f * (float) Math.sin(ang * 3.0f + t * 8.0f));
                        qc[idx] = argb(0.44f * flash, Math.max(0.0f, a), 0.0f);
                    }
                }
                fadeRows(qc, qy, sr + 1, cols, clipY);
                quads += grid(bb, sr + 1, cols, qx, qy, qz, qc);
            }

            // багатовихрове торнадо (EF2.5 і вище): навколо головної воронки обертаються 3-4 тонкі вихорі-супутники
            if (formed > 0.5f && c.torEF >= 2.5f) {
                int nv = c.torEF >= 4.0f ? 4 : 3;
                int vr = 9;
                for (int v = 0; v < nv; v++) {
                    float phi0 = v * Mth.TWO_PI / nv;
                    float[] sx = new float[(vr + 1) * cols];
                    float[] sy = new float[(vr + 1) * cols];
                    float[] sz = new float[(vr + 1) * cols];
                    int[] sc = new int[(vr + 1) * cols];
                    for (int i = 0; i <= vr; i++) {
                        float t = 0.04f + 0.60f * i / vr;
                        int src = Math.min(RINGS, Math.round(t * RINGS));
                        float orb = phi0 + spin * 1.9f + t * 2.0f;
                        float rr = Math.max(1.2f, lrad[src] * 0.22f);
                        float off = lrad[src] * 0.78f;
                        float cxv = lcx[src] + (float) Math.cos(orb) * off;
                        float czv = lcz[src] + (float) Math.sin(orb) * off;
                        float y = yTip + t * len;
                        for (int j = 0; j < cols; j++) {
                            int jj = j % SEG;
                            float base = jj * (Mth.TWO_PI / SEG);
                            float wob = 1.0f + 0.12f * (float) Math.sin(base * 3.0f + t * 9.0f);
                            int idx = i * cols + j;
                            sx[idx] = cxv + (float) Math.cos(base) * rr * wob;
                            sz[idx] = czv + (float) Math.sin(base) * rr * wob;
                            sy[idx] = y;
                            float a = 0.62f * formed * Mth.clamp(t * 8.0f, 0.0f, 1.0f) * (1.0f - 0.6f * i / vr);
                            sc[idx] = argb(0.34f * flash, a, 0.0f);
                        }
                    }
                    fadeRows(sc, sy, vr + 1, cols, clipY);
                    quads += grid(bb, vr + 1, cols, sx, sy, sz, sc);
                }
            }
        }

        // ------------------------------------------------ хмара уламків і пилу на землі
        float dust = Storms.smooth01((prog - 0.5f) / 0.45f);
        if (dust > 0.02f) {
            float rbase = Math.max(c.torBaseRadius(time), 0.8f);
            float rg = (rbase * 4.5f + 14.0f) * (0.5f + 0.5f * dust);
            float hd = 11.0f + rbase * 2.4f;
            int rows = 7;
            int cols = SEG + 1;
            float[] px = new float[rows * cols];
            float[] py = new float[rows * cols];
            float[] pz = new float[rows * cols];
            int[] col = new int[rows * cols];
            float[] hf = {0.0f, 0.12f, 0.28f, 0.48f, 0.68f, 0.85f, 1.0f};
            float[] rf = {1.0f, 1.08f, 1.0f, 0.82f, 0.62f, 0.42f, 0.24f};
            float warm = 0.05f * Storms.smooth01(c.growFrac(time) / 0.6f);
            for (int i = 0; i < rows; i++) {
                for (int j = 0; j < cols; j++) {
                    int jj = j % SEG;
                    float base = jj * (Mth.TWO_PI / SEG);
                    float ang = base - spinK * (0.35f + 0.1f * i) * spin;
                    float n = 1.0f + 0.26f * (float) Math.sin(ang * 3.0f + i) + 0.15f * (float) Math.sin(ang * 5.0f - i * 2.0f)
                            + 0.08f * (float) Math.sin(ang * 9.0f + time * 0.02f);
                    int idx = i * cols + j;
                    px[idx] = fxTip + (float) Math.cos(base) * rg * rf[i] * n;
                    pz[idx] = fzTip + (float) Math.sin(base) * rg * rf[i] * n;
                    py[idx] = yG + hf[i] * hd * (0.85f + 0.3f * (float) Math.sin(ang * 4.0f + i * 1.3f));
                    float a = 0.80f * dust * (1.0f - hf[i] * 0.88f) * (0.60f + 0.40f * (float) Math.sin(ang * 3.0f + 1.0f));
                    col[idx] = argb(0.38f + 0.05f * hf[i], a, warm);
                }
            }
            fadeRows(col, py, rows, cols, clipY);
            quads += grid(bb, rows, cols, px, py, pz, col);
        }

        flush(bb, quads, 1.0f, shadeR, shadeG, shadeB, modelView, projection);
        remapFar = 0.0f;
    }

    /**
     * Воронка й диск малюються в масштабі хмари, тож за глибиною їх не закриває земля. Замість цього рахуємо,
     * на якій висоті (щодо камери) рельєф і будівлі закривають погляд на торнадо, і ховаємо все, що нижче.
     */
    private static float terrainClip(Vec3 cam, double tx, double tz, float dist) {
        ClientLevel lv = Minecraft.getInstance().level;
        if (lv == null || dist < 24.0f) return -1.0e9f;
        float maxSlope = -1.0e9f;
        int n = Mth.clamp((int) (dist / 6.0f), 8, 64);
        double ux = tx / dist;
        double uz = tz / dist;
        for (int i = 1; i <= n; i++) {
            float d = dist * i / n - 4.0f;
            if (d < 4.0f) continue;
            int bx = Mth.floor(cam.x + ux * d);
            int bz = Mth.floor(cam.z + uz * d);
            if (!lv.hasChunkAt(new BlockPos(bx, 64, bz))) continue;
            float h = lv.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
            maxSlope = Math.max(maxSlope, (h - (float) cam.y) / d);
        }
        return maxSlope < -1.0e8f ? -1.0e9f : maxSlope * dist;
    }

    private static void fadeRows(int[] col, float[] py, int rows, int cols, float clipY) {
        if (clipY < -1.0e8f) return;
        for (int i = 0; i < rows * cols; i++) {
            float v = Storms.smooth01((py[i] - clipY + 6.0f) / 8.0f);
            if (v >= 0.999f) continue;
            int a = (int) (((col[i] >>> 24) & 0xFF) * v);
            col[i] = (a << 24) | (col[i] & 0xFFFFFF);
        }
    }

    private static void flush(BufferBuilder bb, int quads, float k, float shadeR, float shadeG, float shadeB,
                              Matrix4f modelView, Matrix4f projection) {
        if (quads == 0) return;
        MeshData mesh = bb.build();
        if (mesh == null) return;
        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        RenderSystem.setShaderColor(Math.min(1.5f, shadeR), Math.min(1.5f, shadeG), Math.min(1.5f, shadeB),
                Math.max(0.0f, 1.0f - StormFog.inside() * 1.1f));
        Matrix4f mv = new Matrix4f(modelView);
        mv.scale(k, k, k);
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, projection, RenderSystem.getShader());
        VertexBuffer.unbind();
    }

    private static float remapFar;   // > 0: вершини стискаються радіально лише поблизу дальньої площини

    private static float remapK = 1.0f;     // стиснення хмари цієї клітини
    private static float remapYG;           // земля під торнадо щодо камери
    private static float remapYB;           // низ стіни-хмари щодо камери

    private static void vertex(BufferBuilder bb, float x, float y, float z, int c) {
        if (remapFar > 0.0f) {
            float s = Projection.remapNear(remapFar, (float) Math.sqrt(x * x + y * y + z * z));
            // низ стоїть на справжньому місці, а верх плавно переходить у той самий масштаб, що й хмара з диском:
            // тоді воронка входить у диск без обриву й не ховається за ним
            float span = Math.max(1.0f, remapYB - remapYG);
            float hf = Mth.clamp((y - remapYG) / span, 0.0f, 1.0f);
            float wgt = Storms.smooth01((hf - 0.45f) / 0.45f);
            s = Math.min(s, s + (remapK - s) * wgt);
            x *= s;
            y *= s;
            z *= s;
        }
        bb.addVertex(x, y, z).setColor(c);
    }

    private static int grid(BufferBuilder bb, int rows, int cols, float[] px, float[] py, float[] pz, int[] col) {
        int n = 0;
        for (int i = 0; i < rows - 1; i++) {
            for (int j = 0; j < cols - 1; j++) {
                int a = i * cols + j;
                int b = a + 1;
                int cc = a + cols + 1;
                int d = a + cols;
                vertex(bb, px[a], py[a], pz[a], col[a]);
                vertex(bb, px[b], py[b], pz[b], col[b]);
                vertex(bb, px[cc], py[cc], pz[cc], col[cc]);
                vertex(bb, px[d], py[d], pz[d], col[d]);
                n++;
            }
        }
        return n;
    }
}
