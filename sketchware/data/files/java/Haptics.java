package com.my.dial;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.View;

import java.lang.reflect.Method;
import java.util.EnumMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Port of the original Dial haptics engine (Haptics.kt + Haptics.android.kt).
 *
 * A screen says what a touch MEANT ({@link Haptic}); this file decides what it
 * feels like. Every pattern is under ~65ms: a haptic that outlasts the finger
 * stops reading as a response and starts reading as the phone ringing.
 *
 * Three tiers, picked once per process from what the motor can do:
 *  1. Composition (API 30+, primitives supported): real rhythmic haptics.
 *  2. Waveform with amplitudes (API 26+, amplitude control): same rhythm as
 *     on-pulses of varying strength.
 *  3. Plain waveform: timing only, pulses stretched so an ERM motor can be felt,
 *     and a three-beat pattern is cut to its outer two beats.
 *
 * Usage: Haptics.play(view, Haptics.Haptic.SELECT);
 */
public final class Haptics {

    private Haptics() {}

    /** What a touch meant. */
    public enum Haptic {
        /** Lightest single beat, for something repeating while a finger is down (drag crossing a boundary). */
        TICK,
        /** Firm notch for steps a finger counts off slowly (every 2% of a scrub, each square on a pull). */
        BUMP,
        /** A tile sinking under the finger: soft and low, a click going in. */
        PRESS_IN,
        /** The same tile springing back out as it opens: the firmer click out. */
        PRESS_OUT,
        /** A plain button press with no state behind it. */
        TAP,
        /** A discrete choice landing: a tab, a filter pill, the end of a scrub. */
        SELECT,
        /** Switching something on: a light lead-in rising into a firm beat. */
        TOGGLE_ON,
        /** Switching it off: the same pair mirrored, so it falls away. */
        TOGGLE_OFF,
        /** Forward through the queue: an accelerating triplet. */
        SKIP_NEXT,
        /** Backward: SKIP_NEXT reversed. */
        SKIP_PREVIOUS,
        /** Playback starting: swells into the beat that lands. */
        RESUME,
        /** Playback stopping: lands first, then releases. */
        PAUSE,
        /** Something growing to fill the screen, e.g. the mini player opening. */
        EXPAND
    }

    // ---- the app's own "disable haptics" switch ---------------------------------------------

    private static final String PREF_FILE = "dial";
    private static final String PREF_KEY = "haptics_off";

    private static volatile boolean gateLoaded = false;
    private static volatile boolean gateEnabled = true;

    /** True while haptics are allowed by the app's own switch. */
    public static boolean isEnabled(Context c) {
        loadGate(c);
        return gateEnabled;
    }

    /** The app's "Disable haptics" switch (persisted). */
    public static void setEnabled(Context c, boolean on) {
        gateEnabled = on;
        gateLoaded = true;
        try {
            c.getApplicationContext().getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF_KEY, !on).apply();
        } catch (Exception ignored) {
        }
    }

    private static void loadGate(Context c) {
        if (gateLoaded) return;
        try {
            SharedPreferences sp = c.getApplicationContext().getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
            gateEnabled = !sp.getBoolean(PREF_KEY, false);
        } catch (Exception ignored) {
        }
        gateLoaded = true;
    }

    // ---- entry points ---------------------------------------------------------------------------

    public static void play(View v, Haptic h) {
        if (v == null) return;
        play(v.getContext(), h);
    }

    public static void play(Context c, Haptic h) {
        if (c == null || h == null) return;
        Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        loadGate(app);
        if (!gateEnabled) return;
        Device d = Device.of(app);
        if (d != null) d.play(h);
    }

    // ---- the rhythms -----------------------------------------------------------------------------

    /** The three genuinely short primitives. Longer ones (rise, fall, thud, spin) run 80-500ms. */
    private enum Kind {
        // pulseMs: rough length of the primitive; amplitude: nominal strength before scale.
        TICK(8, 110),
        LOW_TICK(10, 95),
        CLICK(14, 210);

        final long pulseMs;
        final int amplitude;

        Kind(long pulseMs, int amplitude) {
            this.pulseMs = pulseMs;
            this.amplitude = amplitude;
        }
    }

    /** One beat: which primitive, how hard (scale), and the wait after the previous beat. */
    private static final class Beat {
        final Kind kind;
        final float scale;
        final int gapMs;

        Beat(Kind kind, float scale, int gapMs) {
            this.kind = kind;
            this.scale = scale;
            this.gapMs = gapMs;
        }
    }

    private static Beat b(Kind k, float s, int g) {
        return new Beat(k, s, g);
    }

    private static Beat[] rhythmOf(Haptic h) {
        switch (h) {
            case TICK:
                return new Beat[]{b(Kind.TICK, 0.35f, 0)};
            case BUMP:
                return new Beat[]{b(Kind.CLICK, 0.65f, 0)};
            case PRESS_IN:
                return new Beat[]{b(Kind.LOW_TICK, 0.5f, 0)};
            case PRESS_OUT:
                return new Beat[]{b(Kind.CLICK, 0.7f, 0)};
            case TAP:
                return new Beat[]{b(Kind.CLICK, 0.5f, 0)};
            case SELECT:
                return new Beat[]{b(Kind.TICK, 0.4f, 0), b(Kind.CLICK, 0.75f, 18)};
            case TOGGLE_ON:
                return new Beat[]{b(Kind.TICK, 0.4f, 0), b(Kind.CLICK, 0.9f, 14)};
            case TOGGLE_OFF:
                return new Beat[]{b(Kind.CLICK, 0.75f, 0), b(Kind.TICK, 0.3f, 14)};
            case SKIP_NEXT:
                return new Beat[]{b(Kind.TICK, 0.4f, 0), b(Kind.TICK, 0.55f, 16), b(Kind.CLICK, 0.7f, 16)};
            case SKIP_PREVIOUS:
                return new Beat[]{b(Kind.CLICK, 0.7f, 0), b(Kind.TICK, 0.55f, 16), b(Kind.TICK, 0.4f, 16)};
            case RESUME:
                return new Beat[]{b(Kind.LOW_TICK, 0.5f, 0), b(Kind.CLICK, 0.85f, 22)};
            case PAUSE:
                return new Beat[]{b(Kind.CLICK, 0.85f, 0), b(Kind.LOW_TICK, 0.4f, 22)};
            case EXPAND:
            default:
                return new Beat[]{b(Kind.TICK, 0.3f, 0), b(Kind.TICK, 0.45f, 12), b(Kind.CLICK, 0.6f, 12)};
        }
    }

    // ---- the motor ---------------------------------------------------------------------------------

    private static final class Device {
        private final Vibrator vibrator;
        private final boolean canCompose;
        private final boolean canScaleAmplitude;
        private final AtomicBoolean systemEnabled;
        private final EnumMap<Haptic, VibrationEffect> compiled = new EnumMap<Haptic, VibrationEffect>(Haptic.class);

        private Device(Vibrator vibrator, boolean canCompose, boolean canScaleAmplitude, AtomicBoolean systemEnabled) {
            this.vibrator = vibrator;
            this.canCompose = canCompose;
            this.canScaleAmplitude = canScaleAmplitude;
            this.systemEnabled = systemEnabled;
        }

        private static volatile Device instance;
        private static volatile boolean probed = false;

        /** Null on a phone with no vibrator at all; not worth re-checking on every tap. */
        static Device of(Context app) {
            Device i = instance;
            if (i != null) return i;
            synchronized (Device.class) {
                if (probed) return instance;
                probed = true;
                try {
                    instance = probe(app);
                } catch (Throwable t) {
                    instance = null;
                }
                return instance;
            }
        }

        private static Device probe(Context app) {
            Vibrator vib;
            if (Build.VERSION.SDK_INT >= 31) {
                // VibratorManager by name + reflection, so this builds against any android.jar.
                vib = null;
                try {
                    Object vm = app.getSystemService("vibrator_manager");
                    if (vm != null) vib = (Vibrator) vm.getClass().getMethod("getDefaultVibrator").invoke(vm);
                } catch (Throwable t) {
                    vib = null;
                }
                if (vib == null) vib = (Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE);
            } else {
                vib = (Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vib == null || !vib.hasVibrator()) return null;

            // Claiming API 30 is not enough: plenty of phones on 30+ have an ERM motor with no
            // primitives, and asking for a composition there produces silence, not a fallback.
            boolean compose = Build.VERSION.SDK_INT >= 30 && Prim.supportedBy(vib);
            boolean amp = Build.VERSION.SDK_INT >= 26 && vib.hasAmplitudeControl();
            return new Device(vib, compose, amp, systemWatcher(app));
        }

        /**
         * Reads Settings.System once and then only when it changes, instead of a binder call on
         * every tap. This is what the Settings app writes for "Touch feedback".
         */
        @SuppressWarnings("deprecation")
        private static AtomicBoolean systemWatcher(final Context app) {
            final android.content.ContentResolver resolver = app.getContentResolver();
            final AtomicBoolean enabled = new AtomicBoolean(readSystem(resolver));
            try {
                resolver.registerContentObserver(
                        Settings.System.getUriFor(Settings.System.HAPTIC_FEEDBACK_ENABLED), false,
                        new ContentObserver((android.os.Handler) null) {
                            @Override public void onChange(boolean selfChange) {
                                enabled.set(readSystem(resolver));
                            }
                        });
            } catch (Throwable ignored) {
            }
            return enabled;
        }

        @SuppressWarnings("deprecation")
        private static boolean readSystem(android.content.ContentResolver r) {
            try {
                return Settings.System.getInt(r, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0;
            } catch (Throwable t) {
                return true;
            }
        }

        void play(Haptic h) {
            // The system-wide touch-feedback switch is the user's answer to this whole feature,
            // and going through Vibrator rather than the View means nothing else checks it.
            if (!systemEnabled.get()) return;
            VibrationEffect effect;
            synchronized (compiled) {
                effect = compiled.get(h);
                if (effect == null) {
                    effect = compile(rhythmOf(h));
                    if (effect != null) compiled.put(h, effect);
                }
            }
            if (effect == null) return;
            try {
                if (Build.VERSION.SDK_INT >= 33 && Touch.send(vibrator, effect)) return;
                legacy(effect);
            } catch (Throwable ignored) {
            }
        }

        @SuppressWarnings("deprecation")
        private void legacy(VibrationEffect effect) {
            vibrator.vibrate(effect, LEGACY.get());
        }

        private VibrationEffect compile(Beat[] beats) {
            try {
                if (canCompose && Build.VERSION.SDK_INT >= 30) return Prim.compose(beats);
                if (canScaleAmplitude) return waveform(beats, false);
                return waveform(outerTwo(beats), true);
            } catch (Throwable t) {
                return null;
            }
        }

        /** Timings and amplitudes alternate gap / pulse, so a beat adds two entries. */
        private static VibrationEffect waveform(Beat[] beats, boolean coarse) {
            long[] timings = new long[beats.length * 2];
            int[] amps = new int[beats.length * 2];
            for (int i = 0; i < beats.length; i++) {
                Beat beat = beats[i];
                long gap = beat.gapMs;
                if (coarse) gap = Math.max(gap, i == 0 ? 0 : 20);
                timings[i * 2] = gap;
                timings[i * 2 + 1] = coarse ? coarsePulseMs(beat) : beat.kind.pulseMs;
                amps[i * 2] = 0;
                amps[i * 2 + 1] = Math.max(1, Math.min(255, (int) (beat.kind.amplitude * beat.scale)));
            }
            // One volume only (coarse): the amplitude array would be a lie.
            return coarse
                    ? VibrationEffect.createWaveform(timings, -1)
                    : VibrationEffect.createWaveform(timings, amps, -1);
        }

        /** An ERM motor needs ~20ms just to spin up, so primitive-length pulses would land as nothing. */
        private static long coarsePulseMs(Beat beat) {
            long v = (long) (beat.kind.pulseMs * 2.5f * (0.6f + 0.4f * beat.scale));
            return Math.max(18, Math.min(40, v));
        }

        private static Beat[] outerTwo(Beat[] beats) {
            if (beats.length <= 2) return beats;
            return new Beat[]{beats[0], beats[beats.length - 1]};
        }

        private static final ThreadLocalLegacy LEGACY = new ThreadLocalLegacy();

        private static final class ThreadLocalLegacy {
            private volatile AudioAttributes attrs;

            AudioAttributes get() {
                AudioAttributes a = attrs;
                if (a == null) {
                    a = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build();
                    attrs = a;
                }
                return a;
            }
        }
    }

    /**
     * Everything that touches VibrationEffect.Composition, in a class of its own so that class,
     * which does not exist below API 30, is only ever loaded on a device that has it.
     * Constants are literals so this builds against any android.jar.
     */
    private static final class Prim {
        static final int P_CLICK = 1;      // PRIMITIVE_CLICK  (API 30)
        static final int P_TICK = 7;       // PRIMITIVE_TICK   (API 30)
        static final int P_LOW_TICK = 8;   // PRIMITIVE_LOW_TICK (API 31)

        static boolean supportedBy(Vibrator v) {
            try {
                return v.areAllPrimitivesSupported(P_TICK, P_CLICK);
            } catch (Throwable t) {
                return false;
            }
        }

        static VibrationEffect compose(Beat[] beats) {
            VibrationEffect.Composition c = VibrationEffect.startComposition();
            for (int i = 0; i < beats.length; i++) {
                Beat beat = beats[i];
                c = c.addPrimitive(primitive(beat.kind), beat.scale, beat.gapMs);
            }
            return c.compose();
        }

        private static int primitive(Kind k) {
            switch (k) {
                case CLICK:
                    return P_CLICK;
                case LOW_TICK:
                    // LOW_TICK only became public API in 31; below that a plain tick is the nearest thing.
                    return Build.VERSION.SDK_INT >= 31 ? P_LOW_TICK : P_TICK;
                case TICK:
                default:
                    return P_TICK;
            }
        }
    }

    /**
     * Tells the platform this buzz is touch feedback (VibrationAttributes.USAGE_TOUCH, API 33), so the
     * system can scale or mute it alongside every other tap. Reflection keeps this compiling on an
     * android.jar older than 33; on any failure the caller falls back to the legacy attributes.
     */
    private static final class Touch {
        private static boolean tried = false;
        private static Object attributes;
        private static Method vibrate;

        static synchronized boolean send(Vibrator v, VibrationEffect e) {
            if (!tried) {
                tried = true;
                try {
                    Class<?> attrCls = Class.forName("android.os.VibrationAttributes");
                    Class<?> builderCls = Class.forName("android.os.VibrationAttributes$Builder");
                    Object builder = builderCls.getConstructor().newInstance();
                    builderCls.getMethod("setUsage", int.class).invoke(builder, 0x12); // USAGE_TOUCH
                    attributes = builderCls.getMethod("build").invoke(builder);
                    vibrate = Vibrator.class.getMethod("vibrate", VibrationEffect.class, attrCls);
                } catch (Throwable t) {
                    attributes = null;
                    vibrate = null;
                }
            }
            if (attributes == null || vibrate == null) return false;
            try {
                vibrate.invoke(v, e, attributes);
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    }
}
