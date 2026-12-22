package com.example.skyclouds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Температура гравця. Тіло повільно тягнеться до температури середовища (сезон, біом, час доби, сонце за хмарами,
 * дах, вогонь поруч, шкіряна броня, кондиціонер). Шкала -3..+3: 0 комфорт; +1 жовтий, +2 помаранчевий, +3 червоний;
 * -1 блакитний, -2 синій, -3 темно-синій. Шкоду від крайнього жару й холоду наносить сервер за звітом клієнта.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class Temperature {
    /** Температура тіла -3.4..+3.4 (для значка). */
    static volatile float body = 0.0f;
    private static float heat;      // тепло від вогню поруч 0..2.5
    private static float cool;      // дія порожнього кондиціонера (авто) 0..0.95
    private static float bias;      // зсув від відра води (мінус) чи лави (плюс)

    private Temperature() {}

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel lv = mc.level;
        LocalPlayer p = mc.player;
        if (lv == null || p == null || mc.isPaused()) return;
        if (p.isCreative() || p.isSpectator() || !CloudConfig.ENABLED.get() || !CloudConfig.BODY_TEMPERATURE.get()) {
            body *= 0.95f;
            return;
        }
        long gt = lv.getGameTime();
        if (gt % 20L == 0L) scan(lv, p);
        float target = environment(lv, p, gt);
        body += (target - body) * 0.003f;
        body = Mth.clamp(body, -3.4f, 3.4f);
        if (gt % 20L == 0L) {
            int state = body >= 2.5f ? 1 : (body <= -2.5f ? -1 : 0);
            if (state != 0) ClientNet.sendTemp((byte) state);
        }
    }

    private static float environment(ClientLevel lv, LocalPlayer p, long gt) {
        long dt = lv.getDayTime();
        float summer = GameCalendar.summerness(dt);
        float winter = GameCalendar.winterness(dt);
        float e = 1.1f * summer - 1.8f * winter;
        Biome biome = lv.getBiome(p.blockPosition()).value();
        float bt = biome.getBaseTemperature();
        if (bt >= 1.5f) e += 0.7f + 0.9f * summer;          // пустеля, савана, бедленд
        else if (bt <= 0.15f) e -= 1.0f;                       // сніжні біоми
        else e += (bt - 0.8f) * 0.5f;
        boolean day = Math.floorMod(dt, 24000L) < 13000L;
        e += day ? 0.2f : -0.6f;
        if (day && Storms.rainIntensity((float) (p.getX() - Wind.offsetX(gt)), (float) (p.getZ() - Wind.offsetZ(gt)), (float) gt) < 0.1f) {
            e += 0.9f * Drought.at(dt, p.getX(), p.getZ());   // посуха: спека гірша за звичайне літо, дощ її знімає
        }
        BlockPos head = BlockPos.containing(p.getX(), p.getEyeY(), p.getZ());
        boolean sky = lv.canSeeSky(head);
        // хмари заступають сонце: шторм над головою майже гасить промені
        float t = (float) gt;
        float shade = Storms.intensity((float) (p.getX() - Wind.offsetX(gt)), (float) (p.getZ() - Wind.offsetZ(gt)), t);
        shade = Mth.clamp(shade, 0.0f, 1.0f);
        if (sky && day) e += (0.3f + 0.5f * summer) * (1.0f - 0.85f * shade);
        if (sky && winter > 0.3f) e -= 0.5f * shade;           // сніг і вітер під час бурі
        if (!sky) e *= 0.45f;                                  // під дахом і під землею різкість згладжується
        if (p.isInWater() && e > 0.3f) e = 0.3f;
        // броня: шкіряна гріє взимку, інша трохи додає жару
        int leather = 0;
        int other = 0;
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (EquipmentSlot s : slots) {
            ItemStack st = p.getItemBySlot(s);
            if (st.isEmpty()) continue;
            if (st.is(Items.LEATHER_HELMET) || st.is(Items.LEATHER_CHESTPLATE) || st.is(Items.LEATHER_LEGGINGS)
                    || st.is(Items.LEATHER_BOOTS)) leather++;
            else other++;
        }
        if (e < 0.0f) e = Math.min(0.0f, e + 0.35f * leather);
        else e += 0.10f * other + 0.05f * leather;
        e += heat;
        if (cool > 0.0f) e *= (1.0f - cool);                   // порожній кондиціонер тягне до комфорту в обидва боки
        e += bias;                                             // відро води холодить, відро лави гріє
        return Mth.clamp(e, -3.6f, 3.6f);
    }

    /** Раз на секунду: вогонь і кондиціонер поруч. */
    private static void scan(ClientLevel lv, LocalPlayer p) {
        BlockPos c = p.blockPosition();
        boolean roofed = !lv.canSeeSky(BlockPos.containing(p.getX(), p.getEyeY(), p.getZ()));
        float h = 0.0f;
        float k = 0.0f;
        float bc = 0.0f;   // найсильніше охолодження від відра води
        float bh = 0.0f;   // найсильніший нагрів від відра лави
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                for (int dy = -5; dy <= 5; dy++) {
                    m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    BlockState st = lv.getBlockState(m);
                    if (st.isAir()) continue;
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (st.is(ModBlocks.CONDITIONER.get())) {
                        float kk;
                        if (roofed) kk = d <= 12.0 ? 0.95f * (float) Math.pow(1.0 - d / 12.0, 0.6) : 0.0f;
                        else kk = d <= 6.0 ? 0.55f * (float) (1.0 - d / 6.0) : 0.0f;   // надворі діє слабо й близько
                        int mode = st.getValue(ConditionerBlock.MODE);
                        if (mode == 0) continue;   // не заправлений: звичайний блок, нічого не робить
                        if (mode == 1) bc = Math.max(bc, 1.8f * kk);
                        else bh = Math.max(bh, 1.8f * kk);
                        continue;
                    }
                    if (d > 6.0) continue;
                    float v = 0.0f;
                    if ((st.is(Blocks.CAMPFIRE) || st.is(Blocks.SOUL_CAMPFIRE)) && st.getValue(BlockStateProperties.LIT)) v = 0.9f;
                    else if ((st.is(Blocks.FURNACE) || st.is(Blocks.BLAST_FURNACE) || st.is(Blocks.SMOKER))
                            && st.getValue(BlockStateProperties.LIT)) v = 0.7f;
                    else if (st.is(Blocks.FIRE) || st.is(Blocks.SOUL_FIRE)) v = 0.8f;
                    else if (st.getFluidState().is(FluidTags.LAVA)) v = 1.0f;
                    else if (st.is(Blocks.MAGMA_BLOCK)) v = 0.3f;
                    else if (st.is(Blocks.TORCH) || st.is(Blocks.WALL_TORCH) || st.is(Blocks.LANTERN)) v = 0.08f;
                    if (v > 0.0f) h += v * (float) (1.0 - d / 6.0);
                }
            }
        }
        heat = Math.min(2.5f, h);
        cool = k;
        bias = bh - bc;
    }

    /** Колір значка за температурою: плавний перехід між білим комфортом, жовтим-помаранчевим-червоним і блакитним-синім. */
    static int color(float b) {
        float[] pos = {-3.0f, -2.0f, -1.0f, -0.6f, 0.6f, 1.0f, 2.0f, 3.0f};
        int[][] col = {{10, 10, 130}, {40, 80, 230}, {120, 195, 255}, {255, 255, 255}, {255, 255, 255},
                {255, 230, 60}, {255, 140, 30}, {220, 30, 30}};
        float v = Mth.clamp(b, -3.0f, 3.0f);
        for (int i = 0; i < pos.length - 1; i++) {
            if (v <= pos[i + 1]) {
                float t = (v - pos[i]) / (pos[i + 1] - pos[i]);
                int r = (int) Mth.lerp(t, col[i][0], col[i + 1][0]);
                int g = (int) Mth.lerp(t, col[i][1], col[i + 1][1]);
                int bl = (int) Mth.lerp(t, col[i][2], col[i + 1][2]);
                return 0xFF000000 | (r << 16) | (g << 8) | bl;
            }
        }
        return 0xFFDC1E1E;
    }
}
