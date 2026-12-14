package com.example.skyclouds;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Random;

/**
 * Прогноз небезпеки на 3 доби (сервер). Рівні: 0 nothing, 1 TSTM, 2 MRGL, 3 SLGT, 4 ENH, 5 MDT, 6 HIGH.
 *
 * Прогноз береться з того самого розкладу подій, за яким справді з'являється погода ({@link WeatherEvents#dayPlan}),
 * тож він збувається. Сьогоднішній рівень точний і не змінюється. Подія за добу вперед показується на 1 рівень слабшою,
 * за дві доби на 2 рівні слабшою, тому прогноз наростає поступово, а не стрибає. Фон (nothing, TSTM, MRGL) тече плавно
 * й залежить від клімату місця блока.
 */
final class Forecast {
    private Forecast() {}

    static final String[] NAMES = {"nothing", "TSTM", "MRGL", "SLGT", "ENH", "MDT", "HIGH"};
    private static final ChatFormatting[] COLORS = {ChatFormatting.GRAY, ChatFormatting.GREEN, ChatFormatting.DARK_GREEN,
            ChatFormatting.YELLOW, ChatFormatting.GOLD, ChatFormatting.RED, ChatFormatting.LIGHT_PURPLE};

    /** Тяжкість події в цю добу: 0, якщо нічого планового немає. */
    static int eventSeverity(long seed, int players, long day, BlockPos pos, java.util.function.DoubleBinaryOperator climOf) {
        WeatherEvents.Plan p = WeatherEvents.dayPlan(seed, day, players, false,
                i -> new double[] {pos.getX(), pos.getZ()}, climOf);
        if (p == null) return 0;
        return switch (p.kind()) {
            case 3 -> 6;                                              // великий клин
            case 0 -> p.ef() >= 4 ? 6 : (p.ef() >= 2 ? 5 : 4);        // торнадо: сильне HIGH, помірне MDT, слабке ENH
            case 1 -> 3;                                              // суперкомірка без торнадо
            default -> p.stage() >= 3 ? 4 : 3;                        // шквал 3 категорії ENH, 2 категорії SLGT
        };
    }

    /** Фон без подій: 0..2, плавний (середнє з сусідніх діб), частіше в теплому вологому кліматі. */
    static int background(long seed, long day, float clim) {
        int sum = hBg(seed, day - 1, clim) + 2 * hBg(seed, day, clim) + hBg(seed, day + 1, clim);
        return Math.round(sum / 4.0f);
    }

    private static int hBg(long seed, long day, float clim) {
        double u = new Random(seed * 17L + day * 0x632BE59BD9B4E019L).nextDouble();
        double c = Math.min(1.4, clim);
        double thr2 = 1.0 - 0.12 * c;
        double thr1 = thr2 - (0.12 + 0.18 * c);
        return u >= thr2 ? 2 : (u >= thr1 ? 1 : 0);
    }

    /** Рівень прогнозу на добу {@code day}, зроблений за {@code lead} діб до неї. */
    static int level(long seed, int players, long day, BlockPos pos, int lead, float clim,
            java.util.function.DoubleBinaryOperator climOf) {
        return Math.max(background(seed, day, clim), eventSeverity(seed, players, day, pos, climOf) - lead);
    }

    static void report(ServerLevel level, ServerPlayer sp, BlockPos pos) {
        long today = Math.floorDiv(level.getDayTime(), 24000L);
        float clim = Climate.tornadoFactor(level, pos.getX(), pos.getZ());
        sp.sendSystemMessage(Component.literal("Weather for 3 days:"));
        for (int i = 0; i < 3; i++) {
            int lv = level(level.getSeed(), level.players().size(), today + i, pos, i, clim,
                    (x, z) -> Climate.tornadoFactor(level, x, z));
            MutableComponent line = Component.literal((i + 1) + " day ")
                    .append(Component.literal(NAMES[lv]).withStyle(COLORS[lv]));
            sp.sendSystemMessage(line);
        }
    }
}
