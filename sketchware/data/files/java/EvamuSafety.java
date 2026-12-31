package com.my.dial;

import android.app.Activity;
import android.view.View;
import org.json.JSONObject;

/** Deleting your own review, reporting and blocking, written the way Evamu writes them. */
final class EvamuSafety {
    private EvamuSafety() {}

    private static final String[] REASONS = {"Spam", "Harassment or hate", "Inappropriate content", "Something else"};

    static void delete(final Activity act, View page, final String review, final Runnable gone) {
        EvamuGlass.alert(act, page, "Delete review?", null, new String[]{"Delete"}, 0, new Runnable[]{new Runnable() {
            @Override public void run() {
                EvamuCloud.async(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception {
                        String me = EvamuCloud.uid(act);
                        JSONObject old = EvamuCloud.object(EvamuCloud.db(act, "GET", "reviews/" + review, "", null));
                        EvamuCloud.db(act, "DELETE", "reviews/" + review, "", null);
                        EvamuCloud.bump(act, "users/" + me + "/reviewCount", -1, false);
                        // left-overs: the rules may keep other people's likes, which is harmless
                        for (String path : new String[]{"reviewLikes/" + review, "reviewStats/" + review,
                                "ratings/" + me + "/" + old.optString("trackId")})
                            try { EvamuCloud.db(act, "DELETE", path, "", null); } catch (Exception kept) { }
                        return null;
                    }
                }, new EvamuCloud.Done() {
                    @Override public void done(Object r, String error) {
                        if (error != null) EvamuGlass.note(act, error);
                        else gone.run();
                    }
                });
            }
        }});
    }

    static void report(final Activity act, final View page, final String type, final String review, final String who) {
        Runnable[] taps = new Runnable[REASONS.length];
        for (int i = 0; i < REASONS.length; i++) {
            final String reason = REASONS[i];
            taps[i] = new Runnable() {
                @Override public void run() {
                    send(act, "Thanks, we'll take a look", new EvamuCloud.Job() {
                        @Override public Object run() throws Exception {
                            JSONObject r = new JSONObject().put("type", type).put("targetUid", who)
                                    .put("reporterUid", EvamuCloud.uid(act)).put("reason", reason)
                                    .put("createdAt", System.currentTimeMillis());
                            if (review != null) r.put("reviewId", review);
                            EvamuCloud.db(act, "POST", "reports", "", r);
                            return null;
                        }
                    });
                }
            };
        }
        EvamuGlass.alert(act, page, "Why are you reporting this?", null, REASONS, -1, taps);
    }

    /** Asks first; the same entry unblocks someone already blocked. */
    static void block(final Activity act, final View page, final String who) {
        EvamuGlass.alert(act, page, "Block or unblock this person?", null, new String[]{"Block", "Unblock"}, 0, new Runnable[]{
                set(act, who, true), set(act, who, false)});
    }

    private static Runnable set(final Activity act, final String who, final boolean on) {
        return new Runnable() {
            @Override public void run() {
                send(act, on ? "Blocked" : "Unblocked", new EvamuCloud.Job() {
                    @Override public Object run() throws Exception {
                        String path = "blocks/" + EvamuCloud.uid(act) + "/" + who;
                        if (on) EvamuCloud.db(act, "PUT", path, "", "true");
                        else EvamuCloud.db(act, "DELETE", path, "", null);
                        return null;
                    }
                });
            }
        };
    }

    private static void send(final Activity act, final String said, EvamuCloud.Job job) {
        EvamuCloud.async(job, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) { EvamuGlass.note(act, error != null ? error : said); }
        });
    }
}
