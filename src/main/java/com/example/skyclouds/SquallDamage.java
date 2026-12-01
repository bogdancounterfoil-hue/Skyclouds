package com.example.skyclouds;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * Руйнування від сильного шквалу (стадія 3): вітер зриває листя з дерев біля гравця.
 * Зірваний блок листя зникає на клієнті й летить за вітром зеленим кубиком, що крутиться.
 * Сильніше на фронті шквалу, ззаду слабше.
 *
 * Це клієнтський ефект: блоки видаляються лише в локальній копії світу гравця.
 * Сервер про це не знає, тому після перезавантаження чанка листя з'являється знову.
 */
@EventBusSubscriber(modid = SkyCloudsMod.MOD_ID, value = Dist.CLIENT)
public final class SquallDamage {
    private static final int MAX = 180;          // скільки кубиків летить одночасно
    private static final int SAMPLES = 36;       // скільки точок перевіряємо за тік
    private static final int RANGE = 72;         // радіус навколо гравця, блоків
    private static final int MAX_REMOVE = 5;     // скільки блоків зриваємо за тік

    private static final float[] X = new float[MAX];
    private static final float[] Y = new float[MAX];
    private static final float[] Z = new float[MAX];
    private static final float[] PX = new float[MAX];
    private static final float[] PY = new float[MAX];
    private static final float[] PZ = new float[MAX];
    private static final float[] VX = new float[MAX];
    private static final float[] VY = new float[MAX];
    private static final float[] VZ = new float[MAX];
    private static final float[] YAW = new float[MAX];
    private static final float[] PITCH = new float[MAX];
    private static final float[] SPIN = new float[MAX];
    private static final float[] SIZE = new float[MAX];
    private static final int[] AGE = new int[MAX];
    private static final int[] LIFE = new int[MAX];
    private static final int[] COLOR = new int[MAX];
    private static final TextureAtlasSprite[] SPRITE = new TextureAtlasSprite[MAX];

    // зірване листя пам'ятаємо: після перезаходу сервер надсилає чанки знову, і ми знову його прибираємо
    private static final ArrayList<Long> GONE = new ArrayList<>();
    private static final HashSet<Long> GONE_SET = new HashSet<>();
    private static final int GONE_MAX = 60000;
    private static int goneCursor;
    private static long lastTime = -1L;
    private static int count;
    private static VertexBuffer buffer;

    // грані куба: індекси вершин і яскравість граней
    private static final int[][] FACES = {{0, 1, 3, 2}, {4, 6, 7, 5}, {0, 4, 5, 1}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 5, 7, 3}};
    private static final float[] LIGHT = {0.75f, 0.85f, 0.6f, 1.0f, 0.8f, 0.7f};
    private static final float[] CX = new float[8];
    private static final float[] CY = new float[8];
    private static final float[] CZ = new float[8];

    private SquallDamage() {}

    static void clear() {
        count = 0;
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || mc.isPaused()) return;

        long now = level.getGameTime();
        if (lastTime >= 0L && now < lastTime - 100L) {
            GONE.clear();
            GONE_SET.clear();
            goneCursor = 0;
        }
        lastTime = now;
        reapply(level);

        // рух кубиків, що вже летять
        double wlx = Wind.localX();
        double wlz = Wind.localZ();
        for (int i = count - 1; i >= 0; i--) {
            PX[i] = X[i];
            PY[i] = Y[i];
            PZ[i] = Z[i];
            AGE[i]++;
            VX[i] += (float) ((wlx * 1.3 - VX[i]) * 0.06);
            VZ[i] += (float) ((wlz * 1.3 - VZ[i]) * 0.06);
            VY[i] = VY[i] * 0.97f - 0.010f;
            X[i] += VX[i];
            Y[i] += VY[i];
            Z[i] += VZ[i];
            YAW[i] += SPIN[i];
            PITCH[i] += SPIN[i] * 0.7f;
            if (AGE[i] >= LIFE[i]) remove(i);
        }

        if (!CloudConfig.ENABLED.get() || !CloudConfig.SQUALL_DAMAGE.get()) return;

        float time = (float) level.getGameTime();
        double ox = Wind.x(0.0f);
        double oz = Wind.z(0.0f);
        double px = mc.player.getX();
        double pz = mc.player.getZ();

        // швидка перевірка: чи є руйнування взагалі десь поруч
        float probe = Storms.squallDamage((float) (px - ox), (float) (pz - oz), time);
        if (probe <= 0.0f) {
            for (int k = 0; k < 4 && probe <= 0.0f; k++) {
                float a = k * 1.5708f;
                probe = Storms.squallDamage((float) (px + Math.cos(a) * RANGE - ox),
                        (float) (pz + Math.sin(a) * RANGE - oz), time);
            }
            if (probe <= 0.0f) return;
        }

        breakGlass(mc, level, px, mc.player.getY(), pz, ox, oz, time);

        int removed = 0;
        for (int s = 0; s < SAMPLES && removed < MAX_REMOVE; s++) {
            double ang = Math.random() * 6.2831853;
            double rad = Math.sqrt(Math.random()) * RANGE;
            double x = px + Math.cos(ang) * rad;
            double z = pz + Math.sin(ang) * rad;
            float dmg = Storms.squallDamage((float) (x - ox), (float) (z - oz), time);
            if (dmg < 0.1f || Math.random() > dmg * 0.5f) continue;

            int bx = Mth.floor(x);
            int bz = Mth.floor(z);
            BlockPos probePos = new BlockPos(bx, 64, bz);
            if (!level.hasChunkAt(probePos)) continue;
            int by = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) - 1;
            if (by <= level.getMinBuildHeight()) continue;
            BlockPos pos = new BlockPos(bx, by, bz);
            BlockState state = level.getBlockState(pos);
            if (!state.is(BlockTags.LEAVES)) continue;

            // 18 = оновити клієнта без реакції сусідів: зміна лише локальна
            TextureAtlasSprite sprite = mc.getBlockRenderer().getBlockModelShaper().getParticleIcon(state);
            int tint = mc.getBlockColors().getColor(state, level, pos, 0);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 18);
            if (GONE_SET.add(pos.asLong())) {
                GONE.add(pos.asLong());
                if (GONE.size() > GONE_MAX) {
                    GONE_SET.remove(GONE.remove(0));
                }
            }
            spawn(bx + 0.5f, by + 0.5f, bz + 0.5f, dmg, wlx, wlz, sprite, tint);
            removed++;
        }
    }

    private static boolean isPane(BlockState s) {
        return s.getBlock() instanceof IronBarsBlock && !s.is(Blocks.IRON_BARS);
    }

    private static boolean isGlass(BlockState s) {
        return isPane(s) || s.is(BlockTags.IMPERMEABLE);
    }

    /** Стадія 3: вітер вибиває скло. Панелі слабші й б'ються часто, суцільні блоки скла рідше. */
    private static void breakGlass(Minecraft mc, ClientLevel level, double px, double py, double pz,
                                   double ox, double oz, float time) {
        int broken = 0;
        for (int s = 0; s < 160 && broken < 3; s++) {
            double ang = Math.random() * 6.2831853;
            double rad = Math.sqrt(Math.random()) * 40.0;
            int bx = Mth.floor(px + Math.cos(ang) * rad);
            int bz = Mth.floor(pz + Math.sin(ang) * rad);
            int by = Mth.floor(py - 8.0 + Math.random() * 24.0);
            BlockPos pos = new BlockPos(bx, by, bz);
            if (!level.hasChunkAt(pos)) continue;
            BlockState st = level.getBlockState(pos);
            boolean pane = isPane(st);
            if (!pane && !st.is(BlockTags.IMPERMEABLE)) continue;
            float dmg = Storms.squallDamage((float) (bx - ox), (float) (bz - oz), time);
            if (dmg < 0.15f) continue;
            if (Math.random() > dmg * (pane ? 0.55 : 0.10)) continue;
            level.levelEvent(2001, pos, Block.getId(st));
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 18);
            if (GONE_SET.add(pos.asLong())) {
                GONE.add(pos.asLong());
                if (GONE.size() > GONE_MAX) {
                    GONE_SET.remove(GONE.remove(0));
                }
            }
            broken++;
        }
    }

    /** Повторно прибирає листя, яке вже було зірване (чанки могли завантажитися заново). */
    private static void reapply(ClientLevel level) {
        int n = GONE.size();
        if (n == 0) return;
        for (int k = 0; k < 48; k++) {
            if (goneCursor >= n) goneCursor = 0;
            BlockPos pos = BlockPos.of(GONE.get(goneCursor++));
            if (!level.hasChunkAt(pos)) continue;
            BlockState st = level.getBlockState(pos);
            if (st.is(BlockTags.LEAVES) || isGlass(st)) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 18);
            }
        }
    }

    private static void spawn(float x, float y, float z, float dmg, double wlx, double wlz,
                              TextureAtlasSprite sprite, int tint) {
        if (count >= MAX) remove(0);
        int i = count++;
        X[i] = PX[i] = x;
        Y[i] = PY[i] = y;
        Z[i] = PZ[i] = z;
        VX[i] = (float) (wlx * (0.8 + dmg * 0.6)) + (float) (Math.random() - 0.5) * 0.08f;
        VZ[i] = (float) (wlz * (0.8 + dmg * 0.6)) + (float) (Math.random() - 0.5) * 0.08f;
        VY[i] = 0.05f + (float) Math.random() * 0.10f;
        YAW[i] = (float) (Math.random() * 6.28);
        PITCH[i] = (float) (Math.random() * 6.28);
        SPIN[i] = (float) (Math.random() - 0.5) * 0.5f;
        SIZE[i] = 0.30f + (float) Math.random() * 0.20f;
        AGE[i] = 0;
        LIFE[i] = 50 + (int) (Math.random() * 60);
        SPRITE[i] = sprite;
        COLOR[i] = tint == -1 ? 0x5C9A3A : (tint & 0xFFFFFF);
    }

    private static void remove(int i) {
        int last = count - 1;
        if (i != last) {
            X[i] = X[last];
            Y[i] = Y[last];
            Z[i] = Z[last];
            PX[i] = PX[last];
            PY[i] = PY[last];
            PZ[i] = PZ[last];
            VX[i] = VX[last];
            VY[i] = VY[last];
            VZ[i] = VZ[last];
            YAW[i] = YAW[last];
            PITCH[i] = PITCH[last];
            SPIN[i] = SPIN[last];
            SIZE[i] = SIZE[last];
            AGE[i] = AGE[last];
            LIFE[i] = LIFE[last];
            COLOR[i] = COLOR[last];
            SPRITE[i] = SPRITE[last];
        }
        count--;
    }

    /** Малює кубики, що летять. Позиції відносно камери, між тіками інтерполюються. */
    static void render(Vec3 cam, float partial, Matrix4f mv, Matrix4f proj) {
        if (count == 0) return;
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        for (int i = 0; i < count; i++) {
            if (SPRITE[i] == null) continue;
            float x = Mth.lerp(partial, PX[i], X[i]) - (float) cam.x;
            float y = Mth.lerp(partial, PY[i], Y[i]) - (float) cam.y;
            float z = Mth.lerp(partial, PZ[i], Z[i]) - (float) cam.z;
            float fade = Mth.clamp((LIFE[i] - AGE[i]) / 12.0f, 0.0f, 1.0f);
            float s = SIZE[i] * (0.4f + 0.6f * fade);
            cube(bb, x, y, z, s, YAW[i] + SPIN[i] * partial, PITCH[i] + SPIN[i] * 0.7f * partial, COLOR[i], SPRITE[i]);
        }
        MeshData mesh = bb.build();
        if (mesh == null) return;
        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        RenderSystem.depthMask(true);
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_BLOCKS);
        buffer.bind();
        buffer.upload(mesh);
        buffer.drawWithShader(mv, proj, RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
    }

    private static int shaded(int rgb, float k) {
        int r = Mth.clamp((int) (((rgb >> 16) & 255) * k), 0, 255);
        int g = Mth.clamp((int) (((rgb >> 8) & 255) * k), 0, 255);
        int b = Mth.clamp((int) ((rgb & 255) * k), 0, 255);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Куб з центром у (x, y, z), повернутий на yaw навколо Y і pitch навколо X. */
    private static void cube(BufferBuilder bb, float x, float y, float z, float s, float yaw, float pitch, int rgb, TextureAtlasSprite spr) {
        float cy = (float) Math.cos(yaw);
        float sy = (float) Math.sin(yaw);
        float cp = (float) Math.cos(pitch);
        float sp = (float) Math.sin(pitch);
        float[] vx = CX;
        float[] vy = CY;
        float[] vz = CZ;
        for (int i = 0; i < 8; i++) {
            float lx = (i & 1) == 0 ? -s : s;
            float ly = (i & 2) == 0 ? -s : s;
            float lz = (i & 4) == 0 ? -s : s;
            // pitch навколо X
            float y1 = ly * cp - lz * sp;
            float z1 = ly * sp + lz * cp;
            // yaw навколо Y
            float x2 = lx * cy + z1 * sy;
            float z2 = -lx * sy + z1 * cy;
            vx[i] = x + x2;
            vy[i] = y + y1;
            vz[i] = z + z2;
        }
        // грані: індекси вершин і яскравість
        for (int f = 0; f < 6; f++) {
            int c = shaded(rgb, LIGHT[f]);
            for (int k = 0; k < 4; k++) {
                int v = FACES[f][k];
                float u = (k == 1 || k == 2) ? spr.getU1() : spr.getU0();
                float w = k >= 2 ? spr.getV1() : spr.getV0();
                bb.addVertex(vx[v], vy[v], vz[v]).setUv(u, w).setColor(c);
            }
        }
    }
}
