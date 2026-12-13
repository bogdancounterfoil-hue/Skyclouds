package com.example.skyclouds;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

/** Малює обертові лопаті анемометра: 4 штанги, на кінцях відкриті «чашки», які ловлять вітер. */
public class AnemometerRenderer implements BlockEntityRenderer<AnemometerBlockEntity> {
    private static final ResourceLocation TEX =
            ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "textures/block/anemometer.png");

    public AnemometerRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(AnemometerBlockEntity be, float partial, PoseStack ps, MultiBufferSource bufs, int light,
            int overlay) {
        VertexConsumer vc = bufs.getBuffer(RenderType.entityCutoutNoCull(TEX));
        ps.pushPose();
        ps.translate(0.5, 13.0 / 16.0, 0.5);
        ps.mulPose(Axis.YP.rotationDegrees(be.angle(partial)));
        box(ps, vc, -1.5f, -1.5f, -1.5f, 1.5f, 1.5f, 1.5f, light, overlay);
        for (int i = 0; i < 4; i++) {
            ps.pushPose();
            ps.mulPose(Axis.YP.rotationDegrees(i * 90.0f));
            box(ps, vc, 1.5f, -0.5f, -0.5f, 7.0f, 0.5f, 0.5f, light, overlay);   // штанга
            box(ps, vc, 6.5f, -1.5f, -1.5f, 9.5f, 1.5f, -1.0f, light, overlay);  // спинка чашки
            box(ps, vc, 6.5f, 1.0f, -1.5f, 9.5f, 1.5f, 1.5f, light, overlay);    // верх
            box(ps, vc, 6.5f, -1.5f, -1.5f, 9.5f, -1.0f, 1.5f, light, overlay);  // низ
            box(ps, vc, 9.0f, -1.5f, -1.5f, 9.5f, 1.5f, 1.5f, light, overlay);   // зовнішній бік
            box(ps, vc, 6.5f, -1.5f, -1.5f, 7.0f, 1.5f, 1.5f, light, overlay);   // внутрішній бік
            ps.popPose();
        }
        ps.popPose();
    }

    private static void box(PoseStack ps, VertexConsumer vc, float x1, float y1, float z1, float x2, float y2,
            float z2, int light, int ov) {
        PoseStack.Pose p = ps.last();
        quad(p, vc, light, ov, 0, 1, 0, x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1);
        quad(p, vc, light, ov, 0, -1, 0, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2);
        quad(p, vc, light, ov, 0, 0, 1, x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2);
        quad(p, vc, light, ov, 0, 0, -1, x1, y1, z1, x1, y2, z1, x2, y2, z1, x2, y1, z1);
        quad(p, vc, light, ov, 1, 0, 0, x2, y1, z1, x2, y2, z1, x2, y2, z2, x2, y1, z2);
        quad(p, vc, light, ov, -1, 0, 0, x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1);
    }

    private static void quad(PoseStack.Pose p, VertexConsumer vc, int light, int ov, float nx, float ny, float nz,
            float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float dx,
            float dy, float dz) {
        vert(p, vc, light, ov, nx, ny, nz, ax, ay, az, 0.0f, 0.0f);
        vert(p, vc, light, ov, nx, ny, nz, bx, by, bz, 1.0f, 0.0f);
        vert(p, vc, light, ov, nx, ny, nz, cx, cy, cz, 1.0f, 1.0f);
        vert(p, vc, light, ov, nx, ny, nz, dx, dy, dz, 0.0f, 1.0f);
    }

    private static void vert(PoseStack.Pose p, VertexConsumer vc, int light, int ov, float nx, float ny, float nz,
            float x, float y, float z, float u, float v) {
        vc.addVertex(p, x / 16.0f, y / 16.0f, z / 16.0f).setColor(255, 255, 255, 255).setUv(u, v)
                .setOverlay(ov).setLight(light).setNormal(p, nx, ny, nz);
    }
}
