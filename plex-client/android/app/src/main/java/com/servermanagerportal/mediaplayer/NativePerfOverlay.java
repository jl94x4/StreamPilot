package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * The TV diagnostics frame meter (web: PlayerPerfOverlay, Settings → Display → Diagnostics), drawn natively so it also
 * measures presses on native screens. After every D-pad press (not a repeat) it times the display frames for 800 ms and
 * shows the slowest frame and the dropped-frame count, last press and average of the last ten. Off unless the page says so.
 */
final class NativePerfOverlay extends LinearLayout {

    private static final int SAMPLE_MS = 800;
    private static final double FRAME_MS = 1000.0 / 60.0;
    /** The one live overlay, so the activity's key hook can reach it without a lookup. */
    private static volatile NativePerfOverlay live;

    private final TextView title;
    private final TextView lineA;
    private final TextView lineB;
    private final TextView flags;
    private final ArrayList<double[]> history = new ArrayList<>();
    private double[] last;
    private String flagsText = "";
    private int run;
    private final float u;

    private NativePerfOverlay(Context context) {
        super(context);
        u = context.getResources().getDisplayMetrics().widthPixels / 1920f;
        setOrientation(VERTICAL);
        setPadding(Math.round(18 * u), Math.round(14 * u), Math.round(18 * u), Math.round(14 * u));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(209, 0, 0, 0));
        bg.setCornerRadius(16 * u);
        setBackground(bg);
        setFocusable(false);
        title = text(context, 15, 500, Color.argb(140, 255, 255, 255));
        title.setText("REMOTE PRESS");
        title.setLetterSpacing(0.14f);
        lineA = text(context, 18, 400, Color.WHITE);
        lineB = text(context, 18, 400, Color.WHITE);
        flags = text(context, 15.6f, 400, Color.argb(140, 255, 255, 255));
        addView(title);
        addView(lineA);
        addView(lineB);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-2, Math.round(15.6f * 1.45f * u));
        fp.topMargin = Math.round(6 * u);
        addView(flags, fp);
        render();
    }

    private TextView text(Context c, float px, int weight, int color) {
        TextView t = new TextView(c);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px * u);
        t.setTypeface(NativeFonts.face(c, weight));
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setLayoutParams(new LinearLayout.LayoutParams(-2, Math.round(px * 1.45f * u)));
        return t;
    }

    // ---- show / hide ----

    static void set(Activity activity, boolean on, String flagsLine) {
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                ViewGroup root = activity.findViewById(android.R.id.content);
                if (root == null) return;
                NativePerfOverlay cur = live;
                if (!on) {
                    if (cur != null) {
                        root.removeView(cur);
                        live = null;
                    }
                    return;
                }
                if (cur == null) {
                    cur = new NativePerfOverlay(activity);
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
                    float u = cur.u;
                    lp.leftMargin = Math.round(20 * u);
                    lp.bottomMargin = Math.round(20 * u);
                    root.addView(cur, lp);
                    live = cur;
                }
                cur.flagsText = flagsLine == null ? "" : flagsLine;
                cur.render();
                cur.setTranslationZ(1000f);
                cur.bringToFront();
            } catch (Throwable t) {
                android.util.Log.w("SPSwallowed", "NativePerfOverlay " + t.getClass().getSimpleName());
            }
        });
    }

    /** Called from the activity for every key event; cheap when the overlay is off. */
    static void onKey(KeyEvent e) {
        NativePerfOverlay o = live;
        if (o == null || e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() != 0) return;
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
                || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
            o.sample();
        }
    }

    // ---- measuring ----

    private void sample() {
        final int mine = ++run;
        final ArrayList<Double> deltas = new ArrayList<>();
        final long[] state = new long[]{0, 0}; // start, previous (nanos)
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                if (mine != run || live != NativePerfOverlay.this) return;
                if (state[0] == 0) {
                    state[0] = frameTimeNanos;
                    state[1] = frameTimeNanos;
                } else {
                    deltas.add((frameTimeNanos - state[1]) / 1e6);
                    state[1] = frameTimeNanos;
                }
                if ((frameTimeNanos - state[0]) / 1e6 < SAMPLE_MS) {
                    Choreographer.getInstance().postFrameCallback(this);
                    return;
                }
                double worst = 0;
                double dropped = 0;
                for (double d : deltas) {
                    worst = Math.max(worst, d);
                    dropped += Math.max(0, Math.round(d / FRAME_MS) - 1);
                }
                last = new double[]{worst, dropped};
                history.add(last);
                while (history.size() > 10) history.remove(0);
                render();
            }
        });
    }

    // ---- drawing ----

    private void render() {
        flags.setText(flagsText);
        if (last == null) {
            lineA.setText("Press a direction on the remote…");
            lineB.setVisibility(GONE);
            return;
        }
        lineB.setVisibility(VISIBLE);
        lineA.setText(row("Last: slowest ", Math.round(last[0]), " ms", " · dropped ", Math.round(last[1])));
        double w = 0;
        double d = 0;
        for (double[] h : history) {
            w += h[0];
            d += h[1];
        }
        int n = history.size();
        lineB.setText(row("Avg of " + n + ": slowest ", n == 0 ? 0 : Math.round(w / n), " ms", " · dropped ", n == 0 ? 0 : Math.round(d / n)));
    }

    private CharSequence row(String a, long worst, String unit, String b, long dropped) {
        SpannableStringBuilder s = new SpannableStringBuilder(a);
        strong(s, worst + unit);
        s.append(b);
        strong(s, String.valueOf(dropped));
        return s;
    }

    private void strong(SpannableStringBuilder s, String v) {
        int from = s.length();
        s.append(v);
        s.setSpan(new ForegroundColorSpan(Color.rgb(247, 198, 0)), from, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        s.setSpan(new FaceSpan(NativeFonts.face(getContext(), 600)), from, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static final class FaceSpan extends MetricAffectingSpan {
        private final Typeface face;

        FaceSpan(Typeface face) {
            this.face = face;
        }

        @Override
        public void updateDrawState(TextPaint p) {
            p.setTypeface(face);
        }

        @Override
        public void updateMeasureState(TextPaint p) {
            p.setTypeface(face);
        }
    }
}
