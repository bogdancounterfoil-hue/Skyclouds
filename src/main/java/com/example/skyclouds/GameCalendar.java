package com.example.skyclouds;

/**
 * Календар світу: рік 365 днів (реальні довжини місяців, без високосних), день світу починається о 0 тіків доби.
 * Світ починається 1 березня (весна), тому нові світи стартують навесні. Усе рахується з ігрового часу, тож
 * однаково на сервері й клієнті.
 */
public final class GameCalendar {
    public static final int YEAR = 365;
    private static final int START_OFFSET = 59;   // 1 березня = 59-й день року (0-based)
    private static final int[] DAYS = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July",
            "August", "September", "October", "November", "December"};
    private static final String[] SEASONS = {"Winter", "Spring", "Summer", "Autumn"};

    private GameCalendar() {}

    /** Номер дня світу (0 = перший день) з ігрового часу доби. */
    public static long worldDay(long dayTime) {
        return Math.floorDiv(dayTime, 24000L);
    }

    /** День року 0..364 (0 = 1 січня). */
    public static int dayOfYear(long dayTime) {
        return (int) Math.floorMod(worldDay(dayTime) + START_OFFSET, (long) YEAR);
    }

    public static int month(long dayTime) {
        int d = dayOfYear(dayTime);
        for (int m = 0; m < 12; m++) {
            if (d < DAYS[m]) return m;
            d -= DAYS[m];
        }
        return 11;
    }

    public static int dayOfMonth(long dayTime) {
        int d = dayOfYear(dayTime);
        for (int m = 0; m < 12; m++) {
            if (d < DAYS[m]) return d + 1;
            d -= DAYS[m];
        }
        return 31;
    }

    /** Скільки повних років минуло від початку світу. */
    public static long yearsPassed(long dayTime) {
        return Math.floorDiv(worldDay(dayTime), (long) YEAR);
    }

    /** Сезон: 0 зима, 1 весна, 2 літо, 3 осінь. */
    public static int season(long dayTime) {
        int m = month(dayTime);
        if (m == 11 || m <= 1) return 0;
        if (m <= 4) return 1;
        if (m <= 7) return 2;
        return 3;
    }

    /**
     * "Зимовість" 0..1 з плавним переходом: 1 в розпал зими (кінець грудня - січень), 0 з травня по вересень.
     * Використовується для снігу й температури.
     */
    public static float winterness(long dayTime) {
        // косинус від дня року: пік 15 січня (день 14)
        double ph = (dayOfYear(dayTime) - 14) / (double) YEAR * Math.PI * 2.0;
        double v = 0.5 + 0.5 * Math.cos(ph);               // 1 у середині січня, 0 у середині липня
        double s = (v - 0.55) / 0.35;                       // зима лише коли справді холодно
        return (float) Math.max(0.0, Math.min(1.0, s * s * (3.0 - 2.0 * Math.min(1.0, Math.max(0.0, s)))));
    }

    /** Літність 0..1: розпал літа (грози частіші). */
    public static float summerness(long dayTime) {
        double ph = (dayOfYear(dayTime) - 14) / (double) YEAR * Math.PI * 2.0;
        double v = 0.5 - 0.5 * Math.cos(ph);
        double s = (v - 0.55) / 0.35;
        return (float) Math.max(0.0, Math.min(1.0, s));
    }

    public static String monthName(long dayTime) {
        return MONTHS[month(dayTime)];
    }

    public static String seasonName(long dayTime) {
        return SEASONS[season(dayTime)];
    }

    public static String describe(long dayTime) {
        long years = yearsPassed(dayTime);
        return monthName(dayTime) + " " + dayOfMonth(dayTime) + ", Year " + (years + 1) + " (" + seasonName(dayTime) + ")"
                + "  |  Years passed: " + years + "  |  World day " + (worldDay(dayTime) + 1);
    }
}
