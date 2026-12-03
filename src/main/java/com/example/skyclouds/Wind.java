package com.example.skyclouds;

/**
 * Вітер. Невидимий сам по собі: він зсуває хмари й шторми, а дощ злегка нахиляє.
 *
 * Швидкість і напрям повільно змінюються з часом (від слабкого вітру до сильного).
 * Зсув хмар це інтеграл швидкості за всі тіки, тому при зміні сили вітру
 * хмари прискорюються й гальмують плавно, без стрибків.
 *
 * Усе вимірюється в блоках і блоках за тік. Один тік це 1/20 секунди.
 */
public final class Wind {
    private static long lastTick = Long.MIN_VALUE;
    private static double offX;
    private static double offZ;
    private static double velX;
    private static double velZ;
    private static double tgtX;
    private static double tgtZ;
    private static double override = -1.0;   // блоків за тік; менше 0 = автоматично

    private static double slow = 1.0;       // 0..1: усі хмари йдуть повільніше, коли є торнадо
    private static double boost;           // 0..1: місцеве підсилення під суперкоміркою

    private Wind() {}

    /** Бажане підсилення вітру в точці камери; змінюється плавно. */
    public static void setBoost(double target) {
        boost += (target - boost) * 0.05;
    }

    /** Швидкість вітру біля гравця з урахуванням підсилення (блоків за тік). */
    public static double localX() {
        double len = Math.sqrt(velX * velX + velZ * velZ);
        double dx = len > 1.0e-6 ? velX / len : 1.0;
        return velX * (1.0 + 2.0 * boost) + dx * 0.22 * boost + torX;
    }

    public static double localZ() {
        double len = Math.sqrt(velX * velX + velZ * velZ);
        double dz = len > 1.0e-6 ? velZ / len : 0.0;
        return velZ * (1.0 + 2.0 * boost) + dz * 0.22 * boost + torZ;
    }

    private static double torX;     // вітер торнадо біля гравця (блоків за тік), плавно
    private static double torZ;

    /** Вітер торнадо: напрямок залежить від положення гравця відносно воронки. */
    public static void setTornado(double x, double z) {
        torX += (x - torX) * 0.06;
        torZ += (z - torZ) * 0.06;
    }

    /** Торнадо робить суперкомірку щільнішою й важчою: хмари (і торнадо разом з ними) ідуть повільніше. */
    public static void setSlow(double target) {
        slow += (target - slow) * 0.01;
    }

    public static double boost() {
        return boost;
    }

    /** Просуває вітер до поточного тіка гри. Викликати раз на кадр. */
    public static void update(long gameTime) {
        double base = CloudConfig.WIND_SPEED.get();
        if (lastTick == Long.MIN_VALUE || gameTime < lastTick || gameTime - lastTick > 600L) {
            // перший кадр, інший світ або довга пауза: не інтегруємо стрибок часу
            computeTarget(gameTime, base);
            velX = tgtX;
            velZ = tgtZ;
            lastTick = gameTime;
            return;
        }
        while (lastTick < gameTime) {
            lastTick++;
            computeTarget(lastTick, base);
            velX += (tgtX - velX) * 0.02;
            velZ += (tgtZ - velZ) * 0.02;
            offX += velX * slow;
            offZ += velZ * slow;
        }
    }

    private static void computeTarget(long tick, double base) {
        float time = (float) tick;
        double speed;
        if (override >= 0.0) {
            speed = override;
        } else {
            float n = CloudRenderer.noise3(0.5f, 0.5f, time * 0.00006f, 41);
            speed = base * (0.3 + 2.7 * Storms.smooth01((n - 0.15f) / 0.7f));
        }
        float a = CloudRenderer.noise3(0.5f, 0.5f, time * 0.00003f, 43);
        double angle = (a - 0.5f) * 2.4;
        tgtX = Math.cos(angle) * speed;
        tgtZ = Math.sin(angle) * speed;
    }

    /** Зсув хмар по X з урахуванням частини тіка. */
    public static double x(float partial) {
        return offX + velX * slow * partial;
    }

    public static double z(float partial) {
        return offZ + velZ * slow * partial;
    }

    public static double velX() {
        return velX;
    }

    public static double velZ() {
        return velZ;
    }

    /** Поточна швидкість у блоках за тік. */
    public static double speed() {
        return Math.sqrt(velX * velX + velZ * velZ);
    }

    public static boolean isAuto() {
        return override < 0.0;
    }

    /** Задати швидкість вручну (блоків за тік). */
    public static void setOverride(double blocksPerTick) {
        override = Math.max(0.0, blocksPerTick);
    }

    public static void auto() {
        override = -1.0;
    }
}
