package com.example.skyclouds;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;

/**
 * Скільки миль/год вітру витримує кожен блок. Вище цього порогу торнадо зриває блок.
 *
 * Орієнтири з реального світу (шкала EF): листя й дрібні рослини зриває вже слабкий вітер, скло б'ється
 * від 65-70 миль/год, дерев'яний каркас будинку здає на 110-135 (EF2), дерева ламаються на 130-150,
 * цегляні й кам'яні мури тримаються до 200+ (EF4-EF5), бетон і міцніше зривається лише на межі EF5.
 *
 * Для всього, чого в реальності немає (незерак, світлокамінь, кораловий блок, мед), працює правило гравця:
 * порівняти з каменем. Камінь (міцність 1.5) тримає ~175 миль/год, бруківка ~180, тож EF5 їх зриває. Усе, що кайло ламає легше, слабше й
 * зривається на меншій швидкості; усе, що ламається довше, міцніше. Так що незерак (міцність 0.4) падає
 * приблизно при 80 миль/год, а обсидіан, незламні блоки та рідини не зриваються взагалі.
 *
 * Класи EF, миль/год: EF0 65-85, EF1 86-110, EF2 111-135, EF3 136-165, EF4 166-200, EF5 понад 200.
 */
public final class BlockWind {
    public static final float NEVER = 9999.0f;

    // міцність блоку (як довго ламати) -> поріг, миль/год; камінь (1.5) = 200
    private static final float[] HARD = {0.0f, 0.1f, 0.3f, 0.5f, 0.8f, 1.0f, 1.5f, 2.0f, 3.0f, 5.0f, 10.0f, 50.0f};
    private static final float[] MPH = {50.0f, 56.0f, 70.0f, 95.0f, 125.0f, 140.0f, 175.0f, 180.0f, 195.0f, 215.0f, 250.0f, 300.0f};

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
        return threshold < 56.0f;
    }

    private static float compute(BlockState st) {
        if (st.isAir()) return NEVER;
        if (st.getBlock() instanceof LiquidBlock) return NEVER;
        float h = st.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        if (h < 0.0f) return NEVER;                       // бедрок, бар'єри, портали

        // рослини й дрібниці
        if (st.is(BlockTags.LEAVES)) return 60.0f;
        if (st.is(Blocks.COBWEB)) return 40.0f;
        if (st.is(BlockTags.SNOW)) return 50.0f;
        if (st.is(BlockTags.REPLACEABLE)) return 45.0f;   // трава, папороті, кущі, лози
        if (st.is(BlockTags.FLOWERS) || st.is(BlockTags.SAPLINGS) || st.is(BlockTags.CROPS)) return 48.0f;
        if (st.is(BlockTags.WOOL_CARPETS)) return 75.0f;
        if (st.is(BlockTags.BANNERS) || st.is(BlockTags.ALL_SIGNS) || st.is(BlockTags.BUTTONS)
                || st.is(BlockTags.CLIMBABLE)) return 65.0f;
        if (st.is(BlockTags.WOOL)) return 90.0f;
        if (st.is(BlockTags.BEDS)) return 85.0f;

        // скло: панелі слабші за суцільні блоки
        if (st.getBlock() instanceof IronBarsBlock && !st.is(Blocks.IRON_BARS)) return 65.0f;
        if (st.is(BlockTags.IMPERMEABLE)) return 70.0f;

        // дерев'яні конструкції
        if (st.is(BlockTags.WOODEN_DOORS) || st.is(BlockTags.WOODEN_TRAPDOORS) || st.is(BlockTags.FENCE_GATES)) return 105.0f;
        if (st.is(BlockTags.WOODEN_FENCES)) return 100.0f;
        if (st.is(BlockTags.WOODEN_STAIRS) || st.is(BlockTags.WOODEN_SLABS)) return 118.0f;
        if (st.is(BlockTags.PLANKS)) return 120.0f;
        if (st.is(BlockTags.LOGS)) return 150.0f;

        // ґрунт тримається добре: зривається лише найсильнішими торнадо
        if (st.is(BlockTags.DIRT)) return 185.0f;
        if (st.is(BlockTags.SAND)) return 170.0f;
        if (st.is(Blocks.GRAVEL)) return 175.0f;
        if (st.is(BlockTags.MINEABLE_WITH_SHOVEL)) return 160.0f;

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
    public static String efClass(float mph) {
        if (mph < 65.0f) return "нижче EF0";
        if (mph <= 85.0f) return "EF0";
        if (mph <= 110.0f) return "EF1";
        if (mph <= 135.0f) return "EF2";
        if (mph <= 165.0f) return "EF3";
        if (mph <= 200.0f) return "EF4";
        return "EF5";
    }
}
