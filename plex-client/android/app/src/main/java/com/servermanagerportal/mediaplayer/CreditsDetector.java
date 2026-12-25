package com.servermanagerportal.mediaplayer;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.util.Log;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Finds where the end credits start in an episode Plex has no credits marker for.
 *
 * It reads a few small frames from the last minutes, on a low priority thread, and looks for the
 * credits look: a mostly dark picture with small bright text. The credits are the unbroken run of
 * such frames that reaches the end of the file. Frames come from Plex's preview thumbnails when
 * the server has them; otherwise a second metadata retriever decodes them from the same file
 * (the playing picture cannot be read: tunneled video never reaches the surface).
 */
final class CreditsDetector {
    private static final String TAG = "CreditsDetector";
    private static final int W = 128;
    private static final int H = 72;
    private static final long STEP_MS = 10_000;
    private static final long MIN_RUN_MS = 25_000;
    private static final long BUDGET_MS = 100_000;

    private CreditsDetector() {}

    /** Nothing credits-like was found. */
    static final long NONE = -1;
    /** The source gives no usable picture (no thumbnails, or a decoder that only returns black). */
    static final long UNREADABLE = -2;

    private interface Frames {
        Bitmap at(long ms);
    }

    /** From Plex's preview thumbnails; `template` holds __OFFSET__ where the time in ms goes. */
    static long detectFromThumbnails(String template, long durationMs, AtomicBoolean cancel) {
        if (template == null || template.isEmpty()) return UNREADABLE;
        return search(ms -> thumbnail(template.replace("__OFFSET__", String.valueOf(ms))), durationMs, cancel);
    }

    /** By decoding the file itself. */
    static long detectFromFile(String url, Map<String, String> headers, long durationMs, AtomicBoolean cancel) {
        if (url == null || url.isEmpty()) return UNREADABLE;
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            if (url.startsWith("http")) mmr.setDataSource(url, headers);
            else mmr.setDataSource(url);
            return search(ms -> frameAt(mmr, ms), durationMs, cancel);
        } catch (Throwable error) {
            Log.w(TAG, "detect failed: " + error.getClass().getSimpleName());
            return NONE;
        } finally {
            try {
                mmr.release();
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
    }

    private static Bitmap thumbnail(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            Bitmap raw;
            try (InputStream in = conn.getInputStream()) {
                raw = BitmapFactory.decodeStream(in);
            }
            // One at a time with a breath between: a home server is doing the resizing.
            android.os.SystemClock.sleep(60);
            if (raw == null) return null;
            Bitmap small = Bitmap.createScaledBitmap(raw, W, H, true);
            if (small != raw) raw.recycle();
            return small;
        } catch (Exception error) {
            SpLog.swallowed(error);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Returns the credits start in ms, or NONE / UNREADABLE. */
    private static long search(Frames frames, long durationMs, AtomicBoolean cancel) {
        if (durationMs < 8 * 60_000L) return NONE;
        long began = android.os.SystemClock.elapsedRealtime();
        try {
            // Sanity: if every mid-episode frame is black, this decoder/stream cannot be read. One
            // black frame alone is only a cut between scenes, so look in three places.
            boolean readable = false;
            for (int percent : new int[] { 50, 33, 66 }) {
                if (cancel.get()) return -1;
                Bitmap picture = frames.at(durationMs * percent / 100);
                boolean got = picture != null;
                int mid = classify(picture);
                Log.i(TAG, "frame at " + percent + "% got=" + got + " kind=" + mid);
                if (got && mid != 1) {
                    readable = true;
                    break;
                }
            }
            if (!readable) return UNREADABLE;
            long windowMs = Math.min(8 * 60_000L, durationMs * 3 / 10);
            long t = durationMs - 8_000;
            long floor = durationMs - windowMs;
            int gap = 0;
            int textFrames = 0;
            long earliest = -1;
            while (t >= floor) {
                if (cancel.get() || android.os.SystemClock.elapsedRealtime() - began > BUDGET_MS) return -1;
                int kind = classify(frames.at(t));
                Log.i(TAG, "t=" + (t / 1000) + "s kind=" + kind);
                if (kind == 0) {
                    if (++gap >= 2) break;
                } else {
                    gap = 0;
                    if (kind == 2) {
                        textFrames++;
                        earliest = t;
                    }
                }
                t -= STEP_MS;
            }
            if (earliest < 0 || textFrames < 3) return -1;
            if (durationMs - earliest < MIN_RUN_MS) return -1;
            // Refine: the real start sits somewhere in the step before the earliest hit.
            long refined = earliest;
            for (long probe = earliest - 2_500; probe > earliest - STEP_MS - 2_500 && probe > floor - STEP_MS; probe -= 2_500) {
                if (cancel.get()) return -1;
                int kind = classify(frames.at(probe));
                if (kind == 0) break;
                if (kind == 2) refined = probe;
            }
            Log.i(TAG, "credits start " + (refined / 1000) + "s of " + (durationMs / 1000) + "s");
            return refined;
        } catch (Throwable error) {
            Log.w(TAG, "detect failed: " + error.getClass().getSimpleName());
            return NONE;
        }
    }

    private static Bitmap frameAt(MediaMetadataRetriever mmr, long ms) {
        long us = ms * 1000L;
        if (Build.VERSION.SDK_INT >= 27) {
            return mmr.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, W, H);
        }
        Bitmap full = mmr.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
        if (full == null) return null;
        Bitmap small = Bitmap.createScaledBitmap(full, W, H, true);
        if (small != full) full.recycle();
        return small;
    }

    /** 0 = ordinary picture, 1 = black or nearly so, 2 = text on dark. */
    private static int classify(Bitmap bmp) {
        if (bmp == null) return 0;
        try {
            int w = bmp.getWidth();
            int h = bmp.getHeight();
            int[] px = new int[w * h];
            bmp.getPixels(px, 0, w, 0, 0, w, h);
            int dark = 0;
            int bright = 0;
            int textRows = 0;
            int transitions = 0;
            for (int y = 0; y < h; y++) {
                int rowBright = 0;
                boolean prev = false;
                int rowTransitions = 0;
                for (int x = 0; x < w; x++) {
                    int c = px[y * w + x];
                    int luma = (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
                    if (luma < 45) dark++;
                    boolean b = luma > 150;
                    if (b) {
                        bright++;
                        rowBright++;
                    }
                    if (b != prev) rowTransitions++;
                    prev = b;
                }
                if (rowBright >= 2) {
                    textRows++;
                    transitions += rowTransitions;
                }
            }
            bmp.recycle();
            float total = w * h;
            float darkFrac = dark / total;
            float brightFrac = bright / total;
            Log.i(TAG, "frame dark=" + darkFrac + " bright=" + brightFrac + " rows=" + (textRows / (float) h));
            // Nearly black with nothing bright: a fade, or credits in small grey type (dubbing cards).
            if (darkFrac >= 0.92f && brightFrac < 0.003f) return 1;
            boolean sparse = darkFrac >= 0.72f && brightFrac >= 0.003f && brightFrac <= 0.22f;
            float rowFrac = textRows / (float) h;
            float perRow = textRows == 0 ? 0 : transitions / (float) textRows;
            // A short centred card ("Created by" and two names) covers few rows: ask for less on a near-black frame.
            float minRows = darkFrac >= 0.92f ? 0.07f : 0.12f;
            return sparse && rowFrac >= minRows && rowFrac <= 0.9f && perRow >= 4f ? 2 : 0;
        } catch (Throwable error) {
            return 0;
        }
    }
}
