package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class CloudRenderer {
    private static final float MAX_H = 16.0f;   // максимальна товщина звичайної хмари, блоків

    // детальний шар біля гравця: клітинка 4 блоки, висоти плавні, оновлюється кожні 6 тіків
    private static final Layer NEAR = new Layer(4, 4, 6, 0.0f);
    // далекий шар до обрію: клітинка 16 блоків, висоти кроками по 2 блоки, оновлюється раз на 10 с
    private static final Layer FAR = new Layer(16, 2, 200, 2.0f);

    private CloudRenderer() {}

    @SubscribeEvent
    public static void onRenderStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        if (!CloudConfig.ENABLED.get()) return;

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || level.dimension() != Level.OVERWORLD) return;

        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 cam = event.getCamera().getPosition();
        long gameTime = level.getGameTime();
        double wind = (gameTime + partial) * CloudConfig.WIND_SPEED.get();

        Storms.setNatural(CloudConfig.NATURAL_STORMS.get());
        Storms.tick(gameTime);

        int nearBlocks = CloudConfig.RADIUS.get() * 6;
        int farBlocks = CloudConfig.FAR_DISTANCE.get();
        double coverage = CloudConfig.COVERAGE.get();
        boolean farOn = farBlocks > nearBlocks;

        boolean rebuilt = NEAR.update(cam, wind, gameTime, nearBlocks / 4, 0, farOn ? 0.0f : 0.12f, coverage);
        if (farOn) {
            // не перебудовуємо обидва шари в одному кадрі, щоб не було підвисань
            if (!rebuilt) {
                FAR.update(cam, wind, gameTime, farBlocks / 16, Math.max(0, nearBlocks - 80) / 16, 0.25f, coverage);
            }
        } else {
            FAR.clear();
        }
        if (!NEAR.has && !FAR.has) return;

        float tod = level.getTimeOfDay(partial);
        float day = Mth.clamp(Mth.cos(tod * Mth.TWO_PI) * 2.0f + 0.5f, 0.0f, 1.0f);
        float rain = level.getRainLevel(partial);
        float thunder = level.getThunderLevel(partial);
        float shade = (0.14f + 0.86f * day) * (1.0f - rain * 0.45f) * (1.0f - thunder * 0.25f);
        float r = shade;
        float g = shade;
        float b = Math.min(1.0f, shade + (1.0f - day) * 0.08f);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.setShaderColor(r, g, b, 1.0f);

        int height = CloudConfig.HEIGHT.get();
        Matrix4f modelView = event.getModelViewMatrix();
        Matrix4f projection = event.getProjectionMatrix();
        FAR.draw(modelView, projection, cam, wind, height);
        NEAR.draw(modelView, projection, cam, wind, height);

        if (CloudConfig.RAIN.get() && cam.y < height) {
            RainRenderer.render(level, cam, wind, (float) (gameTime + partial), coverage,
                    height, modelView, projection, gameTime);
        }

        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        NEAR.clear();
        FAR.clear();
        RainRenderer.clear();
        Storms.clear();
    }

    // =====================================================================
    // Шар хмар: власний буфер, власна розмірність клітинок
    // =====================================================================
    private static final class Layer {
        final int cell;
        final int snap;
        final int morphTicks;
        final float quant;   // 0 = плавні висоти, інакше крок квантування

        VertexBuffer buffer;
        boolean has;

        int bAx = Integer.MIN_VALUE;
        int bAz = Integer.MIN_VALUE;
        int bWind = Integer.MIN_VALUE;
        int bRc = -1;
        int bInner = -1;
        double bCov = -1;
        long bMorph = -1;

        Layer(int cell, int snap, int morphTicks, float quant) {
            this.cell = cell;
            this.snap = snap;
            this.morphTicks = morphTicks;
            this.quant = quant;
        }

        void clear() {
            if (buffer != null) {
                buffer.close();
                buffer = null;
            }
            has = false;
            bAx = Integer.MIN_VALUE;
            bRc = -1;
        }

        boolean update(Vec3 cam, double wind, long gameTime, int rc, int inner, float fadeRatio, double coverage) {
            int camCellX = Mth.floor(cam.x / cell);
            int camCellZ = Mth.floor(cam.z / cell);
            int ax = Math.floorDiv(camCellX, snap) * snap;
            int az = Math.floorDiv(camCellZ, snap) * snap;
            int wc = Mth.floor(wind / cell);
            long morph = gameTime / morphTicks;

            if (ax == bAx && az == bAz && wc == bWind && rc == bRc && inner == bInner
                    && coverage == bCov && morph == bMorph) {
                return false;
            }
            rebuild(ax, az, wc, rc, inner, fadeRatio, (float) coverage, gameTime);
            bAx = ax;
            bAz = az;
            bWind = wc;
            bRc = rc;
            bInner = inner;
            bCov = coverage;
            bMorph = morph;
            return true;
        }

        void draw(Matrix4f modelViewBase, Matrix4f projection, Vec3 cam, double wind, int height) {
            if (!has || buffer == null) return;
            Matrix4f mv = new Matrix4f(modelViewBase);
            mv.translate(
                    (float) ((double) bAx * cell + (wind - (double) bWind * cell) - cam.x),
                    (float) (height - cam.y),
                    (float) ((double) bAz * cell - cam.z));
            buffer.bind();
            buffer.drawWithShader(mv, projection, RenderSystem.getShader());
            VertexBuffer.unbind();
        }

        void rebuild(int ax, int az, int windCells, int rc, int inner, float fadeRatio, float coverage, long gameTime) {
            int size = 2 * rc + 3;
            float base = 1.0f - coverage;
            float time = (float) gameTime;
            int octaves = cell >= 8 ? 2 : 4;
            float varFreq = 0.8f / cell;

            float[] hgt = new float[size * size];
            float[] var = new float[size * size];
            float[] mood = new float[size * size];
            float[] storm = new float[size * size];
            float[] bsh = new float[size * size];

            for (int i = 0; i < size; i++) {
                float x = (float) (ax - rc - 1 + i - windCells) * cell + cell * 0.5f;
                for (int j = 0; j < size; j++) {
                    float z = (float) (az - rc - 1 + j) * cell + cell * 0.5f;
                    int idx = i * size + j;

                    float s = Storms.intensity(x, z, time);
                    float d = density(x, z, time, octaves, s);
                    float t = Mth.clamp((d - base) / 0.25f, 0.0f, 1.0f);

                    float hf = 0.0f;
                    if (t > 0.0f) {
                        // купол: круті краї, плоский верх; у шторму хмари вищі
                        hf = MAX_H * (1.0f + 0.6f * s) * (float) Math.pow(t, 0.7);
                        if (hf < 0.3f) {
                            hf = 0.0f;
                        } else if (quant > 0.0f) {
                            hf = Math.max(quant, Math.round(hf / quant) * quant);
                        }
                    }
                    hgt[idx] = hf;
                    storm[idx] = s;

                    var[idx] = noise3(x * varFreq, z * varFreq, time * 0.001f, 7);
                    float m = noise3(x * 0.007f, z * 0.007f, time * 0.0005f, 13);
                    mood[idx] = Mth.clamp((m - 0.5f) * 1.8f + 0.5f, 0.0f, 1.0f);
                    float thick = Mth.clamp(hf / MAX_H, 0.0f, 1.0f);
                    bsh[idx] = (0.93f - 0.32f * thick) * (1.0f - 0.30f * mood[idx]) * (1.0f - 0.35f * s);
                }
            }

            BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

            for (int i = 1; i < size - 1; i++) {
                float x0 = (i - 1 - rc) * (float) cell;
                float x1 = x0 + cell;
                for (int j = 1; j < size - 1; j++) {
                    int idx = i * size + j;
                    float h = hgt[idx];
                    if (h <= 0.0f) continue;

                    float dx = i - 1 - rc;
                    float dz = j - 1 - rc;
                    float dist = Mth.sqrt(dx * dx + dz * dz);
                    if (dist < inner) continue;
                    float fade = 1.0f;
                    if (fadeRatio > 0.0f) {
                        fade = Mth.clamp((1.0f - dist / rc) / fadeRatio, 0.0f, 1.0f);
                        if (fade <= 0.02f) continue;
                    }

                    float z0 = (j - 1 - rc) * (float) cell;
                    float z1 = z0 + cell;
                    float bs = bsh[idx];
                    float dark = (1.0f - 0.12f * mood[idx]) * (1.0f - 0.20f * storm[idx]);
                    float topEnd = 0.98f * dark;

                    // верх
                    quadY(bb, x0, x1, h, z0, z1, color((0.95f + 0.05f * var[idx]) * dark, fade));

                    // низ з плавним градієнтом по кутах
                    int c00 = color(corner(bsh, size, i, j), fade);
                    int c01 = color(corner(bsh, size, i, j + 1), fade);
                    int c11 = color(corner(bsh, size, i + 1, j + 1), fade);
                    int c10 = color(corner(bsh, size, i + 1, j), fade);
                    bb.addVertex(x0, 0.0f, z0).setColor(c00);
                    bb.addVertex(x0, 0.0f, z1).setColor(c01);
                    bb.addVertex(x1, 0.0f, z1).setColor(c11);
                    bb.addVertex(x1, 0.0f, z0).setColor(c10);

                    // боки: тільки там, де сусід нижчий
                    float west = hgt[(i - 1) * size + j];
                    float east = hgt[(i + 1) * size + j];
                    float north = hgt[i * size + (j - 1)];
                    float south = hgt[i * size + (j + 1)];

                    if (west < h) {
                        quadX(bb, x0, west, h, z0, z1,
                                color(sideShade(west, bs, topEnd, 0.86f), fade),
                                color(sideShade(h, bs, topEnd, 0.86f), fade));
                    }
                    if (east < h) {
                        quadX(bb, x1, east, h, z0, z1,
                                color(sideShade(east, bs, topEnd, 0.92f), fade),
                                color(sideShade(h, bs, topEnd, 0.92f), fade));
                    }
                    if (north < h) {
                        quadZ(bb, z0, north, h, x0, x1,
                                color(sideShade(north, bs, topEnd, 0.88f), fade),
                                color(sideShade(h, bs, topEnd, 0.88f), fade));
                    }
                    if (south < h) {
                        quadZ(bb, z1, south, h, x0, x1,
                                color(sideShade(south, bs, topEnd, 0.96f), fade),
                                color(sideShade(h, bs, topEnd, 0.96f), fade));
                    }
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

    // ---------------------------------------------------------- освітлення

    private static float corner(float[] bsh, int size, int a, int b) {
        float sum = bsh[(a - 1) * size + (b - 1)]
                + bsh[a * size + (b - 1)]
                + bsh[(a - 1) * size + b]
                + bsh[a * size + b];
        return sum * 0.25f;
    }

    private static float sideShade(float y, float bottom, float top, float dir) {
        float k = Mth.clamp(y / (MAX_H * 1.1f), 0.0f, 1.0f);
        return (bottom + (top - bottom) * k) * dir;
    }

    private static int color(float shade, float alpha) {
        int a = Mth.clamp((int) (alpha * 255.0f), 0, 255);
        int rg = Mth.clamp((int) (shade * 255.0f), 0, 255);
        int bl = Mth.clamp((int) ((shade + (1.0f - shade) * 0.18f) * 255.0f), 0, 255);
        return (a << 24) | (rg << 16) | (rg << 8) | bl;
    }

    // ---------------------------------------------------------- геометрія

    private static void quadY(BufferBuilder bb, float x0, float x1, float y, float z0, float z1, int c) {
        bb.addVertex(x0, y, z0).setColor(c);
        bb.addVertex(x0, y, z1).setColor(c);
        bb.addVertex(x1, y, z1).setColor(c);
        bb.addVertex(x1, y, z0).setColor(c);
    }

    private static void quadX(BufferBuilder bb, float x, float yLow, float yHigh, float z0, float z1, int cLow, int cHigh) {
        bb.addVertex(x, yLow, z0).setColor(cLow);
        bb.addVertex(x, yLow, z1).setColor(cLow);
        bb.addVertex(x, yHigh, z1).setColor(cHigh);
        bb.addVertex(x, yHigh, z0).setColor(cHigh);
    }

    private static void quadZ(BufferBuilder bb, float z, float yLow, float yHigh, float x0, float x1, int cLow, int cHigh) {
        bb.addVertex(x0, yLow, z).setColor(cLow);
        bb.addVertex(x1, yLow, z).setColor(cLow);
        bb.addVertex(x1, yHigh, z).setColor(cHigh);
        bb.addVertex(x0, yHigh, z).setColor(cHigh);
    }

    // --------------------------------------------------------------- шум

    private static float hash3(int x, int z, int t, int seed) {
        int h = x * 374761393 + z * 668265263 + t * 362437 + seed * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    /** Тривимірний шум: третя вісь це час, завдяки їй форма хмар повільно змінюється. */
    static float noise3(float x, float z, float t, int seed) {
        int xi = Mth.floor(x);
        int zi = Mth.floor(z);
        int ti = Mth.floor(t);
        float xf = x - xi;
        float zf = z - zi;
        float tf = t - ti;
        float u = xf * xf * (3.0f - 2.0f * xf);
        float v = zf * zf * (3.0f - 2.0f * zf);
        float w = tf * tf * (3.0f - 2.0f * tf);

        float a0 = Mth.lerp(u, hash3(xi, zi, ti, seed), hash3(xi + 1, zi, ti, seed));
        float b0 = Mth.lerp(u, hash3(xi, zi + 1, ti, seed), hash3(xi + 1, zi + 1, ti, seed));
        float a1 = Mth.lerp(u, hash3(xi, zi, ti + 1, seed), hash3(xi + 1, zi, ti + 1, seed));
        float b1 = Mth.lerp(u, hash3(xi, zi + 1, ti + 1, seed), hash3(xi + 1, zi + 1, ti + 1, seed));
        return Mth.lerp(w, Mth.lerp(v, a0, b0), Mth.lerp(v, a1, b1));
    }

    /**
     * Щільність 0..1 у просторі хмар: 2-4 октави, що змінюються з різною швидкістю,
     * повільні регіональні хвилі (хмари то густішають, то розсіюються) і вплив шторму.
     */
    static float density(float x, float z, float time, int octaves, float storm) {
        float raw = noise3(x * 0.01175f, z * 0.01175f, time * 0.0008f, 1) * 0.50f
                + noise3(x * 0.03f, z * 0.03f, time * 0.0014f, 2) * 0.26f;
        if (octaves > 2) {
            raw += noise3(x * 0.075f, z * 0.075f, time * 0.0025f, 3) * 0.16f
                    + noise3(x * 0.1875f, z * 0.1875f, time * 0.004f, 4) * 0.08f;
        } else {
            raw = raw / 0.76f;
        }
        float d = Mth.clamp((raw - 0.5f) * 1.6f + 0.5f, 0.0f, 1.0f);

        float life = noise3(x * 0.004f, z * 0.004f, time * 0.0004f, 11);
        return Mth.clamp(d + (life - 0.5f) * 0.5f + storm * 0.55f, 0.0f, 1.0f);
    }
}
