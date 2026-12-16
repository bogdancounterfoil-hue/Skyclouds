package com.example.skyclouds;

import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** Клієнтська реєстрація рендерера блоків (викликається лише на клієнті). */
final class ClientBlocks {
    private ClientBlocks() {}

    static void renderers(EntityRenderersEvent.RegisterRenderers e) {
        e.registerBlockEntityRenderer(ModBlocks.ANEMOMETER_BE.get(), AnemometerRenderer::new);
        e.registerBlockEntityRenderer(ModBlocks.RADAR_BE.get(), RadarRenderer::new);
    }
}
