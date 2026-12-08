package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The File Info screen (web: PlayerFileInfo): the title's artwork dimmed full screen, the title, summary, release date and one block
 * per file (File, Size, Video, Audio lines, Subtitles) centred and scrollable. Up / Down scroll, Select or Back close.
 */
final class NativeInfoView extends FrameLayout {
    interface Listener {
        void onClose();
    }

    private final Listener listener;
    private long shownAt;
    private final NativeHomeImages images;
    private final float s;
    private final ImageView art;
    private final ScrollView scroll;
    private final LinearLayout column;

    NativeInfoView(Context context, NativeHomeImages images, Listener listener) {
        super(context);
        this.images = images;
        this.listener = listener;
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        s = dm.widthPixels / 1920f;
        setVisibility(GONE);
        setClickable(true);
        setFocusable(true);
        setBackgroundColor(Color.rgb(11, 13, 18));
        art = new ImageView(context);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setAlpha(0.28f);
        addView(art, new LayoutParams(-1, -1));
        View scrim = new View(context);
        scrim.setBackgroundColor(Color.argb(120, 0, 0, 0));
        addView(scrim, new LayoutParams(-1, -1));
        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(px(120), px(100), px(120), px(100));
        scroll.addView(column, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, new LayoutParams(-1, -1));
        CloseButton close = new CloseButton(context);
        LayoutParams cl = new LayoutParams(px(50), px(50));
        cl.gravity = Gravity.TOP | Gravity.END;
        cl.topMargin = px(30);
        cl.rightMargin = px(30);
        addView(close, cl);
    }

    /** Accent colour for the Selected pill (the page's --tv-accent); set from the page JSON. */
    private int accent = Color.rgb(247, 198, 0);

    /** A rounded pill behind a run of text: fills with [fill], text black and bold, [padX] / [padY] around it, [size] text px. */
    private static final class PillSpan extends android.text.style.ReplacementSpan {
        private final int fill, padX, padY, size;
        PillSpan(int fill, int padX, int padY, int size) { this.fill = fill; this.padX = padX; this.padY = padY; this.size = size; }
        private android.graphics.Paint pill(android.graphics.Paint base) {
            android.graphics.Paint p = new android.graphics.Paint(base);
            p.setTextSize(size); p.setTypeface(Typeface.create(base.getTypeface(), Typeface.BOLD)); p.setLetterSpacing(0.08f);
            return p;
        }
        @Override public int getSize(android.graphics.Paint paint, CharSequence text, int start, int end, android.graphics.Paint.FontMetricsInt fm) {
            return Math.round(pill(paint).measureText(text, start, end)) + padX * 2;
        }
        @Override public void draw(android.graphics.Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, android.graphics.Paint paint) {
            android.graphics.Paint p = pill(paint);
            float w = p.measureText(text, start, end);
            android.graphics.Paint.FontMetrics m = p.getFontMetrics();
            float h = (m.descent - m.ascent) + padY * 2;
            float cy = (top + bottom) / 2f;
            android.graphics.Paint bg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            bg.setColor(fill);
            c.drawRoundRect(x, cy - h / 2, x + w + padX * 2, cy + h / 2, h / 2, h / 2, bg);
            p.setColor(Color.BLACK);
            c.drawText(text, start, end, x + padX, cy - (m.ascent + m.descent) / 2, p);
        }
    }

    /** The web's close button: a 50-unit circle, black at 50 %, a white X, 30 units from the top right corner. */
    private final class CloseButton extends android.view.View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        CloseButton(Context c) { super(c); }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), r = w / 2;
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(Color.argb(128, 0, 0, 0));
            c.drawCircle(r, r, r, paint);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setColor(Color.WHITE);
            paint.setStrokeWidth(Math.max(2f, w * 0.05f));
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            float a = w * 0.32f, b = w * 0.68f;
            c.drawLine(a, a, b, b, paint);
            c.drawLine(a, b, b, a, paint);
        }
    }

    private static final class View extends android.view.View {
        View(Context c) { super(c); }
    }

    private int px(float v) {
        return Math.round(v * s);
    }

    private TextView text(CharSequence t, float sizePx, int color, boolean bold) {
        TextView v = new TextView(getContext());
        v.setText(t);
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(sizePx));
        v.setTypeface(NativeFonts.custom() ? NativeFonts.face(getContext(), bold ? 600 : 400) : (bold ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : Typeface.DEFAULT));
        v.setIncludeFontPadding(false);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        return v;
    }

    void setData(JSONObject o) {
        column.removeAllViews();
        String acc = o.optString("accent", "");
        if (acc.matches("\\d+ \\d+ \\d+")) { String[] q = acc.split(" "); accent = Color.rgb(Integer.parseInt(q[0]), Integer.parseInt(q[1]), Integer.parseInt(q[2])); }
        String artUrl = o.optString("art", "");
        art.setImageDrawable(null);
        if (!artUrl.isEmpty()) images.get(artUrl, px(1280), px(720), bmp -> { if (bmp != null) art.setImageBitmap(bmp); });
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(px(1500), -2);
        column.addView(text(o.optString("title"), 64, Color.WHITE, true), wide);
        String summary = o.optString("summary", "");
        if (!summary.isEmpty()) {
            TextView t = text(summary, 28, 0xD9FFFFFF, false);
            t.setMaxLines(3);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setLineSpacing(0, 1.35f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(1200), -2);
            lp.topMargin = px(28);
            column.addView(t, lp);
        }
        String released = o.optString("released", "");
        if (!released.isEmpty()) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(1500), -2);
            lp.topMargin = px(20);
            column.addView(text(o.optString("releasedLabel") + ": " + released, 28, 0xD9FFFFFF, false), lp);
        }
        JSONArray blocks = o.optJSONArray("files");
        for (int b = 0; blocks != null && b < blocks.length(); b++) {
            JSONArray lines = blocks.optJSONArray(b);
            LinearLayout box = new LinearLayout(getContext());
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            for (int i = 0; lines != null && i < lines.length(); i++) {
                JSONObject l = lines.optJSONObject(i);
                SpannableStringBuilder sb = new SpannableStringBuilder();
                int from = sb.length();
                sb.append(l.optString("l"));
                sb.setSpan(new ForegroundColorSpan(0x8CFFFFFF), from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.append(" : ").append(l.optString("v"));
                if (l.optBoolean("sel")) {
                    // the web's pill: ml-2, rounded-full, accent fill, black, 12px black uppercase with wide tracking
                    sb.append(" ");
                    int pf = sb.length();
                    sb.append(l.optString("selLabel").toUpperCase());
                    sb.setSpan(new PillSpan(accent, px(10), px(4), px(22)), pf, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                TextView t = text(sb, 32, 0xE6FFFFFF, false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(1500), -2);
                lp.topMargin = px(i == 0 ? 0 : 12);
                box.addView(t, lp);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(1500), -2);
            lp.topMargin = px(40);
            column.addView(box, lp);
        }
        scroll.scrollTo(0, 0);
        if (getVisibility() != VISIBLE) {
            setAlpha(0f);
            setVisibility(VISIBLE);
            animate().alpha(1f).setDuration(140).start();
            bringToFront();
            requestFocus();
            shownAt = android.os.SystemClock.uptimeMillis();
        }
    }

    void hideInfo() {
        animate().cancel();
        setAlpha(1f);
        setVisibility(GONE);
        column.removeAllViews();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (getVisibility() != VISIBLE) return super.dispatchKeyEvent(e);
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) scroll.smoothScrollBy(0, (code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1) * Math.round(scroll.getHeight() * 0.4f));
            return true;
        }
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (e.getAction() == KeyEvent.ACTION_UP && android.os.SystemClock.uptimeMillis() - shownAt > 600) listener.onClose();
            return true;
        }
        return true;
    }
}
