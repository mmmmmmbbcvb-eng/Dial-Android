package com.my.dial;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Home title with each "Dial" in it set as the mark's own word: Tiny5 LCD, in capitals, in
 * the accent colour, sized up (1.24em) so its capitals stand as tall as Metropolis's beside it.
 */
public final class HomeTitle {
    private HomeTitle() { }

    private static final Pattern DIAL = Pattern.compile("\\bdial\\b", Pattern.CASE_INSENSITIVE);

    private static class FontSpan extends MetricAffectingSpan {
        private final Typeface face;
        FontSpan(Typeface t) { face = t; }
        @Override public void updateMeasureState(TextPaint p) { p.setTypeface(face); }
        @Override public void updateDrawState(TextPaint p) { p.setTypeface(face); }
    }

    private static Typeface metropolisFace;

    public static synchronized Typeface metropolisOrNull() { return metropolisFace; }

    public static synchronized Typeface metropolis(Context c) {
        if (metropolisFace != null) return metropolisFace;
        try { metropolisFace = Typeface.createFromAsset(c.getAssets(), "fonts/metropolis_extrabold.ttf"); }
        catch (Throwable t) { return Typeface.create("sans-serif-medium", Typeface.BOLD); }
        Fonts.keep(metropolisFace);
        return metropolisFace;
    }

    public static CharSequence format(Context c, String title, int dialColor) {
        if (title == null) return "";
        Matcher m = DIAL.matcher(title);
        Typeface tiny;
        try { tiny = Typeface.createFromAsset(c.getAssets(), "fonts/tiny5_lcd_regular.ttf"); }
        catch (Throwable t) { return title; }
        SpannableStringBuilder out = new SpannableStringBuilder();
        int at = 0;
        while (m.find()) {
            out.append(title.substring(at, m.start()));
            int s = out.length();
            out.append(m.group().toUpperCase());
            int e = out.length();
            out.setSpan(new FontSpan(tiny), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new RelativeSizeSpan(1.24f), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new ForegroundColorSpan(dialColor), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            at = m.end();
        }
        out.append(title.substring(at));
        return out;
    }
}
