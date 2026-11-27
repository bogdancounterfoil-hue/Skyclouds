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
    private static final int CELL = 4;
    private static final int SNAP = 4;
    private static final float STEP = 2.0f;
    private static final float MAX_H = 16.0f;

    private static VertexBuffer buffer;
    private static boolean hasMesh;

    private static int builtAnchorX = Integer.MIN_VALUE;
    private static int builtAnchorZ = Integer.MIN_VALUE;
    private static int builtWindCells = Integer.MIN_VALUE;
    private static int builtRadius = -1;
    private static double builtCoverage = -1;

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

        double time = level.getGameTime() + partial;
        double wind = time * CloudConfig.WIND_SPEED.get();
        int windCells = Mth.floor(wind / CELL);
        float windFrac = (float) (wind - (double) windCells * CELL);

        int camCellX = Mth.floor(cam.x / CELL);
        int camCellZ = Mth.floor(cam.z / CELL);
        int anchorX = Math.floorDiv(camCellX, SNAP) * SNAP;
        int anchorZ = Math.floorDiv(camCellZ, SNAP) * SNAP;
        int radius = CloudConfig.RADIUS.get();
        double coverage = CloudConfig.COVERAGE.get();

        if (anchorX != builtAnchorX || anchorZ != builtAnchorZ || windCells != builtWindCells
                || radius != builtRadius || coverage != builtCoverage) {
            rebuild(anchorX, anchorZ, windCells, radius, (float) coverage);
        }
        if (!hasMesh) return;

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

        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix());
        modelView.translate(
                (float) ((double) anchorX * CELL + windFrac - cam.x),
                (float) (CloudConfig.HEIGHT.get() - cam.y),
                (float) ((double) anchorZ * CELL - cam.z));

        buffer.bind();
        buffer.drawWithShader(modelView, event.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();

        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        closeBuffer();
        builtAnchorX = Integer.MIN_VALUE;
    }

    private static void rebuild(int anchorX, int anchorZ, int windCells, int radius, float coverage) {
        builtAnchorX = anchorX;
        builtAnchorZ = anchorZ;
        builtWindCells = windCells;
        builtRadius = radius;
        builtCoverage = coverage;

        int rc = radius * 3 / 2;
        int size = 2 * rc + 3;
        float base = 1.0f - coverage;

        int[] hq = new int[size * size];
        float[] var = new float[size * size];
        for (int i = 0; i < size; i++) {
            int wx = anchorX - rc - 1 + i - windCells;
            for (int j = 0; j < size; j++) {
                int wz = anchorZ - rc - 1 + j;
                float d = density(wx, wz);
                float t = Mth.clamp((d - base) / 0.25f, 0.0f, 1.0f);
                int idx = i * size + j;
                if (t <= 0.0f) {
                    hq[idx] = 0;
                } else {
                    hq[idx] = Math.max(1, Math.round(MAX_H * Mth.sqrt(t) / STEP));
                }
                var[idx] = valueNoise(wx * 0.8f, wz * 0.8f, 7);
            }
        }

        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        for (int i = 1; i < size - 1; i++) {
            float x0 = (i - 1 - rc) * (float) CELL;
            float x1 = x0 + CELL;
            for (int j = 1; j < size - 1; j++) {
                int idx = i * size + j;
                int h = hq[idx];
                if (h <= 0) continue;

                float dx = i - 1 - rc;
                float dz = j - 1 - rc;
                float dist = Mth.sqrt(dx * dx + dz * dz);
                float fade = Mth.clamp((1.0f - dist / rc) * 8.0f, 0.0f, 1.0f);
                if (fade <= 0.02f) continue;

                float z0 = (j - 1 - rc) * (float) CELL;
                float z1 = z0 + CELL;
                float yTop = h * STEP;
                float bs = bottomShade(h);

                float topShade = 0.95f + 0.05f * var[idx];
                quadY(bb, x0, x1, yTop, z0, z1, color(topShade, fade));

                int c00 = color(cornerShade(hq, size, i, j), fade);
                int c01 = color(cornerShade(hq, size, i, j + 1), fade);
                int c11 = color(cornerShade(hq, size, i + 1, j + 1), fade);
                int c10 = color(cornerShade(hq, size, i + 1, j), fade);
                bb.addVertex(x0, 0.0f, z0).setColor(c00);
                bb.addVertex(x0, 0.0f, z1).setColor(c01);
                bb.addVertex(x1, 0.0f, z1).setColor(c11);
                bb.addVertex(x1, 0.0f, z0).setColor(c10);

                int west = hq[(i - 1) * size + j];
                int east = hq[(i + 1) * size + j];
                int north = hq[i * size + (j - 1)];
                int south = hq[i * size + (j + 1)];

                if (west < h) {
                    float yLow = west * STEP;
                    quadX(bb, x0, yLow, yTop, z0, z1,
                            color(sideShade(yLow, bs, 0.86f), fade), color(sideShade(yTop, bs, 0.86f), fade));
                }
                if (east < h) {
                    float yLow = east * STEP;
                    quadX(bb, x1, yLow, yTop, z0, z1,
                            color(sideShade(yLow, bs, 0.92f), fade), color(sideShade(yTop, bs, 0.92f), fade));
                }
                if (north < h) {
                    float yLow = north * STEP;
                    quadZ(bb, z0, yLow, yTop, x0, x1,
                            color(sideShade(yLow, bs, 0.88f), fade), color(sideShade(yTop, bs, 0.88f), fade));
                }
                if (south < h) {
                    float yLow = south * STEP;
                    quadZ(bb, z1, yLow, yTop, x0, x1,
                            color(sideShade(yLow, bs, 0.96f), fade), color(sideShade(yTop, bs, 0.96f), fade));
                }
            }
        }

        MeshData mesh = bb.build();
        closeBuffer();
        if (mesh == null) {
            hasMesh = false;
            return;
        }
        buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        buffer.bind();
        buffer.upload(mesh);
        VertexBuffer.unbind();
        hasMesh = true;
    }

    private static void closeBuffer() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        hasMesh = false;
    }

    private static float bottomShade(int h) {
        float thick = Mth.clamp(h * STEP / MAX_H, 0.0f, 1.0f);
        return 0.93f - 0.32f * thick;
    }

    private static float cornerShade(int[] hq, int size, int a, int b) {
        float sum = bottomShade(hq[(a - 1) * size + (b - 1)])
                + bottomShade(hq[a * size + (b - 1)])
                + bottomShade(hq[(a - 1) * size + b])
                + bottomShade(hq[a * size + b]);
        return sum * 0.25f;
    }

    private static float sideShade(float y, float bottom, float dir) {
        float k = Mth.clamp(y / (MAX_H * 0.9f), 0.0f, 1.0f);
        return (bottom + (0.98f - bottom) * k) * dir;
    }

    private static int color(float shade, float alpha) {
        int a = Mth.clamp((int) (alpha * 255.0f), 0, 255);
        int rg = Mth.clamp((int) (shade * 255.0f), 0, 255);
        int bl = Mth.clamp((int) ((shade + (1.0f - shade) * 0.18f) * 255.0f), 0, 255);
        return (a << 24) | (rg << 16) | (rg << 8) | bl;
    }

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

    private static float hash(int x, int z, int seed) {
        int h = x * 374761393 + z * 668265263 + seed * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    private static float valueNoise(float x, float z, int seed) {
        int xi = Mth.floor(x);
        int zi = Mth.floor(z);
        float xf = x - xi;
        float zf = z - zi;
        float u = xf * xf * (3.0f - 2.0f * xf);
        float v = zf * zf * (3.0f - 2.0f * zf);
        float a = hash(xi, zi, seed);
        float b = hash(xi + 1, zi, seed);
        float c = hash(xi, zi + 1, seed);
        float d = hash(xi + 1, zi + 1, seed);
        return Mth.lerp(v, Mth.lerp(u, a, b), Mth.lerp(u, c, d));
    }

    private static float density(int cx, int cz) {
        float raw = valueNoise(cx * 0.047f, cz * 0.047f, 1) * 0.50f
                + valueNoise(cx * 0.12f, cz * 0.12f, 2) * 0.26f
                + valueNoise(cx * 0.30f, cz * 0.30f, 3) * 0.16f
                + valueNoise(cx * 0.75f, cz * 0.75f, 4) * 0.08f;
        return Mth.clamp((raw - 0.5f) * 1.6f + 0.5f, 0.0f, 1.0f);
    }
}
