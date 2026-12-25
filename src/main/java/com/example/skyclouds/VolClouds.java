package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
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
    private static String error = "not loaded";

    private VolClouds() {}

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

        Matrix4f inv = new Matrix4f(projection).mul(modelView).invert();
        sh.safeGetUniform("InvPV").set(inv);
        sh.safeGetUniform("CamPos").set((float) cam.x, (float) cam.y, (float) cam.z, 0.0f);
        sh.safeGetUniform("P0").set(baseY, 70.0f, coverage, time);
        sh.safeGetUniform("P1").set((float) wx, (float) wz, steps, day);
        sh.safeGetUniform("SunDir").set(sx, sy, 0.0f, 0.0f);
        sh.safeGetUniform("Tint").set(r, g, b, 1.0f);
        sh.setSampler("Depth", mc.getMainRenderTarget().getDepthTextureId());

        RenderSystem.setShader(() -> sh);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.disableCull();
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        bb.addVertex(-1.0f, -1.0f, 0.0f);
        bb.addVertex(1.0f, -1.0f, 0.0f);
        bb.addVertex(1.0f, 1.0f, 0.0f);
        bb.addVertex(-1.0f, 1.0f, 0.0f);
        BufferUploader.drawWithShader(bb.buildOrThrow());
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
    }
}
