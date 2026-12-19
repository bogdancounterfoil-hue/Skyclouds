package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Сезонний кондиціонер. Порожній: працює сам в обидва боки (зимою гріє, влітку холодить), без палива.
 * Із відром води всередині: випаровує воду й сильно охолоджує повітря навколо. Із відром лави: сильно гріє.
 * Відро не витрачається: його можна забрати порожньою рукою (або воно випаде, якщо зламати блок).
 * Надворі діє слабо й близько, у закритому приміщенні тримає температуру в усій кімнаті.
 * Саму дію рахує клієнт у {@link Temperature}.
 */
public class ConditionerBlock extends Block {
    /** 0 порожній (авто), 1 відро води (холод), 2 відро лави (тепло). */
    public static final IntegerProperty MODE = IntegerProperty.create("mode", 0, 2);

    public ConditionerBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(MODE, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(MODE);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
            InteractionHand hand, BlockHitResult hit) {
        if (state.getValue(MODE) == 0 && (stack.is(Items.WATER_BUCKET) || stack.is(Items.LAVA_BUCKET))) {
            boolean water = stack.is(Items.WATER_BUCKET);
            if (!level.isClientSide) {
                level.setBlock(pos, state.setValue(MODE, water ? 1 : 2), 3);
                level.playSound(null, pos, water ? SoundEvents.BUCKET_EMPTY : SoundEvents.BUCKET_EMPTY_LAVA,
                        SoundSource.BLOCKS, 1.0f, 1.0f);
                if (!player.getAbilities().instabuild) stack.shrink(1);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        int mode = state.getValue(MODE);
        if (mode == 0) return InteractionResult.PASS;
        if (!level.isClientSide) {
            ItemStack back = new ItemStack(mode == 1 ? Items.WATER_BUCKET : Items.LAVA_BUCKET);
            level.setBlock(pos, state.setValue(MODE, 0), 3);
            level.playSound(null, pos, mode == 1 ? SoundEvents.BUCKET_FILL : SoundEvents.BUCKET_FILL_LAVA,
                    SoundSource.BLOCKS, 1.0f, 1.0f);
            if (!player.addItem(back)) Block.popResource(level, pos, back);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        int mode = state.getValue(MODE);
        if (mode != 0 && !level.isClientSide && !player.getAbilities().instabuild) {
            Block.popResource(level, pos, new ItemStack(mode == 1 ? Items.WATER_BUCKET : Items.LAVA_BUCKET));
        }
        return super.playerWillDestroy(level, pos, state, player);
    }
}
