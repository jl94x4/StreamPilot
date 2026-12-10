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

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Native phone dialog (beta) for the app's "What's new" notes: a scrim and a rounded card with a heading, a scrolling list of releases
 * (version, sections, bullets) and one button. The page builds the spec; a tap on the button or the scrim comes back as an `action` event.
 */
@CapacitorPlugin(name = "NativePhoneDialog")
public class NativePhoneDialogPlugin extends Plugin {

    private DialogView view;

    @PluginMethod
    public void show(PluginCall call) {
        final String json = call.getString("spec", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                android.webkit.WebView web = getBridge() == null ? null : getBridge().getWebView();
                ViewGroup parent = web != null && web.getParent() instanceof ViewGroup ? (ViewGroup) web.getParent() : activity.findViewById(android.R.id.content);
                if (view != null && view.getParent() != parent) {
                    if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
                    view = null;
                }
                if (view == null) {
                    view = new DialogView(activity);
                    parent.addView(view, new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                boolean wasHidden = view.getVisibility() != View.VISIBLE;
                view.bind(new JSONObject(json));
                view.setVisibility(View.VISIBLE);
                view.bringToFront();
                if (wasHidden) view.open();
                call.resolve();
            } catch (Throwable t) {
                call.reject(String.valueOf(t));
            }
        });
    }

    /** A small native text prompt (title, one line, Cancel / OK). Resolves `{value}` on OK or `{cancelled:true}`. Letters and digits only when `code` is set. */
    @PluginMethod
    public void prompt(PluginCall call) {
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        final String title = call.getString("title", "");
        final String value = call.getString("value", "");
        final String ok = call.getString("ok", "OK");
        final String cancel = call.getString("cancel", "Cancel");
        final boolean code = Boolean.TRUE.equals(call.getBoolean("code", false));
        final int max = call.getInt("max", 44);
        activity.runOnUiThread(() -> {
            try {
                float d = activity.getResources().getDisplayMetrics().density;
                LinearLayout box = new LinearLayout(activity);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(Math.round(22 * d), Math.round(20 * d), Math.round(22 * d), Math.round(8 * d));
                TextView head = new TextView(activity);
                head.setText(title);
                head.setTextColor(Color.WHITE);
                head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
                head.setTypeface(NativePhoneTheme.face(activity, 800));
                box.addView(head);
                final android.widget.EditText et = new android.widget.EditText(activity);
                et.setText(value);
                et.setSelection(value.length());
                et.setSingleLine(true);
                et.setTextColor(Color.WHITE);
                et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
                et.setTypeface(android.graphics.Typeface.MONOSPACE);
                et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | (code ? android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS : 0));
                et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
                if (code) et.setFilters(new android.text.InputFilter[] {
                    (src, st, en, dst, ds, de) -> {
                        StringBuilder b = new StringBuilder();
                        for (int i = st; i < en; i++) {
                            char c = Character.toUpperCase(src.charAt(i));
                            if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-') b.append(c);
                        }
                        return b.toString();
                    },
                    new android.text.InputFilter.LengthFilter(max)
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = Math.round(14 * d);
                box.addView(et, lp);
                final boolean[] done = {false};
                android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setView(box)
                    .setPositiveButton(ok, (x, w) -> {
                        done[0] = true;
                        JSObject r = new JSObject();
                        r.put("value", et.getText().toString());
                        call.resolve(r);
                    })
                    .setNegativeButton(cancel, null)
                    .create();
                dlg.setOnDismissListener(x -> {
                    if (!done[0]) {
                        JSObject r = new JSObject();
                        r.put("cancelled", true);
                        call.resolve(r);
                    }
                });
                et.setOnEditorActionListener((v, a, ev) -> {
                    dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
                    return true;
                });
                dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF14181F));
                dlg.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
                dlg.show();
                et.requestFocus();
            } catch (Throwable t) {
                call.reject(String.valueOf(t));
            }
        });
    }

    @PluginMethod
    public void hide(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(() -> {
            if (view != null) view.setVisibility(View.GONE);
        });
        call.resolve();
    }

    private SheetView sheet;

    /** A bottom sheet of rows (title, optional back chevron, rows with a value / check / chevron). Taps come back as `sheet` events: `row:<id>`, `back`, `dismiss`. */
    @PluginMethod
    public void sheetShow(PluginCall call) {
        final String json = call.getString("spec", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                android.webkit.WebView web = getBridge() == null ? null : getBridge().getWebView();
                ViewGroup parent = web != null && web.getParent() instanceof ViewGroup ? (ViewGroup) web.getParent() : activity.findViewById(android.R.id.content);
                if (sheet != null && sheet.getParent() != parent) {
                    if (sheet.getParent() instanceof ViewGroup) ((ViewGroup) sheet.getParent()).removeView(sheet);
                    sheet = null;
                }
                if (sheet == null) {
                    sheet = new SheetView(activity);
                    parent.addView(sheet, new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                boolean wasHidden = sheet.getVisibility() != View.VISIBLE;
                sheet.bind(new JSONObject(json));
                sheet.setVisibility(View.VISIBLE);
                sheet.bringToFront();
                if (wasHidden) sheet.open();
                call.resolve();
            } catch (Throwable t) {
                call.reject(String.valueOf(t));
            }
        });
    }

    @PluginMethod
    public void sheetHide(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(() -> {
            if (sheet != null) sheet.setVisibility(View.GONE);
        });
        call.resolve();
    }

    private void emitSheet(String id) {
        JSObject data = new JSObject();
        data.put("id", id);
        notifyListeners("sheet", data);
    }

    private final class SheetView extends FrameLayout {
        private final float d;
        private final LinearLayout card;
        private final LinearLayout head;
        private final LinearLayout list;
        private final ScrollView scroll;

        SheetView(Context context) {
            super(context);
            d = context.getResources().getDisplayMetrics().density;
            setVisibility(GONE);
            setBackgroundColor(0x80000000);
            setClickable(true);
            setFocusableInTouchMode(true);
            setOnClickListener(v -> emitSheet("dismiss"));
            setOnKeyListener((v, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    emitSheet("back");
                    return true;
                }
                return keyCode == KeyEvent.KEYCODE_BACK;
            });
            card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFF14181F);
            bg.setCornerRadii(new float[] {dp(24), dp(24), dp(24), dp(24), 0, 0, 0, 0});
            bg.setStroke(Math.max(1, dp(0.5f)), 0x1AFFFFFF);
            card.setBackground(bg);
            card.setClipToOutline(true);
            card.setClickable(true);
            head = new LinearLayout(context);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(dp(14), dp(18), dp(20), dp(8));
            card.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            scroll = new ScrollView(context);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(OVER_SCROLL_NEVER);
            list = new LinearLayout(context);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(dp(6), 0, dp(6), dp(8));
            scroll.addView(list, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        }

        private int dp(float v) {
            return Math.round(v * d);
        }

        void open() {
            requestFocus();
            // Native Home / the WebView can still hold the Android focus on first launch: ask again until the dialog has the keys.
            for (int i = 1; i <= 6; i++) postDelayed(() -> { if (getVisibility() == VISIBLE && !hasFocus()) requestFocus(); }, 250L * i);
            card.setTranslationY(dp(60));
            card.setAlpha(0f);
            card.animate().alpha(1f).translationY(0f).setDuration(160).start();
        }

        @Override
        protected void onMeasure(int w, int h) {
            android.util.DisplayMetrics m = getResources().getDisplayMetrics();
            int top = 0;
            int bottom = 0;
            android.view.WindowInsets ins = getRootWindowInsets();
            if (ins != null) {
                top = ins.getSystemWindowInsetTop();
                bottom = ins.getSystemWindowInsetBottom();
            }
            card.setPadding(0, 0, 0, bottom);
            card.setMinimumHeight(0);
            LayoutParams lp = (LayoutParams) card.getLayoutParams();
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            super.onMeasure(w, h);
            int maxH = m.heightPixels - top - dp(64);
            if (card.getMeasuredHeight() > maxH) {
                lp.height = maxH;
                super.onMeasure(w, h);
            }
        }

        private TextView text(String s, float sp, int weight, int color) {
            TextView v = new TextView(getContext());
            v.setText(s);
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            v.setTextColor(color);
            v.setTypeface(NativePhoneTheme.face(getContext(), weight));
            return v;
        }

        void bind(JSONObject spec) throws Exception {
            int keep = scroll.getScrollY();
            head.removeAllViews();
            list.removeAllViews();
            if (spec.optBoolean("back")) {
                TextView b = text("\u2039", 30, 400, 0xB3FFFFFF);
                b.setPadding(dp(10), 0, dp(10), dp(4));
                b.setOnClickListener(v -> emitSheet("back"));
                head.addView(b);
            } else {
                head.setPadding(dp(20), dp(18), dp(20), dp(8));
            }
            if (spec.optBoolean("back")) head.setPadding(dp(10), dp(18), dp(20), dp(8));
            head.addView(text(spec.optString("title"), 20, 800, Color.WHITE));
            JSONArray rows = spec.optJSONArray("rows");
            for (int i = 0; rows != null && i < rows.length(); i++) {
                final JSONObject r = rows.getJSONObject(i);
                if ("text".equals(r.optString("k"))) {
                    LinearLayout box = new LinearLayout(getContext());
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding(dp(20), dp(10), dp(20), dp(10));
                    String cap = r.optString("label");
                    if (!cap.isEmpty()) {
                        TextView c = text(cap.toUpperCase(), 11, 700, 0x73FFFFFF);
                        c.setLetterSpacing(0.12f);
                        box.addView(c);
                    }
                    TextView body = text(r.optString("val"), 15, 500, 0xE6FFFFFF);
                    body.setLineSpacing(0, 1.25f);
                    body.setPadding(0, dp(cap.isEmpty() ? 0 : 4), 0, 0);
                    box.addView(body);
                    list.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    continue;
                }
                LinearLayout row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(52));
                row.setPadding(dp(14), 0, dp(14), 0);
                GradientDrawable rb = new GradientDrawable();
                rb.setColor(0x00000000);
                rb.setCornerRadius(dp(12));
                row.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), rb, null));
                boolean on = r.optBoolean("on");
                TextView label = text(r.optString("label"), 16, 600, on ? Color.WHITE : 0xE6FFFFFF);
                label.setSingleLine(true);
                label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                String value = r.optString("value");
                if (!value.isEmpty()) {
                    TextView v = text(value, 15, 400, r.optBoolean("dim") ? 0x73FFFFFF : Color.WHITE);
                    v.setSingleLine(true);
                    v.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    v.setMaxWidth(dp(170));
                    v.setPadding(dp(8), 0, 0, 0);
                    row.addView(v);
                }
                if (r.optBoolean("chev")) {
                    TextView c = text("\u203A", 22, 400, 0x99FFFFFF);
                    c.setPadding(dp(8), 0, 0, dp(2));
                    row.addView(c);
                } else if (r.optBoolean("check")) {
                    TextView c = text(on ? "\u2713" : "", 18, 800, accentColor(spec));
                    c.setMinWidth(dp(20));
                    c.setGravity(Gravity.CENTER);
                    row.addView(c);
                } else if (r.optBoolean("clear")) {
                    row.addView(text("\u2715", 16, 700, 0xB3FFFFFF));
                }
                final String id = r.optString("id");
                row.setOnClickListener(v -> emitSheet("row:" + id));
                list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            scroll.post(() -> scroll.scrollTo(0, spec.optBoolean("keepScroll") ? keep : 0));
        }

        private int accentColor(JSONObject spec) {
            String[] p = spec.optString("accent", "247 198 0").trim().split("[ ,]+");
            try {
                if (p.length >= 3) return Color.rgb(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            } catch (Exception ignored) {
                android.util.Log.w("SPSwallowed", "NativePhoneDialog:accent");
            }
            return 0xFFF7C600;
        }
    }

    private void emit(String id) {
        JSObject data = new JSObject();
        data.put("id", id);
        notifyListeners("action", data);
    }

    private final class DialogView extends FrameLayout {
        private final float d;
        private final LinearLayout card;
        private final LinearLayout head;
        private final LinearLayout list;
        private final FrameLayout foot;
        private ScrollView scrollView;
        private boolean tv;
        private float s = 1f;
        private int accent = 0xFFF7C600;

        DialogView(Context context) {
            super(context);
            d = context.getResources().getDisplayMetrics().density;
            setVisibility(GONE);
            setBackgroundColor(0xB3000000);
            setClickable(true);
            setFocusableInTouchMode(true);
            setOnClickListener(v -> emit("dismiss"));
            setOnKeyListener((v, keyCode, event) -> {
                if (tv) {
                    boolean up = event.getAction() == KeyEvent.ACTION_UP;
                    if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                        if (up) emit("continue");
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        if (!up && scrollView != null) scrollView.smoothScrollBy(0, Math.round((keyCode == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1) * 220 * s));
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
                }
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    emit("dismiss");
                    return true;
                }
                return keyCode == KeyEvent.KEYCODE_BACK;
            });
            card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFF14181F);
            bg.setCornerRadius(dp(24));
            bg.setStroke(Math.max(1, dp(0.5f)), 0x1AFFFFFF);
            card.setBackground(bg);
            card.setClipToOutline(true);
            card.setClickable(true);
            head = new LinearLayout(context);
            head.setOrientation(LinearLayout.VERTICAL);
            head.setPadding(dp(22), dp(22), dp(22), dp(10));
            card.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            ScrollView scroll = new ScrollView(context);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(OVER_SCROLL_NEVER);
            scrollView = scroll;
            list = new LinearLayout(context);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(dp(22), dp(2), dp(22), dp(10));
            scroll.addView(list, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            foot = new FrameLayout(context);
            foot.setPadding(dp(22), dp(14), dp(22), dp(16));
            card.addView(foot, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        }

        private int dp(float v) {
            return Math.round(v * d);
        }

        void open() {
            requestFocus();
            card.setAlpha(0f);
            card.setTranslationY(dp(16));
            card.animate().alpha(1f).translationY(0f).setDuration(180).start();
        }

        @Override
        protected void onMeasure(int w, int h) {
            // The card is as tall as the web one: the screen minus 3rem, at most 56rem.
            android.util.DisplayMetrics m = getResources().getDisplayMetrics();
            int top = 0;
            int bottom = 0;
            android.view.WindowInsets ins = getRootWindowInsets();
            if (ins != null) {
                top = ins.getSystemWindowInsetTop();
                bottom = ins.getSystemWindowInsetBottom();
            }
            int maxH = Math.min(dp(896), m.heightPixels - dp(48) - top - bottom);
            if (tv) {
                maxH = Math.min(Math.round(1120 * s), m.heightPixels - Math.round(60 * s));
                LayoutParams tl = (LayoutParams) card.getLayoutParams();
                tl.height = maxH;
                tl.width = Math.min(Math.round(960 * s), m.widthPixels);
                tl.topMargin = (m.heightPixels - maxH) / 2;
                tl.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                super.onMeasure(w, h);
                return;
            }
            LayoutParams lp = (LayoutParams) card.getLayoutParams();
            lp.height = maxH;
            lp.width = Math.min(dp(768), m.widthPixels - dp(40));
            lp.topMargin = top + dp(24);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            super.onMeasure(w, h);
        }

        private TextView text(String s, float sp, int weight, int color) {
            TextView v = new TextView(getContext());
            v.setText(s);
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            v.setTextColor(color);
            v.setTypeface(NativePhoneTheme.face(getContext(), weight));
            return v;
        }

        private TextView tx(String str, float px, int weight, int color) {
            TextView v = new TextView(getContext());
            v.setText(str);
            v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px * s);
            v.setTextColor(color);
            v.setTypeface(NativePhoneTheme.face(getContext(), weight));
            v.setIncludeFontPadding(false);
            return v;
        }

        private int q(float v) {
            return Math.round(v * s);
        }

        /** TV: the web card at 1920 x 1080 (rem = 20): head, scrolling notes, one focused button; keys on the view. */
        private void bindTv(JSONObject spec) throws Exception {
            head.removeAllViews();
            list.removeAllViews();
            foot.removeAllViews();
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFF070B11);
            bg.setCornerRadius(q(30));
            bg.setStroke(Math.max(1, q(1)), 0x1AFFFFFF);
            card.setBackground(bg);
            head.setPadding(q(35), q(38), q(35), q(15));
            list.setPadding(q(35), 0, q(40), q(10));
            foot.setPadding(q(35), q(25), q(35), q(25));
            foot.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {
                new android.graphics.drawable.ColorDrawable(0x1AFFFFFF)}) {
                @Override
                public void draw(android.graphics.Canvas c) {
                    android.graphics.Rect b = getBounds();
                    android.graphics.Paint pt = new android.graphics.Paint();
                    pt.setColor(0x1AFFFFFF);
                    c.drawRect(b.left, b.top, b.right, b.top + Math.max(1, q(1)), pt);
                }
            });
            TextView eyebrow = tx(spec.optString("eyebrow").toUpperCase(), 15, 700, accent);
            eyebrow.setLetterSpacing(0.2f);
            LinearLayout eyeRow = new LinearLayout(getContext());
            eyeRow.setGravity(Gravity.CENTER_VERTICAL);
            View spark = new View(getContext()) {
                @Override
                protected void onDraw(android.graphics.Canvas c) {
                    android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                    pt.setStyle(android.graphics.Paint.Style.STROKE);
                    pt.setStrokeWidth(q(1.9f));
                    pt.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                    pt.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                    pt.setColor(accent);
                    float u = getWidth() / 24f;
                    android.graphics.Path big = new android.graphics.Path();
                    big.moveTo(9.9f * u, 4.2f * u);
                    big.quadTo(10.7f * u, 10.4f * u, 15.5f * u, 12.3f * u);
                    big.quadTo(10.7f * u, 14.2f * u, 9.9f * u, 20.4f * u);
                    big.quadTo(9.1f * u, 14.2f * u, 4.3f * u, 12.3f * u);
                    big.quadTo(9.1f * u, 10.4f * u, 9.9f * u, 4.2f * u);
                    c.drawPath(big, pt);
                    c.drawLine(19f * u, 3f * u, 19f * u, 7f * u, pt);
                    c.drawLine(17f * u, 5f * u, 21f * u, 5f * u, pt);
                    c.drawLine(20f * u, 17f * u, 20f * u, 19f * u, pt);
                    c.drawLine(19f * u, 18f * u, 21f * u, 18f * u, pt);
                }
            };
            eyeRow.addView(spark, new LinearLayout.LayoutParams(q(24), q(24)));
            eyebrow.setPadding(q(11), 0, 0, 0);
            eyeRow.addView(eyebrow);
            LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            el.bottomMargin = q(24);
            head.addView(eyeRow, el);
            TextView title = tx(spec.optString("title"), 30, 800, Color.WHITE);
            title.setLetterSpacing(-0.025f);
            head.addView(title);
            JSONArray releases = spec.optJSONArray("releases");
            for (int i = 0; releases != null && i < releases.length(); i++) {
                JSONObject r = releases.getJSONObject(i);
                if (i > 0) list.addView(new View(getContext()), new LinearLayout.LayoutParams(1, q(30)));
                if (r.optBoolean("showVersion")) {
                    LinearLayout line = new LinearLayout(getContext());
                    line.setGravity(Gravity.CENTER_VERTICAL);
                    line.addView(tx(r.optString("version"), 17.5f, 700, 0xB3FFFFFF));
                    if (r.optBoolean("latest")) {
                        TextView l = tx(spec.optString("latest", "Latest").toUpperCase(), 14, 700, accent);
                        l.setLetterSpacing(0.16f);
                        l.setPadding(q(10), 0, 0, 0);
                        line.addView(l);
                    }
                    LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    ll.topMargin = q(6);
                    ll.bottomMargin = q(25);
                    list.addView(line, ll);
                }
                JSONArray sections = r.optJSONArray("sections");
                for (int k = 0; sections != null && k < sections.length(); k++) {
                    JSONObject sec = sections.getJSONObject(k);
                    TextView h = tx(sec.optString("title").toUpperCase(), 15, 700, accent);
                    h.setLetterSpacing(0.18f);
                    LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    hl.topMargin = q(k == 0 ? 0 : 20);
                    list.addView(h, hl);
                    JSONArray items = sec.optJSONArray("items");
                    for (int n = 0; items != null && n < items.length(); n++) {
                        LinearLayout row = new LinearLayout(getContext());
                        TextView dot = tx("\u2022", 17.5f, 700, accent);
                        dot.setLayoutParams(new LinearLayout.LayoutParams(q(20), ViewGroup.LayoutParams.WRAP_CONTENT));
                        dot.setLineSpacing(0, 1.4f);
                        row.addView(dot);
                        TextView body = tx(items.getString(n), 17.5f, 400, 0xD9FFFFFF);
                        body.setLineSpacing(0, 1.4f);
                        row.addView(body, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        rl.topMargin = q(12);
                        list.addView(row, rl);
                    }
                }
            }
            TextView button = tx(spec.optString("button"), 20, 700, 0xFF111111);
            button.setGravity(Gravity.CENTER);
            button.setMinHeight(q(65));
            GradientDrawable bb = new GradientDrawable();
            bb.setColor(Color.WHITE);
            bb.setCornerRadius(q(40));
            button.setBackground(bb);
            foot.addView(button, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (scrollView != null) scrollView.post(() -> scrollView.scrollTo(0, 0));
        }

        void bind(JSONObject spec) throws Exception {
            String[] p = spec.optString("accent", "247 198 0").trim().split("[ ,]+");
            if (p.length >= 3) accent = Color.rgb(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            tv = spec.optBoolean("tv");
            s = getResources().getDisplayMetrics().widthPixels / 1920f;
            if (tv) {
                bindTv(spec);
                return;
            }
            head.removeAllViews();
            list.removeAllViews();
            foot.removeAllViews();
            TextView eyebrow = text(spec.optString("eyebrow").toUpperCase(), 12, 700, accent);
            eyebrow.setLetterSpacing(0.2f);
            LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            el.bottomMargin = dp(14);
            head.addView(eyebrow, el);
            head.addView(text(spec.optString("title"), 24, 800, Color.WHITE));
            JSONArray releases = spec.optJSONArray("releases");
            for (int i = 0; releases != null && i < releases.length(); i++) {
                JSONObject r = releases.getJSONObject(i);
                if (r.optBoolean("showVersion")) {
                    LinearLayout line = new LinearLayout(getContext());
                    line.setOrientation(LinearLayout.HORIZONTAL);
                    line.setGravity(Gravity.CENTER_VERTICAL);
                    line.addView(text(r.optString("version"), 14, 700, 0xB3FFFFFF));
                    if (r.optBoolean("latest")) {
                        TextView l = text(spec.optString("latest", "Latest").toUpperCase(), 11, 700, accent);
                        l.setLetterSpacing(0.16f);
                        l.setPadding(dp(8), 0, 0, 0);
                        line.addView(l);
                    }
                    LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    ll.topMargin = dp(i == 0 ? 8 : 20);
                    list.addView(line, ll);
                }
                JSONArray sections = r.optJSONArray("sections");
                for (int s = 0; sections != null && s < sections.length(); s++) {
                    JSONObject sec = sections.getJSONObject(s);
                    TextView h = text(sec.optString("title").toUpperCase(), 12, 700, accent);
                    h.setLetterSpacing(0.18f);
                    LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    hl.topMargin = dp(16);
                    list.addView(h, hl);
                    JSONArray items = sec.optJSONArray("items");
                    for (int k = 0; items != null && k < items.length(); k++) {
                        LinearLayout row = new LinearLayout(getContext());
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        TextView dot = text("•", 14, 700, accent);
                        dot.setLayoutParams(new LinearLayout.LayoutParams(dp(16), ViewGroup.LayoutParams.WRAP_CONTENT));
                        row.addView(dot);
                        TextView body = text(items.getString(k), 14, 400, 0xD9FFFFFF);
                        body.setLineSpacing(0, 1.35f);
                        row.addView(body, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        rl.topMargin = dp(8);
                        list.addView(row, rl);
                    }
                }
            }
            TextView button = text(spec.optString("button"), 16, 700, Color.WHITE);
            button.setGravity(Gravity.CENTER);
            button.setMinHeight(dp(52));
            GradientDrawable bb = new GradientDrawable();
            bb.setColor(0xFF1C1E24);
            bb.setCornerRadius(dp(30));
            bb.setStroke(Math.max(1, dp(1)), 0x26FFFFFF);
            button.setBackground(bb);
            button.setOnClickListener(v -> emit("continue"));
            foot.addView(button, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }
}
