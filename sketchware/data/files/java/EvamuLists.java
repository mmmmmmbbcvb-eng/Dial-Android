package com.my.dial;

import android.app.Activity;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import org.json.*;

/** Evamu's lists: yours and everyone's public ones, one list with its songs, and adding a song to a list. */
class EvamuLists extends EvamuScreen {
    private static int tab;
    private final String id;
    private final Song adding;
    private boolean busy;

    private EvamuLists(Activity a, String id, Song adding) {
        super(a);
        this.id = id;
        this.adding = adding;
    }

    static void all(Activity a, Runnable onClose) { open(new EvamuLists(a, null, null), onClose); }

    static void list(Activity a, String listId, Runnable onClose) { open(new EvamuLists(a, listId, null), onClose); }

    /** Pick one of your lists for this song. */
    static void add(Activity a, Song s) {
        if (EvamuCloud.uid(a) == null) {
            EvamuGlass.note(a, "Sign in to Evamu first");
            return;
        }
        if (s != null) open(new EvamuLists(a, null, s), null);
    }

    @Override void start() {
        if (id != null) showList();
        else showAll();
    }

    private void showAll() {
        final boolean own = adding != null || tab == 0;
        load("lists/" + (own ? "own" : "public"), new Runnable() {
            @Override public void run() {
                TextView create = null;
                if (own) {
                    create = EvamuKit.pill(act, "New list", false);
                    create.setPadding(dp(16), 0, dp(16), 0);
                    create.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { newList(); } });
                }
                header(adding != null ? "Add to list" : "Lists", create);
                if (adding == null) segments("My Lists", "Discover", tab, new Pick() {
                    @Override public void on(int i) { tab = i; showAll(); }
                });
            }
        }, new Runnable() {
            @Override public void run() { rowBones(4); }
        }, new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return EvamuSocial.lists(act, own); }
        }, new Show() {
            @Override public void show(Object r) throws Exception {
                JSONArray all = (JSONArray) r;
                if (all.length() == 0) { note(own ? "No lists yet" : "No public lists yet"); return; }
                LinearLayout g = EvamuKit.group(act, col, 14);
                for (int i = 0; i < all.length(); i++) {
                    final JSONObject o = all.getJSONObject(i);
                    if (i > 0) EvamuKit.hairline(act, g, 78);
                    int n = o.optInt("songCount");
                    String under = n + (n == 1 ? " song" : " songs") + (o.optString("visibility").equals("private") ? "  ·  Private" : "");
                    FrameLayout tile = new FrameLayout(act);
                    tile.setBackground(new ChipGlassDrawable(act, 12));
                    tile.addView(EvamuKit.icon(act, R.drawable.ic_tab_library, .9f), new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
                    LinearLayout row = frame(g, tile, oneLine(o.optString("name"), 16, Color.WHITE, 700), oneLine(under, 13, EvamuKit.GREY, 500),
                            EvamuKit.icon(act, R.drawable.ic_chevron_right, .35f), 18);
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (adding != null) addTo(o);
                            else list(act, o.optString("id"), new Runnable() { @Override public void run() { if (isShowing()) showAll(); } });
                        }
                    });
                }
            }
        });
    }

    private LinearLayout frame(LinearLayout group, View lead, View first, View second, View trail, int trailSize) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), 0, dp(14), 0);
        row.addView(lead, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout words = new LinearLayout(act);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(first);
        words.addView(second);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, -2, 1);
        wp.leftMargin = dp(12);
        row.addView(words, wp);
        row.addView(trail, new LinearLayout.LayoutParams(dp(trailSize), dp(trailSize)));
        group.addView(row, new LinearLayout.LayoutParams(-1, dp(76)));
        return row;
    }

    private void rowBones(int n) {
        LinearLayout g = EvamuKit.group(act, col, 14);
        for (int i = 0; i < n; i++) {
            if (i > 0) EvamuKit.hairline(act, g, 78);
            frame(g, new ShimmerView(act).radius(dp(12)), EvamuKit.bone(act, 16, 700, 130 + (i % 3) * 22, false),
                    EvamuKit.bone(act, 13, 500, 70, false), new View(act), 18);
        }
    }

    private void newList() {
        final EditText name = new EditText(act);
        name.setHint("List name");
        name.setSingleLine(true);
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(80)});
        EvamuGlass.alert(act, findViewById(android.R.id.content), "New list", name, new String[]{"Create public", "Create private"}, -1,
                new Runnable[]{create(name, true), create(name, false)});
    }

    private Runnable create(final EditText name, final boolean open) {
        return new Runnable() {
            @Override public void run() {
                final String n = name.getText().toString().trim();
                if (n.length() == 0) { toast("Give the list a name"); return; }
                EvamuCloud.async(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception { EvamuSocial.createList(act, n, open); return null; }
                }, new EvamuCloud.Done() {
                    @Override public void done(Object r, String error) {
                        if (error != null) { toast(error); return; }
                        forget("lists/");
                        if (isShowing()) showAll();
                    }
                });
            }
        };
    }

    private void addTo(final JSONObject list) {
        if (busy) return;
        busy = true;
        EvamuCloud.async(new EvamuCloud.Job() {
            @Override public Object run() throws Exception { EvamuSocial.addSong(act, list.optString("id"), adding); return null; }
        }, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                busy = false;
                if (error != null) { toast(error); return; }
                forget("list/" + list.optString("id"));
                forget("lists/");
                toast("Added to " + list.optString("name"));
                dismiss();
            }
        });
    }

    private void showList() {
        load("list/" + id, new Runnable() {
            @Override public void run() { header("List", null); }
        }, new Runnable() {
            @Override public void run() { rowBones(6); }
        }, new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return EvamuSocial.list(act, id); }
        }, new Show() {
            @Override public void show(Object r) throws Exception {
                JSONObject o = (JSONObject) r;
                final JSONArray songs = o.getJSONArray("songs");
                final boolean mine = o.optString("uid").equals(EvamuCloud.uid(act));
                ((TextView) col.getChildAt(1)).setText(o.optString("name"));
                if (o.optString("description").length() > 0) col.addView(text(o.optString("description"), 14, EvamuKit.GREY, 400));
                if (songs.length() == 0) { note("This list is empty"); return; }
                TextView play = EvamuKit.pill(act, "Play all", true);
                play.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { EvamuPlay.play(act, songs, 0); } });
                LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, dp(46));
                pp.topMargin = dp(12);
                col.addView(play, pp);
                LinearLayout g = EvamuKit.group(act, col, 14);
                for (int i = 0; i < songs.length(); i++) {
                    final int index = i;
                    final JSONObject s = songs.getJSONObject(i);
                    if (i > 0) EvamuKit.hairline(act, g, 78);
                    LinearLayout row = frame(g, art(s.optString("artwork"), 10), oneLine(s.optString("trackName"), 16, Color.WHITE, 700),
                            oneLine(s.optString("artist"), 13, EvamuKit.GREY, 500), new View(act), 4);
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { EvamuPlay.play(act, songs, index); }
                    });
                    if (mine) row.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override public boolean onLongClick(View v) { remove(s); return true; }
                    });
                }
                if (mine) note("Hold a song to remove it");
            }
        });
    }

    private void remove(final JSONObject song) {
        EvamuGlass.alert(act, findViewById(android.R.id.content), "Remove " + song.optString("trackName") + "?", null,
                new String[]{"Remove"}, 0, new Runnable[]{new Runnable() {
            @Override public void run() {
                EvamuCloud.async(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception { EvamuSocial.removeSong(act, id, song.optString("id")); return null; }
                }, new EvamuCloud.Done() {
                    @Override public void done(Object r, String error) {
                        if (error != null) { toast(error); return; }
                        forget("list/" + id);
                        forget("lists/");
                        if (isShowing()) showList();
                    }
                });
            }
        }});
    }
}
