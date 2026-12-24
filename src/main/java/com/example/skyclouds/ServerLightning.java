package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/**
 * Удар блискавки в землю (клієнт повідомляє точку): б'є й підпалює істот поруч, може запалити суху землю й дерево.
 * Блискавковід поруч (до 9 блоків) перетягує удар на себе й гасить його без пожежі. Під сильним дощем вогонь рідкісний,
 * а в посуху (удар поза дощем) частий.
 */
final class ServerLightning {
    private static final java.util.Random RND = new java.util.Random();

    private ServerLightning() {}

    static void strike(ServerLevel level, double x, double z, float wet) {
        if (!WorldConfig.LIGHTNING_EFFECTS.get()) return;
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        if (!level.hasChunkAt(new BlockPos(bx, 64, bz))) return;
        BlockPos rod = findRod(level, bx, bz);
        boolean grounded = rod != null;
        BlockPos top;
        if (grounded) {
            top = rod;
        } else {
            int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
            top = new BlockPos(bx, h, bz);
        }
        level.playSound(null, top, SoundEvents.LIGHTNING_BOLT_IMPACT, SoundSource.WEATHER, 3.0f, 0.9f + RND.nextFloat() * 0.2f);

        if (grounded) return;     // блискавковід прийняв удар
        // істоти біля точки удару
        AABB box = new AABB(top).inflate(3.5);
        for (Entity e : level.getEntities((Entity) null, box, en -> en instanceof LivingEntity)) {
            e.hurt(level.damageSources().lightningBolt(), 5.0f);
            e.setRemainingFireTicks(160);
        }

        // пожежа: потрібна суха погода, сильний дощ гасить
        if (RND.nextFloat() > 0.9f * (1.0f - wet)) return;
        for (int k = 0; k < 3; k++) {
            BlockPos p = k == 0 ? top : top.offset(RND.nextInt(3) - 1, 0, RND.nextInt(3) - 1);
            if (level.getBlockState(p).isAir() && BaseFireBlock.canBePlacedAt(level, p, Direction.UP)) {
                level.setBlockAndUpdate(p, BaseFireBlock.getState(level, p));
                ServerWildfire.add(p);
            }
        }
    }

    /** Найближчий блискавковід, що виступає над землею поруч. */
    private static BlockPos findRod(ServerLevel level, int x, int z) {
        BlockPos best = null;
        double bestD = 1.0e9;
        for (int dx = -9; dx <= 9; dx += 1) {
            for (int dz = -9; dz <= 9; dz += 1) {
                int px = x + dx;
                int pz = z + dz;
                if (!level.hasChunkAt(new BlockPos(px, 64, pz))) continue;
                int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, px, pz);
                BlockPos p = new BlockPos(px, h - 1, pz);
                if (level.getBlockState(p).is(Blocks.LIGHTNING_ROD)) {
                    double d = dx * dx + dz * dz;
                    if (d < bestD) {
                        bestD = d;
                        best = p;
                    }
                }
            }
        }
        return best;
    }
}
