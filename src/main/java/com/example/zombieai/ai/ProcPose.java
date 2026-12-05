package com.example.zombieai.ai;

import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/**
 * A get-up that is worked out, not played back. Every zombie runs a small simulation from the way its body really lies (on its
 * back, on its stomach, turned onto its side by some angle) and a seed of its own:
 *
 * - feet and hands are PLANTED on the ground; the hips are placed from the planted feet and from the lowest point of the legs,
 *   the torso and the head, so the body always rests on something and never sinks into the floor;
 * - the arms are solved to reach the planted hands (their length limits how far the torso can lift: the push is limited by the
 *   arms, not by a timer), and the hands scoot along the floor when the shoulders move away from them;
 * - progress is not a clock: it advances with the zombie's effort and is slowed down when the centre of mass is not over its
 *   support (hands and feet), it drops back when it slips (a few random slips per zombie), and it only starts after the body
 *   has rolled flat from its side and a moment of lying stunned;
 * - everything moves toward its target with a limited speed, so nothing snaps.
 *
 * Two strategies come out of the geometry: from the back the zombie sits up with its hands behind it, then folds forward over
 * its legs, plants the hands in front, pulls the feet in and rises; from the stomach it pushes up, walks the feet in under the
 * hips and rises. The result is a list of poses (one per tick) in the rig of {@link RisePose}, cached per (strategy, roll, seed).
 */
public final class ProcPose {
    private ProcPose() {}

    private static final float LEG = RisePose.LEG, TORSO = RisePose.TORSO, SHOULDER = RisePose.SHOULDER, ARM = 0.75F;
    private static final int MAX_STEPS = 380;

    private static final Map<Long, Plan> CACHE = new LinkedHashMap<>(16, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Plan> eldest) { return size() > 48; }
    };

    public static final class Plan {
        public final RisePose.Out[] frames;
        Plan(RisePose.Out[] frames) { this.frames = frames; }
        public int total() { return frames.length; }
    }

    /** The whole get-up of a zombie: front = it lies on its stomach, roll = degrees it lies turned onto its side. */
    public static Plan plan(boolean front, float roll, int seed) { return plan(front, roll, seed, null); }

    /** limbs = where the torso, head, arms and legs were when the body fell (see CorpseInfo.Lying), or null for a tidy start. */
    public static synchronized Plan plan(boolean front, float roll, int seed, float[] limbs) {
        float r = Mth.clamp(roll, -90.0F, 90.0F);
        int lh = 0;
        if (limbs != null && limbs.length >= 10) {
            int[] q = new int[10];
            for (int i = 0; i < 10; i++) q[i] = Math.round(limbs[i] / 2.0F);
            lh = java.util.Arrays.hashCode(q);
        }
        long key = (((long) seed) << 16) ^ ((long) (Math.round(r) + 128) << 1) ^ (front ? 1L : 0L) ^ ((long) lh << 40);
        Plan p = CACHE.get(key);
        if (p == null) {
            p = simulate(front, r, seed, limbs);
            CACHE.put(key, p);
        }
        return p;
    }

    public static RisePose.Out pose(boolean front, float roll, int seed, float t) { return pose(front, roll, seed, t, null); }

    public static RisePose.Out pose(boolean front, float roll, int seed, float t, float[] limbs) {
        RisePose.Out[] f = plan(front, roll, seed, limbs).frames;
        float x = Mth.clamp(t, 0.0F, f.length - 1.0F);
        int i = (int) x;
        return blend(f[i], f[Math.min(f.length - 1, i + 1)], x - i);
    }

    private static RisePose.Out blend(RisePose.Out a, RisePose.Out b, float w) {
        RisePose.Out o = new RisePose.Out();
        o.hipY = Mth.lerp(w, a.hipY, b.hipY); o.hipZ = Mth.lerp(w, a.hipZ, b.hipZ);
        o.torso = Mth.lerp(w, a.torso, b.torso); o.head = Mth.lerp(w, a.head, b.head);
        o.headYaw = Mth.lerp(w, a.headYaw, b.headYaw); o.headRoll = Mth.lerp(w, a.headRoll, b.headRoll);
        o.neckY = Mth.lerp(w, a.neckY, b.neckY); o.neckZ = Mth.lerp(w, a.neckZ, b.neckZ);
        o.roll = Mth.lerp(w, a.roll, b.roll);
        for (int i = 0; i < 2; i++) {
            o.leg[i] = Mth.lerp(w, a.leg[i], b.leg[i]); o.arm[i] = Mth.lerp(w, a.arm[i], b.arm[i]);
            o.armSplay[i] = Mth.lerp(w, a.armSplay[i], b.armSplay[i]); o.legSplay[i] = Mth.lerp(w, a.legSplay[i], b.legSplay[i]);
            o.armRoll[i] = Mth.lerp(w, a.armRoll[i], b.armRoll[i]);
            o.shoulderY[i] = Mth.lerp(w, a.shoulderY[i], b.shoulderY[i]); o.shoulderZ[i] = Mth.lerp(w, a.shoulderZ[i], b.shoulderZ[i]);
        }
        return o;
    }

    // ------------------------------------------------------------------------------------------ the simulation
    private static float rad(float d) { return d * (Mth.PI / 180.0F); }
    private static float sinD(float d) { return Mth.sin(rad(d)); }
    private static float cosD(float d) { return Mth.cos(rad(d)); }
    private static float sm(float u) { return RiseMath.sm(u); }
    private static float c01(float u) { return Mth.clamp(u, 0.0F, 1.0F); }
    private static float approach(float cur, float target, float maxStep) { return cur + Mth.clamp(target - cur, -maxStep, maxStep); }

    /** Angle of an arm hanging from (sy, sz) that points at (ey, ez); 0 = hanging down, positive = swung forward. */
    private static float reach(float sy, float sz, float ey, float ez) {
        return (float) Math.toDegrees(Math.atan2(-(ez - sz), -(ey - sy)));
    }

    /** Lowest the hips can be for this torso angle: the torso (a box 0.25 thick) must not go into the floor. */
    private static float torsoFloor(float th) {
        return -Math.min(0.0F, TORSO * cosD(th)) + 0.125F * Math.abs(sinD(th));
    }

    /** The highest the shoulders can be with the hands on the floor: the arm is 0.75 long, the hand is on the floor at 0.06. */
    private static final float SHOULDER_REACH = ARM + 0.06F - 0.03F;

    private static Plan simulate(boolean front, float roll0, int seed, float[] limbs) {
        Random rng = new Random(seed * 0x9E3779B97F4A7C15L ^ (front ? 0x51ED27L : 0x2B7A3L));
        final float tempo = 0.85F + rng.nextFloat() * 0.35F;                 // how strong this zombie is
        final int delay = 8 + rng.nextInt(26);                                // it lies stunned for a moment first
        final float cobra = 14.0F + rng.nextFloat() * 16.0F;                  // how upright the torso gets on straight arms, hips on the floor
        final float fold = -(122.0F + rng.nextFloat() * 28.0F);               // how far it folds over its legs with the hips up
        final float zfEnd = 0.02F + rng.nextFloat() * 0.22F;                  // how close the feet come to the hands
        final float lean = (rng.nextFloat() - 0.5F) * 10.0F;
        final float sway = 0.6F + rng.nextFloat() * 0.8F;
        final float phase = rng.nextFloat() * 6.0F;
        final int nSlip = rng.nextInt(3);                                     // it may lose its grip and drop back
        float[] slipAt = new float[nSlip];
        boolean[] slipDone = new boolean[nSlip];
        for (int k = 0; k < nSlip; k++) slipAt[k] = 0.2F + rng.nextFloat() * 0.5F;

        final float th0 = front ? -90.0F : 90.0F;
        // Where every limb is when the zombie wakes: as the ragdoll left it (any odd position), or tidy when that is not known.
        final boolean has = limbs != null && limbs.length >= 10;
        float thF = has ? limbs[0] : th0, headF = has ? limbs[1] : th0, phi = roll0;
        float[] armF = {has ? limbs[2] : 0.0F, has ? limbs[3] : 0.0F};
        float[] spF = {has ? limbs[4] : 0.0F, has ? limbs[5] : 0.0F};
        float[] alL = {has ? limbs[6] : th0, has ? limbs[7] : th0};
        float[] lsF = {has ? limbs[8] : 7.0F, has ? limbs[9] : -7.0F};
        float alF = (alL[0] + alL[1]) * 0.5F;
        float err = 0.0F;
        float s = 0.0F, slip = 0.0F, margin = 1.0F, wF = 1.0F;
        boolean handsOn = true;
        int hold = 0;
        float[] hist = new float[MAX_STEPS + 16];
        ArrayList<RisePose.Out> frames = new ArrayList<>();

        for (int t = 0; t < MAX_STEPS; t++) {
            // 1. roll flat from the side, after the first moment of lying still
            boolean rolling = Math.abs(phi) > 3.0F;
            if (t >= delay / 2 && Math.abs(phi) > 0.01F) {
                float spd = 0.7F + 2.3F * sm(Math.abs(phi) / 25.0F);
                phi -= Math.signum(phi) * Math.min(Math.abs(phi), spd);
            }

            // 2. what the strategy wants for the progress s. Straight legs and short arms cannot push the body up on the arms alone:
            //    from the stomach it pushes up into a plank, walks the feet in, and folds over at the hips with the hands on the
            //    floor (hips high); from the back it sits up, reaches forward over the legs and lifts the hips the same way.
            //    From the fold it unrolls the spine and stands.
            float a, b, f, d, thP, alP, zf;
            boolean handsBehind;
            if (front) {
                // the way it is done on the video: it pushes the upper body up on straight arms with the hips still on the floor,
                // then swings the legs in (the feet drag along the floor) so that the hips rise, and stands
                a = sm(s / 0.30F); b = sm((s - 0.28F) / 0.42F); f = 0.0F; d = sm((s - 0.72F) / 0.28F);
                thP = (-90.0F + (90.0F - cobra) * a + (cobra - 6.0F) * b) * (1.0F - d);
                alP = (-90.0F + 68.0F * b) * (1.0F - d);
                zf = (0.75F + (zfEnd - 0.75F) * b) * (1.0F - d);
                handsBehind = true;                                              // the hands are on the floor beside the ribs, behind the shoulders
            } else {
                a = sm(s / 0.28F); f = sm((s - 0.28F) / 0.18F); b = sm((s - 0.42F) / 0.34F); d = sm((s - 0.78F) / 0.22F);
                thP = (90.0F - 78.0F * a - 82.0F * f + (fold + 70.0F) * b) * (1.0F - d);
                alP = (90.0F - 82.0F * b) * (1.0F - d);
                zf = (-0.75F + (0.75F + zfEnd) * b) * (1.0F - d);
                handsBehind = s < 0.30F;                                         // sitting up: it props itself on its hands behind it
            }
            thP += lean * Mth.sin(Mth.PI * c01((s - 0.3F) / 0.5F)) * 0.5F * (1.0F - d);

            float wS = 1.0F - sm((s - (front ? 0.66F : 0.74F)) / 0.14F);

            // 3. legs: the feet are planted at zf, the hips follow from them
            err = 0.0F;
            for (int i = 0; i < 2; i++) {
                alL[i] = approach(alL[i], alP, 4.5F);                           // each leg is brought to where it can push, at its own pace
                err = Math.max(err, Math.abs(alL[i] - alP));
            }
            alF = (alL[0] + alL[1]) * 0.5F;
            float hy0 = LEG * cosD(alL[0]) + 0.125F * Math.abs(sinD(alL[0]));
            float hy1 = LEG * cosD(alL[1]) + 0.125F * Math.abs(sinD(alL[1]));
            int sup = hy0 >= hy1 ? 0 : 1;                                       // the leg that is on the floor carries the hips
            float hz = zf + LEG * sinD(alL[sup]);
            float hy = Math.max(hy0, hy1);

            // 4. torso: as close to the plan as the body allows. It must not go into the floor (with the feet planted the
            //    hips are where the legs put them), and while the hands are on the floor the shoulders must be within the
            //    reach of the arms, so a high hip folds the torso down over the legs by itself.
            float cand = approach(thF, thP, 3.2F);
            // From the stomach the hands leave the floor as soon as the shoulders are higher than the arms can reach, for good.
            if (front && handsOn && hy + SHOULDER * cosD(cand) > SHOULDER_REACH + 0.03F) handsOn = false;
            wF = approach(wF, handsOn ? wS : 0.0F, 0.1F);
            float w = wF;
            float best = Float.NaN, bestAny = Float.NaN;
            float bestD = Float.MAX_VALUE, bestAnyD = Float.MAX_VALUE;
            for (int th = 90; th >= -178; th--) {
                if (torsoFloor(th) > hy + 0.012F) continue;                        // would lie inside the floor
                float dd = Math.abs(th - cand);
                if (dd < bestAnyD) { bestAnyD = dd; bestAny = th; }
                if (w > 0.4F && hy + SHOULDER * cosD(th) > SHOULDER_REACH) continue;   // the hands could not reach the floor
                if (dd < bestD) { bestD = dd; best = th; }
            }
            float lim = !Float.isNaN(best) ? best : (!Float.isNaN(bestAny) ? bestAny : th0);
            thF = approach(thF, lim, 3.5F);
            err = Math.max(err, Math.abs(thF - thP) * 0.5F);
            hy = Math.max(hy, torsoFloor(thF));

            RisePose.Out o = new RisePose.Out();
            o.hipY = hy;
            o.hipZ = hz;
            o.torso = thF;
            RisePose.chain(o);
            hist[t] = thF;

            // 5. arms: planted hands reach down to the floor (their length decides where they land), free arms swing
            float szAvg = (o.shoulderZ[0] + o.shoulderZ[1]) * 0.5F;
            float handZ = szAvg;
            for (int i = 0; i < 2; i++) {
                float side = i == 0 ? 1.0F : -1.0F;
                float down = c01Signed((o.shoulderY[i] - 0.06F) / ARM);
                float mag = (float) Math.toDegrees(Math.acos(down));
                float planted = (handsBehind ? -1.0F : 1.0F) * mag;
                float free = 80.0F + 7.0F * sway * Mth.sin(0.33F * t + i * 2.1F + phase) * (1.0F - d);
                float target = Mth.lerp(w, free, planted);
                if (t == 0 && !has) armF[i] = target;
                armF[i] = approach(armF[i], target, 6.0F);                      // it moves each arm from where it fell to where it can push
                err = Math.max(err, Math.abs(armF[i] - target) * 0.6F);
                o.arm[i] = armAboveFloor(armF[i], o.shoulderY[i]);              // an arm lying under the body rests on the floor, not in it
                float spT = side * (5.0F + 4.0F * Mth.sin(0.2F * t + phase + i)) * (1.0F - d);
                spF[i] = approach(spF[i], spT, 6.0F);
                err = Math.max(err, Math.abs(spF[i] - spT) * 0.5F);
                o.armSplay[i] = spF[i];
                o.armRoll[i] = side * 3.0F * Mth.sin(0.27F * t + i * 1.7F) * (1.0F - d);
                o.leg[i] = alL[i] + side * 1.8F * Mth.sin(0.21F * t + phase) * (1.0F - d);
                float lsT = side * (7.0F + 4.0F * Mth.sin(0.15F * t + phase)) * (1.0F - c01((s - 0.45F) / 0.4F));
                lsF[i] = approach(lsF[i], lsT, 5.0F);
                o.legSplay[i] = lsF[i];
                if (i == 0) handZ = o.shoulderZ[0] - ARM * sinD(o.arm[0]);
            }

            clearLimbs(o);                                                      // arms never inside the torso or the legs, legs never crossed

            // 6. head: follows the torso a few ticks late and hangs, never into the floor
            float lagged = hist[Math.max(0, t - 7)];
            float droop = (front ? -1.0F : 1.0F) * 26.0F * (1.0F - sm((s - 0.5F) / 0.35F));
            float headT = Mth.lerp(c01(d), RisePose.headClamp(lagged + droop, o.neckY), 0.0F);
            if (t == 0 && !has) headF = headT;
            headF = approach(headF, headT, 5.0F);
            o.head = RisePose.headClamp(headF, o.neckY);
            o.headYaw = 6.0F * Mth.sin(0.19F * t + phase) * (1.0F - d);
            o.headRoll = 5.0F * Mth.sin(0.23F * t + phase * 0.7F) * (1.0F - d);
            o.roll = phi;
            frames.add(o);

            // 7. balance: is the centre of mass over the support (the feet, and the hands while they are on the floor)?
            float zc = 0.4F * (hz + 0.375F * sinD(thF)) + 0.3F * (hz - 0.375F * sinD(alF))
                    + 0.1F * (o.neckZ + 0.25F * sinD(o.head)) + 0.2F * (szAvg - 0.375F * sinD(o.arm[0]));
            if (hy < 0.28F) {
                margin = 1.0F;                                                  // lying on the floor: fully supported
            } else {
                float lo = zf, hi = zf;
                if (w > 0.5F) { lo = Math.min(lo, handZ); hi = Math.max(hi, handZ); }
                margin = Math.min(zc - (lo - 0.30F), (hi + 0.30F) - zc);
            }

            // 8. effort: progress advances unless it is rolling / stunned, slows when unbalanced, and drops back when it slips
            float gate = Mth.clamp(0.35F + 0.65F * c01(margin / 0.12F), 0.35F, 1.0F);
            boolean settling = err > 14.0F && t < delay + 100;                   // first it sorts its limbs out, then it starts to get up
            float rate = (!rolling && !settling && t >= delay) ? tempo * 0.0072F * gate : 0.0F;
            for (int k = 0; k < nSlip; k++) {
                if (!slipDone[k] && s >= slipAt[k]) { slipDone[k] = true; slip = 16.0F; }
            }
            if (slip > 0.0F) { s -= 0.0055F; slip -= 1.0F; rate *= 0.3F; }
            if (margin < -0.30F) s -= 0.004F;                                   // toppling: it slides back
            s = c01(s + rate);

            if (s >= 1.0F && Math.abs(thF) < 0.3F && Math.abs(alF) < 0.3F && Math.abs(phi) < 0.1F) {
                if (++hold > 12) break;
            }
        }
        return new Plan(frames.toArray(new RisePose.Out[0]));
    }

    // ------------------------------------------------------------------------------------------ the body does not go into itself
    /** Is a point of arm i inside the torso or one of the legs? (the boxes of the body: torso 0.5 x 0.25, legs 0.25 x 0.25, arm 0.25 thick) */
    private static boolean armInBody(RisePose.Out o, int i, float roll) {
        float side = i == 0 ? 1.0F : -1.0F;
        float x0 = side * 0.375F;                       // the middle of the arm
        float be = rad(o.arm[i]), r = rad(roll), sp = rad(o.armSplay[i]);
        float x1 = Mth.cos(be) * Mth.sin(r), y1 = -Mth.cos(be) * Mth.cos(r), z1 = -Mth.sin(be);
        float dx = x1 * Mth.cos(sp) + z1 * Mth.sin(sp), dy = y1, dz = -x1 * Mth.sin(sp) + z1 * Mth.cos(sp);
        float tc = cosD(o.torso), ts = sinD(o.torso);
        for (float u = 0.25F; u <= 1.001F; u += 0.15F) {
            float px = x0 + dx * ARM * u, py = o.shoulderY[i] + dy * ARM * u, pz = o.shoulderZ[i] + dz * ARM * u;
            float ry = py - o.hipY, rz = pz - o.hipZ;
            float along = ry * tc + rz * ts, perp = -ry * ts + rz * tc;
            if (along > 0.02F && along < TORSO - 0.02F && Math.abs(perp) < 0.23F && Math.abs(px) < 0.355F) return true;
            for (int k = 0; k < 2; k++) {
                float lx = k == 0 ? 0.119F : -0.119F, lc = cosD(o.leg[k]), ls = sinD(o.leg[k]);
                float la = -(ry * lc + rz * ls), lp = ry * ls - rz * lc;
                if (la > 0.02F && la < LEG - 0.02F && Math.abs(lp) < 0.23F && Math.abs(px - lx) < 0.23F) return true;
            }
        }
        return false;
    }

    private static float footX(RisePose.Out o, int k, float splay) {
        float lx = k == 0 ? 0.119F : -0.119F, be = rad(o.leg[k]), sp = rad(splay);
        return lx - LEG * Mth.sin(be) * Mth.sin(sp);
    }

    /** An arm that lies in the body is turned out of it a few degrees at a time; legs are kept from crossing each other. */
    private static void clearLimbs(RisePose.Out o) {
        for (int i = 0; i < 2; i++) {
            for (int it = 0; it < 14 && armInBody(o, i, o.armRoll[i]); it++) {
                boolean plus = !armInBody(o, i, o.armRoll[i] + 4.0F);
                boolean minus = !armInBody(o, i, o.armRoll[i] - 4.0F);
                if (plus && !minus) o.armRoll[i] += 4.0F;
                else if (minus && !plus) o.armRoll[i] -= 4.0F;
                else o.armRoll[i] += (i == 0 ? 4.0F : -4.0F);   // both or neither help: out to its own side
            }
        }
        for (int k = 0; k < 2; k++) {
            float sgn = k == 0 ? 1.0F : -1.0F;              // the right leg's foot stays on the right (x > 0.02), the left one on the left
            for (int it = 0; it < 20 && sgn * footX(o, k, o.legSplay[k]) < 0.02F; it++) {
                float up = sgn * footX(o, k, o.legSplay[k] + 3.0F), dn = sgn * footX(o, k, o.legSplay[k] - 3.0F);
                o.legSplay[k] += up >= dn ? 3.0F : -3.0F;
            }
        }
    }

    /** An arm that points down into the floor is lifted until its tip is on the floor beside the body. */
    private static float armAboveFloor(float beta, float sy) {
        if (sy - ARM * cosD(beta) - 0.125F * Math.abs(sinD(beta)) >= 0.01F) return beta;
        float lim = (sy - 0.02F) / ARM;
        if (lim >= 1.0F) return beta;
        float bmin = (float) Math.toDegrees(Math.acos(Math.max(-1.0F, lim)));
        return beta >= 0.0F ? Math.max(beta, bmin) : Math.min(beta, -bmin);
    }

    private static float c01Signed(float u) { return Mth.clamp(u, -1.0F, 1.0F); }
}
