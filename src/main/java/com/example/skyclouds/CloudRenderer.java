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
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/**
 * Хмари.
 *
 * Хмара це гладка поверхня над вузлами сітки: висота рахується у вузлах, а не в центрах
 * клітинок, тому верх це плавні пагорби, а не квадратні колонки. Низ дзеркальний, але
 * пологіший, тому хмара має округле "черево". Краї м'яко прозорі там, де хмара тонка,
 * тож контур не має сходинок.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class CloudRenderer {
    private static final float MAX_H = 16.0f;    // максимальна товщина звичайної хмари, блоків
    private static final float BELLY = 0.25f;    // на скільки низ хмари провисає, частка від висоти
    private static final float FADE_H = 2.5f;    // при якій висоті хмара стає непрозорою

    // напрямок світла для затінення нахилів (нормалізований)
    private static final float LX = 0.367f;
    private static final float LY = 0.892f;
    private static final float LZ = 0.262f;

    // детальний шар біля гравця: вузли через 4 блоки, оновлюється кожні 6 тіків
    private static final Layer NEAR = new Layer(4, 4, 10, false);
    // далекий шар до обрію: вузли через 16 блоків, оновлюється кожні 80 тіків
    private static final Layer FAR = new Layer(24, 2, 160, true);

    // чи потрібен верх хмар (камера вище за шар); рахується в onRenderStage
    private static boolean wantTop;

    private CloudRenderer() {}

    static float debugFar;
    static float debugFarExtent;
    static boolean debugNear;
    static boolean debugFarLayer;
    static boolean debugHorizon;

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

        Wind.update(gameTime);
        double wx = Wind.x(partial);
        double wz = Wind.z(partial);

        Storms.setNatural(CloudConfig.NATURAL_STORMS.get());
        Storms.prepare((float) (cam.x - wx), (float) (cam.z - wz), (float) gameTime,
                CloudConfig.STORM_FREQUENCY.get().floatValue());

        int nearBlocks = CloudConfig.RADIUS.get() * 6;
        int farBlocks = CloudConfig.FAR_DISTANCE.get();
        double coverage = CloudConfig.COVERAGE.get();
        boolean farOn = farBlocks > nearBlocks;

        // висота хмар відносно місцевості: у плоскому світі (земля на -60) це рівно налаштування,
        // у звичайному піднімається разом із рівнем землі, щоб низ суперкомірки не опинявся в пагорбах
        // перші секунди після входу карта висот може бути ще порожньою (мінімум світу): тоді хмари опинялися
        // за 20 блоків від землі. Беремо лише справжню висоту й ще кілька разів перевіряємо, лише піднімаючи хмари.
        if (heightOffset == Integer.MIN_VALUE || (heightChecks < 6 && gameTime % 100L == 0L)) {
            BlockPos gp = BlockPos.containing(cam.x, cam.y, cam.z);
            if (level.hasChunkAt(gp)) {
                int g = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, gp.getX(), gp.getZ());
                if (g > level.getMinBuildHeight() + 2) {
                    int off = Mth.clamp(g + 60, 0, 200);
                    if (heightOffset == Integer.MIN_VALUE || off > heightOffset) heightOffset = off;
                    heightChecks++;
                }
            }
        }
        int height = CloudConfig.HEIGHT.get() + (heightOffset == Integer.MIN_VALUE ? 0 : heightOffset);
        float time = (float) gameTime + partial;
        wantTop = cam.y > height - 8.0;

        boolean rebuilt = NEAR.update(cam, wx, wz, gameTime, nearBlocks / 4, 0, farOn ? 0.30f : 0.12f, coverage);
        boolean farRebuilt = false;
        if (farOn) {
            // не перебудовуємо кілька шарів в одному кадрі, щоб не було підвисань
            if (!rebuilt) {
                farRebuilt = FAR.update(cam, wx, wz, gameTime, farBlocks / 24, Math.max(0, nearBlocks - 80) / 24,
                        0.25f, coverage);
            }
        } else {
            FAR.clear();
        }
        int horizonBlocks = CloudConfig.HORIZON_DISTANCE.get();
        int horizonInner = farOn ? Math.round(farBlocks * 0.8f) : Math.round(nearBlocks * 0.8f);
        if (!rebuilt && !farRebuilt) {
            HorizonRenderer.update(cam, wx, wz, gameTime, horizonBlocks, horizonInner, coverage, height);
        } else if (horizonBlocks <= 0) {
            HorizonRenderer.clear();
        }

        Lightning.update(time, height, CloudConfig.LIGHTNING.get());

        // під суперкоміркою вітер сильніший, під дощовим стовпом великої грози серпанок
        float camXs = (float) (cam.x - wx);
        float camZs = (float) (cam.z - wz);
        Wind.setBoost(Storms.windBoost(camXs, camZs, time));
        Storms.tornadoField(camXs, camZs, time);
        Wind.setTornado(Storms.torWindX, Storms.torWindZ);
        Wind.setSlow(1.0);   // хмари не залежать від того, де стоїть гравець
        float rainFog = cam.y < height ? Storms.fogFactor(camXs, camZs, time) : 0.0f;
        // хуртовина: сильний снігопад із вітром забирає видимість майже повністю й поза дощовим стовпом
        if (cam.y < height && Seasons.snowing(Seasons.gameTime)) {
            double bwx = Wind.localX() * (1.0 + 0.8 * Storms.fogFactor(camXs, camZs, time));
            double bwz = Wind.localZ() * (1.0 + 0.8 * Storms.fogFactor(camXs, camZs, time));
            float bsp = (float) Math.sqrt(bwx * bwx + bwz * bwz);
            float snowI = Storms.rainIntensity(camXs, camZs, time);
            rainFog = Math.max(rainFog, Storms.smooth01((snowI - 0.25f) / 0.5f) * Storms.smooth01((bsp - 0.10f) / 0.20f));
        }
        // коли дощовий серпанок малює шейдер хмар, звичайний туман від зливи вимкнено (хуртовину лишаємо)
        boolean snowNow = cam.y < height && Seasons.snowing(Seasons.gameTime);
        float rainFogUse = (VolClouds.ready() && !snowNow) ? 0.0f : rainFog * 2.2f;
        StormFog.update(Math.min(1.0f, Math.max(rainFogUse, Storms.torFog)), Storms.torBrown,
                cam.y < height ? Storms.torInside : 0.0f);

        if (!NEAR.has && !FAR.has && !HorizonRenderer.has() && Storms.activeSize() == 0) return;

        float tod = level.getTimeOfDay(partial);
        float day = Mth.clamp(Mth.cos(tod * Mth.TWO_PI) * 2.0f + 0.5f, 0.0f, 1.0f);
        float rain = level.getRainLevel(partial);
        float thunder = level.getThunderLevel(partial);
        float shade = (0.14f + 0.86f * day) * (1.0f - rain * 0.45f) * (1.0f - thunder * 0.25f);
        float r = shade;
        float g = shade;
        float b = Math.min(1.0f, shade + (1.0f - day) * 0.08f);
        // у густій зливі хмари тонуть у тумані: фарбуємо їх у колір туману, небо закриває купол
        float hide = StormFog.hide();
        if (hide > 0.01f) {
            r = Mth.lerp(hide, r, StormFog.FOG_RGB[0] / 0.55f);
            g = Mth.lerp(hide, g, StormFog.FOG_RGB[1] / 0.55f);
            b = Mth.lerp(hide, b, StormFog.FOG_RGB[2] / 0.55f);
        }
        float r2 = r;
        float g2 = g;
        float b2 = b;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        Matrix4f modelView = event.getModelViewMatrix();
        Matrix4f projection = event.getProjectionMatrix();
        debugFar = Projection.far(projection);
        debugNear = NEAR.has;
        debugFarLayer = FAR.has;
        debugHorizon = HorizonRenderer.has();
        debugFarExtent = FAR.extent;

        StormFog.drawDome(modelView, projection);
        // експериментальні об'ємні хмари шейдером: лише коли немає гроз (грози малюють звичайні сітки)
        boolean vol = VolClouds.ready();
        if (vol) {
            VolClouds.render(level, cam, partial, time, height, wx, wz, (float) coverage, r2, g2, b2, modelView, projection);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
        }
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        // найдальші хмари: без запису глибини, щоб не перекривали ближчі шари
        RenderSystem.depthMask(false);
        RenderSystem.setShaderColor(r2, g2, b2, 1.0f);
        if (!vol) HorizonRenderer.draw(cam, wx, wz, height, modelView, projection);
        RenderSystem.depthMask(true);

        // об'ємні суперкомірки і шквальні лінії
        if (vol) SupercellRenderer.clear();
        else SupercellRenderer.render(cam, partial, time, height, r, g, b, modelView, projection);
        RenderSystem.depthMask(true);
        if (!vol) SquallRenderer.render(cam, partial, time, height, r, g, b, modelView, projection);

        // шари хмар без запису глибини: напівпрозорі квадрати не перекривають один одного дірками
        RenderSystem.depthMask(false);
        RenderSystem.setShaderColor(r2, g2, b2, 1.0f);
        if (!vol) {
            FAR.draw(modelView, projection, cam, wx, wz, height);
            NEAR.draw(modelView, projection, cam, wx, wz, height);
        }
        RenderSystem.depthMask(true);

        if (CloudConfig.RAIN_SHAFTS.get() && !vol) {
            RenderSystem.setShaderColor(r2, g2, b2, 1.0f);
            RainShafts.render(cam, partial, time, height, level.getSeaLevel() - 20, modelView, projection);
        }
        RenderSystem.depthMask(true);
        if (vol) TornadoRenderer.clear();
        else TornadoRenderer.render(cam, partial, time, height, r, g, b, modelView, projection);
        SandStormRenderer.render(level, cam, partial, time, modelView, projection);
        if (CloudConfig.RAINBOWS.get()) RainbowRenderer.render(level, cam, partial, time, modelView, projection);
        RenderSystem.setShaderColor(r2, g2, b2, 1.0f);
        if (CloudConfig.LIGHTNING.get()) {
            Lightning.render(cam, partial, height, modelView, projection);
        }

        SquallDamage.render(cam, partial, modelView, projection);
        TornadoEffects.render(cam, partial, modelView, projection);

        if (cam.y < height) {
            RenderSystem.setShaderColor(r2, g2, b2, 1.0f);
            Hail.render(level, cam, wx, wz, time, modelView, projection);
        }
        if (CloudConfig.RAIN.get() && cam.y < height) {
            RenderSystem.setShaderColor(r2, g2, b2, 1.0f);
            RainRenderer.render(level, cam, wx, wz, time, coverage,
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
        HorizonRenderer.clear();
        StormFog.reset();
        SupercellRenderer.clear();
        SquallRenderer.clear();
        SquallDamage.clear();
        TornadoRenderer.clear();
        TornadoEffects.clear();
        SandStorm.clear();
        RainbowRenderer.clear();
        Hail.clear();
        heightOffset = Integer.MIN_VALUE;
        heightChecks = 0;
        RainShafts.clear();
        Lightning.clear();
        RainRenderer.clear();
        Thunder.clear();
        // шторми не чистимо: після перезаходу в той самий світ вони мають лишитися
    }

    // =====================================================================
    // Шар хмар: власний буфер, власний крок сітки
    // =====================================================================
    private static final class Layer {
        final int cell;
        final int snap;
        final int morphTicks;
        final boolean alwaysTop;  // далекий шар малюємо з верхом завжди: збоку видно башти й схили
        float extent = 1000.0f;   // найдальша точка шару від камери, для стиснення до дальньої площини

        VertexBuffer buffer;      // низ хмар
        VertexBuffer topBuffer;   // верх хмар, лише коли камера вище
        boolean has;
        boolean hasTop;
        boolean bTop;

        int bAx = Integer.MIN_VALUE;
        int bAz = Integer.MIN_VALUE;
        int bWxc = Integer.MIN_VALUE;
        int bWzc = Integer.MIN_VALUE;
        int bRc = -1;
        int bInner = -1;
        double bCov = -1;
        long bMorph = -1;

        Layer(int cell, int snap, int morphTicks, boolean alwaysTop) {
            this.alwaysTop = alwaysTop;
            this.incremental = alwaysTop;
            this.cell = cell;
            this.snap = snap;
            this.morphTicks = morphTicks;
        }

        void clear() {
            if (buffer != null) {
                buffer.close();
                buffer = null;
            }
            if (topBuffer != null) {
                topBuffer.close();
                topBuffer = null;
            }
            has = false;
            hasTop = false;
            bAx = Integer.MIN_VALUE;
            bRc = -1;
        }

        // побудова частинами: далекий шар великий, тож вузли рахуємо за кілька кадрів
        final boolean incremental;
        boolean building;
        int jAx, jAz, jWxc, jWzc, jRc, jInner, jRow;
        float jFade, jCov;
        long jGame, jMorph;
        double jCovD;
        boolean jTop;
        float[] hgt, alp, dark, bot, top;

        boolean update(Vec3 cam, double wx, double wz, long gameTime, int rc, int inner, float fadeRatio,
                       double coverage) {
            if (building) {
                advance();
                return true;
            }
            int camCellX = Mth.floor(cam.x / cell);
            int camCellZ = Mth.floor(cam.z / cell);
            int ax = Math.floorDiv(camCellX, snap) * snap;
            int az = Math.floorDiv(camCellZ, snap) * snap;
            int wxc = Mth.floor(wx / cell);
            int wzc = Mth.floor(wz / cell);
            long morph = gameTime / morphTicks;
            boolean top = alwaysTop || wantTop;

            if (ax == bAx && az == bAz && wxc == bWxc && wzc == bWzc && rc == bRc && inner == bInner
                    && coverage == bCov && morph == bMorph && top == bTop) {
                return false;
            }
            jAx = ax;
            jAz = az;
            jWxc = wxc;
            jWzc = wzc;
            jRc = rc;
            jInner = inner;
            jFade = fadeRatio;
            jCov = (float) coverage;
            jCovD = coverage;
            jGame = gameTime;
            jMorph = morph;
            jTop = top;
            jRow = 0;
            int total = (2 * rc + 3) * (2 * rc + 3);
            if (hgt == null || hgt.length != total) {
                hgt = new float[total];
                alp = new float[total];
                dark = new float[total];
                bot = new float[total];
                this.top = new float[total];
            }
            building = true;
            advance();
            return true;
        }

        private void advance() {
            int size = 2 * jRc + 3;
            int rows = incremental ? Math.max(8, size / 8 + 1) : size;
            int end = Math.min(size, jRow + rows);
            nodeRows(jRow, end);
            jRow = end;
            if (jRow >= size) {
                building = false;
                finish();
            }
        }

        void draw(Matrix4f modelViewBase, Matrix4f projection, Vec3 cam, double wx, double wz, int height) {
            if (!has || buffer == null) return;
            float k = Projection.scaleFor(Projection.far(projection), extent);
            Matrix4f mv = new Matrix4f(modelViewBase);
            if (k < 1.0f) mv.scale(k, k, k);
            mv.translate(
                    (float) ((double) bAx * cell + (wx - (double) bWxc * cell) - cam.x),
                    (float) (height - cam.y),
                    (float) ((double) bAz * cell + (wz - (double) bWzc * cell) - cam.z));
            boolean below = cam.y < height;
            // дальній до ближнього: знизу спершу верх, потім низ; зверху навпаки
            if (below) drawTop(mv, projection);
            buffer.bind();
            buffer.drawWithShader(mv, projection, RenderSystem.getShader());
            VertexBuffer.unbind();
            if (!below) drawTop(mv, projection);
        }

        private void drawTop(Matrix4f mv, Matrix4f projection) {
            if (hasTop && topBuffer != null) {
                topBuffer.bind();
                topBuffer.drawWithShader(mv, projection, RenderSystem.getShader());
                VertexBuffer.unbind();
            }
        }

        private void nodeRows(int from, int to) {
            int ax = jAx;
            int az = jAz;
            int wxc = jWxc;
            int wzc = jWzc;
            int rc = jRc;
            int inner = jInner;
            float fadeRatio = jFade;
            int size = 2 * rc + 3;
            float base = 1.0f - jCov;
            float time = (float) jGame;
            float pf = 0.2f / cell;     // частота "пухнастості": хвиля ~20 блоків для детального шару
            float[] hgt = this.hgt;
            float[] alp = this.alp;
            float[] dark = this.dark;
            float[] bot = this.bot;

            // --- вузли: висоти, прозорість, затемнення ---
            for (int i = from; i < to; i++) {
                float x = (float) (ax - rc - 1 + i - wxc) * cell;
                float dx = i - 1 - rc;
                for (int j = 0; j < size; j++) {
                    float z = (float) (az - rc - 1 + j - wzc) * cell;
                    int idx = i * size + j;

                    float s = Storms.intensity(x, z, time);
                    float d = density(x, z, time, cell, s);
                    float t = Mth.clamp((d - base) / 0.25f, 0.0f, 1.0f);

                    float dz = j - 1 - rc;
                    float dist = Mth.sqrt(dx * dx + dz * dz);
                    float hf = 0.0f;
                    float dk = 1.0f;
                    float bs = 0.93f;
                    float crease = 1.0f;
                    if (t > 0.0f) {
                        float puff = noise3(x * pf, z * pf, time * 0.0004f, 5);
                        // м'які краї, пагорби зверху; у шторму хмари вищі й темніші
                        hf = MAX_H * (1.0f + 0.6f * s) * Storms.smooth01(t) * (0.7f + 0.6f * puff);
                        // далекі хмари вищі: здалеку видно башти, а не плаский настил
                        hf *= 1.0f + 1.6f * Storms.smooth01((dist * cell - 300.0f) / 1500.0f);
                        // купчасті верхівки: округлі "кулі" з гострими западинами між ними, а не шипи.
                        // bump = півколо (0 на краях, 1 посередині клітинки шуму)
                        float bw = cell <= 4 ? 0.050f : 0.016f;
                        float n1 = noise3((x * 0.8480f - z * 0.5299f) * bw, (x * 0.5299f + z * 0.8480f) * bw, time * 0.0004f, 21);
                        float n2 = noise3((x * 0.4384f + z * 0.8988f) * bw * 2.1f + 7.0f, (x * 0.8988f - z * 0.4384f) * bw * 2.1f, time * 0.0005f, 22);
                        float b1 = billow(n1);
                        float b2 = billow(n2);
                        hf *= (0.50f + 0.50f * b1) * (0.82f + 0.18f * b2);
                        crease = 0.70f + 0.30f * b1;   // западини між кулями темніші

                        float m = noise3(x * 0.007f, z * 0.007f, time * 0.00015f, 13);
                        float mood = Mth.clamp((m - 0.5f) * 1.8f + 0.5f, 0.0f, 1.0f);
                        // низ освітлюється за плавною товщиною (без пагорбів і пухнастості верху): знизу хмара така ж гладка,
                        // як здалеку, а не розсипається на світлі плями
                        float thick = Mth.clamp((1.0f + 0.6f * s) * Storms.smooth01(t) * 0.95f, 0.0f, 1.0f);
                        dk = (1.0f - 0.14f * mood) * (1.0f - 0.34f * s) * (0.86f + 0.26f * puff) * crease;
                        bs = (0.93f - 0.38f * thick) * (1.0f - 0.34f * mood) * (1.0f - 0.46f * s);
                    }
                    hgt[idx] = hf;
                    dark[idx] = dk;
                    bot[idx] = bs;

                    float fade = 1.0f;
                    if (fadeRatio > 0.0f) {
                        fade = Mth.clamp((1.0f - dist / rc) / fadeRatio, 0.0f, 1.0f);
                    }
                    if (inner > 0) {
                        fade *= Mth.clamp((dist - inner) / 3.0f, 0.0f, 1.0f);
                    }
                    alp[idx] = Storms.smooth01(hf / FADE_H) * fade;
                }
            }

        }

        private void finish() {
            int rc = jRc;
            int size = 2 * rc + 3;
            float[] hgt = this.hgt;
            float[] alp = this.alp;
            float[] dark = this.dark;
            float[] bot = this.bot;
            float[] top = this.top;
            bAx = jAx;
            bAz = jAz;
            bWxc = jWxc;
            bWzc = jWzc;
            bRc = jRc;
            bInner = jInner;
            bCov = jCovD;
            bMorph = jMorph;
            bTop = jTop;
            extent = rc * cell * 1.42f + 300.0f;

            // --- освітлення верху за нахилом поверхні ---
            for (int i = 1; i < size - 1; i++) {
                for (int j = 1; j < size - 1; j++) {
                    int idx = i * size + j;
                    float gx = (hgt[idx + size] - hgt[idx - size]) / (2.0f * cell);
                    float gz = (hgt[idx + 1] - hgt[idx - 1]) / (2.0f * cell);
                    float inv = 1.0f / Mth.sqrt(gx * gx + 1.0f + gz * gz);
                    float lit = Mth.clamp((LY - gx * LX - gz * LZ) * inv, 0.0f, 1.0f);
                    top[idx] = Math.min(0.90f, (0.58f + 0.32f * lit) * dark[idx]);
                }
            }

            // --- меш: низ окремо від верху. Без запису глибини, тому верх малюємо лише коли камера над хмарами ---
            BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (int i = 1; i < size - 2; i++) {
                float x0 = (i - 1 - rc) * (float) cell;
                float x1 = x0 + cell;
                for (int j = 1; j < size - 2; j++) {
                    int a = i * size + j;   // (i, j)
                    int b = a + 1;          // (i, j + 1)
                    int d = a + size;       // (i + 1, j)
                    int c = d + 1;          // (i + 1, j + 1)

                    float maxAlpha = Math.max(Math.max(alp[a], alp[b]), Math.max(alp[c], alp[d]));
                    if (maxAlpha <= 0.02f) continue;

                    float z0 = (j - 1 - rc) * (float) cell;
                    float z1 = z0 + cell;

                    // низ: дзеркальний, пологіший, темніший
                    bb.addVertex(x0, -Math.min(BELLY * hgt[a], 14.0f), z0).setColor(color(bot[a], alp[a]));
                    bb.addVertex(x0, -Math.min(BELLY * hgt[b], 14.0f), z1).setColor(color(bot[b], alp[b]));
                    bb.addVertex(x1, -Math.min(BELLY * hgt[c], 14.0f), z1).setColor(color(bot[c], alp[c]));
                    bb.addVertex(x1, -Math.min(BELLY * hgt[d], 14.0f), z0).setColor(color(bot[d], alp[d]));
                }
            }
            MeshData mesh = bb.build();
            if (mesh == null) {
                has = false;
            } else {
                if (buffer == null) {
                    buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
                }
                buffer.bind();
                buffer.upload(mesh);
                VertexBuffer.unbind();
                has = true;
            }

            hasTop = false;
            if (jTop) {
                BufferBuilder tb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
                for (int i = 1; i < size - 2; i++) {
                    float x0 = (i - 1 - rc) * (float) cell;
                    float x1 = x0 + cell;
                    for (int j = 1; j < size - 2; j++) {
                        int a = i * size + j;
                        int b = a + 1;
                        int d = a + size;
                        int c = d + 1;
                        float maxAlpha = Math.max(Math.max(alp[a], alp[b]), Math.max(alp[c], alp[d]));
                        if (maxAlpha <= 0.02f) continue;
                        float z0 = (j - 1 - rc) * (float) cell;
                        float z1 = z0 + cell;
                        tb.addVertex(x0, hgt[a], z0).setColor(color(top[a], alp[a]));
                        tb.addVertex(x0, hgt[b], z1).setColor(color(top[b], alp[b]));
                        tb.addVertex(x1, hgt[c], z1).setColor(color(top[c], alp[c]));
                        tb.addVertex(x1, hgt[d], z0).setColor(color(top[d], alp[d]));
                    }
                }
                MeshData topMesh = tb.build();
                if (topMesh != null) {
                    if (topBuffer == null) {
                        topBuffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
                    }
                    topBuffer.bind();
                    topBuffer.upload(topMesh);
                    VertexBuffer.unbind();
                    hasTop = true;
                }
            }
        }
    }

    /** Округла "куля" із шуму 0..1: півколо, 0 на межах, 1 посередині. */
    static float billow(float n) {
        float v = 2.0f * n - 1.0f;
        return Mth.sqrt(Math.max(0.0f, 1.0f - v * v));
    }

    // ---------------------------------------------------------- колір

    /** ARGB, з легким синюватим відтінком у тінях. */
    static int color(float shade, float alpha) {
        int a = Mth.clamp((int) (alpha * 255.0f), 0, 255);
        int rg = Mth.clamp((int) (shade * 255.0f), 0, 255);
        int bl = Mth.clamp((int) ((shade + (1.0f - shade) * 0.07f) * 255.0f), 0, 255);
        return (a << 24) | (rg << 16) | (rg << 8) | bl;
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
     * Щільність 0..1 у просторі хмар. Беруться лише ті октави шуму, хвиля яких принаймні
     * втричі довша за крок сітки (інакше шум "рветься" і хмари виходять квадратними).
     * Плюс повільні регіональні хвилі (хмари то густішають, то розсіюються) і вплив шторму.
     */
    private static int heightOffset = Integer.MIN_VALUE;
    private static int heightChecks = 0;

    static float density(float x, float z, float time, int cell, float storm) {
        // хмари навколо штормів, що формуються, стягуються до їхніх центрів
        Storms.warp(x, z, time);
        float wx = Storms.warpX;
        float wz = Storms.warpZ;

        float minWave = 3.0f * cell;
        // великі хмарні маси (період ~500 блоків) домінують; дрібні шари лише надають форму краям
        float sum = noise3(wx * 0.0021f, wz * 0.0021f, time * 0.00012f, 5) * 0.50f
                + noise3(wx * 0.0055f + 31.0f, wz * 0.0055f - 17.0f, time * 0.0002f, 6) * 0.26f;
        float weight = 0.76f;
        sum += noise3(wx * 0.01175f, wz * 0.01175f, time * 0.00025f, 1) * 0.16f;
        weight += 0.16f;
        if (minWave <= 33.0f) {
            float x2 = wx * 0.8480f - wz * 0.5299f;
            float z2 = wx * 0.5299f + wz * 0.8480f;
            sum += noise3(x2 * 0.03f, z2 * 0.03f, time * 0.00035f, 2) * 0.10f;
            weight += 0.10f;
        }
        if (minWave <= 14.0f) {
            float x3 = wx * 0.4384f - wz * 0.8988f;
            float z3 = wx * 0.8988f + wz * 0.4384f;
            sum += noise3(x3 * 0.07f, z3 * 0.07f, time * 0.0005f, 3) * 0.06f;
            weight += 0.06f;
        }
        float raw = sum / weight;
        float d = Mth.clamp((raw - 0.5f) * 2.4f + 0.5f, 0.0f, 1.0f);

        float life = noise3(wx * 0.004f, wz * 0.004f, time * 0.00015f, 11);
        float clear = Storms.eyeClear(x, z, time);   // око циклону: чисте небо
        return Mth.clamp((d + (life - 0.5f) * 0.5f + storm * 0.55f) * (1.0f - clear), 0.0f, 1.0f);
    }
}
