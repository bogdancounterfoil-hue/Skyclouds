package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Клієнтська логіка сирени: торнадо в межах 500 блоків (або редстоун) → звук сирени (~15.9 с).
 * Поки загроза лишається, звук повторюється через 3 секунди після закінчення.
 */
public class SirenBlockEntity extends BlockEntity {
    /** Довжина звуку (тіки) + пауза 3 секунди. */
    private static final long PERIOD = 318L + 60L;

    private boolean alarm;
    private long nextPlay;

    public SirenBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.SIREN_BE.get(), pos, state);
    }

    void clientTick(Level level, BlockPos pos) {
        long t = level.getGameTime();
        if ((t + pos.asLong()) % 20L == 0L) {
            boolean red = level.hasNeighborSignal(pos);
            boolean tor = Sensors.tornadoNear(level, pos, 500.0f);
            boolean now = red || tor;
            if (now != alarm) {
                ClientDebug.say("Сирена " + (now ? "УВІМКНЕНА" : "вимкнена") + (red ? " (редстоун)" : "")
                        + (tor ? " (торнадо ближче 500)" : ""));
                if (now) ClientDebug.soundTest();
                if (now) ClientDebug.say("звук siren у sounds.json: " + (ClientDebug.soundKnown() ? "ЗНАЙДЕНО" : "НЕ ЗНАЙДЕНО"));
            }
            alarm = now;
        }
        if (!alarm || t < nextPlay) return;
        nextPlay = t + PERIOD;
        level.playLocalSound(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, ModBlocks.SIREN_SOUND.get(),
                SoundSource.BLOCKS, 32.0f, 1.0f, false);
    }
}
