package com.example.skyclouds;

import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/**
 * Шторми різного розміру й тривалості.
 *
 * Кожен шторм це "клітина": центр, радіус і три фази життя: формування, пік, розсіювання.
 * Малі клітини живуть близько хвилини-двох, великі кілька хвилин, і дощ з них іде довше.
 *
 * Природні шторми не зберігаються в пам'яті: вони розкладені по світу детермінованим
 * шумом (клітка 600 блоків, часове вікно 7.5 хв), тому однакові в одному й тому ж місці
 * й часі та не потребують збереження. Прикликані командою зберігаються окремим списком.
 *
 * Координати тут "у просторі хмар": світова координата мінус зсув вітру,
 * тому шторми дрейфують разом із хмарами.
 */
public final class Storms {
    public enum Size {
        SMALL("small", "~1.5 min", 110.0f, 600.0f, 600.0f, 600.0f, 0.0f),
        MEDIUM("medium", "~4.5 min", 220.0f, 1200.0f, 3000.0f, 1200.0f, 0.0f),
        LARGE("large", "~11 min", 450.0f, 2400.0f, 8000.0f, 2400.0f, 0.0f);

        public final String label;
        public final String duration;
        final float radius;
        final float form;
        final float hold;
        final float die;
        final float rate;

        Size(String label, String duration, float radius, float form, float hold, float die, float rate) {
            this.label = label;
            this.duration = duration;
            this.radius = radius;
            this.form = form;
            this.hold = hold;
            this.die = die;
            this.rate = rate;
        }
    }

    // торнадо повільно відстає від хмари: зсув відносно центру клітини {x, z, тік, швидкість x, швидкість z}
    private static final java.util.HashMap<Integer, float[]> DRIFT = new java.util.HashMap<>();

    static float driftX(int id, float time) {
        float[] d = DRIFT.get(id);
        return d == null ? 0.0f : d[0] + d[3] * (time - d[2]);
    }

    static float driftZ(int id, float time) {
        float[] d = DRIFT.get(id);
        return d == null ? 0.0f : d[1] + d[4] * (time - d[2]);
    }

    /** Раз на тік: торнадо їде повільніше за хмару (половина швидкості вітру), але не далі 0.45 радіуса від центру. */
    static void driftTick(Cell c, float time, double velX, double velZ) {
        float[] d = DRIFT.get(c.id);
        if (d == null) {
            d = new float[5];
            d[2] = time;
            DRIFT.put(c.id, d);
        }
        float dt = time - d[2];
        d[0] += d[3] * dt;
        d[1] += d[4] * dt;
        d[2] = time;
        d[3] = (float) (-0.5 * velX);
        d[4] = (float) (-0.5 * velZ);
        float lim = 0.45f * c.radius;
        float len = Mth.sqrt(d[0] * d[0] + d[1] * d[1]);
        if (len > lim) {
            d[0] *= lim / len;
            d[1] *= lim / len;
            d[3] = 0.0f;
            d[4] = 0.0f;
        }
    }

    // вітер і запилення біля торнадо (результат tornadoField)
    static float torWindX;
    static float torWindZ;
    static float torFog;
    static float torBrown;     // пилова бурість серпанку: росте разом із силою торнадо
    static float torInside;    // камера всередині воронки 0..1: білий туман на пів блока
    static float torSlow = 1.0f;

    /**
     * Місцевий вітер торнадо (блоків за тік) і запилення 0..1 у точці простору хмар.
     * Вітер крутиться проти годинникової стрілки й тягне всередину, тож напрямок залежить від того,
     * де гравець відносно торнадо.
     */
    /** Град 0..1 у точці: перед формуванням торнадо, під ядром суперкомірки. */
    static float hailAt(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < activeSize(); i++) {
            Cell c = active(i);
            if (c.cy) {
                best = Math.max(best, c.cyHail(xs, zs, time));
                continue;
            }
            if (!c.tor || c.rot(time) < 0.15f) continue;
            float a = c.torAge(time);
            // град іде від початку обертання й до кінця торнадо, разом із дощем
            float end = Cell.FUN_START + Cell.DESCENT
                    + (c.torForced ? Cell.GROW + Cell.HOLD : (c.torReach < 0.999f ? 250.0f : c.torLife));
            float w = smooth01((a - 500.0f) / 600.0f) * (1.0f - smooth01((a - end + 200.0f) / 700.0f));
            if (w <= 0.01f) continue;
            float cr = Math.max(40.0f, c.coreRadius(time));
            float dx = xs - c.coreX(time);
            float dz = zs - c.coreZ(time);
            float d = (float) Math.sqrt(dx * dx + dz * dz) / cr;
            float in = 1.0f - smooth01((d - 0.75f) / 0.55f);
            // навколо самого торнадо теж град (воно скраю ядра)
            float tx = xs - c.torX(time);
            float tz = zs - c.torZ(time);
            float treach = 150.0f + c.torBaseRadius(time) * 10.0f;
            float tin = 1.0f - smooth01((float) Math.sqrt(tx * tx + tz * tz) / treach);
            best = Math.max(best, w * Math.max(in, tin) * smooth01(c.amp(time) / 0.4f));
        }
        return best;
    }

    static void tornadoField(float xs, float zs, float time) {
        torWindX = 0.0f;
        torWindZ = 0.0f;
        torFog = 0.0f;
        torBrown = 0.0f;
        torInside = 0.0f;
        float bestW = 0.0f;
        float slowest = 1.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            if (!c.tor) continue;
            float p = c.prog(time);
            slowest = Math.min(slowest, 1.0f - 0.25f * smooth01(p / 0.5f));
            if (p < 0.3f) continue;
            float dx = xs - c.torX(time);
            float dz = zs - c.torZ(time);
            float d = Math.max(1.0f, Mth.sqrt(dx * dx + dz * dz));
            float rb = c.torBaseRadius(time);
            float gate = smooth01((p - 0.3f) / 0.6f);
            float reach = 260.0f + rb * 12.0f;
            float env = 1.0f - smooth01(d / reach);
            float w = gate * env * Math.min(0.8f, c.torMph(time) * 0.0075f);
            if (w > bestW) {
                bestW = w;
                float inv = 1.0f / d;
                float near = 1.0f - smooth01(d / (reach * 0.5f));
                float tang = 0.55f + 0.35f * near;
                float in = 0.75f - 0.35f * near;
                torWindX = w * (-dz * inv * tang - dx * inv * in);
                torWindZ = w * (dx * inv * tang - dz * inv * in);
            }
            float fr = 110.0f + rb * 10.0f + c.torMph(time) * 0.6f;
            float f = gate * (1.0f - smooth01(d / fr));
            if (f > torFog) torFog = f;
            float br = f * smooth01(c.growFrac(time) / 0.6f);
            if (br > torBrown) torBrown = br;
            // усередині воронки (разом із її пиловою спідницею) нічого не видно, суцільний білий туман
            float ir = rb * 1.2f + 3.0f;
            float in = (1.0f - smooth01((d - rb * 0.6f) / ir)) * smooth01((p - 0.55f) / 0.35f);
            if (in > torInside) torInside = in;
        }
        torSlow = slowest;
    }

    static final float[] EF_MPH = {75.0f, 98.0f, 123.0f, 150.0f, 185.0f, 225.0f, 300.0f};   // останній: понад шкалу EF5, до ~300
    private static final int CELL = 600;             // клітка природних штормів, блоків
    private static final int SLOT = 9000;            // часове вікно, тіків
    private static final int RANGE = 5;              // скільки кліток навколо камери перевіряти
    private static final float KILL_FADE = 5400.0f;  // розсіювання хмари після /vortex kill: поступово, як формування, але в зворотний бік
    private static final float KILL_GROW = 2400.0f;  // за скільки торнадо після kill втрачає силу (як набирало)
    private static final float KILL_ROPE = 1500.0f;  // потім воронка піднімається до хмари
    private static final float CALM_TICKS = 6000.0f; // скільки природних штормів немає після kill
    private static final float RECOVER_TICKS = 1200.0f;

    /** Один осередок негоди. Доступний рендерерам у цьому пакеті. */
    static final class Cell {
        final int id;
        float cx;               // у шквалу рухається власним ходом
        float cz;
        final float cx0;
        final float cz0;
        final float start;
        final float radius;
        final float form;
        final float hold;
        final float die;
        final float ph1;
        final float ph2;
        final boolean natural;
        final boolean sup;      // суперкомірка: об'ємна хмара з баштою й ковадлом
        final boolean shafts;   // стовп дощу під суперкоміркою (під шквалом стовпи свої)
        boolean cy;             // циклон: величезна воронка хмар із оком, спіральними смугами дощу й вітром
        // кермування (/vortex aim): швидкість у просторі хмар, момент початку й тривалість; плюс накопичений зсув
        float sbX;
        float sbZ;
        float stVX;
        float stVZ;
        float stT0;
        float stDur;
        boolean sq;             // шквальна лінія
        int stage;              // стадія шквалу: 1 хмарна лінія, 2 шквал, 3 сильний шквал зі зривом листя
        float nx;               // напрямок руху лінії (одиничний)
        float nz;
        final float rate;       // ймовірність блискавки за 12 тіків на піку
        float killAt = -1.0f;
        float flash;            // поточна яскравість блискавки 0..1 (рахує Lightning)

        Cell(int id, float cx, float cz, float start, float radius, float form, float hold, float die,
             float ph1, float ph2, boolean natural, boolean sup, float rate) {
            this.id = id;
            this.sup = sup;
            this.shafts = sup;
            this.rate = rate;
            this.cx = cx;
            this.cz = cz;
            this.cx0 = cx;
            this.cz0 = cz;
            this.start = start;
            this.radius = radius;
            this.form = form;
            this.hold = hold;
            this.die = die;
            this.ph1 = ph1;
            this.ph2 = ph2;
            this.natural = natural;
        }

        float total() {
            return form + hold + die;
        }

        boolean finished(float time) {
            if (time > start + total()) return true;
            return killAt >= 0.0f && time > killAt + KILL_FADE;
        }

        /** Загальна сила клітини 0..1: росте під час формування, тримається на піку, слабшає. */
        float amp(float time) {
            float age = time - start;
            if (age <= 0.0f || age >= total()) return 0.0f;

            return smooth01(age / form) * life(time);
        }

        private float life(float time) {
            float age = time - start;
            float life = 1.0f - smooth01((age - form - hold) / die);
            if (killAt >= 0.0f) {
                life *= 1.0f - smooth01((time - killAt) / KILL_FADE);
            }
            if (natural) {
                life *= naturalFactor(time);
            }
            return life;
        }

        /** Видимість хмари 0..1: з'являється одразу (маленькою) і лише гасне наприкінці життя, без прозорого "проявлення". */
        float vis(float time) {
            float age = time - start;
            if (age <= 0.0f || age >= total()) return 0.0f;
            return smooth01(age / 120.0f) * life(time);
        }

        // ---------------------------------------------------------------- торнадо
        boolean tor;                 // суперкомірка здатна породити торнадо
        boolean torForced;           // з команди: обов'язково опуститься й не зникне
        float torEF;                 // цільова сила, EF 0..5
        int torType;                 // вид: 0 канат, 1 конус, 2 труба, 3 клин, 4 слонячий хобот, 5 сегментований
        float torReach = 1.0f;       // наскільки низько опуститься (1 = до землі; менше = втягнеться назад)
        float torLife = 4000.0f;     // скільки тіків тримається на землі (природне)
        float torBegin;              // вік клітини, коли починається обертання

        static final float ROT_RAMP = 1500.0f;    // обертання набирає силу
        static final float FUN_START = 2100.0f;   // від початку обертання до появи воронки
        static final float DESCENT = 1400.0f;     // тривалість опускання
        static final float ROPE = 900.0f;         // як довго воронка втягується назад

        float torAge(float time) {
            return time - start - torBegin;
        }

        /** Сила обертання 0..1: стовпи дощу крутяться, під хмарою з'являється диск. */
        float rot(float time) {
            if (!tor) return 0.0f;
            float a = torAge(time);
            if (a <= 0.0f) return 0.0f;
            return smooth01(a / ROT_RAMP) * smooth01(amp(time) / 0.3f);
        }

        /** Накопичений кут обертання (радіани): інтеграл швидкості, тому без ривків. */
        float rotAngle(float time) {
            if (!tor) return 0.0f;
            float a = torAge(time);
            if (a <= 0.0f) return 0.0f;
            float x = a / ROT_RAMP;
            float integ = x < 1.0f ? ROT_RAMP * (x * x * x - 0.5f * x * x * x * x) : ROT_RAMP * 0.5f + (a - ROT_RAMP);
            return integ * 0.006f;
        }

        static final float GROW = 2400.0f;        // скільки тіків торнадо набирає силу після торкання землі
        static final float HOLD = 3600.0f;        // скільки тримається на повній силі (з команди)

        /** Скільки воронки опустилося 0..1; 1 = торкається землі. */
        float prog(float time) {
            if (!tor) return 0.0f;
            float a = torAge(time);
            if (a <= FUN_START) return 0.0f;
            float down = smooth01((a - FUN_START) / DESCENT) * torReach;
            float end = FUN_START + DESCENT + (torForced ? GROW + HOLD : (torReach < 0.999f ? 250.0f : torLife));
            float out = 1.0f - smooth01((a - end) / ROPE);
            float ks = killStart(time);
            if (ks >= 0.0f) out *= 1.0f - smooth01((time - ks - 0.8f * KILL_GROW) / KILL_ROPE);   // спочатку слабшає, потім піднімається
            return down * out * smooth01(amp(time) / 0.25f);
        }

        /** Частка набраної сили 0..1 після торкання землі: торнадо починає слабким і росте до цільового EF. */
        float growFrac(float time) {
            float a = torAge(time) - (FUN_START + DESCENT * 0.9f);
            float g = smooth01(a / GROW);
            float ks = killStart(time);
            if (ks >= 0.0f) g *= 1.0f - smooth01((time - ks) / KILL_GROW);
            return g;
        }

        /** Коли почалося розсіювання (після /vortex kill), або -1. */
        float killStart(float time) {
            if (killAt >= 0.0f) return killAt;
            if (natural && killTime >= 0.0f && time >= killTime) return killTime;
            return -1.0f;
        }

        /** Поточна сила торнадо як число EF (дробове): від 0 після спавну до цільової. */
        float efNow(float time) {
            if (!tor) return 0.0f;
            float p = prog(time);
            return torEF * growFrac(time) * (0.45f + 0.55f * smooth01(p / 0.9f));
        }

        /** Позиція торнадо в просторі хмар: під опущеною стіною суперкомірки. */
        float torX(float time) {
            return coreX(time) + (float) Math.cos(ph2) * torOffset(time) + driftX(id, time);
        }

        float torZ(float time) {
            return coreZ(time) + (float) Math.sin(ph2) * torOffset(time) + driftZ(id, time);
        }

        /** Радіус диска обертання, блоків. */
        float discRadius(float time) {
            return 55.0f + 100.0f * smooth01(rot(time));
        }

        /** Відстань торнадо від центру: скраю суперкомірки, але так, щоб диск не виступав за хмару. */
        float torOffset(float time) {
            // від центру зони дощу: скраю, але диск (до ~155) повністю всередині завіси дощу
            float cr = coreRadius(time);
            return Math.max(0.2f * cr, 0.96f * 1.2f * cr * 0.8f - 195.0f + 0.0f);
        }

        /** Радіус воронки біля землі, блоків. */
        static final float[] TYPE_SIZE = {1.0f, 1.6f, 2.1f, 3.3f, 1.1f, 1.5f};

        float torBaseRadius(float time) {
            float e = efNow(time);
            float p = prog(time);
            float ts = 1.0f + (TYPE_SIZE[Mth.clamp(torType, 0, 5)] - 1.0f) * smooth01(e / 2.5f);   // усі починають вузькими, з EF0
            return (1.0f + 1.1f * e) * ts * (0.35f + 0.65f * smooth01(p));
        }

        /** Висота низу стіни-хмари над рівнем хмар (від'ємне число: нижче). */
        float wallBase(float time) {
            return -drop() - 0.75f * 70.0f * (0.4f + 0.6f * grow(time)) - 8.0f;
        }

        /** Швидкість вітру в ядрі, миль/год (середина діапазону EF). */
        float torMph(float time) {
            float e = Mth.clamp(efNow(time), 0.0f, 6.0f);
            int i = Math.min(5, (int) e);
            float f = e - i;
            float m = EF_MPH[i] + (EF_MPH[i + 1] - EF_MPH[i]) * f;
            return m * (0.8f + 0.2f * smooth01(prog(time) / 0.9f)) * (0.65f + 0.35f * growFrac(time));
        }

        /** Слабкий вітер під обертанням ще до торкання землі: росте з обертанням, а коли воронка опускається, ще сильнішає. */
        float preMph(float time) {
            return 64.0f * smooth01((rot(time) - 0.35f) / 0.45f) + 22.0f * smooth01(prog(time));
        }

        /** Пікова швидкість вітру на землі, миль/год: слабкий вітер до торкання, потім росте до цільової сили EF. */
        float peakMph(float time) {
            return Math.max(preMph(time), torMph(time) * smooth01(prog(time) / 0.8f));
        }

        /** Вітер, миль/год, на відстані d від осі торнадо (на землі). */
        float mphAt(float d, float time) {
            float p = prog(time);
            float peak = peakMph(time);
            if (peak <= 0.0f) return 0.0f;
            float sp = smooth01(p);
            // до торкання зона вітру ширша й рівніша, бо вона під усім обертанням
            float rc = torBaseRadius(time) * 1.2f + 8.0f + (1.0f - sp) * (14.0f + 26.0f * rot(time));
            float inner = 1.0f - 0.30f * sp;   // біля осі вітер лишається сильним: дерева впритул теж ламаються
            if (d <= rc) return peak * (inner + (1.0f - inner) * d / rc);
            return peak * (float) Math.pow(rc / d, 1.5);
        }

        // ---------------------------------------------------------------- шквальна лінія
        static final float SQ_DEPTH = 800.0f;   // півтовщина смуги вздовж руху, блоків (проходить кілька хвилин, як хвиля)
        static final float SQ_SPEED = 0.09f;    // власна швидкість лінії відносно хмар, блоків за тік

        /** Шквальна лінія повільно йде вперед відносно хмар (а хмари дрейфують із вітром). */
        void advance(float time) {
            float k = Mth.clamp(time - stT0, 0.0f, stDur);
            float ox = sbX + stVX * k;
            float oz = sbZ + stVZ * k;
            if (!sq) {
                cx = cx0 + ox;
                cz = cz0 + oz;
                return;
            }
            float t = Math.max(0.0f, time - start);
            cx = cx0 + nx * SQ_SPEED * t + ox;
            cz = cz0 + nz * SQ_SPEED * t + oz;
        }

        /** Нова швидкість руху в просторі хмар з моменту time на dur тіків; попередній зсув запам'ятовується. */
        void steer(float time, float vx, float vz, float dur) {
            float k = Mth.clamp(time - stT0, 0.0f, stDur);
            sbX += stVX * k;
            sbZ += stVZ * k;
            stVX = vx;
            stVZ = vz;
            stT0 = time;
            stDur = Math.max(1.0f, dur);
        }

        // ---------------------------------------------------------------- циклон
        float cyPeak = 100.0f;      // пікова швидкість вітру біля стіни ока, миль/год

        float cyEye(float time) {
            // при розпаді циклон стискається, а око розширюється й розпадається: не обривається, а поступово розсіюється
            float l = life(time);
            return Math.max(18.0f, curRadius(time) * 0.075f * (1.0f + 0.8f * (1.0f - l)) / (0.55f + 0.45f * l));
        }

        float cyRot(float time) {
            return ph1 + time * 0.00045f;     // проти годинникової стрілки, як у північній півкулі
        }

        /** Спіральна смуга 0..1: де вона проходить, там густіше. */
        private float cyArm(float dx, float dz, float r, float re, float time) {
            float lr = (float) Math.log(Math.max(r, re) / re);
            return 0.5f + 0.5f * (float) Math.cos(2.0f * ((float) Math.atan2(dz, dx) - cyRot(time)) + 2.6f * lr);
        }

        private float cyWall(float r, float re) {
            float q = (r - 1.7f * re) / re;
            return (float) Math.exp(-q * q);
        }

        /** Густота хмар циклону: стіна ока, спіральні смуги, пусте око. Біла на початку, темніша з розвитком. */
        float cyAt(float xs, float zs, float time) {
            float v = vis(time);
            if (v <= 0.001f) return 0.0f;
            float R = curRadius(time);
            float dx = xs - cx;
            float dz = zs - cz;
            float r = Mth.sqrt(dx * dx + dz * dz);
            if (r >= R * 1.3f) return 0.0f;
            float re = cyEye(time);
            float arm = cyArm(dx, dz, r, re, time);
            float outer = 1.0f - smooth01((r - 0.25f * R) / (1.05f * R));
            float eye = smooth01((r - 0.6f * re) / (0.5f * re));
            float body = Math.max(cyWall(r, re), (0.30f + 0.55f * arm) * outer);
            return Mth.clamp(eye * body * (0.55f + 0.45f * grow(time)) * v, 0.0f, 1.0f);
        }

        /** 0..1: наскільки тут чисте небо (око). Віднімається від густоти звичайних хмар. */
        float cyClear(float xs, float zs, float time) {
            float v = vis(time);
            if (v <= 0.001f) return 0.0f;
            float dx = xs - cx;
            float dz = zs - cz;
            float re = cyEye(time);
            float r = Mth.sqrt(dx * dx + dz * dz);
            if (r >= re * 1.2f) return 0.0f;
            return (1.0f - smooth01((r - 0.45f * re) / (0.6f * re))) * v;
        }

        /** Дощ циклону: щільна стіна ока й спіральні смуги; починається, коли хмари вже потемніли. */
        float cyRain(float xs, float zs, float time) {
            float gate = smooth01((grow(time) - 0.35f) / 0.3f) * life(time);
            if (gate <= 0.001f) return 0.0f;
            float R = curRadius(time);
            float dx = xs - cx;
            float dz = zs - cz;
            float r = Mth.sqrt(dx * dx + dz * dz);
            if (r >= R * 0.9f) return 0.0f;
            float re = cyEye(time);
            float arm = cyArm(dx, dz, r, re, time);
            float outer = 1.0f - smooth01((r - 0.2f * R) / (0.7f * R));
            float eye = smooth01((r - 0.6f * re) / (0.4f * re));
            float rain = eye * Math.max(0.95f * cyWall(r, re), 0.75f * arm * arm * outer) * gate;
            // дощ іде лише з хмари: де хмари циклону немає, неба над головою теж немає, тож і дощу
            rain *= smooth01((cyAt(xs, zs, time) - 0.22f) / 0.30f);
            return Mth.clamp(rain, 0.0f, 1.0f);
        }

        /** Вітер циклону, миль/год, на відстані d від центру: тиша в оці, максимум біля стіни, далі слабне. */
        float cyMph(float d, float time) {
            float g = smooth01((grow(time) - 0.25f) / 0.35f) * life(time);
            if (g <= 0.0f) return 0.0f;
            float re = cyEye(time);
            float peak = cyPeak * g;
            float rmax = 1.6f * re;
            float v;
            if (d < 0.5f * re) {
                v = 0.10f;
            } else if (d < rmax) {
                v = 0.10f + 0.90f * smooth01((d - 0.5f * re) / (rmax - 0.5f * re));
            } else {
                v = (float) Math.pow(rmax / d, 0.30f);   // дме далеко за межі стіни: на смугах дощу 65 і більше миль/год при піку 100
            }
            float R = curRadius(time);
            v *= 1.0f - smooth01((d - 1.0f * R) / (0.3f * R));
            return peak * v;
        }

        float cyHail(float xs, float zs, float time) {
            float g = smooth01((grow(time) - 0.75f) / 0.2f);
            return g <= 0.0f ? 0.0f : Mth.clamp(cyRain(xs, zs, time) * 1.1f, 0.0f, 1.0f) * g * 0.8f;
        }
        float sqU;                              // результат lineCoords: уздовж лінії
        float sqV;                              // вздовж руху, 0 у центрі смуги, + це фронт

        float lineHalf(float time) {
            return radius * (0.08f + 0.92f * grow(time));
        }

        float lineDepth(float time) {
            return SQ_DEPTH * (0.3f + 0.7f * grow(time));
        }

        /** Фронт злегка випнутий уперед посередині, як дуга. */
        float bow(float u, float lh) {
            float t = u / lh;
            return t * t >= 1.0f ? 0.0f : 70.0f * (1.0f - t * t);
        }

        void lineCoords(float xs, float zs, float time) {
            float dx = xs - cx;
            float dz = zs - cz;
            float lh = lineHalf(time);
            sqU = -dx * nz + dz * nx;
            sqV = dx * nx + dz * nz - bow(sqU, lh);
        }

        /** Затухання вздовж лінії: повна сила всередині, спадає до країв. */
        float endMask(float time) {
            float lh = lineHalf(time);
            return 1.0f - smooth01((Math.abs(sqU) - lh * 0.75f) / (lh * 0.35f));
        }

        /** Сила шторму найсильніша на фронті й спадає позаду. */
        float frontProfile(float v, float w) {
            if (v > w) return 1.0f - smooth01((v - w) / (0.6f * w));
            return (float) Math.exp((v - w) / (1.4f * w));
        }

        float stageWeight() {
            return stage <= 1 ? 0.35f : (stage == 2 ? 0.7f : 1.0f);
        }

        float sqAt(float xs, float zs, float time) {
            float amp = amp(time);
            if (amp <= 0.001f) return 0.0f;
            float lh = lineHalf(time);
            float w = lineDepth(time);
            float dx = xs - cx;
            float dz = zs - cz;
            float lim = lh * 1.2f + w * 2.5f;
            if (dx * dx + dz * dz >= lim * lim) return 0.0f;
            lineCoords(xs, zs, time);
            float mu = endMask(time);
            if (mu <= 0.0f) return 0.0f;
            float mv = smooth01((sqV + 1.8f * w) / (0.8f * w)) * (1.0f - smooth01((sqV - w) / (0.35f * w)));
            return mu * mv * amp * (stage <= 1 ? 0.75f : 1.0f);
        }

        /** Дощ у смузі позаду фронту, з розривами вздовж лінії. Лише у стадіях 2 і 3. */
        float sqRainAt(float xs, float zs, float time) {
            if (stage < 2) return 0.0f;
            float amp = amp(time);
            if (amp <= 0.001f) return 0.0f;
            float lh = lineHalf(time);
            float w = lineDepth(time);
            float dx = xs - cx;
            float dz = zs - cz;
            float lim = lh * 1.2f + w * 2.5f;
            if (dx * dx + dz * dz >= lim * lim) return 0.0f;
            lineCoords(xs, zs, time);
            float mu = endMask(time);
            if (mu <= 0.0f) return 0.0f;
            float mv = smooth01((sqV + 0.9f * w) / (0.4f * w)) * (1.0f - smooth01((sqV - 0.1f * w) / (0.3f * w)));
            if (mv <= 0.0f) return 0.0f;
            float n = CloudRenderer.noise3(sqU * 0.006f + id * 0.31f, 3.7f, time * 0.0004f, 151);
            float patch = 0.8f + 0.2f * smooth01(n / 0.6f);   // суцільна стіна, без розривів
            return mu * mv * patch * amp;
        }

        float sqWindAt(float xs, float zs, float time) {
            float amp = amp(time);
            if (amp <= 0.001f) return 0.0f;
            float lh = lineHalf(time);
            float w = lineDepth(time);
            float dx = xs - cx;
            float dz = zs - cz;
            float lim = lh * 1.2f + w * 4.0f;
            if (dx * dx + dz * dz >= lim * lim) return 0.0f;
            lineCoords(xs, zs, time);
            float mu = endMask(time);
            if (mu <= 0.0f) return 0.0f;
            if (stage < 2) return 0.0f;
            float stageW = stage == 2 ? 0.55f : 1.0f;
            // вітер розганяється лише коли завіса дощу вже накрила: до того лише тиша перед бурею
            float gate = smooth01(sqRainAt(xs, zs, time) / 0.5f);
            return Math.max(mu * frontProfile(sqV, w) * amp * stageW * gate, 0.0f);
        }

        /** Руйнування листя: лише стадія 3, сильніше на фронті й слабше позаду. */
        float sqDamageAt(float xs, float zs, float time) {
            if (stage < 3) return 0.0f;
            float amp = amp(time);
            if (amp <= 0.2f) return 0.0f;
            float lh = lineHalf(time);
            float w = lineDepth(time);
            float dx = xs - cx;
            float dz = zs - cz;
            float lim = lh * 1.2f + w * 4.0f;
            if (dx * dx + dz * dz >= lim * lim) return 0.0f;
            lineCoords(xs, zs, time);
            float mu = endMask(time);
            if (mu <= 0.0f) return 0.0f;
            float f = frontProfile(sqV, w);
            float gate = smooth01(sqRainAt(xs, zs, time) / 0.5f);   // листя й вікна страждають, коли вже ллє
            return mu * f * f * smooth01((amp - 0.2f) / 0.4f) * gate;
        }

        float grow(float time) {
            return smooth01((time - start) / form);
        }

        /** Поточний радіус: у процесі формування шторм росте в ширину. */
        float curRadius(float time) {
            // суперкомірка й шквал починають малою хмарою й ростуть; решта як було
            return radius * (cy ? (0.06f + 0.94f * grow(time)) * (0.55f + 0.45f * life(time)) : (sup || sq) ? 0.08f + 0.92f * grow(time) : 0.35f + 0.65f * grow(time));
        }

        /** Центр зони дощу. У суперкомірки він зміщений убік від центру. */
        float coreX(float time) {
            return sup ? cx + (float) Math.cos(ph1) * 0.22f * curRadius(time) : cx;
        }

        float coreZ(float time) {
            return sup ? cz + (float) Math.sin(ph1) * 0.22f * curRadius(time) : cz;
        }

        float coreRadius(float time) {
            return curRadius(time) * (sup ? 0.55f : 0.35f);
        }

        /** На скільки блоків низ цієї хмари нижче за звичайні хмари. */
        float drop() {
            return sup ? 90.0f : (sq ? 34.0f : (cy ? 18.0f : 0.0f));
        }

        /** Сила дощу цієї клітини: у суперкомірки тільки в зоні опадів, у решти як інтенсивність. */
        float rainAt(float xs, float zs, float time) {
            if (sq) return sqRainAt(xs, zs, time);
            if (cy) return cyRain(xs, zs, time);
            if (!sup) return at(xs, zs, time);
            float amp = amp(time);
            if (amp <= 0.001f) return 0.0f;
            float dx = xs - coreX(time);
            float dz = zs - coreZ(time);
            float rr = coreRadius(time);
            float d2 = dx * dx + dz * dz;
            float base = 0.0f;
            float wob0 = 1.0f + 0.15f * (float) Math.sin(3.0f * (float) Math.atan2(dz, dx) + ph2);
            if (tor && HookShape.setup(this, time)) {
                // гак: коло витягується в краплю з хвостом до торнадо
                float de = HookShape.dist(xs, zs);
                if (de < 1.5f * wob0) base = (1.0f - smooth01(de / wob0)) * amp;
            } else if (d2 < rr * rr * 2.25f) {
                base = (1.0f - smooth01(Mth.sqrt(d2) / (rr * wob0))) * amp;
            }
            if (tor && rot(time) > 0.2f) {
                // навколо торнадо та його пилової завіси теж іде дощ, інакше там суха діра
                float tx = xs - torX(time);
                float tz = zs - torZ(time);
                float reach = 150.0f + torBaseRadius(time) * 10.0f;
                float near = (1.0f - smooth01(Mth.sqrt(tx * tx + tz * tz) / reach)) * amp
                        * smooth01((rot(time) - 0.2f) / 0.5f);
                base = Math.max(base, near);
            }
            return base;
        }

        /** Інтенсивність цієї клітини 0..1 у точці простору хмар. */
        float at(float xs, float zs, float time) {
            if (sq) return sqAt(xs, zs, time);
            if (cy) return cyAt(xs, zs, time);
            float amp = amp(time);
            if (amp <= 0.001f) return 0.0f;

            float r = curRadius(time);
            float dx = xs - cx;
            float dz = zs - cz;
            float d2 = dx * dx + dz * dz;
            float lim = r * 1.5f;
            if (d2 >= lim * lim) return 0.0f;

            // нерівний, повільно "дихаючий" край
            float ang = (float) Math.atan2(dz, dx);
            float wob = 1.0f
                    + 0.22f * (float) Math.sin(3.0f * ang + ph1 + time * 0.0004f)
                    + 0.12f * (float) Math.sin(5.0f * ang + ph2 - time * 0.0003f);
            float dist = Mth.sqrt(d2);
            return (1.0f - smooth01(dist / (r * wob))) * amp;
        }
    }

    private static final List<Cell> SUMMONED = new ArrayList<>();
    private static final List<Cell> ACTIVE = new ArrayList<>();

    private static int nextId = 1;
    private static float killTime = -1.0f;
    private static boolean natural = true;
    private static boolean dirty = true;
    private static int lastKey = Integer.MIN_VALUE;
    private static int lastGx;
    private static int lastGz;
    private static float lastFreq = -1.0f;
    private static float lastSev = -1.0f;

    private Storms() {}

    public static void setNatural(boolean value) {
        if (value != natural) {
            natural = value;
            dirty = true;
        }
    }

    /** Призвати шторм у світових координатах. Він формується з наявних хмар. */
    public static void summon(Size size, double worldX, double worldZ, double windX, double windZ, long gameTime) {
        summon(size, worldX, worldZ, windX, windZ, gameTime, -1, 0.0f, 0.0f);
    }

    /** Те саме, але з ідентифікатором і фазами від сервера (id < 0: свої випадкові). */
    public static void summon(Size size, double worldX, double worldZ, double windX, double windZ, long gameTime,
                              int id, float fph1, float fph2) {
        if (SUMMONED.size() >= 8) {
            SUMMONED.remove(0);
        }
        float ph1 = id >= 0 ? fph1 : (float) (Math.random() * 6.2832);
        float ph2 = id >= 0 ? fph2 : (float) (Math.random() * 6.2832);
        lastSeen = -1.0f;
        SUMMONED.add(new Cell(id >= 0 ? id : nextId++, (float) (worldX - windX), (float) (worldZ - windZ), (float) gameTime,
                size.radius, size.form, size.hold, size.die, ph1, ph2, false, false, size.rate));
        dirty = true;
    }

    /** Призвати суперкомірку: велика об'ємна грозова хмара, що живе близько 15 хвилин. */
    public static void summonSupercell(double worldX, double worldZ, double windX, double windZ, long gameTime) {
        summonSupercell(worldX, worldZ, windX, windZ, gameTime, -1, 0.0f, 0.0f);
    }

    public static void summonSupercell(double worldX, double worldZ, double windX, double windZ, long gameTime,
                                       int id, float fph1, float fph2) {
        if (SUMMONED.size() >= 8) {
            SUMMONED.remove(0);
        }
        float ph1 = id >= 0 ? fph1 : (float) (Math.random() * 6.2832);
        float ph2 = id >= 0 ? fph2 : (float) (Math.random() * 6.2832);
        lastSeen = -1.0f;
        SUMMONED.add(new Cell(id >= 0 ? id : nextId++, (float) (worldX - windX), (float) (worldZ - windZ), (float) gameTime,
                950.0f, 4800.0f, 16000.0f, 3000.0f, ph1, ph2, false, true, 0.16f));
        dirty = true;
    }

    /**
     * Призвати суперкомірку з торнадо заданої сили (EF 0..5). Воно обов'язково опуститься й не зникне,
     * але все одно виростає із суперкомірки. Стіна-хмара розвернута до гравця: торнадо буде метрів за 700.
     */
    /** Оцінка сили EF за швидкістю вітру (обернена до EF_MPH), дробова. */
    public static float efFromMph(float mph) {
        if (mph <= EF_MPH[0]) return 0.0f;
        for (int i = 1; i < EF_MPH.length; i++) {
            if (mph <= EF_MPH[i]) return i - 1 + (mph - EF_MPH[i - 1]) / (EF_MPH[i] - EF_MPH[i - 1]);
        }
        return EF_MPH.length - 1;
    }

    public static void summonTornado(int ef, double worldX, double worldZ, double windX, double windZ,
                                     double towardX, double towardZ, long gameTime) {
        summonTornado(ef, worldX, worldZ, windX, windZ, towardX, towardZ, gameTime, -1, 0.0f);
    }

    public static void summonTornado(int ef, double worldX, double worldZ, double windX, double windZ,
                                     double towardX, double towardZ, long gameTime, int id, float fph1) {
        summonTornado(ef, 0, worldX, worldZ, windX, windZ, towardX, towardZ, gameTime, id, fph1);
    }

    public static void summonTornado(int ef, int type, double worldX, double worldZ, double windX, double windZ,
                                     double towardX, double towardZ, long gameTime, int id, float fph1) {
        if (SUMMONED.size() >= 8) {
            SUMMONED.remove(0);
        }
        float ph1 = id >= 0 ? fph1 : (float) (Math.random() * 6.2832);
        float ph2 = (float) Math.atan2(towardZ - worldZ, towardX - worldX);
        Cell c = new Cell(id >= 0 ? id : nextId++, (float) (worldX - windX), (float) (worldZ - windZ), (float) gameTime,
                950.0f, 4800.0f, 16000.0f, 3000.0f, ph1, ph2, false, true, 0.16f);
        c.tor = true;
        c.torForced = true;
        // EF5 може бути сильнішим за 225 миль/год (EF5+, до ~300): сила з id, однакова в усіх клієнтів
        float u = id >= 0 ? (((id * 2654435761L) >>> 7) & 0xFFFF) / 65535.0f : (float) Math.random();
        c.torEF = ef >= 6 ? 5.5f + 0.5f * u : (ef == 5 ? 5.0f + u * u : Mth.clamp(ef, 0, 5));
        c.torType = Mth.clamp(type, 0, 5);
        c.torReach = 1.0f;
        c.torBegin = c.form * 0.45f;
        lastSeen = -1.0f;
        SUMMONED.add(c);
        dirty = true;
    }

    /**
     * Призвати шквальну лінію. Вона рухається разом із хмарами; (nx, nz) це напрямок руху.
     * stage: 1 хмарна лінія, 2 шквал із дощем, 3 сильний шквал зі зривом листя.
     */
    public static void summonSquall(int stage, double worldX, double worldZ, double windX, double windZ,
                                    double nx, double nz, long gameTime) {
        summonSquall(stage, worldX, worldZ, windX, windZ, nx, nz, gameTime, -1);
    }

    public static void summonSquall(int stage, double worldX, double worldZ, double windX, double windZ,
                                    double nx, double nz, long gameTime, int id) {
        if (SUMMONED.size() >= 8) {
            SUMMONED.remove(0);
        }
        float rate = stage <= 1 ? 0.0f : (stage == 2 ? 0.10f : 0.16f);
        float hold = stage <= 1 ? 14000.0f : (stage == 2 ? 22000.0f : 26000.0f);
        Cell c = new Cell(id >= 0 ? id : nextId++, (float) (worldX - windX), (float) (worldZ - windZ), (float) gameTime,
                2000.0f, 3600.0f, hold, 3000.0f, 0.0f, 0.0f, false, false, rate);
        c.sq = true;
        c.stage = stage;
        double len = Math.sqrt(nx * nx + nz * nz);
        c.nx = len > 1.0e-6 ? (float) (nx / len) : 1.0f;
        c.nz = len > 1.0e-6 ? (float) (nz / len) : 0.0f;
        c.advance((float) gameTime);
        lastSeen = -1.0f;
        SUMMONED.add(c);
        dirty = true;
    }

    /** Призвати циклон: величезний, росте з маленької білої хмари кілька хвилин, живе близько 20 хвилин. */
    public static void summonCyclone(double worldX, double worldZ, double windX, double windZ, long gameTime,
                                     int id, float fph1) {
        if (SUMMONED.size() >= 8) {
            SUMMONED.remove(0);
        }
        float ph1 = id >= 0 ? fph1 : (float) (Math.random() * 6.2832);
        Cell c = new Cell(id >= 0 ? id : nextId++, (float) (worldX - windX), (float) (worldZ - windZ), (float) gameTime,
                2400.0f, 7200.0f, 24000.0f, 10000.0f, ph1, 0.0f, false, false, 0.0f);
        c.cy = true;
        lastSeen = -1.0f;
        SUMMONED.add(c);
        dirty = true;
    }

    /**
     * Спрямувати прикликані шторми до точки світу: вони їдуть туди зі швидкістю 0.45 блока за тік
     * (відносно землі, з урахуванням вітру) і не зупиняються. Повертає, скільки штормів спрямовано.
     */
    public static int aim(double targetX, double targetZ, long tick, double windX, double windZ,
                          double windVX, double windVZ) {
        return aim(-1, targetX, targetZ, tick);
    }

    /**
     * Спрямувати прикликані шторми (onlyId >= 0: лише один) так, щоб воно (для торнадо його воронка) пройшло
     * через точку світу і поїхало далі в тому ж напрямку. Швидкість по землі лишається природною (за вітром),
     * зміна вітру на шляху враховується наперед, бо вітер детермінований.
     */
    public static int aim(int onlyId, double targetX, double targetZ, long tick) {
        int n = 0;
        float t = (float) tick;
        for (int i = 0; i < SUMMONED.size(); i++) {
            Cell c = SUMMONED.get(i);
            if (c.killAt >= 0.0f) continue;
            if (onlyId >= 0 && c.id != onlyId) continue;
            c.advance(t);
            double v = Math.max(0.15, Math.sqrt(Wind.velXAt(tick) * Wind.velXAt(tick) + Wind.velZAt(tick) * Wind.velZAt(tick)));
            double ox = 0.0;
            double oz = 0.0;
            if (c.tor) {
                float tt = Math.max(t, c.start + c.form);
                ox = c.torX(tt) - c.cx;
                oz = c.torZ(tt) - c.cz;
            }
            double gx = c.cx + ox + Wind.offsetX(tick);
            double gz = c.cz + oz + Wind.offsetZ(tick);
            double d0 = Math.sqrt((targetX - gx) * (targetX - gx) + (targetZ - gz) * (targetZ - gz));
            if (d0 < 5.0) continue;
            double dur = d0 / v;
            double selfX = c.sq ? c.nx * Cell.SQ_SPEED : 0.0;
            double selfZ = c.sq ? c.nz * Cell.SQ_SPEED : 0.0;
            double sx = 0.0;
            double sz = 0.0;
            for (int it = 0; it < 3; it++) {
                double ta = tick + dur;
                if (c.tor) {
                    float tt = (float) Math.max(ta, c.start + c.form);
                    ox = c.torX(tt) - c.cx;
                    oz = c.torZ(tt) - c.cz;
                }
                sx = (targetX - ox - Wind.offsetX(ta) - c.cx) / dur - selfX;
                sz = (targetZ - oz - Wind.offsetZ(ta) - c.cz) / dur - selfZ;
            }
            c.steer(t, (float) sx, (float) sz, 1.0e6f);
            n++;
        }
        dirty = true;
        return n;
    }

    /** Наскільки тут ясне око циклону 0..1 (у просторі хмар). */
    static float eyeClear(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            if (!c.cy) continue;
            float v = c.cyClear(xs, zs, time);
            if (v > best) best = v;
        }
        return best;
    }

    /** Розсіяти всі шторми. Повертає кількість прикликаних, що розсіюються. */
    public static int kill(long gameTime) {
        int n = 0;
        for (int i = 0; i < SUMMONED.size(); i++) {
            Cell c = SUMMONED.get(i);
            if (c.killAt < 0.0f) {
                c.killAt = (float) gameTime;
                n++;
            }
        }
        killTime = (float) gameTime;
        dirty = true;
        return n;
    }

    public static void clear() {
        DRIFT.clear();
        SUMMONED.clear();
        ACTIVE.clear();
        killTime = -1.0f;
        dirty = true;
    }

    /**
     * Оновлює список активних штормів навколо камери. Викликати раз на кадр, перед будь-якими
     * запитами {@link #intensity}. Насправді перераховує раз на секунду або коли камера
     * перейшла в іншу клітку.
     */
    static float lastSeen = -1.0f;

    public static void prepare(float camXs, float camZs, float time, float frequency) {
        // сезон тепер живе в самій атмосфері (Atmosphere): вологість, нагрів, фронти
        // час пішов назад: це інший світ, прикликані шторми старого світу не потрібні
        if (time < lastSeen - 100.0f) {
            SUMMONED.clear();
            dirty = true;
        }
        lastSeen = time;
        for (int i = 0; i < SUMMONED.size(); i++) {
            SUMMONED.get(i).advance(time);
        }
        int key = (int) (time / 20.0f);
        int gx = Mth.floor(camXs / CELL);
        int gz = Mth.floor(camZs / CELL);
        float sev = CloudConfig.NATURAL_SEVERE.get() ? CloudConfig.SEVERE_FREQUENCY.get().floatValue() : 0.0f;
        if (!dirty && key == lastKey && gx == lastGx && gz == lastGz && frequency == lastFreq && sev == lastSev) {
            return;
        }
        dirty = false;
        lastKey = key;
        lastGx = gx;
        lastGz = gz;
        lastFreq = frequency;
        lastSev = sev;

        for (int i = SUMMONED.size() - 1; i >= 0; i--) {
            if (SUMMONED.get(i).finished(time)) {
                SUMMONED.remove(i);
            }
        }

        ACTIVE.clear();
        if (natural && frequency > 0.0f && naturalFactor(time) > 0.0f) {
            generateNatural(gx, gz, time, frequency);
            if (sev > 0.0f) generateSevere(camXs, camZs, time, sev);
            if (CloudConfig.NATURAL_HURRICANES.get()) generateHurricanes(camXs, camZs, time);
        }
        for (int i = 0; i < SUMMONED.size(); i++) {
            Cell c = SUMMONED.get(i);
            if (time >= c.start - 40.0f) {
                ACTIVE.add(c);
            }
        }
    }

    private static void generateNatural(int gx, int gz, float time, float frequency) {
        int slot0 = (int) Math.floorDiv((long) time, (long) SLOT);
        for (int s = slot0 - 2; s <= slot0; s++) {
            for (int ix = gx - RANGE; ix <= gx + RANGE; ix++) {
                for (int iz = gz - RANGE; iz <= gz + RANGE; iz++) {
                    float start = (s + rnd(ix, iz, s, 2)) * SLOT;
                    float cx = (ix + rnd(ix, iz, s, 5)) * CELL;
                    float cz = (iz + rnd(ix, iz, s, 6)) * CELL;
                    // гроза з'являється лише якщо атмосфера нестабільна; місце всередині клітки лишається випадковим
                    if (rnd(ix, iz, s, 1) > Atmosphere.stormPotential(cx, cz, start) * Math.min(1.0f, frequency * 1.4f)) continue;
                    float pick = rnd(ix, iz, s, 3);
                    Size size = pick < 0.45f ? Size.SMALL : (pick < 0.85f ? Size.MEDIUM : Size.LARGE);
                    float v = 0.75f + 0.5f * rnd(ix, iz, s, 4);
                    float total = (size.form + size.hold + size.die) * v;
                    if (time < start - 40.0f || time > start + total) continue;

                    float radius = size.radius * (0.8f + 0.4f * rnd(ix, iz, s, 7));
                    int id = -1 - (int) (rnd(ix, iz, s, 10) * 8000000.0f);
                    ACTIVE.add(new Cell(id, cx, cz, start, radius, size.form * v, size.hold * v, size.die * v,
                            rnd(ix, iz, s, 8) * 6.2832f, rnd(ix, iz, s, 9) * 6.2832f, true, false, size.rate));
                }
            }
        }
    }

    private static final int SEV_CELL = 1500;       // клітка природних суперкомірок і шквалів
    private static final int SEV_SLOT = 24000;      // їх часове вікно (20 хвилин)
    private static final int SEV_RANGE = 3;

    /**
     * Природні суперкомірки (з торнадо або без) і шквальні лінії. Усе рахується з хешу клітки й слоту,
     * тому однакове в кожному кадрі й після перезаходу. Ймовірність у клітки за слот ~ 0.05 * частота.
     */
    private static void generateSevere(float camXs, float camZs, float time, float freq) {
        int gx = Mth.floor(camXs / SEV_CELL);
        int gz = Mth.floor(camZs / SEV_CELL);
        int slot0 = (int) Math.floorDiv((long) time, (long) SEV_SLOT);
        for (int s = slot0 - 2; s <= slot0; s++) {
            for (int ix = gx - SEV_RANGE; ix <= gx + SEV_RANGE; ix++) {
                for (int iz = gz - SEV_RANGE; iz <= gz + SEV_RANGE; iz++) {
                    float r0 = rnd(ix, iz, s, 21);
                    float start = (s + rnd(ix, iz, s, 22)) * SEV_SLOT;
                    float v = 0.75f + 0.5f * rnd(ix, iz, s, 23);
                    float cx = (ix + rnd(ix, iz, s, 25)) * SEV_CELL;
                    float cz = (iz + rnd(ix, iz, s, 26)) * SEV_CELL;
                    // умови: суперкомірка = CAPE + зсув вітру; шквальна лінія = холодний фронт + нестабільність
                    float scale = freq / 0.6f;
                    float pSup = Atmosphere.supercellPotential(cx, cz, start) * scale;
                    float pSq = Atmosphere.squallPotential(cx, cz, start) * scale;
                    boolean sup = r0 < pSup;
                    if (!sup && !(r0 > 0.5f && (r0 - 0.5f) * 2.0f < pSq)) continue;
                    int id = -9000000 - (int) (rnd(ix, iz, s, 27) * 8000000.0f);
                    float ph1 = rnd(ix, iz, s, 28) * 6.2832f;
                    float ph2 = rnd(ix, iz, s, 29) * 6.2832f;
                    Cell c;
                    if (sup) {
                        float form = 4800.0f * v;
                        float hold = 16000.0f * v;
                        float die = 3000.0f * v;
                        if (time < start - 40.0f || time > start + form + hold + die) continue;
                        float radius = 950.0f * (0.85f + 0.3f * rnd(ix, iz, s, 30));
                        c = new Cell(id, cx, cz, start, radius, form, hold, die, ph1, ph2, true, true, 0.16f);
                        // чи породить ця суперкомірка торнадо, яке і наскільки низько
                        // торнадо дає лише суперкомірка із закруткою (гелічністю); сила EF береться з умов, а не з кубика
                        if (Atmosphere.tornadic(cx, cz, start + form * 0.5f)) {
                            c.tor = true;
                            c.torBegin = form * (0.50f + 0.15f * rnd(ix, iz, s, 32));
                            float hel = Atmosphere.helicity(cx, cz, start + form * 0.5f);
                            c.torReach = hel > 0.62f ? 1.0f : 0.35f + 0.65f * (hel - 0.48f) / 0.14f;
                            c.torEF = Math.min(Atmosphere.tornadoEF(cx, cz, start + form * 0.5f), Seasons.efCap());
                            c.torLife = 1500.0f + 7500.0f * rnd(ix, iz, s, 36);
                            int[] pool = c.torEF <= 1 ? new int[]{0, 0, 4, 1, 5}
                                    : (c.torEF <= 3 ? new int[]{1, 2, 4, 5, 0} : new int[]{3, 2, 3, 1});
                            c.torType = pool[Math.min(pool.length - 1, (int) (rnd(ix, iz, s, 38) * pool.length))];
                        }
                    } else {
                        int stage = Atmosphere.squallStage(cx, cz, start);
                        float hold = (stage <= 1 ? 14000.0f : (stage == 2 ? 22000.0f : 26000.0f)) * v;
                        float form = 3600.0f * v;
                        float die = 3000.0f * v;
                        if (time < start - 40.0f || time > start + form + hold + die) continue;
                        // лінія стоїть уздовж фронту: центр зсуваємо на лінію фронту
                        float fd = Atmosphere.frontDistance(cx, cz, start);
                        c = new Cell(id, cx - Atmosphere.frontNx() * fd, cz - Atmosphere.frontNz() * fd, start, 2000.0f, form, hold, die, 0.0f, 0.0f, true, false,
                                stage <= 1 ? 0.0f : (stage == 2 ? 0.10f : 0.16f));
                        c.sq = true;
                        c.stage = stage;
                        c.nx = Atmosphere.frontNx();
                        c.nz = Atmosphere.frontNz();
                        c.advance(time);
                    }
                    ACTIVE.add(c);
                }
            }
        }
    }

    private static final int HC_CELL = 26000;       // клітка природних ураганів
    private static final int HC_SLOT = 150000;      // їх часове вікно (близько 2 діб)
    private static final int HC_RANGE = 1;

    /**
     * Природні урагани: з'являються лише там і тоді, де атмосфера дає їм умови (найтепліший сезон, дуже волога
     * повітряна маса, слабкий зсув вітру). Ураган один цільний об'єкт: хмара зі спіральними смугами, оком і стіною дощу.
     */
    private static void generateHurricanes(float camXs, float camZs, float time) {
        int gx = Mth.floor(camXs / HC_CELL);
        int gz = Mth.floor(camZs / HC_CELL);
        int slot0 = (int) Math.floorDiv((long) time, (long) HC_SLOT);
        for (int s = slot0 - 1; s <= slot0; s++) {
            for (int ix = gx - HC_RANGE; ix <= gx + HC_RANGE; ix++) {
                for (int iz = gz - HC_RANGE; iz <= gz + HC_RANGE; iz++) {
                    float start = (s + rnd(ix, iz, s, 71)) * HC_SLOT;
                    float form = 12000.0f;
                    float hold = 36000.0f;
                    float die = 16000.0f;
                    if (time < start - 40.0f || time > start + form + hold + die) continue;
                    float cx = (ix + 0.2f + 0.6f * rnd(ix, iz, s, 72)) * HC_CELL;
                    float cz = (iz + 0.2f + 0.6f * rnd(ix, iz, s, 73)) * HC_CELL;
                    float p = Atmosphere.hurricanePotential(cx, cz, start);
                    if (rnd(ix, iz, s, 74) > p) continue;
                    int id = -20000000 - (int) (rnd(ix, iz, s, 75) * 8000000.0f);
                    float ph1 = rnd(ix, iz, s, 76) * 6.2832f;
                    float radius = 3000.0f * (0.9f + 0.4f * rnd(ix, iz, s, 77));
                    Cell c = new Cell(id, cx, cz, start, radius, form, hold, die, ph1, 0.0f, true, false, 0.0f);
                    c.cy = true;
                    c.cyPeak = Atmosphere.hurricanePeak(cx, cz, start);
                    c.advance(time);
                    ACTIVE.add(c);
                }
            }
        }
    }

    /** Інтенсивність шторму 0..1 у точці простору хмар. */
    public static float intensity(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            float v = ACTIVE.get(i).at(xs, zs, time);
            if (v > best) best = v;
        }
        return best;
    }

    /** Сила дощу 0..1 у точці простору хмар (у суперкомірки лише в зоні опадів). */
    public static float rainIntensity(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            float v = ACTIVE.get(i).rainAt(xs, zs, time);
            if (v > best) best = v;
        }
        return best;
    }

    /** Скільки серпанку 0..1 у точці простору хмар: коли камера під дощовим стовпом великої грози. */
    static float fogFactor(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            if (c.sq) {
                float rv = Math.max(c.sqRainAt(xs, zs, time) * 2.2f,
                        c.stage >= 2 ? c.sqAt(xs, zs, time) * 1.6f : 0.0f);
                if (rv > best) best = Math.min(1.0f, rv);
                continue;
            }
            if (c.cy) {
                float rv = c.cyRain(xs, zs, time) * 2.2f;
                if (rv > best) best = Math.min(1.0f, rv);
                continue;
            }
            if (!c.shafts) continue;
            float amp = c.amp(time);
            if (amp < 0.3f) continue;
            float dx = xs - c.coreX(time);
            float dz = zs - c.coreZ(time);
            float reach = c.coreRadius(time) * 1.3f;
            float d = Mth.sqrt(dx * dx + dz * dz);
            float v = (1.0f - smooth01(d / reach)) * smooth01((amp - 0.3f) / 0.4f);
            // густий туман на всю площу суперкомірки, як під дощовими стовпами
            if (c.sup) {
                float ax = xs - c.cx;
                float az = zs - c.cz;
                float R = c.curRadius(time) * 0.95f;
                float da = Mth.sqrt(ax * ax + az * az);
                float area = (1.0f - smooth01(da / R)) * smooth01((amp - 0.3f) / 0.4f);
                v = Math.max(v, Math.min(1.0f, area * 1.5f));
            }
            if (v > best) best = v;
        }
        return best;
    }

    /** Підсилення вітру 0..1 під суперкоміркою: найсильніший біля центру, слабне до 1.2 радіуса. */
    static float windBoost(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            if (c.sq) {
                float wv = c.sqWindAt(xs, zs, time);
                if (wv > best) best = wv;
                continue;
            }
            if (c.cy) {
                float cdx = xs - c.cx;
                float cdz = zs - c.cz;
                float wv = Math.min(1.0f, c.cyMph(Mth.sqrt(cdx * cdx + cdz * cdz), time) / 110.0f);
                if (wv > best) best = wv;
                continue;
            }
            if (!c.sup) continue;
            if (c.tor) {
                float tp = c.prog(time);
                if (tp > 0.55f) {
                    float tdx = xs - c.torX(time);
                    float tdz = zs - c.torZ(time);
                    float td = Mth.sqrt(tdx * tdx + tdz * tdz);
                    float reach = 220.0f + c.torBaseRadius(time) * 8.0f;
                    float tv = (1.0f - smooth01(td / reach)) * smooth01((tp - 0.55f) / 0.4f);
                    if (tv > best) best = tv;
                }
            }
            float amp = c.amp(time);
            if (amp <= 0.01f) continue;
            float dx = xs - c.cx;
            float dz = zs - c.cz;
            float d = Mth.sqrt(dx * dx + dz * dz);
            float v = (1.0f - smooth01(d / (c.curRadius(time) * 1.2f))) * amp;
            if (v > best) best = v;
        }
        return best;
    }

    // результат drag: напрямок (одиничний) і сила вітру, миль/год, у точці простору хмар
    static float dragX;
    static float dragZ;
    static float dragMph;

    /**
     * Вітер, що тягне по землі: торнадо (за колом проти годинникової й трохи всередину), циклон (так само),
     * шквал і суперкомірка (за вітром). Бере найсильніший. Це ті самі зони, що на радарі фіолетові й червоні.
     */
    static void drag(float xs, float zs, float time) {
        dragX = 0.0f;
        dragZ = 0.0f;
        dragMph = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            float mph = 0.0f;
            float ux = 0.0f;
            float uz = 0.0f;
            if (c.cy || (c.sup && c.tor)) {
                float ox = c.cy ? c.cx : c.torX(time);
                float oz = c.cy ? c.cz : c.torZ(time);
                float dx = xs - ox;
                float dz = zs - oz;
                float d = Mth.sqrt(dx * dx + dz * dz);
                if (d < 1.0f) continue;
                mph = c.cy ? c.cyMph(d, time) : c.mphAt(d, time);
                float tx = dz / d;
                float tz = -dx / d;
                ux = tx * 0.9f - dx / d * 0.35f;
                uz = tz * 0.9f - dz / d * 0.35f;
            } else if (c.sq && c.stage >= 2) {
                mph = c.sqWindAt(xs, zs, time) * 85.0f;
                ux = (float) Wind.velX();
                uz = (float) Wind.velZ();
            } else {
                continue;
            }
            if (mph > dragMph) {
                float len = Mth.sqrt(ux * ux + uz * uz);
                if (len < 1.0e-5f) continue;
                dragMph = mph;
                dragX = ux / len;
                dragZ = uz / len;
            }
        }
    }

    /** Наскільки сильна злива шквалу в точці 0..1 (для густоти й швидкості крапель). */
    static float squallRain(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            float v;
            if (c.cy) {
                v = c.cyRain(xs, zs, time);
            } else if (c.sq && c.stage >= 2) {
                v = c.sqRainAt(xs, zs, time);
            } else {
                continue;
            }
            if (v > best) best = v;
        }
        return smooth01(best / 0.6f);
    }

    /** Сила руйнування листя 0..1 у точці простору хмар (лише сильні шквали). */
    static float squallDamage(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            if (!c.sq || c.stage < 3) continue;
            float v = c.sqDamageAt(xs, zs, time);
            if (v > best) best = v;
        }
        return best;
    }

    /** Злива біля торнадо 0..1: чим сильніше торнадо, тим сильніший дощ (EF0 слабкий, EF5 найсильніший). */
    static float tornadoRain(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            if (!c.tor) continue;
            float p = c.prog(time);
            if (p < 0.2f) continue;
            float e = Mth.clamp(c.efNow(time), 0.0f, 5.0f);
            int k = Math.min(4, (int) e);
            float lvl = RAIN_BY_EF[k] + (RAIN_BY_EF[k + 1] - RAIN_BY_EF[k]) * (e - k);
            float dx = xs - c.torX(time);
            float dz = zs - c.torZ(time);
            float d = Mth.sqrt(dx * dx + dz * dz);
            float env = 1.0f - smooth01(d / (380.0f + 50.0f * e));
            float v = lvl * env * smooth01(p / 0.5f);
            if (v > best) best = v;
        }
        return best;
    }

    private static final float[] RAIN_BY_EF = {0.25f, 0.35f, 0.5f, 0.7f, 0.88f, 1.0f};

    /** Миль/год вітру торнадо в точці простору хмар (0, якщо торнадо поруч немає). */
    static float tornadoMph(float xs, float zs, float time) {
        float best = 0.0f;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            if (!c.tor) continue;
            float dx = xs - c.torX(time);
            float dz = zs - c.torZ(time);
            float v = c.mphAt(Mth.sqrt(dx * dx + dz * dz), time);
            if (v > best) best = v;
        }
        return best;
    }

    static int activeSize() {
        return ACTIVE.size();
    }

    static Cell active(int i) {
        return ACTIVE.get(i);
    }

    // результат останнього виклику warp
    static float warpX;
    static float warpZ;

    /**
     * Стягує навколишні хмари до центрів штормів, що формуються: точка (x, z) бере шум з місця,
     * яке лежить далі від центру. Тому хмари з околиць ніби затягує всередину шторму,
     * і він формується з них, а не просто з'являється. Результат у warpX і warpZ.
     */
    static void warp(float x, float z, float time) {
        float px = x;
        float pz = z;
        for (int i = 0; i < ACTIVE.size(); i++) {
            Cell c = ACTIVE.get(i);
            if (c.sq) continue;
            float reach = c.radius * 2.2f;
            float dx = px - c.cx;
            float dz = pz - c.cz;
            float d2 = dx * dx + dz * dz;
            if (d2 >= reach * reach) continue;
            float pull = 0.5f * c.amp(time);
            if (pull <= 0.001f) continue;
            float w = smooth01(1.0f - Mth.sqrt(d2) / reach);
            float k = 1.0f + pull * w;
            px = c.cx + dx * k;
            pz = c.cz + dz * k;
        }
        warpX = px;
        warpZ = pz;
    }

    public static int activeCount() {
        return ACTIVE.size();
    }

    public static float smooth01(float x) {
        float c = Mth.clamp(x, 0.0f, 1.0f);
        return c * c * (3.0f - 2.0f * c);
    }

    /** Множник природних штормів: після /vortex kill вони зникають, потім поступово повертаються. */
    private static float naturalFactor(float time) {
        if (killTime < 0.0f) return 1.0f;
        float dt = time - killTime;
        if (dt < KILL_FADE) return 1.0f - dt / KILL_FADE;
        if (dt < KILL_FADE + CALM_TICKS) return 0.0f;
        float r = (dt - KILL_FADE - CALM_TICKS) / RECOVER_TICKS;
        return r >= 1.0f ? 1.0f : r;
    }

    private static float rnd(int a, int b, int c, int salt) {
        int h = a * 374761393 + b * 668265263 + c * 362437 + salt * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }
}
