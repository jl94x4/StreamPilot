package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The web's Manage dialog (PlayerManageDialog) for TV: one full-screen panel for Change artwork, Edit metadata, Fix match and
 * Play history. The navigator sends JSON (eyebrow, title/logo, tabs, one body, an action bar) and gets back key strings
 * ("close", "tab:poster", "tile:123", "save:{...}", ...). Measurements are the web dialog's computed layout at 1920 x 1080.
 */
final class NativeManageView extends FrameLayout {
    interface Listener {
        void onKey(String key);

        /** Any key press: the page's idle timer (screensaver) cannot see native keys. */
        void onActivity();
    }

    private static final int EMERALD = Color.rgb(52, 211, 153);

    private final Listener listener;
    private final NativeHomeImages images;
    private final float s;
    private final boolean phone;
    private final LinearLayout panel;
    private final LinearLayout titleBox;
    private final TextView eyebrow;
    private final FrameLayout closeBtn;
    private final ScrollView scroll;
    private final LinearLayout column;
    private final FrameLayout dock;
    private final View closeIcon;
    private LinearLayout bar;
    /** Change artwork has its own two-pane body in place of the scroll: the targets on the left, their pictures on the right. */
    private LinearLayout artRow;
    private ScrollView artRail, artMain;
    private View artRailSide, artMainSide;
    private String artHead = "", lastMain = "";
    private long shownAt;
    private final List<View> focusables = new ArrayList<>();
    private String focusWanted = "";
    private final List<EditText> inputs = new ArrayList<>();
    private final List<String> inputKeys = new ArrayList<>();

    NativeManageView(Context context, NativeHomeImages images, Listener listener) {
        super(context);
        this.images = images;
        this.listener = listener;
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        // The layout is drawn for a 1920-wide TV; a phone gets the same layout scaled so it reads at phone sizes.
        final boolean tv = (context.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_TYPE_MASK) == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
        phone = !tv;
        s = tv ? dm.widthPixels / 1920f : Math.min(dm.widthPixels, dm.heightPixels) / 520f;
        int sbId = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        final int statusBar = tv || sbId == 0 ? 0 : context.getResources().getDimensionPixelSize(sbId);
        setVisibility(GONE);
        setClickable(true);
        setBackgroundColor(Color.argb(179, 0, 0, 0));
        setClipChildren(false);

        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(rect(Color.argb(247, 16, 18, 22), 31.5f, 1, Color.argb(26, 255, 255, 255)));
        panel.setClipToOutline(true);
        panel.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), px(31.5f));
            }
        });
        LayoutParams plp = new LayoutParams(-1, -1);
        plp.setMargins(px(27), px(27) + statusBar, px(27), px(27));
        addView(panel, plp);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(px(37), px(27), px(37), px(18));
        titleBox = new LinearLayout(context);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        eyebrow = text("", 11, NativeTheme.gold, 900);
        eyebrow.setAllCaps(true);
        eyebrow.setLetterSpacing(0.22f);
        eyebrow.setGravity(Gravity.CENTER_VERTICAL);
        titleBox.addView(eyebrow, new LinearLayout.LayoutParams(-2, px(16.5f)));
        header.addView(titleBox, new LinearLayout.LayoutParams(0, -2, 1f));
        closeIcon = new View(context) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            { p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(px(2.2f)); }
            @Override
            protected void onDraw(Canvas c) {
                p.setColor(tag("black") != null ? Color.BLACK : Color.WHITE);
                float m = getWidth() * 0.12f, e = getWidth() - m;
                c.drawLine(m, m, e, e, p);
                c.drawLine(e, m, m, e, p);
            }
            private Object tag(String k) { return getTag(); }
        };
        closeBtn = new FrameLayout(context);
        closeBtn.addView(closeIcon, new LayoutParams(px(22.5f), px(22.5f), Gravity.CENTER));
        closeBtn.setBackground(rect(Color.argb(20, 255, 255, 255), 999, 0, 0));
        track(closeBtn, "close", "close");
        closeBtn.setOnFocusChangeListener((v, f) -> {
            closeBtn.setBackground(rect(f ? Color.WHITE : Color.argb(20, 255, 255, 255), 999, 0, 0));
            closeIcon.setTag(f ? "black" : null);
            closeIcon.invalidate();
        });
        header.addView(closeBtn, new LinearLayout.LayoutParams(px(49.5f), px(49.5f)));
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));

        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setPadding(px(37), px(9), px(37), px(27));
        scroll.addView(column, new ScrollView.LayoutParams(-1, -2));
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        dock = new FrameLayout(context);
        panel.addView(dock, new LinearLayout.LayoutParams(-1, -2));
    }

    private int px(float v) {
        return Math.round(v * s);
    }

    private GradientDrawable rect(int color, float radius, float stroke, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(radius));
        if (stroke > 0) d.setStroke(Math.max(1, px(stroke)), strokeColor);
        return d;
    }

    private TextView text(CharSequence t, float size, int color, int weight) {
        TextView v = new TextView(getContext());
        v.setText(t);
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * s);
        v.setTypeface(NativeFonts.custom() ? NativeFonts.face(getContext(), weight) : (weight >= 700 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT));
        v.setIncludeFontPadding(false);
        lineHeight(v, size <= 11.5f ? 16.5f : size <= 14f ? 18f : size <= 16f ? 22.5f : size <= 19f ? 27f : 36f);
        return v;
    }

    private void lineHeight(TextView v, float lh) {
        if (android.os.Build.VERSION.SDK_INT >= 28) v.setLineHeight(px(lh));
        else v.setLineSpacing(Math.max(0, px(lh) - v.getPaint().getFontMetricsInt(null)), 1f);
    }

    /** Make [v] a remote-focusable control that reports [key] on Select (ignoring the key-up of the press that opened the screen). */
    private void track(View v, String name, String key) {
        v.setFocusable(true);
        v.setClickable(true);
        v.setTag(R_KEY, name);
        v.setOnClickListener(x -> fire(key));
        focusables.add(v);
    }

    private static final int R_KEY = 0x7f0f0001;

    private void fire(String key) {
        if (android.os.SystemClock.uptimeMillis() - shownAt < 600) return;
        listener.onKey(key);
    }

    private LinearLayout.LayoutParams lp(int w, int h, float top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, h);
        l.topMargin = px(top);
        return l;
    }

    // ---- pieces ----------------------------------------------------------------------------------------------------

    private TextView pill(String label, boolean primary, boolean enabled, String key) {
        final TextView v = text(label, 15.75f, primary ? Color.BLACK : Color.WHITE, primary ? 900 : 700);
        v.setGravity(Gravity.CENTER);
        v.setPadding(px(primary ? 27 : 22.5f), 0, px(primary ? 27 : 22.5f), 0);
        final GradientDrawable idle = primary ? rect(NativeTheme.gold, 999, 0, 0) : rect(Color.argb(18, 255, 255, 255), 999, 1, Color.argb(26, 255, 255, 255));
        final GradientDrawable on = primary ? rect(Color.WHITE, 999, 4, NativeTheme.alpha(128, NativeTheme.gold)) : rect(Color.WHITE, 999, 1, Color.argb(26, 255, 255, 255));
        v.setBackground(idle);
        v.setAlpha(enabled ? 1f : 0.5f);
        if (enabled) {
            track(v, key, key);
            v.setOnFocusChangeListener((x, f) -> {
                v.setBackground(f ? on : idle);
                v.setTextColor(f ? Color.BLACK : (primary ? Color.BLACK : Color.WHITE));
            });
        }
        return v;
    }

    private View tabTrack(JSONArray tabs) {
        LinearLayout track = new LinearLayout(getContext());
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setPadding(px(5.5f), px(5.5f), px(5.5f), px(5.5f));
        track.setBackground(rect(Color.argb(13, 255, 255, 255), 999, 1, Color.argb(26, 255, 255, 255)));
        for (int i = 0; i < tabs.length(); i++) {
            JSONObject t = tabs.optJSONObject(i);
            final boolean on = t.optBoolean("on");
            final TextView v = text(t.optString("l"), 15.75f, on ? NativeTheme.gold : Color.WHITE, on ? 900 : 700);
            v.setGravity(Gravity.CENTER);
            v.setPadding(px(18), px(9), px(18), px(9));
            v.setSingleLine(true);
            v.setBackground(rect(on ? Color.argb(36, 255, 255, 255) : Color.TRANSPARENT, 999, 0, 0));
            track(v, t.optString("k"), t.optString("k"));
            v.setOnFocusChangeListener((x, f) -> {
                v.setBackground(rect(f ? Color.WHITE : on ? Color.argb(36, 255, 255, 255) : Color.TRANSPARENT, 999, 0, 0));
                v.setTextColor(f ? Color.BLACK : on ? NativeTheme.gold : Color.WHITE);
            });
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, px(40.5f));
            if (i > 0) l.leftMargin = px(4.5f);
            track.addView(v, l);
        }
        return track;
    }

    private void roundClip(View v, final float radius) {
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), px(radius));
            }
        });
    }

    private void picture(final ImageView iv, String url, final String fallback, int w, int h) {
        images.get(url, w, h, bmp -> {
            if (bmp != null) iv.setImageBitmap(bmp);
            else if (fallback != null && !fallback.isEmpty() && !fallback.equals(url)) images.get(fallback, w, h, b2 -> { if (b2 != null) iv.setImageBitmap(b2); });
        });
    }

    private View tile(JSONObject t, int w, int h, String ratio) {
        final FrameLayout box = new FrameLayout(getContext());
        final boolean sel = t.optBoolean("sel");
        box.setBackground(rect(Color.argb(10, 255, 255, 255), 0, 0, 0));
        roundClip(box, 18);
        ImageView iv = new ImageView(getContext());
        boolean logo = "logo".equals(ratio);
        iv.setScaleType(logo ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
        if (logo) {
            iv.setPadding(px(9), px(9), px(9), px(9));
            iv.setBackgroundColor(Color.argb(13, 255, 255, 255));
        }
        box.addView(iv, new LayoutParams(-1, -1));
        if (!t.optString("img").isEmpty()) picture(iv, t.optString("img"), t.optString("full"), w, h);
        if (sel) {
            FrameLayout badge = new FrameLayout(getContext());
            badge.setBackground(rect(EMERALD, 999, 0, 0));
            View tick = new View(getContext()) {
                private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                { p.setStyle(Paint.Style.STROKE); p.setColor(Color.BLACK); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeWidth(px(2.4f)); }
                @Override
                protected void onDraw(Canvas c) {
                    float u = getWidth() / 24f;
                    android.graphics.Path path = new android.graphics.Path();
                    path.moveTo(4 * u, 12.5f * u); path.lineTo(9.5f * u, 18 * u); path.lineTo(20 * u, 6.5f * u);
                    c.drawPath(path, p);
                }
            };
            badge.addView(tick, new LayoutParams(px(18), px(18), Gravity.CENTER));
            LayoutParams bl = new LayoutParams(px(27), px(27), Gravity.TOP | Gravity.RIGHT);
            bl.setMargins(0, px(9), px(9), 0);
            box.addView(badge, bl);
        }
        final GradientDrawable ringIdle = rect(Color.TRANSPARENT, 18, sel ? 3 : 1, sel ? EMERALD : Color.argb(26, 255, 255, 255));
        final GradientDrawable ringOn = rect(Color.TRANSPARENT, 18, 3, sel ? EMERALD : Color.WHITE);
        box.setForeground(ringIdle);
        if (!sel) track(box, t.optString("k"), t.optString("k"));
        else { box.setFocusable(false); }
        box.setOnFocusChangeListener((v, f) -> {
            box.setForeground(f ? ringOn : ringIdle);
            box.animate().scaleX(f ? 1.03f : 1f).scaleY(f ? 1.03f : 1f).setDuration(120).start();
            box.setTranslationZ(f ? px(6) : 0f); // above its neighbours (reordering the row's children shuffled the grid)
        });
        return box;
    }

    private View muted(String t) {
        TextView v = text(t, 15.75f, Color.WHITE, 400);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0, px(45), 0, px(45));
        return v;
    }

    private EditText input(String name, String value, String hint, boolean area, boolean numeric) {
        final EditText e = new EditText(getContext());
        e.setText(value);
        e.setHint(hint);
        e.setHintTextColor(Color.argb(77, 255, 255, 255));
        e.setTextColor(Color.WHITE);
        e.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16 * s);
        e.setTypeface(NativeFonts.custom() ? NativeFonts.face(getContext(), 400) : Typeface.DEFAULT);
        e.setIncludeFontPadding(false);
        e.setPadding(px(18), px(13.5f), px(18), px(13.5f));
        e.setBackground(rect(Color.argb(13, 255, 255, 255), 18, 1, Color.argb(26, 255, 255, 255)));
        if (area) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            e.setGravity(Gravity.TOP | Gravity.START);
            e.setMinLines(5);
            e.setMaxLines(5);
        } else {
            e.setSingleLine(true);
            e.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT);
            e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        }
        e.setFocusable(true);
        e.setFocusableInTouchMode(true);
        e.setTag(R_KEY, name);
        focusables.add(e);
        e.setOnFocusChangeListener((v, f) -> e.setBackground(f
            ? rect(Color.argb(20, 255, 255, 255), 18, 2, NativeTheme.alpha(153, NativeTheme.gold))
            : rect(Color.argb(13, 255, 255, 255), 18, 1, Color.argb(26, 255, 255, 255))));
        inputs.add(e);
        inputKeys.add(name);
        return e;
    }

    private JSONObject inputsJson() {
        JSONObject o = new JSONObject();
        for (int i = 0; i < inputs.size(); i++) {
            try { o.put(inputKeys.get(i), inputs.get(i).getText().toString()); } catch (Exception ignored) { SpLog.swallowed(ignored); }
        }
        return o;
    }

    private void addBody(JSONObject body, String wantFocus) {
        String t = body.optString("t");
        // TV: the panel's inner width at 1920; phone: the real screen width less the panel margins and padding.
        int contentW = phone ? getResources().getDisplayMetrics().widthPixels - 2 * px(27) - 2 * px(37) : px(1792);
        if ("msg".equals(t)) {
            column.addView(muted(body.optString("text")), new LinearLayout.LayoutParams(-1, -2));
        } else if ("grid".equals(t)) {
            JSONArray tiles = body.optJSONArray("tiles");
            int cols = phone ? 2 : body.optInt("cols", 4);
            String ratio = body.optString("ratio", "art");
            int gap = px(18);
            int w = (contentW - gap * (cols - 1)) / cols;
            int h = "poster".equals(ratio) ? Math.round(w * 1.5f) : "logo".equals(ratio) ? Math.round(w * 0.4f) : Math.round(w * 9f / 16f);
            if (tiles == null || tiles.length() == 0) {
                column.addView(muted(body.optString("empty")), new LinearLayout.LayoutParams(-1, -2));
            }
            LinearLayout row = null;
            for (int i = 0; tiles != null && i < tiles.length(); i++) {
                if (i % cols == 0) {
                    row = new LinearLayout(getContext());
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setClipChildren(false);
                    column.addView(row, lp(-2, -2, i == 0 ? 0 : 18));
                }
                JSONObject tj = tiles.optJSONObject(i);
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, "ep".equals(ratio) ? -2 : h);
                if (i % cols > 0) l.leftMargin = gap;
                if ("ep".equals(ratio)) {
                    LinearLayout card = new LinearLayout(getContext());
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setBackground(rect(Color.argb(10, 255, 255, 255), 18, 1, Color.argb(26, 255, 255, 255)));
                    roundClip(card, 18);
                    ImageView iv = new ImageView(getContext());
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    iv.setBackgroundColor(Color.argb(13, 255, 255, 255));
                    card.addView(iv, new LinearLayout.LayoutParams(w, Math.round(w * 9f / 16f)));
                    if (!tj.optString("img").isEmpty()) picture(iv, tj.optString("img"), "", w, Math.round(w * 9f / 16f));
                    TextView label = text(tj.optString("label"), 15.75f, Color.WHITE, 600);
                    label.setSingleLine(true);
                    label.setEllipsize(TextUtils.TruncateAt.END);
                    label.setPadding(px(13.5f), px(11), px(13.5f), px(11));
                    card.addView(label, new LinearLayout.LayoutParams(-1, -2));
                    track(card, tj.optString("k"), tj.optString("k"));
                    card.setOnFocusChangeListener((v, f) -> {
                        card.setBackground(rect(Color.argb(10, 255, 255, 255), 18, f ? 3 : 1, f ? Color.WHITE : Color.argb(26, 255, 255, 255)));
                        card.animate().scaleX(f ? 1.03f : 1f).scaleY(f ? 1.03f : 1f).setDuration(120).start();
                    });
                    row.addView(card, l);
                } else {
                    row.addView(tile(tj, w, h, ratio), l);
                }
            }
            JSONObject url = body.optJSONObject("url");
            if (url != null) {
                View rule = new View(getContext());
                rule.setBackgroundColor(Color.argb(26, 255, 255, 255));
                column.addView(rule, lp(-1, Math.max(1, px(1)), 36));
                LinearLayout form = new LinearLayout(getContext());
                form.setOrientation(LinearLayout.HORIZONTAL);
                form.setGravity(Gravity.CENTER_VERTICAL);
                final EditText e = input("url", url.optString("v"), url.optString("hint"), false, false);
                e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
                form.addView(e, new LinearLayout.LayoutParams(0, px(49), 1f));
                TextView b = pill(url.optString("btn"), true, !url.optBoolean("dis"), "url");
                b.setOnClickListener(x -> fire("url:" + e.getText().toString().trim()));
                final TextView urlBtn = b;
                final Runnable sync = () -> {
                    boolean has = !e.getText().toString().trim().isEmpty() && !url.optBoolean("dis");
                    urlBtn.setFocusable(has);
                    urlBtn.setClickable(has);
                    urlBtn.setAlpha(has ? 1f : 0.5f);
                };
                sync.run();
                e.addTextChangedListener(new android.text.TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence c, int a, int b2, int d) { }
                    @Override public void onTextChanged(CharSequence c, int a, int b2, int d) { sync.run(); }
                    @Override public void afterTextChanged(android.text.Editable ed) { }
                });
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, px(50));
                bl.leftMargin = px(13.5f);
                form.addView(b, bl);
                column.addView(form, lp(-1, -2, 27));
            }
        } else if ("form".equals(t)) {
            JSONArray fields = body.optJSONArray("fields");
            int half = px(885);
            LinearLayout line = null;
            int used = 0;
            for (int i = 0; fields != null && i < fields.length(); i++) {
                JSONObject f = fields.optJSONObject(i);
                boolean full = f.optBoolean("full");
                if (line == null || full || phone || used >= 2) {
                    line = new LinearLayout(getContext());
                    line.setOrientation(LinearLayout.HORIZONTAL);
                    column.addView(line, lp(-1, -2, column.getChildCount() == 0 ? 0 : 22.5f));
                    used = 0;
                }
                LinearLayout cell = new LinearLayout(getContext());
                cell.setOrientation(LinearLayout.VERTICAL);
                TextView label = text(f.optString("l"), 11, Color.WHITE, 900);
                label.setAllCaps(true);
                label.setLetterSpacing(0.18f);
                cell.addView(label, new LinearLayout.LayoutParams(-2, -2));
                EditText e = input(f.optString("k"), f.optString("v"), f.optString("hint"), f.optBoolean("area"), false);
                cell.addView(e, lp(-1, f.optBoolean("area") ? px(129) : px(49), 9));
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(full || phone ? -1 : half, -2);
                if (!full && used == 1) cl.leftMargin = px(22);
                line.addView(cell, cl);
                used += full ? 2 : 1;
            }
            TextView note = text(body.optString("note"), 13.5f, Color.WHITE, 400);
            lineHeight(note, 22f);
            column.addView(note, lp(-1, -2, 22.5f));
        } else if ("match".equals(t)) {
            LinearLayout form = new LinearLayout(getContext());
            form.setOrientation(LinearLayout.HORIZONTAL);
            form.setGravity(Gravity.CENTER_VERTICAL);
            final EditText title = input("title", body.optString("title"), body.optString("titleHint"), false, false);
            final EditText year = input("year", body.optString("year"), body.optString("yearHint"), false, true);
            form.addView(title, new LinearLayout.LayoutParams(0, px(49), 1f));
            LinearLayout.LayoutParams yl = new LinearLayout.LayoutParams(px(126), px(49));
            yl.leftMargin = px(13.5f);
            form.addView(year, yl);
            TextView b = pill(body.optString("btn"), true, !body.optBoolean("loading"), "search");
            b.setOnClickListener(x -> fire("search:" + inputsJson()));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, px(50));
            bl.leftMargin = px(13.5f);
            form.addView(b, bl);
            column.addView(form, lp(-1, -2, 0));
            if (body.optBoolean("loading")) column.addView(muted(body.optString("loadingText")), new LinearLayout.LayoutParams(-1, -2));
            JSONArray rows = body.optJSONArray("rows");
            if (!body.optBoolean("loading") && (rows == null || rows.length() == 0)) column.addView(muted(body.optString("empty")), new LinearLayout.LayoutParams(-1, -2));
            for (int i = 0; rows != null && i < rows.length(); i++) {
                final JSONObject r = rows.optJSONObject(i);
                final boolean picked = r.optBoolean("sel");
                final LinearLayout row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(px(13.5f), px(13.5f), px(13.5f), px(13.5f));
                final GradientDrawable idle = picked ? rect(NativeTheme.alpha(26, NativeTheme.gold), 18, 2, NativeTheme.gold) : rect(Color.argb(10, 255, 255, 255), 18, 1, Color.argb(26, 255, 255, 255));
                final GradientDrawable on = rect(picked ? NativeTheme.alpha(26, NativeTheme.gold) : Color.argb(10, 255, 255, 255), 18, 3, Color.WHITE);
                row.setBackground(idle);
                ImageView th = new ImageView(getContext());
                th.setScaleType(ImageView.ScaleType.CENTER_CROP);
                th.setBackgroundColor(Color.argb(26, 255, 255, 255));
                roundClip(th, 9);
                row.addView(th, new LinearLayout.LayoutParams(px(63), px(90)));
                if (!r.optString("img").isEmpty()) picture(th, r.optString("img"), "", px(63), px(90));
                LinearLayout col = new LinearLayout(getContext());
                col.setOrientation(LinearLayout.VERTICAL);
                TextView nm = text(r.optString("name"), 18, Color.WHITE, 700);
                col.addView(nm, new LinearLayout.LayoutParams(-1, -2));
                if (!r.optString("summary").isEmpty()) {
                    TextView sm = text(r.optString("summary"), 15.75f, Color.WHITE, 400);
                    sm.setMaxLines(2);
                    sm.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(sm, lp(-1, -2, 2));
                }
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1f);
                cl.leftMargin = px(18);
                row.addView(col, cl);
                if (r.optInt("score") > 0) {
                    TextView sc = text(r.optInt("score") + "%", 13.5f, NativeTheme.gold, 900);
                    sc.setPadding(px(13.5f), px(4.5f), px(13.5f), px(4.5f));
                    sc.setBackground(rect(NativeTheme.alpha(38, NativeTheme.gold), 999, 0, 0));
                    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
                    sl.leftMargin = px(18);
                    row.addView(sc, sl);
                }
                track(row, r.optString("k"), r.optString("k"));
                row.setOnFocusChangeListener((v, f) -> {
                    row.setBackground(f ? on : idle);
                    row.animate().scaleX(f ? 1.01f : 1f).scaleY(f ? 1.01f : 1f).setDuration(120).start();
                });
                column.addView(row, lp(-1, -2, i == 0 ? 22.5f : 11));
            }
        } else if ("history".equals(t)) {
            JSONArray rows = body.optJSONArray("rows");
            if (rows == null || rows.length() == 0) {
                column.addView(muted(body.optString("empty")), new LinearLayout.LayoutParams(-1, -2));
                return;
            }
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.optJSONObject(i);
                LinearLayout row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(px(18), px(13.5f), px(18), px(13.5f));
                row.setBackground(rect(Color.argb(10, 255, 255, 255), 18, 1, Color.argb(18, 255, 255, 255)));
                String who = r.optString("user").trim();
                TextView av = text(who.isEmpty() ? "·" : who.substring(0, 1), 15.75f, Color.WHITE, 900);
                av.setAllCaps(true);
                av.setGravity(Gravity.CENTER);
                av.setBackground(rect(Color.argb(26, 255, 255, 255), 999, 0, 0));
                row.addView(av, new LinearLayout.LayoutParams(px(45), px(45)));
                LinearLayout col = new LinearLayout(getContext());
                col.setOrientation(LinearLayout.VERTICAL);
                TextView title = text(r.optString("title"), 18, Color.WHITE, 600);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(title, new LinearLayout.LayoutParams(-1, -2));
                TextView sub = text(r.optString("sub"), 15.75f, Color.WHITE, 400);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(sub, lp(-1, -2, 0));
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1f);
                cl.leftMargin = px(18);
                row.addView(col, cl);
                LinearLayout when = new LinearLayout(getContext());
                when.setOrientation(LinearLayout.VERTICAL);
                when.setGravity(Gravity.END);
                TextView d = text(r.optString("date"), 13.5f, Color.WHITE, 400);
                d.setGravity(Gravity.END);
                when.addView(d, new LinearLayout.LayoutParams(-2, -2));
                TextView tm = text(r.optString("time"), 13.5f, Color.WHITE, 400);
                tm.setGravity(Gravity.END);
                when.addView(tm, new LinearLayout.LayoutParams(-2, -2));
                LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-2, -2);
                wl.leftMargin = px(18);
                row.addView(when, wl);
                column.addView(row, lp(-1, -2, i == 0 ? 0 : 9));
            }
        }
    }

    // ---- change artwork --------------------------------------------------------------------------------------------

    private void addArtwork(JSONObject art, int railY, int mainY) {
        artHead = art.optString("head");
        JSONArray rail = art.optJSONArray("rail");
        boolean hasRail = rail != null && rail.length() > 0;
        artRow = new LinearLayout(getContext());
        artRow.setOrientation(phone ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        artRow.setPadding(px(37), 0, px(37), px(18));

        int contentW = phone ? getResources().getDisplayMetrics().widthPixels - 2 * px(27) - 2 * px(37) : px(1792);
        int railW = px(360), paneGap = px(30);
        if (hasRail) {
            LinearLayout list = new LinearLayout(getContext());
            list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(0, px(4), px(4), px(4));
            for (int i = 0; i < rail.length(); i++) {
                JSONObject r = rail.optJSONObject(i);
                boolean child = r.optBoolean("child");
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, px(child ? 54 : 76));
                l.topMargin = i == 0 ? 0 : px(6);
                l.leftMargin = child ? px(40) : 0;
                list.addView(railRow(r, child), l);
            }
            artRail = new ScrollView(getContext());
            artRail.setVerticalScrollBarEnabled(false);
            artRail.setFocusable(false);
            artRail.addView(list, new ScrollView.LayoutParams(-1, -2));
            artRailSide = artRail;
            // a phone has no room for a column beside the pictures: the list sits above them
            LinearLayout.LayoutParams rl = phone ? new LinearLayout.LayoutParams(-1, px(250)) : new LinearLayout.LayoutParams(railW, -1);
            if (phone) rl.bottomMargin = px(18); else rl.rightMargin = paneGap;
            artRow.addView(artRail, rl);
        }

        LinearLayout main = new LinearLayout(getContext());
        main.setOrientation(LinearLayout.VERTICAL);
        artMainSide = main;
        if (!artHead.isEmpty()) {
            TextView head = text(artHead, 24, Color.WHITE, 800);
            lineHeight(head, 32f);
            head.setSingleLine(true);
            head.setEllipsize(TextUtils.TruncateAt.END);
            main.addView(head, lp(-1, -2, 0));
        }
        JSONArray kinds = art.optJSONArray("kinds");
        if (kinds != null) main.addView(tabTrack(kinds), lp(-2, -2, artHead.isEmpty() ? 0 : 14));
        JSONObject url = art.optJSONObject("url");
        if (url != null) main.addView(urlForm(url), lp(-1, -2, 16));

        LinearLayout grid = new LinearLayout(getContext());
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        grid.setPadding(px(9), px(12), px(9), px(18));
        int mainW = contentW - (hasRail && !phone ? railW + paneGap : 0) - px(18);
        String ratio = art.optString("ratio", "art");
        int gap = px(20);
        float ideal = px("poster".equals(ratio) ? 210 : "ep".equals(ratio) ? 320 : 400);
        int cols = phone ? ("poster".equals(ratio) ? 3 : 2) : Math.max(2, (int) ((mainW + gap) / (ideal + gap)));
        int w = (mainW - gap * (cols - 1)) / cols;
        int h = "poster".equals(ratio) ? Math.round(w * 1.5f) : "logo".equals(ratio) ? Math.round(w * 0.45f) : Math.round(w * 9f / 16f);
        JSONArray tiles = art.optJSONArray("tiles");
        String add = art.optString("add");
        int count = (tiles == null ? 0 : tiles.length());
        if (count == 0) grid.addView(muted(art.optString("empty")), new LinearLayout.LayoutParams(-1, -2));
        int total = count + (add.isEmpty() ? 0 : 1);
        LinearLayout row = null;
        for (int i = 0; i < total; i++) {
            if (i % cols == 0) {
                row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                grid.addView(row, lp(-2, -2, i == 0 ? 0 : 20));
            }
            View cell = i == count ? addTile(add) : "ep".equals(ratio) ? episodeTile(tiles.optJSONObject(i), w) : artTile(tiles.optJSONObject(i), w, h, ratio, art.optString("current"));
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, "ep".equals(ratio) ? -2 : h);
            if (i % cols > 0) l.leftMargin = gap;
            row.addView(cell, l);
        }
        artMain = new ScrollView(getContext());
        artMain.setVerticalScrollBarEnabled(false);
        artMain.setFocusable(false);
        artMain.addView(grid, new ScrollView.LayoutParams(-1, -2));
        main.addView(artMain, new LinearLayout.LayoutParams(-1, 0, 1f));
        artRow.addView(main, phone ? new LinearLayout.LayoutParams(-1, 0, 1f) : new LinearLayout.LayoutParams(0, -1, 1f));
        panel.addView(artRow, panel.indexOfChild(dock), new LinearLayout.LayoutParams(-1, 0, 1f));
        final ScrollView r = artRail, m = artMain;
        artRow.post(() -> { if (r != null) r.scrollTo(0, railY); m.scrollTo(0, mainY); });
    }

    private View railRow(JSONObject r, boolean child) {
        final boolean on = r.optBoolean("on");
        final LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(12), px(8), px(14), px(8));
        final GradientDrawable idle = on ? rect(Color.argb(30, 255, 255, 255), 16, 1.5f, NativeTheme.alpha(200, NativeTheme.gold)) : rect(Color.TRANSPARENT, 16, 0, 0);
        row.setBackground(idle);
        if (!child) {
            ImageView th = new ImageView(getContext());
            th.setScaleType(ImageView.ScaleType.CENTER_CROP);
            th.setBackgroundColor(Color.argb(26, 255, 255, 255));
            roundClip(th, 8);
            row.addView(th, new LinearLayout.LayoutParams(px(40), px(60)));
            if (!r.optString("img").isEmpty()) picture(th, r.optString("img"), "", px(40), px(60));
        }
        final TextView label = text(r.optString("l"), child ? 17 : 18, on ? NativeTheme.gold : Color.WHITE, on ? 800 : 600);
        lineHeight(label, 24f);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(0, -2, 1f);
        ll.leftMargin = px(child ? 6 : 16);
        row.addView(label, ll);
        final TextView chevron = text("\u203A", 24, on ? NativeTheme.gold : Color.argb(110, 255, 255, 255), 700);
        row.addView(chevron, new LinearLayout.LayoutParams(-2, -2));
        track(row, r.optString("k"), r.optString("k"));
        row.setOnFocusChangeListener((v, f) -> {
            row.setBackground(f ? rect(Color.WHITE, 16, 0, 0) : idle);
            label.setTextColor(f ? Color.BLACK : on ? NativeTheme.gold : Color.WHITE);
            chevron.setTextColor(f ? Color.BLACK : on ? NativeTheme.gold : Color.argb(110, 255, 255, 255));
        });
        return row;
    }

    private void ring(FrameLayout box, GradientDrawable idle, GradientDrawable on) {
        box.setForeground(idle);
        box.setOnFocusChangeListener((v, f) -> {
            box.setForeground(f ? on : idle);
            box.animate().scaleX(f ? 1.05f : 1f).scaleY(f ? 1.05f : 1f).setDuration(120).start();
            box.setTranslationZ(f ? px(6) : 0f);
            if (f) lastMain = String.valueOf(box.getTag(R_KEY));
        });
    }

    /** One picture. The one in use is badged and can hold the remote like any other; pressing it does nothing. */
    private View artTile(JSONObject t, int w, int h, String ratio, String current) {
        final FrameLayout box = new FrameLayout(getContext());
        boolean sel = t.optBoolean("sel"), logo = "logo".equals(ratio);
        box.setBackground(rect(Color.argb(logo ? 22 : 10, 255, 255, 255), 16, 0, 0));
        roundClip(box, 16);
        ImageView iv = new ImageView(getContext());
        iv.setScaleType(logo ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
        if (logo) iv.setPadding(px(18), px(18), px(18), px(18));
        box.addView(iv, new LayoutParams(-1, -1));
        if (!t.optString("img").isEmpty()) picture(iv, t.optString("img"), t.optString("full"), w, h);
        if (sel) {
            TextView badge = text("\u2713 " + current, 13, Color.BLACK, 900);
            badge.setPadding(px(10), px(5), px(10), px(5));
            badge.setBackground(rect(EMERALD, 999, 0, 0));
            LayoutParams bl = new LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
            bl.setMargins(px(9), px(9), 0, 0);
            box.addView(badge, bl);
        }
        track(box, t.optString("k"), t.optString("k"));
        if (sel) box.setOnClickListener(null);
        ring(box, rect(Color.TRANSPARENT, 16, sel ? 3 : 1, sel ? EMERALD : Color.argb(30, 255, 255, 255)), rect(Color.TRANSPARENT, 16, 4, Color.WHITE));
        return box;
    }

    private View addTile(String label) {
        final FrameLayout box = new FrameLayout(getContext());
        box.setBackground(rect(Color.argb(10, 255, 255, 255), 16, 0, 0));
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(px(12), px(12), px(12), px(12));
        TextView plus = text("+", 40, Color.WHITE, 400);
        lineHeight(plus, 44f);
        col.addView(plus, new LinearLayout.LayoutParams(-2, -2));
        TextView l = text(label, 15.75f, Color.WHITE, 700);
        l.setGravity(Gravity.CENTER);
        col.addView(l, lp(-2, -2, 6));
        box.addView(col, new LayoutParams(-1, -1));
        track(box, "addurl", "addurl");
        GradientDrawable idle = rect(Color.TRANSPARENT, 16, 0, 0);
        idle.setStroke(Math.max(1, px(2)), Color.argb(70, 255, 255, 255), px(8), px(6));
        ring(box, idle, rect(Color.TRANSPARENT, 16, 4, Color.WHITE));
        return box;
    }

    private View episodeTile(JSONObject t, int w) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        final FrameLayout still = new FrameLayout(getContext());
        still.setBackground(rect(Color.argb(13, 255, 255, 255), 16, 0, 0));
        roundClip(still, 16);
        ImageView iv = new ImageView(getContext());
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        still.addView(iv, new LayoutParams(-1, -1));
        int h = Math.round(w * 9f / 16f);
        if (!t.optString("img").isEmpty()) picture(iv, t.optString("img"), "", w, h);
        card.addView(still, new LinearLayout.LayoutParams(w, h));
        TextView label = text(t.optString("label"), 15.75f, Color.WHITE, 600);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(label, lp(-1, -2, 8));
        track(still, t.optString("k"), t.optString("k"));
        ring(still, rect(Color.TRANSPARENT, 16, 1, Color.argb(30, 255, 255, 255)), rect(Color.TRANSPARENT, 16, 4, Color.WHITE));
        card.setClipChildren(false);
        return card;
    }

    private View urlForm(JSONObject url) {
        LinearLayout form = new LinearLayout(getContext());
        form.setOrientation(LinearLayout.HORIZONTAL);
        form.setGravity(Gravity.CENTER_VERTICAL);
        final EditText e = input("url", url.optString("v"), url.optString("hint"), false, false);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        form.addView(e, new LinearLayout.LayoutParams(0, px(49), 1f));
        TextView b = pill(url.optString("btn"), true, !url.optBoolean("dis"), "urlgo");
        b.setOnClickListener(x -> { String v = e.getText().toString().trim(); if (!v.isEmpty()) fire("url:" + v); });
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, px(50));
        bl.leftMargin = px(13.5f);
        form.addView(b, bl);
        return form;
    }

    private View named(String name) {
        for (View v : focusables) if (name.equals(v.getTag(R_KEY)) && v.isFocusable()) return v;
        return null;
    }

    private boolean under(View v, View side) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == side) return true;
        return false;
    }

    /** The first control of a side: the lit row of the list; the picture last held (else the first) on the right. */
    private View artEntry(View side) {
        if (side == null) return null;
        if (side == artRailSide) {
            for (View v : focusables) if (under(v, side) && v instanceof LinearLayout && v.getBackground() != null && isLit(v)) return v;
        } else {
            View held = named(lastMain);
            if (held != null && under(held, side)) return held;
            for (View v : focusables) if (under(v, side) && v instanceof FrameLayout) return v;
        }
        for (View v : focusables) if (under(v, side) && v.isFocusable()) return v;
        return null;
    }

    private boolean isLit(View v) {
        TextView label = null;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) if (g.getChildAt(i) instanceof TextView) { label = (TextView) g.getChildAt(i); break; }
        return label != null && label.getCurrentTextColor() == NativeTheme.gold;
    }

    private View artFallback() {
        View v = artEntry(artMainSide);
        return v != null ? v : artEntry(artRailSide);
    }

    /** Up and Down stay on their own side; Left and Right cross between the list and the pictures, from any row. */
    private void artMove(View from, int code) {
        if (from == null) { applyFocus(); return; }
        View to = null;
        if (from == closeBtn) {
            if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_LEFT) to = artFallback();
        } else {
            boolean rail = artRailSide != null && under(from, artRailSide);
            View side = rail ? artRailSide : artMainSide;
            boolean horiz = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
            View next = geoNext(from, code, side);
            if (next != null) to = next;
            else if (horiz && rail && code == KeyEvent.KEYCODE_DPAD_RIGHT) to = artEntry(artMainSide);
            else if (horiz && !rail && code == KeyEvent.KEYCODE_DPAD_LEFT && !phone) to = artEntry(artRailSide);
            else if (code == KeyEvent.KEYCODE_DPAD_UP) to = !rail && phone && artRailSide != null ? artEntry(artRailSide) : closeBtn;
            else if (code == KeyEvent.KEYCODE_DPAD_DOWN && rail && phone) to = artEntry(artMainSide);
        }
        if (to != null) to.requestFocus();
    }

    // ---- data ------------------------------------------------------------------------------------------------------

    void setData(JSONObject o) {
        boolean keepScroll = o.optBoolean("keepScroll");
        int oldScroll = scroll.getScrollY();
        final JSONObject art = o.optJSONObject("art");
        // a late load redraws around the remote: it stays on whatever it has moved to since
        View held = o.optBoolean("keepFocus") && findFocus() != closeBtn ? findFocus() : null;
        final String heldName = held == null || held.getTag(R_KEY) == null ? "" : String.valueOf(held.getTag(R_KEY));
        final int railY = artRail == null ? 0 : artRail.getScrollY();
        final int mainY = artMain == null || art == null || !art.optString("head").equals(artHead) ? 0 : artMain.getScrollY();
        if (artRow != null) { panel.removeView(artRow); artRow = null; artRail = null; artMain = null; artRailSide = null; artMainSide = null; }
        scroll.setVisibility(art == null ? VISIBLE : GONE);
        focusables.clear();
        inputs.clear();
        inputKeys.clear();
        column.removeAllViews();
        dock.removeAllViews();
        dock.setPadding(0, 0, 0, 0);
        bar = null;
        focusables.add(closeBtn);
        closeBtn.setTag(R_KEY, "close");

        eyebrow.setText(o.optString("eyebrow"));
        while (titleBox.getChildCount() > 1) titleBox.removeViewAt(1);
        final String logo = o.optString("logo");
        if (!logo.isEmpty()) {
            final ImageView iv = new ImageView(getContext());
            iv.setScaleType(ImageView.ScaleType.FIT_START);
            iv.setAdjustViewBounds(true);
            iv.setVisibility(INVISIBLE);
            titleBox.addView(iv, lp(px(248), px(72), 9));
            images.get(logo, px(900), px(150), bmp -> {
                if (bmp == null) { iv.setVisibility(GONE); titleBox.addView(heading(o.optString("title")), lp(-2, -2, 4.5f)); return; }
                int h = px(72), w = Math.min(px(1152), Math.round(h * (bmp.getWidth() / (float) bmp.getHeight())));
                ViewGroup.LayoutParams p = iv.getLayoutParams();
                p.width = w; p.height = h;
                iv.setLayoutParams(p);
                iv.setImageBitmap(bmp);
                iv.setVisibility(VISIBLE);
            });
        } else {
            titleBox.addView(heading(o.optString("title")), lp(-2, -2, 4.5f));
        }

        JSONObject back = o.optJSONObject("backRow");
        if (back != null) {
            LinearLayout r = new LinearLayout(getContext());
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            TextView b = pill(back.optString("l"), false, true, "back");
            r.addView(b, new LinearLayout.LayoutParams(-2, px(50)));
            TextView t = text(back.optString("title"), 15.75f, Color.WHITE, 600);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
            tl.leftMargin = px(13.5f);
            r.addView(t, tl);
            column.addView(r, lp(-1, -2, 0));
        }
        JSONArray tabs = o.optJSONArray("tabs");
        if (tabs != null && tabs.length() > 0) {
            View track = tabTrack(tabs);
            column.addView(track, lp(-2, -2, 0));
            View gap = new View(getContext());
            column.addView(gap, new LinearLayout.LayoutParams(1, px(22.5f)));
        } else if (back != null) {
            View gap = new View(getContext());
            column.addView(gap, new LinearLayout.LayoutParams(1, px(22.5f)));
        }
        JSONArray kindTabs = o.optJSONArray("kindTabs");
        if (kindTabs != null && kindTabs.length() > 0) {
            column.addView(tabTrack(kindTabs), lp(-2, -2, 0));
            column.addView(new View(getContext()), new LinearLayout.LayoutParams(1, px(22.5f)));
        }
        JSONObject body = o.optJSONObject("body");
        if (body != null) addBody(body, o.optString("focus"));

        JSONObject barJ = o.optJSONObject("bar");
        if (barJ != null) {
            bar = new LinearLayout(getContext());
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(px(37), px(18), px(37), px(18));
            android.graphics.drawable.LayerDrawable bg = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {
                new android.graphics.drawable.ColorDrawable(Color.argb(242, 16, 18, 22)),
                new android.graphics.drawable.ColorDrawable(Color.argb(26, 255, 255, 255)) });
            bg.setLayerGravity(1, Gravity.TOP);
            bg.setLayerHeight(1, Math.max(1, px(1)));
            bg.setLayerSize(0, -1, -1);
            bar.setBackground(bg);
            String say = barJ.optString("text");
            if (!say.isEmpty()) {
                TextView tv = text(say, 15.75f, Color.WHITE, 400);
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
                l.rightMargin = px(13.5f);
                bar.addView(tv, l);
            }
            JSONArray bs = barJ.optJSONArray("buttons");
            for (int i = 0; bs != null && i < bs.length(); i++) {
                JSONObject b = bs.optJSONObject(i);
                final String k = b.optString("k");
                TextView v = pill(b.optString("l"), b.optBoolean("p"), !b.optBoolean("dis"), k);
                if (k.equals("save") || k.equals("search")) v.setOnClickListener(x -> fire(k.equals("save") ? "save:" + inputsJson() : "search:" + inputsJson()));
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, px(50));
                if (i > 0) l.leftMargin = px(13.5f);
                bar.addView(v, l);
            }
            // Natural place: right after the content (negative margins so it spans the panel like the web's -mx-8).
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
            bl.topMargin = px("form".equals(body == null ? "" : body.optString("t")) ? 49.5f : 27);
            bl.leftMargin = -px(36);
            bl.rightMargin = -px(36);
            column.addView(bar, bl);
        }

        focusWanted = heldName.isEmpty() ? o.optString("focus", "") : heldName;
        if (art != null) addArtwork(art, railY, mainY);
        final boolean keep = keepScroll;
        final int restore = oldScroll;
        column.post(() -> {
            if (bar != null && column.getHeight() > scroll.getHeight() + px(2)) {
                column.removeView(bar);
                dock.addView(bar, new FrameLayout.LayoutParams(-1, -2));
                dock.setPadding(0, 0, 0, px(27));
            }
            if (keep) scroll.scrollTo(0, restore); else scroll.scrollTo(0, 0);
            applyFocus();
        });
        // Something behind (Home refreshing after the network comes back) can take the remote while this is up: keep claiming it back.
        removeCallbacks(reclaim);
        postDelayed(reclaim, 150);

        if (getVisibility() != VISIBLE) {
            setAlpha(0f);
            setVisibility(VISIBLE);
            animate().alpha(1f).setDuration(140).start();
            bringToFront();
            shownAt = android.os.SystemClock.uptimeMillis();
        }
    }

    private TextView heading(String t) {
        TextView v = text(t, 27, Color.WHITE, 700);
        v.setLetterSpacing(-0.025f);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }

    private void applyFocus() {
        View target = null;
        for (View v : focusables) {
            Object k = v.getTag(R_KEY);
            if (k != null && k.equals(focusWanted) && v.isFocusable()) { target = v; break; }
        }
        // a picture that has gone, or one still loading: stay in the artwork panes rather than jumping to the close button
        if (target == null && artRow != null) target = artFallback();
        if (target == null) target = closeBtn;
        target.requestFocus();
    }

    private final Runnable reclaim = new Runnable() {
        @Override
        public void run() {
            if (getVisibility() != VISIBLE) return;
            if (findFocus() == null && !focusables.isEmpty()) applyFocus();
            postDelayed(this, 400);
        }
    };

    void hideManage() {
        removeCallbacks(reclaim);
        if (artRow != null) { panel.removeView(artRow); artRow = null; artRail = null; artMain = null; artRailSide = null; artMainSide = null; scroll.setVisibility(VISIBLE); }
        lastMain = "";
        animate().cancel();
        setAlpha(1f);
        setVisibility(GONE);
        column.removeAllViews();
        dock.removeAllViews();
        focusables.clear();
        inputs.clear();
        inputKeys.clear();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (getVisibility() != VISIBLE) return super.dispatchKeyEvent(e);
        int code = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN) listener.onActivity();
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (e.getAction() == KeyEvent.ACTION_UP) fire("backkey");
            return true;
        }
        boolean dpad = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;
        if (dpad && artRow != null && e.getAction() == KeyEvent.ACTION_DOWN
                && !(findFocus() instanceof EditText && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT))) {
            artMove(findFocus(), code);
            return true;
        }
        if (dpad && e.getAction() == KeyEvent.ACTION_DOWN && !(findFocus() instanceof EditText)) {
            // Posters / backgrounds / logos and the tabs: move by where things are on screen (the stock focus search lost them)
            View n = geoNext(findFocus(), code);
            if (n != null) { n.requestFocus(); return true; }
        }
        if ((code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP) && e.getAction() == KeyEvent.ACTION_DOWN) {
            View f = findFocus();
            boolean down = code == KeyEvent.KEYCODE_DPAD_DOWN;
            if (f instanceof EditText && ((EditText) f).getMaxLines() > 1) {
                // A multi-line box keeps Up / Down for its own lines only until the caret is on its first / last line.
                EditText et = (EditText) f;
                int line = et.getLayout() == null ? 0 : et.getLayout().getLineForOffset(et.getSelectionStart());
                int last = et.getLayout() == null ? 0 : et.getLayout().getLineCount() - 1;
                if (down ? line < last : line > 0) return super.dispatchKeyEvent(e);
            }
            View next = f == null ? null : f.focusSearch(down ? View.FOCUS_DOWN : View.FOCUS_UP);
            if (next == null || !isInside(next)) {
                scroll.smoothScrollBy(0, (down ? 1 : -1) * Math.round(scroll.getHeight() * 0.4f));
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    /** The focusable view nearest to {@code from} in the pressed direction, by screen position; null when there is none. */
    private View geoNext(View from, int code) {
        return geoNext(from, code, this);
    }

    private View geoNext(View from, int code, View within) {
        if (from == null) return null;
        int[] a = new int[2];
        from.getLocationOnScreen(a);
        float fw = from.getWidth(), fh = from.getHeight();
        float fx = a[0] + fw / 2f, fy = a[1] + fh / 2f;
        boolean horiz = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
        int sign = (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_UP) ? -1 : 1;
        java.util.List<View> all = new java.util.ArrayList<>(focusables);
        if (closeBtn != null && !all.contains(closeBtn)) all.add(closeBtn);
        View best = null;
        float bestScore = Float.MAX_VALUE;
        int[] b = new int[2];
        for (View v : all) {
            if (v == from || v.getWidth() == 0 || !v.isFocusable() || !v.isShown() || !isInside(v) || !under(v, within)) continue;
            v.getLocationOnScreen(b);
            float vx = b[0] + v.getWidth() / 2f, vy = b[1] + v.getHeight() / 2f;
            float score;
            if (horiz) {
                float d = (vx - fx) * sign;
                if (d <= 2f) continue;
                float overlap = Math.min(a[1] + fh, b[1] + v.getHeight()) - Math.max(a[1], b[1]);
                if (overlap <= Math.min(fh, v.getHeight()) * 0.3f) continue;
                score = d + Math.abs(vy - fy) * 2f;
            } else {
                float d = (vy - fy) * sign;
                if (d <= 2f) continue;
                score = d + Math.abs(vx - fx) * 2f;
            }
            if (score < bestScore) { bestScore = score; best = v; }
        }
        return best;
    }

    private boolean isInside(View v) {
        for (android.view.ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == this) return true;
        return v == this;
    }
}
