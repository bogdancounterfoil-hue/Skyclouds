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
    private static final int CELL = 6;
    private static final int LAYERS = 4;
    private static final float LAYER_H = 2.5f;
    private static final float LAYER_STEP = 0.06f;

    private static VertexBuffer buffer;
    private static boolean hasMesh;

    private static int builtCamCellX = Integer.MIN_VALUE;
    private static int builtCamCellZ = Integer.MIN_VALUE;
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
        int radius = CloudConfig.RADIUS.get();
        double coverage = CloudConfig.COVERAGE.get();

        if (camCellX != builtCamCellX || camCellZ != builtCamCellZ || windCells != builtWindCells
                || radius != builtRadius || coverage != builtCoverage) {
            rebuild(camCellX, camCellZ, windCells, radius, (float) coverage);
        }
        if (!hasMesh) return;

        float tod = level.getTimeOfDay(partial);
        float day = Mth.clamp(Mth.cos(tod * Mth.TWO_PI) * 2.0f + 0.5f, 0.0f, 1.0f);
        float rain = level.getRainLevel(partial);
        float thunder = level.getThunderLevel(partial);
        float shade = (0.14f + 0.86f * day) * (1.0f - rain * 0.40f) * (1.0f - thunder * 0.25f);
        float r = shade;
        float g = shade;
        float b = Math.min(1.0f, shade + (1.0f - day) * 0.08f);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.setShaderColor(r, g, b, 1.0f);

        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix());
        modelView.translate(
                (float) (camCellX * (double) CELL + windFrac - cam.x),
                (float) (CloudConfig.HEIGHT.get() - cam.y),
                (float) (camCellZ * (double) CELL - cam.z));

        buffer.bind();
        buffer.drawWithShader(modelView, event.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();

        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        closeBuffer();
        builtCamCellX = Integer.MIN_VALUE;
    }

    private static void rebuild(int camCellX, int camCellZ, int windCells, int radius, float coverage) {
        builtCamCellX = camCellX;
        builtCamCellZ = camCellZ;
        builtWindCells = windCells;
        builtRadius = radius;
        builtCoverage = coverage;

        int size = 2 * radius + 3;
        float[] grid = new float[size * size];
        for (int i = 0; i < size; i++) {
            int worldCellX = camCellX - radius - 1 + i;
            for (int j = 0; j < size; j++) {
                int worldCellZ = camCellZ - radius - 1 + j;
                grid[i * size + j] = density(worldCellX - windCells, worldCellZ);
            }
        }

        float base = 1.0f - coverage;
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        for (int i = 1; i < size - 1; i++) {
            float x0 = (i - 1 - radius) * (float) CELL;
            float x1 = x0 + CELL;
            for (int j = 1; j < size - 1; j++) {
                float d = grid[i * size + j];
                if (d <= base) continue;

                float dx = i - 1 - radius;
                float dz = j - 1 - radius;
                float dist = Mth.sqrt(dx * dx + dz * dz);
                float fade = Mth.clamp((1.0f - dist / radius) * 3.0f, 0.0f, 1.0f);
                if (fade <= 0.02f) continue;

                float z0 = (j - 1 - radius) * (float) CELL;
                float z1 = z0 + CELL;

                float west = grid[(i - 1) * size + j];
                float east = grid[(i + 1) * size + j];
                float north = grid[i * size + (j - 1)];
                float south = grid[i * size + (j + 1)];

                for (int k = 0; k < LAYERS; k++) {
                    float thr = base + k * LAYER_STEP;
                    if (d <= thr) break;

                    float y0 = k * LAYER_H;
                    float y1 = y0 + LAYER_H;
                    float t = LAYERS > 1 ? k / (float) (LAYERS - 1) : 1.0f;

                    boolean topVisible = (k == LAYERS - 1) || d <= base + (k + 1) * LAYER_STEP;
                    if (topVisible) {
                        int c = color(0.88f + 0.12f * t, 0.93f * fade);
                        quadY(bb, x0, x1, y1, z0, z1, c);
                    }
                    if (k == 0) {
                        quadY(bb, x0, x1, y0, z0, z1, color(0.55f, 0.90f * fade));
                    }

                    int side = color(0.62f + 0.30f * t, 0.90f * fade);
                    if (west <= thr) quadX(bb, x0, y0, y1, z0, z1, side);
                    if (east <= thr) quadX(bb, x1, y0, y1, z0, z1, side);
                    if (north <= thr) quadZ(bb, z0, y0, y1, x0, x1, side);
                    if (south <= thr) quadZ(bb, z1, y0, y1, x0, x1, side);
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

    private static int color(float shade, float alpha) {
        int a = Mth.clamp((int) (alpha * 255.0f), 0, 255);
        int rg = Mth.clamp((int) (shade * 255.0f), 0, 255);
        int bl = Mth.clamp((int) (shade * 255.0f + (1.0f - shade) * 40.0f), 0, 255);
        return (a << 24) | (rg << 16) | (rg << 8) | bl;
    }

    private static void quadY(BufferBuilder bb, float x0, float x1, float y, float z0, float z1, int c) {
        bb.addVertex(x0, y, z0).setColor(c);
        bb.addVertex(x0, y, z1).setColor(c);
        bb.addVertex(x1, y, z1).setColor(c);
        bb.addVertex(x1, y, z0).setColor(c);
    }

    private static void quadX(BufferBuilder bb, float x, float y0, float y1, float z0, float z1, int c) {
        bb.addVertex(x, y0, z0).setColor(c);
        bb.addVertex(x, y0, z1).setColor(c);
        bb.addVertex(x, y1, z1).setColor(c);
        bb.addVertex(x, y1, z0).setColor(c);
    }

    private static void quadZ(BufferBuilder bb, float z, float y0, float y1, float x0, float x1, int c) {
        bb.addVertex(x0, y0, z).setColor(c);
        bb.addVertex(x1, y0, z).setColor(c);
        bb.addVertex(x1, y1, z).setColor(c);
        bb.addVertex(x0, y1, z).setColor(c);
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
        return valueNoise(cx * 0.07f, cz * 0.07f, 1) * 0.60f
                + valueNoise(cx * 0.18f, cz * 0.18f, 2) * 0.30f
                + valueNoise(cx * 0.45f, cz * 0.45f, 3) * 0.10f;
    }
}
