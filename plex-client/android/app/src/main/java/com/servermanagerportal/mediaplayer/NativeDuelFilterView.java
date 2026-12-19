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
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * What to Watch's Duel set-up: rows of chips (show, genre, era, length, rating, "because you watched") so the bracket is built from what
 * the viewer feels like watching right now. Up / Down moves between rows, Left / Right between chips, OK picks a chip; the last row has
 * Start duel and Surprise me. A live count says how many titles fit. Back closes it.
 */
final class NativeDuelFilterView extends FrameLayout {
    interface Host {
        /** How many titles the filter (JSON: type, genre, decade, length, rating, like) leaves. */
        int count(JSONObject filter);
        void start(JSONObject filter, boolean surprise);
    }

    private static final class Row {
        String id, label;
        List<String> names = new ArrayList<>();
        List<String> values = new ArrayList<>();
        List<TextView> chips = new ArrayList<>();
        HorizontalScrollView scroll;
        int selected;
    }

    private final float density;
    private final Host host;
    private final List<Row> rows = new ArrayList<>();
    private final TextView count;
    private final TextView[] buttons = new TextView[2];
    private int fr, fc; // focused row / chip; row == rows.size() is the button row
    private boolean closed;

    private NativeDuelFilterView(Context context, JSONObject options, Host host) {
        super(context);
        this.host = host;
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        density = (dm.widthPixels / 1920f) * 1.6f;
        setClickable(true);
        setFocusable(true);
        setBackgroundColor(Color.rgb(8, 10, 14));

        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(110), dp(30), dp(110), dp(20));
        addView(col, new LayoutParams(-1, -1));
        TextView h = text("DUEL", 14, NativeTheme.accent, true);
        h.setLetterSpacing(0.2f);
        col.addView(h);
        TextView title = text("What are you in the mood for?", 28, Color.WHITE, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.topMargin = dp(8); tp.bottomMargin = dp(18);
        col.addView(title, tp);

        addRow(col, "type", "Show", new String[] {"Anything", "Movies", "Shows"}, new String[] {"both", "movie", "show"});
        JSONArray g = options.optJSONArray("genres");
        if (g != null && g.length() > 0) {
            List<String> n = new ArrayList<>(), v = new ArrayList<>();
            n.add("Any genre"); v.add("");
            for (int i = 0; i < g.length(); i++) { n.add(g.optString(i)); v.add(g.optString(i)); }
            addRow(col, "genre", "Genre", n.toArray(new String[0]), v.toArray(new String[0]));
        }
        JSONArray d = options.optJSONArray("decades");
        if (d != null && d.length() > 0) {
            List<String> n = new ArrayList<>(), v = new ArrayList<>();
            n.add("Any era"); v.add("0");
            for (int i = 0; i < d.length(); i++) { int dec = d.optInt(i); n.add(dec <= 1970 ? "Before 1980" : "The " + dec + "s"); v.add(String.valueOf(dec)); }
            addRow(col, "decade", "Era", n.toArray(new String[0]), v.toArray(new String[0]));
        }
        addRow(col, "length", "Length", new String[] {"Any length", "Under 90 min", "2 hours or more"}, new String[] {"any", "short", "long"});
        addRow(col, "rating", "Rated", new String[] {"Any rating", "7 and up", "8 and up"}, new String[] {"0", "7", "8"});
        JSONArray likes = options.optJSONArray("likes");
        if (likes != null && likes.length() > 0) {
            List<String> n = new ArrayList<>(), v = new ArrayList<>();
            n.add("Anything"); v.add("");
            for (int i = 0; i < likes.length(); i++) { JSONObject o = likes.optJSONObject(i); if (o != null) { n.add(o.optString("title")); v.add(o.optString("key")); } }
            addRow(col, "like", "Like", n.toArray(new String[0]), v.toArray(new String[0]));
        }

        count = text("", 16, Color.argb(190, 255, 255, 255), false);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
        cp.topMargin = dp(16);
        col.addView(count, cp);
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.topMargin = dp(14);
        col.addView(bar, bp);
        String[] labels = {"Start duel", "Surprise me"};
        for (int i = 0; i < 2; i++) {
            TextView b = text(labels[i], 18, Color.WHITE, true);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(34), dp(12), dp(34), dp(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = lp.rightMargin = dp(10);
            bar.addView(b, lp);
            buttons[i] = b;
            final int idx = i;
            b.setOnClickListener(v -> { fr = rows.size(); fc = idx; paint(); activate(); });
        }
        TextView hint = text("Left or Right to move  ·  OK to choose  ·  Back to leave", 14, Color.argb(140, 255, 255, 255), false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.topMargin = dp(14);
        col.addView(hint, hlp);
        fr = rows.size(); fc = 0;
        paint();
    }

    private void addRow(LinearLayout col, String id, String label, String[] names, String[] values) {
        Row r = new Row();
        r.id = id; r.label = label;
        for (String n : names) r.names.add(n);
        for (String v : values) r.values.add(v);
        LinearLayout line = new LinearLayout(getContext());
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = text(label.toUpperCase(java.util.Locale.US), 12, Color.argb(150, 255, 255, 255), true);
        l.setLetterSpacing(0.12f);
        line.addView(l, new LinearLayout.LayoutParams(dp(110), -2));
        HorizontalScrollView sv = new HorizontalScrollView(getContext());
        sv.setHorizontalScrollBarEnabled(false);
        sv.setFocusable(false);
        LinearLayout chips = new LinearLayout(getContext());
        chips.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < names.length; i++) {
            TextView c = text(names[i], 15, Color.WHITE, true);
            c.setGravity(Gravity.CENTER);
            c.setSingleLine(true);
            c.setPadding(dp(16), dp(8), dp(16), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            chips.addView(c, lp);
            r.chips.add(c);
            final int row = rows.size(), idx = i;
            c.setOnClickListener(v -> { fr = row; fc = idx; rows.get(row).selected = idx; paint(); });
        }
        sv.addView(chips);
        r.scroll = sv;
        line.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(9);
        col.addView(line, rp);
        rows.add(r);
    }

    private int dp(float v) { return Math.round(v * density * 0.86f); }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * density * 0.86f);
        t.setTextColor(color);
        t.setTypeface(NativeFonts.face(getContext(), bold ? 700 : 400));
        t.setIncludeFontPadding(false);
        return t;
    }

    private JSONObject filter() {
        JSONObject f = new JSONObject();
        try {
            for (Row r : rows) f.put(r.id, r.values.get(r.selected));
        } catch (Exception ignored) { }
        return f;
    }

    private void paint() {
        for (int ri = 0; ri < rows.size(); ri++) {
            Row r = rows.get(ri);
            for (int ci = 0; ci < r.chips.size(); ci++) {
                TextView c = r.chips.get(ci);
                boolean sel = ci == r.selected, focus = ri == fr && ci == fc;
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(dp(20));
                g.setColor(sel ? NativeTheme.accent : Color.argb(36, 255, 255, 255));
                g.setStroke(Math.max(2, dp(3)), focus ? Color.WHITE : Color.TRANSPARENT);
                c.setBackground(g);
                c.setTextColor(sel ? Color.rgb(11, 15, 25) : Color.WHITE);
                if (focus) {
                    final View cv = c; final HorizontalScrollView sv = r.scroll;
                    sv.post(() -> sv.smoothScrollTo(Math.max(0, cv.getLeft() - dp(220)), 0));
                }
            }
        }
        for (int i = 0; i < 2; i++) {
            boolean focus = fr == rows.size() && fc == i;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(26));
            g.setColor(i == 0 ? NativeTheme.accent : Color.argb(46, 255, 255, 255));
            g.setStroke(Math.max(2, dp(3)), focus ? Color.WHITE : Color.TRANSPARENT);
            buttons[i].setBackground(g);
            buttons[i].setTextColor(i == 0 ? Color.rgb(11, 15, 25) : Color.WHITE);
        }
        int n = host.count(filter());
        count.setText(n >= 2 ? n + " titles fit" + (n < 8 ? ", so a smaller bracket" : "") : "Nothing fits all of that yet");
    }

    private void activate() {
        if (fr < rows.size()) {
            rows.get(fr).selected = fc;
            paint();
            return;
        }
        boolean surprise = fc == 1;
        JSONObject f = filter();
        if (!surprise && host.count(f) < 2) return;
        close();
        host.start(f, surprise);
    }

    static void open(Activity activity, JSONObject options, Host host) {
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        NativeDuelFilterView v = new NativeDuelFilterView(activity, options, host);
        content.addView(v, new ViewGroup.LayoutParams(-1, -1));
        v.requestFocus();
    }

    static boolean closeIfOpen(Activity activity) {
        ViewGroup content = activity == null ? null : activity.findViewById(android.R.id.content);
        if (content == null) return false;
        for (int i = content.getChildCount() - 1; i >= 0; i--) {
            View c = content.getChildAt(i);
            if (c instanceof NativeDuelFilterView) { ((NativeDuelFilterView) c).close(); return true; }
        }
        return false;
    }

    private void close() {
        if (closed) return;
        closed = true;
        ViewGroup p = (ViewGroup) getParent();
        if (p != null) p.removeView(this);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int total = rows.size() + 1;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down && fr > 0) { fr--; fc = Math.min(fc, rows.get(fr).chips.size() - 1); paint(); }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down && fr < total - 1) { fr++; fc = fr == rows.size() ? Math.min(fc, 1) : Math.min(fc, rows.get(fr).chips.size() - 1); paint(); }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (down && fc > 0) { fc--; paint(); }
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down) { int max = fr == rows.size() ? 1 : rows.get(fr).chips.size() - 1; if (fc < max) { fc++; paint(); } }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                if (!down) activate();
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                if (!down) close();
                return true;
            default: return true;
        }
    }
}
