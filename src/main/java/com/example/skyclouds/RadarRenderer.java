package com.example.skyclouds;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

/** Малює над радаром горизонтальний екран 3x3 (радар під його центром). Північ угорі екрана. */
public class RadarRenderer implements BlockEntityRenderer<RadarBlockEntity> {
    public RadarRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(RadarBlockEntity be, float partial, PoseStack ps, MultiBufferSource bufs, int light,
            int overlay) {
        if (be.getLevel() == null) return;
        RadarScreen s;
        if (be.screen instanceof RadarScreen rs) {
            s = rs;
        } else {
            s = new RadarScreen(be.getBlockPos());
            be.screen = s;
        }
        s.update(be.getBlockPos(), be.getLevel().getGameTime() + partial);
        VertexConsumer vc = bufs.getBuffer(RenderType.entityCutoutNoCull(s.loc));
        PoseStack.Pose p = ps.last();
        float y = 1.0f + 1.0f / 32.0f;
        int full = LightTexture.FULL_BRIGHT;
        // зверху: u вздовж X, v вздовж Z (v=0 на півночі, тобто −Z)
        vert(p, vc, full, overlay, 0, 1, 0, -1.0f, y, -1.0f, 0.0f, 0.0f);
        vert(p, vc, full, overlay, 0, 1, 0, -1.0f, y, 2.0f, 0.0f, 1.0f);
        vert(p, vc, full, overlay, 0, 1, 0, 2.0f, y, 2.0f, 1.0f, 1.0f);
        vert(p, vc, full, overlay, 0, 1, 0, 2.0f, y, -1.0f, 1.0f, 0.0f);
        // знизу (щоб екран було видно й знизу)
        vert(p, vc, full, overlay, 0, -1, 0, -1.0f, y, -1.0f, 0.0f, 0.0f);
        vert(p, vc, full, overlay, 0, -1, 0, 2.0f, y, -1.0f, 1.0f, 0.0f);
        vert(p, vc, full, overlay, 0, -1, 0, 2.0f, y, 2.0f, 1.0f, 1.0f);
        vert(p, vc, full, overlay, 0, -1, 0, -1.0f, y, 2.0f, 0.0f, 1.0f);
    }

    public AABB getRenderBoundingBox(RadarBlockEntity be) {
        BlockPos b = be.getBlockPos();
        return new AABB(b.getX() - 1, b.getY(), b.getZ() - 1, b.getX() + 2, b.getY() + 2, b.getZ() + 2);
    }

    private static void vert(PoseStack.Pose p, VertexConsumer vc, int light, int ov, float nx, float ny, float nz,
            float x, float y, float z, float u, float v) {
        vc.addVertex(p, x, y, z).setColor(255, 255, 255, 255).setUv(u, v)
                .setOverlay(ov).setLight(light).setNormal(p, nx, ny, nz);
    }
}
