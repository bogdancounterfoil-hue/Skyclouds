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
    vec4 fg = fogPass(dir, o);
    // серпанок між камерою й усім, що за ним: хмарами й землею
    float aTot = 1.0 - fg.a * (1.0 - cl.a);
    if (aTot < 0.002) discard;
    fragColor = vec4(fg.rgb + fg.a * cl.rgb, aTot);
}
