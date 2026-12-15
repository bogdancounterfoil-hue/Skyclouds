package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;

/**
 * Скільки миль/год вітру витримує кожен блок. Вище цього порогу торнадо зриває блок.
 *
 * Реальні орієнтири (шкала EF, EF0 65-85, EF1 86-110, EF2 111-135, EF3 136-165, EF4 166-200, EF5 понад 200):
 * листя, трава, квіти зриваються першими, скло й дошки (дерев'яний каркас) легко ламаються вже від
 * слабких торнадо, звичайний камінь і кругляк ненабагато міцніші за дошки, цеглу й бетон зносить EF1-EF2,
 * ґрунт зривається лише сильними, обсидіан і щось міцніше лише найсильнішими EF5.
 *
 * Для всього, чого в реальності немає (незерак, світлокамінь, кораловий блок, мед), працює порівняння
 * з каменем за міцністю (скільки ламати кайлом): камінь (1.5) ~64 миль/год, кругляк (2.0) ~66, залізний блок
 * (5.0) ~90, обсидіан (50) ~160. Усе, що ламається легше, зривається на меншій швидкості.
 * Дерев'яні речі (скриньки, верстаки, книжкові полиці) беруться за звуком блоку, як дошки.
 * Незламні блоки (бедрок, бар'єр, портали) й рідини не зриваються взагалі.
 */
public final class BlockWind {
    public static final float NEVER = 9999.0f;

    // міцність блоку (як довго ламати) -> поріг, миль/год
    private static final float[] HARD = {0.0f, 0.1f, 0.3f, 0.5f, 0.8f, 1.0f, 1.5f, 2.0f, 3.0f, 5.0f, 10.0f, 50.0f};
    private static final float[] MPH = {25.0f, 30.0f, 38.0f, 45.0f, 52.0f, 58.0f, 64.0f, 66.0f, 75.0f, 90.0f, 115.0f, 160.0f};

    private static final HashMap<Block, Float> CACHE = new HashMap<>();

    private BlockWind() {}

    /** Поріг у милях/год: при вітрі не слабшому за це блок зривається. */
    public static float threshold(BlockState st) {
        Block b = st.getBlock();
        Float cached = CACHE.get(b);
        if (cached != null) return cached;
        float t = compute(st);
        CACHE.put(b, t);
        return t;
    }

    /** Дрібне, що зривається без летючого кубика (трава, квіти, смолоскипи, килими). */
    public static boolean isSoft(float threshold) {
        return threshold < 32.0f;
    }

    private static float compute(BlockState st) {
        if (st.isAir()) return NEVER;
        if (st.getBlock() instanceof LiquidBlock) return NEVER;
        float h = st.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        if (h < 0.0f) return NEVER;                       // бедрок, бар'єри, портали

        // рослини й дрібниці (до 32 миль/год: зриваються без летючого кубика)
        if (st.is(BlockTags.LEAVES)) return 33.0f;
        if (st.is(Blocks.COBWEB)) return 20.0f;
        if (st.is(BlockTags.SNOW)) return 30.0f;
        if (st.is(BlockTags.REPLACEABLE)) return 22.0f;   // трава, папороті, кущі, лози
        if (st.is(BlockTags.FLOWERS) || st.is(BlockTags.SAPLINGS) || st.is(BlockTags.CROPS)) return 26.0f;
        if (st.is(BlockTags.WOOL_CARPETS)) return 28.0f;
        if (st.is(BlockTags.BANNERS) || st.is(BlockTags.ALL_SIGNS) || st.is(BlockTags.BUTTONS)
                || st.is(BlockTags.CLIMBABLE)) return 35.0f;
        if (st.is(BlockTags.WOOL)) return 36.0f;      // легша за дошки
        if (st.is(BlockTags.BEDS)) return 38.0f;

        // скло: панелі слабші за суцільні блоки
        if (st.getBlock() instanceof IronBarsBlock && !st.is(Blocks.IRON_BARS)) return 34.0f;
        if (st.is(BlockTags.IMPERMEABLE)) return 36.0f;

        // дерев'яні конструкції
        if (st.is(BlockTags.WOODEN_DOORS) || st.is(BlockTags.WOODEN_TRAPDOORS) || st.is(BlockTags.FENCE_GATES)) return 38.0f;
        if (st.is(BlockTags.WOODEN_FENCES)) return 38.0f;
        if (st.is(BlockTags.WOODEN_STAIRS) || st.is(BlockTags.WOODEN_SLABS)) return 42.0f;
        if (st.is(BlockTags.PLANKS)) return 40.0f;
        if (st.is(BlockTags.LOGS)) return 75.0f;
        SoundType snd = st.getSoundType();
        if (snd == SoundType.WOOD || snd == SoundType.CHERRY_WOOD || snd == SoundType.BAMBOO_WOOD
                || snd == SoundType.NETHER_WOOD) return 45.0f;   // скриньки, верстаки, полиці, барабани

        // ґрунт тримається краще за пісок
        // сипуче легке: пісок і бетонний порошок легші за гравця, тож літають від найслабшого вітру
        if (st.is(BlockTags.SAND) || snd == SoundType.SAND) return 34.0f;
        if (st.is(Blocks.GRAVEL) || snd == SoundType.GRAVEL && !st.is(BlockTags.DIRT)) return 55.0f;
        if (st.is(BlockTags.DIRT)) return 110.0f;
        if (st.is(BlockTags.MINEABLE_WITH_SHOVEL)) return 75.0f;

        // решта: порівняння з каменем за міцністю
        return fromHardness(h);
    }

    static float fromHardness(float h) {
        if (h <= HARD[0]) return MPH[0];
        for (int i = 1; i < HARD.length; i++) {
            if (h <= HARD[i]) {
                float f = (h - HARD[i - 1]) / (HARD[i] - HARD[i - 1]);
                return MPH[i - 1] + (MPH[i] - MPH[i - 1]) * f;
            }
        }
        return MPH[MPH.length - 1];
    }

    /** Назва класу EF для швидкості вітру. */
    private static java.util.Set<Block> topsoil;
    private static java.util.Set<Block> rock;

    private static void initTerrain() {
        if (topsoil != null) return;
        topsoil = new java.util.HashSet<>(java.util.Arrays.asList(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT,
                Blocks.PODZOL, Blocks.MYCELIUM, Blocks.ROOTED_DIRT, Blocks.MUD, Blocks.SAND, Blocks.RED_SAND, Blocks.GRAVEL,
                Blocks.CLAY, Blocks.SNOW, Blocks.SNOW_BLOCK));
        rock = new java.util.HashSet<>(java.util.Arrays.asList(Blocks.STONE, Blocks.DEEPSLATE, Blocks.GRANITE,
                Blocks.DIORITE, Blocks.ANDESITE, Blocks.TUFF, Blocks.CALCITE, Blocks.DRIPSTONE_BLOCK, Blocks.SANDSTONE,
                Blocks.RED_SANDSTONE, Blocks.TERRACOTTA, Blocks.NETHERRACK, Blocks.END_STONE, Blocks.BEDROCK));
    }

    /** Верхній шар природного ґрунту (земля, пісок, гравій, сніг): вітер майже не зриває. */
    public static boolean isTopsoil(BlockState st) {
        initTerrain();
        return topsoil.contains(st.getBlock());
    }

    /** Природна порода: вітер її не зриває зовсім (торнадо не буріть землю вглиб). */
    public static boolean isRock(BlockState st) {
        initTerrain();
        return rock.contains(st.getBlock());
    }

    public static String efClass(float mph) {
        if (mph < 65.0f) return "нижче EF0";
        if (mph <= 85.0f) return "EF0";
        if (mph <= 110.0f) return "EF1";
        if (mph <= 135.0f) return "EF2";
        if (mph <= 165.0f) return "EF3";
        if (mph <= 200.0f) return "EF4";
        return mph <= 225.0f ? "EF5" : "EF5+";
    }
}
