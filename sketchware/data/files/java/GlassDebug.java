package com.my.dial;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;

/**
 * Diagnostics for the glass pipeline. Each distinct problem is logged (tag DialGlass) and toasted once,
 * and a small on-screen panel shows live counters of what the glass actually did.
 */
final class GlassDebug {
    static final boolean ENABLED = false;
    private static final HashSet<String> SEEN = new HashSet<String>();
    private static int toasts;

    // Page-scene recording (GlassBackdropRegistry)
    static int recOk, recSkipNoSurface, recSkipHidden, recSkipSize, recErr;
    // Glass panes (LiquidGlassSurface)
    static int surfDraw, surfSkipRec, surfSkipHidden, surfSkipNoSrc, surfErr;
    // Selection pill lens (GlassPillView)
    static int lensCalls, lensSkipFlat, lensSkipRec, lensSkipHidden, lensSkipRect, lensDrawn, lensErr;
    static String lastErr = "-";

    private GlassDebug() {}

    static void report(View v, String what, Throwable t) {
        if (!ENABLED) return;
        String msg = what + (t == null ? "" : " :: " + t);
        lastErr = msg;
        if (!SEEN.add(msg)) return;
        Log.e("DialGlass", msg, t);
        if (toasts++ < 6 && v != null) {
            try { Toast.makeText(v.getContext().getApplicationContext(), "DialGlass: " + msg, Toast.LENGTH_LONG).show(); }
            catch (Throwable ignored) { }
        }
    }

    /** A live panel over the activity: counters of what the glass did since launch. */
    static void attachHud(final Activity act) {
        if (!ENABLED) return;
        final ViewGroup content = (ViewGroup) act.findViewById(android.R.id.content);
        if (content == null) return;
        final TextView tv = new TextView(act);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f);
        tv.setTextColor(Color.rgb(120, 255, 140));
        tv.setBackgroundColor(0xB0000000);
        tv.setPadding(8, 4, 8, 4);
        tv.setClickable(false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        lp.topMargin = Math.round(70 * act.getResources().getDisplayMetrics().density);
        content.addView(tv, lp);
        tv.post(new Runnable() {
            @Override public void run() {
                tv.setText("sdk " + android.os.Build.VERSION.SDK_INT
                        + "\nscene rec ok=" + recOk + " noSurf=" + recSkipNoSurface + " hid=" + recSkipHidden + " size=" + recSkipSize + " err=" + recErr
                        + "\nsurf draw=" + surfDraw + " rec=" + surfSkipRec + " hid=" + surfSkipHidden + " noSrc=" + surfSkipNoSrc + " err=" + surfErr
                        + "\nlens calls=" + lensCalls + " flat=" + lensSkipFlat + " rec=" + lensSkipRec + " hid=" + lensSkipHidden + " rect=" + lensSkipRect + " drawn=" + lensDrawn + " err=" + lensErr
                        + "\nlast: " + lastErr);
                tv.postDelayed(this, 400);
            }
        });
    }
}
