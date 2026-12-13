package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;

/** Анемометр: клієнт міряє вітер, крутить лопаті й повідомляє серверу рівень редстоун-сигналу. */
public class AnemometerBlockEntity extends BlockEntity {
    private int lastSent = -1;
    private int sinceSent = 0;
    private float mph;
    private float angle;
    private float speed;

    public AnemometerBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.ANEMOMETER_BE.get(), pos, state);
    }

    /** Кут лопатей (градуси) з урахуванням часткового тіку. */
    public float angle(float partial) {
        return angle + speed * partial;
    }

    void clientTick(Level level, BlockPos pos, BlockState state) {
        long t = level.getGameTime() + pos.asLong();
        if (t % 10L == 0L) mph = Sensors.mph(level, pos);
        float target = Math.min(40.0f, mph * 0.55f);
        speed += (target - speed) * 0.08f;
        angle = (angle + speed) % 360.0f;
        if (t % 20L != 0L) return;
        int power = Math.max(0, Math.min(15, (int) (mph / 10.0f)));
        sinceSent++;
        if (power != state.getValue(AnemometerBlock.POWER) && (power != lastSent || sinceSent >= 5)) {
            lastSent = power;
            sinceSent = 0;
            PacketDistributor.sendToServer(new Net.SensorPayload(pos.asLong(), power));
        }
    }
}
