package com.example.skyclouds;

import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Календар: правий клік показує число, місяць, сезон і скільки років минуло у світі. */
public class CalendarItem extends Item {
    public CalendarItem(Properties props) {
        super(props);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            player.displayClientMessage(Component.literal("[Calendar] " + GameCalendar.describe(level.getDayTime())), false);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }
}
