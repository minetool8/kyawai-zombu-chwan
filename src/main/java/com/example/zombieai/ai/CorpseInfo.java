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
    private static Method lyTransforms, lyTrans, lyRot;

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
            lyRot = tr.getDeclaredMethod("rotation");
            lyRot.setAccessible(true);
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

    /** How a corpse lies, with the position of every limb in the terms of the get-up rig (see {@link #measure}). */
    public static final class Lying {
        public boolean down;
        public float roll;
        /** The yaw the zombie must have so that its lying body is along the axis the get-up expects. */
        public float yaw;
        /** torso, head, arm swing right / left, arm splay right / left, leg swing right / left, leg splay right / left (degrees); null = unknown */
        public float[] limbs;
    }

    private static java.util.Map<String, Object> byName(Object map) {
        java.util.Map<String, Object> out = new java.util.HashMap<>();
        for (Map.Entry<?, ?> en : ((Map<?, ?>) map).entrySet()) out.put(((Enum<?>) en.getKey()).name(), en.getValue());
        return out;
    }

    /** The direction a part points to now: its direction while standing (worldDir), turned by what the ragdoll has done to it since. */
    private static org.joml.Vector3f partDir(Map<String, Object> actual, Map<String, Object> standing, String part, org.joml.Vector3f worldDir)
            throws ReflectiveOperationException {
        Quaternionf qs = new Quaternionf((Quaternionf) lyRot.invoke(standing.get(part)));
        org.joml.Vector3f local = qs.invert().transform(new org.joml.Vector3f(worldDir));
        return new Quaternionf((Quaternionf) lyRot.invoke(actual.get(part))).transform(local);
    }

    /** {swing, splay} of a limb in the rig: it hangs from its joint and points the way v (in rig axes: x right, y up, z back) says. */
    private static float[] swing(org.joml.Vector3f v) { return swing(v, true); }

    private static float[] swing(org.joml.Vector3f v, boolean flip) {
        float beta = (float) Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, -v.y))));
        float splay = Math.hypot(v.x, v.z) < 0.05 ? 0.0F : (float) Math.toDegrees(Math.atan2(-v.x, -v.z));
        if (flip && Math.abs(splay) > 90.0F) {   // the same direction: swung the other way, turned half a circle
            beta = -beta;
            splay -= Math.signum(splay) * 180.0F;
        }
        return new float[]{beta, splay};
    }

    /**
     * Everything the get-up needs to start from the REAL pose of the ragdoll: whether it lies on its back or stomach, how far it is
     * turned onto its side, which way its body points (the zombie is turned to match, so nothing swings round at the start),
     * and where its torso, head, arms and legs are (each may be in any odd position). null = unknown.
     */
    public static Lying measure(Entity corpse, Object body, double groundY, float restYaw) {
        float[] base = lying(corpse, body, groundY, restYaw);
        if (base == null) return null;
        Lying out = new Lying();
        out.down = base[0] > 0.5F;
        out.roll = base[1];
        out.yaw = restYaw;
        try {
            if (!initLying() || !init() || body == null) return out;
            Object rag = artField.get(corpse);
            if (rag == null) return out;
            Map<String, Object> act = byName(lyTransforms.invoke(rag));
            Quaternionf yq = (Quaternionf) yawRot.invoke(null, restYaw);
            Object standing = ctor.newInstance(body, new Vec3(corpse.getX(), groundY + 0.98, corpse.getZ()), yq, Vec3.ZERO, 0.0, false);
            Map<String, Object> ref = byName(transforms.invoke(standing));
            for (String n : new String[]{"HEAD", "TORSO", "RIGHT_ARM", "LEFT_ARM", "RIGHT_LEG", "LEFT_LEG"}) {
                if (act.get(n) == null || ref.get(n) == null) return out;
            }
            org.joml.Vector3f up = new org.joml.Vector3f(0.0F, 1.0F, 0.0F), dn = new org.joml.Vector3f(0.0F, -1.0F, 0.0F);
            org.joml.Vector3f lg = partDir(act, ref, "TORSO", up);   // from the hips to the neck
            // turn the zombie so that its body lies along its own axis: head to the back when on the back, to the front when face down
            if (Math.hypot(lg.x, lg.z) > 0.35) {
                out.yaw = (float) Math.toDegrees(out.down ? Math.atan2(-lg.x, lg.z) : Math.atan2(lg.x, -lg.z));
            }
            double yr = Math.toRadians(out.yaw);
            double rx = -Math.cos(yr), rz = -Math.sin(yr);   // the zombie's right
            double bx = Math.sin(yr), bz = -Math.cos(yr);    // its back
            java.util.function.Function<org.joml.Vector3f, org.joml.Vector3f> toRig = v ->
                    new org.joml.Vector3f((float) (v.x * rx + v.z * rz), v.y, (float) (v.x * bx + v.z * bz));
            org.joml.Vector3f lgR = toRig.apply(lg), hdR = toRig.apply(partDir(act, ref, "HEAD", up));
            float[] aR = swing(toRig.apply(partDir(act, ref, "RIGHT_ARM", dn)), false), aL = swing(toRig.apply(partDir(act, ref, "LEFT_ARM", dn)), false);   // arms: swing 0..180, any splay
            float[] lR = swing(toRig.apply(partDir(act, ref, "RIGHT_LEG", dn))), lL = swing(toRig.apply(partDir(act, ref, "LEFT_LEG", dn)));
            float[] l = {
                    (float) Math.toDegrees(Math.atan2(lgR.z, lgR.y)), (float) Math.toDegrees(Math.atan2(hdR.z, hdR.y)),
                    aR[0], aL[0], aR[1], aL[1], lR[0], lL[0], lR[1], lL[1]};
            for (int i = 0; i < l.length; i++) l[i] = Math.max(-178.0F, Math.min(178.0F, l[i]));
            out.limbs = l;
            ZombieAIMod.LOGGER.info("[undread] limbs when it fell: torso {} head {} arms {}/{} (splay {}/{}) legs {}/{} (splay {}/{}), body turned to yaw {}",
                    Math.round(l[0]), Math.round(l[1]), Math.round(l[2]), Math.round(l[3]), Math.round(l[4]), Math.round(l[5]),
                    Math.round(l[6]), Math.round(l[7]), Math.round(l[8]), Math.round(l[9]), Math.round(out.yaw));
        } catch (ReflectiveOperationException | RuntimeException e) {
            ZombieAIMod.LOGGER.warn("[undread] could not read the limbs of the corpse: {}", e.toString());
            out.limbs = null;
        }
        return out;
    }
}
