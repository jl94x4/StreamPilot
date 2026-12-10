package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.servermanagerportal.mediaplayer.compat.JSObject;
import com.servermanagerportal.mediaplayer.compat.Plugin;
import com.servermanagerportal.mediaplayer.compat.PluginCall;
import com.servermanagerportal.mediaplayer.compat.PluginMethod;
import com.servermanagerportal.mediaplayer.compat.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Native phone Home (beta). Touch-only poster rows drawn above the WebView, below the web header.
 * The page stays the data layer: it sends the rows and opens whatever the user taps.
 */
@CapacitorPlugin(name = "NativePhoneHome")
public class NativePhoneHomePlugin extends Plugin {

    private static final int BG = 0xFF07080C;

    private PhoneHomeView view;
    private NativeHomeImages images;

    /** {rows: "<json>", top: px}: bind the rows and show the view from `top` px down. */
    @PluginMethod
    public void show(PluginCall call) {
        final String json = call.getString("rows", "");
        final Integer top = call.getInt("top", 0);
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                view.bind(parse(json));
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
                int px = Math.max(0, top == null ? 0 : top);
                if (lp.topMargin != px) {
                    lp.topMargin = px;
                    view.setLayoutParams(lp);
                }
                view.setVisibility(View.VISIBLE);
                call.resolve();
            } catch (Throwable t) {
                call.reject(String.valueOf(t.getMessage()));
            }
        });
    }

    /** `show` without a PluginCall: Kotlin boot (no web page) puts the phone Home rows up from [top] px. */
    void showRowsJson(final String json, final int top) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                view.bind(parse(json));
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
                int px = Math.max(0, top);
                if (lp.topMargin != px) {
                    lp.topMargin = px;
                    view.setLayoutParams(lp);
                }
                view.setVisibility(View.VISIBLE);
            } catch (Throwable t) {
                android.util.Log.w("SPSwallowed", "NativePhoneHomePlugin:showRowsJson " + t.getClass().getSimpleName());
            }
        });
    }

    @PluginMethod
    public void hide(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && view != null) activity.runOnUiThread(() -> view.setVisibility(View.GONE));
        call.resolve();
    }

    private NativePhoneGridView grid;

    /** The live plugin and a navigation hook (PhoneNavigator): sees opens before they go to JS; true = handled. */
    static volatile NativePhoneHomePlugin instance;

    interface Interceptor {
        boolean handle(String event, String rowId, String key);
    }

    static volatile Interceptor interceptor;

    @Override
    public void load() {
        instance = this;
        PhoneNavigator.INSTANCE.init(getContext());
    }

    /** An open straight to JS, past the interceptor (a title the navigator could not draw). */
    void emitRaw(String event, String rowId, String key) {
        JSObject data = new JSObject();
        if ("gridOpen".equals(event)) {
            data.put("key", key);
        } else {
            data.put("rowId", rowId);
            data.put("key", key);
        }
        notifyListeners(event, data);
    }

    /** {items: "<json>", top: px, reset: bool}: the Library poster grid, from `top` px down. */
    @PluginMethod
    public void showGrid(PluginCall call) {
        final String json = call.getString("items", "");
        final Integer top = call.getInt("top", 0);
        final boolean reset = Boolean.TRUE.equals(call.getBoolean("reset", false));
        final Integer right = call.getInt("right", 0);
        final Integer collapse = call.getInt("collapse", 0);
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                if (grid == null) {
                    if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
                    grid = new NativePhoneGridView(activity, images, new NativePhoneGridView.Listener() {
                        @Override
                        public void onOpen(String key) {
                            Interceptor hook = interceptor;
                            if (hook != null && hook.handle("gridOpen", "", key)) return;
                            JSObject data = new JSObject();
                            data.put("key", key);
                            notifyListeners("gridOpen", data);
                        }

                        @Override
                        public void onLongPress(String key) {
                            JSObject data = new JSObject();
                            data.put("key", key);
                            notifyListeners("gridLongPress", data);
                        }

                        @Override
                        public void onNearEnd() {
                            notifyListeners("gridEnd", new JSObject());
                        }

                        @Override
                        public void onScrollOffset(int px) {
                            JSObject data = new JSObject();
                            data.put("key", String.valueOf(px));
                            notifyListeners("gridScroll", data);
                        }
                    });
                    grid.setVisibility(View.GONE);
                    android.view.View web = getBridge() == null ? null : getBridge().getWebView();
                    ViewGroup parent = web != null && web.getParent() instanceof ViewGroup
                        ? (ViewGroup) web.getParent()
                        : activity.findViewById(android.R.id.content);
                    parent.addView(grid, new ViewGroup.MarginLayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) grid.getLayoutParams();
                int px = Math.max(0, top == null ? 0 : top);
                int rightPx = Math.max(0, right == null ? 0 : right);
                int collapsePx = Math.max(0, collapse == null ? 0 : collapse);
                View host = (View) grid.getParent();
                // Tall enough that its bottom still reaches the screen's bottom after it has slid up by `collapse`.
                int height = host != null && host.getHeight() > 0 ? host.getHeight() - px + collapsePx : ViewGroup.LayoutParams.MATCH_PARENT;
                if (lp.topMargin != px || lp.rightMargin != rightPx || lp.height != height) {
                    lp.topMargin = px;
                    lp.rightMargin = rightPx;
                    lp.height = height;
                    grid.setLayoutParams(lp);
                }
                grid.setCollapse(collapsePx);
                grid.setVisibility(View.VISIBLE);
                // Bind once the view has a width (first show): the column count depends on it.
                grid.post(() -> {
                    try {
                        grid.bind(json, reset);
                    } catch (Throwable t) {
                        // bad payload: leave the previous grid
                    }
                });
                call.resolve();
            } catch (Throwable t) {
                call.reject(String.valueOf(t.getMessage()));
            }
        });
    }

    @PluginMethod
    public void hideGrid(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && grid != null) {
            activity.runOnUiThread(() -> {
                grid.setVisibility(View.GONE);
                grid.setTranslationY(0f);
            });
        }
        call.resolve();
    }

    private View emptyView;
    private JSONObject emptyData = new JSONObject();

    /** {data: json}: empty / notice panels (box + title / body text) measured off the page, device px, drawn above it. */
    @PluginMethod
    public void setEmpty(PluginCall call) {
        final String json = call.getString("data", "{}");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                emptyData = new JSONObject(json);
                ensureEmpty(activity);
                emptyView.setVisibility(View.VISIBLE);
                emptyView.invalidate();
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativePhoneHome:empty " + ignored); }
            call.resolve();
        });
    }

    @PluginMethod
    public void hideEmpty(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && emptyView != null) activity.runOnUiThread(() -> emptyView.setVisibility(View.GONE));
        call.resolve();
    }

    private void ensureEmpty(Activity activity) {
        if (emptyView != null) return;
        final Context ctx = activity;
        emptyView = new View(activity) {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.RectF rf = new android.graphics.RectF();
            @Override protected void onDraw(android.graphics.Canvas c) {
                JSONArray boxes = emptyData.optJSONArray("boxes");
                if (boxes != null) {
                    for (int i = 0; i < boxes.length(); i++) {
                        JSONObject b = boxes.optJSONObject(i);
                        if (b == null) continue;
                        float x = (float) b.optDouble("x"), y = (float) b.optDouble("y"), w = (float) b.optDouble("w"), h = (float) b.optDouble("h");
                        float r = (float) b.optDouble("r"), sw = (float) b.optDouble("sw");
                        p.setStyle(android.graphics.Paint.Style.FILL);
                        p.setColor(b.optInt("fill"));
                        rf.set(x, y, x + w, y + h);
                        c.drawRoundRect(rf, r, r, p);
                        if (sw > 0) {
                            p.setStyle(android.graphics.Paint.Style.STROKE);
                            p.setStrokeWidth(sw);
                            p.setColor(b.optInt("stroke"));
                            rf.set(x + sw / 2, y + sw / 2, x + w - sw / 2, y + h - sw / 2);
                            c.drawRoundRect(rf, Math.max(0, r - sw / 2), Math.max(0, r - sw / 2), p);
                        }
                    }
                }
                JSONArray texts = emptyData.optJSONArray("texts");
                if (texts != null) {
                    for (int i = 0; i < texts.length(); i++) {
                        JSONObject o = texts.optJSONObject(i);
                        if (o == null) continue;
                        android.text.TextPaint tp = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                        tp.setTextSize((float) o.optDouble("size", 16));
                        tp.setColor(o.optInt("color"));
                        tp.setTypeface(NativePhoneTheme.face(ctx, o.optInt("weight", 400)));
                        int w = Math.max(1, Math.round((float) o.optDouble("w")));
                        android.text.StaticLayout layout = android.text.StaticLayout.Builder
                            .obtain(o.optString("t"), 0, o.optString("t").length(), tp, w)
                            .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build();
                        float x = (float) o.optDouble("x"), y = (float) o.optDouble("y"), h = (float) o.optDouble("h");
                        c.save();
                        c.translate(x, y + Math.max(0f, (h - layout.getHeight()) / 2f));
                        layout.draw(c);
                        c.restore();
                    }
                }
            }
        };
        emptyView.setClickable(false);
        emptyView.setVisibility(View.GONE);
        android.view.View web = getBridge() == null ? null : getBridge().getWebView();
        ViewGroup parent = web != null && web.getParent() instanceof ViewGroup
            ? (ViewGroup) web.getParent()
            : activity.findViewById(android.R.id.content);
        parent.addView(emptyView, new ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private View skeletonView;
    private float[] skeletonRects = new float[0];

    /** {rects: "[[x,y,w,h,radius],...]"} (device px): the page's loading placeholders, static, drawn above the page. */
    @PluginMethod
    public void setSkeleton(PluginCall call) {
        final String json = call.getString("rects", "[]");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                JSONArray a = new JSONArray(json);
                float[] out = new float[a.length() * 5];
                for (int i = 0; i < a.length(); i++) {
                    JSONArray r = a.getJSONArray(i);
                    for (int k = 0; k < 5; k++) out[i * 5 + k] = (float) r.optDouble(k, 0);
                }
                skeletonRects = out;
                ensureSkeleton(activity);
                skeletonView.setVisibility(View.VISIBLE);
                skeletonView.invalidate();
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativePhoneHome:skeleton " + ignored); }
            call.resolve();
        });
    }

    @PluginMethod
    public void hideSkeleton(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && skeletonView != null) activity.runOnUiThread(() -> skeletonView.setVisibility(View.GONE));
        call.resolve();
    }

    private void ensureSkeleton(Activity activity) {
        if (skeletonView != null) return;
        skeletonView = new View(activity) {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.RectF rf = new android.graphics.RectF();
            @Override protected void onDraw(android.graphics.Canvas c) {
                p.setColor(0x14FFFFFF);
                float[] r = skeletonRects;
                for (int i = 0; i + 4 < r.length; i += 5) {
                    rf.set(r[i], r[i + 1], r[i] + r[i + 2], r[i + 1] + r[i + 3]);
                    c.drawRoundRect(rf, r[i + 4], r[i + 4], p);
                }
            }
        };
        skeletonView.setClickable(false);
        skeletonView.setVisibility(View.GONE);
        android.view.View web = getBridge() == null ? null : getBridge().getWebView();
        ViewGroup parent = web != null && web.getParent() instanceof ViewGroup
            ? (ViewGroup) web.getParent()
            : activity.findViewById(android.R.id.content);
        parent.addView(skeletonView, new ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private FrameLayout searchField;
    private android.widget.EditText searchEdit;
    private boolean searchSetting;

    private static int argb(String css, int fallback) {
        try {
            return Color.parseColor(css);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    /**
     * {x, y, w, h (device px), text, placeholder, accent (#rrggbb), focus}: the phone search box, drawn natively over
     * the web input's place. The web input stays laid out (invisible) and stays the source of truth: typing is
     * reported as `searchText` and the page sets its query from it.
     */
    @PluginMethod
    public void setSearchField(PluginCall call) {
        final int x = call.getInt("x", 0);
        final int y = call.getInt("y", 0);
        final int w = call.getInt("w", 0);
        final int h = call.getInt("h", 0);
        final String text = call.getString("text", "");
        final String placeholder = call.getString("placeholder", "");
        final String accent = call.getString("accent", "#F5F5F5");
        final boolean focus = Boolean.TRUE.equals(call.getBoolean("focus", false));
        final Activity activity = getActivity();
        if (activity == null || w < 2 || h < 2) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureSearchField(activity, accent);
                searchEdit.setHint(placeholder);
                String now = String.valueOf(searchEdit.getText());
                if (!now.equals(text)) {
                    searchSetting = true;
                    searchEdit.setText(text);
                    searchEdit.setSelection(searchEdit.length());
                    searchSetting = false;
                }
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) searchField.getLayoutParams();
                if (lp.leftMargin != x || lp.topMargin != y || lp.width != w || lp.height != h) {
                    lp.leftMargin = x;
                    lp.topMargin = y;
                    lp.width = w;
                    lp.height = h;
                    searchField.setLayoutParams(lp);
                }
                searchField.setVisibility(View.VISIBLE);
                if (focus && !searchEdit.hasFocus()) {
                    searchEdit.requestFocus();
                    android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(searchEdit, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                }
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativePhoneHome:searchField " + ignored); }
            call.resolve();
        });
    }

    @PluginMethod
    public void hideSearchField(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && searchField != null) {
            activity.runOnUiThread(() -> {
                if (searchEdit != null && searchEdit.hasFocus()) {
                    android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.hideSoftInputFromWindow(searchEdit.getWindowToken(), 0);
                    searchEdit.clearFocus();
                }
                searchField.setVisibility(View.GONE);
            });
        }
        call.resolve();
    }

    private void ensureSearchField(Activity activity, String accent) {
        final float d = activity.getResources().getDisplayMetrics().density;
        final int accentColor = argb(accent, 0xFFF5F5F5);
        if (searchField != null) {
            ((android.graphics.drawable.GradientDrawable) searchField.getBackground()).setStroke(
                Math.round(2 * d), searchEdit.hasFocus() ? accentColor : 0xCC30363D);
            searchField.setTag(accentColor);
            return;
        }
        searchField = new FrameLayout(activity);
        searchField.setTag(accentColor);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xE60D1117);
        bg.setCornerRadius(12 * d);
        bg.setStroke(Math.round(2 * d), 0xCC30363D);
        searchField.setBackground(bg);
        searchField.setVisibility(View.GONE);

        searchEdit = new android.widget.EditText(activity);
        searchEdit.setBackground(null);
        searchEdit.setSingleLine(true);
        searchEdit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
        searchEdit.setTextColor(0xFFC9D1D9);
        searchEdit.setHintTextColor(0x8C8B949E);
        searchEdit.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        searchEdit.setGravity(Gravity.CENTER_VERTICAL);
        searchEdit.setPadding(Math.round(44 * d), 0, Math.round(44 * d), 0);
        searchEdit.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        searchEdit.setHighlightColor(0x55FFFFFF);
        searchEdit.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                if (searchSetting) return;
                JSObject data = new JSObject();
                data.put("key", s.toString());
                notifyListeners("searchText", data);
            }
        });
        searchEdit.setOnEditorActionListener((v, action, ev) -> {
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
                v.clearFocus();
                return true;
            }
            return false;
        });
        searchEdit.setOnFocusChangeListener((v, has) -> {
            Object tag = searchField.getTag();
            int c = tag instanceof Integer ? (Integer) tag : 0xFFF5F5F5;
            ((android.graphics.drawable.GradientDrawable) searchField.getBackground()).setStroke(
                Math.round(2 * d), has ? c : 0xCC30363D);
        });
        searchField.addView(searchEdit, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // The magnifier: 16dp at left 14dp, the muted text colour, as the web icon.
        View icon = new View(activity) {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas c) {
                float s = getWidth();
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setColor(0xFF8B949E);
                p.setStrokeWidth(s * 0.125f);
                p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                c.drawCircle(s * 0.46f, s * 0.46f, s * 0.33f, p);
                c.drawLine(s * 0.70f, s * 0.70f, s * 0.92f, s * 0.92f, p);
            }
        };
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Math.round(16 * d), Math.round(16 * d));
        ilp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        ilp.leftMargin = Math.round(14 * d);
        searchField.addView(icon, ilp);

        android.view.View web = getBridge() == null ? null : getBridge().getWebView();
        ViewGroup parent = web != null && web.getParent() instanceof ViewGroup
            ? (ViewGroup) web.getParent()
            : activity.findViewById(android.R.id.content);
        parent.addView(searchField, new ViewGroup.MarginLayoutParams(1, 1));
    }

    private static final class Item {
        String key = "";
        String img = "";
        float progress;
        boolean viewMore;
        String label = "";
        String title = "";
        String sub = "";
        String note = "";
        boolean watched;
        boolean spoiler;
        boolean play;
        String tick = "";
    }

    private static final class RowData {
        String id = "";
        String title = "";
        String aspect = "2/3";
        boolean captions;
        boolean round;
        final List<Item> items = new ArrayList<>();
    }

    private List<RowData> parse(String json) throws Exception {
        List<RowData> out = new ArrayList<>();
        JSONArray rows = new JSONObject(json).optJSONArray("rows");
        if (rows == null) return out;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.getJSONObject(i);
            RowData row = new RowData();
            row.id = r.optString("id");
            row.title = r.optString("title");
            row.aspect = r.optString("aspect", "2/3");
            row.captions = r.optBoolean("captions", false);
            row.round = r.optBoolean("round", false);
            JSONArray items = r.optJSONArray("items");
            if (items != null) {
                for (int j = 0; j < items.length(); j++) {
                    JSONObject c = items.getJSONObject(j);
                    Item it = new Item();
                    it.key = c.optString("key");
                    it.img = c.optString("img");
                    it.progress = (float) c.optDouble("progress", 0);
                    it.viewMore = c.optBoolean("viewMore", false);
                    it.label = c.optString("label");
                    it.title = c.optString("title");
                    it.sub = c.optString("sub");
                    it.note = c.optString("note");
                    it.watched = c.optBoolean("watched", false);
                    it.spoiler = c.optBoolean("spoiler", false);
                    it.play = c.optBoolean("play", false);
                    it.tick = c.optString("tick", "");
                    row.items.add(it);
                }
            }
            if (!row.items.isEmpty()) out.add(row);
        }
        return out;
    }

    private void ensureView(Activity activity) {
        if (view != null) return;
        if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
        view = new PhoneHomeView(activity);
        view.setVisibility(View.GONE);
        android.view.View web = getBridge() == null ? null : getBridge().getWebView();
        ViewGroup parent = web != null && web.getParent() instanceof ViewGroup
            ? (ViewGroup) web.getParent()
            : activity.findViewById(android.R.id.content);
        // Above the WebView (touches must reach it); the page keeps its header above `top`.
        parent.addView(view, new ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void emit(String rowId, String key) {
        Interceptor hook = interceptor;
        if (hook != null && hook.handle("open", rowId, key)) return;
        JSObject data = new JSObject();
        data.put("rowId", rowId);
        data.put("key", key);
        notifyListeners("open", data);
    }

    private void emitLongPress(String rowId, String key) {
        JSObject data = new JSObject();
        data.put("rowId", rowId);
        data.put("key", key);
        notifyListeners("longPress", data);
    }

    private final class PhoneHomeView extends FrameLayout {
        private final float d;
        private final RecyclerView list;
        private List<RowData> rows = new ArrayList<>();
        private final RecyclerView.RecycledViewPool cardPool = new RecyclerView.RecycledViewPool();

        PhoneHomeView(Context context) {
            super(context);
            d = context.getResources().getDisplayMetrics().density;
            setBackgroundColor(BG);
            list = new RecyclerView(context);
            list.setLayoutManager(new LinearLayoutManager(context));
            list.setAdapter(new RowAdapter());
            list.setClipToPadding(false);
            list.setPadding(0, 0, 0, dp(24));
            list.setOverScrollMode(View.OVER_SCROLL_NEVER);
            addView(list, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            NativePhoneTheme.addListener(() -> list.getAdapter().notifyDataSetChanged());
        }

        int dp(float v) {
            return Math.round(v * d);
        }

        void bind(List<RowData> next) {
            rows = next;
            list.getAdapter().notifyDataSetChanged();
        }

        private final class RowAdapter extends RecyclerView.Adapter<RowHolder> {
            @NonNull
            @Override
            public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                return new RowHolder(new RowView(parent.getContext()));
            }

            @Override
            public void onBindViewHolder(@NonNull RowHolder holder, int position) {
                holder.row.bind(rows.get(position));
            }

            @Override
            public int getItemCount() {
                return rows.size();
            }
        }

        private final class RowHolder extends RecyclerView.ViewHolder {
            final RowView row;

            RowHolder(RowView v) {
                super(v);
                row = v;
            }
        }

        private final class RowView extends android.widget.LinearLayout {
            private final TextView title;
            private final RecyclerView cards;
            private RowData data;

            RowView(Context context) {
                super(context);
                setOrientation(VERTICAL);
                setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                title = new TextView(context);
                title.setTextColor(Color.WHITE);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setGravity(Gravity.CENTER_VERTICAL);
                title.setPadding(dp(16), dp(16), dp(16), dp(10));
                addView(title);
                cards = new RecyclerView(context);
                cards.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false));
                cards.setRecycledViewPool(cardPool);
                cards.setClipToPadding(false);
                cards.setPadding(dp(16), 0, dp(16), 0);
                cards.setOverScrollMode(View.OVER_SCROLL_NEVER);
                cards.setAdapter(new CardAdapter());
                addView(cards, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            }

            void bind(RowData row) {
                data = row;
                title.setText(row.title);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18 * NativePhoneTheme.scale());
                title.setTypeface(NativePhoneTheme.face(getContext(), 700));
                float ms = dp(16 * NativePhoneTheme.scale());
                android.graphics.drawable.Drawable mk = NativePhoneTheme.markerDrawable(NativePhoneTheme.marker(), ms);
                if (mk != null) mk.setBounds(0, 0, mk.getIntrinsicWidth(), mk.getIntrinsicHeight());
                title.setCompoundDrawablesRelative(mk, null, null, null);
                title.setCompoundDrawablePadding(mk == null ? 0 : dp(10));
                cards.getAdapter().notifyDataSetChanged();
                cards.scrollToPosition(0);
            }

            private int cardW() {
                if (data.round) return dp(104);
                if ("16/9".equals(data.aspect)) return dp(220);
                if ("square".equals(data.aspect)) return dp(140);
                return dp(120);
            }

            private int cardH() {
                if (data.round) return dp(104);
                if ("16/9".equals(data.aspect)) return dp(124);
                if ("square".equals(data.aspect)) return dp(140);
                return dp(180);
            }

            private final class CardAdapter extends RecyclerView.Adapter<CardHolder> {
                @NonNull
                @Override
                public CardHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                    return new CardHolder(new CardView(parent.getContext()));
                }

                @Override
                public void onBindViewHolder(@NonNull CardHolder holder, int position) {
                    holder.card.bind(data.items.get(position), data.id, cardW(), cardH(), data.captions, data.round);
                }

                @Override
                public int getItemCount() {
                    return data == null ? 0 : data.items.size();
                }
            }
        }

        private final class CardHolder extends RecyclerView.ViewHolder {
            final CardView card;

            CardHolder(CardView v) {
                super(v);
                card = v;
            }
        }

        private final class CardView extends android.widget.LinearLayout {
            private final FrameLayout frame;
            private final ImageView image;
            private final View bar;
            private final TextView label;
            private final View playBadge;
            private final TextView title;
            private final TextView sub;
            private final TextView note;
            private boolean circle;

            CardView(Context context) {
                super(context);
                setOrientation(VERTICAL);
                frame = new FrameLayout(context);
                image = new ImageView(context);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setBackgroundColor(0xFF161B24);
                frame.addView(image, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
                bar = new View(context);
                frame.addView(bar, new FrameLayout.LayoutParams(0, dp(3), Gravity.BOTTOM | Gravity.START));
                label = new TextView(context);
                label.setTextColor(Color.WHITE);
                label.setGravity(Gravity.CENTER);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                label.setTypeface(Typeface.DEFAULT_BOLD);
                frame.addView(label, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
                // Trailer cards: a dark round badge with a white play triangle, centred on the picture.
                playBadge = new View(context) {
                    private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                    private final android.graphics.Path tri = new android.graphics.Path();

                    @Override
                    protected void onDraw(android.graphics.Canvas c) {
                        float w = getWidth();
                        float h = getHeight();
                        paint.setColor(0x99000000);
                        c.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, paint);
                        paint.setColor(Color.WHITE);
                        tri.reset();
                        tri.moveTo(w * 0.40f, h * 0.30f);
                        tri.lineTo(w * 0.40f, h * 0.70f);
                        tri.lineTo(w * 0.72f, h * 0.50f);
                        tri.close();
                        c.drawPath(tri, paint);
                    }
                };
                playBadge.setVisibility(View.GONE);
                frame.addView(playBadge, new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER));
                frame.setClipToOutline(true);
                frame.setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v, Outline outline) {
                        outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), circle ? Math.min(v.getWidth(), v.getHeight()) / 2f : dp(NativePhoneTheme.radius()));
                    }
                });
                addView(frame, new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
                title = new TextView(context);
                title.setTextColor(Color.WHITE);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                title.setPadding(dp(2), dp(6), dp(2), 0);
                addView(title);
                sub = new TextView(context);
                sub.setTextColor(0xFF8D96A5);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                sub.setSingleLine(true);
                sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
                sub.setPadding(dp(2), 0, dp(2), 0);
                addView(sub);
                // New Season / premiere line, bold in the accent colour like the web phone poster.
                note = new TextView(context);
                note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                note.setSingleLine(true);
                note.setEllipsize(android.text.TextUtils.TruncateAt.END);
                note.setPadding(dp(2), 0, dp(2), 0);
                addView(note);
            }

            private View tickView;

            void bind(final Item item, final String rowId, int w, int h, boolean captions, boolean round) {
                frame.invalidateOutline();
                NativePhoneTheme.spoiler(image, item.spoiler && !item.viewMore);
                bar.setBackgroundColor(0xFFF7C600); // progress bars never follow the accent
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13 * NativePhoneTheme.scale());
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12 * NativePhoneTheme.scale());
                note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12 * NativePhoneTheme.scale());
                note.setTextColor(NativePhoneTheme.accent);
                note.setTypeface(NativePhoneTheme.face(getContext(), 700));
                title.setTypeface(NativePhoneTheme.face(getContext(), 700));
                sub.setTypeface(NativePhoneTheme.face(getContext(), 400));
                if (tickView != null) {
                    frame.removeView(tickView);
                    tickView = null;
                }
                if (item.watched && !item.viewMore) {
                    NativePhoneTheme.addTick(frame, item.tick.isEmpty() ? NativePhoneTheme.tickPosition : item.tick, item.progress > 0.01f, d);
                    tickView = frame.getChildAt(frame.getChildCount() - 1);
                }
                if (circle != round) {
                    circle = round;
                    frame.invalidateOutline();
                    title.setGravity(round ? Gravity.CENTER_HORIZONTAL : Gravity.START);
                }
                RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, dp(10), 0);
                setLayoutParams(lp);
                android.widget.LinearLayout.LayoutParams fl = (android.widget.LinearLayout.LayoutParams) frame.getLayoutParams();
                fl.height = h;
                frame.setLayoutParams(fl);
                playBadge.setVisibility(item.play && !item.viewMore ? View.VISIBLE : View.GONE);
                title.setVisibility(captions && !item.viewMore && !item.title.isEmpty() ? View.VISIBLE : View.GONE);
                sub.setVisibility(captions && !item.viewMore && !item.sub.isEmpty() ? View.VISIBLE : View.GONE);
                title.setText(item.title);
                sub.setText(item.sub);
                note.setText(item.note);
                note.setVisibility(captions && !item.viewMore && !item.note.isEmpty() ? View.VISIBLE : View.GONE);
                if (item.viewMore) {
                    image.setTag(null);
                    image.setImageDrawable(null);
                    label.setText(item.label);
                    label.setVisibility(View.VISIBLE);
                    bar.setVisibility(View.GONE);
                } else {
                    label.setVisibility(View.GONE);
                    images.load(item.img, image, w, h, () -> image.setTag(null));
                    FrameLayout.LayoutParams bl = (FrameLayout.LayoutParams) bar.getLayoutParams();
                    bl.width = Math.round(w * Math.max(0f, Math.min(1f, item.progress)));
                    bar.setLayoutParams(bl);
                    bar.setVisibility(item.progress > 0.01f ? View.VISIBLE : View.GONE);
                }
                setOnClickListener(v -> emit(rowId, item.key));
                // Same item menu the web poster opens on a long press (not on the row's "View more" card).
                if (item.viewMore) {
                    setOnLongClickListener(null);
                    setLongClickable(false);
                } else {
                    setOnLongClickListener(v -> {
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                        emitLongPress(rowId, item.key);
                        return true;
                    });
                }
            }
        }
    }
}
