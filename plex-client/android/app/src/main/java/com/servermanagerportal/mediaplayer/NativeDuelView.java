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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * What to Watch's duel: two posters side by side, Left / Right keeps one, the loser is out; a bracket of eight is three
 * choices. The winner's title page opens. Back closes it.
 */
final class NativeDuelView extends FrameLayout {
    interface Done { void winner(JSONObject card); }

    private final float density;
    private final NativeHomeImages images;
    private final Done done;
    private List<JSONObject> round;
    private final List<JSONObject> next = new ArrayList<>();
    private int pair;
    private int side; // 0 left, 1 right
    private final ImageView[] poster = new ImageView[2];
    private final LinearLayout[] box = new LinearLayout[2];
    private final TextView[] name = new TextView[2];
    private final TextView[] line = new TextView[2];
    private final TextView heading, hint;
    private boolean closed;
    private final String theme;

    private NativeDuelView(Context context, List<JSONObject> cards, String theme, Done done) {
        super(context);
        this.theme = theme == null ? "" : theme.toUpperCase(java.util.Locale.US);
        this.done = done;
        this.round = new ArrayList<>(cards);
        images = new NativeHomeImages(context.getApplicationContext());
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        density = (dm.widthPixels / 1920f) * 1.6f;
        setClickable(true);
        setFocusable(true);
        setBackgroundColor(Color.rgb(8, 10, 14));

        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        addView(col, new LayoutParams(-1, -1));
        heading = text("", 14, NativeTheme.accent, true);
        heading.setLetterSpacing(0.2f);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-2, -2);
        hp.topMargin = dp(34);
        col.addView(heading, hp);
        TextView title = text("Which would you rather watch?", 28, Color.WHITE, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.topMargin = dp(8);
        col.addView(title, tp);

        LinearLayout pair = new LinearLayout(context);
        pair.setOrientation(LinearLayout.HORIZONTAL);
        pair.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP); // the posters line up even when one title wraps to two lines
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, 0, 1f);
        pp.topMargin = dp(22);
        col.addView(pair, pp);
        for (int i = 0; i < 2; i++) {
            LinearLayout b = new LinearLayout(context);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setGravity(Gravity.CENTER_HORIZONTAL);
            b.setPadding(dp(10), dp(10), dp(10), dp(12));
            ImageView p = new ImageView(context);
            p.setScaleType(ImageView.ScaleType.CENTER_CROP);
            p.setBackgroundColor(Color.rgb(30, 32, 40));
            b.addView(p, new LinearLayout.LayoutParams(dp(290), dp(435)));
            TextView n = text("", 17, Color.WHITE, true);
            n.setMaxLines(2);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            n.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(dp(290), -2);
            np.topMargin = dp(10);
            b.addView(n, np);
            TextView l = text("", 13, Color.argb(180, 255, 255, 255), false);
            l.setGravity(Gravity.CENTER);
            l.setMaxLines(1);
            l.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(290), -2);
            lp.topMargin = dp(4);
            b.addView(l, lp);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.leftMargin = bp.rightMargin = dp(22);
            pair.addView(b, bp);
            poster[i] = p; box[i] = b; name[i] = n; line[i] = l;
            final int which = i;
            b.setOnClickListener(v -> { side = which; pick(); });
        }
        hint = text("Left or Right to choose  ·  Back to leave", 14, Color.argb(150, 255, 255, 255), false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.bottomMargin = dp(26);
        col.addView(hint, hlp);
        show();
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

    private void paint() {
        for (int i = 0; i < 2; i++) {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(14));
            boolean on = i == side;
            g.setColor(on ? Color.argb(46, 255, 255, 255) : Color.TRANSPARENT);
            g.setStroke(Math.max(2, dp(3)), on ? NativeTheme.accent : Color.TRANSPARENT);
            box[i].setBackground(g);
            for (int k = 0; k < box[i].getChildCount(); k++) box[i].getChildAt(k).setAlpha(on ? 1f : 0.72f);
        }
    }

    private void show() {
        int total = round.size();
        int rounds = 0; for (int x = total; x > 1; x = (x + 1) / 2) rounds++;
        heading.setText((theme.isEmpty() ? "" : theme + "  ·  ") + (rounds <= 1 ? "FINAL" : "ROUND OF " + total) + "  ·  " + (pair / 2 + 1) + " OF " + ((total + 1) / 2));
        for (int i = 0; i < 2; i++) {
            JSONObject c = round.get(pair + i);
            name[i].setText(c.optString("title"));
            String sub = c.optString("sub");
            line[i].setText(sub);
            poster[i].setImageDrawable(null);
            String img = c.optString("img");
            if (!img.isEmpty()) images.load(img, poster[i], dp(290), dp(435));
        }
        paint();
        heading.requestLayout();
        invalidate();
    }

    private void pick() {
        next.add(round.get(pair + side));
        pair += 2;
        if (pair >= round.size() - (round.size() % 2)) {
            if (round.size() % 2 == 1) next.add(round.get(round.size() - 1));
            if (next.size() == 1) { JSONObject w = next.get(0); close(); done.winner(w); return; }
            round = new ArrayList<>(next);
            next.clear();
            pair = 0;
        }
        side = 0;
        show();
    }

    static void open(Activity activity, JSONArray cards, String theme, Done done) {
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null || cards.length() < 2) return;
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < cards.length(); i++) {
            JSONObject c = cards.optJSONObject(i);
            if (c != null) list.add(c);
        }
        if (list.size() % 2 == 1) list.remove(list.size() - 1);
        NativeDuelView v = new NativeDuelView(activity, list, theme, done);
        content.addView(v, new ViewGroup.LayoutParams(-1, -1));
        v.requestFocus();
    }

    static boolean closeIfOpen(Activity activity) {
        ViewGroup content = activity == null ? null : activity.findViewById(android.R.id.content);
        if (content == null) return false;
        for (int i = content.getChildCount() - 1; i >= 0; i--) {
            View c = content.getChildAt(i);
            if (c instanceof NativeDuelView) { ((NativeDuelView) c).close(); return true; }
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
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: if (down) { side = 0; paint(); } return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) { side = 1; paint(); } return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                if (!down) pick();
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                if (!down) close();
                return true;
            default: return true;
        }
    }
}
