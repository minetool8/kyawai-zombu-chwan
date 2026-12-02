package com.example.zombieai.ai;

import com.example.zombieai.ZombieAIMod;
import com.example.zombieai.config.ZombieAIConfig;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Random;

/**
 * PixelGore compat (reflection only, the mod runs without it): zombie bodies slowly grow back, but only up to
 * {@code bodyHealMaxFraction} (80%) of the damage they took: ceiling = lowest voxel count + 0.8 * (full - lowest).
 * PixelGore itself only regenerates players.
 */
public final class BodyHeal {
    private BodyHeal() {}

    /** Detected by its classes, not by a guessed mod id (the id of the jar is not known to be "pixelgore"). */
    public static final boolean PIXELGORE = detect();
    private static String failReason = "";

    private static boolean detect() {
        try {
            Class.forName("com.pixelg.gore.body.BodyState", false, BodyHeal.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return ModList.get().isLoaded("pixelgore");
        }
    }

    /** One line for the test command: is the PixelGore link working? */
    public static String statusText() {
        if (!PIXELGORE) return "PixelGore NOT found (classes com.pixelg.gore.* missing)";
        if (!init()) return "PixelGore found but its API did not match: " + failReason;
        return "PixelGore API OK";
    }
    public static final String K_FULL = "zombieai_vfull";
    public static final String K_LOW = "zombieai_vlow";
    private static final Random RANDOM = new Random();

    private static boolean failed;
    private static boolean ready;
    private static Method get, regenerate, grid, count, save, load, syncMob, syncCorpse;
    private static Field lastDamage, corpseBody;
    private static Object[] parts;
    public static Class<?> corpseClass;

    private static boolean init() {
        if (failed) return false;
        if (ready) return true;
        try {
            Class<?> cap = Class.forName("com.pixelg.gore.body.BodyCapability");
            Class<?> state = Class.forName("com.pixelg.gore.body.BodyState");
            Class<?> part = Class.forName("com.pixelg.gore.body.BodyPart");
            Class<?> net = Class.forName("com.pixelg.gore.network.GoreNetwork");
            corpseClass = Class.forName("com.pixelg.gore.entity.CorpseEntity");
            get = cap.getMethod("get", Entity.class);
            regenerate = state.getMethod("regenerate", int.class, Random.class);
            grid = state.getMethod("grid", part);
            count = Class.forName("com.pixelg.gore.body.VoxelGrid").getMethod("count");
            save = state.getMethod("save");
            load = state.getMethod("load", CompoundTag.class);
            lastDamage = state.getField("lastDamageTime");
            parts = part.getEnumConstants();
            syncMob = net.getMethod("syncToTrackers", net.minecraft.world.entity.LivingEntity.class, state);
            syncCorpse = net.getMethod("syncCorpseToTrackers", corpseClass);
            corpseBody = corpseClass.getDeclaredField("body");
            corpseBody.setAccessible(true);
            ready = true;
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            failed = true;
            failReason = e.toString();
            ZombieAIMod.LOGGER.warn("PixelGore body healing / undread revival is off (API not found): {}", e.toString());
            return false;
        }
    }

    public static boolean available() { return PIXELGORE && init(); }

    public static Object bodyOf(Entity e) throws ReflectiveOperationException { return get.invoke(null, e); }
    public static Object corpseBody(Entity corpse) throws ReflectiveOperationException { return corpseBody.get(corpse); }
    public static CompoundTag saveBody(Object body) throws ReflectiveOperationException { return (CompoundTag) save.invoke(body); }
    public static void loadBody(Object body, CompoundTag t) throws ReflectiveOperationException { load.invoke(body, t); }
    public static void syncMob(Mob m, Object body) throws ReflectiveOperationException { syncMob.invoke(null, m, body); }
    public static void syncCorpse(Entity c) throws ReflectiveOperationException { syncCorpse.invoke(null, c); }

    public static int count(Object body) throws ReflectiveOperationException {
        int n = 0;
        for (Object p : parts) {
            Object g = grid.invoke(body, p);
            if (g != null) n += (Integer) count.invoke(g);   // a part without a grid counts as empty
        }
        return n;
    }

    /** Grows back up to {@code want} voxels, never above the 80% ceiling. @return voxels grown */
    public static int healLimited(Object body, int want, int full, int low) throws ReflectiveOperationException {
        int ceiling = ceiling(full, low);
        int n = Math.min(want, ceiling - count(body));
        return n > 0 ? (Integer) regenerate.invoke(body, n, RANDOM) : 0;
    }

    public static int ceiling(int full, int low) {
        return low + (int) (ZombieAIConfig.BODY_HEAL_MAX_FRACTION.get() * Math.max(0, full - low));
    }

    private static final String K_PMAX = "zombieai_pmax";

    /** Remembers the most voxels each body part ever had (to tell broken legs from healthy ones). */
    public static void trackParts(Object body, CompoundTag d) throws ReflectiveOperationException {
        int[] mx = d.getIntArray(K_PMAX);
        if (mx.length != parts.length) mx = new int[parts.length];
        boolean ch = false;
        for (int i = 0; i < parts.length; i++) {
            Object g = grid.invoke(body, parts[i]);
            int c = g == null ? 0 : (Integer) count.invoke(g);
            if (c > mx[i]) { mx[i] = c; ch = true; }
        }
        if (ch) d.putIntArray(K_PMAX, mx);
    }

    /** A leg with less than half of the voxels it once had counts as broken. */
    public static boolean legsBroken(Object body, CompoundTag d) throws ReflectiveOperationException {
        int[] mx = d.getIntArray(K_PMAX);
        if (mx.length != parts.length) return false;
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].toString().toUpperCase(java.util.Locale.ROOT).contains("LEG")) continue;
            Object g = grid.invoke(body, parts[i]);
            int c = g == null ? 0 : (Integer) count.invoke(g);
            if (mx[i] >= 20 && c < mx[i] * 0.5) return true;
        }
        return false;
    }

    private static Object headPart;

    /** Voxels left in the head (-1 when unknown). A drop while the zombie lies down means the head was hit. */
    public static int headCount(Object body) throws ReflectiveOperationException {
        if (headPart == null) {
            for (Object p : parts) if (p.toString().equalsIgnoreCase("HEAD")) headPart = p;
            if (headPart == null && parts.length > 0) headPart = parts[0];
        }
        if (headPart == null) return -1;
        Object g = grid.invoke(body, headPart);
        return g == null ? -1 : (Integer) count.invoke(g);
    }

    private static Field lifeField;
    private static boolean lifeTried;

    /**
     * Keeps the corpse of a zombie that will get up from despawning: PixelGore's {@code life} counter of the corpse is put
     * back to the value it had when the zombie fell. @param en the stored entry (remembers the first value)
     */
    public static void keepAlive(Entity corpse, CompoundTag en) {
        if (!lifeTried) {
            lifeTried = true;
            try {
                lifeField = corpseClass.getDeclaredField("life");
                lifeField.setAccessible(true);
            } catch (ReflectiveOperationException e) {
                ZombieAIMod.LOGGER.warn("[undread] corpse has no 'life' field, it may despawn while the zombie is down: {}", e.toString());
            }
        }
        if (lifeField == null) return;
        try {
            Class<?> ty = lifeField.getType();
            if (ty == int.class || ty == long.class) {
                long v = ty == int.class ? lifeField.getInt(corpse) : lifeField.getLong(corpse);
                if (!en.contains("life0")) {
                    en.putLong("life0", v);
                    ZombieAIMod.LOGGER.info("[undread] corpse life counter starts at {} ({}), it is held there while the zombie is down", v, ty);
                }
                long base = en.getLong("life0");
                if (ty == int.class) lifeField.setInt(corpse, (int) base); else lifeField.setLong(corpse, base);
            } else if (ty == float.class || ty == double.class) {
                double v = ty == float.class ? lifeField.getFloat(corpse) : lifeField.getDouble(corpse);
                if (!en.contains("life0d")) en.putDouble("life0d", v);
                double base = en.getDouble("life0d");
                if (ty == float.class) lifeField.setFloat(corpse, (float) base); else lifeField.setDouble(corpse, base);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            lifeField = null;
            ZombieAIMod.LOGGER.warn("[undread] could not hold the corpse life counter: {}", e.toString());
        }
    }

    public static int corpseVoxelsPerStep() {
        return Math.max(1, (int) Math.round(ZombieAIConfig.UNDREAD_CORPSE_HEAL_VOXELS_PER_SECOND.get() / 2.0));
    }

    public static int voxelsPerStep() {
        return Math.max(1, (int) Math.round(ZombieAIConfig.BODY_HEAL_VOXELS_PER_SECOND.get() / 2.0));
    }

    /** Called every tick on the server for zombies / husks; works every 10th tick. */
    public static void tick(Mob mob) {
        if (!PIXELGORE || !ZombieAIConfig.BODY_HEAL_ENABLED.get() || !mob.isAlive()) return;
        if ((mob.tickCount + mob.getId()) % 10 != 0 || !init()) return;
        try {
            Object body = bodyOf(mob);
            if (body == null) return;
            CompoundTag d = mob.getPersistentData();
            trackParts(body, d);
            int cur = count(body);
            int full = Math.max(d.getInt(K_FULL), cur);
            int low = d.contains(K_LOW) ? Math.min(d.getInt(K_LOW), cur) : cur;
            d.putInt(K_FULL, full);
            d.putInt(K_LOW, low);
            long last = lastDamage.getLong(body);
            if (last != 0L && mob.level().getGameTime() - last < ZombieAIConfig.BODY_HEAL_DELAY_SECONDS.get() * 20L) return;
            healLimited(body, voxelsPerStep(), full, low);   // marks the body dirty; PixelGore syncs it
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed = true;
            ZombieAIMod.LOGGER.warn("PixelGore body healing stopped: {}", e.toString());
        }
    }
}
