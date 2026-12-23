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
 * My Watch History, My Ratings &amp; Reviews, My Watchlist and Following. OK opens a title, Left at the start opens the side menu, Back closes it.
 */
final class NativeProfileView extends View {
    interface Listener {
        void openMenu();
        void switchUser();
        void openTitle(PlexProfile.Title title);
    }

    private static final float LEFT = 127f, GAP = 32f;
    private static final float H_W = 512f, H_H = 288f, R_W = 522f, R_H = 272f, R_GAP = 30f, W_W = 240f, W_H = 360f, F_D = 240f;
    private static final float H_TOP = 608f, R_TOP = 1076f, W_TOP = 1476f, F_TOP = 2016f;
    private static final int ROWS = 5;

    private final Strings strings;
    private final Listener listener;
    private final NativeHomeImages images;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Map<String, ImageView> pictures = new HashMap<>();

    private PlexProfile.Page page;
    private boolean plexPass, failed;
    private int row; // 0 the button, 1 history, 2 ratings, 3 watchlist, 4 following
    private final int[] col = new int[ROWS];
    private float scroll, scrollTo;
    private float shift, shiftTo;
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

    /** The side menu opening or closing moves the page right or back. */
    void shift(float px) {
        shiftTo = px;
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
        cover(c, bm, to, radius, 1f);
    }

    /** As above, the picture enlarged [zoom] times about the middle. */
    private void cover(Canvas c, Bitmap bm, RectF to, float radius, float zoom) {
        if (bm == null) {
            paint.setColor(Color.argb(40, 255, 255, 255));
            c.drawRoundRect(to, radius, radius, paint);
            return;
        }
        BitmapShader shader = new BitmapShader(bm, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        float s = Math.max(to.width() / bm.getWidth(), to.height() / bm.getHeight()) * zoom;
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

    /** The corner Settings, Appearance gives posters (as Home's: 0, 2 or 4 layout units, 2 design pixels each). */
    private static float corner() {
        return NativeHomeView.radiusDp * 2f;
    }

    /** The focus ring as thick as the library cards' one (Home's shows about as much), in the saved thickness and accent. */
    private void ring(Canvas c, RectF r, float radius) {
        float stroke = 3f * NativeHomeView.ringScale + 1f;
        float inset = stroke / 2f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(NativeHomeView.ringColor != 0 ? NativeHomeView.ringColor : Color.rgb(245, 245, 245));
        c.drawRoundRect(new RectF(r.left - inset, r.top - inset, r.right + inset, r.bottom + inset), radius + inset, radius + inset, paint);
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
        Bitmap avatar = page == null ? null : picture(PlexProfile.sharpAvatar(page.getAvatar()), 368, 368);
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
        if (Math.abs(shiftTo - shift) > 1f) {
            shift += (shiftTo - shift) * 0.35f;
            postInvalidateOnAnimation();
        } else {
            shift = shiftTo;
        }
        if (Math.abs(scrollTo - scroll) > 1f) {
            scroll += (scrollTo - scroll) * 0.3f;
            postInvalidateOnAnimation();
        } else {
            scroll = scrollTo;
        }
        c.translate(shift, -scroll);
        header(c, avatar);
        // cards scrolled along a row stop short of the side menu (room left for the focus ring)
        c.clipRect(LEFT - 14, scroll, 1920, scroll + 1920);
        history(c);
        reviews(c);
        watchlist(c);
        follows(c);
        c.restore();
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

    /** The calendar with a star in front of "Joined". */
    private void joinedIcon(Canvas c, float x, float y) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.4f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(Color.argb(225, 255, 255, 255));
        Path p = new Path();
        p.moveTo(x + 7, y + 22);
        p.lineTo(x + 3, y + 22);
        p.quadTo(x + 1, y + 22, x + 1, y + 20);
        p.lineTo(x + 1, y + 5);
        p.quadTo(x + 1, y + 3, x + 3, y + 3);
        p.lineTo(x + 17, y + 3);
        p.quadTo(x + 19, y + 3, x + 19, y + 5);
        p.lineTo(x + 19, y + 8);
        c.drawPath(p, paint);
        c.drawLine(x + 6, y, x + 6, y + 6, paint);
        c.drawLine(x + 14, y, x + 14, y + 6, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeCap(Paint.Cap.BUTT);
        c.drawPath(star(x + 15, y + 17, 8f, 3.6f), paint);
    }

    private static Path star(float cx, float cy, float outer, float inner) {
        Path star = new Path();
        for (int p = 0; p < 10; p++) {
            double a = -Math.PI / 2 + p * Math.PI / 5;
            float radius = p % 2 == 0 ? outer : inner;
            float sx = cx + (float) Math.cos(a) * radius, sy = cy + (float) Math.sin(a) * radius;
            if (p == 0) star.moveTo(sx, sy);
            else star.lineTo(sx, sy);
        }
        star.close();
        return star;
    }

    private void header(Canvas c, Bitmap avatar) {
        // round, and in a touch: a picture that is itself a round badge on black leaves no black rim
        cover(c, avatar, new RectF(LEFT, 128, LEFT + 368, 496), 184, 1.035f);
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
            joinedIcon(c, x, 372);
            write(c, strings.t("mediaPlayerPage.profileJoined", java.util.Collections.singletonMap("year", (Object) page.getJoined())), x + 29, 392, 22, 500, Color.argb(225, 255, 255, 255));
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

    private float rowScroll(int index, float cardW, float gap, int count) {
        float max = Math.max(0, LEFT + count * (cardW + gap) - gap + 60 - 1920);
        return Math.min(max, index * (cardW + gap));
    }

    private void centred(Canvas c, String s, float x, float w, float baseline, float size, int weight, int color) {
        String shown = fit(s, size, weight, w);
        write(c, shown, x + (w - width(shown, size, weight)) / 2f, baseline, size, weight, color);
    }

    private void history(Canvas c) {
        List<PlexProfile.Title> list = page.getHistory();
        if (list.isEmpty()) return;
        write(c, t("profileHistory"), LEFT, 580, 34, 700, Color.WHITE);
        float dx = rowScroll(col[1], H_W, GAP, list.size());
        for (int i = 0; i < list.size(); i++) {
            float x = LEFT + i * (H_W + GAP) - dx;
            if (x > 1920 || x + H_W < 0) continue;
            PlexProfile.Title item = list.get(i);
            RectF r = new RectF(x, H_TOP, x + H_W, H_TOP + H_H);
            cover(c, picture(item.getPicture(), (int) H_W, (int) H_H), r, corner());
            String name = fit(item.getName(), 20, 500, H_W);
            write(c, name, x + (H_W - width(name, 20, 500)) / 2f, H_TOP + H_H + 33, 20, 500, Color.WHITE);
            String sub = item.getDetail();
            if (!sub.isEmpty()) write(c, sub, x + (H_W - width(sub, 16, 500)) / 2f, H_TOP + H_H + 56, 16, 500, Color.argb(150, 255, 255, 255));
            if (row == 1 && col[1] == i) ring(c, r, corner());
        }
    }

    private void reviews(Canvas c) {
        List<PlexProfile.Review> list = page.getReviews();
        if (list.isEmpty()) return;
        write(c, t("profileReviews"), LEFT, R_TOP - 27, 34, 700, Color.WHITE);
        float dx = rowScroll(col[2], R_W, R_GAP, list.size());
        int grey = Color.argb(150, 255, 255, 255);
        for (int i = 0; i < list.size(); i++) {
            float x = LEFT + i * (R_W + R_GAP) - dx;
            if (x > 1920 || x + R_W < 0) continue;
            PlexProfile.Review review = list.get(i);
            RectF r = new RectF(x, R_TOP, x + R_W, R_TOP + R_H);
            box(c, x, R_TOP, R_W, R_H, corner(), Color.argb(52, 0, 0, 0));
            String score = String.format(java.util.Locale.US, "%.1f", review.getStars());
            float pillW = width(score, 25, 700) + 54, pillX = x + R_W - 26 - pillW;
            box(c, pillX, R_TOP + 44, pillW, 40, 8, Color.argb(48, 246, 188, 40));
            paint.setColor(Color.rgb(246, 188, 40));
            c.drawPath(star(pillX + 24, R_TOP + 64, 12f, 5.4f), paint);
            write(c, score, pillX + 42, R_TOP + 73, 25, 700, Color.rgb(246, 188, 40));
            float room = R_W - 76 - pillW;
            write(c, t(review.getText().isEmpty() ? "profileRated" : "profileReviewed"), x + 24, R_TOP + 46, 22, 500, grey);
            write(c, fit(review.getTitle().getName(), 21, 500, room), x + 24, R_TOP + 73, 21, 500, Color.WHITE);
            write(c, date(review.getDate()), x + 24, R_TOP + 100, 22, 500, grey);
            float posterX = x + R_W - 112;
            cover(c, picture(review.getTitle().getPoster(), 86, 129), new RectF(posterX, R_TOP + 120, posterX + 86, R_TOP + 249), corner());
            float textW = posterX - x - 48;
            text.setTypeface(NativeFonts.face(getContext(), 400));
            text.setTextSize(21);
            text.setTextSkewX(review.getText().isEmpty() ? -0.2f : 0f);
            if (review.getText().isEmpty()) {
                centred(c, t("profileNoReview"), x + 24, textW, R_TOP + 190, 21, 400, grey);
            } else {
                text.setColor(Color.argb(215, 255, 255, 255));
                StaticLayout lines = StaticLayout.Builder.obtain(review.getText(), 0, review.getText().length(), text, (int) textW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setEllipsize(TextUtils.TruncateAt.END).setMaxLines(4).build();
                c.save();
                c.translate(x + 24, R_TOP + 134);
                lines.draw(c);
                c.restore();
            }
            text.setTextSkewX(0f);
            if (row == 2 && col[2] == i) ring(c, r, corner());
        }
    }

    private void watchlist(Canvas c) {
        List<PlexProfile.Title> list = page.getWatchlist();
        if (list.isEmpty()) return;
        write(c, t("profileWatchlist"), LEFT, W_TOP - 28, 34, 700, Color.WHITE);
        float dx = rowScroll(col[3], W_W, GAP, list.size());
        for (int i = 0; i < list.size(); i++) {
            float x = LEFT + i * (W_W + GAP) - dx;
            if (x > 1920 || x + W_W < 0) continue;
            PlexProfile.Title item = list.get(i);
            RectF r = new RectF(x, W_TOP, x + W_W, W_TOP + W_H);
            cover(c, picture(item.getPoster(), (int) W_W, (int) W_H), r, corner());
            centred(c, item.getName(), x, W_W, W_TOP + W_H + 33, 20, 500, Color.WHITE);
            String sub = item.getSeasons() == 1 ? t("profileSeason")
                    : item.getSeasons() > 1 ? strings.t("mediaPlayerPage.profileSeasons", java.util.Collections.singletonMap("count", (Object) item.getSeasons()))
                    : item.getYear() > 0 ? String.valueOf(item.getYear()) : "";
            centred(c, sub, x, W_W, W_TOP + W_H + 56, 16, 500, Color.argb(150, 255, 255, 255));
            if (row == 3 && col[3] == i) ring(c, r, corner());
        }
    }

    private void follows(Canvas c) {
        List<PlexProfile.Person> list = page.getFollows();
        if (list.isEmpty()) return;
        write(c, t("profileFollows"), LEFT, F_TOP - 27, 34, 700, Color.WHITE);
        float dx = rowScroll(col[4], F_D, GAP, list.size());
        for (int i = 0; i < list.size(); i++) {
            float x = LEFT + i * (F_D + GAP) - dx;
            if (x > 1920 || x + F_D < 0) continue;
            PlexProfile.Person person = list.get(i);
            RectF r = new RectF(x, F_TOP, x + F_D, F_TOP + F_D);
            cover(c, picture(PlexProfile.sharpAvatar(person.getAvatar()), (int) F_D, (int) F_D), r, F_D / 2);
            centred(c, person.getName(), x, F_D, F_TOP + F_D + 40, 24, 500, Color.WHITE);
            if (!person.getName().equals(person.getUsername())) centred(c, person.getUsername(), x, F_D, F_TOP + F_D + 68, 19, 500, Color.argb(150, 255, 255, 255));
            if (row == 4 && col[4] == i) ring(c, r, F_D / 2);
        }
    }

    private static String date(String iso) {
        try {
            java.util.Date d = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(iso);
            return d == null ? "" : java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(d);
        } catch (java.text.ParseException e) {
            return "";
        }
    }

    private int count(int r) {
        if (page == null) return 0;
        switch (r) {
            case 0: return 1;
            case 1: return page.getHistory().size();
            case 2: return page.getReviews().size();
            case 3: return page.getWatchlist().size();
            default: return page.getFollows().size();
        }
    }

    private void move(int to) {
        int step = to > row ? 1 : -1;
        for (int r = row + step; r >= 0 && r < ROWS; r += step) {
            if (count(r) > 0) {
                row = r;
                // as Plex scrolls: ratings come up under the history, the watchlist and following share one place
                scrollTo = r < 2 ? 0 : r == 2 ? R_TOP - 430 : W_TOP - 136;
                invalidate();
                return;
            }
        }
    }

    private PlexProfile.Title chosen() {
        if (row == 1) return page.getHistory().get(col[1]);
        if (row == 2) return page.getReviews().get(col[2]).getTitle();
        return row == 3 ? page.getWatchlist().get(col[3]) : null;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (NativeChrome.INSTANCE.getMenuOpen()) return false; // the side menu has the remote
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
                    listener.openMenu();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                // on the release, so the key-up does not reach what opens
                if (!down && page != null) {
                    if (row == 0) listener.switchUser();
                    else if (col[row] < count(row) && chosen() != null) listener.openTitle(chosen());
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
