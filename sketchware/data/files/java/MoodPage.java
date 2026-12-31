package com.my.dial;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.List;

/** Find Your Mood: its own page of illustrated moods, and each mood's songs. */
class MoodPage extends EvamuScreen {
    private final PlayerHub hub;
    private final String label, query;

    private MoodPage(Activity a, PlayerHub hub, String label, String query) {
        super(a);
        this.hub = hub;
        this.label = label;
        this.query = query;
    }

    static void all(Activity a, PlayerHub hub) { open(new MoodPage(a, hub, null, null), null); }

    static void songs(Activity a, PlayerHub hub, String label, String query) { open(new MoodPage(a, hub, label, query), null); }

    /** The original seven moods, then four more drawn in the same hand. */
    static final String[][] MOODS = {
            {"Energy", "energetic upbeat songs"}, {"Relax", "relaxing chill songs"},
            {"Feeling Blue", "sad songs"}, {"Feel Good", "happy feel good songs"},
            {"Focus", "focus study music"}, {"Heartbreak", "heartbreak breakup songs"},
            {"Love", "romantic love songs"}, {"Workout", "workout gym songs"},
            {"Party", "party dance hits"}, {"Sleep", "calm sleep music"},
            {"Commute", "road trip driving songs"}
    };

    private static final int[] GROUNDS = {0xFF1EBD38, 0xFF31AFF3, 0xFF253AB2, 0xFFF2A900, 0xFFF28400,
            0xFFEA3520, 0xFFF34CA0, 0xFF7A4DE8, 0xFFB52FC9, 0xFF3D4A7A, 0xFF00A6A6};
    private static final int[] STROKES = {0xFFE8FF9C, 0xFFD6F3FF, 0xFFA9DBFF, 0xFFFFF27A, 0xFFFFE2B8,
            0xFFFFC9BC, 0xFFFFD0EA, 0xFFE4D6FF, 0xFFFFD3FA, 0xFFC9D4FF, 0xFFC4FFF6};

    /** A mood's tile: a flat colour, its hand-drawn emblem and the Dial mark. */
    static View art(Context c, String label, final float radius) {
        int found = 0;
        for (int i = 0; i < MOODS.length; i++) if (MOODS[i][0].equals(label)) found = i;
        final int mood = found;
        final android.graphics.drawable.Drawable mark = c.getResources().getDrawable(R.drawable.ic_dial_mark).mutate();
        mark.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
        final float d = c.getResources().getDisplayMetrics().density;
        return new View(c) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();
            @Override protected void onDraw(Canvas canvas) {
                paint.setStyle(Paint.Style.FILL);
                paint.setPathEffect(null);
                paint.setColor(GROUNDS[mood]);
                canvas.drawRoundRect(new RectF(0, 0, getWidth(), getHeight()), radius, radius, paint);
                mark.setBounds((int) (getWidth() - 25 * d), (int) (10 * d), (int) (getWidth() - 10 * d), (int) (29 * d));
                mark.draw(canvas);
                float scale = Math.min(getWidth(), getHeight()) * .70f / 100f;
                canvas.save();
                canvas.translate(getWidth() / 2f, getHeight() / 2f);
                canvas.scale(scale, scale);
                paint.setColor(STROKES[mood]);
                paint.setStrokeWidth(3.2f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStyle(Paint.Style.STROKE);
                switch (mood) {
                    case 0: // Energy: the bolt
                        path.reset(); path.moveTo(10, -12); path.lineTo(-5, 10);
                        path.lineTo(7, 10); path.lineTo(-2, 36); path.lineTo(24, 2);
                        path.lineTo(10, 2); path.close(); canvas.drawPath(path, paint); break;
                    case 1: // Relax: three steady stones
                        canvas.drawOval(new RectF(-38, 6, -7, 34), paint);
                        canvas.drawOval(new RectF(-17, -28, 18, 23), paint);
                        canvas.drawOval(new RectF(9, 5, 39, 34), paint);
                        break;
                    case 2: // Feeling Blue: an unwinding spiral
                        path.reset(); path.moveTo(0, 0);
                        path.cubicTo(7, -2, 10, 8, 3, 13);
                        path.cubicTo(-8, 20, -21, 7, -17, -8);
                        path.cubicTo(-12, -29, 15, -34, 31, -18);
                        path.cubicTo(52, 2, 39, 34, 12, 40);
                        canvas.drawPath(path, paint); break;
                    case 3: // Feel Good: a turning star
                        path.reset();
                        for (int i = 0; i < 10; i++) {
                            double a = -Math.PI / 2 + i * Math.PI / 5;
                            float r = (i % 2 == 0) ? 36 : 15;
                            float x = (float) (Math.cos(a) * r);
                            float y = (float) (Math.sin(a) * r);
                            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                        }
                        path.close(); canvas.drawPath(path, paint); break;
                    case 4: // Focus: rings moving toward a point
                        canvas.drawCircle(0, 0, 35, paint);
                        canvas.drawCircle(0, 0, 23, paint);
                        canvas.drawCircle(0, 0, 10, paint);
                        canvas.drawLine(-43, 0, -33, 0, paint);
                        canvas.drawLine(33, 0, 43, 0, paint);
                        break;
                    case 5: // Heartbreak: the broken, marching heart
                        paint.setPathEffect(new DashPathEffect(new float[]{6, 5}, 0));
                        path.reset(); path.moveTo(0, 34);
                        path.cubicTo(-10, 23, -39, 5, -32, -16);
                        path.cubicTo(-25, -38, -2, -34, 0, -17);
                        path.cubicTo(8, -38, 34, -34, 34, -12);
                        path.cubicTo(36, 4, 13, 25, 0, 34);
                        canvas.drawPath(path, paint);
                        paint.setPathEffect(null); break;
                    case 6: // Love: the beating heart and its pulse
                        path.reset(); path.moveTo(0, 32);
                        path.cubicTo(-12, 21, -38, 2, -32, -17);
                        path.cubicTo(-27, -35, -5, -36, 0, -17);
                        path.cubicTo(8, -37, 34, -34, 34, -12);
                        path.cubicTo(34, 6, 13, 25, 0, 32);
                        canvas.drawPath(path, paint);
                        path.reset(); path.moveTo(-18, 1); path.lineTo(-7, 1);
                        path.lineTo(0, -10); path.lineTo(9, 12); path.lineTo(15, 1); path.lineTo(25, 1);
                        canvas.drawPath(path, paint); break;
                    case 7: // Workout: a dumbbell
                        canvas.drawRoundRect(new RectF(-36, -22, -22, 22), 5, 5, paint);
                        canvas.drawRoundRect(new RectF(22, -22, 36, 22), 5, 5, paint);
                        canvas.drawLine(-22, 0, 22, 0, paint);
                        canvas.drawLine(-43, -10, -43, 10, paint);
                        canvas.drawLine(43, -10, 43, 10, paint);
                        break;
                    case 8: // Party: a mirror ball and its glints
                        canvas.drawLine(0, -40, 0, -24, paint);
                        canvas.drawCircle(0, 4, 28, paint);
                        canvas.drawOval(new RectF(-13, -24, 13, 32), paint);
                        canvas.drawLine(-28, 4, 28, 4, paint);
                        canvas.drawLine(34, -28, 34, -16, paint);
                        canvas.drawLine(28, -22, 40, -22, paint);
                        canvas.drawLine(-36, 26, -36, 36, paint);
                        canvas.drawLine(-41, 31, -31, 31, paint);
                        break;
                    case 9: // Sleep: a moon and a drifting z
                        path.reset(); path.moveTo(-4, -32);
                        path.cubicTo(-36, -24, -40, 20, -8, 32);
                        path.cubicTo(8, 38, 26, 30, 34, 16);
                        path.cubicTo(6, 24, -18, -2, -4, -32);
                        canvas.drawPath(path, paint);
                        path.reset(); path.moveTo(12, -30); path.lineTo(28, -30);
                        path.lineTo(12, -12); path.lineTo(28, -12);
                        canvas.drawPath(path, paint); break;
                    default: // Commute: the open road
                        canvas.drawLine(-38, 36, -10, -20, paint);
                        canvas.drawLine(38, 36, 10, -20, paint);
                        paint.setPathEffect(new DashPathEffect(new float[]{9, 8}, 0));
                        canvas.drawLine(0, 36, 0, -16, paint);
                        paint.setPathEffect(null);
                        canvas.drawArc(new RectF(-16, -40, 16, -8), 180, 180, false, paint);
                        break;
                }
                canvas.restore();
            }
        };
    }

    @Override void start() {
        if (label == null) grid();
        else list();
    }

    private void grid() {
        header("Find Your Mood", null);
        int side = (act.getResources().getDisplayMetrics().widthPixels - dp(44)) / 2;
        LinearLayout row = null;
        for (int i = 0; i < MOODS.length; i++) {
            final String[] mood = MOODS[i];
            if (i % 2 == 0) {
                row = new LinearLayout(act);
                row.setPadding(0, dp(12), 0, 0);
                col.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            LinearLayout cell = new LinearLayout(act);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.addView(art(act, mood[0], dp(12)), new LinearLayout.LayoutParams(-1, side));
            TextView name = oneLine(mood[0], 15, Color.WHITE, 700);
            name.setPadding(dp(4), dp(8), 0, 0);
            cell.addView(name);
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { songs(act, hub, mood[0], mood[1]); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i % 2 == 1) lp.leftMargin = dp(12);
            row.addView(cell, lp);
        }
    }

    private void list() {
        load("mood/" + label, new Runnable() {
            @Override public void run() {
                header(label, null);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(180));
                lp.topMargin = dp(8);
                col.addView(art(act, label, dp(30)), lp);
            }
        }, new Runnable() {
            @Override public void run() {
                for (int i = 0; i < 5; i++) col.addView(new ShimmerView(act).radius(dp(14)), gap(56));
            }
        }, new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return YtMusic.searchBlocking(query); }
        }, new Show() {
            @SuppressWarnings("unchecked")
            @Override public void show(Object r) throws Exception {
                final List<Song> songs = (List<Song>) r;
                if (songs.isEmpty()) note("No songs found");
                for (int i = 0; i < songs.size(); i++) {
                    final int at = i;
                    Song s = songs.get(i);
                    LinearLayout row = new LinearLayout(act);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, dp(10), 0, 0);
                    row.addView(art(s.thumbUrl, 10), new LinearLayout.LayoutParams(dp(54), dp(54)));
                    LinearLayout words = new LinearLayout(act);
                    words.setOrientation(LinearLayout.VERTICAL);
                    words.addView(oneLine(s.title, 16, Color.WHITE, 700));
                    words.addView(oneLine(s.artist, 13, EvamuKit.GREY, 500));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                    lp.leftMargin = dp(12);
                    row.addView(words, lp);
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { hub.playList(songs, at); }
                    });
                    col.addView(row, new LinearLayout.LayoutParams(-1, -2));
                }
            }
        });
    }

    private LinearLayout.LayoutParams gap(int height) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(height));
        lp.topMargin = dp(10);
        return lp;
    }
}
