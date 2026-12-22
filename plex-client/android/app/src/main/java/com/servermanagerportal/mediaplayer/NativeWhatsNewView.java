package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.servermanagerportal.mediaplayer.data.AppPrefs;
import com.servermanagerportal.mediaplayer.data.NativeUserData;
import com.servermanagerportal.mediaplayer.data.PlayerMemory;
import com.servermanagerportal.mediaplayer.data.Strings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * "What's new": the release notes (assets/whats-new.json, exported from ApkWhatsNew.tsx at build time) over a dimmed
 * page, once per set of notes. It shows the last 100 changes up to the running version, newest release first. Up / Down
 * scroll, OK or Back closes it. MainActivity hands it the remote
 * first while it is shown.
 */
final class NativeWhatsNewView extends FrameLayout {
    private static final float TV_SCALE = 0.86f;
    private static final int CHANGES = 100;
    private static final int CARD = Color.rgb(20, 22, 29);

    private final float density;
    private final boolean tv;
    private final ScrollView scroll;
    private final TextView button;
    private final Runnable done;

    private NativeWhatsNewView(Context context, String version, List<String> versions, JSONObject notes, String eyebrow,
                               String buttonLabel, Runnable done) {
        super(context);
        this.done = done;
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        tv = dm.widthPixels / dm.density >= 900f;
        density = tv ? (dm.widthPixels / 1920f) * 1.6f : dm.density;
        setClickable(true);
        setFocusable(true);
        setBackgroundColor(Color.argb(178, 0, 0, 0));

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(32), dp(30), dp(32), dp(26));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(26));
        bg.setStroke(Math.max(1, dp(1)), Color.argb(30, 255, 255, 255));
        card.setBackground(bg);
        int maxH = Math.round(dm.heightPixels * 0.86f);
        int width = Math.min(dp(480), Math.round(dm.widthPixels * 0.92f));
        addView(card, new LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        TextView e = text(eyebrow.toUpperCase(), 12, NativeTheme.accent, true);
        e.setLetterSpacing(0.2f);
        card.addView(e);
        TextView title = text(version, 26, Color.WHITE, true);
        card.addView(title, margins(-1, -2, 12));

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        boolean many = versions.size() > 1;
        int left = CHANGES;
        for (int r = 0; r < versions.size(); r++) {
            String v = versions.get(r);
            if (many) {
                LinearLayout head = new LinearLayout(context);
                head.setOrientation(LinearLayout.HORIZONTAL);
                head.setGravity(Gravity.BOTTOM);
                head.addView(text(v, 14, Color.argb(178, 255, 255, 255), true));
                if (r == 0) {
                    TextView latest = text("LATEST", 10.5f, NativeTheme.accent, true);
                    latest.setLetterSpacing(0.16f);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.leftMargin = dp(8);
                    head.addView(latest, lp);
                }
                body.addView(head, margins(-1, -2, r == 0 ? 4 : 24));
            }
            JSONArray sections = notes.optJSONArray(v);
            for (int s = 0; sections != null && s < sections.length() && left > 0; s++) {
                JSONObject sec = sections.optJSONObject(s);
                if (sec == null) continue;
                TextView h = text(sec.optString("title").toUpperCase(), 12, NativeTheme.accent, true);
                h.setLetterSpacing(0.18f);
                body.addView(h, margins(-1, -2, many || s > 0 ? 14 : 4));
                JSONArray items = sec.optJSONArray("items");
                for (int i = 0; items != null && i < items.length() && left > 0; i++, left--) {
                    LinearLayout row = new LinearLayout(context);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    TextView dot = text("•", 15, NativeTheme.accent, true);
                    row.addView(dot, new LinearLayout.LayoutParams(dp(18), -2));
                    TextView t = text(items.optString(i), 15, Color.argb(225, 255, 255, 255), false);
                    t.setLineSpacing(0f, 1.25f);
                    row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
                    body.addView(row, margins(-1, -2, 8));
                }
            }
        }
        scroll = new ScrollView(context);
        scroll.setFocusable(false);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(24));
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        // the notes take what is left of the card's height once the heading and the button are in
        int room = maxH - dp(30 + 26 + 12 + 26 + 14 + 18 + 36 + 20);
        card.addView(scroll, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = dp(16); }});
        scroll.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
        final int cap = room;
        body.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int want = Math.min(cap, b - t);
            if (scroll.getLayoutParams().height != want) {
                scroll.getLayoutParams().height = want;
                scroll.post(scroll::requestLayout);
            }
        });

        button = text(buttonLabel, 13, Color.BLACK, true);
        button.setGravity(Gravity.CENTER);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(Color.WHITE);
        pill.setCornerRadius(dp(17));
        button.setBackground(pill);
        button.setPadding(dp(20), 0, dp(20), 0);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, dp(34));
        bp.topMargin = dp(18);
        bp.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(button, bp);
        button.setOnClickListener(v -> close());
        setOnClickListener(v -> close());
        card.setClickable(true);
    }

    private int dp(float v) {
        return Math.round(v * density * (tv ? TV_SCALE : 1f));
    }

    private LinearLayout.LayoutParams margins(int w, int h, float top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top);
        return p;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        if (tv) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * density * TV_SCALE);
        else t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(NativeFonts.face(getContext(), bold ? 700 : 400));
        t.setIncludeFontPadding(false);
        return t;
    }

    private void step(int dy) {
        View body = scroll.getChildAt(0);
        int max = body == null ? 0 : Math.max(0, body.getHeight() - scroll.getHeight());
        int to = Math.max(0, Math.min(max, scroll.getScrollY() + dy));
        scroll.smoothScrollTo(0, to);
    }

    private boolean closed;

    /** Back: close the notes if they are open; true when they were. */
    static boolean closeIfOpen(Activity activity) {
        ViewGroup content = activity == null ? null : activity.findViewById(android.R.id.content);
        if (content == null) return false;
        for (int i = content.getChildCount() - 1; i >= 0; i--) {
            View c = content.getChildAt(i);
            if (c instanceof NativeWhatsNewView) {
                ((NativeWhatsNewView) c).close();
                return true;
            }
        }
        return false;
    }

    private void close() {
        if (closed) return;
        closed = true;
        animate().alpha(0f).setDuration(NativeMotion.dur(140)).withEndAction(() -> {
            ViewGroup p = (ViewGroup) getParent();
            if (p != null) p.removeView(this);
            done.run();
        }).start();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) step(dp(140));
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) step(-dp(140));
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                // close on the release, so the key-up does not reach the page behind
                if (!down) close();
                return true;
            default:
                // left / right and the rest do nothing while the notes are up
                return true;
        }
    }

    // ---- when to show ----

    private static boolean shownThisRun;

    /** Show the notes if this set has not been closed before. Call on the UI thread once Home is up. */
    static void maybeShow(Activity activity) {
        open(activity, false);
    }

    /** Settings > Account > What's new: show the notes now, seen or not. */
    static void show(Activity activity) {
        open(activity, true);
    }

    private static void open(Activity activity, boolean always) {
        if (activity == null || (!always && shownThisRun)) return;
        try {
            Context c = activity.getApplicationContext();
            String version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
            if (version == null || version.isEmpty()) return;
            JSONObject notes = readNotes(c);
            if (notes == null) return;
            List<String> run = recent(notes, version, CHANGES);
            if (run.isEmpty()) return;
            JSONObject shown = new JSONObject();
            for (String v : run) shown.put(v, notes.opt(v));
            String fingerprint = "native:" + Integer.toHexString(shown.toString().hashCode());
            PlayerMemory memory = new PlayerMemory(new AppPrefs(c), NativeUserData.INSTANCE.dataPrefix(NativeUserData.NATIVE_ONLY),
                com.servermanagerportal.mediaplayer.data.PlayerSettingsModel.INSTANCE::defaults, System::currentTimeMillis);
            if (!always && fingerprint.equals(memory.apkWhatsNewSeen())) return;
            shownThisRun = true;
            String locale = new AppPrefs(c).get(NativeUserData.INSTANCE.dataPrefix(NativeUserData.NATIVE_ONLY) + "discoverUiLocale");
            Strings s = Strings.Companion.forLocale(c, locale != null ? locale : "en");
            java.util.Map<String, Object> none = Collections.emptyMap();
            ViewGroup content = activity.findViewById(android.R.id.content);
            if (content == null) return;
            for (int i = 0; i < content.getChildCount(); i++) if (content.getChildAt(i) instanceof NativeWhatsNewView) return; // already open
            final View[] before = {activity.getCurrentFocus()};
            NativeWhatsNewView view = new NativeWhatsNewView(activity, version, run, notes,
                s.t("mediaPlayerPage.apkWhatsNewTitle", none), s.t("mediaPlayerPage.apkWhatsNewContinue", none), () -> {
                    memory.markApkWhatsNewSeen(fingerprint);
                    if (before[0] != null && before[0].isAttachedToWindow()) before[0].requestFocus();
                });
            content.addView(view, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            view.setAlpha(0f);
            view.animate().alpha(1f).setDuration(NativeMotion.dur(160)).start();
            view.requestFocus();
        } catch (Throwable t) {
            SpLog.swallowed(t);
        }
    }

    private static JSONObject readNotes(Context c) {
        try (InputStream in = c.getAssets().open("whats-new.json")) {
            byte[] all = new byte[in.available()];
            int n = 0;
            while (n < all.length) {
                int r = in.read(all, n, all.length - n);
                if (r < 0) break;
                n += r;
            }
            return new JSONObject(new String(all, 0, n, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private static int[] parts(String v) {
        String[] p = v.trim().replaceFirst("^[vV]", "").split("[.+-]");
        int[] out = new int[3];
        for (int i = 0; i < 3 && i < p.length; i++) {
            try {
                out[i] = Integer.parseInt(p[i]);
            } catch (NumberFormatException ignored) {
                out[i] = 0;
            }
        }
        return out;
    }

    private static int compare(String a, String b) {
        int[] x = parts(a), y = parts(b);
        for (int i = 0; i < 3; i++) if (x[i] != y[i]) return Integer.compare(x[i], y[i]);
        return 0;
    }

    /** The releases at or below [version], newest first, that together hold the last [changes] changes. */
    static List<String> recent(JSONObject notes, String version, int changes) {
        List<String> all = new ArrayList<>();
        java.util.Iterator<String> it = notes.keys();
        while (it.hasNext()) {
            String v = it.next();
            if (count(notes.optJSONArray(v)) > 0 && compare(v, version) <= 0) all.add(v);
        }
        Collections.sort(all, (a, b) -> compare(b, a));
        List<String> run = new ArrayList<>();
        int held = 0;
        for (String v : all) {
            if (held >= changes) break;
            run.add(v);
            held += count(notes.optJSONArray(v));
        }
        return run;
    }

    private static int count(JSONArray sections) {
        int n = 0;
        for (int i = 0; sections != null && i < sections.length(); i++) {
            JSONObject sec = sections.optJSONObject(i);
            JSONArray items = sec == null ? null : sec.optJSONArray("items");
            if (items != null) n += items.length();
        }
        return n;
    }
}
