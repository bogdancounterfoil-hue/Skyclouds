package com.example.skyclouds;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Картинка радара 3x3: кольорова відбивність штормів, що її малює промінь, який обертається, плюс значки.
 * Тут немає жодного коду Minecraft-рендера: лише масив ARGB, тому логіку можна перевіряти окремо.
 * Північ угорі (−Z), схід праворуч (+X). Центр картинки це сам радар.
 */
final class RadarImage {
    static final int N = 256;
    static final float RANGE = 2000.0f;                 // радіус покриття, блоків
    static final float S = 2.0f * RANGE / N;            // блоків на піксель
    static final float PERIOD = 80.0f;                  // один оберт променя, тіків (4 с)
    private static final float TAU = (float) (Math.PI * 2.0);
    private static final int BUCKETS = 720;
    private static final float C = (N - 1) * 0.5f;
    private static final float R_PIX = RANGE / S;       // радіус кола покриття в пікселях

    // таблиці пікселів: кут (за годинниковою від півночі) і радіус
    private static final float[] ANG = new float[N * N];
    private static final float[] RAD = new float[N * N];
    private static final int[][] BUCKET = new int[BUCKETS][];

    static {
        int[] cnt = new int[BUCKETS];
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                float dx = x - C;
                float dy = y - C;
                float a = (float) Math.atan2(dx, -dy);
                if (a < 0.0f) a += TAU;
                ANG[y * N + x] = a;
                float r = (float) Math.sqrt(dx * dx + dy * dy);
                RAD[y * N + x] = r;
                if (r <= R_PIX) cnt[Math.min(BUCKETS - 1, (int) (a / TAU * BUCKETS))]++;
            }
        }
        for (int b = 0; b < BUCKETS; b++) BUCKET[b] = new int[cnt[b]];
        int[] fill = new int[BUCKETS];
        for (int i = 0; i < N * N; i++) {
            if (RAD[i] > R_PIX) continue;
            int b = Math.min(BUCKETS - 1, (int) (ANG[i] / TAU * BUCKETS));
            BUCKET[b][fill[b]++] = i;
        }
    }

    final int[] echo = new int[N * N];   // що промінь уже намалював (ARGB), 0 = порожньо
    final int[] out = new int[N * N];    // підсумкова картинка
    private float lastAngle = -1.0f;
    private float lastTime = -1.0e9f;
    private final List<float[]> marks = new ArrayList<>();   // {тип, x, y, a, b, c, d}
    private float marksTime = -1.0e9f;

    // ------------------------------------------------------------------ відстеження руху штормів
    private static final HashMap<Integer, float[]> TRACK = new HashMap<>();   // id -> кільце {t, x, z} ×6, індекс
    private static float trackTime = -1.0e9f;

    /** Записує положення штормів (світові координати), щоб знати їхній напрям руху просто зараз. */
    static void track(float time, double offX, double offZ) {
        if (time < trackTime - 50.0f) TRACK.clear();
        if (time - trackTime < 6.0f) return;
        trackTime = time;
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            float[] p = mainPos(c, time);
            float[] h = TRACK.computeIfAbsent(c.id, k -> new float[1 + 3 * 12]);
            int n = (int) h[0];
            int slot = n % 12;
            h[1 + 3 * slot] = time;
            h[2 + 3 * slot] = (float) (p[0] + offX);
            h[3 + 3 * slot] = (float) (p[1] + offZ);
            h[0] = n + 1;
        }
        if (TRACK.size() > 200) TRACK.clear();
    }

    /** Напрям руху {x, z, швидкість на тік} за останні ~2 с, або null, якщо даних ще мало. */
    static float[] velocity(int id, float time, double offX, double offZ, float[] now) {
        float[] h = TRACK.get(id);
        if (h == null) return null;
        int n = (int) h[0];
        if (n < 3) return null;
        float bestT = -1.0f;
        float bx = 0.0f;
        float bz = 0.0f;
        for (int k = 0; k < Math.min(n, 12); k++) {
            int slot = ((n - 1 - k) % 12 + 12) % 12;
            float t = h[1 + 3 * slot];
            if (time - t > 60.0f) break;
            bestT = t;
            bx = h[2 + 3 * slot];
            bz = h[3 + 3 * slot];
        }
        float dt = time - bestT;
        if (bestT < 0.0f || dt < 14.0f) return null;
        float vx = (float) ((now[0] + offX) - bx) / dt;
        float vz = (float) ((now[1] + offZ) - bz) / dt;
        float sp = (float) Math.sqrt(vx * vx + vz * vz);
        if (sp < 1.0e-5f) return null;
        return new float[] {vx / sp, vz / sp, sp};
    }

    /** Головна точка шторму в просторі хмар: торнадо, якщо воно є, інакше центр. */
    static float[] mainPos(Storms.Cell c, float time) {
        if (c.tor && c.prog(time) > 0.05f) return new float[] {c.torX(time), c.torZ(time)};
        if (c.sup) return new float[] {c.coreX(time), c.coreZ(time)};
        return new float[] {c.cx, c.cz};
    }

    // ------------------------------------------------------------------ відбивність
    private static float hash(int x, int z, int salt) {
        int h = x * 374761393 + z * 668265263 + salt * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    private static float noise(float x, float z, float scale, int salt) {
        float fx = x / scale;
        float fz = z / scale;
        int ix = (int) Math.floor(fx);
        int iz = (int) Math.floor(fz);
        float tx = fx - ix;
        float tz = fz - iz;
        tx = tx * tx * (3.0f - 2.0f * tx);
        tz = tz * tz * (3.0f - 2.0f * tz);
        float a = hash(ix, iz, salt);
        float b = hash(ix + 1, iz, salt);
        float c = hash(ix, iz + 1, salt);
        float d = hash(ix + 1, iz + 1, salt);
        return (a + (b - a) * tx) + ((c + (d - c) * tx) - (a + (b - a) * tx)) * tz;
    }

    private static float scaleOf(Storms.Cell c) {
        if (c.cy) return 0.72f;
        if (c.sq) return c.stage >= 3 ? 0.74f : (c.stage == 2 ? 0.58f : 0.36f);
        if (c.sup) return 0.72f;
        return 0.44f;   // звичайна гроза: найсильніше жовте/золоте, не червоне
    }

    /** Відбивність 0..1 у точці простору хмар (xs, zs). */
    static float reflectivity(float xs, float zs, float time) {
        float v = 0.0f;
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (c.sq) {
                v = Math.max(v, squallEcho(c, xs, zs, time));
                continue;
            }
            float r = c.rainAt(xs, zs, time);
            if (r > 0.004f) {
                float n = noise(xs, zs, 70.0f, c.id) * 0.6f + noise(xs, zs, 26.0f, c.id + 7) * 0.4f;
                float edge = r + (n - 0.5f) * 0.16f * (1.0f - r);   // рваний край
                if (edge > 0.0f) v = Math.max(v, Math.min(0.74f, edge * scaleOf(c) * (0.85f + 0.3f * n) * 1.1f));
            }
            if (c.cy && r > 0.45f) {
                // сильний циклон: у стіні ока рідкі фіолетові пікселі, чим сильніший вітер, тим їх більше
                float cdx = xs - c.cx;
                float cdz = zs - c.cz;
                float mph = c.cyMph((float) Math.sqrt(cdx * cdx + cdz * cdz), time);
                if (mph > 95.0f) {
                    float p = Math.min(1.0f, (mph - 95.0f) / 90.0f);
                    if (noise(xs, zs, 16.0f, c.id + 31) < 0.10f + 0.55f * p * r) v = Math.max(v, 0.80f + 0.14f * p);
                }
            }
            if (c.tor && c.sup) v = Math.max(v, hookCore(c, xs, zs, time, v));
        }
        if (v < 0.14f) {
            // звичайна хмарність без грози: слабке ехо (дрібні хмарки, легка мряка), щоб радар не був порожнім під хмарою
            float base = 1.0f - CloudConfig.COVERAGE.get().floatValue();
            float d = CloudRenderer.density(xs, zs, time, 8, Storms.intensity(xs, zs, time));
            float t = Math.max(0.0f, Math.min(1.0f, (d - base) / 0.25f));
            if (t > 0.12f) {
                float n = noise(xs, zs, 40.0f, 311) * 0.6f + noise(xs, zs, 14.0f, 312) * 0.4f;
                v = Math.max(v, 0.045f + 0.085f * t * (0.55f + 0.9f * n));
            }
        }
        float h = Storms.hailAt(xs, zs, time);
        if (h > 0.5f) {
            float n = noise(xs, zs, 30.0f, 91);
            if (n > 0.82f && v > 0.5f) v = Math.max(v, 0.78f + 0.2f * (n - 0.82f) / 0.18f);   // рідкі фіолетові плями граду
        }
        return v;
    }

    /**
     * Шквальна лінія як на справжньому радарі: рваний фронт із довгими виступами, одразу за ним вузька смуга
     * найсильнішого ехо (жовте, оранжеве, червоне), далі широкий слабкий хвіст (зелене), кінці лінії загнуті назад.
     */
    private static float squallEcho(Storms.Cell c, float xs, float zs, float time) {
        if (c.stage < 2) return 0.0f;
        float amp = c.amp(time);
        if (amp <= 0.001f) return 0.0f;
        float lh = c.lineHalf(time);
        float w = c.lineDepth(time);
        float dx = xs - c.cx;
        float dz = zs - c.cz;
        float lim = lh * 1.3f + w * 3.0f;
        if (dx * dx + dz * dz >= lim * lim) return 0.0f;
        c.lineCoords(xs, zs, time);
        float u = c.sqU;
        float t = u / lh;
        float mu = 1.0f - Storms.smooth01((Math.abs(t) - 0.80f) / 0.30f);
        if (mu <= 0.0f) return 0.0f;
        // виступи фронту (великі й дрібні) і загнуті назад кінці
        // виступи лише вперед: ехо ніколи не відстає від справжньої зони дощу (там, де в грі вже ллє, радар теж показує шквал)
        float lobe = noise(u, 0.0f, 420.0f, c.id + 41) * 0.20f * w
                + noise(u, 0.0f, 130.0f, c.id + 42) * 0.08f * w;
        float v = c.sqV - lobe;
        v += (noise(xs, zs, 38.0f, c.id + 43) - 0.5f) * 0.04f * w;       // рвана кромка
        if (v > 0.45f * w) return 0.0f;
        // вузька тонка лінія "поштовху" перед фронтом
        float fine = (float) Math.exp(-Math.pow((v - 0.40f * w) / (0.025f * w), 2.0)) * 0.07f;
        float front = Storms.smooth01((0.34f * w - v) / (0.22f * w));
        float core = (float) Math.exp(Math.min(0.0f, v) / (0.30f * w));
        float strat = (float) Math.exp(Math.min(0.0f, v) / (1.1f * w))
                * (1.0f - Storms.smooth01((-v - 1.4f * w) / (0.9f * w)));
        float n = noise(xs, zs, 70.0f, c.id + 44) * 0.55f + noise(xs, zs, 24.0f, c.id + 45) * 0.45f;
        float nl = noise(u, v, 260.0f, c.id + 46);                     // довгі язики сильнішого ехо назад
        float core2 = core * (0.55f + 0.9f * nl);
        float val = front * (0.15f * strat + 0.60f * core2) * (0.72f + 0.55f * n);
        val += front * 0.10f * strat * (n - 0.35f);
        float st = c.stage >= 3 ? 1.0f : 0.8f;
        val = val * mu * Math.min(1.0f, amp * 1.2f) * st;
        // слабкі дірки в хвості
        if (strat > 0.2f && core < 0.25f && noise(xs, zs, 50.0f, c.id + 47) < 0.22f) val *= 0.35f;
        return Math.max(Math.min(0.74f, val), fine * mu * amp);
    }

    private static float tailNoise(float xs, float zs) {
        return noise(xs, zs, 26.0f, 501) * 0.65f + noise(xs, zs, 9.0f, 502) * 0.35f;
    }

    /**
     * Осердя хвоста гака: уздовж осі хвоста червоне набирає швидкість. У слабкому торнадо це червоне з окремими
     * фіолетовими плямками, у сильному фіолетове займає більшу частину осі, а в EF4/EF5 всередині ще й біле.
     * Червоний завжди лишається по краях осердя, фіолетовий і білий його не витісняють повністю.
     */
    private static float hookCore(Storms.Cell c, float xs, float zs, float time, float cur) {
        if (cur < 0.5f || !HookShape.setup(c, time)) return 0.0f;
        float de = HookShape.dist(xs, zs);
        if (de > 0.95f) return 0.0f;
        float t = HookShape.lastT;
        float sig = 0.42f * HookShape.lastW;
        float q = (float) Math.exp(-(HookShape.lastP * HookShape.lastP) / (sig * sig));
        q *= Storms.smooth01((t - 0.04f) / 0.2f) * (1.0f - Storms.smooth01((t - 0.93f) / 0.07f)) * HookShape.k;
        if (q < 0.03f) return 0.0f;
        float ef = c.efNow(time);
        float cover = 0.12f + 0.78f * Math.max(0.0f, Math.min(1.0f, (ef - 0.8f) / 3.2f));
        float n = tailNoise(xs, zs);
        float v = 0.0f;
        if (n < cover * q * 1.25f) v = 0.84f + 0.04f * n;                    // фіолетовий
        float wc = Math.max(0.0f, Math.min(1.0f, (ef - 3.6f) / 1.6f)) * 0.85f;
        if (wc > 0.0f && q > 0.45f) {
            float n2 = noise(xs, zs, 14.0f, 503);
            if (n2 < wc * (q - 0.4f) * 1.6f) v = 0.985f;                      // біле
        }
        return v;
    }

    // колір за шкалою радара
    private static final float[] ST = {0.05f, 0.14f, 0.28f, 0.40f, 0.52f, 0.64f, 0.76f, 0.86f, 0.95f, 1.0f};
    private static final int[][] SC = {{40, 110, 125}, {30, 150, 60}, {30, 200, 40}, {232, 230, 40}, {245, 150, 25},
            {235, 50, 25}, {160, 20, 20}, {210, 30, 170}, {240, 170, 245}, {255, 248, 255}};

    static int color(float v) {
        if (v < ST[0]) return 0;
        int i = 0;
        while (i < ST.length - 2 && v > ST[i + 1]) i++;
        float f = Math.max(0.0f, Math.min(1.0f, (v - ST[i]) / (ST[i + 1] - ST[i])));
        int r = (int) (SC[i][0] + (SC[i + 1][0] - SC[i][0]) * f);
        int g = (int) (SC[i][1] + (SC[i + 1][1] - SC[i][1]) * f);
        int b = (int) (SC[i][2] + (SC[i + 1][2] - SC[i][2]) * f);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    // ------------------------------------------------------------------ промінь
    static float beamAngle(float time) {
        return (time % PERIOD) / PERIOD * TAU;
    }

    /** Оновлює відлуння в секторі, який промінь пройшов від минулого кадру. rx, rz: світові координати радара. */
    void sweep(float time, double rx, double rz, double offX, double offZ) {
        float a = beamAngle(time);
        float delta;
        if (lastAngle < 0.0f || time - lastTime > PERIOD || time < lastTime) {
            delta = TAU;   // перший кадр або довга пауза: повний оберт
            lastAngle = a;
        } else {
            delta = a - lastAngle;
            if (delta < 0.0f) delta += TAU;
        }
        int b0 = (int) (lastAngle / TAU * BUCKETS);
        int nb = (int) Math.ceil(delta / TAU * BUCKETS) + 1;
        if (nb > BUCKETS) nb = BUCKETS;
        for (int k = 0; k < nb; k++) {
            int[] list = BUCKET[(b0 + k) % BUCKETS];
            for (int idx : list) {
                int px = idx % N;
                int py = idx / N;
                float wx = (float) (rx + (px - C) * S);
                float wz = (float) (rz + (py - C) * S);
                float v = reflectivity((float) (wx - offX), (float) (wz - offZ), time);
                echo[idx] = color(v);
            }
        }
        lastAngle = a;
        lastTime = time;
    }

    // ------------------------------------------------------------------ значки
    private static final int[] TRI = {0xFF60A73E, 0xFFFAE128, 0xFFFF8C14, 0xFFEB1E1E, 0xFFB432E6};   // F1..F5

    /** Перераховує значки для поточного моменту (раз на кілька тіків). */
    void marks(float time, double rx, double rz, double offX, double offZ) {
        if (time - marksTime < 3.0f && time >= marksTime) return;
        marksTime = time;
        marks.clear();
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            float amp = c.amp(time);
            if (amp < 0.12f) continue;
            float[] p = mainPos(c, time);
            float[] v = velocity(c.id, time, offX, offZ, p);
            float wx = (float) (p[0] + offX);
            float wz = (float) (p[1] + offZ);
            boolean tornado = c.tor && c.prog(time) > 0.35f;
            boolean rotating = c.tor && !tornado && c.rot(time) > 0.45f;
            boolean warn = tornado || (c.sup && amp > 0.4f) || (c.sq && c.stage >= 3 && amp > 0.4f);
            // прямокутник попередження й ромб напрямку
            if (warn && v != null) {
                float lead = Math.max(450.0f, Math.min(1000.0f, v[2] * 2400.0f));
                float half = tornado ? 200.0f : (c.sq ? Math.min(700.0f, c.lineHalf(time)) : 300.0f);
                float back = 220.0f;
                float front = lead + 160.0f;
                marks.add(new float[] {3, wx, wz, v[0], v[1], back, front, half, tornado ? 1 : 0});
                marks.add(new float[] {2, wx + v[0] * lead * 0.85f, wz + v[1] * lead * 0.85f, 0, 0, 0, 0, 0, 0});
            }
            if (tornado) {
                // EF0 і EF1 -> F1 (зелений), EF2 -> F2 ... EF5 -> F5
                int lv = Math.max(0, Math.min(4, (int) Math.floor(c.efNow(time)) - 1));
                marks.add(new float[] {0, (float) (c.torX(time) + offX), (float) (c.torZ(time) + offZ), lv, 0, 0, 0, 0, 0});
            } else if (rotating) {
                marks.add(new float[] {1, (float) (c.torX(time) + offX), (float) (c.torZ(time) + offZ), 0, 0, 0, 0, 0, 0});
            }
            // блискавки: у великих штормах, місце міняється раз на ~1.5 с
            boolean big = c.sup || c.cy || (c.sq && c.stage >= 2) || c.rate > 0.08f;
            if (big && amp > 0.35f && c.rate > 0.0f) {
                int slot = (int) (time / 30.0f);
                float cr = Math.max(40.0f, c.coreRadius(time)) * 0.9f;
                float cxw = (float) ((c.sup ? c.coreX(time) : c.cx) + offX);
                float czw = (float) ((c.sup ? c.coreZ(time) : c.cz) + offZ);
                for (int k = 0; k < 3; k++) {
                    if (hash(c.id, slot, 11 + k) > 0.30f + c.rate * 1.5f) continue;
                    float ang = hash(c.id, slot, 21 + k) * TAU;
                    float rr = (float) Math.sqrt(hash(c.id, slot, 31 + k)) * cr;
                    marks.add(new float[] {4, cxw + (float) Math.cos(ang) * rr, czw + (float) Math.sin(ang) * rr, 0, 0, 0, 0, 0, 0});
                }
            }
        }
    }

    // ------------------------------------------------------------------ складання кадру
    void compose(float time, double rx, double rz, double offX, double offZ) {
        marks(time, rx, rz, offX, offZ);
        float beam = beamAngle(time);
        for (int i = 0; i < N * N; i++) {
            float r = RAD[i];
            int col = 0xFF000000;
            int x = i % N;
            int y = i / N;
            if (x < 3 || y < 3 || x >= N - 3 || y >= N - 3) {
                col = 0xFF3A3A40;                                    // рамка екрана
            } else if (r <= R_PIX) {
                int e = echo[i];
                if (e != 0) {
                    float behind = beam - ANG[i];
                    if (behind < 0.0f) behind += TAU;
                    float br = 1.0f - 0.30f * (behind / TAU);        // свіжіше за променем, далі тьмяніше
                    col = scale(e, br);
                }
                float ring = Math.abs(r - R_PIX * 0.5f);
                float ring2 = Math.abs(r - R_PIX * 0.999f);
                if ((ring < 0.6f || ring2 < 0.9f) && e == 0) col = 0xFF1C3A1C;
                if (e == 0 && (Math.abs(x - C) < 0.6f || Math.abs(y - C) < 0.6f)) col = 0xFF142814;
            }
            out[i] = col;
        }
        // промінь
        for (int k = 0; k < 2; k++) {
            float a = beam - k * 0.012f;
            for (float rr = 0.0f; rr <= R_PIX; rr += 0.5f) {
                int x = Math.round(C + (float) Math.sin(a) * rr);
                int y = Math.round(C - (float) Math.cos(a) * rr);
                if (x < 3 || y < 3 || x >= N - 3 || y >= N - 3) continue;
                int i = y * N + x;
                out[i] = blend(out[i], 0xFFB4FFB4, 0.55f);
            }
        }
        // значки
        for (float[] m : marks) {
            float px = C + (float) ((m[1] - rx) / S);
            float py = C + (float) ((m[2] - rz) / S);
            if ((px - C) * (px - C) + (py - C) * (py - C) > R_PIX * R_PIX) continue;
            switch ((int) m[0]) {
                case 3 -> rect(px, py, m[3], m[4], m[5] / S, m[6] / S, m[7] / S, m[8] > 0.5f ? 0xFFE61E1E : 0xFFF0DC1E);
                case 2 -> diamond(px, py, 6.5f, 0xFFFFE600);
                case 1 -> spinIcon(px, py, 0xFF3CC850);
                case 4 -> bolt(px, py);
                default -> triangle(px, py, 7.5f, TRI[(int) m[3]]);
            }
        }
        // сам радар: червона крапка
        disc(C, C, 3.4f, 0xFFFF2020);
    }

    private static int scale(int c, float k) {
        int r = Math.min(255, (int) (((c >> 16) & 255) * k));
        int g = Math.min(255, (int) (((c >> 8) & 255) * k));
        int b = Math.min(255, (int) ((c & 255) * k));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int blend(int a, int b, float f) {
        int r = (int) (((a >> 16) & 255) * (1 - f) + ((b >> 16) & 255) * f);
        int g = (int) (((a >> 8) & 255) * (1 - f) + ((b >> 8) & 255) * f);
        int bl = (int) ((a & 255) * (1 - f) + (b & 255) * f);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private void put(int x, int y, int col) {
        if (x < 3 || y < 3 || x >= N - 3 || y >= N - 3) return;
        out[y * N + x] = col;
    }

    private void disc(float cx, float cy, float rad, int col) {
        for (int y = (int) Math.floor(cy - rad); y <= cy + rad; y++) {
            for (int x = (int) Math.floor(cx - rad); x <= cx + rad; x++) {
                float dx = x - cx;
                float dy = y - cy;
                if (dx * dx + dy * dy <= rad * rad) put(x, y, col);
            }
        }
    }

    private void ring(float cx, float cy, float rad, int col) {
        for (int y = (int) Math.floor(cy - rad - 1); y <= cy + rad + 1; y++) {
            for (int x = (int) Math.floor(cx - rad - 1); x <= cx + rad + 1; x++) {
                float d = (float) Math.sqrt((x - cx) * (x - cx) + (y - cy) * (y - cy));
                if (Math.abs(d - rad) < 0.9f) put(x, y, col);
                else if (Math.abs(d - rad) < 1.8f) put(x, y, 0xFF000000);
            }
        }
    }

    private static boolean inTri(float px, float py, float ax, float ay, float bx, float by, float cx, float cy) {
        float d1 = (px - bx) * (ay - by) - (ax - bx) * (py - by);
        float d2 = (px - cx) * (by - cy) - (bx - cx) * (py - cy);
        float d3 = (px - ax) * (cy - ay) - (cx - ax) * (py - ay);
        boolean neg = d1 < 0 || d2 < 0 || d3 < 0;
        boolean pos = d1 > 0 || d2 > 0 || d3 > 0;
        return !(neg && pos);
    }

    /** Порожній трикутник вершиною вгору: товста кольорова рамка, прозорий центр (видно відлуння під ним), чорний контур зовні. */
    private void triangle(float cx, float cy, float s, int col) {
        float ax = cx;
        float ay = cy - s;
        float bx = cx - s * 1.05f;
        float by = cy + s * 0.8f;
        float ex = cx + s * 1.05f;
        float gx = cx;
        float gy = cy + s * 0.2f;                                  // центр ваги
        float f = 0.50f;
        float iax = gx + (ax - gx) * f;
        float iay = gy + (ay - gy) * f;
        float ibx = gx + (bx - gx) * f;
        float iby = gy + (by - gy) * f;
        float iex = gx + (ex - gx) * f;
        int x0 = (int) Math.floor(cx - s * 1.05f) - 2;
        int x1 = (int) Math.ceil(cx + s * 1.05f) + 2;
        int y0 = (int) Math.floor(cy - s) - 2;
        int y1 = (int) Math.ceil(cy + s * 0.8f) + 2;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                float px = x + 0.5f;
                float py = y + 0.5f;
                boolean outer = inTri(px, py, ax, ay, bx, by, ex, by);
                if (outer) {
                    if (!inTri(px, py, iax, iay, ibx, iby, iex, iby)) put(x, y, col);
                } else {
                    // контур: найближчі до трикутника пікселі
                    boolean near = false;
                    for (int dy = -1; dy <= 1 && !near; dy++) {
                        for (int dx = -1; dx <= 1 && !near; dx++) {
                            if (inTri(px + dx, py + dy, ax, ay, bx, by, ex, by)) near = true;
                        }
                    }
                    if (near) put(x, y, 0xFF000000);
                }
            }
        }
    }

    /** Значок обертання: зелені кругові стрілки проти годинникової стрілки (як циклонічне обертання), чорний контур. */
    private void spinIcon(float cx, float cy, int col) {
        int R = 9;
        boolean[] m = new boolean[(2 * R + 1) * (2 * R + 1)];
        for (int j = -R; j <= R; j++) {
            for (int i = -R; i <= R; i++) {
                float r = (float) Math.sqrt(i * i + j * j);
                float u = (float) Math.toDegrees(Math.atan2(-j, i));
                u = (u % 120.0f + 120.0f) % 120.0f;
                float half;
                if (u < 8.0f) continue;
                if (u <= 92.0f) half = 1.25f;
                else if (u <= 118.0f) half = 3.7f * (1.0f - (u - 92.0f) / 26.0f);
                else continue;
                if (Math.abs(r - 5.6f) <= half) m[(j + R) * (2 * R + 1) + i + R] = true;
            }
        }
        int ox = Math.round(cx);
        int oy = Math.round(cy);
        for (int j = -R; j <= R; j++) {
            for (int i = -R; i <= R; i++) {
                boolean on = m[(j + R) * (2 * R + 1) + i + R];
                if (on) {
                    put(ox + i, oy + j, col);
                    continue;
                }
                boolean nb = false;
                for (int dy = -1; dy <= 1 && !nb; dy++) {
                    for (int dx = -1; dx <= 1 && !nb; dx++) {
                        int jj = j + dy;
                        int ii = i + dx;
                        if (ii >= -R && ii <= R && jj >= -R && jj <= R && m[(jj + R) * (2 * R + 1) + ii + R]) nb = true;
                    }
                }
                if (nb) put(ox + i, oy + j, 0xFF000000);
            }
        }
    }

    private void diamond(float cx, float cy, float s, int col) {
        for (int y = (int) Math.floor(cy - s - 2); y <= cy + s + 2; y++) {
            for (int x = (int) Math.floor(cx - s - 2); x <= cx + s + 2; x++) {
                float d = Math.abs(x - cx) + Math.abs(y - cy);
                if (d <= s) put(x, y, col);
                else if (d <= s + 1.8f) put(x, y, 0xFF000000);
            }
        }
    }

    private static final String[] BOLT = {
            "..XXX..",
            ".XXX...",
            "XXX....",
            "XXXXXX.",
            "...XXX.",
            "..XXX..",
            ".XX....",
            "XX.....",
    };

    private void bolt(float cx, float cy) {
        int ox = Math.round(cx) - 3;
        int oy = Math.round(cy) - 4;
        for (int y = -1; y <= BOLT.length; y++) {
            for (int x = -1; x <= BOLT[0].length(); x++) {
                boolean on = x >= 0 && y >= 0 && y < BOLT.length && x < BOLT[0].length() && BOLT[y].charAt(x) == 'X';
                if (on) {
                    put(ox + x, oy + y, 0xFFFFF04A);
                } else {
                    boolean nb = false;
                    for (int dy = -1; dy <= 1 && !nb; dy++) {
                        for (int dx = -1; dx <= 1 && !nb; dx++) {
                            int xx = x + dx;
                            int yy = y + dy;
                            if (xx >= 0 && yy >= 0 && yy < BOLT.length && xx < BOLT[0].length() && BOLT[yy].charAt(xx) == 'X') nb = true;
                        }
                    }
                    if (nb) put(ox + x, oy + y, 0xFF000000);
                }
            }
        }
    }

    /** Прямокутник попередження вздовж напряму руху: від back позаду до front попереду, ширина ±half (у пікселях). */
    private void rect(float cx, float cy, float dx, float dz, float back, float front, float half, int col) {
        float px = -dz;   // перпендикуляр
        float pz = dx;
        float[][] q = {
                {cx - dx * back - px * half, cy - dz * back - pz * half},
                {cx + dx * front - px * half, cy + dz * front - pz * half},
                {cx + dx * front + px * half, cy + dz * front + pz * half},
                {cx - dx * back + px * half, cy - dz * back + pz * half}};
        for (int i = 0; i < 4; i++) {
            float[] a = q[i];
            float[] b = q[(i + 1) % 4];
            line(a[0], a[1], b[0], b[1], col);
        }
    }

    private void line(float x0, float y0, float x1, float y1, int col) {
        float len = (float) Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        int steps = Math.max(1, (int) Math.ceil(len * 1.5f));
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            float x = x0 + (x1 - x0) * t;
            float y = y0 + (y1 - y0) * t;
            if ((x - C) * (x - C) + (y - C) * (y - C) > R_PIX * R_PIX) continue;
            int ix = Math.round(x);
            int iy = Math.round(y);
            put(ix, iy, col);
            put(ix + 1, iy, col);
            put(ix, iy + 1, col);
        }
    }
}
