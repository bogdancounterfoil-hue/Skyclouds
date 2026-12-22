package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * Повені й холодний дощ.
 * Тривалий сильний дощ накопичує "навантаження" (0..100). Коли воно перевищує 30, прибережні блоки річок і озер
 * перетікають: вода з'являється на березі над рівнем поверхні й розтікається по землі. Після дощу навантаження
 * спадає, і вода відступає (найстаріші джерела прибираються).
 * Джерела не зберігаються в світі: якщо сервер вимкнули посеред повені, кілька блоків води можуть лишитися.
 * Холодний дощ (пора біля нуля градусів) сповільнює гравця надворі й обламує обледенілі листки.
 */
final class ServerFlood {
    private static final java.util.Random RND = new java.util.Random();
    private static final Map<ResourceKey<Level>, float[]> STATE = new HashMap<>();   // [навантаження, остання подія, x, z]
    private static final Map<ResourceKey<Level>, ArrayDeque<Long>> SOURCES = new HashMap<>();
    private static int tick;

    private ServerFlood() {}

    static void rain(ServerPlayer sp, float inten, float heavy, boolean freezing) {
        ServerLevel level = sp.serverLevel();
        if (!freezing) ServerDrought.rain(level, sp.getX(), sp.getZ(), inten, heavy);
        if (freezing) {
            freezingRain(sp, level, inten);
            return;
        }
        if (!WorldConfig.FLOODS.get()) return;
        float[] s = STATE.computeIfAbsent(level.dimension(), k -> new float[4]);
        s[0] = Math.min(100.0f, s[0] + 0.2f * inten * (0.4f + heavy));
        s[1] = level.getGameTime();
        s[2] = (float) sp.getX();
        s[3] = (float) sp.getZ();
    }

    private static void freezingRain(ServerPlayer sp, ServerLevel level, float inten) {
        if (!WorldConfig.FREEZING_RAIN.get()) return;
        sp.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 80, 0, false, false));
        if (inten < 0.5f) return;
        for (int k = 0; k < 2; k++) {
            if (RND.nextFloat() > 0.25f) continue;
            int bx = (int) Math.floor(sp.getX() + (RND.nextDouble() - 0.5) * 50.0);
            int bz = (int) Math.floor(sp.getZ() + (RND.nextDouble() - 0.5) * 50.0);
            if (!level.hasChunkAt(new BlockPos(bx, 64, bz))) continue;
            int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
            BlockPos p = new BlockPos(bx, h - 1, bz);
            if (level.getBlockState(p).is(BlockTags.LEAVES)) level.destroyBlock(p, true);   // гілки ламаються під льодом
        }
    }

    static void tick(ServerLevel level) {
        if (++tick % 40 != 0) return;
        float[] s = STATE.get(level.dimension());
        ArrayDeque<Long> dq = SOURCES.computeIfAbsent(level.dimension(), k -> new ArrayDeque<>());
        if (s == null && dq.isEmpty()) return;
        if (s == null) s = new float[4];
        STATE.put(level.dimension(), s);
        boolean raining = level.getGameTime() - (long) s[1] < 120L;
        if (!raining) s[0] = Math.max(0.0f, s[0] - 1.0f);
        int cap = WorldConfig.FLOODS.get() ? WorldConfig.FLOOD_SOURCES.get() : 0;
        int allowed = (int) (Math.max(0.0f, s[0] - 30.0f) / 70.0f * cap);
        for (int i = 0; i < 2 && dq.size() > allowed; i++) {
            BlockPos p = BlockPos.of(dq.pollFirst());
            if (level.hasChunkAt(p) && level.getBlockState(p).is(Blocks.WATER)) {
                level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
            }
        }
        if (raining && dq.size() < allowed) {
            for (int k = 0; k < 10; k++) {
                BlockPos src = overflow(level, s[2], s[3]);
                if (src != null) {
                    level.setBlock(src, Blocks.WATER.defaultBlockState(), 3);
                    dq.addLast(src.asLong());
                    break;
                }
            }
        }
    }

    /** Місце на березі над рівнем води, де вода може перелитися. */
    private static BlockPos overflow(ServerLevel level, float cx, float cz) {
        int bx = (int) Math.floor(cx + (RND.nextDouble() - 0.5) * 140.0);
        int bz = (int) Math.floor(cz + (RND.nextDouble() - 0.5) * 140.0);
        if (!level.hasChunkAt(new BlockPos(bx, 64, bz))) return null;
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, bx, bz) - 1;
        BlockPos w = new BlockPos(bx, top, bz);
        BlockState ws = level.getBlockState(w);
        if (!ws.is(Blocks.WATER) || !ws.getFluidState().isSource()) return null;
        if (level.getBiome(w).is(BiomeTags.IS_OCEAN) || level.getBiome(w).is(BiomeTags.IS_DEEP_OCEAN)) return null;   // море не розливається
        Direction d = Direction.from2DDataValue(RND.nextInt(4));
        BlockPos bank = w.relative(d);
        BlockState bs = level.getBlockState(bank);
        if (bs.isAir() || bs.getFluidState().isSource() || !bs.isSolid()) return null;
        BlockPos src = bank.above();
        if (!level.getBlockState(src).isAir()) return null;
        return src;
    }
}
