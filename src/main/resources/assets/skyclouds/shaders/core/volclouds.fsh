#version 150

// Прототип об'ємних хмар: промінь проходить шар хмар, густина з шуму, світло від сонця через кілька проб.
uniform sampler2D Depth;
uniform sampler2D Storm;   // R: інтенсивність гроз із моду (CPU)
uniform mat4 InvPV;
uniform vec4 CamPos;   // xyz: камера у світі
uniform vec4 P0;       // x: низ шару, y: товщина, z: покриття 0..1, w: час (тіки)
uniform vec4 P1;       // xy: зсув вітру, z: кількість кроків, w: день 0..1
uniform vec4 P2;       // xy: центр карти гроз (простір хмар), z: півсторона, w: є грози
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

float fbm2(vec2 p) {
    float s = 0.0;
    float a = 0.5;
    for (int i = 0; i < 3; i++) {
        s += a * noise2(p);
        p = p * 2.03 + 11.1;
        a *= 0.5;
    }
    return s / 0.875;
}

// білінійна вибірка вручну: на деяких драйверах фільтр текстури не діє, і виходять квадрати
float stormTexel(vec2 uv) {
    return texture(Storm, uv).r;
}

float storm(vec2 cxz) {
    vec2 uv = (cxz - P2.xy) / (2.0 * P2.z) + 0.5;
    if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) return 0.0;
    vec2 sz = vec2(textureSize(Storm, 0));
    vec2 t = uv * sz - 0.5;
    vec2 f = fract(t);
    vec2 b = (floor(t) + 0.5) / sz;
    vec2 o = 1.0 / sz;
    float v = mix(mix(stormTexel(b), stormTexel(b + vec2(o.x, 0.0)), f.x),
                  mix(stormTexel(b + vec2(0.0, o.y)), stormTexel(b + o), f.x), f.y);
    return smoothstep(0.0, 1.0, v) * P2.w;
}

float cloudMask(vec2 xz, float sv) {
    float m = fbm2(xz * 0.0016 + vec2(P0.w * 0.00002, 0.0));
    float lo = 1.0 - P0.z - 0.10;
    float cm = smoothstep(lo, lo + 0.30, m);
    // під грозою хмара є завжди, навіть якщо звичайного покриття там нема
    return max(cm, smoothstep(0.02, 0.30, sv));
}

// густина в точці світу; s: інтенсивність грози в цій точці; full: повна деталізація (для світла достатньо спрощеної)
float density(vec3 p, float cm, float s, bool full) {
    float th = P0.y * (0.45 + 0.55 * cm) * (1.0 + 0.9 * s);
    float h = (p.y - P0.x) / th;
    if (h <= 0.0 || h >= 1.0) return 0.0;
    float profile = smoothstep(0.0, 0.10, h) * (1.0 - smoothstep(0.35, 1.0, h));
    vec3 q = vec3(p.x - P1.x, p.y, p.z - P1.y) * 0.045;
    // "пухнасті" шари: 1-|2n-1| дає округлі горбки з гострими западинами
    float n1 = 1.0 - abs(2.0 * noise3(q) - 1.0);
    float det;
    if (full) {
        float n2 = 1.0 - abs(2.0 * noise3(q * 2.3 + 5.0) - 1.0);
        det = 0.55 * n1 + 0.30 * n2 + 0.15 * noise3(q * 5.1 + 9.0);
    } else {
        det = 0.75 * n1 + 0.25;
    }
    float d = cm * profile * (1.35 + 0.6 * s) - (1.0 - det) * (0.55 - 0.25 * s);
    return clamp(d * 2.6, 0.0, 1.0);
}

void main() {
    vec4 far4 = InvPV * vec4(ndc, 1.0, 1.0);
    vec3 dir = normalize(far4.xyz / far4.w);
    vec3 o = CamPos.xyz;

    float y0 = P0.x;
    float y1 = P0.x + P0.y;
    if (abs(dir.y) < 0.0005) discard;
    float ta = (y0 - o.y) / dir.y;
    float tb = (y1 - o.y) / dir.y;
    float tn = max(min(ta, tb), 0.0);
    float tf = max(ta, tb);
    if (tf <= 0.0 || tn > 7000.0) discard;
    tf = min(tf, tn + 2400.0);

    // не малюємо хмари за землею
    vec2 uv = ndc * 0.5 + 0.5;
    float dz = texture(Depth, uv).r;
    if (dz < 1.0) {
        vec4 wp = InvPV * vec4(ndc, dz * 2.0 - 1.0, 1.0);
        float terr = length(wp.xyz / wp.w);
        tf = min(tf, terr);
    }
    if (tn >= tf) discard;

    float steps = P1.z;
    float dt = (tf - tn) / steps;
    // зернистість: інтерліваний шум градієнта + зсув у часі, далі її згладжує розмиття при виведенні на екран
    float jit = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))) + fract(P0.w * 0.618034));
    float t = tn + dt * jit;

    float day = P1.w;
    vec3 sunCol = vec3(1.0, 0.95, 0.84) * (1.15 * day);
    vec3 ambCol = vec3(0.80, 0.88, 1.0) * (0.22 + 0.78 * day);
    vec3 sun = normalize(SunDir.xyz);

    float T = 1.0;
    vec3 col = vec3(0.0);
    for (int i = 0; i < 40; i++) {
        if (float(i) >= steps) break;
        vec3 p = o + dir * t;
        float sS = storm(p.xz - P1.xy);
        float cm = cloudMask(p.xz - P1.xy, sS);
        if (cm > 0.01) {
            float dn = density(p, cm, sS, true);
            if (dn > 0.01) {
                // скільки хмари між точкою й сонцем (покриття й грозу беремо з поточної точки: вони змінюються повільно)
                float l = density(p + sun * 10.0, cm, sS, false)
                        + density(p + sun * 30.0, cm, sS, false);
                float shadow = exp(-l * (1.25 + 0.9 * sS));
                float powder = 1.0 - exp(-dn * 4.0);
                float cosS = dot(dir, sun);
                float silver = pow(max(cosS, 0.0), 8.0) * 0.6 * shadow;
                float hf = clamp((p.y - P0.x) / (P0.y * (0.45 + 0.55 * cm) * (1.0 + 0.9 * sS)), 0.0, 1.0);
                vec3 lit = ambCol * ((0.80 + 0.25 * (1.0 - dn)) * (0.62 + 0.38 * hf)) * (1.0 - 0.60 * sS)
                         + sunCol * (shadow * (0.40 + 0.60 * powder) + silver) * (1.0 - 0.55 * sS);
                float a = 1.0 - exp(-dn * dt * 0.05);
                col += T * a * lit;
                T *= 1.0 - a;
                if (T < 0.03) break;
            }
        }
        t += dt;
    }

    // далекі хмари тонуть у серпанку
    float fade = 1.0 - smoothstep(3500.0, 7000.0, tn);
    float alpha = (1.0 - T) * fade;
    fragColor = vec4(col * Tint.rgb * fade, alpha);
}
