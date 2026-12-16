package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * The sign-in screen's backdrop, drawn natively like the original web one: a tilted wall of placeholder poster tiles
 * in four slowly scrolling columns (alternate columns run opposite ways), under a dark scrim that keeps the left-hand
 * copy readable and a soft amber glow behind it. Gradients are built once per tile shape and colour, so a frame is
 * only translated draws; it redraws at ~30 fps and only while it is on screen.
 */
final class AuthWallView extends View {

    private static final int[][] TONES = {
        {0xFF1f3b73, 0xFF0a1022}, {0xFF7a1f3d, 0xFF18060e}, {0xFF0f5c55, 0xFF04141a}, {0xFF9a6414, 0xFF1c1004},
        {0xFF3d2a7a, 0xFF0d0922}, {0xFFa3401a, 0xFF1e0a04}, {0xFF1d5d8a, 0xFF061523}, {0xFF5c1f6e, 0xFF13061a},
        {0xFF2f6b2a, 0xFF08170a}, {0xFF8a1f1f, 0xFF1a0505}, {0xFF22406b, 0xFF070d1c}, {0xFF6b4a12, 0xFF170f03},
    };
    private static final int COLUMNS = 4;
    private static final int TILES = 7;
    private static final long FRAME_MS = 33L;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final long start = SystemClock.uptimeMillis();

    private float builtW = -1f;
    private Shader[] toneShaders;
    private Shader overlay;
    private Shader[] orbShaders;
    private Shader scrimX;
    private Shader scrimY;
    private Shader glow;

    AuthWallView(Context context) {
        super(context);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setColor(Color.argb(23, 255, 255, 255));
    }

    private void build(float w, float h, float tileW, float tileH) {
        builtW = w;
        toneShaders = new Shader[TONES.length];
        // CSS linear-gradient(160deg, light 0%, dark 78%) across the tile.
        double a = Math.toRadians(160);
        float dx = (float) Math.sin(a);
        float dy = (float) -Math.cos(a);
        float len = Math.abs(tileW * dx) + Math.abs(tileH * dy);
        float cx = tileW / 2f;
        float cy = tileH / 2f;
        for (int i = 0; i < TONES.length; i++) {
            toneShaders[i] = new LinearGradient(cx - dx * len / 2f, cy - dy * len / 2f, cx + dx * len / 2f, cy + dy * len / 2f,
                new int[] {TONES[i][0], TONES[i][1], TONES[i][1]}, new float[] {0f, 0.78f, 1f}, Shader.TileMode.CLAMP);
        }
        overlay = new LinearGradient(0, 0, 0, tileH,
            new int[] {Color.argb(26, 255, 255, 255), 0, 0, Color.argb(140, 0, 0, 0)},
            new float[] {0f, 0.3f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        orbShaders = new Shader[TILES * 2];
        float orbR = tileW * 0.23f;
        for (int k = 0; k < TILES * 2; k++) {
            float ox = tileW * (18 + ((k * 37) % 50)) / 100f;
            float oy = tileH * (14 + ((k * 23) % 34)) / 100f;
            orbShaders[k] = new RadialGradient(ox - orbR * 0.3f, oy - orbR * 0.3f, orbR * 1.0f,
                new int[] {Color.argb(71, 255, 255, 255), 0}, new float[] {0f, 0.7f}, Shader.TileMode.CLAMP);
        }
        int base = Color.rgb(6, 7, 11);
        scrimX = new LinearGradient(0, 0, w, 0,
            new int[] {base, base, Color.argb(230, 6, 7, 11), Color.argb(115, 6, 7, 11), Color.argb(51, 6, 7, 11), Color.argb(153, 6, 7, 11)},
            new float[] {0f, 0.28f, 0.40f, 0.60f, 0.78f, 1f}, Shader.TileMode.CLAMP);
        scrimY = new LinearGradient(0, 0, 0, h,
            new int[] {Color.argb(217, 6, 7, 11), 0, 0, Color.argb(242, 6, 7, 11)},
            new float[] {0f, 0.22f, 0.70f, 1f}, Shader.TileMode.CLAMP);
        glow = new RadialGradient(0, 0, 1f, new int[] {NativeTheme.alpha(41, NativeTheme.gold), 0}, new float[] {0f, 0.65f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        if (w < 2 || h < 2) return;
        float u = w / 1920f;
        float wallW = 0.66f * w;
        float wallL = w - wallW + 0.08f * w;
        float top = -0.3f * h;
        float wallH = 1.6f * h;
        float gap = 25f * u;
        float tileW = (wallW - gap * (COLUMNS - 1)) / COLUMNS;
        float tileH = tileW * 1.5f;
        float pitch = tileH + gap;
        float loop = TILES * pitch;
        if (builtW != w) build(w, h, tileW, tileH);

        long now = SystemClock.uptimeMillis() - start;
        c.save();
        c.rotate(-10f, wallL + wallW / 2f, h / 2f);
        for (int col = 0; col < COLUMNS; col++) {
            float x = wallL + col * (tileW + gap);
            long dur = (68L + col * 11L) * 1000L;
            float p = (now % dur) / (float) dur;
            // nth-child(even) columns (2nd, 4th) run downwards.
            float offset = col % 2 == 0 ? -p * loop : -(1f - p) * loop;
            for (int k = 0; k < TILES * 2; k++) {
                float y = top + offset + k * pitch;
                if (y > top + wallH || y + tileH < top) continue;
                int tone = (col * 5 + (k % TILES) * 3) % TONES.length;
                drawTile(c, x, y, tileW, tileH, tone, k, u);
            }
        }
        c.restore();

        // Amber glow behind the copy, then the scrims that darken the left and the top / bottom edges.
        c.save();
        float gl = -0.12f * w;
        float gt = 0.18f * h;
        float gw = 0.62f * w;
        float gh = 0.72f * h;
        c.translate(gl + gw / 2f, gt + gh / 2f);
        c.scale(gw / 2f, gh / 2f);
        fill.setShader(glow);
        c.drawCircle(0, 0, 1f, fill);
        c.restore();
        fill.setShader(scrimX);
        c.drawRect(0, 0, w, h, fill);
        fill.setShader(scrimY);
        c.drawRect(0, 0, w, h, fill);
        fill.setShader(null);

        if (isShown()) postInvalidateDelayed(FRAME_MS);
    }

    private void drawTile(Canvas c, float x, float y, float tw, float th, int tone, int k, float u) {
        float rad = 22f * u;
        c.save();
        c.translate(x, y);
        r.set(0, 0, tw, th);
        fill.setShader(toneShaders[tone]);
        c.drawRoundRect(r, rad, rad, fill);
        c.save();
        c.clipRect(r);
        fill.setShader(orbShaders[k]);
        c.drawRect(r, fill);
        c.restore();
        fill.setShader(overlay);
        c.drawRoundRect(r, rad, rad, fill);
        fill.setShader(null);
        float barH = 11f * u;
        fill.setColor(Color.argb(140, 255, 255, 255));
        r.set(tw * 0.1f, th * 0.84f - barH, tw * 0.72f, th * 0.84f);
        c.drawRoundRect(r, barH / 2f, barH / 2f, fill);
        float subH = 8f * u;
        fill.setColor(Color.argb(64, 255, 255, 255));
        r.set(tw * 0.1f, th * 0.90f - subH, tw * 0.48f, th * 0.90f);
        c.drawRoundRect(r, subH / 2f, subH / 2f, fill);
        fill.setColor(Color.BLACK);
        stroke.setStrokeWidth(Math.max(1f, u));
        r.set(0, 0, tw, th);
        c.drawRoundRect(r, rad, rad, stroke);
        c.restore();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) invalidate();
    }
}
