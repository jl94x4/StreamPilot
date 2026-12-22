package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;

import com.servermanagerportal.mediaplayer.data.PlexProfile;
import com.servermanagerportal.mediaplayer.data.Strings;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The profile page, laid out as the Plex app's (1920 x 1080 design pixels): picture, name, followers and watch counts, then
 * My Watch History and My Ratings &amp; Reviews. OK opens a title, Left at the start opens the side menu, Back closes it.
 */
final class NativeProfileView extends View {
    interface Listener {
        void close(boolean toMenu);
        void switchUser();
        void openTitle(PlexProfile.Title title);
    }

    private static final float LEFT = 127f, GAP = 32f;
    private static final float H_W = 512f, H_H = 288f, R_W = 560f, R_H = 300f;
    private static final float H_TOP = 608f, R_TOP = 1086f;

    private final Strings strings;
    private final Listener listener;
    private final NativeHomeImages images;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Map<String, ImageView> pictures = new HashMap<>();

    private PlexProfile.Page page;
    private boolean plexPass, failed;
    private int row; // 0 the button, 1 history, 2 ratings
    private final int[] col = new int[3];
    private float scroll;
    private int tint = Color.rgb(90, 36, 10);

    NativeProfileView(Context context, Strings strings, Listener listener) {
        super(context);
        this.strings = strings;
        this.listener = listener;
        this.images = new NativeHomeImages(context.getApplicationContext());
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(true);
    }

    void show(PlexProfile.Page p, boolean pass) {
        page = p;
        plexPass = pass;
        failed = p == null;
        invalidate();
    }

    void failed() {
        failed = true;
        invalidate();
    }

    void refreshPictures() {
        invalidate();
    }

    private String t(String key) {
        return strings.t("mediaPlayerPage." + key, java.util.Collections.emptyMap());
    }

    /** The picture at [url], or null while it loads (the page draws again when it arrives). */
    private Bitmap picture(String url, int w, int h) {
        if (url == null || url.isEmpty()) return null;
        ImageView holder = pictures.get(url);
        if (holder == null) {
            holder = new ImageView(getContext()) {
                @Override
                public void setImageBitmap(Bitmap bm) {
                    super.setImageBitmap(bm);
                    NativeProfileView.this.invalidate();
                }
            };
            pictures.put(url, holder);
            images.load(url, holder, w, h);
        }
        android.graphics.drawable.Drawable d = holder.getDrawable();
        return d instanceof android.graphics.drawable.BitmapDrawable ? ((android.graphics.drawable.BitmapDrawable) d).getBitmap() : null;
    }

    private void cover(Canvas c, Bitmap bm, RectF to, float radius) {
        if (bm == null) {
            paint.setColor(Color.argb(40, 255, 255, 255));
            c.drawRoundRect(to, radius, radius, paint);
            return;
        }
        BitmapShader shader = new BitmapShader(bm, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        float s = Math.max(to.width() / bm.getWidth(), to.height() / bm.getHeight());
        Matrix m = new Matrix();
        m.setScale(s, s);
        m.postTranslate(to.left + (to.width() - bm.getWidth() * s) / 2f, to.top + (to.height() - bm.getHeight() * s) / 2f);
        shader.setLocalMatrix(m);
        paint.setColor(Color.WHITE);
        paint.setShader(shader);
        c.drawRoundRect(to, radius, radius, paint);
        paint.setShader(null);
    }

    private float write(Canvas c, String s, float x, float baseline, float size, int weight, int color) {
        text.setTypeface(NativeFonts.face(getContext(), weight));
        text.setTextSize(size);
        text.setColor(color);
        c.drawText(s, x, baseline, text);
        return text.measureText(s);
    }

    private float width(String s, float size, int weight) {
        text.setTypeface(NativeFonts.face(getContext(), weight));
        text.setTextSize(size);
        return text.measureText(s);
    }

    private String fit(String s, float size, int weight, float max) {
        width(s, size, weight);
        return TextUtils.ellipsize(s, text, max, TextUtils.TruncateAt.END).toString();
    }

    private void box(Canvas c, float l, float t, float w, float h, float radius, int color) {
        paint.setColor(color);
        c.drawRoundRect(new RectF(l, t, l + w, t + h), radius, radius, paint);
    }

    private void ring(Canvas c, RectF r, float radius) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(4f);
        paint.setColor(Color.WHITE);
        c.drawRoundRect(new RectF(r.left - 6, r.top - 6, r.right + 6, r.bottom + 6), radius + 6, radius + 6, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private static int darker(int color, float by) {
        return Color.rgb((int) (Color.red(color) * by), (int) (Color.green(color) * by), (int) (Color.blue(color) * by));
    }

    /** The page takes its colour from the profile picture, as Plex's does. */
    private void takeTint(Bitmap avatar) {
        Bitmap one = Bitmap.createScaledBitmap(avatar, 8, 8, true);
        float[] hsv = new float[3];
        float best = -1f;
        for (int x = 0; x < 8; x++) {
            for (int y = 0; y < 8; y++) {
                Color.colorToHSV(one.getPixel(x, y), hsv);
                float score = hsv[1] * hsv[2];
                if (score > best) {
                    best = score;
                    tint = Color.HSVToColor(new float[]{hsv[0], Math.min(0.85f, hsv[1]), 0.36f});
                }
            }
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float k = getWidth() / 1920f;
        c.save();
        c.scale(k, k);
        float h = getHeight() / k;
        Bitmap avatar = page == null ? null : picture(page.getAvatar(), 368, 368);
        if (avatar != null) takeTint(avatar);
        paint.setShader(new LinearGradient(0, h, 1920, 0, new int[]{darker(tint, 0.85f), darker(tint, 0.55f), tint}, null, Shader.TileMode.CLAMP));
        paint.setColor(Color.WHITE);
        c.drawRect(0, 0, 1920, h, paint);
        paint.setShader(null);
        if (page == null) {
            write(c, t(failed ? "profileUnavailable" : "profileLoading"), LEFT, 200, 32, 500, Color.WHITE);
            c.restore();
            return;
        }
        clock(c);
        c.translate(0, -scroll);
        header(c, avatar);
        history(c);
        reviews(c);
        c.restore();
    }

    private void clock(Canvas c) {
        String now = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date());
        float w = width(now, 23, 500) + 32;
        box(c, 1823 - w, 40, w, 48, 24, Color.argb(60, 0, 0, 0));
        write(c, now, 1823 - w + 16, 72, 23, 500, Color.argb(225, 255, 255, 255));
        postInvalidateDelayed(20_000);
    }

    /** The "watched" eye in front of the counts. */
    private void eye(Canvas c, float cx, float cy) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3f);
        paint.setColor(Color.WHITE);
        Path p = new Path();
        p.moveTo(cx - 15, cy);
        p.quadTo(cx, cy - 18, cx + 15, cy);
        p.quadTo(cx, cy + 18, cx - 15, cy);
        c.drawPath(p, paint);
        paint.setStyle(Paint.Style.FILL);
        c.drawCircle(cx, cy, 4.5f, paint);
    }

    private void header(Canvas c, Bitmap avatar) {
        cover(c, avatar, new RectF(LEFT, 128, LEFT + 368, 496), 16);
        float x = 527;
        write(c, fit(page.getName(), 46, 700, 1200), x, 175, 46, 700, Color.WHITE);
        write(c, page.getUsername(), x, 220, 32, 600, Color.argb(215, 255, 255, 255));
        if (plexPass) {
            float w = width("Plex Pass", 20, 600);
            box(c, x, 230, w + 26, 32, 6, Color.rgb(235, 175, 30));
            write(c, "Plex Pass", x + 13, 253, 20, 600, Color.rgb(30, 22, 0));
        }
        float px = x;
        if (page.getFollowing() != null) px = pill(c, px, new String[]{String.valueOf(page.getFollowing())}, new String[]{t("profileFollowing")}, false) + 16;
        if (page.getFollowers() != null) px = pill(c, px, new String[]{String.valueOf(page.getFollowers())}, new String[]{t("profileFollowers")}, false) + 48;
        if (!page.getMovies().isEmpty()) {
            pill(c, px, new String[]{page.getMovies(), page.getShows(), page.getEpisodes()},
                    new String[]{t("profileMovies"), t("profileShows"), t("profileEpisodes")}, true);
        }
        if (!page.getJoined().isEmpty()) {
            write(c, strings.t("mediaPlayerPage.profileJoined", java.util.Collections.singletonMap("year", (Object) page.getJoined())), x, 392, 22, 500, Color.argb(225, 255, 255, 255));
        }
        String label = strings.t("mediaPlayerPage.switchUser", java.util.Collections.emptyMap());
        float w = width(label, 25, 500) + 52;
        boolean on = row == 0;
        box(c, x, 430, w, 66, 33, on ? Color.WHITE : Color.argb(36, 255, 255, 255));
        write(c, label, x + 26, 472, 25, 500, on ? Color.BLACK : Color.WHITE);
    }

    /** A row of "number word" pairs in one pill; returns its right edge. */
    private float pill(Canvas c, float x, String[] numbers, String[] words, boolean watched) {
        float lead = watched ? 48 : 0;
        float w = 24 + lead;
        for (int i = 0; i < numbers.length; i++) w += width(numbers[i], 27, 700) + 6 + width(words[i], 21, 500) + (i > 0 ? 18 : 0);
        w += 24;
        box(c, x, 276, w, 64, 32, Color.argb(30, 255, 255, 255));
        if (watched) eye(c, x + 40, 308);
        float at = x + 24 + lead;
        for (int i = 0; i < numbers.length; i++) {
            if (i > 0) at += 18;
            at += write(c, numbers[i], at, 318, 27, 700, Color.WHITE) + 6;
            at += write(c, words[i], at, 318, 21, 500, Color.argb(175, 255, 255, 255));
        }
        return x + w;
    }

    private float rowScroll(int index, float cardW, int count) {
        float max = Math.max(0, LEFT + count * (cardW + GAP) - GAP + 60 - 1920);
        return Math.min(max, index * (cardW + GAP));
    }

    private void history(Canvas c) {
        List<PlexProfile.Title> list = page.getHistory();
        if (list.isEmpty()) return;
        write(c, t("profileHistory"), LEFT, 580, 34, 700, Color.WHITE);
        float dx = rowScroll(col[1], H_W, list.size());
        for (int i = 0; i < list.size(); i++) {
            float x = LEFT + i * (H_W + GAP) - dx;
            if (x > 1920 || x + H_W < 0) continue;
            PlexProfile.Title item = list.get(i);
            RectF r = new RectF(x, H_TOP, x + H_W, H_TOP + H_H);
            cover(c, picture(item.getPicture(), (int) H_W, (int) H_H), r, 14);
            String name = fit(item.getName(), 24, 500, H_W);
            write(c, name, x + (H_W - width(name, 24, 500)) / 2f, H_TOP + H_H + 37, 24, 500, Color.WHITE);
            String sub = item.getDetail();
            if (!sub.isEmpty()) write(c, sub, x + (H_W - width(sub, 19, 500)) / 2f, H_TOP + H_H + 63, 19, 500, Color.argb(150, 255, 255, 255));
            if (row == 1 && col[1] == i) ring(c, r, 14);
        }
    }

    private void reviews(Canvas c) {
        List<PlexProfile.Review> list = page.getReviews();
        if (list.isEmpty()) return;
        write(c, t("profileReviews"), LEFT, R_TOP - 30, 34, 700, Color.WHITE);
        float dx = rowScroll(col[2], R_W, list.size());
        for (int i = 0; i < list.size(); i++) {
            float x = LEFT + i * (R_W + GAP) - dx;
            if (x > 1920 || x + R_W < 0) continue;
            PlexProfile.Review review = list.get(i);
            RectF r = new RectF(x, R_TOP, x + R_W, R_TOP + R_H);
            box(c, x, R_TOP, R_W, R_H, 16, Color.argb(34, 255, 255, 255));
            cover(c, picture(review.getTitle().getPoster(), 174, 261), new RectF(x + 20, R_TOP + 20, x + 194, R_TOP + 281), 10);
            float tx = x + 218, room = R_W - 238;
            write(c, fit(review.getTitle().getName(), 26, 600, room), tx, R_TOP + 52, 26, 600, Color.WHITE);
            stars(c, tx, R_TOP + 86, review.getStars());
            write(c, date(review.getDate()), tx, R_TOP + 132, 19, 500, Color.argb(150, 255, 255, 255));
            if (!review.getText().isEmpty()) {
                text.setTypeface(NativeFonts.face(getContext(), 400));
                text.setTextSize(20);
                text.setColor(Color.argb(215, 255, 255, 255));
                StaticLayout lines = StaticLayout.Builder.obtain(review.getText(), 0, review.getText().length(), text, (int) room)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setEllipsize(TextUtils.TruncateAt.END).setMaxLines(4).build();
                c.save();
                c.translate(tx, R_TOP + 154);
                lines.draw(c);
                c.restore();
            }
            if (row == 2 && col[2] == i) ring(c, r, 16);
        }
    }

    private static String date(String iso) {
        try {
            java.util.Date d = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(iso);
            return d == null ? "" : java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(d);
        } catch (java.text.ParseException e) {
            return "";
        }
    }

    private void stars(Canvas c, float x, float y, float value) {
        for (int i = 0; i < 5; i++) {
            Path star = new Path();
            float cx = x + 13 + i * 32, cy = y;
            for (int p = 0; p < 10; p++) {
                double a = -Math.PI / 2 + p * Math.PI / 5;
                float radius = p % 2 == 0 ? 14f : 6.2f;
                float sx = cx + (float) Math.cos(a) * radius, sy = cy + (float) Math.sin(a) * radius;
                if (p == 0) star.moveTo(sx, sy);
                else star.lineTo(sx, sy);
            }
            star.close();
            paint.setColor(Color.argb(60, 255, 255, 255));
            c.drawPath(star, paint);
            float filled = Math.max(0f, Math.min(1f, value - i));
            if (filled > 0f) {
                c.save();
                c.clipRect(cx - 14, cy - 15, cx - 14 + 28 * filled, cy + 15);
                paint.setColor(Color.rgb(246, 188, 40));
                c.drawPath(star, paint);
                c.restore();
            }
        }
    }

    private int count(int r) {
        if (page == null) return 0;
        return r == 0 ? 1 : r == 1 ? page.getHistory().size() : page.getReviews().size();
    }

    private void move(int to) {
        int step = to > row ? 1 : -1;
        for (int r = row + step; r >= 0 && r <= 2; r += step) {
            if (count(r) > 0) {
                row = r;
                scroll = r == 2 ? R_TOP - 620 : 0;
                invalidate();
                return;
            }
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) move(row + 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) move(row - 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down && col[row] < count(row) - 1) {
                    col[row]++;
                    invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (down && col[row] > 0) {
                    col[row]--;
                    invalidate();
                } else if (down && event.getRepeatCount() == 0) {
                    listener.close(true);
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                // on the release, so the key-up does not reach what opens
                if (!down && page != null) {
                    if (row == 0) listener.switchUser();
                    else if (col[row] < count(row)) listener.openTitle(row == 1 ? page.getHistory().get(col[1]) : page.getReviews().get(col[2]).getTitle());
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                if (!down) NativeProfile.backIfOpen();
                return true;
            default:
                return super.dispatchKeyEvent(event);
        }
    }
}
