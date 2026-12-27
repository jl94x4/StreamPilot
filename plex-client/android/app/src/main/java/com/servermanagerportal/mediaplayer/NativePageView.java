package com.servermanagerportal.mediaplayer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.widget.OverScroller;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The shared native page: a vertically scrolling page described by a JSON spec (the Person and Insights screens are built on it,
 * see "Shared native page container" in native-everything-plan.md). Kotlin says what is on the page; this lays it out and draws it.
 *
 * Spec, in layout units of a {@code vw}-wide screen (960 on a TV, like the grid): {@code {vw, padL, padT, padR, bottomPad, gap, blocks:[node]}}.
 * Nodes (stacked top to bottom, {@code gap} between them unless a node has its own {@code top}):
 * <ul>
 * <li>{@code text}: {text, size, weight, color, line, spacing (em), maxLines, align, top}</li>
 * <li>{@code stack}: {gap, children}: vertical</li>
 * <li>{@code row}: {cols, gap, children}: equal columns, wrapping every {@code cols} children</li>
 * <li>{@code box}: {key?, pad, radius, fill, border, borderColor, children}: a card; with a {@code key} it takes the D-pad focus and Enter opens it</li>
 * <li>{@code bars}: {rows:[{label, display, value}], rowH, labelSize, color}: labelled horizontal bars</li>
 * <li>{@code spacer}: {h}</li>
 * </ul>
 * Focus moves to the nearest focusable card in the pressed direction; the page scrolls to keep it in view.
 */
final class NativePageView extends FrameLayout {
    static final String PREFIX = "page~";

    private static final class Node {
        String type = "";
        float top = -1f;
        // text
        String text = "";
        float size = 10f;
        int weight = 400;
        int color = Color.WHITE;
        float line;
        float spacing;
        boolean tnum; // tabular digits (the web's tabular-nums)
        int maxLines;
        // containers
        float gap = -1f;
        int cols = 1;
        float pad;
        float radius;
        boolean lights; // Christmas: fairy lights round this box (the season bar)
        int fill;
        int focusFill, focusBorder; // a box's own focused look (the cast page's credit rows): tint + border instead of the white ring
        float focusShift;           // ...and it slides right this far (units) while focused
        float border;
        int borderColor;
        String key = "";
        float h;
        // bars
        boolean stacked;
        float barH = 4.5f;
        String badge = "";
        boolean[] hots = new boolean[0];
        String[] labels = new String[0];
        String[] displays = new String[0];
        float[] values = new float[0];
        float rowH = 12f;
        // image / layout extras
        String url = "";
        float iw, ih;
        boolean circle, hug, fixed, vcenter, contain, hero;
        float heroH = 47.5f, heroW = 200f;
        float absY, dx; // a spacer that fills down to an absolute y (the web page's); an hscroll shifted sideways
        boolean adj, webLines; // an anchor that moves with the web synopsis line count; the synopsis that counts them
        String[] paths; // an mpath icon: SVG path data in a 24 box
        int fitLines; // a synopsis that takes the chips row width first (NativeDetailsText.fitSynopsis)
        int align; // 0 start, 1 center, 2 end
        float[] widths = new float[0];
        float colW, minH, maxW, ring, up, endPad, anchorTo, anchorBase;
        boolean clip; // an hscroll that clips at its own width (the season tab bar)
        boolean anchorEnd; // a root spacer with anchorTo grows so the root block flagged anchorEnd starts at that y (a hero anchored to the bottom)
        float scrollX;
        float hpad; // extra width an autoWidth child adds to its text (beyond 2 x pad)
        Node owner; // the hscroll a card sits in
        // an action pill like the web's: accent (primary) or glass, white when focused, its icon and label measured off the web button
        boolean italic, shadow, tint;
        float minLines;
        android.graphics.Bitmap dataBmp;
        android.view.View iconView;
        boolean btn;
        boolean primary;
        android.graphics.Bitmap ico, icoF;
        String vec = ""; // a Lucide icon name ("ring" = the resume ring) drawn from NativeActionIcons instead of a bitmap
        float vfrac;
        float ix, iy, iw2, ih2, lx, lsize, bw, rpad;
        int toneInk, toneFill, toneEdge; // a pill in a resolution's colours (4K amber, 1080p blue...): label, tinted fill, border
        float minPillW, pillContent; // the pill is at least minPillW wide, its icon and label centred in the extra
        boolean strong; // the trailer pill: a brighter glass fill and border
        boolean tabPill, tabOn, revealFocus; // a season tab: white when focused, outlined when open, bare otherwise; revealFocus: moving onto it tells the page
        boolean autoW; // the pill's width is its label's text width plus lx and rpad (the web's own padding)
        int lweight = 500;
        String lbl = "";
        String chips = ""; // the file info (1080P H264 AAC) drawn on the picture
        String tag = ""; // a small label pill drawn on the picture (episode number)
        float progress; // 0..1 watched bar along the bottom of a picture
        boolean on; // arrows: there is more to scroll to
        boolean grad, vert;
        int fill2; // a left-to-right fade ends in this colour
        boolean spoiler; // the picture is shown blurred and dimmed
        boolean homeRadius; // a poster takes the corner radius Settings gives Home's posters
        boolean menuEdge; // Left off this card opens the side menu (first episode, first season tab, a show's seasons)
        boolean enter; // the episode a first Up / Down into the rail lands on (the first unwatched one)
        boolean notify; // moving focus onto it tells the page (the episode rail spotlights as you move)
        List<Node> kids = new ArrayList<>();
        // layout result (page units, relative to the page origin)
        float x, y, w, height;
        StaticLayout layout;
    }

    private final NativeEpisodeRail.Listener listener;
    private final Body body;
    private final List<Node> roots = new ArrayList<>();
    private final java.util.Map<String, android.graphics.Bitmap> spoiled = new java.util.HashMap<>();
    private final List<Node> focusables = new ArrayList<>();
    private float vw = 960f;
    private float padL = 60f, padT = 12f, padR = 40f, bottomPad = 80f, gap = 12f;
    private float k = 1f;
    private float contentH;
    private float scrollY;
    private ValueAnimator scrollAnim;
    // The episode row moves as Plex's does: the focused card stays put at the left and the cards slide under it.
    private static final long RAIL_STEP_MS = 250;
    private static final long RAIL_HOLD_MS = 130;
    private static final long RAIL_REPEAT_GAP_MS = 110;
    private ValueAnimator railAnim;
    private long lastRailStep;
    private boolean railHeld;
    /** How far the other episodes are dimmed, 0 (the row has the remote) to 1 (it does not); eased while drawing. */
    private float railDim = 1f;
    private long railDimAt;
    private Node focused;
    private String memoKey = "";
    /** The key setData wanted focused while the view had no width yet (the first layout applies it). */
    private String pendingFocus = "";
    private String sig = "";
    private int laidOutW = -1;
    private boolean suppressed;
    private int accent = NativeTheme.accent;

    private final NativeHomeImages images;
    private final java.util.Map<String, android.graphics.Bitmap> bitmaps = new java.util.HashMap<>();
    /** Told the scroll offset (px) so a backdrop layer behind the page can move with it. */
    interface ScrollListener { void onScroll(float px); }
    private ScrollListener scrollListener;
    private float reportedScrollY = Float.NaN;
    void setScrollListener(ScrollListener l) { scrollListener = l; reportedScrollY = Float.NaN; if (l == null) return; invalidate(); }
    private String backdropUrl = "";
    private float backdropH;

    NativePageView(Context context, NativeHomeImages images, NativeEpisodeRail.Listener listener) {
        super(context);
        this.images = images;
        this.listener = listener;
        setVisibility(GONE);
        setFocusable(false);
        setClipChildren(true);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        body = new Body(context);
        addView(body, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // ----- the technical pills row, built from labels (the web's .player-file-pill / .player-track-chip look) ------------------

    /** tone -> {text, fill, border} as ARGB, from the page's own CSS (alpha = round(a * 255)). */
    private static int[] toneColors(String tone) {
        switch (tone) {
            case "4k": return new int[] {0xFFFDE68A, 0x3DF59E0B, 0x80FBBF24};
            case "1080": return new int[] {0xFFBAE6FD, 0x380EA5E9, 0x7A38BDF8};
            case "720": return new int[] {0xFF99F6E4, 0x3314B8A6, 0x6B2DD4BF};
            case "hevc": return new int[] {0xFFDDD6FE, 0x428B5CF6, 0x8CA78BFA};
            case "h264": return new int[] {0xFFBFDBFE, 0x383B82F6, 0x7A60A5FA};
            case "av1": return new int[] {0xFFA7F3D0, 0x3810B981, 0x7A34D399};
            case "vp9": return new int[] {0xFFFED7AA, 0x38F97316, 0x7AFB923C};
            case "truehd": return new int[] {0xFFFDE68A, 0x3DD97706, 0x80FBBF24};
            case "dts": return new int[] {0xFFFDBA74, 0x38EA580C, 0x7AFB923C};
            case "eac3": return new int[] {0xFFA5F3FC, 0x3806B6D4, 0x7A22D3EE};
            case "ac3": return new int[] {0xFF7DD3FC, 0x3D0284C7, 0x7338BDF8};
            case "aac": return new int[] {0xFFBBF7D0, 0x3322C55E, 0x734ADE80};
            case "flac": return new int[] {0xFFC7D2FE, 0x3D4F46E5, 0x80818CF8};
            default: return new int[] {0xFFE2E8F0, 0x2E94A3B8, 0x5994A3B8}; // sd / other
        }
    }

    /** Width of a box holding one tab hscroll (autoWidth tabs): the tabs end to end plus the box padding, capped at the box's maxW (the web bar's max-width). */
    private float tabTrackWidth(Node box) {
        Node sc = box.kids.isEmpty() ? null : box.kids.get(0);
        if (sc == null || !"hscroll".equals(sc.type)) return box.maxW;
        float g = sc.gap >= 0f ? sc.gap : gap;
        float sum = 0f;
        for (int i = 0; i < sc.kids.size(); i++) sum += autoWidth(sc.kids.get(i)) + (i > 0 ? g : 0f);
        float w = sum + sc.endPad + 2f * box.pad;
        return box.maxW > 0f ? Math.min(w, box.maxW) : w;
    }

    /** A tab-like child of an hscroll with no column width: its first text's width plus the box's padding on both sides (the web pill hugs its label). */
    private float autoWidth(Node c) {
        if (c.btn && c.autoW) return pillTextWidth(c);
        Node t = c;
        while (t != null && (t.text == null || t.text.isEmpty()) && !t.kids.isEmpty()) t = t.kids.get(0);
        float text = t != null && t.text != null && !t.text.isEmpty() ? textUnits(t.text, t.weight, t.size) : 0f;
        return text + 2f * c.pad + c.hpad;
    }

    private float textUnits(String text, int weight, float size) {
        TextPaint tp = new TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(NativeFonts.face(getContext(), weight));
        tp.setTextSize(size * 100f);
        return tp.measureText(text) / 100f;
    }

    private static JSONObject kid(String type, float ix, float iy, float w, float h) throws org.json.JSONException {
        return new JSONObject().put("type", type).put("ix", ix).put("iy", iy).put("icw", w).put("ich", h);
    }

    /** A row of pills (label + tone) then the audio and subtitle chips, as the mirrored DOM row drew them. */
    /** A chip's tint laid over a nearly solid dark backing: over bright artwork the bare tint all but vanished. */
    private static int solid(int tint) {
        return androidx.core.graphics.ColorUtils.compositeColors(tint, 0xE6080C12);
    }

    private JSONObject techRow(JSONObject o) throws org.json.JSONException {
        final float h = 14.82f, size = 7.02f, padX = 6.078f, gap = 3.594f, rad = 4.05f, icon = 7.016f, iconGap = 3.414f;
        JSONArray kids = new JSONArray();
        float x = 0f;
        JSONArray pills = o.optJSONArray("pills");
        for (int i = 0; pills != null && i < pills.length(); i++) {
            JSONObject p = pills.optJSONObject(i);
            if (p == null) continue;
            String text = p.optString("l").toUpperCase(java.util.Locale.ROOT);
            int[] c = toneColors(p.optString("tone"));
            float w = textUnits(text, 500, size) + padX * 2f;
            kids.put(kid("mrect", x, 0f, w, h).put("fill", String.format("#%08X", solid(c[1]))).put("border", 0.5).put("borderColor", String.format("#%08X", c[2])).put("radius", rad));
            kids.put(kid("mtext", x + padX, 3.875f, w - padX * 2f, 7f).put("text", text).put("size", size).put("weight", 500).put("color", String.format("#%08X", c[0])).put("spacing", 0));
            x += w + gap;
        }
        String[] chips = {o.optString("audio"), o.optString("subs")};
        for (int i = 0; i < 2; i++) {
            if (i == 0 && chips[0].isEmpty()) continue;
            if (i == 1 && !o.optBoolean("tracks", false)) continue;
            String text = chips[i];
            float tw = textUnits(text, 500, size);
            float w = padX * 2f + icon + iconGap + tw;
            kids.put(kid("mrect", x, 0f, w, h).put("fill", "#E6080C12").put("border", 0.5).put("borderColor", "#24FFFFFF").put("radius", rad));
            JSONObject ic = kid("mpath", x + padX, 3.898f, icon, icon).put("color", "#FFFFFFFF");
            ic.put("ds", i == 0
                ? new JSONArray().put("M11 5 6 9H2v6h4l5 4V5z").put("M15.54 8.46a5 5 0 0 1 0 7.07").put("M19.07 4.93a10 10 0 0 1 0 14.14")
                : new JSONArray().put("M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z").put("M7 15h4M15 15h2M7 11h2M13 11h4"));
            kids.put(ic);
            kids.put(kid("mtext", x + padX + icon + iconGap, 3.875f, tw, 7f).put("text", text).put("size", size).put("weight", 500).put("color", "#FFFFFFFF").put("spacing", 0));
            x += w + gap;
        }
        JSONObject out = new JSONObject().put("type", "mirror").put("h", h).put("w", Math.max(0f, x - gap)).put("children", kids);
        if (o.has("top")) out.put("top", o.optDouble("top"));
        if (o.has("anchorEnd")) out.put("anchorEnd", o.optBoolean("anchorEnd"));
        if (o.has("align")) out.put("align", o.optString("align")).put("maxW", Math.max(0f, x - gap));
        return out;
    }

    private float textUnitsSp(String text, int weight, float size, float spacing) {
        TextPaint tp = new TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(NativeFonts.face(getContext(), weight));
        tp.setTextSize(size * 100f);
        tp.setLetterSpacing(spacing);
        return tp.measureText(text) / 100f;
    }

    /** A shelf heading as the web draws it: small caps label (+ aside) and a fading rule, or the accent bar and title; then the arrows. */
    private JSONObject headRow(JSONObject o) throws org.json.JSONException {
        final float rowW = 885.75f, arrowsX = 853.125f, arrowGap = 15.75f, arrow = 13.5f;
        String kind = o.optString("kind");
        JSONArray kids = new JSONArray();
        float h, arrowY;
        if ("hub".equals(kind)) {
            h = 12.09375f;
            arrowY = -7.03125f;
            String text = o.optString("text");
            StringBuilder cap = new StringBuilder();
            boolean up = true;
            for (char ch : text.toCharArray()) { cap.append(up ? Character.toUpperCase(ch) : ch); up = Character.isWhitespace(ch); }
            text = cap.toString();
            kids.put(kid("mrect", 0f, 1.765625f, 1.796875f, 8.5625f).put("fill", "#FFFFD633").put("fillEnd", "#73F7C600").put("vert", true).put("border", 0).put("borderColor", "").put("radius", 0.8984375));
            kids.put(kid("mtext", 5.390625f, 1f, textUnitsSp(text, 700, 10.08f, 0.02f), 10f).put("text", text).put("size", 10.08).put("weight", 700).put("color", "#FFFFFFFF").put("spacing", 0.02));
        } else {
            h = 9f;
            arrowY = "extra".equals(kind) ? -1.125f : -6.9765625f;
            String text = o.optString("text").toUpperCase(java.util.Locale.ROOT);
            float w1 = textUnitsSp(text, 900, 6.75f, 0.2f) + 0.2f * 6.75f; // the web box keeps the last letter's spacing
            kids.put(kid("mtext", 0f, 1f, w1, 7f).put("text", text).put("size", 6.75).put("weight", 900).put("color", "#FFFFFFFF").put("spacing", 0.2));
            float x = w1 + 6.75f;
            String sub = o.optString("sub");
            if (!sub.isEmpty()) {
                float w2 = textUnitsSp(sub, 600, 6.75f, 0f);
                kids.put(kid("mtext", x, 1f, w2, 7f).put("text", sub).put("size", 6.75).put("weight", 600).put("color", "#FFFFFFFF").put("spacing", 0));
                x += w2 + 6.75f;
            }
            kids.put(kid("mrect", x, 4.25f, arrowsX - 3.375f - x, 0.5f).put("fill", "#FF30363D").put("fillEnd", "#0030363D").put("border", 0).put("borderColor", "#FFE5E7EB").put("radius", 0));
        }
        String[] ds = {"m15 18-6-6 6-6", "m9 18 6-6-6-6"};
        for (int i = 0; i < 2; i++) kids.put(kid("mpath", arrowsX + i * arrowGap, arrowY, arrow, arrow).put("color", "#FFFFFFFF").put("ds", new JSONArray().put(ds[i])));
        JSONObject out = new JSONObject().put("type", "mirror").put("h", h).put("w", rowW).put("children", kids);
        if (o.has("top")) out.put("top", o.optDouble("top"));
        return out;
    }

    /** Builds the nodes the container cannot get from a plain spec: the tech row, and a row width of -1 (the width of that child). */
    private JSONObject expand(JSONObject o) {
        if (o == null) return null;
        try {
            if ("mtech".equals(o.optString("type"))) return techRow(o);
            if ("mhead".equals(o.optString("type"))) return headRow(o);
            JSONArray kids = o.optJSONArray("children");
            if (kids != null) for (int i = 0; i < kids.length(); i++) {
                JSONObject c = kids.optJSONObject(i);
                if (c != null) kids.put(i, expand(c));
            }
            JSONArray wd = o.optJSONArray("widths");
            if (wd != null && kids != null) for (int i = 0; i < wd.length(); i++) {
                if (wd.optDouble(i, 0) < 0) {
                    JSONObject c = kids.optJSONObject(i);
                    if (c != null && c.optBoolean("autoW", false)) continue; // a pill sized from its text at layout (pillTextWidth)
                    if (c != null && wd.optDouble(i, 0) == -3) continue; // a tab track sized from its tabs at layout (tabTrackWidth)
                    wd.put(i, c == null ? 0 : c.optDouble("w", 0));
                }
            }
        } catch (org.json.JSONException ignored) {
            SpLog.swallowed(ignored);
        }
        return o;
    }

    // ----- spec -----------------------------------------------------------------------

    private static int color(String s, int fallback) {
        if (s == null || s.isEmpty()) return fallback;
        try {
            return Color.parseColor(s);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static android.graphics.Bitmap decode(String b64) {
        if (b64 == null || b64.isEmpty()) return null;
        try {
            byte[] raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            return android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length);
        } catch (Exception e) {
            return null;
        }
    }

    private static Node parse(JSONObject o) {
        Node n = new Node();
        n.type = o.optString("type");
        n.top = (float) o.optDouble("top", -1);
        n.text = o.optString("text");
        n.size = (float) o.optDouble("size", n.size);
        n.weight = o.optInt("weight", n.weight);
        n.color = color(o.optString("color"), Color.WHITE);
        n.line = (float) o.optDouble("line", 0);
        n.spacing = (float) o.optDouble("spacing", 0);
        n.tnum = o.optBoolean("tnum", false);
        n.maxLines = o.optInt("maxLines", 0);
        n.gap = (float) o.optDouble("gap", -1);
        n.cols = Math.max(1, o.optInt("cols", 1));
        n.pad = (float) o.optDouble("pad", 0);
        n.radius = (float) o.optDouble("radius", 0);
        n.lights = o.optBoolean("lights", false);
        n.fill = color(o.optString("fill"), 0);
        n.border = (float) o.optDouble("border", 0);
        n.borderColor = color(o.optString("borderColor"), 0);
        n.focusFill = color(o.optString("focusFill"), 0);
        n.focusBorder = color(o.optString("focusBorder"), 0);
        n.focusShift = (float) o.optDouble("focusShift", 0);
        n.key = o.optString("key");
        n.notify = o.optBoolean("notify", false);
        n.enter = o.optBoolean("enter", false);
        n.menuEdge = o.optBoolean("menuEdge", false);
        n.homeRadius = o.optBoolean("homeRadius", false);
        n.spoiler = o.optBoolean("spoiler", false);
        n.on = o.optBoolean("on", false);
        n.grad = !o.optString("fillEnd", "").isEmpty();
        n.vert = o.optBoolean("vert", false);
        n.fill2 = n.grad ? color(o.optString("fillEnd"), 0) : 0;
        if (n.type.startsWith("m")) { // a mirrored web row: boxes, text and icons at the web's own measured places
            n.ix = (float) o.optDouble("ix", 0);
            n.iy = (float) o.optDouble("iy", 0);
            n.iw2 = (float) o.optDouble("icw", 0);
            n.ih2 = (float) o.optDouble("ich", 0);
            n.ico = decode(o.optString("ico"));
            JSONArray ds = o.optJSONArray("ds");
            if (ds != null) {
                n.paths = new String[ds.length()];
                for (int i = 0; i < ds.length(); i++) n.paths[i] = ds.optString(i);
            }
        }
        n.italic = o.optBoolean("italic", false);
        n.shadow = o.optBoolean("shadow", false);
        n.tint = o.optBoolean("tint", false);
        n.minLines = (float) o.optDouble("minLines", 0);
        if (o.has("data")) n.dataBmp = decode(o.optString("data"));
        n.btn = o.optBoolean("btn", false);
        if (n.btn) {
            n.primary = o.optBoolean("primary", false);
            n.ico = decode(o.optString("ico"));
            n.icoF = decode(o.optString("icoF"));
            n.vec = o.optString("vec", "");
            n.vfrac = (float) o.optDouble("vfrac", 0);
            n.ix = (float) o.optDouble("ix", 0);
            n.iy = (float) o.optDouble("iy", 0);
            n.iw2 = (float) o.optDouble("icw", 0);
            n.ih2 = (float) o.optDouble("ich", 0);
            n.lbl = o.optString("lbl");
            n.lx = (float) o.optDouble("lx", 0);
            n.lsize = (float) o.optDouble("lsize", 8);
            n.lweight = o.optInt("lweight", 500);
            n.bw = (float) o.optDouble("bw", 0.5);
            n.autoW = o.optBoolean("autoW", false);
            n.tabPill = o.optBoolean("tabPill", false);
            n.tabOn = o.optBoolean("tabOn", false);
            n.revealFocus = o.optBoolean("revealFocus", false);
            n.rpad = (float) o.optDouble("rpad", 0);
            n.minPillW = (float) o.optDouble("minW", 0);
            n.strong = o.optBoolean("strong", false);
            n.toneInk = color(o.optString("toneInk"), 0);
            n.toneFill = color(o.optString("toneFill"), 0);
            n.toneEdge = color(o.optString("toneEdge"), 0);
        }
        n.tag = o.optString("tag");
        n.chips = o.optString("chips");
        n.progress = (float) o.optDouble("progress", 0);
        n.url = o.optString("url");
        n.stacked = o.optBoolean("stacked", false);
        n.barH = (float) o.optDouble("barH", 4.5);
        n.badge = o.optString("badge");
        n.iw = (float) o.optDouble("iw", 0);
        n.ih = (float) o.optDouble("ih", 0);
        n.circle = o.optBoolean("circle", false);
        n.contain = "contain".equals(o.optString("fit"));
        n.hero = o.optBoolean("hero", false);
        n.fitLines = o.optInt("fitLines", 0);
        n.adj = o.optBoolean("adj", false);
        n.webLines = o.optBoolean("webLines", false);
        n.heroH = (float) o.optDouble("heroH", 47.5);
        n.heroW = (float) o.optDouble("heroW", 200);
        n.hug = o.optBoolean("hug", false);
        n.clip = o.optBoolean("clip", false);
        n.fixed = o.optBoolean("fixed", false);
        n.vcenter = o.optBoolean("vcenter", false);
        n.colW = (float) o.optDouble("colW", 0);
        n.endPad = (float) o.optDouble("endPad", 0);
        n.hpad = (float) o.optDouble("hpad", 0);
        n.anchorTo = (float) o.optDouble("anchorTo", 0);
        n.absY = (float) o.optDouble("absY", 0);
        n.dx = (float) o.optDouble("dx", 0);
        n.anchorEnd = o.optBoolean("anchorEnd", false);
        n.minH = (float) o.optDouble("minH", 0);
        n.maxW = (float) o.optDouble("maxW", 0);
        n.ring = (float) o.optDouble("ring", 0);
        n.up = (float) o.optDouble("up", 0);
        String al = o.optString("align");
        n.align = "center".equals(al) ? 1 : "end".equals(al) ? 2 : 0;
        JSONArray wd = o.optJSONArray("widths");
        if (wd != null) {
            n.widths = new float[wd.length()];
            for (int i = 0; i < wd.length(); i++) n.widths[i] = (float) wd.optDouble(i, 0);
        }
        n.h = (float) o.optDouble("h", 0);
        n.anchorBase = n.h;
        n.rowH = (float) o.optDouble("rowH", n.rowH);
        JSONArray rows = o.optJSONArray("rows");
        if (rows != null) {
            n.labels = new String[rows.length()];
            n.displays = new String[rows.length()];
            n.values = new float[rows.length()];
            n.hots = new boolean[rows.length()];
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.optJSONObject(i);
                n.labels[i] = r == null ? "" : r.optString("label");
                n.displays[i] = r == null ? "" : r.optString("display");
                n.values[i] = r == null ? 0f : (float) r.optDouble("value", 0);
                n.hots[i] = r != null && r.optBoolean("hot", false);
            }
        }
        JSONArray kids = o.optJSONArray("children");
        if (kids != null) for (int i = 0; i < kids.length(); i++) {
            JSONObject c = kids.optJSONObject(i);
            if (c != null) n.kids.add(parse(c));
        }
        return n;
    }

    void setData(JSONObject root) {
        String next = root.toString();
        if (next.equals(sig)) return;
        sig = next;
        vw = (float) root.optDouble("vw", 960);
        padL = (float) root.optDouble("padL", 60);
        padT = (float) root.optDouble("padT", 12);
        padR = (float) root.optDouble("padR", 40);
        bottomPad = (float) root.optDouble("bottomPad", 80);
        gap = (float) root.optDouble("gap", 12);
        String rgb = root.optString("accent", "");
        if (!rgb.isEmpty()) accent = color(rgb, accent);
        String want = root.optString("focus", "");
        boolean reset = root.optBoolean("reset", false) || !want.isEmpty();
        if (reset) moved = false;
        String keep = !want.isEmpty() ? want : focused == null ? memoKey : focused.key;
        float slideFrom = railAnim != null && railAnim.isRunning() && focused != null && focused.owner != null && focused.notify ? focused.owner.scrollX : -1f;
        if (railAnim != null) railAnim.cancel();
        roots.clear();
        JSONArray arr = root.optJSONArray("blocks");
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
            JSONObject c = expand(arr.optJSONObject(i));
            if (c != null) roots.add(parse(c));
        }
        JSONObject bd = root.optJSONObject("backdrop");
        backdropUrl = bd == null ? "" : bd.optString("url");
        backdropH = bd == null ? 0f : (float) bd.optDouble("h", 200);
        if (!backdropUrl.isEmpty()) want(backdropUrl, Math.round(vw), Math.round(backdropH));
        for (Node r : roots) wantImages(r);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        setVisibility(suppressed ? INVISIBLE : VISIBLE);
        laidOutW = -1;
        relayout();
        focused = null;
        if (!keep.isEmpty()) for (Node f : focusables) if (f.key.equals(keep)) focused = f;
        pendingFocus = focused == null && focusables.isEmpty() ? keep : "";
        if (focused == null && !focusables.isEmpty()) focused = focusables.get(0);
        if (!reset && focused != null && focused.key.equals(keep)) reveal(focused, true, false); // a refreshed page keeps the card you are on in view, and where it was scrolled to
        if (reset) {
            scrollY = 0f;
            if (focused != null && !want.isEmpty()) reveal(focused, true);
        }
        if (!reset && slideFrom >= 0f && focused != null && focused.owner != null && focused.notify) {
            float to = focused.owner.scrollX;
            focused.owner.scrollX = slideFrom;
            scrollRail(focused.owner, to, true);
        }
        body.invalidate();
    }

    private boolean usesHero(String url) {
        for (Node r : roots) if (heroNode(r, url)) return true;
        return false;
    }

    private boolean heroNode(Node n, String url) {
        if (n.hero && url.equals(n.url)) return true;
        for (Node c : n.kids) if (heroNode(c, url)) return true;
        return false;
    }

    private void wantImages(Node n) {
        if ("image".equals(n.type) && !n.url.isEmpty()) {
            if (n.hero) want(n.url, 800, 248); // as NativeDetailsText asks
            else want(n.url, Math.round(Math.max(n.iw, 40f) * 2), Math.round(Math.max(n.ih, 40f) * 2));
        }
        for (Node c : n.kids) wantImages(c);
    }

    private boolean moved; // the user has pressed a key on this page since it opened
    private final java.util.HashMap<String, Integer> imageTries = new java.util.HashMap<>();
    private final java.util.HashSet<String> failedUrls = new java.util.HashSet<>(); // pictures that did not load (a cast member whose photo is missing shows the people icon, as with no URL)

    private void want(String url, int w, int h) {
        if (images == null || bitmaps.containsKey(url)) return;
        bitmaps.put(url, null);
        images.get(url, w, h, bmp -> {
            if (bmp != null) { bitmaps.put(url, bmp); failedUrls.remove(url); }
            else {
                if (failedUrls.add(url)) body.invalidate();
                // a picture that failed once (a slow mark, a dropped connection) is asked for again, not given up for the session
                bitmaps.remove(url);
                int tries = imageTries.containsKey(url) ? imageTries.get(url) : 0;
                if (tries < 3) {
                    imageTries.put(url, tries + 1);
                    postDelayed(() -> { for (Node r : roots) wantImages(r); }, 2500L * (tries + 1));
                }
            }
            if (bmp != null && usesHero(url)) {
                relayout(); // a clear logo sizes itself from the picture
                if (!moved) { // the page is still as it opened: the layout under it just changed, so settle again on the first card
                    if (scrollAnim != null) scrollAnim.cancel();
                    scrollY = 0f;
                    if (focused != null) reveal(focused, true);
                }
            }
            body.invalidate();
        });
    }

    void setSuppressed(boolean on) {
        suppressed = on;
        setAlpha(on ? 0f : 1f);
    }

    /** A page that opens over Home: a short fade and rise, so it does not snap in. Drawn once on the compositor (a layer), no per-frame work in the page. */
    void enter() {
        if (suppressed) return;
        animate().cancel();
        setAlpha(0f);
        setTranslationY(getResources().getDisplayMetrics().density * 18f);
        animate().alpha(1f).translationY(0f).setDuration(NativeMotion.dur(220)).setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).withLayer().start();
    }

    void clear() {
        animate().cancel();
        setTranslationY(0f);
        setAlpha(suppressed ? 0f : 1f);
        if (focused != null) memoKey = focused.key;
        roots.clear();
        focusables.clear();
        focused = null;
        sig = "";
        scrollY = 0;
        laidOutW = -1;
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        setVisibility(GONE);
    }

    /** True when a focusable block with this key prefix is on the page. */
    /** Scrolled down from the page's top: Up from its first row scrolls back there before anything else (the trailer on Up). */
    boolean scrolledDown() {
        return scrollY > 0.5f;
    }

    @Override
    public boolean canScrollVertically(int direction) {
        return direction < 0 ? scrollY > 0.5f : scrollY < maxScroll() - 0.5f;
    }

    void scrollToTop() {
        scrollTo(0f, true);
    }

    boolean hasKeyPrefix(String prefix) {
        for (Node c : focusables) if (c.key.startsWith(prefix)) return true;
        return false;
    }

    String focusedKeyOrEmpty() {
        return focused == null || focused.key == null ? "" : focused.key;
    }

    boolean hasFocusInside() {
        return getVisibility() == VISIBLE && body.isFocused();
    }

    void requestFocusInside() {
        if (!body.requestFocus()) {
            android.util.Log.w("SPPage", "focus refused, retrying after layout");
            body.post(() -> { if (!body.requestFocus()) android.util.Log.w("SPPage", "focus refused twice"); });
        }
    }

    // ----- layout ---------------------------------------------------------------------

    private TextPaint paint(Node n) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(NativeHomeView.font(getContext(), n.weight));
        if (n.italic) p.setTypeface(android.graphics.Typeface.create(NativeFonts.face(getContext(), n.weight), android.graphics.Typeface.ITALIC));
        if (n.shadow) p.setShadowLayer(3.5f * k, 0f, 0.5f * k, PageShade.shadowColor());
        p.setTextSize(n.size * k);
        p.setColor(n.color);
        if (n.spacing != 0f) p.setLetterSpacing(n.spacing);
        if (n.tnum) p.setFontFeatureSettings("tnum");
        return p;
    }

    /** Height of a node laid out at width {@code w} (page units); also fixes the children's places. */
    /** The flag-off title page's clear-logo sizing (NativeDetailsText.applyLogo in container units): crop the transparent border, full slot height, shrink wide marks, cap the width. {width, height, contentW, contentH, cropped bitmap}. */
    private final java.util.HashMap<String, Object[]> heroCache = new java.util.HashMap<>();

    private Object[] heroInfo(Node n) {
        android.graphics.Bitmap src = bitmaps.get(n.url);
        if (src == null) return null;
        String ck = n.url + "|" + n.heroH + "|" + n.heroW;
        Object[] c = heroCache.get(ck);
        if (c != null && c[4] == src) return c;
        final float LOGO_H = n.heroH, LOGO_MAX_W = n.heroW; // NativeDetailsText: 95 x 400 px of the 1920-wide page
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        int l = w, t = h, r = -1, b = -1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                if ((px[row + x] >>> 24) > 12) {
                    if (x < l) l = x;
                    if (x > r) r = x;
                    if (y < t) t = y;
                    if (y > b) b = y;
                }
            }
        }
        android.graphics.Bitmap shown = src;
        float contentW = 1f, contentH = 1f;
        if (r >= l && b >= t && (r - l + 1 < w || b - t + 1 < h)) {
            int cw = r - l + 1, ch = b - t + 1;
            shown = android.graphics.Bitmap.createBitmap(src, l, t, cw, ch);
            contentW = cw / (float) w;
            contentH = ch / (float) h;
        }
        float ratio = shown.getWidth() / (float) Math.max(1, shown.getHeight());
        float hh = ratio > 3f ? LOGO_H * (float) Math.sqrt(3f / ratio) : LOGO_H;
        float ww = hh * ratio;
        if (ww > LOGO_MAX_W) {
            ww = LOGO_MAX_W;
            hh = ww / ratio;
        }
        Object[] e = new Object[] { shown, ww, hh, 0f, src };
        heroCache.put(ck, e);
        return e;
    }

    private float[] heroSize(Node n) {
        Object[] e = heroInfo(n);
        return e == null ? new float[] { n.heroW, n.heroH } : new float[] { (Float) e[1], (Float) e[2] };
    }

    /** {bitmap scaled to the on-screen size} or null while the picture loads. */
    private Object[] heroLogo(Node n) {
        Object[] e = heroInfo(n);
        if (e == null) return null;
        int pw = Math.max(1, Math.round((Float) e[1] * k)), ph = Math.max(1, Math.round((Float) e[2] * k));
        if ((Float) e[3] != k) {
            e[0] = NativeHomeImages.scaledExactly((android.graphics.Bitmap) e[0], pw, ph);
            e[3] = k;
        }
        return e;
    }

    /** The rating in its outline and the outlined "rating • resolution" chip: text on a box, no glyph. */
    private static boolean boxKind(String kind) {
        return "box".equals(kind) || "chip".equals(kind);
    }

    /** Units between two items of a meta chips row; a dot sits in the middle. */
    private static final float CHIP_GAP = 9f;

    /** Width in units of a meta chips row as drawChips lays it out, without the trailing gap. */
    private float chipsWidth(Node n) {
        float x = 0f;
        for (Node c : n.kids) {
            if (boxKind(c.url)) x += 10f;
            else if (!c.url.isEmpty()) x += ("csm".equals(c.url) ? 12f : 9f) + 3f;
            TextPaint tp = new TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            tp.setTypeface(NativeFonts.face(getContext(), 500));
            tp.setTextSize(9f * k);
            x += tp.measureText(c.text) / k + CHIP_GAP;
        }
        return Math.max(0f, x - CHIP_GAP);
    }

    /** An action pill's width in units: label x + the label's text width + the right padding. */
    private float pillTextWidth(Node n) {
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(NativeFonts.face(getContext(), n.lweight));
        tp.setTextSize(n.lsize * 100f);
        n.pillContent = n.lx + tp.measureText(n.lbl) / 100f + n.rpad;
        return Math.max(n.minPillW, n.pillContent);
    }

    private float measure(Node n, float x, float y, float w) {
        n.x = x;
        n.y = y;
        n.w = w;
        switch (n.type) {
            case "text": {
                if (n.fitLines > 0) {
                    // As the flag-off page: the overview starts as wide as the meta row and grows 6% at a time until it fits its lines.
                    TextPaint fp = paint(n);
                    float metaW = 0f;
                    for (Node r : roots) if ("dchips".equals(r.type)) metaW = chipsWidth(r);
                    float cap = vw * 0.52f;
                    float fw = metaW > 0f ? metaW : n.maxW > 0f ? n.maxW : w;
                    while (fw < cap) {
                        int pxw = Math.max(1, Math.round(fw * k));
                        if (StaticLayout.Builder.obtain(n.text, 0, n.text.length(), fp, pxw).build().getLineCount() <= n.fitLines) break;
                        fw = Math.min(cap, fw * 1.06f);
                    }
                    n.maxW = Math.min(fw, w);
                }
                if (n.maxW > 0f && w > n.maxW) {
                    n.x = x + (n.align == 1 ? (w - n.maxW) / 2f : 0f);
                    w = n.maxW;
                    n.w = w;
                }
                TextPaint p = paint(n);
                int px = Math.max(1, Math.round(w * k));
                StaticLayout.Builder b = StaticLayout.Builder.obtain(n.text, 0, n.text.length(), p, px)
                    .setAlignment(n.align == 1 ? Layout.Alignment.ALIGN_CENTER : n.align == 2 ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL).setIncludePad(false)
                    .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
                if (n.line > 0f) {
                    android.graphics.Paint.FontMetrics fm = p.getFontMetrics();
                    b.setLineSpacing(n.line * k - (fm.descent - fm.ascent), 1f);
                }
                if (n.maxLines > 0) b.setMaxLines(n.maxLines).setEllipsize(TextUtils.TruncateAt.END);
                n.layout = b.build();
                float natural = n.layout.getHeight() / k;
                float lines = n.layout.getLineCount();
                n.height = n.line > 0f ? Math.max(lines, n.minLines) * n.line : natural;
                if (n.minH > 0f) n.height = Math.max(n.height, n.minH); // the web box it stands in
                break;
            }
            case "dchips":
                n.height = 14f;
                break;
            case "arrows":
                n.height = n.h > 0f ? n.h : 10f;
                break;
            case "dpills":
                n.height = 12.5f;
                break;
            case "spacer":
            case "mirror":
                n.height = n.h;
                // a mirror asked to sit at the right edge (the episode page's technical pills, as on Plex) ends where the card row ends
                if ("mirror".equals(n.type) && n.align == 2 && n.maxW > 0f) n.x = x + w - n.maxW;
                break;
            case "image":
            case "icon": {
                if (n.hero) {
                    float[] hs = heroSize(n);
                    n.iw = hs[0];
                    n.ih = hs[1];
                }
                float iw = n.iw > 0f ? Math.min(n.iw, w) : w;
                n.x = x + (n.align == 1 ? (w - iw) / 2f : n.align == 2 ? w - iw : 0f);
                n.w = iw;
                n.height = n.ih > 0f ? n.ih : iw;
                break;
            }
            case "hscroll": {
                float g = n.gap >= 0f ? n.gap : gap;
                float cx = 0f, mh = 0f;
                for (Node c : n.kids) {
                    c.owner = n;
                    markOwner(c, n);
                    float cw = n.colW > 0f ? n.colW : autoWidth(c);
                    mh = Math.max(mh, measure(c, x + n.dx + cx, y, cw));
                    cx += cw + g;
                }
                n.height = Math.max(mh, n.minH);
                n.h = Math.max(0f, cx - g) + n.endPad; // content width
                break;
            }
            case "bars":
                n.height = n.labels.length * n.rowH - (n.stacked ? 6.75f : 0f);
                break;
            case "columns":
                n.height = n.h + 14f;
                break;
            case "row": {
                float g = n.gap >= 0f ? n.gap : gap;
                int cols = n.widths.length > 0 ? n.widths.length : n.fixed ? n.cols : Math.max(1, Math.min(n.cols, Math.max(1, n.kids.size())));
                float cw = (w - (cols - 1) * g) / cols;
                float[] cwA = new float[cols], cxA = new float[cols];
                float fixedSum = 0f;
                int flex = 0;
                for (int c = 0; c < n.widths.length && c < n.kids.size(); c++) {
                    Node kid = n.kids.get(c);
                    if (n.widths[c] == -2f && kid.btn && kid.autoW) n.widths[c] = pillTextWidth(kid);
                    if (n.widths[c] == -3f) n.widths[c] = tabTrackWidth(kid); // a tab track: its tabs' width, at most the box's maxW
                }
                for (int c = 0; c < cols; c++) {
                    if (n.widths.length > 0 && n.widths[c] > 0f) fixedSum += n.widths[c];
                    else if (n.widths.length > 0) flex++;
                }
                float flexW = flex > 0 ? Math.max(0f, (w - (cols - 1) * g - fixedSum) / flex) : 0f;
                float acc = 0f;
                for (int c = 0; c < cols; c++) {
                    cwA[c] = n.widths.length > 0 ? (n.widths[c] > 0f ? n.widths[c] : flexW) : cw;
                    cxA[c] = acc;
                    acc += cwA[c] + g;
                }
                float cy = 0f;
                for (int i = 0; i < n.kids.size(); i += cols) {
                    float rowH = 0f;
                    for (int c = 0; c < cols && i + c < n.kids.size(); c++) {
                        rowH = Math.max(rowH, measure(n.kids.get(i + c), x + cxA[c], y + cy, cwA[c]));
                    }
                    if (n.vcenter) {
                        for (int c = 0; c < cols && i + c < n.kids.size(); c++) {
                            Node kid = n.kids.get(i + c);
                            shiftY(kid, (rowH - kid.height) / 2f);
                        }
                    } else {
                        // equal-height cards in a row
                        for (int c = 0; c < cols && i + c < n.kids.size(); c++) n.kids.get(i + c).height = rowH;
                    }
                    cy += rowH + (i + cols < n.kids.size() ? g : 0f);
                }
                n.height = cy;
                break;
            }
            default: { // stack, box
                boolean box = "box".equals(n.type);
                float pad = box ? n.pad : 0f;
                if (box && n.maxW > 0f && w > n.maxW) n.w = w = n.maxW; // a column cap (the Watch Together lobby's join form and cards on TV)
                if (box && n.hug && !n.kids.isEmpty() && "text".equals(n.kids.get(0).type)) {
                    Node t = n.kids.get(0);
                    float tw = android.text.Layout.getDesiredWidth(t.text, paint(t)) / k;
                    float full = w;
                    n.w = w = Math.min(w, tw + 2 * pad + 1f);
                    if (n.align == 1) x = n.x = x + (full - w) / 2f;
                }
                float g = n.gap >= 0f ? n.gap : gap;
                float cy = pad;
                for (int i = 0; i < n.kids.size(); i++) {
                    Node c = n.kids.get(i);
                    if (i > 0) cy += (c.top >= 0f ? c.top : g) - c.up;
                    cy += measure(c, x + pad, y + cy, w - 2 * pad);
                }
                n.height = Math.max(cy + pad, n.minH);
                break;
            }
        }
        return n.height;
    }

    private static void shiftY(Node n, float dy) {
        n.y += dy;
        for (Node c : n.kids) shiftY(c, dy);
    }

    private static void markOwner(Node n, Node owner) {
        n.owner = owner;
        for (Node c : n.kids) markOwner(c, owner);
    }

    private void collect(Node n) {
        if (!n.key.isEmpty() && ("box".equals(n.type) || ("text".equals(n.type) && n.key.startsWith("syn~")))) focusables.add(n);
        for (Node c : n.kids) collect(c);
    }

    private void relayout() {
        int w = getWidth();
        if (w <= 0) return;
        k = w / vw;
        float cy = padT;
        // the web page's button row moves 1.41 units per synopsis line past three (its box is 342 wide, at most five lines)
        float synShift = 0f;
        for (Node r : roots) if (r.webLines) {
            TextPaint wp = paint(r);
            StaticLayout.Builder wb = StaticLayout.Builder.obtain(r.text, 0, r.text.length(), wp, Math.max(1, Math.round(342f * k)))
                .setIncludePad(false).setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
            int lines = Math.min(8, Math.max(1, wb.build().getLineCount()));
            synShift = 1.41f * (lines - 3);
            r.minH = lines > 3 && r.maxLines <= 3 ? 37.5f + 14.79f * (lines - 3) : 0f;
        }
        for (int i = 0; i < roots.size(); i++) {
            Node n = roots.get(i);
            if (i > 0) cy += (n.top >= 0f ? n.top : gap) - n.up;
            if (n.absY > 0f) n.h = Math.max(0f, n.absY - (n.adj ? synShift : 0f) - cy);
            if (n.anchorTo > 0f) {
                float acc = 0f;
                for (int j = i + 1; j < roots.size(); j++) {
                    Node m = roots.get(j);
                    acc += (m.top >= 0f ? m.top : gap) - m.up;
                    if (m.anchorEnd) break;
                    acc += measure(m, padL, 0f, vw - padL - padR);
                }
                n.h = Math.max(n.anchorBase, n.anchorTo - (n.adj ? synShift : 0f) - cy - acc);
            }
            cy += measure(n, padL, cy, vw - padL - padR);
        }
        contentH = cy + bottomPad;
        focusables.clear();
        for (Node n : roots) collect(n);
        laidOutW = w;
        scrollY = Math.min(scrollY, maxScroll());
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (getWidth() > 0 && getWidth() != laidOutW && !roots.isEmpty()) {
            Node keep = focused;
            String key = keep == null ? pendingFocus : keep.key;
            pendingFocus = "";
            relayout();
            focused = null;
            for (Node f : focusables) if (f.key.equals(key)) focused = f;
            if (focused == null && !focusables.isEmpty()) focused = focusables.get(0);
            body.invalidate();
        }
    }

    // ----- touch (phone): drag to scroll, fling, drag a rail sideways, tap a card -------------------------------

    private boolean touch;
    private VelocityTracker velocity;
    private final OverScroller fling = new OverScroller(getContext());
    private float downX, downY, lastX, lastY;
    private int touchMode; // 0 undecided, 1 vertical page scroll, 2 a rail sideways
    private Node touchRail;

    /** Phone: the page answers fingers (no D-pad focus ring is drawn because the body never takes focus). */
    void setTouch(boolean on) {
        touch = on;
        body.setFocusable(!on);
        setBackgroundColor(on ? NativeTheme.page : Color.TRANSPARENT); // the phone page covers the web page below its header
    }

    private Node railAt(Node n, float px, float py) {
        if (n.type.equals("hscroll") && px >= n.x && px <= n.x + n.w && py >= n.y && py <= n.y + n.height) return n;
        for (Node c : n.kids) {
            Node hit = railAt(c, px, py);
            if (hit != null) return hit;
        }
        return null;
    }

    private Node cardAt(float px, float py) {
        for (Node c : focusables) {
            float x = c.x - sx(c);
            if (px >= x && px <= x + c.w && py >= c.y && py <= c.y + c.height) return c;
        }
        return null;
    }

    private void flingStep() {
        if (!fling.computeScrollOffset()) return;
        scrollY = Math.max(0f, Math.min(maxScroll(), fling.getCurrY()));
        body.invalidate();
        body.postOnAnimation(this::flingStep);
    }

    private boolean onTouch(MotionEvent e) {
        float slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                fling.forceFinished(true);
                if (scrollAnim != null) scrollAnim.cancel();
                if (velocity != null) velocity.recycle();
                velocity = VelocityTracker.obtain();
                velocity.addMovement(e);
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                touchMode = 0;
                touchRail = null;
                float px = downX / k, py = (downY + scrollY) / k;
                for (Node n : roots) {
                    touchRail = railAt(n, px, py);
                    if (touchRail != null) break;
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (velocity != null) velocity.addMovement(e);
                float dx = e.getX() - lastX, dy = e.getY() - lastY;
                if (touchMode == 0) {
                    float ax = Math.abs(e.getX() - downX), ay = Math.abs(e.getY() - downY);
                    if (ax > slop && ax > ay && touchRail != null) touchMode = 2;
                    else if (ay > slop || (ax > slop && touchRail == null)) touchMode = 1;
                    if (touchMode != 0 && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    if (touchMode != 0) listener.onActivity();
                    return true;
                }
                lastX = e.getX();
                lastY = e.getY();
                if (touchMode == 1) {
                    scrollY = Math.max(0f, Math.min(maxScroll(), scrollY - dy));
                } else if (touchRail != null) {
                    touchRail.scrollX = Math.max(0f, Math.min(Math.max(0f, touchRail.h - touchRail.w), touchRail.scrollX - dx / k));
                }
                body.invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (touchMode == 0) {
                    Node hit = cardAt(downX / k, (downY + scrollY) / k);
                    if (hit != null) {
                        body.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                        listener.onActivity();
                        listener.onOpen(PREFIX + hit.key);
                    }
                } else if (touchMode == 1 && velocity != null) {
                    velocity.addMovement(e);
                    velocity.computeCurrentVelocity(1000, ViewConfiguration.get(getContext()).getScaledMaximumFlingVelocity());
                    float vy = velocity.getYVelocity();
                    if (Math.abs(vy) > ViewConfiguration.get(getContext()).getScaledMinimumFlingVelocity()) {
                        fling.fling(0, Math.round(scrollY), 0, Math.round(-vy), 0, 0, 0, Math.round(maxScroll()));
                        body.postOnAnimation(this::flingStep);
                    }
                }
                if (velocity != null) { velocity.recycle(); velocity = null; }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                if (velocity != null) { velocity.recycle(); velocity = null; }
                return true;
            default:
                return true;
        }
    }

    // ----- keys and scrolling ---------------------------------------------------------

    private float maxScroll() {
        return Math.max(0f, contentH * k - getHeight());
    }

    private void scrollTo(float target, boolean animate) {
        target = Math.max(0f, Math.min(maxScroll(), target));
        if (scrollAnim != null) scrollAnim.cancel();
        if (!animate) {
            scrollY = target;
            body.invalidate();
            return;
        }
        scrollAnim = ValueAnimator.ofFloat(scrollY, target);
        scrollAnim.setDuration(NativeMotion.dur(180));
        scrollAnim.setInterpolator(new DecelerateInterpolator());
        scrollAnim.addUpdateListener(a -> {
            scrollY = (float) a.getAnimatedValue();
            body.invalidate();
        });
        scrollAnim.start();
    }

    private static float sx(Node n) {
        return n.owner == null ? 0f : n.owner.scrollX;
    }

    private void reveal(Node n) {
        reveal(n, false);
    }

    /** first: the page just opened on this card, so an episode card starts the rail (as NativeEpisodeRail opens scrolled to it), clamped to the rail end. */
    private void reveal(Node n, boolean first) {
        reveal(n, first, true);
    }

    /** {@code toTop}: a page that has just opened goes to its top when the card fits there; a refresh (moving between episodes rebuilds the page) keeps its scroll. */
    private void reveal(Node n, boolean first, boolean toTop) {
        if (n.owner != null) {
            Node o = n.owner;
            float left = n.x - (o.x), right = left + n.w, view = o.w;
            boolean off = first || left - o.scrollX < 0f || right - o.scrollX > view;
            if (n.notify) {
                float target = Math.min(Math.max(0f, o.h + 7f - view), Math.max(0f, left)); // held at the start until the row runs out of cards
                if (!touch) scrollRail(o, target, !first);
                else if (off) o.scrollX = target; // a phone's row is dragged by the finger: only bring the card on screen
            }
            else if (left - o.scrollX < 0f) o.scrollX = Math.max(0f, left - 8f);
            else if (right - o.scrollX > view) o.scrollX = Math.min(Math.max(0f, o.h - view), right - view + 8f);
        }
        // a cast / extra / related card's name and subtitle hang under the picture and are not part of the focus box: keep them on screen too
        float caption = n.key.startsWith("cast~") ? 34f : n.key.startsWith("ext~") ? 28f : n.key.startsWith("rel~") ? 24f : 0f;
        float top = n.y * k, bottom = (n.y + n.height + caption) * k, margin = 24f * k;
        if (getHeight() <= 0) return; // not laid out yet: a zero height would read every card as below the screen and scroll to the end
        if (toTop && first && bottom + margin <= getHeight()) scrollTo(0f, false); // the page opens at its top when the first card already fits there (a layout that settled later must not leave it scrolled)
        else if (top - margin < scrollY) scrollTo(top - margin - padT * k, true);
        else if (bottom + margin > scrollY + getHeight()) scrollTo(bottom + margin - getHeight(), true);
    }

    /** Slides an episode row to {@code target}: eased over a quarter second for a press, quick and even while the key is held. */
    private void scrollRail(Node rail, float target, boolean animate) {
        if (railAnim != null) railAnim.cancel();
        if (!animate || Math.abs(target - rail.scrollX) < 0.5f) {
            rail.scrollX = target;
            body.invalidate();
            return;
        }
        railAnim = ValueAnimator.ofFloat(rail.scrollX, target);
        railAnim.setDuration(NativeMotion.dur(railHeld ? RAIL_HOLD_MS : RAIL_STEP_MS));
        railAnim.setInterpolator(railHeld ? new android.view.animation.LinearInterpolator() : new android.view.animation.AccelerateDecelerateInterpolator());
        railAnim.addUpdateListener(a -> {
            rail.scrollX = (float) a.getAnimatedValue();
            body.invalidate();
        });
        railAnim.start();
    }

    /** The episode a row shows as its own when the remote is elsewhere: the one last on, else where Down would land. */
    private boolean isRailCurrent(Node card) {
        if (lastEpisodeKey != null && hasKeyIn(card.owner, lastEpisodeKey)) return lastEpisodeKey.equals(card.key);
        return card.enter;
    }

    /** The nearest focusable card in a direction (a card whose centre lies on that side, ranked by distance with a penalty off-axis). */
    private Node neighbour(Node from, int dx, int dy) {
        float fx = from.x - sx(from) + from.w / 2f, fy = from.y + from.height / 2f;
        Node best = null;
        float bestScore = Float.MAX_VALUE;
        for (Node c : focusables) {
            if (c == from) continue;
            float cx = c.x - sx(c) + c.w / 2f, cy = c.y + c.height / 2f;
            float along = dx != 0 ? (cx - fx) * dx : (cy - fy) * dy;
            float across = dx != 0 ? Math.abs(cy - fy) : Math.abs(cx - fx);
            if (along <= 1f) continue;
            // a card that overlaps the source's span on the other axis is a straight neighbour
            boolean overlap = dx != 0 ? (c.y < from.y + from.height && c.y + c.height > from.y) : (c.x - sx(c) < from.x - sx(from) + from.w && c.x - sx(c) + c.w > from.x - sx(from));
            if (dx != 0 && !overlap) continue; // Left / Right stay on their own row (a rail ends at its last card; the first button no longer slides down to the first cast card, so Left off it can open the menu)
            float score = along + across * (overlap ? 0.5f : 3f);
            if (score < bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best;
    }

    private String lastEpisodeKey;
    private boolean holdFired;
    private boolean enterDown;

    private boolean hasKeyIn(Node owner, String key) {
        for (Node c : focusables) if (c.owner == owner && key.equals(c.key)) return true;
        return false;
    }

    private boolean onKey(int code, KeyEvent event) {
        boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT, right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean up = code == KeyEvent.KEYCODE_DPAD_UP, down = code == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean enter = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (!(left || right || up || down || enter)) return false;
        listener.onActivity();
        moved = true;
        if (enter) {
            // press and hold on an episode or a season / related poster: its context menu, not the title
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) { holdFired = false; enterDown = true; }
                else if (event.getRepeatCount() == 1 && !holdFired && focused != null && (focused.key.startsWith("ep~") || focused.key.startsWith("rel~"))) {
                    holdFired = true;
                    listener.onOpen(PREFIX + "hold~" + focused.key);
                }
            }
            if (event.getAction() == KeyEvent.ACTION_UP) {
                // the release of a Select that a menu or dialog took (it picked on the press) must not open what is behind it
                boolean pressedHere = enterDown;
                enterDown = false;
                if (holdFired) holdFired = false;
                else if (pressedHere && focused != null) listener.onOpen(PREFIX + focused.key);
            }
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        railHeld = event.getRepeatCount() > 0;
        if (railHeld && (left || right) && focused != null && focused.notify) {
            // a held key repeats faster than a card can slide: take the steps at the pace the row can show
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastRailStep < RAIL_REPEAT_GAP_MS) return true;
            lastRailStep = now;
        }
        if (focused == null) {
            // The page has no focus (it was rebuilt under the remote): any arrow lands on the first thing that can take it, never a dead page
            Node first = null;
            for (Node c : focusables) if (first == null || c.y < first.y || (c.y == first.y && c.x < first.x)) first = c;
            if (first != null) {
                focused = first;
                reveal(first);
                body.invalidate();
                if (first.notify || first.revealFocus) listener.onFocus(PREFIX + first.key);
            } else if (up || down) scrollTo(scrollY + (down ? 1 : -1) * getHeight() * 0.6f, true);
            return true;
        }
        Node to = neighbour(focused, left ? -1 : right ? 1 : 0, up ? -1 : down ? 1 : 0);
        // the top of the page with music playing behind it: Up goes to the now-playing widget
        if (to == null && up && !railHeld && !scrolledDown() && NativeChrome.INSTANCE.focusWidget()) return true;
        if (to != null && (up || down)) {
            // as the WebView: Up / Down into the episode rail lands on the episode last focused; Down out of it lands on the row's first button
            if (to.owner != null && to.notify && lastEpisodeKey != null && focused.owner != to.owner) {
                for (Node c : focusables) if (lastEpisodeKey.equals(c.key) && c.owner == to.owner) to = c;
            }
            if (to.owner != null && to.notify && focused.owner != to.owner && (lastEpisodeKey == null || !hasKeyIn(to.owner, lastEpisodeKey))) {
                for (Node c : focusables) if (c.enter && c.owner == to.owner) to = c; // nothing remembered for this rail: the first unwatched episode
            }
            else if (up && to.owner != null && to.owner.clip && focused.owner != to.owner) {
                for (Node c : focusables) if (c.owner == to.owner && c.key.startsWith("tab~") && Color.alpha(c.fill) > 0) to = c; // the open season's tab
            } else if (to.owner == null && focused.owner != null && focused.notify && down) {
                Node first = to;
                for (Node c : focusables) if (c.owner == null && c.y == first.y && c.x < to.x) to = c;
            }
        }
        if (down && to != null && !focused.key.startsWith("act~") && !to.key.startsWith("act~")) {
            // Down from the episodes (or anything above the button row) always lands on the row's first button, never past it onto the cast
            Node btn = null;
            for (Node c : focusables) {
                if (!c.key.startsWith("act~") || c.y <= focused.y || c.y >= to.y) continue;
                if (btn == null || c.y < btn.y || (c.y == btn.y && c.x < btn.x)) btn = c;
            }
            if (btn != null) to = btn;
        }
        if (to == null && left) { listener.onPageEdgeLeft(); return true; } // nothing further left: the menu opens from anywhere on the page's left edge
        if (to != null) {
            if (to.notify && to.owner != null) lastEpisodeKey = to.key;
            focused = to;
            reveal(to);
            body.invalidate();
            if (to.notify || to.revealFocus) listener.onFocus(PREFIX + to.key);
        } else if (left) {
            if (event.getRepeatCount() == 0) listener.onHandoff("left", PREFIX + focused.key);
        } else if (up || down) {
            // nothing focusable that way: let the page scroll (the page's title, text and charts sit between cards)
            scrollTo(scrollY + (down ? 1 : -1) * getHeight() * 0.5f, true);
        }
        return true;
    }

    // ----- drawing --------------------------------------------------------------------

    private final class Body extends View {
        private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        Body(Context context) {
            super(context);
            setFocusable(true);
            setFocusableInTouchMode(false);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return touch ? NativePageView.this.onTouch(event) : super.onTouchEvent(event);
        }

        @Override
        public boolean onKeyDown(int keyCode, KeyEvent event) {
            return NativePageView.this.onKey(keyCode, event) || super.onKeyDown(keyCode, event);
        }

        @Override
        public boolean onKeyUp(int keyCode, KeyEvent event) {
            return NativePageView.this.onKey(keyCode, event) || super.onKeyUp(keyCode, event);
        }

        @Override
        protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect previouslyFocusedRect) {
            super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (scrollListener != null && scrollY != reportedScrollY) { reportedScrollY = scrollY; scrollListener.onScroll(scrollY); }
            NativeGarlandView.scrolled(this, scrollY > 0f);
            float dimTo = focused != null && focused.notify && isFocused() ? 0f : 1f;
            if (railDim != dimTo) {
                long now = android.os.SystemClock.uptimeMillis();
                float step = railDimAt == 0L ? 0.08f : Math.min(1f, (now - railDimAt) / 200f);
                railDim = dimTo > railDim ? Math.min(dimTo, railDim + step) : Math.max(dimTo, railDim - step);
                railDimAt = railDim == dimTo ? 0L : now;
                if (railDim != dimTo) postInvalidateOnAnimation();
            }
            canvas.save();
            canvas.translate(0f, -scrollY);
            drawBackdrop(canvas);
            for (Node n : roots) draw(canvas, n);
            canvas.restore();
        }

        private void draw(Canvas canvas, Node n) {
            boolean shift = n == focused && n.focusShift != 0f && isFocused();
            if (!shift) { drawNode(canvas, n); return; }
            int save = canvas.save();
            canvas.translate(n.focusShift * k, 0f);
            drawNode(canvas, n);
            canvas.restoreToCount(save);
        }

        private void drawNode(Canvas canvas, Node n) {
            float top = n.y * k, bottom = (n.y + n.height) * k;
            if (bottom < scrollY - 4f || top > scrollY + getHeight() + 4f) return;
            switch (n.type) {
                case "text":
                    if (n.layout == null) return;
                    if (n == focused && n.key.startsWith("syn~") && isFocused()) {
                        // the description block selects like Plex's: a soft grey plate just wider than the text
                        fillP.setStyle(Paint.Style.FILL);
                        fillP.setColor(0x38FFFFFF);
                        float padX = 4f * k, padY = 2f * k;
                        rect.set(n.x * k - padX, n.y * k - padY, (n.x + n.w) * k + padX, (n.y + n.height) * k + padY);
                        canvas.drawRoundRect(rect, 4f * k, 4f * k, fillP);
                    }
                    canvas.save();
                    canvas.translate(n.x * k, n.y * k);
                    n.layout.draw(canvas);
                    canvas.restore();
                    return;
                case "mirror":
                    for (Node c : n.kids) drawMirrorKid(canvas, n, c);
                    return;
                case "dchips":
                    drawChips(canvas, n);
                    return;
                case "arrows":
                    drawArrows(canvas, n);
                    return;
                case "dpills":
                    drawPills(canvas, n);
                    return;
                case "bars":
                    if (n.stacked) drawStackedBars(canvas, n); else drawBars(canvas, n);
                    return;
                case "columns":
                    drawColumns(canvas, n);
                    return;
                case "image":
                    drawImage(canvas, n);
                    return;
                case "icon":
                    drawIcon(canvas, n);
                    return;
                case "hscroll": {
                    canvas.save();
                    if (n.clip) canvas.clipRect(n.x * k, n.y * k - 7f * k, (n.x + n.w) * k, (n.y + n.height) * k + 7f * k); // a tab bar: nothing shows outside its track
                    else canvas.clipRect(n.x * k - 7f * k, n.y * k - 7f * k, Math.max((n.x + n.w) * k + 7f * k, vw * k), (n.y + n.height) * k + 7f * k); // room for a lifted card and its ring; a rail runs on to the screen's edge, as the web's does
                    canvas.translate(-n.scrollX * k, 0f);
                    for (Node c : n.kids) draw(canvas, c);
                    canvas.restore();
                    return;
                }
                case "box": {
                    if (n.btn) {
                        drawPill(canvas, n);
                        return;
                    }
                    rect.set(n.x * k, n.y * k, (n.x + n.w) * k, (n.y + n.height) * k);
                    float r = n.radius * k;
                    boolean own = n.focusFill != 0 && n == focused && isFocused();
                    if (own) {
                        // the web's glow (0 0 22px 2px accent at 25%): a few soft strokes fading outwards
                        fillP.setStyle(Paint.Style.STROKE);
                        for (int g = 4; g >= 1; g--) {
                            fillP.setStrokeWidth(g * 2.5f * k);
                            fillP.setColor((Math.round(0x40 / (g + 1f)) << 24) | (n.focusBorder & 0xFFFFFF));
                            canvas.drawRoundRect(rect, r, r, fillP);
                        }
                    }
                    int fillC = own ? n.focusFill : n.fill;
                    if (fillC != 0) {
                        fillP.setStyle(Paint.Style.FILL);
                        fillP.setColor(fillC);
                        canvas.drawRoundRect(rect, r, r, fillP);
                    }
                    int borderC = own ? n.focusBorder : n.borderColor;
                    if (n.border > 0f && borderC != 0) {
                        fillP.setStyle(Paint.Style.STROKE);
                        fillP.setStrokeWidth(Math.max(1f, n.border * k) * (own ? 2f : 1f));
                        fillP.setColor(borderC);
                        canvas.drawRoundRect(rect, r, r, fillP);
                    }
                    break;
                }
                default:
                    break;
            }
            boolean lift = n == focused && n.notify && isFocused(); // a focused episode card grows a little, as the web card does
            int liftSave = 0;
            if (lift) {
                liftSave = canvas.save();
                canvas.scale(1.05f, 1.05f, (n.x + n.w / 2f) * k, (n.y + n.height / 2f) * k); // from its centre, as Plex
            }
            for (Node c : n.kids) draw(canvas, c);
            if (n == focused && "box".equals(n.type) && isFocused() && n.focusFill == 0) {
                int ring = NativeHomeView.ringColor != 0 ? NativeHomeView.ringColor : Color.rgb(245, 245, 245);
                fillP.setStyle(Paint.Style.STROKE);
                fillP.setStrokeWidth(Math.max(2f, 1.5f * k));
                fillP.setColor(ring);
                // a round avatar's ring hugs the picture, not the (wider) column it sits in
                Node rn = !n.kids.isEmpty() && n.kids.get(0).circle ? n.kids.get(0) : n;
                rect.set(rn.x * k, rn.y * k, (rn.x + rn.w) * k, (rn.y + rn.height) * k);
                float r = rn == n ? (n.homeRadius ? (touch ? NativePhoneTheme.radiusPx(rect.width(), rect.height()) : NativeHomeView.radiusPx(getContext())) : n.radius * k) : Math.min(rect.width(), rect.height()) / 2f;
                if (n.notify) {
                    // an episode card's ring sits inside its edge, two dp thick as Plex's is
                    fillP.setStrokeWidth(Math.max(2f, 2f * k / 1.05f));
                    float sw = fillP.getStrokeWidth();
                    rect.inset(sw / 2f, sw / 2f);
                    canvas.drawRoundRect(rect, Math.max(0f, r - sw / 2f), Math.max(0f, r - sw / 2f), fillP);
                } else {
                    rect.inset(-1.5f * k, -1.5f * k);
                    canvas.drawRoundRect(rect, r + 1.5f * k, r + 1.5f * k, fillP);
                }
            }
            if (n.notify && n.owner != null && !touch && railDim > 0f && !isRailCurrent(n)) {
                // the row has lost the remote: every episode but its own drops into shadow
                rect.set(n.x * k, n.y * k, (n.x + n.w) * k, (n.y + n.height) * k);
                float r = n.homeRadius ? NativeHomeView.radiusPx(getContext()) : n.radius * k;
                fillP.setStyle(Paint.Style.FILL);
                fillP.setColor(Math.round(0xA6 * railDim) << 24);
                canvas.drawRoundRect(rect, r, r, fillP);
            }
            if (NativeTheme.tinsel && "box".equals(n.type) && !n.key.isEmpty() && !n.kids.isEmpty()) {
                // Christmas: tinsel along the top of a card's picture (season posters, episode stills, rail posters; not round cast photos)
                Node pic = n.kids.get(0);
                float dd = getResources().getDisplayMetrics().density;
                int seed = Math.round(pic.x / Math.max(1f, pic.w));
                if ("image".equals(pic.type) && pic.circle && pic.w > 20f) {
                    float rad = Math.min(pic.w, pic.height) / 2f * k; // a cast photo: tinsel follows its top curve
                    ChristmasDecor.tinselArc(canvas, (pic.x + pic.w / 2f) * k, pic.y * k + rad, rad, dd, seed);
                } else if ("image".equals(pic.type) && pic.w > 40f) {
                    ChristmasDecor.tinsel(canvas, pic.x * k, pic.y * k, Math.round(pic.w * k), dd, seed);
                }
            }
            if (n.lights && NativeTheme.lights && "box".equals(n.type)) {
                float d = getResources().getDisplayMetrics().density;
                rect.set(n.x * k, n.y * k, (n.x + n.w) * k, (n.y + n.height) * k);
                ChristmasDecor.around(canvas, rect, n.radius * k, 18f * d, d);
                ChristmasDecor.twinkle(this);
            }
            if (lift) canvas.restoreToCount(liftSave);
        }

        private void drawBackdrop(Canvas canvas) {
            android.graphics.Bitmap bmp = backdropUrl.isEmpty() ? null : bitmaps.get(backdropUrl);
            if (bmp == null) return;
            float w = vw * k, h = backdropH * k;
            int layer = canvas.saveLayer(0f, 0f, w, h, null);
            float sc = Math.max(w / bmp.getWidth(), h / bmp.getHeight());
            float dw = bmp.getWidth() * sc, dh = bmp.getHeight() * sc;
            fillP.setStyle(Paint.Style.FILL);
            fillP.setAlpha(56);
            canvas.drawBitmap(bmp, null, new RectF((w - dw) / 2f, 0f, (w + dw) / 2f, dh), fillP);
            fillP.setAlpha(255);
            Paint fade = new Paint();
            fade.setShader(new android.graphics.LinearGradient(0f, 0f, 0f, h, new int[]{Color.BLACK, Color.BLACK, Color.TRANSPARENT}, new float[]{0f, 0.35f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            fade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
            canvas.drawRect(0f, 0f, w, h, fade);
            canvas.restoreToCount(layer);
        }

        /** A cast member with no photo: the web page's people icon on a dark disc (as NativeDetailRail draws it). */
        private void drawPerson(Canvas canvas, RectF r) {
            fillP.setColor(Color.rgb(22, 27, 34));
            canvas.drawCircle(r.centerX(), r.centerY(), Math.min(r.width(), r.height()) / 2f, fillP);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(Color.argb(160, 148, 163, 184));
            float size = r.width() * 0.30f, sc = size / 24f, ox = r.centerX() - size / 2f, oy = r.centerY() - size / 2f;
            p.setStrokeWidth(2f * sc);
            canvas.drawCircle(ox + 9 * sc, oy + 7 * sc, 4 * sc, p);
            android.graphics.Path q = new android.graphics.Path();
            q.moveTo(ox + 2 * sc, oy + 21 * sc);
            q.lineTo(ox + 2 * sc, oy + 19 * sc);
            q.cubicTo(ox + 2 * sc, oy + 16.8f * sc, ox + 4 * sc, oy + 15 * sc, ox + 6 * sc, oy + 15 * sc);
            q.lineTo(ox + 12 * sc, oy + 15 * sc);
            q.cubicTo(ox + 14 * sc, oy + 15 * sc, ox + 16 * sc, oy + 16.8f * sc, ox + 16 * sc, oy + 19 * sc);
            q.lineTo(ox + 16 * sc, oy + 21 * sc);
            canvas.drawPath(q, p);
            q.reset();
            q.moveTo(ox + 16 * sc, oy + 3.1f * sc);
            q.cubicTo(ox + 18.3f * sc, oy + 3.7f * sc, ox + 19.5f * sc, oy + 5.2f * sc, ox + 19.5f * sc, oy + 7 * sc);
            q.cubicTo(ox + 19.5f * sc, oy + 8.8f * sc, ox + 18.3f * sc, oy + 10.3f * sc, ox + 16 * sc, oy + 10.9f * sc);
            canvas.drawPath(q, p);
            q.reset();
            q.moveTo(ox + 22 * sc, oy + 21 * sc);
            q.lineTo(ox + 22 * sc, oy + 19 * sc);
            q.cubicTo(ox + 22 * sc, oy + 17.2f * sc, ox + 20.8f * sc, oy + 15.6f * sc, ox + 19 * sc, oy + 15.1f * sc);
            canvas.drawPath(q, p);
        }

        /** A card with no picture (an episode Plex has no still for): a framed picture with a slash through it, centred and quiet. */
        private void drawNoImage(Canvas canvas, RectF r) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(Color.argb(150, 148, 163, 184));
            float size = Math.min(r.width(), r.height()) * 0.30f, sc = size / 24f, ox = r.centerX() - size / 2f, oy = r.centerY() - size / 2f;
            p.setStrokeWidth(2f * sc);
            canvas.drawRoundRect(new RectF(ox + 3 * sc, oy + 3 * sc, ox + 21 * sc, oy + 21 * sc), 2 * sc, 2 * sc, p);
            canvas.drawCircle(ox + 9 * sc, oy + 9 * sc, 1.6f * sc, p);
            android.graphics.Path q = new android.graphics.Path();
            q.moveTo(ox + 3.5f * sc, oy + 17 * sc);
            q.lineTo(ox + 8.5f * sc, oy + 12.5f * sc);
            q.lineTo(ox + 12 * sc, oy + 15.5f * sc);
            q.moveTo(ox + 15.5f * sc, oy + 12.5f * sc);
            q.lineTo(ox + 20.5f * sc, oy + 17 * sc);
            canvas.drawPath(q, p);
            canvas.drawLine(ox + 1.5f * sc, oy + 1.5f * sc, ox + 22.5f * sc, oy + 22.5f * sc, p); // the slash
        }

        private void drawImage(Canvas canvas, Node n) {
            rect.set(n.x * k, n.y * k, (n.x + n.w) * k, (n.y + n.height) * k);
            if (n.hero) {
                Object[] hl = heroLogo(n);
                if (hl != null) canvas.drawBitmap((android.graphics.Bitmap) hl[0], rect.left, rect.top, null);
                return;
            }
            float r = n.circle ? Math.min(rect.width(), rect.height()) / 2f : n.homeRadius ? (touch ? NativePhoneTheme.radiusPx(rect.width(), rect.height()) : NativeHomeView.radiusPx(getContext())) : n.radius * k;
            fillP.setStyle(Paint.Style.FILL);
            if (n.ring > 0f) {
                fillP.setColor(Color.WHITE);
                canvas.drawRoundRect(rect, r, r, fillP);
                rect.inset(n.ring * k, n.ring * k);
                r = Math.max(0f, r - n.ring * k);
            }
            fillP.setColor(n.text.isEmpty() ? Color.argb(20, 255, 255, 255) : Color.rgb(38, 42, 50));
            if (!n.contain) canvas.drawRoundRect(rect, r, r, fillP);
            android.graphics.Bitmap bmp = n.dataBmp != null ? n.dataBmp : n.url.isEmpty() ? null : bitmaps.get(n.url);
            if (bmp == null) {
                if (n.circle && (n.url.isEmpty() || failedUrls.contains(n.url)) && n.dataBmp == null && n.text.isEmpty()) drawPerson(canvas, rect);
                else if (!n.circle && !n.contain && (n.url.isEmpty() || failedUrls.contains(n.url)) && n.dataBmp == null && n.text.isEmpty() && rect.width() > 40f * k) drawNoImage(canvas, rect);
                if (!n.text.isEmpty()) {
                    TextPaint tp = paint(copyOf(n, n.size, 900, Color.argb(178, 255, 255, 255)));
                    float tw = tp.measureText(n.text);
                    canvas.drawText(n.text, rect.centerX() - tw / 2f, rect.centerY() + n.size * k * 0.35f, tp);
                }
                return;
            }
            int save = canvas.save();
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(rect, r, r, android.graphics.Path.Direction.CW);
            canvas.clipPath(clip);
            float sc = n.contain ? Math.min(rect.width() / bmp.getWidth(), rect.height() / bmp.getHeight()) : Math.max(rect.width() / bmp.getWidth(), rect.height() / bmp.getHeight());
            // a contained picture (a logo) sits at the start, not centred
            if (n.contain) rect.right = rect.left + bmp.getWidth() * sc;
            float dw = bmp.getWidth() * sc, dh = bmp.getHeight() * sc;
            Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            if (n.spoiler) {
                // the page's blur(18px) saturate(.6) brightness(.8)
                android.graphics.Bitmap sp = spoiled.get(n.url);
                if (sp == null) { sp = NativeHomeImages.spoilerBlur(bmp); spoiled.put(n.url, sp); }
                bmp = sp;
                android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
                cm.setSaturation(0.6f);
                android.graphics.ColorMatrix dim = new android.graphics.ColorMatrix();
                dim.setScale(0.8f, 0.8f, 0.8f, 1f);
                cm.postConcat(dim);
                bp.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
            }
            if (n.tint) bp.setColorFilter(new android.graphics.PorterDuffColorFilter(Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN));
            canvas.drawBitmap(bmp, null, new RectF(rect.centerX() - dw / 2f, rect.centerY() - dh / 2f, rect.centerX() + dw / 2f, rect.centerY() + dh / 2f), bp);
            canvas.restoreToCount(save);
            drawBadge(canvas, n);
        }

        /** The pair of rail arrows at a heading's right end: previous (dim until there is something before) and next. */
        private void drawArrows(Canvas canvas, Node n) {
            float cy = (n.y + n.height / 2f) * k, right = (n.x + n.w) * k, half = 3.5f * k;
            fillP.setStyle(Paint.Style.STROKE);
            fillP.setStrokeWidth(Math.max(1.5f, 1.1f * k));
            fillP.setStrokeCap(Paint.Cap.ROUND);
            fillP.setStrokeJoin(Paint.Join.ROUND);
            for (int i = 0; i < 2; i++) {
                float cx = right - (i == 0 ? 17f : 4f) * k;
                fillP.setColor(i == 1 && n.on ? Color.argb(230, 255, 255, 255) : Color.argb(77, 255, 255, 255));
                android.graphics.Path p = new android.graphics.Path();
                if (i == 0) { p.moveTo(cx + half * 0.4f, cy - half); p.lineTo(cx - half * 0.4f, cy); p.lineTo(cx + half * 0.4f, cy + half); }
                else { p.moveTo(cx - half * 0.4f, cy - half); p.lineTo(cx + half * 0.4f, cy); p.lineTo(cx - half * 0.4f, cy + half); }
                canvas.drawPath(p, fillP);
            }
            fillP.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawBadge(Canvas canvas, Node n) {
            drawTagAndProgress(canvas, n);
            if ("etick".equals(n.badge)) {
                // an episode card's watched tick: an amber disc with a dark check, top right
                float d = 15f * k, x = (n.x + n.w) * k - 3.75f * k - d, y = n.y * k + 3.75f * k, s = 7.5f * k / 24f;
                fillP.setStyle(Paint.Style.FILL);
                fillP.setColor(NativeTheme.gold);
                fillP.setShadowLayer(1.5f * k, 0f, 0.75f * k, Color.argb(90, 0, 0, 0));
                canvas.drawCircle(x + d / 2f, y + d / 2f, d / 2f - 1f * k, fillP);
                fillP.clearShadowLayer();
                float ox = x + d / 2f - 3.75f * k, oy = y + d / 2f - 3.75f * k;
                fillP.setStyle(Paint.Style.STROKE);
                fillP.setStrokeWidth(2.5f * s);
                fillP.setStrokeCap(Paint.Cap.ROUND);
                fillP.setStrokeJoin(Paint.Join.ROUND);
                fillP.setColor(Color.rgb(9, 9, 11));
                android.graphics.Path chk = new android.graphics.Path();
                chk.moveTo(ox + 20 * s, oy + 6 * s);
                chk.lineTo(ox + 9 * s, oy + 17 * s);
                chk.lineTo(ox + 4 * s, oy + 12 * s);
                canvas.drawPath(chk, fillP);
                fillP.setStrokeCap(Paint.Cap.BUTT);
                return;
            }
            if (!"tick".equals(n.badge)) return;
            float d = 11.5f * k, x = n.x * k + 3f * k, y = (n.y + n.height) * k - d - 3f * k;
            fillP.setStyle(Paint.Style.FILL);
            fillP.setColor(accent);
            canvas.drawCircle(x + d / 2f, y + d / 2f, d / 2f, fillP);
            fillP.setStyle(Paint.Style.STROKE);
            fillP.setStrokeWidth(Math.max(1.5f, d * 0.12f));
            fillP.setStrokeCap(Paint.Cap.ROUND);
            fillP.setColor(Color.rgb(20, 22, 28));
            canvas.drawLine(x + d * 0.28f, y + d * 0.52f, x + d * 0.44f, y + d * 0.68f, fillP);
            canvas.drawLine(x + d * 0.44f, y + d * 0.68f, x + d * 0.74f, y + d * 0.34f, fillP);
            fillP.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawMirrorKid(Canvas canvas, Node p, Node c) {
            float x = (p.x + c.ix) * k, y = (p.y + c.iy) * k, w = c.iw2 * k, h = c.ih2 * k;
            switch (c.type) {
                case "mrect": {
                    rect.set(x, y, x + w, y + h);
                    float r = Math.min(c.radius * k, Math.min(w, h) / 2f);
                    if (c.fill != 0) {
                        fillP.setStyle(Paint.Style.FILL);
                        fillP.setColor(c.fill);
                        if (c.grad) fillP.setShader(c.vert ? new android.graphics.LinearGradient(0f, rect.top, 0f, rect.bottom, c.fill, c.fill2, android.graphics.Shader.TileMode.CLAMP) : new android.graphics.LinearGradient(rect.left, 0f, rect.right, 0f, c.fill, c.fill2, android.graphics.Shader.TileMode.CLAMP));
                        canvas.drawRoundRect(rect, r, r, fillP);
                        fillP.setShader(null);
                    }
                    if (c.border > 0f && c.borderColor != 0) {
                        float bw = Math.max(1f, c.border * k);
                        fillP.setStyle(Paint.Style.STROKE);
                        fillP.setStrokeWidth(bw);
                        fillP.setColor(c.borderColor);
                        rect.inset(bw / 2f, bw / 2f);
                        canvas.drawRoundRect(rect, Math.max(0f, r - bw / 2f), Math.max(0f, r - bw / 2f), fillP);
                    }
                    break;
                }
                case "mpng":
                    if (c.ico != null) {
                        Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                        canvas.drawBitmap(c.ico, null, new RectF(x, y, x + w, y + h), bp);
                    }
                    break;
                case "mpath": {
                    if (c.paths == null) break;
                    Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
                    sp.setStyle(Paint.Style.STROKE);
                    sp.setStrokeCap(Paint.Cap.ROUND);
                    sp.setStrokeJoin(Paint.Join.ROUND);
                    sp.setStrokeWidth(2f);
                    sp.setColor(c.color);
                    canvas.save();
                    canvas.translate(x, y);
                    canvas.scale(w / 24f, h / 24f);
                    for (String d : c.paths) {
                        Path pp = androidx.core.graphics.PathParser.createPathFromPathData(d);
                        if (pp != null) canvas.drawPath(pp, sp);
                    }
                    canvas.restore();
                    break;
                }
                case "mtext": {
                    TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                    tp.setTypeface(NativeFonts.face(getContext(), c.weight));
                    tp.setTextSize(c.size * k);
                    tp.setColor(c.color);
                    if (c.spacing != 0f) tp.setLetterSpacing(c.spacing);
                    Paint.FontMetrics fm = tp.getFontMetrics();
                    canvas.drawText(c.text, x, y + h / 2f - (fm.ascent + fm.descent) / 2f, tp);
                    break;
                }
                default:
                    break;
            }
        }

        private TextPaint heroText(float sizeUnits, int weight, int color) {
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setTypeface(NativeFonts.face(getContext(), weight));
            tp.setTextSize(sizeUnits * k);
            tp.setColor(color);
            return tp;
        }

        private void drawIconView(Canvas canvas, Node holder, View v, float x, float y, float w, float h) {
            if (v == null) return;
            v.measure(View.MeasureSpec.makeMeasureSpec(Math.max(1, Math.round(w * k)), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(Math.max(1, Math.round(h * k)), View.MeasureSpec.EXACTLY));
            v.layout(0, 0, v.getMeasuredWidth(), v.getMeasuredHeight());
            canvas.save();
            canvas.translate(x * k, y * k);
            v.draw(canvas);
            canvas.restore();
        }

        /** The meta chips of a title page, drawn as NativeDetailsText draws them (sizes in the container's 960 units). */
        private void drawChips(Canvas canvas, Node n) {
            float x = n.x, cy = n.y + 8f;
            boolean first = true;
            for (Node c : n.kids) {
                if (!first) {
                    // A dot in the middle of the gap the last item left.
                    TextPaint dot = heroText(9f, 500, 0x8CFFFFFF);
                    dot.setShadowLayer(3.5f * k, 0f, 0.5f * k, PageShade.shadowColor());
                    Paint.FontMetrics dm = dot.getFontMetrics();
                    canvas.drawText("\u00B7", (x - CHIP_GAP / 2f) * k - dot.measureText("\u00B7") / 2f, cy * k - (dm.ascent + dm.descent) / 2f, dot);
                }
                first = false;
                boolean csm = "csm".equals(c.url);
                if (!c.url.isEmpty() && !boxKind(c.url)) {
                    if (c.iconView == null) c.iconView = NativeDetailsText.chipIcon(getContext(), accent, c.url);
                    float iw = csm ? 12f : 9f;
                    drawIconView(canvas, c, c.iconView, x, cy - 4.5f, iw, 9f);
                    x += iw + 3f;
                }
                TextPaint tp = heroText(9f, 500, "a".equals(c.badge) ? accent : Color.WHITE);
                tp.setShadowLayer(3.5f * k, 0f, 0.5f * k, PageShade.shadowColor());
                Paint.FontMetrics fm = tp.getFontMetrics();
                boolean boxed = boxKind(c.url);
                float tw = tp.measureText(c.text) / k;
                if (boxed) {
                    boolean outline = "box".equals(c.url);
                    fillP.setShader(null);
                    float sw = Math.max(1f, (float) Math.floor(0.55f * k));
                    rect.set(Math.round(x * k), Math.round((cy - 6f) * k), Math.round((x + tw + 10f) * k), Math.round((cy + 6f) * k));
                    if (!outline) {
                        fillP.setStyle(Paint.Style.FILL);
                        fillP.setColor(0xB3000000);
                        rect.inset(sw, sw);
                        canvas.drawRoundRect(rect, 3f * k - sw / 2f, 3f * k - sw / 2f, fillP);
                        rect.inset(-sw, -sw);
                    }
                    fillP.setStyle(Paint.Style.STROKE);
                    fillP.setStrokeWidth(sw);
                    fillP.setColor(0x66FFFFFF);
                    rect.inset(sw / 2f, sw / 2f);
                    canvas.drawRoundRect(rect, 3f * k, 3f * k, fillP);
                    fillP.setStyle(Paint.Style.FILL);
                    x += 5f;
                }
                canvas.drawText(c.text, x * k, cy * k - (fm.ascent + fm.descent) / 2f, tp);
                x += tw + (boxed ? 5f : 0f) + CHIP_GAP;
            }
        }

        /** The rating row: Rotten Tomatoes marks and IMDb / TMDB / TVDB badges with their scores. */
        private void drawPills(Canvas canvas, Node n) {
            float x = n.x, cy = n.y + 9.25f;
            for (Node p : n.kids) {
                String kind = p.url;
                if ("age".equals(kind)) {
                    if (p.iconView == null) p.iconView = NativeDetailsText.chipIcon(getContext(), accent, "csm");
                    TextPaint at = heroText(7.8f, 500, Color.WHITE);
                    float tw = at.measureText(p.text) / k, w = 5f + 11f + 3.5f + tw + 11f;
                    fillP.setShader(null);
                    fillP.setStyle(Paint.Style.FILL);
                    fillP.setColor(0x2EFFFFFF);
                    rect.set(x * k, (cy - 7.5f) * k, (x + w) * k, (cy + 7.5f) * k);
                    canvas.drawRoundRect(rect, 7.5f * k, 7.5f * k, fillP);
                    drawIconView(canvas, p, p.iconView, x + 5f, cy - 4.5f, 11f, 9f);
                    Paint.FontMetrics am = at.getFontMetrics();
                    canvas.drawText(p.text, (x + 19.5f) * k, cy * k - (am.ascent + am.descent) / 2f, at);
                    fillP.setStyle(Paint.Style.STROKE);
                    fillP.setStrokeWidth(Math.max(1f, 0.8f * k));
                    fillP.setStrokeCap(Paint.Cap.ROUND);
                    fillP.setColor(0xCCFFFFFF);
                    float ax = (x + w - 7f) * k;
                    canvas.drawLine(ax, (cy - 2.6f) * k, ax + 2.4f * k, cy * k, fillP);
                    canvas.drawLine(ax + 2.4f * k, cy * k, ax, (cy + 2.6f) * k, fillP);
                    fillP.setStyle(Paint.Style.FILL);
                    x += w + 9f;
                    continue;
                }
                if (RatingMark.has(kind)) {
                    float h = "imdb".equals(kind) || "tmdb".equals(kind) ? 10.5f : 11.5f;
                    RatingMark.draw(canvas, kind, p.circle, x * k, (cy - h / 2f) * k, h * k);
                    x += RatingMark.width(kind, h) + 3.5f;
                } else {
                    TextPaint bt = heroText(5.6f, 900, NativeMotion.flatRatings ? Color.WHITE : 0xFF000000);
                    float bw = bt.measureText("TVDB") / k + (NativeMotion.flatRatings ? 0f : 6.5f);
                    if (!NativeMotion.flatRatings) {
                        fillP.setStyle(Paint.Style.FILL);
                        fillP.setColor(0xFF6CD3A0);
                        fillP.setShader(null);
                        rect.set(x * k, (cy - 5f) * k, (x + bw) * k, (cy + 5f) * k);
                        canvas.drawRoundRect(rect, 2.5f * k, 2.5f * k, fillP);
                    }
                    Paint.FontMetrics bf = bt.getFontMetrics();
                    canvas.drawText("TVDB", (x + (NativeMotion.flatRatings ? 0f : 3.25f)) * k, cy * k - (bf.ascent + bf.descent) / 2f, bt);
                    x += bw + (NativeMotion.flatRatings ? 2.5f : 3.5f);
                }
                TextPaint tp = heroText(7.8f, 500, Color.WHITE);
                tp.setShadowLayer(3.5f * k, 0f, 0.5f * k, PageShade.shadowColor());
                Paint.FontMetrics fm = tp.getFontMetrics();
                canvas.drawText(p.text, x * k, cy * k - (fm.ascent + fm.descent) / 2f, tp);
                x += tp.measureText(p.text) / k + 9f;
            }
        }

        private void drawPill(Canvas canvas, Node n) {
            boolean on = n == focused && isFocused();
            float x = n.x * k, y = n.y * k, w = n.w * k, h = n.height * k, r = h / 2f, bw = Math.max(1f, n.bw * k);
            fillP.setStyle(Paint.Style.FILL);
            if (on) fillP.setColor(Color.WHITE);
            else if (n.tabPill) fillP.setColor(Color.TRANSPARENT);
            else if (n.primary) fillP.setColor(n.toneInk != 0 ? n.toneInk : accent);
            else if (n.toneFill != 0) fillP.setColor(n.toneFill);
            else fillP.setColor(Color.argb(n.strong ? 26 : 13, 255, 255, 255));
            rect.set(x, y, x + w, y + h);
            canvas.drawRoundRect(rect, r, r, fillP);
            if (!on && n.tabPill) {
                if (n.tabOn) {
                    // the tab you are on keeps a thin pill outline while the focus is elsewhere, as the library's tab bar does
                    float tw = Math.max(1.5f, 0.9f * k);
                    fillP.setStyle(Paint.Style.STROKE);
                    fillP.setStrokeWidth(tw);
                    fillP.setColor(Color.argb(150, 255, 255, 255));
                    rect.set(x + tw / 2f, y + tw / 2f, x + w - tw / 2f, y + h - tw / 2f);
                    canvas.drawRoundRect(rect, r, r, fillP);
                }
            } else if (!on && !n.primary) {
                fillP.setStyle(Paint.Style.STROKE);
                fillP.setStrokeWidth(bw);
                fillP.setColor(n.toneEdge != 0 ? n.toneEdge : Color.argb(n.strong ? 64 : 38, 255, 255, 255));
                rect.set(x + bw / 2f, y + bw / 2f, x + w - bw / 2f, y + h - bw / 2f);
                canvas.drawRoundRect(rect, r, r, fillP);
            }
            android.graphics.Bitmap icon = on && n.icoF != null ? n.icoF : n.ico;
            float shift = n.autoW ? Math.max(0f, (n.w - n.pillContent) / 2f) : 0f;
            if (!n.vec.isEmpty() && n.iw2 > 0f) drawVectorIcon(canvas, n, on, x + (n.ix + shift) * k, y + n.iy * k, n.iw2 * k, n.ih2 * k);
            else if (icon != null && n.iw2 > 0f) {
                Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                canvas.drawBitmap(icon, null, new RectF(x + n.ix * k, y + n.iy * k, x + (n.ix + n.iw2) * k, y + (n.iy + n.ih2) * k), bp);
            }
            if (!n.lbl.isEmpty()) {
                TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                tp.setTypeface(NativeFonts.face(getContext(), n.lweight));
                tp.setTextSize(n.lsize * k);
                tp.setColor(n.primary || !on ? (n.primary ? Color.rgb(17, 17, 17) : Color.WHITE) : Color.rgb(11, 11, 13));
                if (on) tp.setColor(n.primary ? Color.rgb(17, 17, 17) : Color.rgb(11, 11, 13));
                else if (!n.primary && n.toneInk != 0) tp.setColor(n.toneInk);
                Paint.FontMetrics fm = tp.getFontMetrics();
                canvas.drawText(n.lbl, x + (n.lx + shift) * k, y + h / 2f - (fm.ascent + fm.descent) / 2f, tp);
            }
        }

        /** The action button's glyph as Lucide strokes (2 in a 24 box, round caps) in the pill's text colour; the resume ring is an arc of its fraction. */
        private void drawVectorIcon(Canvas canvas, Node n, boolean on, float x, float y, float w, float h) {
            int col = n.primary ? Color.rgb(17, 17, 17) : on ? Color.rgb(11, 11, 13) : Color.WHITE;
            Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
            sp.setStyle(Paint.Style.STROKE);
            sp.setStrokeCap(Paint.Cap.ROUND);
            sp.setStrokeJoin(Paint.Join.ROUND);
            sp.setColor(col);
            canvas.save();
            canvas.translate(x, y);
            canvas.scale(w / 24f, h / 24f);
            if ("ring".equals(n.vec)) {
                // the web's 20-box ring (r 8, stroke 3) in the 24 box, starting at the top
                sp.setStrokeWidth(3.6f);
                sp.setAlpha(77);
                canvas.drawCircle(12f, 12f, 9.6f, sp);
                sp.setColor(col);
                canvas.drawArc(new RectF(2.4f, 2.4f, 21.6f, 21.6f), -90f, 360f * Math.min(1f, n.vfrac), false, sp);
            } else {
                String[] ds = NativeActionIcons.paths(n.vec);
                sp.setStrokeWidth(2f);
                if (ds != null) for (String d : ds) {
                    Path pp = androidx.core.graphics.PathParser.createPathFromPathData(d);
                    if (pp == null) continue;
                    if (NativeActionIcons.filled(n.vec)) {
                        sp.setStyle(Paint.Style.FILL_AND_STROKE);
                    }
                    canvas.drawPath(pp, sp);
                }
            }
            canvas.restore();
        }

        private void drawTagAndProgress(Canvas canvas, Node n) {
            if (n.progress > 0f) {
                float bh = Math.max(2f, 2.2f * k), x0 = n.x * k, x1 = (n.x + n.w) * k, y1 = (n.y + n.height) * k;
                fillP.setStyle(Paint.Style.FILL);
                fillP.setColor(Color.argb(110, 0, 0, 0));
                canvas.drawRect(x0, y1 - bh, x1, y1, fillP);
                fillP.setColor(accent);
                canvas.drawRect(x0, y1 - bh, x0 + (x1 - x0) * Math.min(1f, n.progress), y1, fillP);
            }
            if (!n.chips.isEmpty()) {
                TextPaint cp = paint(copyOf(n, 6.4f, 800, Color.WHITE));
                float cw = cp.measureText(n.chips), cpad = 4f * k, ch = 11.5f * k, cx = (n.x + n.w) * k - 5f * k - cw - cpad * 2f, cy = (n.y + n.height) * k - 9f * k - ch;
                fillP.setStyle(Paint.Style.FILL);
                fillP.setColor(Color.argb(190, 8, 8, 12));
                canvas.drawRoundRect(new RectF(cx, cy, cx + cw + cpad * 2f, cy + ch), 4f * k, 4f * k, fillP);
                canvas.drawText(n.chips, cx + cpad, cy + ch / 2f + 6.4f * k * 0.34f, cp);
            }
            if (n.tag.isEmpty()) return;
            TextPaint tp = paint(copyOf(n, 7.4f, 800, Color.WHITE));
            float tw = tp.measureText(n.tag), padX = 4.6f * k, h = 13f * k, x = n.x * k + 5f * k, y = n.y * k + 5f * k;
            fillP.setStyle(Paint.Style.FILL);
            fillP.setColor(Color.argb(190, 8, 8, 12));
            canvas.drawRoundRect(new RectF(x, y, x + tw + padX * 2f, y + h), 4f * k, 4f * k, fillP);
            canvas.drawText(n.tag, x + padX, y + h / 2f + 7.4f * k * 0.34f, tp);
        }

        /** icon: {url: "film" | "tv"} drawn as outlines in the node's colour. */
        private void drawIcon(Canvas canvas, Node n) {
            float s = Math.min(n.w, n.height) * k;
            float x = n.x * k, y = n.y * k;
            fillP.setStyle(Paint.Style.STROKE);
            fillP.setStrokeWidth(Math.max(1f, s * 0.09f));
            fillP.setColor(n.color);
            fillP.setStrokeCap(Paint.Cap.ROUND);
            if ("play".equals(n.url)) {
                fillP.setStyle(Paint.Style.FILL);
                android.graphics.Path tri = new android.graphics.Path();
                tri.moveTo(x + s * 0.15f, y + s * 0.1f);
                tri.lineTo(x + s * 0.9f, y + s * 0.5f);
                tri.lineTo(x + s * 0.15f, y + s * 0.9f);
                tri.close();
                canvas.drawPath(tri, fillP);
            } else if ("calendar".equals(n.url)) {
                rect.set(x + s * 0.08f, y + s * 0.18f, x + s * 0.92f, y + s * 0.92f);
                canvas.drawRoundRect(rect, s * 0.12f, s * 0.12f, fillP);
                canvas.drawLine(x + s * 0.08f, y + s * 0.42f, x + s * 0.92f, y + s * 0.42f, fillP);
                canvas.drawLine(x + s * 0.3f, y + s * 0.04f, x + s * 0.3f, y + s * 0.28f, fillP);
                canvas.drawLine(x + s * 0.7f, y + s * 0.04f, x + s * 0.7f, y + s * 0.28f, fillP);
            } else if ("pin".equals(n.url)) {
                canvas.drawCircle(x + s * 0.5f, y + s * 0.4f, s * 0.34f, fillP);
                canvas.drawCircle(x + s * 0.5f, y + s * 0.4f, s * 0.1f, fillP);
                canvas.drawLine(x + s * 0.5f, y + s * 0.74f, x + s * 0.5f, y + s * 0.95f, fillP);
            } else if ("clap".equals(n.url)) {
                rect.set(x + s * 0.06f, y + s * 0.42f, x + s * 0.94f, y + s * 0.94f);
                canvas.drawRoundRect(rect, s * 0.1f, s * 0.1f, fillP);
                canvas.drawLine(x + s * 0.06f, y + s * 0.42f, x + s * 0.2f, y + s * 0.1f, fillP);
                canvas.drawLine(x + s * 0.2f, y + s * 0.1f, x + s * 0.9f, y + s * 0.2f, fillP);
                canvas.drawLine(x + s * 0.5f, y + s * 0.15f, x + s * 0.4f, y + s * 0.42f, fillP);
            } else if ("cake".equals(n.url)) {
                rect.set(x + s * 0.08f, y + s * 0.5f, x + s * 0.92f, y + s * 0.94f);
                canvas.drawRoundRect(rect, s * 0.1f, s * 0.1f, fillP);
                canvas.drawLine(x + s * 0.5f, y + s * 0.5f, x + s * 0.5f, y + s * 0.28f, fillP);
                canvas.drawCircle(x + s * 0.5f, y + s * 0.16f, s * 0.07f, fillP);
            } else if ("tv".equals(n.url)) {
                rect.set(x, y + s * 0.22f, x + s, y + s * 0.92f);
                canvas.drawRoundRect(rect, s * 0.12f, s * 0.12f, fillP);
                canvas.drawLine(x + s * 0.3f, y + s * 0.04f, x + s * 0.5f, y + s * 0.22f, fillP);
                canvas.drawLine(x + s * 0.7f, y + s * 0.04f, x + s * 0.5f, y + s * 0.22f, fillP);
            } else {
                rect.set(x + s * 0.06f, y + s * 0.06f, x + s * 0.94f, y + s * 0.94f);
                canvas.drawRoundRect(rect, s * 0.12f, s * 0.12f, fillP);
                canvas.drawLine(x + s * 0.3f, y + s * 0.06f, x + s * 0.3f, y + s * 0.94f, fillP);
                canvas.drawLine(x + s * 0.7f, y + s * 0.06f, x + s * 0.7f, y + s * 0.94f, fillP);
                canvas.drawLine(x + s * 0.06f, y + s * 0.5f, x + s * 0.94f, y + s * 0.5f, fillP);
            }
            fillP.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawStackedBars(Canvas canvas, Node n) {
            TextPaint label = paint(copyOf(n, n.size, 700, Color.WHITE));
            TextPaint value = paint(copyOf(n, n.size, 400, Color.argb(166, 255, 255, 255)));
            value.setFontFeatureSettings("tnum");
            value.setTextAlign(Paint.Align.RIGHT);
            float max = 1f;
            for (float v : n.values) max = Math.max(max, v);
            float w = n.w * k, bh = n.barH * k;
            Paint.FontMetrics fm = label.getFontMetrics();
            for (int i = 0; i < n.labels.length; i++) {
                float top = (n.y + i * n.rowH) * k;
                float base = top - fm.ascent;
                float valueW = value.measureText(n.displays[i]);
                canvas.drawText(n.displays[i], n.x * k + w, base, value);
                canvas.drawText(TextUtils.ellipsize(n.labels[i], label, w - valueW - 8f * k, TextUtils.TruncateAt.END).toString(), n.x * k, base, label);
                float by = top + (fm.descent - fm.ascent) + 2.25f * k;
                fillP.setStyle(Paint.Style.FILL);
                fillP.setColor(Color.argb(26, 255, 255, 255));
                rect.set(n.x * k, by, n.x * k + w, by + bh);
                canvas.drawRoundRect(rect, bh / 2f, bh / 2f, fillP);
                fillP.setColor(n.color == Color.WHITE ? accent : n.color);
                rect.set(n.x * k, by, n.x * k + Math.max(w * 0.03f, w * n.values[i] / max), by + bh);
                canvas.drawRoundRect(rect, bh / 2f, bh / 2f, fillP);
            }
        }

        private void drawColumns(Canvas canvas, Node n) {
            int count = n.labels.length;
            if (count == 0) return;
            TextPaint label = paint(copyOf(n, n.size, 700, Color.argb(166, 255, 255, 255)));
            label.setTextAlign(Paint.Align.CENTER);
            float max = 1f;
            for (float v : n.values) max = Math.max(max, v);
            float gap = 3.4f * k, cw = (n.w * k - gap * (count - 1)) / count, chartH = n.h * k;
            float bottom = n.y * k + chartH;
            for (int i = 0; i < count; i++) {
                float x = n.x * k + i * (cw + gap);
                float bh = Math.max(n.values[i] > 0 ? 2f * k : 1f * k, n.values[i] / max * chartH);
                fillP.setStyle(Paint.Style.FILL);
                fillP.setColor(n.hots[i] ? accent : Color.argb(64, 255, 255, 255));
                rect.set(x, bottom - bh, x + cw, bottom);
                float r = 2.5f * k;
                canvas.drawRoundRect(rect, r, r, fillP);
                canvas.drawRect(x, bottom - Math.min(bh, r * 2f) / 2f, x + cw, bottom, fillP);
                canvas.drawText(TextUtils.ellipsize(n.labels[i], label, cw + gap, TextUtils.TruncateAt.END).toString(), x + cw / 2f, bottom + 4f * k + n.size * k * 0.8f, label);
            }
        }

        private void drawBars(Canvas canvas, Node n) {
            TextPaint label = paint(copyOf(n, n.size > 0 ? n.size : 6.5f, 600, Color.WHITE));
            TextPaint value = paint(copyOf(n, n.size > 0 ? n.size : 6.5f, 600, Color.argb(166, 255, 255, 255)));
            value.setFontFeatureSettings("tnum");
            float max = 0f;
            for (float v : n.values) max = Math.max(max, v);
            if (max <= 0f) max = 1f;
            float labelW = n.w * 0.34f * k, valueW = n.w * 0.14f * k, trackX = n.x * k + labelW + 4f * k;
            float trackW = n.w * k - labelW - valueW - 8f * k;
            for (int i = 0; i < n.labels.length; i++) {
                float top = (n.y + i * n.rowH) * k, mid = top + n.rowH * k / 2f;
                Paint.FontMetrics fm = label.getFontMetrics();
                float base = mid - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(TextUtils.ellipsize(n.labels[i], label, labelW, TextUtils.TruncateAt.END).toString(), n.x * k, base, label);
                float bh = Math.max(2f, n.rowH * 0.28f * k);
                fillP.setStyle(Paint.Style.FILL);
                fillP.setColor(Color.argb(26, 255, 255, 255));
                rect.set(trackX, mid - bh / 2f, trackX + trackW, mid + bh / 2f);
                canvas.drawRoundRect(rect, bh / 2f, bh / 2f, fillP);
                fillP.setColor(n.color == Color.WHITE ? accent : n.color);
                rect.set(trackX, mid - bh / 2f, trackX + Math.max(bh, trackW * n.values[i] / max), mid + bh / 2f);
                canvas.drawRoundRect(rect, bh / 2f, bh / 2f, fillP);
                value.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(n.displays[i], (n.x + n.w) * k, base, value);
            }
        }

        private Node copyOf(Node n, float size, int weight, int color) {
            Node c = new Node();
            c.size = size;
            c.weight = weight;
            c.color = color;
            return c;
        }
    }
}
