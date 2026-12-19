package com.example.skyclouds;

import net.minecraft.world.level.block.Block;

/**
 * Сезонний кондиціонер: узимку зігріває, влітку охолоджує. Працює завжди, без палива. Надворі діє слабо й близько,
 * а в закритому приміщенні (над головою гравця є дах) утримує комфортну температуру в усій кімнаті.
 * Саму дію рахує клієнт у {@link Temperature}, тому блок простий.
 */
public class ConditionerBlock extends Block {
    public ConditionerBlock(Properties props) {
        super(props);
    }
}
