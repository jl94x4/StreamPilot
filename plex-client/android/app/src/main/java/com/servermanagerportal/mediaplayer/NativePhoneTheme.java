package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * The user's look settings for the native PHONE screens (Settings > Display): poster corners, accent colour, text size,
 * font, row marker and watched-tick position. The page pushes them (setLook / setFont); every native phone screen
 * reads them here when it binds, and rebinds through {@link #addListener} when they change.
 */
final class NativePhoneTheme {
    private NativePhoneTheme() {
    }

    static volatile int accent = NativeTheme.accent;
    static volatile String tickPosition = "bottom-left";

    private static final List<Runnable> listeners = new ArrayList<>();

    static synchronized void addListener(Runnable r) {
        listeners.add(r);
    }

    static synchronized void changed() {
        for (Runnable r : new ArrayList<>(listeners)) {
            try {
                r.run();
            } catch (Throwable ignored) {
                SpLog.swallowed(ignored);
            }
        }
    }

    /** "r g b" -> opaque colour; empty keeps the current one. */
    static void setAccent(String rgb) {
        if (rgb == null || rgb.trim().isEmpty()) return;
        try {
            String[] p = rgb.trim().split("\\s+");
            if (p.length >= 3) accent = Color.rgb(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
        } catch (Exception ignored) {
            SpLog.swallowed(ignored);
        }
    }

    /**
     * A poster's corner radius in pixels, the TV's own proportion: Settings gives 0 / 2 / 4 layout units on a poster 106 units wide (the TV Home row),
     * so the corner is that share of the card's width (of its height x 0.7 for a landscape card). Square, slight and rounded read the same as on the TV.
     */
    static float radiusPx(float w, float h) {
        float units = NativeHomeView.radiusDp;
        if (units <= 0f) return 0f;
        return units / 106f * Math.min(w, h * 0.7f);
    }

    static float scale() {
        return NativeHomeView.textScale;
    }

    static String marker() {
        return NativeHomeView.rowMarker;
    }

    /** The app font at a CSS weight (the built-in Roboto unless the user picked another). */
    static Typeface face(Context c, int weight) {
        try {
            Typeface t = NativeFonts.face(c, weight);
            return t != null ? t : (weight >= 600 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        } catch (Throwable t) {
            return weight >= 600 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
        }
    }

    /** Per-show spoiler hiding: the page's blur(18px) saturate(.6) brightness(.8) + scale 1.12 on an episode still. */
    static void spoiler(android.widget.ImageView iv, boolean on) {
        iv.setScaleX(on ? 1.12f : 1f);
        iv.setScaleY(on ? 1.12f : 1f);
        if (android.os.Build.VERSION.SDK_INT < 31) {
            iv.setColorFilter(on ? 0xB0000000 : 0, android.graphics.PorterDuff.Mode.DARKEN);
            iv.setAlpha(on ? 0.35f : 1f);
            return;
        }
        if (!on) {
            iv.setRenderEffect(null);
            return;
        }
        float px = 18f * iv.getResources().getDisplayMetrics().density;
        android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
        cm.setSaturation(0.6f);
        android.graphics.ColorMatrix br = new android.graphics.ColorMatrix(new float[] {
            0.8f, 0, 0, 0, 0, 0, 0.8f, 0, 0, 0, 0, 0, 0.8f, 0, 0, 0, 0, 0, 1, 0});
        cm.postConcat(br);
        android.graphics.RenderEffect color = android.graphics.RenderEffect.createColorFilterEffect(new android.graphics.ColorMatrixColorFilter(cm));
        iv.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(px, px, color, android.graphics.Shader.TileMode.CLAMP));
    }

    /** Row marker shape on a 24 grid (the same shapes as the page's RowHeaderMark). */
    static Path markerPath(String marker) {
        Path p = new Path();
        p.setFillType(Path.FillType.WINDING);
        switch (marker) {
            case "dot":
                p.addCircle(12, 12, 7, Path.Direction.CW);
                break;
            case "ring":
                p.setFillType(Path.FillType.EVEN_ODD);
                p.addCircle(12, 12, 9, Path.Direction.CW);
                p.addCircle(12, 12, 4.5f, Path.Direction.CW);
                break;
            case "diamond":
                p.moveTo(12, 2); p.lineTo(22, 12); p.lineTo(12, 22); p.lineTo(2, 12); p.close();
                break;
            case "square":
                p.addRoundRect(4, 4, 20, 20, 3, 3, Path.Direction.CW);
                break;
            case "star":
                p.moveTo(12, 2); p.lineTo(14.9f, 8.6f); p.lineTo(22, 9.3f); p.lineTo(16.6f, 14);
                p.lineTo(18.2f, 21); p.lineTo(12, 17.3f); p.lineTo(5.8f, 21); p.lineTo(7.4f, 14);
                p.lineTo(2, 9.3f); p.lineTo(9.1f, 8.6f); p.close();
                break;
            case "chevron":
                p.moveTo(6.5f, 3); p.lineTo(17.5f, 12); p.lineTo(6.5f, 21); p.lineTo(4, 18);
                p.lineTo(11.3f, 12); p.lineTo(4, 6); p.close();
                break;
            case "bolt":
                p.moveTo(14, 2); p.lineTo(4, 14); p.lineTo(11, 14); p.lineTo(9.5f, 22);
                p.lineTo(20, 9.5f); p.lineTo(13, 9.5f); p.close();
                break;
            default:
                p.moveTo(4, 2); p.lineTo(22, 12); p.lineTo(4, 22); p.close();
        }
        return p;
    }

    /** The row marker in the accent colour; null for "none" and "bar" is drawn as a strip. */
    static Drawable markerDrawable(final String marker, final float sizePx) {
        if ("none".equals(marker)) return null;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(accent);
        final boolean bar = "bar".equals(marker);
        final Path path = bar ? null : markerPath(marker);
        paint.setStyle(Paint.Style.FILL_AND_STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        return new Drawable() {
            @Override
            public void draw(Canvas canvas) {
                if (bar) {
                    float w = sizePx * 0.24f;
                    canvas.drawRoundRect(0, 0, w, sizePx, w / 2f, w / 2f, paint);
                    return;
                }
                canvas.save();
                float k = sizePx / 24f;
                canvas.scale(k, k);
                paint.setStrokeWidth(2f);
                canvas.drawPath(path, paint);
                canvas.restore();
            }

            @Override
            public void setAlpha(int alpha) {
                paint.setAlpha(alpha);
            }

            @Override
            public void setColorFilter(ColorFilter cf) {
                paint.setColorFilter(cf);
            }

            @Override
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }

            @Override
            public int getIntrinsicWidth() {
                return Math.round(bar ? sizePx * 0.24f : sizePx);
            }

            @Override
            public int getIntrinsicHeight() {
                return Math.round(sizePx);
            }
        };
    }

    /** The watched tick: a 24 dp accent circle with a dark check, placed by the "tick" corner setting. */
    static final class Tick extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path check = new Path();

        Tick(Context c) {
            super(c);
            check.moveTo(7f, 12.5f);
            check.lineTo(10.5f, 16f);
            check.lineTo(17f, 8.5f);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setStrokeWidth(2.4f);
            stroke.setColor(0xFF09090B);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            fill.setColor(accent);
            float s = Math.min(getWidth(), getHeight());
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, s / 2f, fill);
            canvas.save();
            canvas.scale(getWidth() / 24f, getHeight() / 24f);
            canvas.drawPath(check, stroke);
            canvas.restore();
        }
    }

    /** Add a tick to a poster frame at the chosen corner (6 dp in; above the progress bar when there is one at the bottom). */
    static void addTick(FrameLayout frame, String corner, boolean aboveProgress, float density) {
        Tick tick = new Tick(frame.getContext());
        int s = Math.round(24 * density);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(s, s);
        int inset = Math.round(6 * density);
        int bottom = Math.round((aboveProgress ? 12 : 6) * density);
        boolean top = corner != null && corner.startsWith("top");
        boolean left = corner != null && corner.endsWith("left");
        lp.gravity = (top ? Gravity.TOP : Gravity.BOTTOM) | (left ? Gravity.START : Gravity.END);
        lp.setMargins(left ? inset : 0, top ? inset : 0, left ? 0 : inset, top ? 0 : bottom);
        frame.addView(tick, lp);
    }
}
