package com.example.zombieai.ai;

import com.example.zombieai.ZombieAIMod;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.EnumMap;
import java.util.Map;

/** How a PixelGore corpse lies (face down or not) and which way it rests. Reflection only. */
public final class CorpseInfo {
    private CorpseInfo() {}

    private static boolean ready, failed;
    private static Field ragdollField;
    private static EntityDataAccessor<CompoundTag> poseAccessor;
    private static Constructor<?> ctor;
    private static Method transforms, tTrans, tRot, yawRot, restYaw;
    private static final int TORSO = 1, R_ARM = 2, L_ARM = 3;

    @SuppressWarnings("unchecked")
    private static boolean init() {
        if (failed) return false;
        if (ready) return true;
        if (!BodyHeal.available()) return false;
        try {
            Class<?> ce = BodyHeal.corpseClass;
            Class<?> rag = Class.forName("com.pixelg.gore.entity.CorpseRagdoll");
            Class<?> tr = Class.forName("com.pixelg.gore.entity.CorpseRagdoll$Transform");
            Class<?> body = Class.forName("com.pixelg.gore.body.BodyState");
            Field acc = ce.getDeclaredField("RAGDOLL_PART_POSE");
            acc.setAccessible(true);
            poseAccessor = (EntityDataAccessor<CompoundTag>) acc.get(null);
            ctor = rag.getDeclaredConstructor(body, Vec3.class, Quaternionf.class, Vec3.class, double.class, boolean.class);
            ctor.setAccessible(true);
            transforms = rag.getDeclaredMethod("transforms");
            tTrans = tr.getDeclaredMethod("translation");
            tRot = tr.getDeclaredMethod("rotation");
            yawRot = ce.getDeclaredMethod("yawRotation", float.class);
            restYaw = ce.getMethod("getRestYaw");
            for (Method m : new Method[]{transforms, tTrans, tRot, yawRot}) m.setAccessible(true);
            ready = true;
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            failed = true;
            ZombieAIMod.LOGGER.warn("Corpse orientation unknown (PixelGore API not found): {}", e.toString());
            return false;
        }
    }

    /** The yaw the corpse rests with (the zombie gets up facing it), or the fallback. */
    public static float restYaw(Entity corpse, float fallback) {
        if (!init()) return fallback;
        try {
            return (Float) restYaw.invoke(corpse);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return fallback;
        }
    }

    private static org.joml.Vector3f rot(Quaternionf q, org.joml.Vector3f v) {
        return q.transform(new org.joml.Vector3f(v));
    }

    /** True when the corpse lies on its stomach. Unknown = false (on the back). */
    public static boolean faceDown(Entity corpse, Object body, double groundY, float yaw) {
        if (body == null || !init()) return false;
        try {
            CompoundTag tag = corpse.getEntityData().get(poseAccessor);
            int mask = tag.getInt("Mask");
            int[] d = tag.getIntArray("Data");
            Quaternionf ql = null;
            int k = 0;
            for (int i = 0; i < 16; i++) {
                if ((mask & (1 << i)) == 0 || k + 7 > d.length) continue;
                if (i == TORSO) ql = new Quaternionf(d[k + 3] / 32767.0F, d[k + 4] / 32767.0F, d[k + 5] / 32767.0F, d[k + 6] / 32767.0F).normalize();
                k += 7;
            }
            if (ql == null) return false;
            Quaternionf yq = (Quaternionf) yawRot.invoke(null, yaw);
            Vec3 origin = corpse.position();
            Vec3 center = new Vec3(corpse.getX(), groundY + 0.98, corpse.getZ());
            Object standing = ctor.newInstance(body, center, yq, Vec3.ZERO, 0.0, false);
            Vec3[] st = new Vec3[16];
            Quaternionf[] sq = new Quaternionf[16];
            for (Map.Entry<?, ?> en : ((EnumMap<?, ?>) transforms.invoke(standing)).entrySet()) {
                int i = ((Enum<?>) en.getKey()).ordinal();
                st[i] = ((Vec3) tTrans.invoke(en.getValue())).subtract(origin);
                sq[i] = new Quaternionf((Quaternionf) tRot.invoke(en.getValue()));
            }
            if (st[L_ARM] == null || st[R_ARM] == null || sq[TORSO] == null) return false;
            Vec3 side = st[L_ARM].subtract(st[R_ARM]);
            Vec3 front = side.cross(new Vec3(0, 1, 0)).normalize();
            org.joml.Vector3f local = rot(new Quaternionf(sq[TORSO]).invert(), new org.joml.Vector3f((float) front.x, (float) front.y, (float) front.z));
            org.joml.Vector3f lying = rot(ql, local);
            ZombieAIMod.LOGGER.info("[undread] corpse front vector y = {} -> {}", lying.y, lying.y < 0 ? "face down" : "face up");
            return lying.y < 0.0F;
        } catch (ReflectiveOperationException | RuntimeException e) {
            ZombieAIMod.LOGGER.warn("[undread] could not tell how the corpse lies: {}", e.toString());
            return false;
        }
    }
}
