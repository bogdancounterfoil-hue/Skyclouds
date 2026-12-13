package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;

/** Клієнтська перевірка: торнадо в межах 450 блоків → повідомляє серверу сигнал 15. */
public class DetectorBlockEntity extends BlockEntity {
    private int lastSent = -1;
    private int sinceSent = 0;

    public DetectorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.DETECTOR_BE.get(), pos, state);
    }

    void clientTick(Level level, BlockPos pos, BlockState state) {
        if ((level.getGameTime() + pos.asLong()) % 20L != 0L) return;
        int power = Sensors.tornadoNear(level, pos, 450.0f) ? 15 : 0;
        sinceSent++;
        if (power != state.getValue(TornadoDetectorBlock.POWER) && (power != lastSent || sinceSent >= 5)) {
            lastSent = power;
            sinceSent = 0;
            PacketDistributor.sendToServer(new Net.SensorPayload(pos.asLong(), power));
        }
    }
}
