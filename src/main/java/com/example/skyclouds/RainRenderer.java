package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Локальний дощ: падає тільки там, де над головою шторм, і рухається разом із хмарами.
 * Краплі стоять на сітці в світі, тому не "їздять" за гравцем. Вітер нахиляє краплі.
 */
final class RainRenderer {
    private static final int RADIUS = 26;      // радіус дощу навколо гравця, блоків
    private static final int COL = 2;          // крок колонок крапель у звичайний дощ
    private static final float FALL_H = 40.0f; // висота зони падіння над землею
    private static double fallAcc;
    private static float lastFallTime;
    private static final float SPEED = 1.1f;   // швидкість падіння, блоків за тік
    private static final float LEN = 1.7f;     // довжина смужки
    private static final float SPLASH_LEN = 7.0f;  // довжина бризок у "висоті падіння" (~6 тіків)
    private static final int NODE = 4;         // крок сітки інтенсивності

    private static final float[] GRID_BIG = new float[((2 * (RADIUS + 8)) / NODE + 5) * ((2 * (RADIUS + 8)) / NODE + 5)];
    private static VertexBuffer buffer;
    private static long lastSound = -1L;
    private static long lastHard = -1000L;

    private RainRenderer() {}

    // кеш колонок: рахуємо рідко (раз на 4 тіки або коли гравець зсунувся), а не щокадру
    private static final int MAXC = 2800;
    private static final float[] CPX = new float[MAXC];
    private static final float[] CPZ = new float[MAXC];
    private static final float[] CGR = new float[MAXC];
    private static final float[] CIN = new float[MAXC];
    private static final float[] CPH = new float[MAXC];
    private static int ccount;
    private static long cacheTick = -100L;
    private static double cacheX = 1.0e9;
    private static double cacheZ = 1.0e9;
    private static int cacheStep = -1;
    private static float cacheHeavy;
    private static boolean cacheAny;

    static void render(ClientLevel level, Vec3 cam, double windX, double windZ, float time, double coverage,
                       int cloudBase, Matrix4f mv, Matrix4f proj, long gameTime) {
        float base = 1.0f - (float) coverage;
        boolean refresh = gameTime - cacheTick >= 4L || gameTime < cacheTick
                || Math.abs(cam.x - cacheX) > 3.0 || Math.abs(cam.z - cacheZ) > 3.0;
        float heavy = cacheHeavy;
        if (refresh) {
            heavy = Storms.squallRain((float) (cam.x - windX), (float) (cam.z - windZ), time);
            heavy = Math.max(heavy, Storms.tornadoRain((float) (cam.x - windX), (float) (cam.z - windZ), time));
            rebuildColumns(level, cam, windX, windZ, time, base, heavy, cloudBase);
            cacheTick = gameTime;
            cacheX = cam.x;
            cacheZ = cam.z;
            cacheHeavy = heavy;
        }
        playSound(level, cam, windX, windZ, time, base, gameTime, heavy);
        if (!cacheAny || ccount == 0 || StormFog.inside() > 0.5f) return;
        final boolean snow = Seasons.snowing(gameTime);
        // сніг у сильний вітер: швидкий, майже горизонтальний, зі смугами (метіль), а не спокійні пластівці
        final float ws = Storms.smooth01((float) Math.sqrt((Wind.localX() * Wind.localX() + Wind.localZ() * Wind.localZ()) * (1.0 + 0.8 * heavy) * (1.0 + 0.8 * heavy)) * 7.0f);
        float len = snow ? 0.14f + 0.10f * heavy + 1.1f * ws : (LEN + 1.4f * heavy) * (1.0f + 0.5f * Storms.smooth01(heavy + (float) Math.sqrt(Wind.localX() * Wind.localX() + Wind.localZ() * Wind.localZ()) * 6.0f));
        // вітер нахиляє краплі: тангенс кута від вертикалі росте з силою вітру (разом з вітром торнадо)
        double wxs = Wind.localX() * (1.0 + 0.8 * heavy);
        double wzs = Wind.localZ() * (1.0 + 0.8 * heavy);
        double wsp = Math.sqrt(wxs * wxs + wzs * wzs);
        // у сильний вітер і зливу краплі летять набагато швидше (до ~3 разів); фаза накопичується, тож стрибків немає
        final float fallSpeed = snow ? 0.20f * (1.0f + 3.2f * ws + 0.8f * heavy) : SPEED * (1.0f + 1.3f * Storms.smooth01((float) wsp * 7.0f) + 0.7f * heavy);
        float dtF = time - lastFallTime;
        lastFallTime = time;
        if (dtF < 0.0f || dtF > 10.0f) dtF = 0.0f;
        fallAcc += dtF * fallSpeed;
        float tilt = snow ? (float) Math.min(2.2, wsp * 24.0 + 0.6 * heavy) : (float) Math.min(1.3, wsp * 9.0 + 0.35 * heavy * Math.min(1.0, wsp * 20.0)); // 1.3 ~ 52 градуси: довгі пласкі смуги ніби розмазані
        float dirX = wsp > 1.0e-6 ? (float) (wxs / wsp) : 0.0f;
        float dirZ = wsp > 1.0e-6 ? (float) (wzs / wsp) : 0.0f;
        float slantX = -dirX * tilt * len;
        float slantZ = -dirZ * tilt * len;

        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        float camX = (float) cam.x;
        float camZ = (float) cam.z;
        float camY = (float) cam.y;
        float r2max = (float) (RADIUS * RADIUS);
        int quads = 0;
        final int reps = snow ? 2 : 1;
        for (int ii = 0; ii < ccount * reps; ii++) {
            int i = ii / reps;
            int rep = ii % reps;
            float yBottom = CGR[i];
            float phase = rep == 0 ? CPH[i] : (CPH[i] + 0.5f) % 1.0f;
            // сніг падає з самої хмари (до ~110 блоків), дощ із нижчої зони
            float FALL_H = snow ? Math.min(110.0f, Math.max(RainRenderer.FALL_H, cloudBase - yBottom - 3.0f)) * (1.0f - 0.55f * ws) : RainRenderer.FALL_H;
            float f = (float) ((phase * FALL_H + fallAcc) % FALL_H);
            float y0 = yBottom + FALL_H - f - len;
            if (y0 < yBottom) y0 = yBottom;
            float hAbove = y0 - yBottom;
            float dx = CPX[i] - dirX * tilt * hAbove - camX;
            float dz = CPZ[i] - dirZ * tilt * hAbove - camZ;
            if (snow) {
                // пластівці колихаються: кружляють у повітрі, а не падають прямо
                dx += (float) Math.sin(time * 0.045f + phase * 40.0f) * 0.9f * (1.0f - ws);
                dz += (float) Math.cos(time * 0.037f + phase * 53.0f) * 0.9f * (1.0f - ws);
            }
            float dist2 = dx * dx + dz * dz;
            if (dist2 > r2max || dist2 < 1.0f) continue;
            float inten = CIN[i];
            float dist = Mth.sqrt(dist2);
            // краплі тонкі, пластівці дрібні й круглі; здалеку трохи ширші, щоб не пропадали
            float hw = snow ? (0.035f + 0.0011f * dist) * (1.0f + 0.3f * heavy)
                    : (0.011f + 0.0016f * dist) * (1.0f + 0.3f * heavy);
            float inv = hw / dist;
            float perpX = -dz * inv;
            float perpZ = dx * inv;

            // бризки: коли крапля влучає в землю, навколо розлітаються дрібні краплини
            if (!snow && dist < 16.0f) {
                float g = (f - (FALL_H - len) + FALL_H) % FALL_H;
                float age = g / SPLASH_LEN;
                if (age < 1.0f && rnd((int) CPX[i], (int) CPZ[i], 7) < 0.7f) {
                    float sa = (int) ((150.0f + 60.0f * heavy) * (1.0f - age) * (0.5f + 0.5f * inten));
                    int sc = ((int) sa << 24) | (215 << 16) | (228 << 8) | 245;
                    float rr = 0.06f + 0.32f * (float) Math.sqrt(age);
                    float up = 0.42f * 4.0f * age * (1.0f - age);
                    float sw = 0.028f / dist;
                    float spx = -(CPZ[i] - camZ) * sw;
                    float spz = (CPX[i] - camX) * sw;
                    float sy = yBottom + 0.03f + up - camY;
                    for (int q = 0; q < 5; q++) {
                        float an = q * 1.2566f + CPH[i] * 6.28f;
                        float ox = (float) Math.cos(an) * rr;
                        float oz = (float) Math.sin(an) * rr;
                        float cx2 = CPX[i] - camX + ox;
                        float cz2 = CPZ[i] - camZ + oz;
                        bb.addVertex(cx2 - spx, sy, cz2 - spz).setColor(sc);
                        bb.addVertex(cx2 + spx, sy, cz2 + spz).setColor(sc);
                        bb.addVertex(cx2 + spx, sy + 0.09f, cz2 + spz).setColor(sc);
                        bb.addVertex(cx2 - spx, sy + 0.09f, cz2 - spz).setColor(sc);
                        quads++;
                    }
                }
            }
            int alpha = (int) ((snow ? 215.0f : 150.0f + 70.0f * heavy) * (0.5f + 0.5f * inten));
            int rgb = snow ? (245 << 16) | (248 << 8) | 255 : (150 << 16) | (158 << 8) | 172;
            int cBottom = (alpha << 24) | rgb;
            int cTop = ((alpha / (snow ? 1 : 2)) << 24) | rgb;

            float ry0 = y0 - camY;
            float ry1 = ry0 + len;
            bb.addVertex(dx - perpX, ry0, dz - perpZ).setColor(cBottom);
            bb.addVertex(dx + perpX, ry0, dz + perpZ).setColor(cBottom);
            bb.addVertex(dx + perpX + slantX, ry1, dz + perpZ + slantZ).setColor(cTop);
            bb.addVertex(dx - perpX + slantX, ry1, dz - perpZ + slantZ).setColor(cTop);
            quads++;
        }
        if (quads == 0) return;

        MeshData mesh = bb.build();
        if (mesh == null) return;

        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        RenderSystem.depthMask(false);
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, proj, RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.depthMask(true);
    }

    private static void rebuildColumns(ClientLevel level, Vec3 cam, double windX, double windZ, float time,
                                       float base, float heavy, int cloudBase) {
        ccount = 0;
        cacheAny = false;
        int step = heavy > 0.25f ? 1 : COL;
        int pad = 8;   // запас на нахил: колонка може бути далі за радіус, а крапля — у ньому
        int gx0 = Mth.floor((cam.x - RADIUS - pad - NODE) / NODE) * NODE;
        int gz0 = Mth.floor((cam.z - RADIUS - pad - NODE) / NODE) * NODE;
        int gsz = (2 * (RADIUS + pad)) / NODE + 5;
        float[] grid = GRID_BIG;
        for (int i = 0; i < gsz; i++) {
            float wx = gx0 + i * NODE;
            for (int j = 0; j < gsz; j++) {
                float wz = gz0 + j * NODE;
                float v = rainAt(wx, wz, windX, windZ, time, base);
                grid[i * gsz + j] = v;
                if (v > 0.01f) cacheAny = true;
            }
        }
        if (!cacheAny) return;

        int R = RADIUS + pad;
        int cx0 = Mth.floor((cam.x - R) / step) * step;
        int cz0 = Mth.floor((cam.z - R) / step) * step;
        int steps = (2 * R) / step + 2;
        float camX = (float) cam.x;
        float camZ = (float) cam.z;
        for (int a = 0; a < steps; a++) {
            int bx = cx0 + a * step;
            for (int c = 0; c < steps; c++) {
                int bz = cz0 + c * step;
                float px = bx + rnd(bx, bz, 1) * step;
                float pz = bz + rnd(bx, bz, 2) * step;
                float dx = px - camX;
                float dz = pz - camZ;
                if (dx * dx + dz * dz > (float) (R * R)) continue;

                float fx = (px - gx0) / NODE;
                float fz = (pz - gz0) / NODE;
                int ix = Mth.clamp((int) fx, 0, gsz - 2);
                int iz = Mth.clamp((int) fz, 0, gsz - 2);
                float tx = Mth.clamp(fx - ix, 0.0f, 1.0f);
                float tz = Mth.clamp(fz - iz, 0.0f, 1.0f);
                float inten = Mth.lerp(tz, Mth.lerp(tx, grid[ix * gsz + iz], grid[(ix + 1) * gsz + iz]),
                        Mth.lerp(tx, grid[ix * gsz + iz + 1], grid[(ix + 1) * gsz + iz + 1]));
                if (inten <= 0.01f) continue;
                if (rnd(bx, bz, 3) > Math.min(1.0f, inten * (0.7f + 1.6f * heavy))) continue;

                int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, Mth.floor(px), Mth.floor(pz));
                if (ground + 2.0f > cloudBase) continue;
                if (ccount >= MAXC) return;
                CPX[ccount] = px;
                CPZ[ccount] = pz;
                CGR[ccount] = ground;
                CIN[ccount] = inten;
                CPH[ccount] = rnd(bx, bz, 4);
                ccount++;
            }
        }
    }

    static void clear() {
        cacheTick = -100L;
        ccount = 0;
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
    }

    /** Сила дощу 0..1 у світовій точці: потрібні і шторм, і справді густа хмара над нею. */
    static float rainAt(float wx, float wz, double windX, double windZ, float time, float base) {
        float xs = (float) (wx - windX);
        float zs = (float) (wz - windZ);
        float s = Storms.rainIntensity(xs, zs, time);
        if (s <= 0.02f) return 0.0f;
        float d = CloudRenderer.density(xs, zs, time, 4, s);
        float t = Mth.clamp((d - base) / 0.25f, 0.0f, 1.0f);
        float thick = Storms.smooth01((t - 0.2f) / 0.5f);
        return Mth.clamp((s - 0.08f) / 0.5f, 0.0f, 1.0f) * thick;
    }

    private static void playSound(ClientLevel level, Vec3 cam, double windX, double windZ, float time, float base,
                                  long gameTime, float heavy) {
        if (gameTime == lastSound || gameTime % 8L != 0L) return;
        lastSound = gameTime;
        float inten = rainAt((float) cam.x, (float) cam.z, windX, windZ, time, base);
        if (inten < 0.05f) return;
        BlockPos pos = BlockPos.containing(cam.x, cam.y, cam.z);
        if (Seasons.snowing(gameTime)) {
            // сніг: вітер без дзвону крапель; на сервер раз на 2 с іде звіт, скільки снігу випало тут
            if (gameTime % 16L == 0L && level.canSeeSky(pos)) ClientNet.sendSnow(inten, heavy);
            return;
        }
        // на сервер раз на 2 с іде звіт про дощ (повені й холодний дощ)
        if (gameTime % 16L == 0L && inten > 0.2f && level.canSeeSky(pos)) ClientNet.sendRain(inten, heavy, Seasons.freezingRain());
        // сильний вітер (або густа злива): гучні удари крапель по землі, дахах і склу
        double lwx = Wind.localX();
        double lwz = Wind.localZ();
        float gust = (float) Math.sqrt(lwx * lwx + lwz * lwz) * 5.0f;
        float strong = Math.max(Storms.smooth01((gust - 0.3f) / 0.7f), heavy * 0.9f);
        if (strong > 0.05f && gameTime - lastHard >= 52L) {
            lastHard = gameTime;
            boolean open = level.canSeeSky(pos);
            // у циклоні удари глухі: нижчий тон і трохи тихіше, без дзвону
            float dull = 0.0f;
            for (int q = 0; q < Storms.activeSize(); q++) {
                Storms.Cell cc = Storms.active(q);
                if (cc.cy) dull = Math.max(dull, cc.cyRain((float) (cam.x - windX), (float) (cam.z - windZ), time));
            }
            level.playLocalSound(pos, ModBlocks.RAIN_HARD_SOUND.get(), SoundSource.WEATHER,
                    (open ? 0.35f + 1.1f * strong : 0.12f + 0.45f * strong) * Math.min(1.0f, 0.4f + inten) * (1.0f - 0.3f * dull),
                    (open ? 1.0f : 0.8f) * (1.0f - 0.45f * dull) * (0.96f + 0.08f * (float) Math.random()), false);
        }
        if (level.canSeeSky(pos)) {
            level.playLocalSound(pos, SoundEvents.WEATHER_RAIN_ABOVE, SoundSource.WEATHER,
                    0.1f + 0.25f * inten + 0.55f * heavy, 1.14f + 0.10f * (float) Math.random(), false);
        } else {
            level.playLocalSound(pos, SoundEvents.WEATHER_RAIN, SoundSource.WEATHER,
                    0.05f + 0.15f * inten + 0.35f * heavy, 1.10f + 0.08f * (float) Math.random(), false);
        }
    }

    private static float rnd(int x, int z, int salt) {
        int h = x * 374761393 + z * 668265263 + salt * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }
}
