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
    public static synchronized Plan plan(boolean front, float roll, int seed) {
        float r = Mth.clamp(roll, -90.0F, 90.0F);
        long key = (((long) seed) << 16) ^ ((long) (Math.round(r) + 128) << 1) ^ (front ? 1L : 0L);
        Plan p = CACHE.get(key);
        if (p == null) {
            p = simulate(front, r, seed);
            CACHE.put(key, p);
        }
        return p;
    }

    public static RisePose.Out pose(boolean front, float roll, int seed, float t) {
        RisePose.Out[] f = plan(front, roll, seed).frames;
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

    private static Plan simulate(boolean front, float roll0, int seed) {
        Random rng = new Random(seed * 0x9E3779B97F4A7C15L ^ (front ? 0x51ED27L : 0x2B7A3L));
        final float tempo = 0.85F + rng.nextFloat() * 0.35F;                 // how strong this zombie is
        final int delay = 8 + rng.nextInt(26);                                // it lies stunned for a moment first
        final float handOff = (rng.nextFloat() - 0.5F) * 0.3F;                // where its hands land
        final float footIn = 0.5F + rng.nextFloat() * 0.3F;                   // how much it pulls the feet in before the hips rise
        final float lean = (rng.nextFloat() - 0.5F) * 14.0F;                  // a bit more or less forward lean on the way up
        final float sway = 0.6F + rng.nextFloat() * 0.8F;
        final float phase = rng.nextFloat() * 6.0F;
        final int nSlip = rng.nextInt(3);                                     // it may lose its grip and drop back
        float[] slipAt = new float[nSlip];
        boolean[] slipDone = new boolean[nSlip];
        for (int k = 0; k < nSlip; k++) slipAt[k] = 0.22F + rng.nextFloat() * 0.5F;

        final float th0 = front ? -90.0F : 90.0F;
        float thF = th0, alF = th0, phi = roll0;
        float ez = front ? -SHOULDER + handOff : 0.28F + 0.22F * rng.nextFloat();   // where the hands are planted (z)
        float prevSz = front ? -SHOULDER : SHOULDER;
        float s = 0.0F, slip = 0.0F, margin = 1.0F;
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

            // 2. targets of this strategy for the progress s
            float a, b, c, d, thP, alP, zf;
            float leanTerm = lean * Mth.sin(Mth.PI * c01((s - 0.3F) / 0.5F)) * 0.5F;
            if (front) {
                a = sm(s / 0.34F); b = sm((s - 0.20F) / 0.34F); c = sm((s - 0.52F) / 0.28F); d = sm((s - 0.80F) / 0.20F);
                thP = -90.0F + 34.0F * a + 28.0F * c + 28.0F * d + leanTerm;
                alP = -90.0F + 55.0F * b + 25.0F * c + 10.0F * d;
                zf = 0.75F * (1.0F - footIn * b - (1.0F - footIn) * c);
            } else {
                a = sm(s / 0.38F); b = sm((s - 0.30F) / 0.32F); c = sm((s - 0.62F) / 0.26F); d = sm((s - 0.84F) / 0.16F);
                thP = 90.0F - 76.0F * a - 52.0F * b + 28.0F * c + 10.0F * d + leanTerm;
                alP = 90.0F - 70.0F * b - 20.0F * c;
                zf = -0.75F * (1.0F - footIn * b - (1.0F - footIn) * c);
            }
            float w = 1.0F - sm((s - (front ? 0.78F : 0.80F)) / 0.16F);       // 1 = hands on the floor, 0 = free

            // 3. legs: feet planted at zf, the hips follow from them
            alF = approach(alF, alP, 3.0F);
            float hz = zf + LEG * sinD(alF);
            float hyLegs = LEG * cosD(alF) + 0.125F * Math.abs(sinD(alF));

            // 4. torso: as far as planned, but the arms must reach the planted hands
            float cand = approach(thF, thP, 3.2F);
            float lim = cand;
            if (w > 0.4F) {
                float lo = Math.min(cand, th0), hi = Math.max(cand, th0);
                boolean found = false;
                for (float th = cand; front ? th >= th0 : th <= th0; th += front ? -1.0F : 1.0F) {
                    float hy = Math.max(hyLegs, torsoFloor(th));
                    float sy = hy + SHOULDER * cosD(th), sz = hz + SHOULDER * sinD(th);
                    float dist = (float) Math.hypot(sy - 0.06F, sz - ez);
                    if (dist <= ARM * 0.97F) { lim = th; found = true; break; }
                }
                if (!found) lim = th0;
            }
            thF = approach(thF, lim, 3.5F);
            float hy = Math.max(hyLegs, torsoFloor(thF));
            float lag = Math.abs(lim - thP);                                    // how much the arms hold the torso back

            RisePose.Out o = new RisePose.Out();
            o.hipY = hy;
            o.hipZ = hz;
            o.torso = thF;
            RisePose.chain(o);
            hist[t] = thF;

            // 5. hands: planted (solved to reach), scooting when the shoulders move away, freed when it stands
            float sz = (o.shoulderZ[0] + o.shoulderZ[1]) * 0.5F;
            float dzs = sz - ez;
            if (w > 0.4F && Math.abs(dzs) > 0.45F) ez += (dzs - Math.signum(dzs) * 0.45F) * 0.4F;
            for (int i = 0; i < 2; i++) {
                float side = i == 0 ? 1.0F : -1.0F;
                float ik = reach(o.shoulderY[i], o.shoulderZ[i], 0.06F, ez + side * 0.03F);
                float free = 80.0F + 7.0F * sway * Mth.sin(0.33F * t + i * 2.1F + phase) * (1.0F - d);
                o.arm[i] = Mth.lerp(w, free, ik);
                o.armSplay[i] = side * (5.0F + 4.0F * Mth.sin(0.2F * t + phase + i)) * (1.0F - d);
                o.armRoll[i] = side * 3.0F * Mth.sin(0.27F * t + i * 1.7F) * (1.0F - d);
                o.leg[i] = alF + side * 1.8F * Mth.sin(0.21F * t + phase) * (1.0F - c);
                o.legSplay[i] = side * (7.0F + 4.0F * Mth.sin(0.15F * t + phase)) * (1.0F - c01((s - 0.45F) / 0.4F));
            }

            // 6. head: follows the torso a few ticks late and hangs, never into the floor
            float lagged = hist[Math.max(0, t - 7)];
            float droop = (front ? -1.0F : 1.0F) * 26.0F * (1.0F - sm((s - 0.5F) / 0.35F));
            o.head = Mth.lerp(c01(d), RisePose.headClamp(lagged + droop, o.neckY), 0.0F);
            o.headYaw = 6.0F * Mth.sin(0.19F * t + phase) * (1.0F - d);
            o.headRoll = 5.0F * Mth.sin(0.23F * t + phase * 0.7F) * (1.0F - d);
            o.roll = phi;
            frames.add(o);

            // 7. balance: is the centre of mass over the support (feet, and the hands while they are planted)?
            float zc = 0.4F * (hz + 0.375F * sinD(thF)) + 0.3F * (hz - 0.375F * sinD(alF))
                    + 0.1F * (o.neckZ + 0.25F * sinD(o.head)) + 0.2F * (sz - 0.375F * sinD(o.arm[0]));
            if (hy < 0.28F) {
                margin = 1.0F;                                                  // lying on the floor: fully supported
            } else {
                float lo = zf, hi = zf;
                if (w > 0.5F) { lo = Math.min(lo, ez); hi = Math.max(hi, ez); }
                margin = Math.min(zc - (lo - 0.10F), (hi + 0.10F) - zc);
            }

            // 8. effort: progress advances unless it is rolling / stunned, slows when unbalanced or held back by its arms,
            //    and drops back when it slips
            float gate = Mth.clamp(0.35F + 0.65F * c01(margin / 0.10F), 0.35F, 1.0F);
            float held = 1.0F - 0.8F * c01((lag - 8.0F) / 30.0F);
            float rate = (!rolling && t >= delay) ? tempo * 0.0072F * gate * held : 0.0F;
            for (int k = 0; k < nSlip; k++) {
                if (!slipDone[k] && s >= slipAt[k]) { slipDone[k] = true; slip = 16.0F; }
            }
            if (slip > 0.0F) { s -= 0.0055F; slip -= 1.0F; rate *= 0.3F; }
            if (margin < -0.12F) s -= 0.004F;                                   // toppling: it slides back
            s = c01(s + rate);

            if (s >= 1.0F && Math.abs(thF) < 0.3F && Math.abs(alF) < 0.3F && Math.abs(phi) < 0.1F) {
                if (++hold > 12) break;
            }
            prevSz = sz;
        }
        return new Plan(frames.toArray(new RisePose.Out[0]));
    }
}
