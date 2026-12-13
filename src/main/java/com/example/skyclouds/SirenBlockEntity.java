package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Клієнтська логіка сирени: торнадо в межах 500 блоків або редстоун, звук дзвону низьким тоном. */
public class SirenBlockEntity extends BlockEntity {
    private boolean alarm;

    public SirenBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.SIREN_BE.get(), pos, state);
    }

    void clientTick(Level level, BlockPos pos) {
        long t = level.getGameTime();
        if ((t + pos.asLong()) % 20L == 0L) {
            alarm = level.hasNeighborSignal(pos) || Sensors.tornadoNear(level, pos, 500.0f);
        }
        if (!alarm) return;
        long m = t % 40L;
        if (m == 0L || m == 12L) {
            level.playLocalSound(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, SoundEvents.BELL_BLOCK,
                    SoundSource.BLOCKS, 8.0f, m == 0L ? 0.6f : 0.5f, false);
        }
    }
}
