package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.material.FogType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;

/**
 * Серпанок під сильною грозою: коли ви стоїте під дощовим стовпом великої грози чи суперкомірки,
 * видимість вдалину різко падає, ніби все потонуло в зливі.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class StormFog {
    private static final float TARGET_FAR_RAIN = 10.0f;
    private static final float TARGET_FAR_SNOW = 7.0f;   // у заметілі видно ще менше   // дальність видимості в повну зливу, блоків
    private static float factor;
    private static float brown;
    private static float inside;   // у воронці торнадо: білий туман
    private static final float[] SAND_RGB = {0.66f, 0.48f, 0.27f};

    private StormFog() {}

    /** Викликається раз на кадр: target 0..1 це бажана сила серпанку, змінюється плавно. */
    static void update(float target, float dust, float in) {
        factor += (target - factor) * 0.08f;
        inside += (in - inside) * 0.30f;
        if (inside < 0.003f) inside = 0.0f;
        if (factor < 0.002f) factor = 0.0f;
        brown += (dust - brown) * 0.04f;
        if (brown < 0.002f) brown = 0.0f;
    }

    /** Наскільки камера всередині воронки торнадо, 0..1. */
    static float inside() {
        return inside;
    }

    static float level() {
        return factor;
    }

    /** Останній колір туману (рахується в ComputeFogColor): ним фарбуємо купол замість неба. */
    static final float[] FOG_RGB = {0.26f, 0.26f, 0.28f};

    private static VertexBuffer dome;

    /** Наскільки сховати небо й хмари за туманом 0..1: у густій зливі неба не видно взагалі. */
    static float hide() {
        return Math.max(Math.max(Storms.smooth01((factor - 0.12f) / 0.30f), Math.min(1.0f, inside * 1.5f)),
                Storms.smooth01((SandStorm.fog - 0.15f) / 0.30f));
    }

    /** Купол кольору туману навколо камери: закриває блакить неба в дірках між хмарами. */
    static void drawDome(Matrix4f modelView, Matrix4f projection) {
        float hide = hide();
        if (hide <= 0.01f) return;
        if (dome == null) {
            BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            int lat = 10;
            int lon = 24;
            for (int i = 0; i < lat; i++) {
                float a0 = -Mth.PI * 0.5f + Mth.PI * i / lat;
                float a1 = -Mth.PI * 0.5f + Mth.PI * (i + 1) / lat;
                for (int j = 0; j < lon; j++) {
                    float b0 = Mth.TWO_PI * j / lon;
                    float b1 = Mth.TWO_PI * (j + 1) / lon;
                    sv(bb, a0, b0);
                    sv(bb, a0, b1);
                    sv(bb, a1, b1);
                    sv(bb, a1, b0);
                }
            }
            MeshData mesh = bb.build();
            if (mesh == null) return;
            dome = new VertexBuffer(VertexBuffer.Usage.STATIC);
            dome.bind();
            dome.upload(mesh);
            VertexBuffer.unbind();
        }
        float far = Projection.far(projection);
        Matrix4f mv = new Matrix4f(modelView);
        mv.scale(far * 0.97f, far * 0.97f, far * 0.97f);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.depthMask(false);
        RenderSystem.setShaderColor(FOG_RGB[0], FOG_RGB[1], FOG_RGB[2], Math.min(1.0f, hide));
        dome.bind();
        dome.drawWithShader(mv, projection, RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.depthMask(true);
    }

    private static void sv(BufferBuilder bb, float lat, float lon) {
        float c = (float) Math.cos(lat);
        float up = Math.max(0.0f, (float) Math.sin(lat));
        int v = Mth.clamp((int) (255.0f * (1.0f - 0.30f * up * (2.0f - up))), 0, 255);
        bb.addVertex(c * (float) Math.cos(lon), (float) Math.sin(lat), c * (float) Math.sin(lon))
                .setColor((255 << 24) | (v << 16) | (v << 8) | v);
    }

    static void reset() {
        factor = 0.0f;
        brown = 0.0f;
        inside = 0.0f;
        if (dome != null) {
            dome.close();
            dome = null;
        }
    }

    /** У зливі туман темно-сірий, а не блакитний: крізь нього майже нічого не видно. */
    @SubscribeEvent
    public static void onFogColor(ViewportEvent.ComputeFogColor event) {
        if (!CloudConfig.ENABLED.get()) return;
        float sand = SandStorm.fog;
        float mist = factor > 0.01f ? 0.0f : Seasons.mist();
        if (sand > 0.01f) {
            float avg0 = (event.getRed() + event.getGreen() + event.getBlue()) / 3.0f;
            float lum0 = Mth.clamp(avg0 / 0.7f, 0.25f, 1.0f);
            float t = Mth.clamp(sand * 1.6f, 0.0f, 1.0f);
            event.setRed(Mth.lerp(t, event.getRed(), SAND_RGB[0] * lum0));
            event.setGreen(Mth.lerp(t, event.getGreen(), SAND_RGB[1] * lum0));
            event.setBlue(Mth.lerp(t, event.getBlue(), SAND_RGB[2] * lum0));
            FOG_RGB[0] = event.getRed();
            FOG_RGB[1] = event.getGreen();
            FOG_RGB[2] = event.getBlue();
        } else if (mist > 0.02f) {
            float avg0 = (event.getRed() + event.getGreen() + event.getBlue()) / 3.0f;
            float lum0 = Mth.clamp(avg0 / 0.7f, 0.3f, 1.0f);
            float t = mist * 0.6f;
            event.setRed(Mth.lerp(t, event.getRed(), 0.80f * lum0));
            event.setGreen(Mth.lerp(t, event.getGreen(), 0.82f * lum0));
            event.setBlue(Mth.lerp(t, event.getBlue(), 0.85f * lum0));
        }
        if ((factor <= 0.01f && inside <= 0.01f) || sand > 0.01f) return;
        float t = Mth.clamp(factor * 1.5f, 0.0f, 1.0f);
        float avg = (event.getRed() + event.getGreen() + event.getBlue()) / 3.0f;
        float lum = Mth.clamp(avg / 0.7f, 0.2f, 1.0f);
        float gray = (Seasons.snowing(Seasons.gameTime) ? 0.64f : 0.33f) * lum;
        float b = Mth.clamp(brown * 1.3f, 0.0f, 1.0f);
        // біля торнадо серпанок коричневий від пилюки
        float tr = Mth.lerp(b, gray * 0.92f, 0.46f * lum);
        float tg = Mth.lerp(b, gray * 1.0f, 0.37f * lum);
        float tb = Mth.lerp(b, gray * 1.16f, 0.27f * lum);
        float wr = Mth.lerp(t, event.getRed(), tr);
        float wg = Mth.lerp(t, event.getGreen(), tg);
        float wb = Mth.lerp(t, event.getBlue(), tb);
        // усередині воронки туман білий
        float wl = 0.88f * lum;
        event.setRed(Mth.lerp(inside, wr, wl));
        event.setGreen(Mth.lerp(inside, wg, wl * 1.01f));
        event.setBlue(Mth.lerp(inside, wb, wl * 1.04f));
        FOG_RGB[0] = event.getRed();
        FOG_RGB[1] = event.getGreen();
        FOG_RGB[2] = event.getBlue();
    }

    @SubscribeEvent
    public static void onFog(ViewportEvent.RenderFog event) {
        if (!CloudConfig.ENABLED.get()) return;
        if (event.getMode() != FogRenderer.FogMode.FOG_TERRAIN) return;
        if (Minecraft.getInstance().level == null) return;
        if (event.getType() != FogType.NONE) return;
        float sand = SandStorm.fog;
        if (sand > 0.01f) {
            // піщана буря: у гущі видно кілька блоків
            float farS = event.getFarPlaneDistance();
            float tgt = 6.0f + 30.0f * (1.0f - Mth.clamp(sand * 1.2f, 0.0f, 1.0f));
            if (farS > tgt) {
                float nfs = tgt + (farS - tgt) * (float) Math.pow(1.0f - Mth.clamp(sand, 0.0f, 1.0f), 3.0);
                event.setFarPlaneDistance(nfs);
                event.setNearPlaneDistance(Math.min(event.getNearPlaneDistance(), nfs * 0.02f));
                event.setCanceled(true);
            }
            return;
        }
        if (factor <= 0.01f && inside <= 0.01f) {
            // ранковий туман: біля води й після ночі видимість падає до 60-100 блоків
            float mist = Seasons.mist();
            if (mist <= 0.02f) return;
            float farM = event.getFarPlaneDistance();
            float tgt = 55.0f;
            if (farM <= tgt) return;
            float nfm = Mth.lerp(mist * 0.9f, farM, tgt);
            event.setFarPlaneDistance(nfm);
            event.setNearPlaneDistance(Math.min(event.getNearPlaneDistance(), nfm * 0.03f));
            event.setCanceled(true);
            return;
        }
        float far = event.getFarPlaneDistance();
        float target = (Seasons.snowing(Seasons.gameTime) ? TARGET_FAR_SNOW : TARGET_FAR_RAIN) - 6.0f * Mth.clamp(brown, 0.0f, 1.0f);   // у пилюці торнадо видно ще менше
        target = Mth.lerp(inside, target, 0.5f);                          // у воронці видно півблока
        if (far <= target) return;
        // туман "дихає": хвилі зливи роблять видимість то трохи більшою, то меншою
        long gt = Minecraft.getInstance().level.getGameTime();
        float wave = 1.0f + 0.14f * (float) (Math.sin(gt * 0.021) * Math.sin(gt * 0.0093 + 1.7));
        float f = Math.max(factor, inside);
        float tw = target * Mth.lerp(inside, wave, 1.0f);
        // нелінійно: щойно входите в дощ, туман різко густішає, а не повільно наповзає
        float nf = tw + (far - tw) * (float) Math.pow(1.0f - f, 3.0);
        event.setFarPlaneDistance(nf);
        // біля очей повітря чисте, густішає з відстанню: немає відчуття скляної кулі навколо
        event.setNearPlaneDistance(Math.min(event.getNearPlaneDistance(), nf * 0.02f));
        // без cancel NeoForge ігнорує змінені значення туману
        event.setCanceled(true);
    }
}
