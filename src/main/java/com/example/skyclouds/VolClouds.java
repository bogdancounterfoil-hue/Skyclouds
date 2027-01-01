package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.joml.Matrix4f;

/**
 * ЕКСПЕРИМЕНТ: об'ємні хмари власним шейдером (повноекранний прохід із трасуванням променя).
 * Вмикається /vortex volclouds on. Якщо шейдер не скомпілювався, мод пише про це в лог і лишається на звичайних хмарах.
 */
public final class VolClouds {
    private static ShaderInstance shader;
    private static ShaderInstance blit;
    private static RenderTarget low;
    private static String error = "not loaded";

    // карта гроз для шейдера: інтенсивність Storms.intensity на сітці N x N навколо камери (у просторі хмар);
    // будується частинами по кілька рядків за кадр, щоб не було підвисань
    private static final int N = 64;
    private static final int ROWS_PER_CALL = 8;
    private static final float HALF = 2400.0f;
    private static DynamicTexture stormTex;
    private static float centerX;
    private static float centerZ;
    private static float nextX;
    private static float nextZ;
    private static int row = N;           // N: збірка не йде
    private static long lastBuild = Long.MIN_VALUE;
    private static boolean stormClear = true;
    private static int buildMaxG = 0;
    private static boolean fogAny = false;   // чи є в карті хоч де-небудь дощовий серпанок (інакше шейдер його взагалі не рахує)

    /** Інтенсивність гроз для карти: шквали сюди не входять, їх малює шейдер окремо. */
    private static float stormNoSquall(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (c.sq) continue;
            float v = c.at(xs, zs, time);
            if (v > best) best = v;
        }
        return best;
    }

    private static final float[] TYPE_TOP = {1.0f, 1.25f, 1.3f, 1.7f, 0.95f, 1.2f};
    private static final float[] TYPE_EXP = {2.4f, 1.15f, 0.7f, 0.8f, 2.4f, 1.6f};

    /** Найближче торнадо для шейдера: воронка, диск-комір, пил. Параметри ті самі, що рахував старий меш. */
    private static void uploadTornado(ShaderInstance sh, Vec3 cam, float time, float baseY, double wx, double wz) {
        Storms.Cell c = null;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell k = Storms.active(i);
            if (!k.tor || k.rot(time) <= 0.004f) continue;
            double dx = k.torX(time) + wx - cam.x;
            double dz = k.torZ(time) + wz - cam.z;
            double d = dx * dx + dz * dz;
            if (d < best) {
                best = d;
                c = k;
            }
        }
        if (c == null) {
            sh.safeGetUniform("Tn0").set(0.0f, 0.0f, 0.0f, 0.0f);
            return;
        }
        float rot = c.rot(time);
        float prog = c.prog(time);
        float e = c.efNow(time);
        float grow = c.growFrac(time);
        float yb = baseY + c.wallBase(time);
        float yG = TornadoEffects.groundY(c, cam);
        if (yG > yb - 8.0f) yG = yb - 8.0f;
        float rbase = Math.max(c.torBaseRadius(time), 0.8f);
        float rTipT = Math.max(0.6f, rbase * 0.6f);
        float widen = 0.25f + 0.75f * Storms.smooth01(grow / 0.85f);
        int ty = Mth.clamp(c.torType, 0, 5);
        float rTopT = ((4.0f + 18.0f * rot * widen) + rbase * 2.0f) * Mth.lerp(Storms.smooth01(e / 2.5f), 1.0f, TYPE_TOP[ty]);
        // спершу проста тонка нитка; після торкання верх розширюється першим, низ трохи пізніше
        float wt = Storms.smooth01(grow / 0.45f);
        float wb = Storms.smooth01((grow - 0.2f) / 0.6f);
        float rTop = Mth.lerp(wt, 1.4f, rTopT);
        float rBot = Mth.lerp(wb, 0.5f, rTipT);
        if (ty == 2) rBot = Math.max(rBot, rTop * 0.5f * wb);
        if (ty == 3) rBot = Math.max(rBot, rTop * 0.42f * wb);
        float swayX = TornadoEffects.sway(c, time, rbase, false);
        float swayZ = TornadoEffects.sway(c, time, rbase, true);
        float vis = Math.max(1.0f, yb - (yb - prog * (yb - yG)));
        float curlAmp = (ty == 4 ? 0.17f : 0.05f) * vis;
        float spinK = 4.0f + 7.7f * Math.min(c.torEF, 3.0f) / 3.0f;
        float formed = Storms.smooth01((prog - 0.6f) / 0.4f);
        // диск: з'являється пізно, звужується й опускається разом із ниткою
        float discT = Storms.smooth01((rot - 0.35f) / 0.65f);
        float rd = (55.0f + 100.0f * discT) * (0.35f + 0.65f * discT) * (0.9f + 0.1f * (float) Math.sin(time * 0.01f + c.id));
        float discR = rd * (1.0f - 0.45f * Storms.smooth01(prog));
        // пил: слабке торнадо ледь помітне
        float dust = Storms.smooth01((prog - 0.5f) / 0.45f);
        float dustK = dust * (0.10f + 0.90f * Storms.smooth01(e / 2.0f));
        float rg = (rbase * 4.5f + 14.0f) * (0.5f + 0.5f * dust);
        float hd = 14.0f + rbase * 4.0f;
        float inner = 0.0f;
        sh.safeGetUniform("Tn0").set(c.torX(time), c.torZ(time), yG, 1.0f);
        sh.safeGetUniform("Tn1").set(yb, prog, rTop, rBot);
        sh.safeGetUniform("Tn2").set(swayX, swayZ, curlAmp, time * 0.0025f + c.id);
        sh.safeGetUniform("Tn3").set(c.rotAngle(time), discR, discT, Math.min(1.0f, c.flash + inner));
        sh.safeGetUniform("Tn4").set(rg, hd, TYPE_EXP[ty], dustK);
        sh.safeGetUniform("Tn5").set(formed, spinK, rbase, (float) (c.id & 63));
    }

    private static void uploadSqualls(ShaderInstance sh, float camXs, float camZs, float time) {
        Storms.Cell a = null;
        Storms.Cell b = null;
        float da = Float.MAX_VALUE;
        float db = Float.MAX_VALUE;
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (!c.sq || c.amp(time) <= 0.02f) continue;
            float dx = c.cx - camXs;
            float dz = c.cz - camZs;
            float d = dx * dx + dz * dz;
            if (d < da) {
                b = a;
                db = da;
                a = c;
                da = d;
            } else if (d < db) {
                b = c;
                db = d;
            }
        }
        int n = (a != null ? 1 : 0) + (b != null ? 1 : 0);
        boolean sqRain = (a != null && a.stage >= 2) || (b != null && b.stage >= 2);
        // найближча суперкомірка
        Storms.Cell su = null;
        float ds = Float.MAX_VALUE;
        for (int i = 0; i < Storms.activeSize(); i++) {
            Storms.Cell c = Storms.active(i);
            if (!c.sup || c.vis(time) <= 0.02f) continue;
            float dx = c.cx - camXs;
            float dz = c.cz - camZs;
            float d = dx * dx + dz * dz;
            if (d < ds) {
                ds = d;
                su = c;
            }
        }
        sh.safeGetUniform("P3").set((float) n, (fogAny || sqRain || su != null) ? 1.0f : 0.0f, Seasons.snowing(Seasons.gameTime) ? 1.0f : 0.0f, su != null ? 1.0f : 0.0f);
        if (su != null) {
            double vx = Wind.velX();
            double vz = Wind.velZ();
            double len = Math.sqrt(vx * vx + vz * vz);
            float wdx = len > 1.0e-6 ? (float) (vx / len) : 1.0f;
            float wdz = len > 1.0e-6 ? (float) (vz / len) : 0.0f;
            sh.safeGetUniform("Su0").set(su.cx, su.cz, su.curRadius(time), su.vis(time));
            sh.safeGetUniform("Su1").set(SupercellRenderer.towerHeight(su, time), wdx, wdz, su.grow(time));
        }
        if (a != null) {
            sh.safeGetUniform("SqA0").set(a.cx, a.cz, a.nx, a.nz);
            sh.safeGetUniform("SqA1").set(a.lineHalf(time), a.lineDepth(time), a.amp(time), a.grow(time) + (a.stage >= 2 ? 2.0f : 0.0f));
        }
        if (b != null) {
            sh.safeGetUniform("SqB0").set(b.cx, b.cz, b.nx, b.nz);
            sh.safeGetUniform("SqB1").set(b.lineHalf(time), b.lineDepth(time), b.amp(time), b.grow(time) + (b.stage >= 2 ? 2.0f : 0.0f));
        }
    }

    private static void ensureTex() {
        if (stormTex == null) {
            stormTex = new DynamicTexture(N, N, true);
            stormTex.setFilter(true, false);
        }
    }

    private static void updateStorms(float camXs, float camZs, float time, long gameTime) {
        ensureTex();
        NativeImage img = stormTex.getPixels();
        if (img == null) return;
        if (Storms.activeSize() == 0) {
            row = N;
            fogAny = false;
            if (!stormClear) {
                for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) img.setPixelRGBA(x, y, 0xFF000000);
                stormTex.upload();
                stormClear = true;
            }
            return;
        }
        if (row >= N) {
            float cx = Math.round(camXs / 64.0f) * 64.0f;
            float cz = Math.round(camZs / 64.0f) * 64.0f;
            boolean moved = Math.abs(cx - centerX) > 1.0f || Math.abs(cz - centerZ) > 1.0f;
            if (!moved && !stormClear && gameTime - lastBuild < 10L) return;
            nextX = cx;
            nextZ = cz;
            row = 0;
            buildMaxG = 0;
            lastBuild = gameTime;
        }
        float texel = 2.0f * HALF / N;
        int end = Math.min(N, row + ROWS_PER_CALL);
        for (int y = row; y < end; y++) {
            float z = nextZ - HALF + (y + 0.5f) * texel;
            for (int x = 0; x < N; x++) {
                float xs = nextX - HALF + (x + 0.5f) * texel;
                int v = Mth.clamp((int) (stormNoSquall(xs, z, time) * 255.0f), 0, 255);
                // G: густина дощового серпанку (як у Storms.fogFactor), її малює шейдер замість стовпів дощу
                int g = Mth.clamp((int) (Storms.fogFactor(xs, z, time) * 255.0f), 0, 255);
                if (g > buildMaxG) buildMaxG = g;
                img.setPixelRGBA(x, y, 0xFF000000 | (g << 8) | v);
            }
        }
        row = end;
        if (row >= N) {
            centerX = nextX;
            centerZ = nextZ;
            fogAny = buildMaxG > 6;
            stormTex.upload();
            stormClear = false;
        }
    }

    public static void onShaders(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "volclouds"), DefaultVertexFormat.POSITION),
                    s -> {
                        shader = s;
                        error = null;
                    });
        } catch (Exception e) {
            shader = null;
            error = String.valueOf(e.getMessage());
            com.mojang.logging.LogUtils.getLogger().error("Vortex: volumetric cloud shader failed to load", e);
        }
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "volblit"), DefaultVertexFormat.POSITION),
                    sh -> blit = sh);
        } catch (Exception e) {
            blit = null;
            com.mojang.logging.LogUtils.getLogger().error("Vortex: cloud upscale shader failed to load, full resolution will be used", e);
        }
    }

    private static void drawQuad() {
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        bb.addVertex(-1.0f, -1.0f, 0.0f);
        bb.addVertex(1.0f, -1.0f, 0.0f);
        bb.addVertex(1.0f, 1.0f, 0.0f);
        bb.addVertex(-1.0f, 1.0f, 0.0f);
        BufferUploader.drawWithShader(bb.buildOrThrow());
    }

    static boolean ready() {
        return shader != null && CloudConfig.VOLUMETRIC.get();
    }

    static String status() {
        return shader != null ? "shader loaded" : "shader NOT loaded: " + error;
    }

    static void render(ClientLevel level, Vec3 cam, float partial, float time, float baseY, double wx, double wz,
                       float coverage, float r, float g, float b, Matrix4f modelView, Matrix4f projection) {
        ShaderInstance sh = shader;
        if (sh == null) return;
        Minecraft mc = Minecraft.getInstance();
        float tod = level.getTimeOfDay(partial);
        float day = Mth.clamp(Mth.cos(tod * Mth.TWO_PI) * 2.0f + 0.5f, 0.0f, 1.0f);
        double th = tod * 2.0 * Math.PI;
        float sx = (float) -Math.sin(th);
        float sy = (float) Math.cos(th);
        int q = Mth.clamp(CloudConfig.VOL_QUALITY.get(), 1, 3);
        float steps = q == 1 ? 18.0f : q == 2 ? 26.0f : 36.0f;

        updateStorms((float) (cam.x - wx), (float) (cam.z - wz), time, level.getGameTime());
        Matrix4f inv = new Matrix4f(projection).mul(modelView).invert();
        sh.safeGetUniform("InvPV").set(inv);
        sh.safeGetUniform("CamPos").set((float) cam.x, (float) cam.y, (float) cam.z, 0.0f);
        sh.safeGetUniform("P0").set(baseY, 70.0f, coverage, time);
        sh.safeGetUniform("P1").set((float) wx, (float) wz, steps, day);
        sh.safeGetUniform("SunDir").set(sx, sy, 0.0f, 0.0f);
        sh.safeGetUniform("Tint").set(r, g, b, 1.0f);
        uploadSqualls(sh, (float) (cam.x - wx), (float) (cam.z - wz), time);
        uploadTornado(sh, cam, time, baseY, wx, wz);
        sh.safeGetUniform("P2").set(centerX, centerZ, HALF, !stormClear ? 1.0f : 0.0f);
        sh.setSampler("Depth", mc.getMainRenderTarget().getDepthTextureId());
        sh.setSampler("Storm", stormTex.getId());

        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.disableCull();
        float scale = (float) Mth.clamp(CloudConfig.VOL_SCALE.get(), 0.35, 1.0);
        ShaderInstance bl = blit;
        if (scale < 0.99f && bl != null) {
            // хмари у зменшеній роздільності, потім плавне розтягування на екран: пікселів у рази менше
            int w = Math.max(64, Math.round(mc.getWindow().getWidth() * scale));
            int h = Math.max(64, Math.round(mc.getWindow().getHeight() * scale));
            if (low == null) {
                low = new TextureTarget(w, h, false, Minecraft.ON_OSX);
                low.setFilterMode(9729);   // GL_LINEAR
            } else if (low.width != w || low.height != h) {
                low.resize(w, h, Minecraft.ON_OSX);
                low.setFilterMode(9729);
            }
            low.setClearColor(0.0f, 0.0f, 0.0f, 0.0f);
            low.clear(Minecraft.ON_OSX);
            low.bindWrite(true);
            RenderSystem.setShader(() -> sh);
            drawQuad();
            mc.getMainRenderTarget().bindWrite(true);
            bl.setSampler("Src", low.getColorTextureId());
            RenderSystem.setShader(() -> bl);
            drawQuad();
        } else {
            RenderSystem.setShader(() -> sh);
            drawQuad();
        }
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
    }
}
