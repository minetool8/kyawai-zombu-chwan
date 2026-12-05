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

    // ------------------------------------------------------------------------------------------ how it REALLY lies
    private static boolean lyReady, lyFailed;
    private static Field artField;
    private static Method lyTransforms, lyTrans;

    private static boolean initLying() {
        if (lyReady) return true;
        if (lyFailed || !BodyHeal.available()) return false;
        try {
            Class<?> ce = BodyHeal.corpseClass;
            Class<?> rag = Class.forName("com.pixelg.gore.entity.CorpseRagdoll");
            Class<?> tr = Class.forName("com.pixelg.gore.entity.CorpseRagdoll$Transform");
            artField = ce.getDeclaredField("articulatedRagdoll");
            artField.setAccessible(true);
            lyTransforms = rag.getDeclaredMethod("transforms");
            lyTrans = tr.getDeclaredMethod("translation");
            lyTransforms.setAccessible(true);
            lyTrans.setAccessible(true);
            lyReady = true;
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            lyFailed = true;
            ZombieAIMod.LOGGER.warn("Corpse ragdoll not readable (PixelGore API not found): {}", e.toString());
            return false;
        }
    }

    /** +1 / -1: whether (left arm - right arm) x (head - feet) of PixelGore's body points the way the zombie faces. */
    private static float handedness(Object body, double groundY, float yaw, Vec3 origin) {
        if (body == null || !init()) return 1.0F;
        try {
            Quaternionf yq = (Quaternionf) yawRot.invoke(null, yaw);
            Vec3 center = new Vec3(origin.x, groundY + 0.98, origin.z);
            Object standing = ctor.newInstance(body, center, yq, Vec3.ZERO, 0.0, false);
            Vec3 head = null, rA = null, lA = null, rL = null, lL = null;
            for (Map.Entry<?, ?> en : ((EnumMap<?, ?>) transforms.invoke(standing)).entrySet()) {
                Vec3 v = (Vec3) tTrans.invoke(en.getValue());
                switch (((Enum<?>) en.getKey()).name()) {
                    case "HEAD": head = v; break;
                    case "RIGHT_ARM": rA = v; break;
                    case "LEFT_ARM": lA = v; break;
                    case "RIGHT_LEG": rL = v; break;
                    case "LEFT_LEG": lL = v; break;
                    default: break;
                }
            }
            if (head == null || rA == null || lA == null || rL == null || lL == null) return 1.0F;
            Vec3 up = head.subtract(rL.add(lL).scale(0.5)).normalize();
            Vec3 front = lA.subtract(rA).cross(up).normalize();
            double yr = Math.toRadians(yaw);
            Vec3 facing = new Vec3(-Math.sin(yr), 0.0, Math.cos(yr));   // where a zombie of this yaw looks
            return front.dot(facing) >= 0.0 ? 1.0F : -1.0F;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 1.0F;
        }
    }

    /**
     * How the corpse REALLY lies, measured from the positions of its simulated body parts (head, feet, arms), not from the way it
     * was made to fall: {1 = face down / 0 = face up, roll in degrees}. The roll is how far a body that lies face up has turned
     * onto its side about its long axis (0 = flat, -90 = on its right side, +90 = on its left side), face up or face down.
     * null = unknown.
     */
    public static float[] lying(Entity corpse, Object body, double groundY, float yaw) {
        try {
            if (initLying()) {
                Object rag = artField.get(corpse);
                if (rag != null) {
                    Vec3 head = null, rA = null, lA = null, rL = null, lL = null;
                    for (Map.Entry<?, ?> en : ((Map<?, ?>) lyTransforms.invoke(rag)).entrySet()) {
                        Vec3 v = (Vec3) lyTrans.invoke(en.getValue());
                        switch (((Enum<?>) en.getKey()).name()) {
                            case "HEAD": head = v; break;
                            case "RIGHT_ARM": rA = v; break;
                            case "LEFT_ARM": lA = v; break;
                            case "RIGHT_LEG": rL = v; break;
                            case "LEFT_LEG": lL = v; break;
                            default: break;
                        }
                    }
                    if (head != null && rA != null && lA != null && rL != null && lL != null) {
                        Vec3 lg = head.subtract(rL.add(lL).scale(0.5));
                        Vec3 sd = lA.subtract(rA).scale(handedness(body, groundY, yaw, corpse.position()));
                        if (lg.lengthSqr() > 1.0E-4 && sd.lengthSqr() > 1.0E-6) {
                            lg = lg.normalize();
                            sd = sd.subtract(lg.scale(sd.dot(lg)));
                            if (sd.lengthSqr() > 1.0E-6) {
                                sd = sd.normalize();
                                Vec3 fr = sd.cross(lg).normalize();   // where its front points
                                boolean down = fr.y < 0.0;
                                float roll = (float) Math.max(-90.0, Math.min(90.0, -Math.toDegrees(Math.atan2(sd.y, Math.abs(fr.y)))));
                                ZombieAIMod.LOGGER.info("[undread] corpse lies {} (front y = {}, side y = {}, roll {} deg)", down ? "face down" : "face up",
                                        String.format("%.2f", fr.y), String.format("%.2f", sd.y), Math.round(roll));
                                return new float[]{down ? 1.0F : 0.0F, roll};
                            }
                        }
                    }
                }
            }
            // The ragdoll cannot be read: PixelGore's own idea of how the body fell (it is right unless the body turned later).
            Object fd = corpse.getClass().getMethod("isFaceDown").invoke(corpse);
            return new float[]{Boolean.TRUE.equals(fd) ? 1.0F : 0.0F, 0.0F};
        } catch (ReflectiveOperationException | RuntimeException e) {
            ZombieAIMod.LOGGER.warn("[undread] could not tell how the corpse lies: {}", e.toString());
            return null;
        }
    }
}
