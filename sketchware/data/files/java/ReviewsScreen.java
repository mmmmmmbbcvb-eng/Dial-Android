package com.my.dial;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;

/** Ratings and reviews of one song, in Dial's glass on black. Shared with Evamu through its server. */
public class ReviewsScreen extends Dialog {
    private final Activity act;
    private final Song song;
    private final SharedPreferences sp;
    private final String key;
    private JSONArray list = new JSONArray();
    private LinearLayout col;
    private int picked;
    private boolean all;
    private String draft = "";
    private boolean byTop, first = true;
    private final java.util.LinkedHashSet<String> tags = new java.util.LinkedHashSet<String>();
    private Bitmap art;
    private ImageView cover;
    /** The whole screen: black, the cover's colour drifting over it, then the list. The reply glass blurs it. */
    private FrameLayout page;
    private AmbientBackdropView glow;
    /** loaded: the server has answered once. fresh: this render is the first one with its answer. */
    private boolean loaded, fresh;
    private static final String[] TAGS = {"Vocals", "Lyrics", "Beat", "Production", "Nostalgic", "Replay"};
    private static final String[] MOODS = {"Tap or slide to rate", "Not for me", "It's okay", "Good", "Loved it", "Masterpiece"};

    public static void open(Activity a, Song s) {
        if (s != null && !a.isFinishing()) new ReviewsScreen(a, s).show();
    }

    private ReviewsScreen(Activity a, Song s) {
        super(a, android.R.style.Theme_Black_NoTitleBar);
        act = a;
        song = s;
        sp = a.getSharedPreferences("reviews", 0);
        key = (s.title + "|" + s.artist).toLowerCase(java.util.Locale.ROOT).trim();
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        ScrollView sv = new IosScrollView(act);
        col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        col.setPadding(dp(16), dp(18), dp(16), dp(32));
        sv.addView(col);
        sv.setBackgroundColor(Color.TRANSPARENT);
        page = new FrameLayout(act);
        page.setBackgroundColor(Color.BLACK);
        glow = new AmbientBackdropView(act);
        glow.setAlpha(0f);
        glow.setMotionEnabled(!AppSettings.flag(act, AppSettings.STATIC, false));
        page.addView(glow, new FrameLayout.LayoutParams(-1, -1));
        page.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        setContentView(page, new ViewGroup.LayoutParams(-1, -1));
        render();
        first = false;
        reload();
        ArtLoader.load(act, song, 480, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap bm) {
                if (bm == null) return;
                art = bm;
                cover.setImageBitmap(bm);
                cover.setAlpha(0f);
                cover.animate().alpha(1f).setDuration(350).start();
                int tint = ColorUtil.dominant(bm);
                if (tint != 0) {
                    glow.setAccentColor(tint);
                    glow.animate().alpha(1f).setDuration(900).start();
                }
            }
        });
    }

    private int dp(float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }

    private TextView text(String s, float size, int color, int weight) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(act, weight));
        return t;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        c.setBackground(new ChipGlassDrawable(act, 22));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        parent.addView(c, lp);
        return c;
    }

    private TextView button(String label, int color, final Runnable r) {
        TextView t = text(label, 15, Color.WHITE, 600);
        t.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(14));
        t.setBackground(g);
        t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { r.run(); } });
        return t;
    }

    /** Five soft-cornered stars in one view; when editable, tap or slide across them. */
    private class Stars extends View {
        private final float size, gap;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float level, pop = 1f;
        private boolean editable;
        private TextView caption;

        Stars(int n, float sizeDp, float gapDp) {
            super(act);
            size = dp(sizeDp);
            gap = dp(gapDp);
            level = n;
            float c = size / 2f;
            float[] x = new float[10], y = new float[10];
            for (int i = 0; i < 10; i++) {
                double a = Math.PI * (i / 5.0 - .5);
                float q = (i % 2 == 0 ? .98f : .50f) * c;
                x[i] = c + (float) Math.cos(a) * q;
                y[i] = c + (float) Math.sin(a) * q + c * .05f;
            }
            // every corner is a curve: stop short of the point and bend through it
            for (int i = 0; i < 10; i++) {
                int p = (i + 9) % 10, n2 = (i + 1) % 10;
                float k = i % 2 == 0 ? .28f : .18f;
                float ax = x[i] + (x[p] - x[i]) * k, ay = y[i] + (y[p] - y[i]) * k;
                if (i == 0) path.moveTo(ax, ay); else path.lineTo(ax, ay);
                path.quadTo(x[i], y[i], x[i] + (x[n2] - x[i]) * k, y[i] + (y[n2] - y[i]) * k);
            }
            path.close();
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(Math.round(size * 5 + gap * 4), Math.round(editable ? size * 1.5f : size * 1.1f));
        }

        void edit(TextView label) {
            editable = true;
            caption = label;
            setContentDescription("Rating");
        }

        @Override protected void onDraw(Canvas c) {
            for (int i = 0; i < 5; i++) {
                c.save();
                c.translate(i * (size + gap), editable ? size * .25f : 0);
                if (editable && i == picked - 1) c.scale(pop, pop, size / 2f, size / 2f);
                paint.setShader(null);
                paint.setColor(0xFF2C2C2E);
                c.drawPath(path, paint);
                float f = Math.max(0f, Math.min(1f, level - i));
                if (f > 0) {
                    c.clipRect(0, 0, size * f, size * 1.2f);
                    paint.setColor(Color.WHITE);
                    paint.setShader(new LinearGradient(0, 0, 0, size, 0xFFFFE566, 0xFFFFB300, Shader.TileMode.CLAMP));
                    c.drawPath(path, paint);
                }
                c.restore();
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!editable) return false;
            getParent().requestDisallowInterceptTouchEvent(true);
            if (e.getAction() == MotionEvent.ACTION_CANCEL) return true;
            int n = Math.max(1, Math.min(5, (int) (e.getX() / (size + gap)) + 1));
            if (n != picked) {
                picked = n;
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                caption.setText(MOODS[n]);
                caption.setAlpha(0f);
                caption.animate().alpha(1f).setDuration(200).start();
                android.animation.ValueAnimator fill = android.animation.ValueAnimator.ofFloat(level, n);
                fill.setDuration(220);
                fill.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(android.animation.ValueAnimator a) { level = (Float) a.getAnimatedValue(); invalidate(); }
                });
                fill.start();
                android.animation.ValueAnimator bounce = android.animation.ValueAnimator.ofFloat(.6f, 1f);
                bounce.setDuration(360);
                bounce.setInterpolator(new android.view.animation.OvershootInterpolator(4f));
                bounce.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(android.animation.ValueAnimator a) { pop = (Float) a.getAnimatedValue(); invalidate(); }
                });
                bounce.start();
            }
            return true;
        }
    }

    private Stars stars(int n, int sizeDp) { return new Stars(n, sizeDp, 2); }

    /** Shrinks under the finger and springs back. */
    private void springy(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View x, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) x.animate().scaleX(.94f).scaleY(.94f).setDuration(90).start();
                else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL)
                    x.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
                return false;
            }
        });
    }

    private void enter(View v, int order) { enter(v, order, first); }

    private void enter(View v, int order, boolean play) {
        if (!play) return;
        v.setAlpha(0f);
        v.setTranslationY(dp(48));
        v.animate().alpha(1f).translationY(0).setStartDelay(order * 70L).setDuration(420)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2.2f)).start();
    }

    private TextView chip(String label, boolean on) {
        TextView c = text(label, 13, on ? Color.BLACK : Color.WHITE, 600);
        c.setPadding(dp(14), dp(9), dp(14), dp(9));
        if (on) {
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(Color.WHITE);
            g.setCornerRadius(dp(20));
            c.setBackground(g);
        } else c.setBackground(new ChipGlassDrawable(act, 20));
        springy(c);
        return c;
    }

    /** One row of the spread: the star count, then a bar that grows to its share. */
    private void bar(LinearLayout into, int value, int count, int total) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(text(String.valueOf(value), 12, 0xFF98989F, 600), new LinearLayout.LayoutParams(dp(14), -2));
        FrameLayout track = new FrameLayout(act);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(0xFF2C2C2E);
        g.setCornerRadius(dp(4));
        track.setBackground(g);
        View fill = new View(act);
        android.graphics.drawable.GradientDrawable f = new android.graphics.drawable.GradientDrawable();
        f.setColor(0xFFFFC928);
        f.setCornerRadius(dp(4));
        fill.setBackground(f);
        track.addView(fill, new FrameLayout.LayoutParams(-1, -1));
        fill.setPivotX(0);
        float share = total == 0 ? 0f : count / (float) total;
        fill.setScaleX(fresh ? 0f : share);
        if (fresh) fill.animate().scaleX(share).setStartDelay(150).setDuration(700).start();
        row.addView(track, new LinearLayout.LayoutParams(0, dp(6), 1));
        into.addView(row, new LinearLayout.LayoutParams(-1, dp(17)));
    }

    private String status = "";

    private void reload() {
        if (EvamuCloud.uid(act) == null) return;
        EvamuCloud.async(new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return EvamuCloud.reviews(act, song); }
        }, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                status = error == null ? "Be the first to review this song" : "Couldn't load reviews: " + error;
                if (r != null) list = (JSONArray) r;
                fresh = !loaded;
                loaded = true;
                render();
                fresh = false;
            }
        });
    }

    /** Sends something to the server, then shows what the server has. */
    private void send(final EvamuCloud.Job job, final Runnable ok) {
        EvamuCloud.async(job, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                if (error != null) { EvamuGlass.note(act, error); return; }
                if (ok != null) ok.run();
                reload();
            }
        });
    }

    private EditText field(LinearLayout into, String hint, int type) {
        EditText e = new EditText(act);
        e.setHint(hint);
        e.setInputType(type);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(0xFF98989F);
        e.setBackground(new ChipGlassDrawable(act, 16));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        into.addView(e, lp);
        return e;
    }

    private boolean waiting;

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && waiting && EvamuCloud.uid(act) != null) {
            waiting = false;
            render();
            reload();
        }
    }

    private void signInCard() {
        LinearLayout c = card(col);
        c.addView(text("Sign in with your Evamu account", 16, Color.WHITE, 700));
        final EditText mail = field(c, "Email", android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        final EditText pass = field(c, "Password", android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        TextView go = button("Sign In", 0xFF0A6CFF, new Runnable() {
            @Override public void run() {
                final String m = mail.getText().toString().trim(), p = pass.getText().toString();
                if (m.length() == 0 || p.length() == 0) return;
                send(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception { EvamuCloud.signIn(act, m, p); return null; }
                }, new Runnable() { @Override public void run() { render(); } });
            }
        });
        springy(go);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(50));
        lp.topMargin = dp(12);
        c.addView(go, lp);
        TextView google = button("Continue with Google", 0xFF2C2C2E, new Runnable() {
            @Override public void run() {
                waiting = true;
                act.startActivity(new Intent(act, GoogleSignActivity.class));
            }
        });
        springy(google);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, dp(50));
        gp.topMargin = dp(10);
        c.addView(google, gp);
        enter(c, 1);
    }

    private void render() {
        col.removeAllViews();
        FrameLayout top = new FrameLayout(act);
        cover = new ImageView(act);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(new ChipGlassDrawable(act, 28));
        cover.setClipToOutline(true);
        if (art != null) cover.setImageBitmap(art);
        top.addView(cover, new FrameLayout.LayoutParams(dp(148), dp(148), Gravity.CENTER_HORIZONTAL));
        TextView done = chip("Done", false);
        done.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { dismiss(); } });
        top.addView(done, new FrameLayout.LayoutParams(-2, -2, Gravity.RIGHT));
        if (EvamuCloud.uid(act) != null) {
            TextView keep = chip("+ Save", false);
            keep.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { EvamuShelf.save(act, song, page); } });
            top.addView(keep, new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT));
        }
        col.addView(top);
        TextView name = text(song.title, 24, Color.WHITE, 800);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(12), 0, 0);
        col.addView(name);
        TextView by = text(song.artist, 15, 0xFF98989F, 500);
        by.setGravity(Gravity.CENTER);
        col.addView(by);
        enter(top, 0);
        if (EvamuCloud.uid(act) == null) { signInCard(); return; }

        final int n = list.length();
        double sum = 0;
        int[] spread = new int[6];
        for (int i = 0; i < n; i++) {
            int s = list.optJSONObject(i).optInt("s");
            sum += list.optJSONObject(i).optDouble("v", s);
            spread[Math.max(0, Math.min(5, s))]++;
        }
        final float avg = n == 0 ? 0f : (float) (sum / n);

        LinearLayout score = card(col);
        score.setOrientation(LinearLayout.HORIZONTAL);
        score.setGravity(Gravity.CENTER_VERTICAL);
        if (!loaded) scoreSkeleton(score);
        else {
        LinearLayout big = new LinearLayout(act);
        big.setOrientation(LinearLayout.VERTICAL);
        big.setGravity(Gravity.CENTER_HORIZONTAL);
        final TextView number = text(n == 0 ? "–" : String.format(java.util.Locale.US, "%.1f", avg), 46, Color.WHITE, 800);
        if (fresh && n > 0) {
            android.animation.ValueAnimator up = android.animation.ValueAnimator.ofFloat(0f, avg);
            up.setDuration(800);
            up.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                    number.setText(String.format(java.util.Locale.US, "%.1f", (Float) a.getAnimatedValue()));
                }
            });
            up.start();
        }
        big.addView(number);
        big.addView(stars(Math.round(avg), 14));
        big.addView(text(n == 1 ? "1 rating" : n + " ratings", 12, 0xFF98989F, 500));
        score.addView(big, new LinearLayout.LayoutParams(dp(108), -2));
        LinearLayout bars = new LinearLayout(act);
        bars.setOrientation(LinearLayout.VERTICAL);
        for (int v = 5; v >= 1; v--) bar(bars, v, spread[v], n);
        score.addView(bars, new LinearLayout.LayoutParams(0, -2, 1));
        }
        enter(score, 1);

        LinearLayout make = card(col);
        final TextView mood = text(MOODS[picked], 15, Color.WHITE, 700);
        mood.setGravity(Gravity.CENTER);
        make.addView(mood);
        Stars pick = new Stars(picked, 40, 8);
        pick.edit(mood);
        LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(-2, -2);
        sp2.gravity = Gravity.CENTER_HORIZONTAL;
        make.addView(pick, sp2);

        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(act);
        final EditText in = new EditText(act);
        for (int i = 0; i < TAGS.length; i++) {
            final String tag = TAGS[i];
            TextView c = chip(tag, tags.contains(tag));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (!tags.remove(tag)) tags.add(tag);
                    draft = in.getText().toString();
                    render();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            chips.addView(c, lp);
        }
        hs.addView(chips);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.topMargin = dp(6);
        hp.bottomMargin = dp(10);
        make.addView(hs, hp);

        in.setText(draft);
        in.setHint("Write your review…");
        in.setTextColor(Color.WHITE);
        in.setHintTextColor(0xFF98989F);
        in.setTextSize(15);
        in.setMinLines(3);
        in.setGravity(Gravity.TOP);
        in.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(280)});
        in.setBackground(new ChipGlassDrawable(act, 16));
        in.setPadding(dp(12), dp(10), dp(12), dp(10));
        make.addView(in, new LinearLayout.LayoutParams(-1, -2));
        final TextView count = text(draft.length() + "/280", 11, 0xFF636366, 500);
        count.setGravity(Gravity.RIGHT);
        make.addView(count);
        in.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { draft = s.toString(); count.setText(s.length() + "/280"); }
            @Override public void afterTextChanged(android.text.Editable e) { }
        });
        TextView post = button("Post Review", 0xFF0A6CFF, new Runnable() {
            @Override public void run() {
                if (picked == 0) { mood.animate().scaleX(1.15f).scaleY(1.15f).setDuration(120).withEndAction(new Runnable() {
                    @Override public void run() { mood.animate().scaleX(1f).scaleY(1f).setDuration(200).start(); }
                }).start(); return; }
                final int stars = picked;
                final String words = in.getText().toString().trim(), marks = android.text.TextUtils.join("  ·  ", tags);
                send(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception { EvamuCloud.post(act, song, stars, words, marks); return null; }
                }, new Runnable() {
                    @Override public void run() { picked = 0; draft = ""; tags.clear(); }
                });
            }
        });
        springy(post);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, dp(50));
        pp.topMargin = dp(6);
        make.addView(post, pp);
        enter(make, 2);

        if (n == 0 && !loaded) {
            reviewSkeletons();
            return;
        }
        if (n == 0) {
            TextView empty = text(status, 14, 0xFF636366, 500);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(24), 0, 0);
            col.addView(empty);
            enter(empty, 0, fresh);
            return;
        }
        LinearLayout sort = new LinearLayout(act);
        sort.setGravity(Gravity.CENTER_VERTICAL);
        sort.addView(text("Reviews", 20, Color.WHITE, 800), new LinearLayout.LayoutParams(0, -2, 1));
        for (int i = 0; i < 2; i++) {
            final boolean top2 = i == 1;
            TextView c = chip(top2 ? "Top" : "Newest", byTop == top2);
            c.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { byTop = top2; render(); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = dp(8);
            sort.addView(c, lp);
        }
        sort.setPadding(0, dp(20), 0, 0);
        col.addView(sort);
        enter(sort, 0, fresh);

        java.util.List<JSONObject> rows = new java.util.ArrayList<JSONObject>();
        for (int i = 0; i < n; i++) rows.add(list.optJSONObject(i));
        if (byTop) java.util.Collections.sort(rows, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { return b.optInt("s") - a.optInt("s"); }
        });
        int shown = all ? n : Math.min(n, 2);
        for (int i = 0; i < shown; i++) {
            review(rows.get(i));
            enter(col.getChildAt(col.getChildCount() - 1), 1 + Math.min(i, 3), fresh);
        }
        if (n > 2) {
            TextView more = button(all ? "Show Less" : "Show All (" + n + ")", 0xFF1C1C1E, new Runnable() {
                @Override public void run() { all = !all; render(); }
            });
            springy(more);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(48));
            lp.topMargin = dp(12);
            col.addView(more, lp);
        }
    }

    private void review(final JSONObject o) {
        LinearLayout c = card(col);
        final String uid = o.optString("uid");
        boolean verified = o.optBoolean("verified");
        String who = o.optString("name", "User");

        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);

        // photo: the first letter stands in until (or unless) there is one
        FrameLayout face = new FrameLayout(act);
        GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        round.setColor(0x26FFFFFF);
        face.setBackground(round);
        face.setClipToOutline(true);
        TextView letter = text(who.length() == 0 ? "?" : who.substring(0, who.offsetByCodePoints(0, 1)).toUpperCase(java.util.Locale.ROOT), 16, Color.WHITE, 700);
        letter.setGravity(Gravity.CENTER);
        face.addView(letter, new FrameLayout.LayoutParams(-1, -1));
        ImageView photo = new ImageView(act);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        face.addView(photo, new FrameLayout.LayoutParams(-1, -1));
        head.addView(face, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout names = new LinearLayout(act);
        names.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line = new LinearLayout(act);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(who, 15, Color.WHITE, 700);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // leaves room for the photo, the badge and the stars, so a long name never pushes them off
        name.setMaxWidth(act.getResources().getDisplayMetrics().widthPixels - dp(32 + 28 + 50 + 90 + 24));
        line.addView(name);
        Badge badge = null;
        if (verified) {
            badge = new Badge();
            badge.setContentDescription("Verified");
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(14), dp(14));
            bp.leftMargin = dp(4);
            line.addView(badge, bp);
        }
        names.addView(line);
        String when = ago(o.optLong("at"));
        if (o.optBoolean("edited")) when = when.length() == 0 ? "edited" : when + "  ·  edited";
        if (when.length() > 0) names.addView(text(when, 12, 0xFF98989F, 500));
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, -2, 1);
        np.leftMargin = dp(10);
        np.rightMargin = dp(8);
        head.addView(names, np);
        head.addView(stars(o.optInt("s"), 14));
        c.addView(head);
        face(uid, photo, badge);
        if (uid.length() > 0) head.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { EvamuPage.profile(act, uid); }
        });

        if (o.optString("g").length() > 0) {
            TextView marks = text(o.optString("g"), 12, 0xFF98989F, 600);
            marks.setPadding(0, dp(10), 0, 0);
            c.addView(marks);
        }
        if (o.optString("t").length() > 0) {
            TextView words = text(o.optString("t"), 15, Color.WHITE, 400);
            words.setPadding(0, dp(o.optString("g").length() > 0 ? 4 : 10), 0, 0);
            c.addView(words);
        }

        LinearLayout acts = new LinearLayout(act);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        acts.addView(likeButton(o), new LinearLayout.LayoutParams(-2, dp(46)));
        TextView reply = text("Reply", 14, 0xFF98989F, 600);
        reply.setPadding(0, dp(12), dp(20), dp(12));
        reply.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { reply(o); } });
        acts.addView(reply);
        if (uid.length() > 0 && EvamuCloud.uid(act) != null) {
            final boolean own = uid.equals(EvamuCloud.uid(act));
            final View card = c;
            final String owner = uid;
            TextView more = text(own ? "Delete" : "Report", 14, own ? 0xFFFF453A : 0xFF98989F, 600);
            more.setPadding(0, dp(12), dp(20), dp(12));
            more.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (!own) EvamuSafety.report(act, page, "review", o.optString("id"), owner);
                    else EvamuSafety.delete(act, page, o.optString("id"), new Runnable() {
                        @Override public void run() { card.setVisibility(View.GONE); }
                    });
                }
            });
            acts.addView(more);
        }
        c.addView(acts);

        JSONArray r = o.optJSONArray("r");
        for (int i = 0; r != null && i < r.length(); i++) {
            TextView t = text(r.optString(i), 14, Color.WHITE, 400);
            t.setBackground(new ChipGlassDrawable(act, 16));
            t.setPadding(dp(12), dp(9), dp(12), dp(9));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.leftMargin = dp(22);
            lp.topMargin = dp(6);
            c.addView(t, lp);
        }
    }

    // ------------------------------------------------------------ likes

    /** The heart with its count. It changes at once; if the server says no, it goes back. */
    private View likeButton(final JSONObject o) {
        final LinearLayout box = new LinearLayout(act);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setMinimumWidth(dp(42));
        box.setPadding(0, 0, dp(20), 0);
        final ImageView heart = new ImageView(act);
        box.addView(heart, new LinearLayout.LayoutParams(dp(22), dp(22)));
        final TextView count = text("", 14, 0xFF98989F, 600);
        count.setFontFeatureSettings("tnum");
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
        cp.leftMargin = dp(6);
        box.addView(count, cp);
        showLike(box, heart, count, o);
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (o.optBoolean("busy")) return;
                final boolean on = !o.optBoolean("l");
                final int before = o.optInt("likes");
                try { o.put("l", on).put("likes", Math.max(0, before + (on ? 1 : -1))).put("busy", true); } catch (JSONException ignored) { }
                showLike(box, heart, count, o);
                Haptics.play(v, Haptics.Haptic.TAP);
                heart.setScaleX(.4f);
                heart.setScaleY(.4f);
                heart.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(new android.view.animation.OvershootInterpolator(5f)).start();
                count.setAlpha(0f);
                count.setTranslationY(dp(on ? 8 : -8));
                count.animate().alpha(1f).translationY(0).setDuration(240).start();
                EvamuCloud.async(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception { EvamuCloud.like(act, o.optString("id"), on); return null; }
                }, new EvamuCloud.Done() {
                    @Override public void done(Object r, String error) {
                        try {
                            o.put("busy", false);
                            if (error != null) o.put("l", !on).put("likes", before);
                        } catch (JSONException ignored) { }
                        if (error != null) {
                            showLike(box, heart, count, o);
                            EvamuGlass.note(act, error);
                        }
                    }
                });
            }
        });
        return box;
    }

    private void showLike(View box, ImageView heart, TextView count, JSONObject o) {
        boolean on = o.optBoolean("l");
        int n = o.optInt("likes");
        heart.setImageResource(on ? R.drawable.ic_heart : R.drawable.ic_heart_outline);
        count.setText(n < 1000 ? String.valueOf(n) : String.format(java.util.Locale.US, "%.1fK", n / 1000f));
        count.setTextColor(on ? Color.WHITE : 0xFF98989F);
        count.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        box.setContentDescription((on ? "Unlike, " : "Like, ") + n);
    }

    // ------------------------------------------------------------ time, photo, badge

    /** "now", "5m", "3h", "2d", then the date: the same words Evamu uses. */
    private static String ago(long at) {
        if (at <= 0L) return "";
        long minutes = Math.max(0L, System.currentTimeMillis() - at) / 60000L, hours = minutes / 60L, days = hours / 24L;
        if (minutes < 1L) return "now";
        if (minutes < 60L) return minutes + "m";
        if (hours < 24L) return hours + "h";
        if (days < 7L) return days + "d";
        return new java.text.SimpleDateFormat(days < 365L ? "d MMM" : "d MMM yyyy", java.util.Locale.US).format(new java.util.Date(at));
    }

    /** A reviewer's photo (null when there is none) and the badge colour taken from it. */
    private static final class Face {
        final Bitmap photo;
        final int color;
        Face(Bitmap b, int c) { photo = b; color = c; }
    }

    private static final int BADGE = 0xFFE3735E;   // Evamu's accent, for a verified account with no photo
    private static final android.util.LruCache<String, Face> FACES = new android.util.LruCache<String, Face>(60);
    private static final java.util.concurrent.ExecutorService PHOTOS = java.util.concurrent.Executors.newFixedThreadPool(3);

    /** Photos come after the list, so the reviews never wait for them. */
    private void face(final String uid, final ImageView into, final Badge badge) {
        if (uid.length() == 0) return;
        Face known = FACES.get(uid);
        if (known != null) {
            if (known.photo != null) into.setImageBitmap(known.photo);
            if (badge != null) badge.color(known.color);
            return;
        }
        final Handler ui = new Handler(Looper.getMainLooper());
        PHOTOS.execute(new Runnable() {
            @Override public void run() {
                final Face got;
                try {
                    Bitmap b = decode(EvamuCloud.photo(act, uid));
                    got = new Face(b, b == null ? BADGE : badgeColor(b));
                } catch (Throwable offline) { return; }   // not remembered: asked again next time
                ui.post(new Runnable() {
                    @Override public void run() {
                        FACES.put(uid, got);
                        if (badge != null) badge.color(got.color);
                        if (got.photo == null) return;
                        into.setImageBitmap(got.photo);
                        into.setAlpha(0f);
                        into.animate().alpha(1f).setDuration(250).start();
                    }
                });
            }
        });
    }

    private static Bitmap decode(String base64) {
        if (base64.length() == 0) return null;
        if (base64.startsWith("data:")) base64 = base64.substring(base64.indexOf(',') + 1);
        byte[] data = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        o.inSampleSize = 1;
        while (Math.min(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= 128) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(data, 0, data.length, o);
    }

    /** Evamu's rule: the badge wears the most common colour of the photo, kept bright enough for black. */
    private static int badgeColor(Bitmap photo) {
        Bitmap small = Bitmap.createScaledBitmap(photo, 48, 48, true);
        float[] weight = new float[25], hsv = new float[3];   // 24 hues and one bin for greys
        int[] count = new int[25];
        long[] r = new long[25], g = new long[25], b = new long[25];
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                int p = small.getPixel(x, y);
                if (Color.alpha(p) < 128) continue;
                Color.colorToHSV(p, hsv);
                if (hsv[2] < .2f) continue;
                int bin = hsv[1] < .18f ? 24 : Math.min(23, (int) (hsv[0] / 15f));
                weight[bin] += 1f + hsv[1];
                count[bin]++;
                r[bin] += Color.red(p);
                g[bin] += Color.green(p);
                b[bin] += Color.blue(p);
            }
        }
        int best = -1;
        float most = 0f;
        for (int i = 0; i < 25; i++) if (weight[i] > most) { most = weight[i]; best = i; }
        if (best < 0) return BADGE;
        Color.colorToHSV(Color.rgb((int) (r[best] / count[best]), (int) (g[best] / count[best]), (int) (b[best] / count[best])), hsv);
        if (hsv[1] > .15f && hsv[1] < .45f) hsv[1] = .45f;
        if (hsv[2] < .75f) hsv[2] = .75f;
        return Color.HSVToColor(hsv);
    }

    /** Evamu's verification mark: eight soft lobes, filled, with a rounded check. */
    private class Badge extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path shape = new Path(), check = new Path();

        Badge() {
            super(act);
            for (int i = 0; i <= 160; i++) {
                double a = 2 * Math.PI * i / 160, q = .92 + .08 * Math.cos(8 * a);
                float x = (float) (q * Math.cos(a)), y = (float) (q * Math.sin(a));
                if (i == 0) shape.moveTo(x, y); else shape.lineTo(x, y);
            }
            shape.close();
            check.moveTo(-.36f, 0f);
            check.lineTo(-.12f, .24f);
            check.lineTo(.37f, -.26f);
            tick.setStyle(Paint.Style.STROKE);
            tick.setStrokeCap(Paint.Cap.ROUND);
            tick.setStrokeJoin(Paint.Join.ROUND);
            tick.setStrokeWidth(.17f);
            color(BADGE);
        }

        void color(int c) {
            fill.setColor(c);
            boolean light = .299f * Color.red(c) + .587f * Color.green(c) + .114f * Color.blue(c) > .62f * 255f;
            tick.setColor(light ? Color.BLACK : Color.WHITE);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float half = Math.min(getWidth(), getHeight()) / 2f;
            c.translate(getWidth() / 2f, getHeight() / 2f);
            c.scale(half, half);
            c.drawPath(shape, fill);
            c.drawPath(check, tick);
        }
    }

    // ------------------------------------------------------------ loading stand-ins

    private View block(LinearLayout into, int width, int heightDp, int topDp) {
        View v = new ShimmerView(act).radius(dp(Math.min(6, heightDp / 2f)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, dp(heightDp));
        lp.topMargin = dp(topDp);
        into.addView(v, lp);
        return v;
    }

    /** The score card's shape: the big number, its stars and count, then the five bars. */
    private void scoreSkeleton(LinearLayout score) {
        LinearLayout big = new LinearLayout(act);
        big.setOrientation(LinearLayout.VERTICAL);
        big.setGravity(Gravity.CENTER_HORIZONTAL);
        block(big, dp(64), 40, 8);
        block(big, dp(78), 13, 14);
        block(big, dp(52), 10, 10);
        score.addView(big, new LinearLayout.LayoutParams(dp(108), -2));
        LinearLayout bars = new LinearLayout(act);
        bars.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 5; i++) block(bars, -1, 6, i == 0 ? 0 : 11);
        score.addView(bars, new LinearLayout.LayoutParams(0, -2, 1));
    }

    /** A heading and three review cards, laid out like the real ones so nothing jumps. */
    private void reviewSkeletons() {
        LinearLayout title = new LinearLayout(act);
        title.setPadding(0, dp(26), 0, dp(4));
        block(title, dp(96), 18, 0);
        col.addView(title);
        int wide = act.getResources().getDisplayMetrics().widthPixels - dp(60);
        float[] names = {.34f, .46f, .28f}, words = {.62f, .44f, .72f};
        for (int i = 0; i < 3; i++) {
            LinearLayout c = card(col);
            c.setContentDescription("Loading reviews");
            LinearLayout head = new LinearLayout(act);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(new ShimmerView(act).circle(), new LinearLayout.LayoutParams(dp(40), dp(40)));
            LinearLayout who = new LinearLayout(act);
            who.setOrientation(LinearLayout.VERTICAL);
            block(who, Math.round(wide * names[i]), 13, 0);
            block(who, dp(34), 10, 8);
            LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, -2, 1);
            wp.leftMargin = dp(10);
            head.addView(who, wp);
            block(head, dp(78), 13, 0);
            c.addView(head);
            block(c, -1, 12, 14);
            block(c, Math.round(wide * words[i]), 12, 8);
            block(c, dp(92), 14, 18);
            View last = c.getChildAt(c.getChildCount() - 1);
            ((LinearLayout.LayoutParams) last.getLayoutParams()).bottomMargin = dp(8);
        }
    }

    // ------------------------------------------------------------ reply

    private View hairline(LinearLayout card) {
        View v = new View(act);
        v.setBackgroundColor(0x2EFFFFFF);
        card.addView(v, new LinearLayout.LayoutParams(-1, Math.max(1, dp(.5f))));
        return v;
    }

    private TextView action(LinearLayout card, String label, int weight) {
        hairline(card);
        TextView t = text(label, 17, 0xFF64A8FF, weight);
        t.setGravity(Gravity.CENTER);
        card.addView(t, new LinearLayout.LayoutParams(-1, dp(44)));
        return t;
    }

    /** Dial's glass alert with a field in it: who you are answering, the words, Send and Cancel. */
    private void reply(final JSONObject o) {
        final Dialog dlg = GlassDialogSurface.create(act);
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(16), dp(19), dp(16), dp(16));
        TextView title = text("Reply", 17, Color.WHITE, 600);
        title.setGravity(Gravity.CENTER);
        head.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView to = text("to " + o.optString("name", "User"), 13, 0x99FFFFFF, 400);
        to.setGravity(Gravity.CENTER);
        to.setSingleLine(true);
        to.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(to, new LinearLayout.LayoutParams(-1, -2));

        final EditText in = new EditText(act);
        in.setHint("Write a reply…");
        in.setTextColor(Color.WHITE);
        in.setHintTextColor(0x80FFFFFF);
        in.setTextSize(15);
        in.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        in.setMinLines(2);
        in.setMaxLines(5);
        in.setGravity(Gravity.TOP);
        in.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(300)});
        GradientDrawable well = new GradientDrawable();
        well.setColor(0x26FFFFFF);
        well.setCornerRadius(dp(11));
        in.setBackground(well);
        in.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1, -2);
        ip.topMargin = dp(14);
        head.addView(in, ip);
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));

        final TextView go = action(card, "Send", 600);
        TextView cancel = action(card, "Cancel", 400);
        go.setAlpha(.4f);
        in.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { go.setAlpha(s.toString().trim().length() > 0 ? 1f : .4f); }
            @Override public void afterTextChanged(android.text.Editable e) { }
        });
        GlassDialogSurface.wash(go);
        GlassDialogSurface.wash(cancel);
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String words = in.getText().toString().trim();
                if (words.length() == 0) return;
                GlassDialogSurface.close(dlg, null);
                send(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception { EvamuCloud.reply(act, o.optString("id"), words); return null; }
                }, null);
            }
        });
        cancel.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { GlassDialogSurface.close(dlg); } });

        dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        Fonts.tree(card);
        GlassDialogSurface.show(dlg, card, 14f, 270f, page);
        // the glass takes its picture when this screen draws: ask for a frame now that the pane is there
        page.postInvalidateDelayed(32);
        page.postInvalidateDelayed(140);
        in.requestFocus();
        in.postDelayed(new Runnable() {
            @Override public void run() {
                android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(in, 0);
            }
        }, 180);
    }
}
