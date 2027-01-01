#version 150

// Прототип об'ємних хмар: промінь проходить шар хмар, густина з шуму, світло від сонця через кілька проб.
uniform sampler2D Depth;
uniform sampler2D Storm;   // R: інтенсивність гроз із моду (CPU)
uniform mat4 InvPV;
uniform vec4 CamPos;   // xyz: камера у світі
uniform vec4 P0;       // x: низ шару, y: товщина, z: покриття 0..1, w: час (тіки)
uniform vec4 P1;       // xy: зсув вітру, z: кількість кроків, w: день 0..1
uniform vec4 P2;       // xy: центр карти гроз (простір хмар), z: півсторона, w: є грози
uniform vec4 P3;       // x: скільки шквальних ліній (0..2)
uniform vec4 SqA0;     // шквал 1: xy центр, zw напрямок руху (простір хмар)
uniform vec4 SqA1;     // шквал 1: x півдовжина лінії, y глибина смуги, z сила
uniform vec4 SqB0;
uniform vec4 SqB1;
uniform vec4 Su0;      // суперкомірка: xy центр, z радіус, w сила
uniform vec4 Su1;      // суперкомірка: x висота башти, yz напрямок вітру, w ріст
uniform vec4 Tn0;      // торнадо: xy позиція (простір хмар), z земля, w є торнадо
uniform vec4 Tn1;      // x низ стіни-хмари, y опускання 0..1, z радіус верху воронки, w радіус низу
uniform vec4 Tn2;      // xy відхилення кінчика, z розмах вигину, w фаза вигину
uniform vec4 Tn3;      // x кут обертання, y радіус диска, z поява диска, w спалах
uniform vec4 Tn4;      // x радіус пилу, y висота пилу, z степінь профілю, w кількість пилу
uniform vec4 Tn5;      // x сформованість, y швидкість обертання, z радіус біля землі, w id
uniform vec4 SunDir;   // xyz: напрямок на сонце
uniform vec4 Tint;     // rgb: загальне затемнення (шторм, ніч)

in vec2 ndc;
out vec4 fragColor;

float hash13(vec3 p) {
    vec3 p3 = fract(p * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return fract((p3.x + p3.y) * p3.z);
}

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float noise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash12(i), hash12(i + vec2(1.0, 0.0)), f.x),
               mix(hash12(i + vec2(0.0, 1.0)), hash12(i + vec2(1.0, 1.0)), f.x), f.y);
}

float noise3(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash13(i);
    float b = hash13(i + vec3(1.0, 0.0, 0.0));
    float c = hash13(i + vec3(0.0, 1.0, 0.0));
    float d = hash13(i + vec3(1.0, 1.0, 0.0));
    float e = hash13(i + vec3(0.0, 0.0, 1.0));
    float g = hash13(i + vec3(1.0, 0.0, 1.0));
    float h = hash13(i + vec3(0.0, 1.0, 1.0));
    float k = hash13(i + vec3(1.0, 1.0, 1.0));
    return mix(mix(mix(a, b, f.x), mix(c, d, f.x), f.y), mix(mix(e, g, f.x), mix(h, k, f.x), f.y), f.z);
}

// зсуви октав залежать лише від часу: рахуємо раз у main
vec2 gE1;
vec2 gE2;
float fbm2(vec2 p) {
    float s = 0.5 * noise2(p);
    p = p * 2.03 + 11.1;
    s += 0.25 * noise2(p + gE1);
    p = p * 2.03 + 11.1;
    s += 0.125 * noise2(p + gE2);
    return s / 0.875;
}

// білінійна вибірка вручну: на деяких драйверах фільтр текстури не діє, і виходять квадрати
vec2 stormTexel(vec2 uv) {
    return texture(Storm, uv).rg;
}

// R: інтенсивність грози, G: густина дощового серпанку
vec2 stormMap(vec2 cxz) {
    if (P2.w < 0.5) return vec2(0.0);
    vec2 uv = (cxz - P2.xy) / (2.0 * P2.z) + 0.5;
    if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) return vec2(0.0);
    vec2 sz = vec2(textureSize(Storm, 0));
    vec2 t = uv * sz - 0.5;
    vec2 f = fract(t);
    vec2 b = (floor(t) + 0.5) / sz;
    vec2 o = 1.0 / sz;
    vec2 v = mix(mix(stormTexel(b), stormTexel(b + vec2(o.x, 0.0)), f.x),
                 mix(stormTexel(b + vec2(0.0, o.y)), stormTexel(b + o), f.x), f.y);
    return v;
}

float storm(vec2 cxz) {
    if (P2.w < 0.5) return 0.0;
    return smoothstep(0.0, 1.0, stormMap(cxz).x);
}

float cloudMask(vec2 xz, float sv) {
    float m = fbm2(xz * 0.0013 + vec2(P0.w * 0.00002, 0.0));
    float lo = 1.0 - P0.z - 0.10;
    float cm = smoothstep(lo, lo + 0.42, m);
    // під грозою хмара є завжди, навіть якщо звичайного покриття там нема
    return max(cm, smoothstep(0.02, 0.30, sv));
}

// густина в точці світу; s: інтенсивність грози в цій точці; full: повна деталізація (для світла достатньо спрощеної)
float density(vec3 p, float cm, float s, bool full) {
    float th = P0.y * (0.45 + 0.55 * cm) * (1.0 + 0.9 * s);
    float h = (p.y - P0.x) / th;
    if (h <= 0.0 || h >= 1.0) return 0.0;
    float profile = smoothstep(0.0, 0.10, h) * (1.0 - smoothstep(0.35, 1.0, h));
    vec3 q = vec3(p.x - P1.x, p.y, p.z - P1.y) * 0.036;
    float tt = P0.w;
    // "пухнасті" шари: 1-|2n-1| дає округлі горбки з гострими западинами
    // "кипіння": кожен шар шуму повільно зсувається у свій бік, тож горбки наростають, тануть і змінюють форму
    float x1 = 2.0 * noise3(q + vec3(0.0, tt * 0.00045, tt * 0.00020)) - 1.0;
    float n1 = mix(1.0 - abs(x1), 1.0 - x1 * x1, 0.6);   // округлі горби, м'які западини
    float det;
    if (full) {
        float x2 = 2.0 * noise3(q * 2.3 + 5.0 + vec3(tt * 0.00080, -tt * 0.00110, 0.0)) - 1.0;
        float n2 = mix(1.0 - abs(x2), 1.0 - x2 * x2, 0.6);
        det = 0.64 * n1 + 0.27 * n2 + 0.09 * noise3(q * 4.2 + 9.0 + vec3(-tt * 0.0016, tt * 0.0020, tt * 0.0012));
    } else {
        det = 0.75 * n1 + 0.25;
    }
    float d = cm * profile * (1.30 + 0.6 * s) - (1.0 - det) * (0.42 - 0.20 * s);
    return clamp(d * 2.0, 0.0, 1.0);
}

// Шквальна лінія. Координати: u уздовж лінії, v уздовж руху (+ це фронт), s = v / глибина.
// Порядок спереду назад: КЕПКА (високі шари, найдалі вперед), ПОЛИЦЯ (низька труба з потічками), потім темна основа з баштою й дощем.
// a1.w = ріст 0..1, плюс 2.0, якщо вже йде дощ.
void sqFrame(vec3 p, vec4 a0, vec4 a1, out float u, out float v, out float s) {
    float lh = a1.x;
    vec2 d = p.xz - P1.xy - a0.xy;
    u = -d.x * a0.w + d.y * a0.z;
    v = d.x * a0.z + d.y * a0.w;
    float tb = clamp(u / lh, -1.0, 1.0);
    float lobe = 85.0 * (noise2(vec2(u * 0.0035, 3.0)) - 0.5) + 40.0 * (noise2(vec2(u * 0.011, 9.0)) - 0.5);
    v -= 70.0 * (1.0 - tb * tb) + lobe;
    s = v / a1.y + 0.07 * (noise2(vec2(u, v) * 0.008 + 21.0) - 0.5);
}

float sqDensity(vec3 p, vec4 a0, vec4 a1, bool full, out float dark) {
    dark = 0.0;
    float lh = a1.x;
    float gr = a1.w - 2.0 * step(1.5, a1.w);
    float u;
    float v;
    float s;
    sqFrame(p, a0, a1, u, v, s);
    float mu = 1.0 - smoothstep(0.75 * lh, 1.1 * lh, abs(u));
    float rear = 1.0 - smoothstep(1.7, 2.6, -s);
    float front = 1.0 - smoothstep(2.2, 2.6, s);
    float env = mu * rear * front * a1.z;
    if (env <= 0.002) return 0.0;
    float base = P0.x;
    float y = p.y;
    float nb = noise2(vec2(u, v) * 0.0045);
    float gg = 0.25 + 0.75 * gr;
    float dB = 0.0;
    float dS = 0.0;
    float dC = 0.0;

    // --- ТЕМНА ОСНОВА Й БАШТА: за полицею
    float bodyW = 1.0 - smoothstep(0.10, 0.45, s);
    if (bodyW > 0.0) {
        float yBotB = base - 34.0 + 40.0 * (nb - 0.5);
        float core = smoothstep(0.35, -0.3, s) * (1.0 - smoothstep(-0.55, -1.2, s));
        float strat = smoothstep(-0.3, -0.9, s);
        float Tb = 60.0 + 400.0 * core * gg + 110.0 * strat;
        float hb = (y - yBotB) / Tb;
        if (hb > 0.0 && hb < 1.0) {
            float prof = smoothstep(0.0, 0.25, hb) * (1.0 - smoothstep(0.55, 1.0, hb));
            float det = 0.6;
            if (full) {
                vec3 qd = vec3(u * 0.030, y * 0.050, v * 0.040);
                float x1 = 2.0 * noise3(qd + vec3(0.0, P0.w * 0.00045, P0.w * 0.0002)) - 1.0;
                float x2 = 2.0 * noise3(qd * 2.3 + 5.0) - 1.0;
                det = 0.62 * mix(1.0 - abs(x1), 1.0 - x1 * x1, 0.6) + 0.38 * mix(1.0 - abs(x2), 1.0 - x2 * x2, 0.6);
            }
            dB = clamp((env * bodyW * prof * 1.25 - (1.0 - det) * 0.55) * 2.3, 0.0, 1.0);
        }
    }

    // --- ПОЛИЦЯ: низька труба з потічками, нижче за кепку, перед основою й дощем
    float shF = (1.0 - smoothstep(0.95, 1.25, s)) * smoothstep(-0.10, 0.25, s);
    if (shF > 0.0) {
        float yBotS = base - 74.0 + 28.0 * (nb - 0.5) + 55.0 * smoothstep(0.6, 1.25, s);
        float Ts = (70.0 + 150.0 * smoothstep(1.2, 0.3, s)) * (0.5 + 0.5 * gr);
        float hs = (y - yBotS) / Ts;
        if (hs > 0.0 && hs < 1.0) {
            float prof = smoothstep(0.0, 0.18, hs) * (1.0 - smoothstep(0.45, 1.0, hs));
            float det = 0.62;
            if (full) {
                vec3 qd = vec3(u * 0.030, y * 0.055, v * 0.040);
                float x1 = 2.0 * noise3(qd + vec3(0.0, P0.w * 0.0004, 0.0)) - 1.0;
                float bl = mix(1.0 - abs(x1), 1.0 - x1 * x1, 0.5);
                // потічки: нахилені смуги від переднього низького краю назад і вгору
                float lay = 0.5 + 0.5 * sin(s * 20.0 - (y - base) * 0.065 + (noise2(vec2(u * 0.006, v * 0.01)) - 0.5) * 5.0);
                det = 0.45 * bl + 0.55 * lay;
            } else {
                det = 0.6;
            }
            dS = clamp((env * shF * prof * 1.5 - (1.0 - det) * 0.60) * 2.8, 0.0, 1.0) * smoothstep(0.03, 0.16, gr);
        }
    }

    // --- КЕПКА: високі шари, сягають далі вперед за всіх, зростають знизу вгору
    float capEnv = env * (1.0 - smoothstep(1.0, 2.2, s)) * (1.0 - smoothstep(-1.0, -1.6, s)) * smoothstep(0.18, 0.55, gr);
    if (capEnv > 0.002) {
        float yC0 = base + 45.0 + 150.0 * smoothstep(0.1, 0.9, gr) + 80.0 * smoothstep(0.5, 2.2, s);
        float Tc = 90.0 + 140.0 * gr;
        float hc = (y - yC0) / Tc;
        if (hc > 0.0 && hc < 1.0) {
            float prof = smoothstep(0.0, 0.28, hc) * (1.0 - smoothstep(0.5, 1.0, hc));
            float det = 0.6;
            if (full) {
                // витягнуті вздовж лінії смуги
                vec3 qd = vec3(u * 0.0075, y * 0.040 + v * 0.0040, v * 0.026);
                float x1 = 2.0 * noise3(qd + vec3(0.0, P0.w * 0.0003, 0.0)) - 1.0;
                float x2 = 2.0 * noise3(qd * 2.4 + 4.0) - 1.0;
                det = 0.60 * mix(1.0 - abs(x1), 1.0 - x1 * x1, 0.5) + 0.40 * mix(1.0 - abs(x2), 1.0 - x2 * x2, 0.5);
            }
            dC = clamp((capEnv * prof * 1.3 - (1.0 - det) * 0.50) * 2.2, 0.0, 1.0);
        }
    }

    float res = max(dB, max(dS, dC));
    float sum = dB + dS + dC;
    if (sum > 0.001) {
        // основа найтемніша, полиця середня й світліша зверху, кепка темно-сіра
        dark = (dB * 0.90 + dS * 0.42 + dC * 0.50) / sum;
    }
    dark = clamp(dark, 0.0, 1.0) * clamp(env * 1.2, 0.0, 1.0);
    return res;
}

// дощ за полицею: вертикальні пасма, рахується тут, а не з карти (карта грубша)
float sqRain(vec3 p, vec4 a0, vec4 a1) {
    if (a1.w < 1.5) return 0.0;
    float u;
    float v;
    float s;
    sqFrame(p, a0, a1, u, v, s);
    float mu = 1.0 - smoothstep(0.75 * a1.x, 1.05 * a1.x, abs(u));
    float band = smoothstep(0.30, 0.02, s) * (1.0 - smoothstep(-1.0, -1.6, s));
    if (mu * band <= 0.0) return 0.0;
    float strands = noise2(vec2(u * 0.030, v * 0.012 + P0.w * 0.0003));
    return mu * band * a1.z * (0.65 + 0.75 * strands);
}

// чи може промінь зачепити шквал (запас по краях, щоб не втратити тінь від нього)
bool rayHitsSq(vec4 a0, vec4 a1, float t0, float t1, vec3 o, vec3 d) {
    vec2 q0 = o.xz - P1.xy - a0.xy;
    float uo = -q0.x * a0.w + q0.y * a0.z;
    float vo = q0.x * a0.z + q0.y * a0.w;
    float ud = -d.x * a0.w + d.z * a0.z;
    float vd = d.x * a0.z + d.z * a0.w;
    float lh = a1.x;
    float w = a1.y;
    float lo = t0;
    float hi = t1;
    float U = 1.1 * lh + 100.0;
    float vlo = -3.3 * w - 100.0;
    float vhi = 2.60 * w + 170.0;
    if (abs(ud) < 1e-6) { if (abs(uo) > U) return false; }
    else {
        float ta = (-U - uo) / ud;
        float tb = (U - uo) / ud;
        lo = max(lo, min(ta, tb));
        hi = min(hi, max(ta, tb));
    }
    if (abs(vd) < 1e-6) { if (vo < vlo || vo > vhi) return false; }
    else {
        float ta = (vlo - vo) / vd;
        float tb = (vhi - vo) / vd;
        lo = max(lo, min(ta, tb));
        hi = min(hi, max(ta, tb));
    }
    return lo <= hi;
}

// Суперкомірка: темна пухнаста основа, башта з гвинтовою закруткою й менша кепка-ковадло ближче до центру.
// Радіус як частка Su0.z від висоти (yf = 0 низ хмари, 1 верх).
float suProfile(float yf) {
    float r = mix(0.72, 0.46, smoothstep(0.04, 0.30, yf));
    r = mix(r, 0.52, smoothstep(0.35, 0.62, yf));
    r = mix(r, 0.66, smoothstep(0.66, 0.84, yf));   // кепка вужча за колишнє ковадло
    r *= smoothstep(-0.08, 0.0, yf);
    float tp = smoothstep(0.88, 1.02, yf);
    return r * (1.0 - tp * tp);
}

float suDensity(vec3 p, bool full, out float dark) {
    dark = 0.0;
    float amp = Su0.w;
    float R = Su0.z;
    float H = Su1.x;
    float yf = (p.y - (P0.x - 90.0)) / H;
    if (yf < -0.08 || yf > 1.03 || amp < 0.003) return 0.0;
    vec2 d = p.xz - P1.xy - Su0.xy;
    d -= Su1.yz * (max(yf, 0.0) * max(yf, 0.0) * 0.30 * R);
    float rr = suProfile(yf) * R;
    float rho = length(d);
    if (rho > rr * 1.35 + 30.0) return 0.0;
    // закрутка: шум обертається разом з висотою, тож з'являються гвинтові смуги
    float tw = yf * 2.2 + P0.w * 0.00005;
    float cs = cos(tw);
    float sn = sin(tw);
    vec2 dr = vec2(cs * d.x - sn * d.y, sn * d.x + cs * d.y);
    vec3 q = vec3(dr.x * 0.030, p.y * 0.045, dr.y * 0.030);
    float ne = noise3(q * 0.30 + 3.0);
    float rrn = rr * (0.80 + 0.40 * ne) + 4.0;
    float env = (1.0 - smoothstep(0.70, 1.0, rho / rrn)) * amp;
    float vp = smoothstep(-0.08, 0.03, yf) * (1.0 - smoothstep(0.93, 1.03, yf));
    env *= vp;
    if (env <= 0.002) return 0.0;
    float det = 0.6;
    if (full) {
        float x1 = 2.0 * noise3(q + vec3(0.0, P0.w * 0.00045, P0.w * 0.0002)) - 1.0;
        float x2 = 2.0 * noise3(q * 2.3 + 5.0 + vec3(0.0, -P0.w * 0.0008, 0.0)) - 1.0;
        det = 0.62 * mix(1.0 - abs(x1), 1.0 - x1 * x1, 0.6) + 0.38 * mix(1.0 - abs(x2), 1.0 - x2 * x2, 0.6);
        // у кепці горизонтальні шари
        float capZ = smoothstep(0.62, 0.80, yf) * (1.0 - smoothstep(0.92, 1.0, yf));
        det = mix(det, 0.5 + 0.5 * sin(p.y * 0.075 + ne * 6.0), 0.30 * capZ);
    }
    float dn = clamp((env * 1.25 - (1.0 - det) * 0.55) * 2.3, 0.0, 1.0);
    dark = mix(0.90, 0.50, smoothstep(0.05, 0.75, yf)) * clamp(env * 1.3, 0.0, 1.0);
    return dn;
}

bool rayHitsSu(float t0, float t1, vec3 o, vec3 d) {
    float Rb = Su0.z * 1.25 + 60.0;
    vec2 q = o.xz - P1.xy - Su0.xy;
    float a = dot(d.xz, d.xz);
    if (a < 1.0e-8) return dot(q, q) < Rb * Rb;
    float tc = -dot(q, d.xz) / a;
    vec2 cp = q + d.xz * tc;
    float h2 = Rb * Rb - dot(cp, cp);
    if (h2 <= 0.0) return false;
    float hw = sqrt(h2 / a);
    return tc + hw > t0 && tc - hw < t1;
}

float gTerr = 1.0e9;   // відстань до землі вздовж променя

vec4 cloudPass(vec3 dir, vec3 o) {
    gE1 = 0.35 * vec2(cos(P0.w * 0.0009 * 2.0), sin(P0.w * 0.0011 * 2.0));
    gE2 = 0.70 * vec2(cos(P0.w * 0.0009 * 3.0), sin(P0.w * 0.0011 * 3.0));

    if (abs(dir.y) < 0.0005) return vec4(0.0);
    // висока "шквальна" товща лише для променів, які справді проходять крізь шквал
    bool hasSq = false;
    bool hasSu = false;
    if (P3.x > 0.5 || P3.w > 0.5) {
        float sa = ((P0.x - 120.0) - o.y) / dir.y;
        float sb = ((P0.x + P0.y + 560.0) - o.y) / dir.y;
        float sn = max(min(sa, sb), 0.0);
        float sf = min(max(sa, sb), sn + 4200.0);
        if (sf > 0.0 && sn < 7000.0) {
            if (P3.x > 0.5) hasSq = rayHitsSq(SqA0, SqA1, sn, sf, o, dir);
            if (!hasSq && P3.x > 1.5) hasSq = rayHitsSq(SqB0, SqB1, sn, sf, o, dir);
            if (P3.w > 0.5) hasSu = rayHitsSu(sn, sf, o, dir);
        }
    }
    bool tall = hasSq || hasSu;
    float y0 = P0.x - (tall ? 120.0 : 0.0);
    float y1 = P0.x + P0.y + (tall ? 560.0 : 0.0);
    float ta = (y0 - o.y) / dir.y;
    float tb = (y1 - o.y) / dir.y;
    float tn = max(min(ta, tb), 0.0);
    float tf = max(ta, tb);
    if (tf <= 0.0 || tn > 7000.0) return vec4(0.0);
    tf = min(tf, tn + (tall ? 4200.0 : 2400.0));

    // не малюємо хмари за землею
    tf = min(tf, gTerr);
    if (tn >= tf) return vec4(0.0);

    float steps = tall ? min(P1.z * 1.25, 44.0) : P1.z;
    steps = max(steps * (1.0 - 0.25 * smoothstep(1500.0, 4000.0, tn)), 12.0);
    // тонка товща (дивимось угору) не потребує густих кроків
    steps = max(steps * clamp(0.40 + (tf - tn) / 500.0, 0.0, 1.0), 10.0);
    float dt = (tf - tn) / steps;
    // зернистість: інтерліваний шум градієнта + зсув у часі, далі її згладжує розмиття при виведенні на екран
    float jit = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))) + fract(P0.w * 0.618034));
    float t = tn + dt * jit;

    float day = P1.w;
    vec3 sunCol = vec3(1.0, 0.95, 0.84) * (1.15 * day);
    vec3 ambCol = vec3(0.84, 0.90, 1.0) * (0.22 + 0.78 * day);
    vec3 sun = normalize(SunDir.xyz);

    float T = 1.0;
    vec3 col = vec3(0.0);
    for (int i = 0; i < 60; i++) {
        if (float(i) >= steps) break;
        vec3 p = o + dir * t;
        float sS = storm(p.xz - P1.xy);
        float sMap = sS;   // темрява від карти гроз, окремо від шквалу
        float cm = cloudMask(p.xz - P1.xy, sS);
        float dn = 0.0;
        if (cm > 0.03) dn = density(p, cm, sS, true);
        float dkSq = 0.0;
        float dSq = 0.0;
        if (hasSq) {
            float dk1;
            dSq = sqDensity(p, SqA0, SqA1, true, dk1);
            dkSq = dk1;
            if (P3.x > 1.5) {
                float dk2;
                float d2 = sqDensity(p, SqB0, SqB1, true, dk2);
                if (d2 > dSq) { dSq = d2; dkSq = dk2; }
            }
        }
        if (hasSu) {
            float dk3;
            float d3 = suDensity(p, true, dk3);
            if (d3 > dSq) { dSq = d3; dkSq = dk3; }
        }
        float dTot = max(dn, dSq);
        if (dTot > 0.01) {
            // темрява: від грози з карти й від шквалу
            sS = max(sS, dkSq * smoothstep(0.02, 0.25, dSq));
            // скільки хмари між точкою й сонцем
            float l = 0.0;
            if (cm > 0.01) l = 2.0 * density(p + sun * 18.0, cm, sS, false);
            if (hasSq) {
                float dd;
                l += 2.0 * sqDensity(p + sun * 45.0, SqA0, SqA1, false, dd);
                if (P3.x > 1.5) l += 2.0 * sqDensity(p + sun * 45.0, SqB0, SqB1, false, dd);
            }
            if (hasSu) {
                float dd2;
                l += 2.0 * suDensity(p + sun * 45.0, false, dd2);
            }
            // темрява наростає плавно: від білого через світло-сіре до темно-сірого
            // хмари з дощем: світло- або темно-сірі (не чорні); чорними бувають лише шквальні
            float sdk = max(min(pow(clamp(sMap, 0.0, 1.0), 1.35) * 0.85, 0.50), dkSq * smoothstep(0.02, 0.25, dSq));
            float shadow = 0.18 * (1.0 - sdk) + (1.0 - 0.18 * (1.0 - sdk)) * exp(-l * (1.05 + 0.9 * sdk));
            float powder = 1.0 - exp(-dTot * 4.0);
            float cosS = dot(dir, sun);
            float silver = pow(max(cosS, 0.0), 8.0) * 0.6 * shadow;
            float hf = clamp((p.y - P0.x) / (P0.y * (0.45 + 0.55 * cm) * (1.0 + 0.9 * sS)), 0.0, 1.0);
            if (dSq > dn) hf = clamp((p.y - (P0.x - 60.0)) / 400.0, 0.0, 1.0);
            vec3 lit = ambCol * ((0.88 + 0.25 * (1.0 - dTot)) * (0.70 + 0.30 * hf)) * (1.0 - 0.80 * sdk)
                     + sunCol * (shadow * (0.40 + 0.60 * powder) + silver) * (1.0 - 0.80 * sdk);
            lit = vec3(1.0) - exp(-lit * 1.5);   // м'яке плече: біле не вигорає, градієнт видно
            float a = 1.0 - exp(-dTot * dt * 0.05);
            col += T * a * lit;
            T *= 1.0 - a;
            if (T < 0.06) break;
        }
        t += dt;
    }

    // далекі хмари тонуть у серпанку
    float fade = 1.0 - smoothstep(3500.0, 7000.0, tn);
    float alpha = (1.0 - T) * fade;
    return vec4(col * Tint.rgb * fade, alpha);
}

// ---------------------------------------------------------------- торнадо
vec2 funOff(float t) {
    float s = pow(1.0 - t, 1.6);
    float cu = Tn2.z * sin(t * 3.6 + Tn2.w) * min(1.0, t * 6.0);
    return Tn2.xy * s + vec2(cu, 0.45 * cu * cos(t * 3.0 + Tn2.w * 0.8));
}

vec2 rot2(vec2 d, float a) {
    float c = cos(a);
    float s = sin(a);
    return vec2(c * d.x - s * d.y, s * d.x + c * d.y);
}

float billow(float n) {
    float x = 2.0 * n - 1.0;
    return mix(1.0 - abs(x), 1.0 - x * x, 0.6);
}

// густина торнадо: воронка (нитка, що опускається й розширюється), диск-комір під хмарою, пил біля землі, короткі клаптики
float torDensity(vec3 p, float dist, bool full, out float tone) {
    float tt = P0.w;
    float tipY = Tn1.x - Tn1.y * (Tn1.x - Tn0.z);
    float topY = Tn1.x + 20.0;
    vec2 pw = p.xz - P1.xy - Tn0.xy;
    float dF = 0.0;
    float dD = 0.0;
    float dU = 0.0;
    float dP = 0.0;
    float touched = smoothstep(0.92, 1.0, Tn1.y);
    float formed = Tn5.x;

    // --- воронка
    if (p.y > tipY - 2.0 && p.y < topY && Tn1.y > 0.015) {
        float t = clamp((p.y - tipY) / max(topY - tipY, 1.0), 0.0, 1.0);
        vec2 off = funOff(t);
        // кінчик нитки, що ще не торкнувся землі, віє вбік
        off += (1.0 - touched) * (1.0 - t) * (1.0 - t) * 7.0 * vec2(noise2(vec2(tt * 0.002, 3.0)) - 0.5, noise2(vec2(tt * 0.002, 9.0)) - 0.5);
        vec2 d = pw - off;
        float rad = length(d);
        float r = Tn1.w + (Tn1.z - Tn1.w) * pow(t, Tn4.z);
        r = max(r, dist * 0.0022);
        if (rad < r * 2.2 + 2.0) {
            float sw = -Tn5.y * 0.9 * Tn3.x + t * 3.0;
            vec2 dr = rot2(d, sw);
            float det = 0.6;
            float n1 = noise3(vec3(dr / (r + 3.0) * 1.8, p.y * 0.045 + tt * 0.0006));
            float bl = billow(n1);
            if (full) {
                float n2 = noise3(vec3(dr / (r + 3.0) * 4.2, p.y * 0.09 - tt * 0.0012) + 5.0);
                det = 0.62 * bl + 0.38 * billow(n2);
            } else {
                det = 0.7 * bl + 0.3;
            }
            float rn = r * (0.80 + 0.50 * bl);
            float env = 1.0 - smoothstep(0.55, 1.0, rad / rn);
            // нитка рветься: шматочки відриваються від кінця, поки воронка не торкнулася землі
            float piece = smoothstep(0.30, 0.58, noise3(vec3(0.0, p.y * 0.10 + tt * 0.0035, floor(tt * 0.01)) + 11.0));
            float tearZone = (1.0 - touched) * (1.0 - smoothstep(0.0, 0.5, t));
            env *= mix(1.0, piece, tearZone);
            float vert = smoothstep(0.0, 0.03, t) * (1.0 - smoothstep(0.97, 1.0, t));
            dF = clamp((env * 1.5 - (1.0 - det) * 0.5) * 2.2, 0.0, 1.0) * vert * (0.55 + 0.45 * formed);
        }
    }

    // --- диск-комір стіни-хмари: звужується й опускається разом із воронкою
    if (Tn3.z > 0.01) {
        float yTopW = P0.x - 100.0;
        float yBotW = Tn1.x - 14.0 * smoothstep(0.0, 1.0, Tn1.y);
        float hh = (p.y - yBotW) / max(yTopW - yBotW, 1.0);
        if (hh > 0.0 && hh < 1.0) {
            float rW = Tn3.y * (0.50 + 0.50 * smoothstep(0.0, 0.8, hh));
            float rad = length(pw);
            if (rad < rW * 1.5) {
                vec2 dr = rot2(pw, -Tn3.x * 1.3);
                float n = noise3(vec3(dr * 0.030, p.y * 0.04 + tt * 0.0004));
                float bl = billow(n);
                float det = 0.6;
                if (full) {
                    float n2 = noise3(vec3(dr * 0.075, p.y * 0.09 - tt * 0.0010) + 4.0);
                    det = 0.6 * bl + 0.4 * billow(n2);
                } else {
                    det = 0.7 * bl + 0.3;
                }
                float rn = rW * (0.72 + 0.50 * bl);
                float env = (1.0 - smoothstep(0.55, 1.0, rad / rn)) * smoothstep(0.0, 0.18, hh) * (1.0 - smoothstep(0.88, 1.0, hh)) * Tn3.z;
                dD = clamp((env * 1.3 - (1.0 - det) * 0.55) * 2.0, 0.0, 1.0);
            }
        }
    }

    // --- пил біля землі: мінливий за прозорістю, пухнастий
    if (Tn4.w > 0.01) {
        float hh = (p.y - Tn0.z) / Tn4.y;
        if (hh > -0.05 && hh < 1.15) {
            float h1 = clamp(hh, 0.0, 1.0);
            float rr = Tn4.x * mix(1.0, 0.30, pow(h1, 0.8)) * (1.0 + 0.15 * sin(h1 * 6.0));
            vec2 d = pw - Tn2.xy * (1.0 - h1);
            float rad = length(d);
            if (rad < rr * 1.6) {
                vec2 dr = rot2(d, -Tn5.y * 0.35 * Tn3.x - h1 * 1.5);
                float n = noise3(vec3(dr * 0.050, p.y * 0.06 + tt * 0.0007) + 20.0);
                float bl = billow(n);
                float fine = full ? noise3(vec3(dr * 0.13, p.y * 0.12 - tt * 0.0016) + 31.0) : 0.5;
                float rn = rr * (0.60 + 0.60 * bl);
                float env = 1.0 - smoothstep(0.30, 1.0, rad / rn);
                float vary = smoothstep(0.20, 0.80, noise3(vec3(dr * 0.012 + tt * 0.0004, p.y * 0.02 + 7.0)));
                dU = clamp(env * (1.0 - smoothstep(0.35, 1.0, h1)) * Tn4.w * (0.25 + 1.0 * vary) * (0.65 + 0.7 * fine) * 1.5, 0.0, 1.0);
            }
        }
    }

    // --- клаптики: з'являються й зникають приблизно за секунду
    if (full && Tn1.y > 0.25) {
        for (int i = 0; i < 3; i++) {
            float ph0 = tt / 22.0 + float(i) * 0.37;
            float slot = floor(ph0);
            float ph = ph0 - slot;
            float h1 = hash12(vec2(slot * 1.7 + float(i) * 13.1, Tn5.w));
            float h2 = hash12(vec2(slot * 3.1 + float(i) * 5.7, Tn5.w + 4.0));
            float h3 = hash12(vec2(slot * 2.3 + float(i) * 9.3, Tn5.w + 9.0));
            float yp = mix(tipY + 0.1 * (topY - tipY), topY + 10.0, h1);
            float tp = clamp((yp - tipY) / max(topY - tipY, 1.0), 0.0, 1.0);
            float rf = Tn1.w + (Tn1.z - Tn1.w) * pow(tp, Tn4.z);
            float a = h2 * 6.2832;
            vec2 c = funOff(tp) + vec2(cos(a), sin(a)) * (rf * (1.3 + 1.5 * h3) + 3.0);
            float rp = 3.0 + rf * 0.9 + 6.0 * h3;
            vec3 dd = vec3(pw - c, (p.y - yp) * 1.4);
            float g = 1.0 - smoothstep(0.3, 1.0, length(dd) / rp);
            dP = max(dP, g * sin(3.1416 * ph) * 0.8 * (0.4 + 0.6 * touched));
        }
    }

    float sum = dF + dD + dU + dP;
    float res = max(max(dF, dD), max(dU, dP));
    if (sum > 0.001) {
        // воронка трохи світліша за диск, пил найсвітліший; усе сіре з легким синім відтінком
        tone = (dF * (0.30 + 0.26 * formed) + dD * 0.34 + dU * 0.44 + dP * 0.40) / sum;
    } else {
        tone = 0.4;
    }
    return res;
}

vec4 torPass(vec3 dir, vec3 o) {
    if (Tn0.w < 0.5) return vec4(0.0);
    float Rb = max(max(Tn3.y * 1.15, Tn4.x * 1.45), Tn1.z * 2.0) + 45.0 + length(Tn2.xy);
    vec2 q = o.xz - P1.xy - Tn0.xy;
    float a = dot(dir.xz, dir.xz);
    float tn = 0.0;
    float tf = 7000.0;
    if (a < 1.0e-8) {
        if (dot(q, q) > Rb * Rb) return vec4(0.0);
    } else {
        float tc = -dot(q, dir.xz) / a;
        vec2 cp = q + dir.xz * tc;
        float h2 = Rb * Rb - dot(cp, cp);
        if (h2 <= 0.0) return vec4(0.0);
        float hw = sqrt(h2 / a);
        tn = max(tc - hw, 0.0);
        tf = tc + hw;
    }
    float yLo = Tn0.z - 3.0;
    float yHi = P0.x - 90.0;
    if (abs(dir.y) > 0.0005) {
        float ta = (yLo - o.y) / dir.y;
        float tb = (yHi - o.y) / dir.y;
        tn = max(tn, min(ta, tb));
        tf = min(tf, max(ta, tb));
    } else if (o.y < yLo || o.y > yHi) return vec4(0.0);
    tf = min(tf, gTerr);
    if (tf <= tn || tn > 6500.0) return vec4(0.0);
    float steps = clamp((tf - tn) / 7.0, 14.0, 46.0);
    float dt = (tf - tn) / steps;
    float jit = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))) + fract(P0.w * 0.4142));
    float t = tn + dt * jit;
    float day = P1.w;
    vec3 sun = normalize(SunDir.xyz);
    float T = 1.0;
    vec3 col = vec3(0.0);
    for (int i = 0; i < 46; i++) {
        if (float(i) >= steps) break;
        vec3 p = o + dir * t;
        float tone;
        float d = torDensity(p, t, true, tone);
        if (d > 0.01) {
            float ts;
            float l = torDensity(p + sun * 10.0, t, false, ts);
            float sh = exp(-l * 1.2);
            vec3 lit = vec3(0.92, 0.98, 1.10) * tone * (0.28 + 0.72 * day) * (0.55 + 0.45 * sh) * (1.0 + 1.6 * Tn3.w);
            lit = vec3(1.0) - exp(-lit * 1.6);
            float al = 1.0 - exp(-d * dt * 0.16);
            col += T * al * lit;
            T *= 1.0 - al;
            if (T < 0.04) break;
        }
        t += dt;
    }
    float fade = 1.0 - smoothstep(4500.0, 6500.0, tn);
    return vec4(col * Tint.rgb * fade, (1.0 - T) * fade);
}

// дощовий серпанок: об'єм від землі до низу хмар, видно здалеку, всередині оточує. Хмари над головою крізь нього видно.
float fogAt(vec3 p, float tt, float camD, out float g) {
    g = stormMap(p.xz - P1.xy).y;
    if (P3.x > 0.5) {
        g = max(g, sqRain(p, SqA0, SqA1));
        if (P3.x > 1.5) g = max(g, sqRain(p, SqB0, SqB1));
    }
    if (g < 0.01) return 0.0;
    float top = P0.x - (P3.w > 0.5 ? 100.0 : (P3.x > 0.5 ? 70.0 : 12.0));
    float topFade = 1.0 - smoothstep(top - 70.0, top, p.y);
    vec2 c = p.xz - P1.xy;
    // окремі стовпи (~40-60 блоків) з проміжками між ними, від землі до хмар
    float col = noise2(c * 0.021 + vec2(tt * 0.0004, tt * 0.0001)) * 0.7 + noise2(c * 0.055 + vec2(-tt * 0.0006, 0.0)) * 0.3;
    float colMask = smoothstep(0.30, 0.68, col);
    float strand = noise2(c * 0.045 + vec2(tt * 0.0008, 0.0));
    return smoothstep(0.03, 0.55, g) * (0.28 + 1.05 * colMask) * (0.80 + 0.40 * strand) * topFade;
}

vec4 fogPass(vec3 dir, vec3 o) {
    if (P3.y < 0.5) return vec4(0.0, 0.0, 0.0, 1.0);
    float yTop = P0.x - 12.0;
    float yBot = o.y - 64.0;   // від землі навколо гравця (земля обрізає промінь сама)
    float ta;
    float tb;
    if (abs(dir.y) < 0.0005) {
        if (o.y < yBot || o.y > yTop) return vec4(0.0, 0.0, 0.0, 1.0);
        ta = 0.0;
        tb = 1.0e9;
    } else {
        float t1 = (yBot - o.y) / dir.y;
        float t2 = (yTop - o.y) / dir.y;
        ta = max(min(t1, t2), 0.0);
        tb = max(t1, t2);
    }
    tb = min(min(tb, gTerr), 5000.0);
    if (tb <= ta) return vec4(0.0, 0.0, 0.0, 1.0);
    const int N = 16;
    float jit = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))) + fract(P0.w * 0.7548));
    float day = P1.w;
    vec3 base = vec3(0.50, 0.54, 0.60) * (0.20 + 0.80 * day);
    if (P3.z > 0.5) base = vec3(0.86, 0.89, 0.94) * (0.35 + 0.65 * day);   // завіса снігу біла
    float T = 1.0;
    vec3 col = vec3(0.0);
    float prev = 0.0;
    for (int i = 0; i < N; i++) {
        // густіші кроки біля камери
        float u = (float(i) + 0.5 + (jit - 0.5)) / float(N);
        float tt2 = ta + (tb - ta) * u * u;
        float len = (tb - ta) * 2.0 * u / float(N);
        vec3 p = o + dir * tt2;
        float g;
        float d = fogAt(p, P0.w, tt2, g);
        if (d > 0.001) {
            float a = 1.0 - exp(-d * len * 0.055);
            vec3 lit = base * (1.0 - 0.55 * min(g, 1.0));
            col += T * a * lit;
            T *= 1.0 - a;
            if (T < 0.02) break;
        }
    }
    return vec4(col * Tint.rgb * 1.25, T);
}

void main() {
    vec4 far4 = InvPV * vec4(ndc, 1.0, 1.0);
    vec3 dir = normalize(far4.xyz / far4.w);
    vec3 o = CamPos.xyz;
    vec2 uv = ndc * 0.5 + 0.5;
    float dz = texture(Depth, uv).r;
    if (dz < 1.0) {
        vec4 wp = InvPV * vec4(ndc, dz * 2.0 - 1.0, 1.0);
        gTerr = length(wp.xyz / wp.w);
    }
    vec4 cl = cloudPass(dir, o);
    // торнадо під хмарами: поверх них, але за дощовим серпанком
    vec4 tr = torPass(dir, o);
    cl = vec4(tr.rgb + (1.0 - tr.a) * cl.rgb, 1.0 - (1.0 - tr.a) * (1.0 - cl.a));
    vec4 fg = fogPass(dir, o);
    // серпанок між камерою й усім, що за ним: хмарами й землею
    float aTot = 1.0 - fg.a * (1.0 - cl.a);
    if (aTot < 0.002) discard;
    fragColor = vec4(fg.rgb + fg.a * cl.rgb, aTot);
}
