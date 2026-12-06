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
        /** Where the hips of the ragdoll are in the world (null = unknown: the corpse's own position is used). */
        public Vec3 hip;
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

    // ------------------------------------------------------------------------------------------ reading the ragdoll
    /** Rotation (and, when the source has it, position) of every part of the ragdoll, by part name. */
    private static final class Snap {
        final Map<String, Quaternionf> rot = new java.util.HashMap<>();
        final Map<String, Vec3> pos = new java.util.HashMap<>();
        String source = "none";
    }

    private static boolean rawLogged;

    /**
     * The ragdoll as it lies now. First choice is the live simulation (rotations AND positions). When the corpse no longer holds
     * a simulation (PixelGore lets go of it once it has settled, or the simulation lives on the client) the pose that is synced to
     * the clients is used instead (rotations only): the get-up must start from the real pose either way, never from a tidy one.
     */
    private static Snap snapshot(Entity corpse, String[] names) throws ReflectiveOperationException {
        Snap sn = new Snap();
        if (initLying()) {
            Object rag = artField.get(corpse);
            if (rag != null) {
                for (Map.Entry<?, ?> en : ((Map<?, ?>) lyTransforms.invoke(rag)).entrySet()) {
                    String n = ((Enum<?>) en.getKey()).name();
                    sn.rot.put(n, new Quaternionf((Quaternionf) lyRot.invoke(en.getValue())));
                    sn.pos.put(n, (Vec3) lyTrans.invoke(en.getValue()));
                }
                if (!sn.rot.isEmpty()) { sn.source = "live ragdoll"; return sn; }
            }
        }
        if (poseAccessor == null && !init()) return sn;
        CompoundTag tag = corpse.getEntityData().get(poseAccessor);
        int mask = tag.getInt("Mask");
        int[] d = tag.getIntArray("Data");
        if (!rawLogged) {
            rawLogged = true;
            ZombieAIMod.LOGGER.info("[undread] synced ragdoll pose: mask {} data ints {} first part {}", Integer.toBinaryString(mask), d.length,
                    d.length >= 7 ? java.util.Arrays.toString(java.util.Arrays.copyOf(d, 7)) : "-");
        }
        // PixelGore (CorpseRagdoll.encodePose): one slot of 7 ints per body part, at ordinal * 7, whether the part is set or not:
        // position relative to the ragdoll centre * 4096 (x, y, z), then the rotation * 32767 (x, y, z, w). The centre is the corpse's position.
        int count = 0;
        for (String n : names) if (n != null) count++;
        boolean indexed = d.length >= count * 7;
        Vec3 centre = corpse.position();
        int k = 0;
        for (int i = 0; i < 16; i++) {
            if ((mask & (1 << i)) == 0) continue;
            int off = indexed ? i * 7 : k;
            k += 7;
            if (off + 7 > d.length || i >= names.length || names[i] == null) continue;
            Quaternionf q = new Quaternionf(d[off + 3] / 32767.0F, d[off + 4] / 32767.0F, d[off + 5] / 32767.0F, d[off + 6] / 32767.0F);
            if (q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w > 1.0E-4F) {
                sn.rot.put(names[i], q.normalize());
                sn.pos.put(names[i], centre.add(d[off] / 4096.0, d[off + 1] / 4096.0, d[off + 2] / 4096.0));
            }
        }
        if (!sn.rot.isEmpty()) sn.source = "synced pose";
        return sn;
    }

    private static org.joml.Vector3f dirOf(Snap sn, Map<String, Quaternionf> refQ, String part, org.joml.Vector3f worldDir) {
        org.joml.Vector3f local = new Quaternionf(refQ.get(part)).invert().transform(new org.joml.Vector3f(worldDir));
        return new Quaternionf(sn.rot.get(part)).transform(local);
    }

    /**
     * R = Rz(roll) * Rx(pitch) * Ry(yaw), the order the get-up rig draws the head in: {pitch, yaw, roll} in degrees. At the gimbal
     * (head pointing straight up / down in the rig) the turn is all given to the yaw, which looks the same.
     */
    static float[] eulerZXY(float[][] r) {
        float ca = (float) Math.hypot(r[2][0], r[2][2]);
        float pitch = (float) Math.toDegrees(Math.atan2(r[2][1], ca));
        float yaw, roll;
        if (ca < 0.05F) {
            roll = 0.0F;
            yaw = (float) Math.toDegrees(Math.atan2(r[0][2], r[0][0]));
        } else {
            yaw = (float) Math.toDegrees(Math.atan2(-r[2][0], r[2][2]));
            roll = (float) Math.toDegrees(Math.atan2(-r[0][1], r[1][1]));
        }
        return new float[]{pitch, yaw, roll};
    }

    /**
     * Everything the get-up needs to start from the REAL pose of the ragdoll: whether it lies on its back or stomach, how far it is
     * turned onto its side, which way its body points (the zombie is turned to match, so nothing swings round at the start),
     * where its torso, head, arms and legs are (each may be in any odd position), how the head is turned on the neck, and where
     * the hips are (the zombie is put there, not where the corpse entity happens to be). null = unknown.
     */
    public static Lying measure(Entity corpse, Object body, double groundY, float restYaw) {
        try {
            if (body != null && init() && initLying()) {
                Quaternionf yq = (Quaternionf) yawRot.invoke(null, 180.0F - restYaw);   // how CorpseEntity itself builds an upright body
                Object standing = ctor.newInstance(body, new Vec3(corpse.getX(), groundY + 0.98, corpse.getZ()), yq, Vec3.ZERO, 0.0, false);
                Object stMap = transforms.invoke(standing);
                Map<String, Object> ref = byName(stMap);
                String[] names = new String[16];
                for (Map.Entry<?, ?> en : ((Map<?, ?>) stMap).entrySet()) {
                    Enum<?> key = (Enum<?>) en.getKey();
                    if (key.ordinal() < 16) names[key.ordinal()] = key.name();
                }
                Snap sn = snapshot(corpse, names);
                Lying out = fromSnapshot(corpse, body, groundY, restYaw, sn, ref);
                if (out != null) return out;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            ZombieAIMod.LOGGER.warn("[undread] could not read the ragdoll of the corpse: {}", e.toString());
        }
        // The ragdoll cannot be read at all: PixelGore's own idea of how the body fell (no limbs: the get-up starts tidy).
        float[] base = lying(corpse, body, groundY, restYaw);
        if (base == null) return null;
        Lying out = new Lying();
        out.down = base[0] > 0.5F;
        out.roll = base[1];
        out.yaw = restYaw;
        ZombieAIMod.LOGGER.error("[undread] RAGDOLL POSE NOT AVAILABLE: the get-up starts from a TIDY pose, not the death pose (face {}, roll {})", out.down ? "down" : "up", Math.round(out.roll));
        return out;
    }

    private static Lying fromSnapshot(Entity corpse, Object body, double groundY, float restYaw, Snap sn, Map<String, Object> ref)
            throws ReflectiveOperationException {
        String[] need = {"HEAD", "TORSO", "RIGHT_ARM", "LEFT_ARM", "RIGHT_LEG", "LEFT_LEG"};
        Map<String, Quaternionf> refQ = new java.util.HashMap<>();
        for (String n : need) {
            if (ref.get(n) == null || sn.rot.get(n) == null) return null;
            refQ.put(n, new Quaternionf((Quaternionf) lyRot.invoke(ref.get(n))));
        }
        org.joml.Vector3f up = new org.joml.Vector3f(0.0F, 1.0F, 0.0F), dn = new org.joml.Vector3f(0.0F, -1.0F, 0.0F);

        // the standing body's own side / front directions (PixelGore's body may be mirrored: checked against where the zombie looks)
        Vec3 rA = (Vec3) lyTrans.invoke(ref.get("RIGHT_ARM")), lA = (Vec3) lyTrans.invoke(ref.get("LEFT_ARM"));
        double h = handedness(body, groundY, restYaw, corpse.position());
        Vec3 sdv = lA.subtract(rA).scale(h);
        if (sdv.lengthSqr() < 1.0E-6) return null;
        sdv = sdv.normalize();
        Vec3 frv = sdv.cross(new Vec3(0, 1, 0)).normalize();
        org.joml.Vector3f sdS = new org.joml.Vector3f((float) sdv.x, (float) sdv.y, (float) sdv.z);
        org.joml.Vector3f frS = new org.joml.Vector3f((float) frv.x, (float) frv.y, (float) frv.z);

        org.joml.Vector3f lg = dirOf(sn, refQ, "TORSO", up);   // from the hips to the neck
        org.joml.Vector3f frA = dirOf(sn, refQ, "TORSO", frS), sdA = dirOf(sn, refQ, "TORSO", sdS);
        Lying out = new Lying();
        out.down = frA.y < 0.0F;
        out.roll = (float) Math.max(-90.0, Math.min(90.0, -Math.toDegrees(Math.atan2(sdA.y, Math.abs(frA.y)))));
        out.yaw = restYaw;
        // turn the zombie so that its body lies along its own axis: head to the back when on the back, to the front when face down
        if (Math.hypot(lg.x, lg.z) > 0.35) {
            out.yaw = (float) Math.toDegrees(out.down ? Math.atan2(-lg.x, lg.z) : Math.atan2(lg.x, -lg.z));
        }
        double yr = Math.toRadians(out.yaw);
        double rx = -Math.cos(yr), rz = -Math.sin(yr);   // the zombie's right
        double bx = Math.sin(yr), bz = -Math.cos(yr);    // its back
        java.util.function.Function<org.joml.Vector3f, org.joml.Vector3f> toRig = v ->
                new org.joml.Vector3f((float) (v.x * rx + v.z * rz), v.y, (float) (v.x * bx + v.z * bz));
        org.joml.Vector3f lgR = toRig.apply(lg);
        float[] aR = swing(toRig.apply(dirOf(sn, refQ, "RIGHT_ARM", dn)), false), aL = swing(toRig.apply(dirOf(sn, refQ, "LEFT_ARM", dn)), false);
        float[] lR = swing(toRig.apply(dirOf(sn, refQ, "RIGHT_LEG", dn))), lL = swing(toRig.apply(dirOf(sn, refQ, "LEFT_LEG", dn)));

        // the head: how it is turned about the neck, relative to the zombie's own axes (rotation of the head, in the rig's frame)
        Quaternionf qrel = new Quaternionf(sn.rot.get("HEAD")).mul(new Quaternionf(refQ.get("HEAD")).invert());
        org.joml.Vector3f[] axis = {new org.joml.Vector3f((float) rx, 0.0F, (float) rz), new org.joml.Vector3f(0.0F, 1.0F, 0.0F), new org.joml.Vector3f((float) bx, 0.0F, (float) bz)};
        float[][] rm = new float[3][3];
        for (int j = 0; j < 3; j++) {
            org.joml.Vector3f v = qrel.transform(new org.joml.Vector3f(axis[j]));
            for (int i = 0; i < 3; i++) rm[i][j] = axis[i].dot(v);
        }
        float[] eh = eulerZXY(rm);
        org.joml.Vector3f hdR = toRig.apply(dirOf(sn, refQ, "HEAD", up));
        float headPitch = (float) Math.toDegrees(Math.atan2(hdR.z, hdR.y));
        float headYaw = Math.max(-80.0F, Math.min(80.0F, eh[1])), headRoll = Math.max(-80.0F, Math.min(80.0F, eh[2]));
        if (Math.abs(eh[0] - headPitch) > 25.0F) { headYaw = 0.0F; headRoll = 0.0F; }   // a different branch of the decomposition: leave the head straight

        float[] l = {
                (float) Math.toDegrees(Math.atan2(lgR.z, lgR.y)), headPitch,
                aR[0], aL[0], aR[1], aL[1], lR[0], lL[0], lR[1], lL[1], headYaw, headRoll};
        for (int i = 0; i < l.length; i++) l[i] = Math.max(-178.0F, Math.min(178.0F, l[i]));
        out.limbs = l;

        // the hips: the torso's position, moved back by where the hips sit on a standing torso, turned the way the torso has turned
        if (sn.pos.get("TORSO") != null) {
            Vec3 ts = (Vec3) lyTrans.invoke(ref.get("TORSO"));
            Vec3 hs = new Vec3(corpse.getX(), groundY + RisePose.LEG, corpse.getZ());
            Vec3 dd = ts.subtract(hs);
            Quaternionf rel = new Quaternionf(sn.rot.get("TORSO")).mul(new Quaternionf(refQ.get("TORSO")).invert());
            org.joml.Vector3f dv = rel.transform(new org.joml.Vector3f((float) dd.x, (float) dd.y, (float) dd.z));
            Vec3 ta = sn.pos.get("TORSO");
            out.hip = new Vec3(ta.x - dv.x, ta.y - dv.y, ta.z - dv.z);
        }
        ZombieAIMod.LOGGER.info("[undread] ragdoll read from {}: face {}, roll {}, torso {} head {} (yaw {} roll {}) arms {}/{} legs {}/{}, body yaw {}, hips {} (corpse at {})",
                sn.source, out.down ? "down" : "up", Math.round(out.roll), Math.round(l[0]), Math.round(l[1]), Math.round(l[10]), Math.round(l[11]),
                Math.round(l[2]), Math.round(l[3]), Math.round(l[6]), Math.round(l[7]), Math.round(out.yaw),
                out.hip == null ? "unknown (corpse position used)" : String.format("%.2f %.2f %.2f", out.hip.x, out.hip.y, out.hip.z), corpse.position());
        return out;
    }
}
