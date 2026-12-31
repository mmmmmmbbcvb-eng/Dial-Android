package com.my.dial;

import android.view.Choreographer;

import java.util.ArrayList;

/**
 * The glass selection pill's physics, ported from Dial's GlassPillMotion.kt.
 *
 * A tap lifts the pill at once: it inflates past the bar on two under-damped springs (one per
 * axis) so it overshoots and rebounds, and stays up for the whole journey. The travel is its own
 * spring. Only once the pill has landed is the lift released, so it deflates where it stands,
 * dipping a little under its resting size. A drag is the same lift held open by a finger.
 *
 * The pill's drawn position is sampled every frame and differentiated twice: it stretches wide and
 * flat as it launches, squashes narrow and tall as it brakes. The glass is a third, much faster
 * spring, and is shed (glassPresence) from the landing. Once nothing is left to see, isFlat flips
 * and the plain pill takes over.
 *
 * Positions are in tab steps: 0 is the first tab, 1 the second.
 */
public final class GlassPillMotion implements Choreographer.FrameCallback {
    public interface Host { void onPillFrame(); }

    /** Where the pill is drawn, in tab steps. */
    public float position;
    /** Width lift: 0 at rest, 1 at the raised size; overshoots both. */
    public float liftX;
    /** Height lift. */
    public float liftY;
    /** How much of the material is on, 0..1. */
    public float material;
    /** Acceleration squash: width scales by 1 + this, height by 1 - this. */
    public float deviation;
    /** How much of the pill still reads as glass: 1 lifted, 0 flat. */
    public float glassPresence;
    /** True when there is nothing left but a flat fill at rest size. */
    public boolean isFlat = true;
    /** One tab step in dp (the squash model samples travel in dp). */
    public float stepDp;
    /** "Reduce animation": every move lands at once with no lift. */
    public boolean reduceMotion;

    /** Either this pill was told to, or the "Reduce animation" setting is on right now. */
    private boolean reduced() { return reduceMotion || AppSettings.reduceNow; }

    private final Host host;
    private int index;

    private final double[] travel = new double[2];      // pos, vel
    private double travelTarget, travelFrom;
    private boolean travelActive;

    private boolean lifted;
    private final double[] liftXs = new double[2];
    private final double[] liftYs = new double[2];
    private final double[] liftM = new double[2];

    private boolean dragging;
    private double dragTarget, dragFollow;

    private double travelSign, travelSignEased;
    private double handover = 1.0;
    private double squash;
    private final SquashModel squashModel = new SquashModel();

    private boolean running;
    private long lastNanos = -1L;

    private static final double TRAVEL_STIFFNESS = 280.0;
    private static final double TRAVEL_DAMPING = 31.4;
    private static final double LIFT_STIFFNESS = 250.0;
    private static final double LIFT_DAMPING_X = 19.0;
    private static final double LIFT_DAMPING_Y = 22.1;
    private static final double MATERIAL_STIFFNESS = 1000.0;
    private static final double MATERIAL_DAMPING = 63.3;
    private static final double HANDOVER_START = 0.92;
    private static final double HANDOVER_TAU = 0.09;
    private static final double GLASS_RETURN_TAU = 0.05;
    private static final double FOLLOW_TAU = 0.05;
    private static final double SIGN_TAU = 0.25;

    public GlassPillMotion(Host host, int initialIndex) {
        this.host = host;
        this.index = initialIndex;
        travel[0] = initialIndex;
        travelTarget = initialIndex;
        travelFrom = initialIndex;
        position = initialIndex;
    }

    public int getIndex() { return index; }
    public boolean isDragging() { return dragging; }
    /** Where a held pill is being asked to go, in tab steps. */
    public float getDragTarget() { return (float) dragTarget; }

    /** A tab was chosen: travel there, lifted. Re-choosing the current tab is a no-op. */
    public void animateTo(int next) {
        if (next == index) return;
        if (reduced()) { snapTo(next); return; }
        index = next;
        travelActive = true;
        lifted = true;
        travelFrom = travel[0];
        travelTarget = next;
        travelSign = signOf(travelTarget - travelFrom);
        isFlat = false;
        start();
    }

    /** Place the pill on target at rest, with no travel and no lift. */
    public void snapTo(int target) {
        index = target;
        travel[0] = target; travel[1] = 0.0;
        travelTarget = target;
        travelFrom = target;
        travelActive = false;
        dragging = false;
        lifted = false;
        liftXs[0] = 0.0; liftXs[1] = 0.0;
        liftYs[0] = 0.0; liftYs[1] = 0.0;
        liftM[0] = 0.0; liftM[1] = 0.0;
        handover = 1.0;
        squash = 0.0;
        squashModel.stop();
        travelSign = 0.0;
        travelSignEased = 0.0;
        publish();
        isFlat = true;
        host.onPillFrame();
    }

    /** A finger has picked the pill up where it stands. */
    public void startDrag() {
        dragging = true;
        travelActive = false;
        lifted = !reduced();
        travelSign = 0.0;
        dragFollow = travel[0];
        dragTarget = travel[0];
        travel[1] = 0.0;
        isFlat = false;
        start();
    }

    /** The finger is over this many tab steps. */
    public void dragTo(float pos) {
        if (dragging && !Float.isNaN(pos) && !Float.isInfinite(pos)) dragTarget = pos;
    }

    /** The finger let go and the pill settles on next. It stays lifted through the snap. */
    public void release(int next) {
        if (!dragging) return;
        double from = dragFollow;
        dragging = false;
        index = next;
        if (reduced()) { snapTo(next); return; }
        travelActive = true;
        travel[0] = from;
        travel[1] = 0.0;
        travelFrom = from;
        travelTarget = next;
        travelSign = signOf(travelTarget - travelFrom);
        start();
    }

    private void start() {
        if (running) return;
        running = true;
        lastNanos = -1L;
        Choreographer.getInstance().postFrameCallback(this);
    }

    /** Stops the frame loop (call when the owning view goes away). */
    public void stop() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override public void doFrame(long frameTimeNanos) {
        if (!running) return;
        double dt = lastNanos < 0 ? 0.0 : (frameTimeNanos - lastNanos) / 1e9;
        if (dt > 0.1) dt = 0.1;
        lastNanos = frameTimeNanos;
        boolean again = tick(dt, frameTimeNanos / 1e9);
        host.onPillFrame();
        if (again && running) Choreographer.getInstance().postFrameCallback(this);
        else running = false;
    }

    /** One frame of everything. False once all of it has settled. */
    private boolean tick(double dt, double now) {
        // 1) Travel.
        boolean travelSettled = true;
        if (travelActive) {
            spring(travel, travelTarget, dt, TRAVEL_STIFFNESS, TRAVEL_DAMPING);
            travelSettled = Math.abs(travel[0] - travelTarget) < 0.003 && Math.abs(travel[1]) < 0.05;
            if (travelSettled) { travel[0] = travelTarget; travel[1] = 0.0; }
        }

        // 2) Under a finger, chase it smoothly.
        if (dragging) {
            if (reduced()) dragFollow += dragTarget - dragFollow;
            else dragFollow += (dragTarget - dragFollow) * (1 - Math.exp(-dt / FOLLOW_TAU));
        }

        // 3) The lift, held for the journey and released on landing.
        if (!dragging && (travelSettled || travelProgress() >= HANDOVER_START)) lifted = false;
        double liftTarget = lifted ? 1.0 : 0.0;
        stepLift(liftXs, liftTarget, dt, LIFT_STIFFNESS, LIFT_DAMPING_X);
        stepLift(liftYs, liftTarget, dt, LIFT_STIFFNESS, LIFT_DAMPING_Y);
        stepLift(liftM, liftTarget, dt, MATERIAL_STIFFNESS, MATERIAL_DAMPING);
        boolean liftSettled = !lifted && liftXs[0] == 0.0 && liftYs[0] == 0.0 && liftM[0] == 0.0;

        // 4) The deflation outlives the spring that carried the pill there.
        if (travelActive && travelSettled && liftSettled && !dragging) travelActive = false;

        // 5) Sample the pill where it is drawn this frame.
        double frac = dragging ? dragFollow : travel[0];
        if (stepDp > 0f) {
            if (!squashModel.tracking) squashModel.start();
            squash = squashModel.track(frac * stepDp, now, dt);
            if (travelSignEased == 0.0) {
                travelSignEased = travelSign;
            } else if (travelSignEased != travelSign) {
                travelSignEased += (travelSign - travelSignEased) * (1 - Math.exp(-dt / SIGN_TAU));
                if (Math.abs(travelSign - travelSignEased) < 0.01) travelSignEased = travelSign;
            }
            double key = travelSignEased;
            if (key != 0.0) squash = squash * (1 - Math.abs(key)) - key * Math.abs(squash);
        }

        // 6) The hand-off rides the same landing as the deflation.
        double handoverTarget = lifted ? 0.0 : 1.0;
        double tau = handoverTarget > handover ? HANDOVER_TAU : GLASS_RETURN_TAU;
        handover += (handoverTarget - handover) * (1 - Math.exp(-dt / tau));
        if (Math.abs(handoverTarget - handover) < 0.002) handover = handoverTarget;

        boolean settled = !travelActive && !dragging && liftSettled && Math.abs(squash) < 0.0005 && handover >= 1.0;
        if (settled) {
            squashModel.stop();
            squash = 0.0;
            travelSign = 0.0;
            travelSignEased = 0.0;
        }
        publish();
        isFlat = settled;
        return !settled;
    }

    private void publish() {
        position = (float) (dragging ? dragFollow : travel[0]);
        liftX = (float) liftXs[0];
        liftY = (float) liftYs[0];
        material = (float) Math.max(0.0, Math.min(1.0, liftM[0]));
        deviation = (float) squash;
        glassPresence = (float) Math.max(0.0, Math.min(1.0, 1 - handover));
    }

    private double travelProgress() {
        double span = Math.abs(travelTarget - travelFrom);
        if (span < 1e-6) return 1.0;
        return Math.max(0.0, Math.min(1.0, 1 - Math.abs(travelTarget - travel[0]) / span));
    }

    private static double signOf(double span) {
        return Math.abs(span) < 1e-6 ? 0.0 : Math.signum(span);
    }

    /** Live width for a pill whose rest and lifted widths are given. */
    public float liveWidth(float restW, float liftedW) { return (restW + (liftedW - restW) * liftX) * (1f + deviation); }
    /** Live height for a pill whose rest and lifted heights are given. */
    public float liveHeight(float restH, float liftedH) { return (restH + (liftedH - restH) * liftY) * (1f - deviation); }

    /** Semi-implicit Euler in 1/240 s substeps, so a long frame cannot blow it up. */
    private static void spring(double[] s, double target, double dt, double stiffness, double damping) {
        double t = dt;
        double px = s[0], pv = s[1];
        while (t > 0) {
            double step = t > 1.0 / 240.0 ? 1.0 / 240.0 : t;
            double accel = -stiffness * (px - target) - damping * pv;
            pv += accel * step;
            px += pv * step;
            t -= step;
        }
        s[0] = px; s[1] = pv;
    }

    /** A spring step snapped to its target once it has nothing left to say. */
    private static void stepLift(double[] s, double target, double dt, double stiffness, double damping) {
        spring(s, target, dt, stiffness, damping);
        if (Math.abs(s[0] - target) < 0.0008 && Math.abs(s[1]) < 0.01) { s[0] = target; s[1] = 0.0; }
    }

    /**
     * Acceleration to deformation: the pill's position over a short window, differentiated twice and
     * averaged, scaled and clamped, then eased so a single noisy frame cannot flick it.
     */
    private static final class SquashModel {
        private static final double SAMPLE_WINDOW = 0.3;
        private static final double SENSITIVITY = 0.00007;
        private static final double MAX_DEFORMATION = 0.12;
        private static final double RESPONSE_TIME = 0.18;

        private final ArrayList<double[]> history = new ArrayList<double[]>();
        boolean tracking;
        private double value;

        void start() { history.clear(); value = 0.0; tracking = true; }
        void stop() { tracking = false; history.clear(); value = 0.0; }

        double track(double x, double now, double dt) {
            if (!tracking) return value;
            history.add(new double[]{x, now});
            double cutoff = now - SAMPLE_WINDOW;
            while (!history.isEmpty() && history.get(0)[1] < cutoff) history.remove(0);
            double raw = Math.max(-MAX_DEFORMATION, Math.min(MAX_DEFORMATION, averageAcceleration() * SENSITIVITY));
            double ease = Math.max(0.0, Math.min(1.0, dt / RESPONSE_TIME));
            value += (raw - value) * ease;
            return value;
        }

        private double averageAcceleration() {
            if (history.size() < 3) return 0.0;
            ArrayList<double[]> vel = new ArrayList<double[]>(history.size());
            for (int i = 1; i < history.size(); i++) {
                double dt = history.get(i)[1] - history.get(i - 1)[1];
                if (dt <= 0) continue;
                vel.add(new double[]{(history.get(i)[0] - history.get(i - 1)[0]) / dt,
                        (history.get(i)[1] + history.get(i - 1)[1]) / 2.0});
            }
            if (vel.size() < 2) return 0.0;
            double total = 0.0;
            int count = 0;
            for (int i = 1; i < vel.size(); i++) {
                double dt = vel.get(i)[1] - vel.get(i - 1)[1];
                if (dt <= 0) continue;
                total += (vel.get(i)[0] - vel.get(i - 1)[0]) / dt;
                count++;
            }
            return count == 0 ? 0.0 : total / count;
        }
    }
}
