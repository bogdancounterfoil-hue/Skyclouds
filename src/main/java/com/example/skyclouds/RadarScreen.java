package com.example.skyclouds;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

/** Клієнтський екран одного радара: динамічна текстура, яку заповнює RadarImage. */
final class RadarScreen implements AutoCloseable {
    final RadarImage img = new RadarImage();
    final DynamicTexture tex = new DynamicTexture(RadarImage.N, RadarImage.N, true);
    final ResourceLocation loc;
    private final int[] last = new int[RadarImage.N * RadarImage.N];

    RadarScreen(BlockPos pos) {
        loc = ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "radar/" + Long.toHexString(pos.asLong()));
        Minecraft.getInstance().getTextureManager().register(loc, tex);
    }

    void update(BlockPos pos, float time) {
        double ox = Wind.offsetX(time);
        double oz = Wind.offsetZ(time);
        double rx = pos.getX() + 0.5;
        double rz = pos.getZ() + 0.5;
        RadarImage.track(time, ox, oz);
        img.sweep(time, rx, rz, ox, oz);
        img.compose(time, rx, rz, ox, oz);
        NativeImage px = tex.getPixels();
        if (px == null) return;
        boolean changed = false;
        int n = RadarImage.N;
        for (int i = 0; i < n * n; i++) {
            int c = img.out[i];
            if (c == last[i]) continue;
            last[i] = c;
            int abgr = (c & 0xFF00FF00) | ((c >> 16) & 0xFF) | ((c & 0xFF) << 16);
            px.setPixelRGBA(i % n, i / n, abgr);
            changed = true;
        }
        if (changed) tex.upload();
    }

    @Override
    public void close() {
        Minecraft.getInstance().getTextureManager().release(loc);
        tex.close();
    }
}
