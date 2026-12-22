package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * All Libraries, measured off the official Plex app at 1920x1080: a panel beside the open side menu with the title and hint, the
 * favourite count and Reorder, then each server with its libraries (name pill, heart, ⋮). One canvas view that owns the remote.
 */
final class NativeLibrariesView extends View {

    private static final int REORDER = 0, SERVER = 1, LIBRARY = 2;
    private static final int INK = 0xFF18181B;
    private static final String HEART = "M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z";

    /** One line the remote can be on. {@code y} is its centre inside the scrolled list. */
    private static final class Line {
        int kind;
        float y;
        NativeLibraries.Group group;
        NativeLibraries.Row row;
    }

    private final NativeLibraries.Model model;
    private final Runnable onClose;
    private final float s;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path heart = androidx.core.graphics.PathParser.createPathFromPathData(HEART);
    private final Matrix matrix = new Matrix();
    private final Map<String, Bitmap> pictures = new HashMap<>();
    private final Path scrim = new Path();

    private final List<Line> lines = new ArrayList<>();
    private int favourites;
    private int line;
    private int column; // of a library line: 0 its name, 1 the heart, 2 the ⋮
    private float scroll;

    private boolean reordering;
    private boolean lifted;

    private String[] popup; // the ⋮ list that is open, or null
    private Runnable[] popupActs;
    private int popupAt;

    private static Bitmap decode(String base64) {
        try {
            byte[] bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception e) {
            SpLog.swallowed(e);
            return null;
        }
    }

    /** The menu's own panel, in screen px, and its "More" row. */
    private float left, top, height;
    private final RectF morePill = new RectF();
    private final long openedAt = SystemClock.uptimeMillis();
    private boolean sawUp;
    private long backAt;

    NativeLibrariesView(Context context, NativeLibraries.Model model, Runnable onClose) {
        super(context);
        this.model = model;
        this.onClose = onClose;
        this.s = context.getResources().getDisplayMetrics().widthPixels / 1920f;
        setFocusable(true);
        setFocusableInTouchMode(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);
        reload();
        line = 0;
    }

    private void measureMenu() {
        left = 359 * s;
        top = 30 * s;
        height = 1020 * s;
        try {
            JSONObject root = NativeChrome.INSTANCE.payload(true);
            float k = 1920f * s / (float) root.optDouble("vw", 960);
            JSONObject nav = root.getJSONObject("nav");
            left = (float) (nav.getDouble("x") + nav.getDouble("w")) * k + 19 * s;
            top = (float) nav.getDouble("y") * k;
            height = (float) nav.getDouble("h") * k;
            // everything but the open menu is dimmed
            scrim.reset();
            scrim.setFillType(Path.FillType.EVEN_ODD);
            scrim.addRect(0, 0, 1920 * s, 1080 * s, Path.Direction.CW);
            box.set((float) nav.getDouble("x") * k, top, (float) (nav.getDouble("x") + nav.getDouble("w")) * k, top + height);
            scrim.addRoundRect(box, (float) nav.optDouble("r", 14) * k, (float) nav.optDouble("r", 14) * k, Path.Direction.CW);
            JSONArray items = nav.getJSONArray("items");
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.getJSONObject(i);
                if (!it.optString("k").endsWith("|More")) continue;
                morePill.set((float) it.getDouble("x") * k, (float) it.getDouble("y") * k,
                    (float) (it.getDouble("x") + it.getDouble("w")) * k, (float) (it.getDouble("y") + it.getDouble("h")) * k);
            }
        } catch (Exception e) {
            SpLog.swallowed(e);
        }
    }

    private void reload() {
        measureMenu(); // the menu's list changes with the hearts, and "More" moves with it
        lines.clear();
        favourites = 0;
        Line reorder = new Line();
        reorder.kind = REORDER;
        reorder.y = 63;
        lines.add(reorder);
        float y = 174;
        for (NativeLibraries.Group group : model.groups()) {
            Line header = new Line();
            header.kind = SERVER;
            header.y = y;
            header.group = group;
            lines.add(header);
            y += 103;
            for (NativeLibraries.Row row : group.getRows()) {
                Line l = new Line();
                l.kind = LIBRARY;
                l.y = y;
                l.group = group;
                l.row = row;
                lines.add(l);
                if (row.getFavourite()) favourites++;
                y += 72;
            }
            y += 30;
            if (!pictures.containsKey(group.getPicture())) pictures.put(group.getPicture(), decode(group.getPicture()));
        }
        line = Math.max(0, Math.min(line, lines.size() - 1));
        invalidate();
    }

    // ----- keys -----------------------------------------------------------------------

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (!down) back();
            return true;
        }
        boolean select = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
            || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
        if (select) {
            if (!down) {
                sawUp = true;
                return true;
            }
            // the press that opened the panel is still down (or just let go): it must not press Reorder
            if (!sawUp && SystemClock.uptimeMillis() - openedAt < 750) return true;
            if (event.getRepeatCount() == 0) {
                NativeMenuView.swallowSelectUp = true;
                press();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (down) vertical(code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (down) horizontal(code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1, event.getRepeatCount());
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    void back() {
        // newer Android can report one press twice: to the Back callback and again as the key's release
        long now = SystemClock.uptimeMillis();
        if (now - backAt < 250) return;
        backAt = now;
        if (popup != null) popup = null;
        else if (lifted) lifted = false;
        else if (reordering) {
            reordering = false;
            line = 0;
            reveal();
        } else {
            onClose.run();
            return;
        }
        invalidate();
    }

    private void vertical(int dir) {
        if (popup != null) {
            popupAt = Math.max(0, Math.min(popup.length - 1, popupAt + dir));
        } else if (lifted) {
            NativeLibraries.Row row = lines.get(line).row;
            if (model.move(row.getLib(), dir)) {
                reload();
                line += dir;
                reveal();
            }
        } else {
            int next = line + dir;
            // reordering walks the libraries only (and Done, above the first)
            while (reordering && next > 0 && next < lines.size() && lines.get(next).kind != LIBRARY) next += dir;
            if (next < 0 || next >= lines.size()) return;
            line = next;
            reveal();
        }
        invalidate();
    }

    private void horizontal(int dir, int repeat) {
        if (popup != null || lifted) return;
        if (lines.get(line).kind == LIBRARY && !reordering && column + dir >= 0) {
            column = Math.min(2, column + dir);
            invalidate();
        } else if (dir < 0 && repeat == 0 && !reordering) {
            onClose.run(); // back into the side menu
        }
    }

    private void press() {
        if (popup != null) {
            Runnable act = popupActs[popupAt];
            popup = null;
            invalidate();
            act.run();
            return;
        }
        Line l = lines.get(line);
        if (l.kind == REORDER) {
            reordering = !reordering;
            lifted = false;
            if (reordering) {
                for (int i = 1; i < lines.size(); i++) {
                    if (lines.get(i).kind == LIBRARY) {
                        line = i;
                        break;
                    }
                }
                column = 0;
                reveal();
            }
        } else if (l.kind == SERVER) {
            popup(new String[] {model.t("manageServers")}, new Runnable[] {model::manageServers});
        } else if (reordering) {
            lifted = !lifted;
        } else if (column == 0) {
            model.openLibrary(l.row.getLib());
        } else if (column == 1) {
            model.toggle(l.row);
            reload();
        } else {
            NativeChrome.Lib lib = l.row.getLib();
            popup(new String[] {model.t("libraryScanFiles"), model.t("libraryRefreshMeta")},
                new Runnable[] {() -> model.scan(lib, false), () -> model.scan(lib, true)});
        }
        invalidate();
    }

    private void popup(String[] labels, Runnable[] acts) {
        popup = labels;
        popupActs = acts;
        popupAt = 0;
    }

    /** Keep the highlighted line inside the panel. */
    private void reveal() {
        if (line == 0) {
            scroll = 0;
            return;
        }
        float room = height / s - 214 - 24;
        float y = lines.get(line).y;
        if (y + 56 - scroll > room) scroll = y + 56 - room;
        if (y - 56 - scroll < 0) scroll = Math.max(0, y - 56);
    }

    // ----- drawing --------------------------------------------------------------------

    private float text(Canvas c, String value, float x, float cy, float size, int weight, int color, float maxW) {
        tp.setTypeface(NativeHomeView.font(getContext(), weight));
        tp.setTextSize(size * s);
        tp.setColor(color);
        String out = maxW > 0 ? TextUtils.ellipsize(value, tp, maxW, TextUtils.TruncateAt.END).toString() : value;
        Paint.FontMetrics fm = tp.getFontMetrics();
        c.drawText(out, x, cy - (fm.ascent + fm.descent) / 2f, tp);
        return tp.measureText(out);
    }

    private float width(String value, float size, int weight) {
        tp.setTypeface(NativeHomeView.font(getContext(), weight));
        tp.setTextSize(size * s);
        return tp.measureText(value);
    }

    private void fill(Canvas c, float l, float t, float r, float b, float radius, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        box.set(l, t, r, b);
        c.drawRoundRect(box, radius, radius, paint);
    }

    private void dots(Canvas c, float cx, float cy, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        for (int i = -1; i <= 1; i++) c.drawCircle(cx, cy + i * 9 * s, 2.8f * s, paint);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = 798 * s;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x99000000);
        c.drawPath(scrim, paint);
        if (!morePill.isEmpty()) fill(c, morePill.left, morePill.top, morePill.right, morePill.bottom, morePill.height() / 2f, 0x1FFFFFFF);
        fill(c, left, top, left + w, top + height, 28 * s, NativeMenuView.SURFACE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * s);
        paint.setColor(NativeMenuView.EDGE);
        c.drawRoundRect(box, 28 * s, 28 * s, paint);

        float x = left + 65 * s;
        text(c, model.t("manageLibrariesTitle"), x, top + 90 * s, 32, 800, 0xFFFFFFFF, 660 * s);
        hint(c, model.t("favouriteLibrariesHint"), x, top + 130 * s, w - 130 * s);

        c.save();
        float listTop = top + 210 * s;
        c.clipRect(left, listTop, left + w, top + height - 16 * s);
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            float cy = listTop + (l.y - scroll) * s;
            if (cy < listTop - 80 * s || cy > top + height + 80 * s) continue;
            boolean on = i == line && popup == null;
            if (l.kind == REORDER) drawReorder(c, x, cy, on);
            else if (l.kind == SERVER) drawServer(c, l.group, x, cy, on);
            else drawLibrary(c, l, cy, on, i == line && lifted);
        }
        c.restore();
        if (popup != null) drawPopup(c, listTop);
    }

    /** The grey hint, wrapped over two lines. */
    private void hint(Canvas c, String value, float x, float cy, float maxW) {
        StringBuilder current = new StringBuilder();
        float y = cy;
        for (String word : value.split(" ")) {
            String next = current.length() == 0 ? word : current + " " + word;
            if (current.length() > 0 && width(next, 25, 700) > maxW) {
                text(c, current.toString(), x, y, 25, 700, 0xFF9A9A9E, maxW);
                current = new StringBuilder(word);
                y += 32 * s;
            } else {
                current = new StringBuilder(next);
            }
        }
        text(c, current.toString(), x, y, 25, 700, 0xFF9A9A9E, maxW);
    }

    private void drawReorder(Canvas c, float x, float cy, boolean on) {
        String label = model.t(reordering ? "reorderDone" : "reorderFavourites");
        float pw = width(label, 24, 600) + 48 * s;
        float right = left + 733 * s;
        text(c, model.t("manageLibrariesCount").replace("{count}", String.valueOf(favourites)), x, cy, 27, 800, 0xFFD6D6D9, right - pw - x - 16 * s);
        fill(c, right - pw, cy - 32 * s, right, cy + 32 * s, 32 * s, on ? 0xFFFFFFFF : 0x1FFFFFFF);
        text(c, label, right - pw + 24 * s, cy, 24, 600, on ? INK : 0xFFFFFFFF, 0);
    }

    private void drawServer(Canvas c, NativeLibraries.Group group, float x, float cy, boolean on) {
        float ax = left + 113 * s, r = 23 * s;
        // the server and how it is reached sit in a pill, as wide as the library rows
        fill(c, left + 67 * s, cy - 40 * s, left + 579 * s, cy + 40 * s, 40 * s, 0x14FFFFFF);
        Bitmap logo = pictures.get(group.getPicture());
        paint.setStyle(Paint.Style.FILL);
        if (logo != null) {
            paint.setColor(0xFFFFFFFF); // the pill's faint white would fade the picture
            BitmapShader shader = new BitmapShader(logo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float scale = 2 * r / Math.min(logo.getWidth(), logo.getHeight());
            matrix.reset();
            matrix.setScale(scale, scale);
            matrix.postTranslate(ax - logo.getWidth() * scale / 2f, cy - logo.getHeight() * scale / 2f);
            shader.setLocalMatrix(matrix);
            paint.setShader(shader);
            c.drawCircle(ax, cy, r, paint);
            paint.setShader(null);
        } else {
            paint.setColor(0x24FFFFFF);
            c.drawCircle(ax, cy, r, paint);
        }
        Boolean local = group.getLocal();
        // the green tick on the picture's corner
        float tx = ax + 20 * s, ty = cy + 21 * s;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(NativeMenuView.SURFACE);
        c.drawCircle(tx, ty, 12 * s, paint); // cuts the tick out of the picture
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f * s);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0xFF3CC08E);
        c.drawCircle(tx, ty, 10 * s, paint);
        c.drawLine(tx - 4.5f * s, ty, tx - 1.3f * s, ty + 3.2f * s, paint);
        c.drawLine(tx - 1.3f * s, ty + 3.2f * s, tx + 4.5f * s, ty - 3.4f * s, paint);
        float nx = left + 153 * s, ny = local == null ? cy : cy - 15 * s;
        float named = text(c, group.getName(), nx, ny, 27, 800, 0xFFDCDCDC, 300 * s);
        if (!group.getOwner().isEmpty()) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFC8C8C8);
            c.drawCircle(nx + named + 18 * s, ny, 3.5f * s, paint);
            text(c, group.getOwner(), nx + named + 35 * s, ny, 25, 500, 0xFFD2D2D2, 150 * s);
        }
        if (local != null) text(c, model.t(local ? "localConnection" : "remoteConnection"), nx, cy + 17 * s, 23, 500, 0xFFD2D2D2, 470 * s);
        float bx = left + 701 * s;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(on ? 0xFFFFFFFF : 0x1FFFFFFF);
        c.drawCircle(bx, cy, 32 * s, paint);
        dots(c, bx, cy, on ? INK : 0xFFFFFFFF);
    }

    private void drawLibrary(Canvas c, Line l, float cy, boolean on, boolean up) {
        boolean name = on && (column == 0 || reordering);
        float x0 = left + 67 * s, x1 = left + 579 * s;
        fill(c, x0, cy - 32 * s, x1, cy + 32 * s, 32 * s, name ? 0xFFFFFFFF : 0x14FFFFFF);
        text(c, l.row.getLib().getTitle(), x0 + 24 * s, cy, 24, 600, name ? INK : (l.row.getFavourite() ? 0xFFFFFFFF : 0xFFC4C4C8), x1 - x0 - 80 * s);
        if (reordering) {
            // a picked-up row shows it can go up and down
            if (up) chevrons(c, x1 - 34 * s, cy, INK);
            return;
        }
        float hx = left + 623 * s, mx = left + 699 * s;
        boolean heartOn = on && column == 1, moreOn = on && column == 2;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        if (heartOn) c.drawCircle(hx, cy, 32 * s, paint);
        if (moreOn) c.drawCircle(mx, cy, 32 * s, paint);
        float scale = 30 * s / 22f;
        matrix.reset();
        matrix.setScale(scale, scale);
        matrix.postTranslate(hx - 12 * scale, cy - 12 * scale);
        Path drawn = new Path();
        heart.transform(matrix, drawn);
        paint.setColor(heartOn ? INK : 0xFFFFFFFF);
        paint.setStyle(l.row.getFavourite() ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
        paint.setStrokeWidth(2.6f * s);
        paint.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(drawn, paint);
        dots(c, mx, cy, moreOn ? INK : 0xFFFFFFFF);
    }

    private void chevrons(Canvas c, float cx, float cy, int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3f * s);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(color);
        float a = 8 * s;
        for (int dir = -1; dir <= 1; dir += 2) {
            c.drawLine(cx - a, cy + dir * 6 * s, cx, cy + dir * (6 * s + a), paint);
            c.drawLine(cx, cy + dir * (6 * s + a), cx + a, cy + dir * 6 * s, paint);
        }
    }

    private void drawPopup(Canvas c, float listTop) {
        float ph = popup.length * 68 * s + 16 * s, pw = 430 * s;
        float right = left + 733 * s;
        float cy = listTop + (lines.get(line).y - scroll) * s;
        float t = cy + 40 * s + ph > top + height ? cy - 40 * s - ph : cy + 40 * s;
        fill(c, right - pw, t, right, t + ph, 40 * s, NativeMenuView.SURFACE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * s);
        paint.setColor(NativeMenuView.EDGE);
        c.drawRoundRect(box, 40 * s, 40 * s, paint);
        for (int i = 0; i < popup.length; i++) {
            float ry = t + 8 * s + i * 68 * s;
            boolean on = i == popupAt;
            if (on) fill(c, right - pw + 12 * s, ry + 5 * s, right - 12 * s, ry + 63 * s, 29 * s, 0xFFFFFFFF);
            text(c, popup[i], right - pw + 36 * s, ry + 34 * s, 25, 500, on ? INK : 0xFFFFFFFF, pw - 72 * s);
        }
    }
}
