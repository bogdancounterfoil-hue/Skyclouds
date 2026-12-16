package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Тримає клієнтський екран радара (тип Object, щоб клас не тягнув клієнтський код на сервері). */
public class RadarBlockEntity extends BlockEntity {
    Object screen;

    public RadarBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.RADAR_BE.get(), pos, state);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (screen instanceof AutoCloseable ac) {
            try {
                ac.close();
            } catch (Exception ignored) {
            }
        }
        screen = null;
    }
}
