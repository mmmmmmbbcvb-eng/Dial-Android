package com.my.dial;

import android.view.animation.Interpolator;

/**
 * The step response of a damped spring (mass 1), the curve Compose's spring() draws.
 * Feed it a ValueAnimator of 0 to 1 and the animated value overshoots 1 and settles on it,
 * as the original Dial's tiles do. [dampingRatio] below 1 bounces, [stiffness] is Compose's
 * (Spring.StiffnessMediumLow = 400, Medium = 1500, Low = 200). [durationMs] is how long the
 * animator that uses it runs: the spring is considered at rest by then.
 */
public class SpringInterpolator implements Interpolator {
    private final double zeta;
    private final double w0;
    private final double wd;
    private final double seconds;

    public SpringInterpolator(float dampingRatio, float stiffness, int durationMs) {
        zeta = dampingRatio;
        w0 = Math.sqrt(stiffness);
        wd = w0 * Math.sqrt(Math.max(1e-6, 1.0 - zeta * zeta));
        seconds = durationMs / 1000.0;
    }

    @Override
    public float getInterpolation(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        double x = t * seconds;
        if (zeta < 1.0) {
            double e = Math.exp(-zeta * w0 * x);
            return (float) (1.0 - e * (Math.cos(wd * x) + (zeta * w0 / wd) * Math.sin(wd * x)));
        }
        double e = Math.exp(-w0 * x);
        return (float) (1.0 - e * (1.0 + w0 * x));
    }

    /** The tile entrance: INTRO_BOUNCE 0.5 on StiffnessMediumLow. */
    public static SpringInterpolator intro() {
        return new SpringInterpolator(0.5f, 400f, 800);
    }

    /** The tile's release after a press: PRESS_BOUNCE 0.45 on StiffnessMediumLow. */
    public static SpringInterpolator release() {
        return new SpringInterpolator(0.45f, 400f, 800);
    }
}
