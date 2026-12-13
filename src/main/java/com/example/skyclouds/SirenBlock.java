package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/** Сирена: гуде, коли торнадо ближче за 500 блоків (або подано редстоун-сигнал). */
public class SirenBlock extends Block implements EntityBlock {
    public SirenBlock(Properties props) {
        super(props);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SirenBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (!level.isClientSide || type != ModBlocks.SIREN_BE.get()) return null;
        return (lvl, p, st, be) -> {
            if (be instanceof SirenBlockEntity s) s.clientTick(lvl, p);
        };
    }
}
