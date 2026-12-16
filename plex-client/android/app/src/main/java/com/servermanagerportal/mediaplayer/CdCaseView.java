package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.os.SystemClock;
import android.view.View;

/**
 * Music playback, the old way: the album sits in a CD jewel case. The case opens (the front swings back on its
 * hinge) and the disc spins in the tray while the music plays; it winds down when paused.
 * Everything is drawn on one canvas (no layers), and it only animates while something moves.
 */
final class CdCaseView extends View {
    private static final long OPEN_DELAY_MS = 350;
    private static final long OPEN_MS = 1150;
    /** About 33 rpm: one turn every 1.8 s. */
    private static final float SPIN_DEG_PER_MS = 360f / 1800f;
    private static final float LID_OPEN_DEG = -168f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint artPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Camera camera = new Camera();
    private final Matrix matrix = new Matrix();
    private final Matrix shaderMatrix = new Matrix();
    private final RectF rect = new RectF();

    private Bitmap art;
    private BitmapShader artShader;
    /** The artist's picture printed on the disc (falls back to the cover). */
    private Bitmap disc;
    private BitmapShader discShader;
    /** Another of the album's pictures (Plex keeps several), shown on the open sleeve on the left. Else the cover. */
    private Bitmap booklet;
    private BitmapShader bookletShader;
    private long openStart = -1;
    private boolean playing;
    private float spinDeg;
    private float spinSpeed; // 0..1 of full speed
    private long lastFrame;
    /** "cd" (jewel case) or "vinyl" (sleeve and turntable). */
    private boolean vinyl;
    /** The beat pulse around the disc (on unless turned off). */
    private boolean pulse = true;
    private int accent = NativeTheme.accent;

    CdCaseView(Context context) {
        super(context);
        setFocusable(false);
        camera.setLocation(0, 0, -18);
    }

    void setArt(Bitmap bitmap) {
        boolean first = art == null;
        art = bitmap;
        artShader = bitmap == null ? null : new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        // A new album opens its case again; the next track of the same album just keeps spinning.
        if (first) openStart = SystemClock.uptimeMillis() + OPEN_DELAY_MS;
        kick();
    }

    void setStyle(boolean vinylStyle, boolean beatPulse, int accentColor) {
        if (vinyl != vinylStyle && art != null) openStart = SystemClock.uptimeMillis() + OPEN_DELAY_MS;
        vinyl = vinylStyle;
        pulse = beatPulse;
        accent = accentColor;
        kick();
    }

    void setBookletArt(Bitmap bitmap) {
        booklet = bitmap;
        bookletShader = bitmap == null ? null : new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        invalidate();
    }

    void setDiscArt(Bitmap bitmap) {
        disc = bitmap;
        discShader = bitmap == null ? null : new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        invalidate();
    }

    void reset() {
        art = null;
        artShader = null;
        disc = null;
        discShader = null;
        booklet = null;
        bookletShader = null;
        openStart = -1;
        spinDeg = 0f;
        spinSpeed = 0f;
        invalidate();
    }

    void setPlaying(boolean on) {
        if (playing == on) return;
        playing = on;
        kick();
    }

    private void kick() {
        lastFrame = 0;
        postInvalidateOnAnimation();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private static float ease(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t < 0.5f ? 4f * t * t * t : 1f - (float) Math.pow(-2f * t + 2f, 3) / 2f;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (art == null || artShader == null) return;
        long now = SystemClock.uptimeMillis();
        long dt = lastFrame == 0 ? 16 : Math.min(64, now - lastFrame);
        lastFrame = now;

        float open = openStart < 0 ? 0f : ease((now - openStart) / (float) OPEN_MS);
        boolean opening = openStart >= 0 && open < 1f;

        // The disc only turns once the case is open; it spins up and winds down instead of snapping.
        float target = playing && open > 0.85f ? 1f : 0f;
        spinSpeed += (target - spinSpeed) * Math.min(1f, dt / 380f);
        if (Math.abs(target - spinSpeed) < 0.002f) spinSpeed = target;
        spinDeg = (spinDeg + spinSpeed * SPIN_DEG_PER_MS * dt) % 360f;

        float w = getWidth();
        float h = getHeight();
        float s = Math.min(h * 0.86f, w * 0.42f); // case size
        float cy = h / 2f;
        // Closed, the case sits in the middle; open, the lid (left) and the tray (right) share the middle.
        float hinge = w / 2f - s / 2f + (s / 2f) * open;
        float top = cy - s / 2f;
        float r = s * 0.025f;

        // Soft shadow under everything.
        paint.setShader(new RadialGradient(hinge + s * (open - 0.5f) * 0f + s / 2f * (1f - open), cy + s * 0.52f,
            s * (0.9f + open * 0.6f), Color.argb(120, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        rect.set(hinge - s * open - s * 0.2f, cy + s * 0.3f, hinge + s * 1.2f, cy + s * 0.72f);
        c.drawOval(rect, paint);
        paint.setShader(null);

        if (vinyl) {
            drawTurntable(c, hinge, top, s, r, open, now);
        } else {
            drawTray(c, hinge, top, s, r);
            drawPulse(c, hinge + s / 2f, cy, s * 0.46f, now);
            drawDisc(c, hinge + s / 2f, cy, s);
            drawLid(c, hinge, top, s, r, LID_OPEN_DEG * open);
        }

        if (opening || spinSpeed > 0f || target > 0f) postInvalidateOnAnimation();
        else if (openStart >= 0 && now < openStart) postInvalidateDelayed(openStart - now);
    }

    /**
     * The beat pulse: soft accent rings that swell out from the disc's edge to a made-up beat (about 112 bpm, with a
     * lighter off-beat), only while the music plays. Purely visual: no audio is read.
     */
    private void drawPulse(Canvas c, float cx, float cy, float rad, long now) {
        if (!pulse || spinSpeed <= 0.02f) return;
        float beat = 60000f / 112f;
        float phase = (now % (long) beat) / beat;
        float off = ((now + (long) (beat / 2)) % (long) beat) / beat;
        paint.setStyle(Paint.Style.STROKE);
        for (int k = 0; k < 2; k++) {
            float p = k == 0 ? phase : off;
            float strength = (k == 0 ? 1f : 0.45f) * spinSpeed;
            float grow = 1f - (1f - p) * (1f - p);
            paint.setStrokeWidth(dp(3f) * (1f - p) + dp(0.5f));
            int a = Math.round(150 * (1f - p) * strength);
            paint.setColor((accent & 0x00FFFFFF) | (a << 24));
            c.drawCircle(cx, cy, rad * (1.01f + 0.09f * grow), paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    /**
     * Vinyl: the sleeve (the cover) on the left and a turntable on the right. The record slides out of the sleeve onto
     * the platter, the tonearm swings in, and the record turns while it plays.
     */
    private void drawTurntable(Canvas c, float hinge, float y, float s, float r, float open, long now) {
        float cy = y + s / 2f;
        float deckL = hinge;
        rect.set(deckL, y, deckL + s, y + s);
        paint.setShader(new LinearGradient(deckL, y, deckL + s, y + s, 0xFF2E2620, 0xFF16120F, Shader.TileMode.CLAMP));
        c.drawRoundRect(rect, r * 2, r * 2, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.5f));
        paint.setColor(Color.argb(60, 255, 255, 255));
        c.drawRoundRect(rect, r * 2, r * 2, paint);
        paint.setStyle(Paint.Style.FILL);
        float pcx = deckL + s * 0.44f;
        paint.setColor(0xFF0E0E10);
        c.drawCircle(pcx, cy, s * 0.43f, paint);
        paint.setColor(Color.argb(50, 255, 255, 255));
        paint.setStyle(Paint.Style.STROKE);
        c.drawCircle(pcx, cy, s * 0.43f, paint);
        paint.setStyle(Paint.Style.FILL);

        // The record slides from the sleeve (left) to the platter as the deck opens.
        float slide = Math.min(1f, open / 0.75f);
        float sleeveCx = hinge - s / 2f;
        float rcx = sleeveCx + (pcx - sleeveCx) * slide;
        float rad = s * 0.41f;
        drawPulse(c, rcx, cy, rad, now);
        drawRecord(c, rcx, cy, rad);

        // Sleeve, on top of the record until it is out.
        rect.set(hinge - s, y, hinge, y + s);
        // The sleeve shows another of the album's pictures once the record is out (the cover while it slides).
        Bitmap face = booklet != null && open >= 1f ? booklet : art;
        BitmapShader faceShader = booklet != null && open >= 1f ? bookletShader : artShader;
        float scale = s / Math.min(face.getWidth(), face.getHeight());
        shaderMatrix.reset();
        shaderMatrix.setScale(scale, scale);
        shaderMatrix.postTranslate(hinge - s + (s - face.getWidth() * scale) / 2f, y + (s - face.getHeight() * scale) / 2f);
        faceShader.setLocalMatrix(shaderMatrix);
        artPaint.setShader(faceShader);
        c.drawRoundRect(rect, r, r, artPaint);
        artPaint.setShader(null);
        paint.setShader(new LinearGradient(hinge - s, y, hinge, y + s,
            new int[]{Color.argb(50, 255, 255, 255), Color.TRANSPARENT, Color.argb(40, 0, 0, 0)},
            new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(rect, r, r, paint);
        paint.setShader(null);

        // Tonearm: pivot at the deck's top right; swings onto the record once it is on the platter.
        float armIn = Math.max(0f, Math.min(1f, (open - 0.75f) / 0.25f)) * (playing ? 1f : 0.55f);
        float px = deckL + s * 0.88f;
        float py = y + s * 0.14f;
        paint.setColor(0xFF9DA3AB);
        c.drawCircle(px, py, s * 0.045f, paint);
        paint.setColor(0xFF2A2D33);
        c.drawCircle(px, py, s * 0.022f, paint);
        c.save();
        c.rotate(-8f + 30f * armIn, px, py);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(s * 0.018f);
        paint.setColor(0xFFC9CED6);
        c.drawLine(px, py, px - s * 0.06f, py + s * 0.62f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF1B1D21);
        rect.set(px - s * 0.095f, py + s * 0.6f, px - s * 0.03f, py + s * 0.69f);
        c.drawRoundRect(rect, s * 0.01f, s * 0.01f, paint);
        c.restore();
    }

    /** A black record: fine grooves, light catching the vinyl, and the centre label (artist picture or cover). */
    private void drawRecord(Canvas c, float cx, float cy, float rad) {
        paint.setColor(0xFF0A0A0B);
        c.drawCircle(cx, cy, rad, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(0.6f));
        for (int i = 0; i < 14; i++) {
            float gr = rad * (0.42f + 0.56f * i / 13f);
            paint.setColor(Color.argb(i % 3 == 0 ? 34 : 18, 255, 255, 255));
            c.drawCircle(cx, cy, gr, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new SweepGradient(cx, cy,
            new int[]{Color.TRANSPARENT, Color.argb(46, 255, 255, 255), Color.TRANSPARENT, Color.TRANSPARENT,
                Color.argb(36, 255, 255, 255), Color.TRANSPARENT},
            new float[]{0f, 0.12f, 0.24f, 0.5f, 0.62f, 0.74f}));
        c.drawCircle(cx, cy, rad, paint);
        paint.setShader(null);
        Bitmap print = disc != null ? disc : art;
        BitmapShader printShader = disc != null ? discShader : artShader;
        float lr = rad * 0.36f;
        c.save();
        c.rotate(spinDeg, cx, cy);
        float scale = (lr * 2f) / Math.min(print.getWidth(), print.getHeight());
        shaderMatrix.reset();
        shaderMatrix.setScale(scale, scale);
        shaderMatrix.postTranslate(cx - print.getWidth() * scale / 2f, cy - print.getHeight() * scale / 2f);
        printShader.setLocalMatrix(shaderMatrix);
        discPaint.setShader(printShader);
        c.drawCircle(cx, cy, lr, discPaint);
        discPaint.setShader(null);
        c.restore();
        paint.setColor(0xFFD9DCE0);
        c.drawCircle(cx, cy, rad * 0.025f, paint);
    }

    /** The tray: dark plastic with the clear outer case edge, a hinge spine and the hub the disc sits on. */
    private void drawTray(Canvas c, float x, float y, float s, float r) {
        rect.set(x, y, x + s, y + s);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(x, y, x + s, y + s, 0xFF23262C, 0xFF121418, Shader.TileMode.CLAMP));
        c.drawRoundRect(rect, r, r, paint);
        paint.setShader(null);
        // Clear plastic rim.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.5f));
        paint.setColor(Color.argb(70, 255, 255, 255));
        c.drawRoundRect(rect, r, r, paint);
        // Inner well.
        float inset = s * 0.045f;
        rect.set(x + inset, y + inset, x + s - inset, y + s - inset);
        paint.setColor(Color.argb(40, 255, 255, 255));
        paint.setStrokeWidth(dp(1f));
        c.drawRoundRect(rect, r, r, paint);
        paint.setStyle(Paint.Style.FILL);
        // Hub: a ring of little teeth.
        float cx = x + s / 2f;
        float cy = y + s / 2f;
        paint.setColor(0xFF0B0C0F);
        c.drawCircle(cx, cy, s * 0.1f, paint);
        paint.setColor(Color.argb(90, 255, 255, 255));
        for (int i = 0; i < 12; i++) {
            double a = Math.PI * 2 * i / 12.0;
            c.drawCircle(cx + (float) Math.cos(a) * s * 0.07f, cy + (float) Math.sin(a) * s * 0.07f, s * 0.008f, paint);
        }
    }

    /** The disc: a printed CD (the album art), the clear centre ring and hole, and a rainbow sheen that stays put. */
    private void drawDisc(Canvas c, float cx, float cy, float s) {
        float rad = s * 0.46f;
        // Silver base under the print (shows at the clear ring).
        paint.setShader(new RadialGradient(cx, cy, rad, new int[]{0xFFE9ECEF, 0xFFB9BEC4, 0xFFDADDE1},
            new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, rad, paint);
        paint.setShader(null);

        // The printed label turns with the disc.
        c.save();
        c.rotate(spinDeg, cx, cy);
        Bitmap print = disc != null ? disc : art;
        BitmapShader printShader = disc != null ? discShader : artShader;
        float scale = (rad * 2f) / Math.min(print.getWidth(), print.getHeight());
        shaderMatrix.reset();
        shaderMatrix.setScale(scale, scale);
        // A portrait artist photo: keep the face (upper part) on the disc rather than the middle.
        float offY = print.getHeight() > print.getWidth() ? (print.getHeight() * scale - rad * 2f) * 0.3f : 0f;
        shaderMatrix.postTranslate(cx - print.getWidth() * scale / 2f, cy - print.getHeight() * scale / 2f + offY);
        printShader.setLocalMatrix(shaderMatrix);
        discPaint.setShader(printShader);
        c.drawCircle(cx, cy, rad * 0.985f, discPaint);
        discPaint.setShader(null);
        c.restore();

        // Clear plastic centre ring, then the hole showing the hub.
        paint.setColor(Color.argb(150, 210, 214, 220));
        c.drawCircle(cx, cy, rad * 0.33f, paint);
        paint.setColor(Color.argb(110, 255, 255, 255));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        c.drawCircle(cx, cy, rad * 0.33f, paint);
        c.drawCircle(cx, cy, rad * 0.985f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF0B0C0F);
        c.drawCircle(cx, cy, rad * 0.12f, paint);

        // Rainbow sheen (light catching the disc): fixed while the disc turns under it.
        paint.setShader(new SweepGradient(cx, cy,
            new int[]{Color.TRANSPARENT, 0x22FF4FD8, 0x3355E7FF, 0x22FFF35C, Color.TRANSPARENT, Color.TRANSPARENT,
                0x2255E7FF, 0x22FF4FD8, Color.TRANSPARENT},
            null));
        c.drawCircle(cx, cy, rad * 0.985f, paint);
        paint.setShader(new LinearGradient(cx - rad, cy - rad, cx + rad, cy + rad,
            new int[]{Color.argb(70, 255, 255, 255), Color.TRANSPARENT, Color.argb(30, 255, 255, 255)},
            new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, rad * 0.985f, paint);
        paint.setShader(null);
    }

    /** The front of the case, swinging back on its hinge: the cover behind clear plastic in front, smoked plastic behind. */
    private void drawLid(Canvas c, float hinge, float y, float s, float r, float angle) {
        camera.save();
        camera.rotateY(angle);
        camera.getMatrix(matrix);
        camera.restore();
        float cy = y + s / 2f;
        matrix.preTranslate(-hinge, -cy);
        matrix.postTranslate(hinge, cy);
        boolean front = Math.cos(Math.toRadians(angle)) >= 0;

        c.save();
        c.concat(matrix);
        rect.set(hinge, y, hinge + s, y + s);
        if (front) {
            // Cover art behind the clear front.
            float scale = s / Math.min(art.getWidth(), art.getHeight());
            shaderMatrix.reset();
            shaderMatrix.setScale(scale, scale);
            shaderMatrix.postTranslate(hinge + (s - art.getWidth() * scale) / 2f, y + (s - art.getHeight() * scale) / 2f);
            artShader.setLocalMatrix(shaderMatrix);
            artPaint.setShader(artShader);
            c.drawRoundRect(rect, r, r, artPaint);
            artPaint.setShader(null);
            // Gloss across the plastic.
            paint.setShader(new LinearGradient(hinge, y, hinge + s, y + s,
                new int[]{Color.argb(70, 255, 255, 255), Color.argb(8, 255, 255, 255), Color.TRANSPARENT, Color.argb(26, 255, 255, 255)},
                new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
        } else {
            // The inside of the lid: the booklet (another of the album's pictures when Plex has one, else the cover;
            // drawn mirrored so it reads the right way round once the lid has flipped) behind the clear plastic.
            Bitmap leaf = booklet != null ? booklet : art;
            BitmapShader leafShader = booklet != null ? bookletShader : artShader;
            float scale = s / Math.min(leaf.getWidth(), leaf.getHeight());
            shaderMatrix.reset();
            shaderMatrix.setScale(-scale, scale);
            shaderMatrix.postTranslate(hinge + s - (s - leaf.getWidth() * scale) / 2f, y + (s - leaf.getHeight() * scale) / 2f);
            leafShader.setLocalMatrix(shaderMatrix);
            artPaint.setShader(leafShader);
            c.drawRoundRect(rect, r, r, artPaint);
            artPaint.setShader(null);
            paint.setShader(new LinearGradient(hinge + s, y, hinge, y + s,
                new int[]{Color.argb(60, 255, 255, 255), Color.argb(30, 0, 0, 0), Color.argb(70, 0, 0, 0)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
            paint.setColor(Color.argb(60, 255, 255, 255));
            float tab = s * 0.06f;
            c.drawRect(hinge + s - tab * 0.6f, y + s * 0.2f, hinge + s - tab * 0.2f, y + s * 0.34f, paint);
            c.drawRect(hinge + s - tab * 0.6f, y + s * 0.66f, hinge + s - tab * 0.2f, y + s * 0.8f, paint);
        }
        // Clear rim and the hinge spine.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.5f));
        paint.setColor(Color.argb(90, 255, 255, 255));
        c.drawRoundRect(rect, r, r, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(front ? 60 : 40, 255, 255, 255));
        c.drawRect(hinge, y, hinge + s * 0.03f, y + s, paint);
        c.restore();
    }
}
