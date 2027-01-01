package com.example.skyclouds;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Сезонний стан на клієнті (береться з календаря за ігровим часом доби): частота гроз, потолок сили торнадо,
 * чи опади йдуть снігом. Сервер рахує те саме з GameCalendar окремо.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class Seasons {
    /** Ігровий час доби клієнта (оновлюється щотіку). */
    public static volatile long dayTime = 0L;
    /** До якого ігрового тіку триває прикликаний сніг (/vortex summon snow). */
    static volatile long snowUntil = -1L;
    /** Ігровий тік клієнта (для сніговідповідних перевірок у рендері). */
    public static volatile long gameTime = 0L;

    private Seasons() {}

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        ClientLevel lv = net.minecraft.client.Minecraft.getInstance().level;
        if (lv != null) {
            long nd = lv.getDayTime();
            // дату змінили (time add / календар): прикликаний сніг скасовується, опади знову за сезоном
            if (Math.abs(nd - dayTime) > 2000L) snowUntil = -1L;
            dayTime = nd;
            gameTime = lv.getGameTime();
        }
    }

    public static float winter() {
        return GameCalendar.winterness(dayTime);
    }

    public static float summer() {
        return GameCalendar.summerness(dayTime);
    }

    /** Множник частоти гроз: літо понад норму, взимку майже немає. Округлений, щоб шторми не перегенеровувались щотіку. */
    public static float stormFactor() {
        float f = 1.0f - 0.9f * winter() + 0.35f * summer();
        f = Mth.clamp(f, 0.05f, 1.4f);
        return Math.round(f * 20.0f) / 20.0f;
    }

    /** Найвища можлива сила торнадо за сезоном: взимку клімат не годиться для сильних (не вище EF1). */
    public static int efCap() {
        return winter() > 0.35f ? 1 : 5;
    }

    /** Опади зараз сніг: справжня зима або прикликаний сніг. */
    public static boolean snowing(long gameTime) {
        return winter() > 0.30f || (gameTime < snowUntil && summer() < 0.5f);
    }

    /**
     * Ранковий туман 0..1: найгустіший на світанку (кінець ночі й перші години дня), навесні й восени густіший,
     * влітку легкий, узимку помірний. Розсіюється до полудня.
     */
    public static float mist() {
        if (!CloudConfig.MORNING_MIST.get()) return 0.0f;
        long tod = Math.floorMod(dayTime, 24000L);
        float w;
        if (tod >= 22000L) w = (tod - 22000L) / 2000.0f;
        else if (tod <= 4000L) w = 1.0f - tod / 4000.0f;
        else return 0.0f;
        w = Mth.clamp(w, 0.0f, 1.0f);
        int s = GameCalendar.season(dayTime);
        float seasonal = s == 1 || s == 3 ? 1.0f : (s == 0 ? 0.7f : 0.45f);
        return Math.round(w * seasonal * 50.0f) / 50.0f;
    }

    /** Холодний дощ: пора між осінню й зимою, коли опади ще дощ, але вже біля нуля. */
    public static boolean freezingRain() {
        float w = winter();
        return w > 0.10f && w <= 0.30f;
    }

    public static void forceSnow(long gameTime, long ticks) {
        snowUntil = gameTime + ticks;
    }
}
