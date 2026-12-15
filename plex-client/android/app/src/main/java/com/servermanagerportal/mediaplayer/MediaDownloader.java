package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Iterator;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-app offline downloads with no web page: one at a time, a `.part` file that a Range request resumes, a foreground service while any runs.
 * Rows live in [MediaDownloadsStore] (files under getFilesDir()/downloads, no storage permission); the Downloads screen and the player read them.
 */
final class MediaDownloader {
    private static final String TAG = "MediaDownloader";
    private static final int CONNECT_MS = 20_000;
    private static final int READ_MS = 60_000;
    private static final int MAX_ATTEMPTS = 12;
    private static final long[] BACKOFF_MS = { 2000, 4000, 8000, 15000, 30000 };

    private static MediaDownloader instance;

    static synchronized MediaDownloader get(Context context) {
        if (instance == null) instance = new MediaDownloader(context.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final MediaDownloadsStore store;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ConcurrentHashMap<String, AtomicBoolean> cancelFlags = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Future<?>> running = new ConcurrentHashMap<>();

    private MediaDownloader(Context context) {
        this.context = context;
        store = new MediaDownloadsStore(context);
        // A download cut off by the app being killed has no thread behind it any more: show it as failed so Retry can carry on.
        try {
            for (JSONObject row : store.list()) {
                String status = row.optString("status", "");
                if ("downloading".equals(status) || "queued".equals(status)) {
                    row.put("status", "error");
                    row.put("error", "Interrupted when the app closed");
                    store.put(row);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "could not reset interrupted downloads", e);
        }
    }

    /** The row for a title, or null. */
    JSONObject find(String ratingKey) { return store.findByRatingKey(ratingKey); }

    /**
     * Queues a copy. [src] is the `download-source` answer (url, headers, fileName, bytes); [meta] is the Downloads page's grouping info.
     * [resumeId] is a failed row to carry on from. Returns the row, or the existing one when the title is already saved or running.
     */
    JSONObject start(JSONObject src, String ratingKey, String title, String type, String serverId, String thumbUrl, JSONObject meta, String resumeId) throws Exception {
        String url = src.optString("url", "").trim();
        if (url.isEmpty()) throw new IllegalStateException("No download address");
        JSONObject existing = store.findByRatingKey(ratingKey);
        if (existing != null) {
            String status = existing.optString("status", "");
            if ("complete".equals(status) || "downloading".equals(status) || "queued".equals(status)) return existing;
        }
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        File resumeDest = null;
        if (resumeId != null && !resumeId.isEmpty()) {
            JSONObject prior = store.get(resumeId);
            String priorStatus = prior == null ? "" : prior.optString("status", "");
            String priorPath = prior == null ? "" : prior.optString("filePath", "");
            if (prior != null && !priorPath.isEmpty() && !"complete".equals(priorStatus) && !"downloading".equals(priorStatus) && !"queued".equals(priorStatus)) {
                id = resumeId;
                resumeDest = new File(priorPath);
            }
        }
        String fileName = src.optString("fileName", "").trim();
        long expected = (long) Math.max(0, src.optDouble("bytes", 0));
        File dest = resumeDest != null ? resumeDest : store.fileFor(id, extension(fileName, url));
        JSONObject row = new JSONObject();
        row.put("id", id);
        row.put("ratingKey", ratingKey);
        row.put("title", title.isEmpty() ? "Download" : title);
        row.put("type", type.isEmpty() ? "movie" : type);
        row.put("serverId", serverId == null ? "" : serverId);
        row.put("fileName", fileName.isEmpty() ? dest.getName() : fileName);
        row.put("filePath", dest.getAbsolutePath());
        row.put("thumbPath", "");
        row.put("thumbUrl", thumbUrl == null ? "" : thumbUrl);
        row.put("img", thumbUrl == null ? "" : thumbUrl);
        row.put("meta", meta == null ? new JSONObject() : meta);
        row.put("bytes", 0L);
        row.put("totalBytes", expected);
        row.put("status", "queued");
        row.put("createdAt", System.currentTimeMillis());
        row.put("error", "");
        row.put("localUrl", Uri.fromFile(dest).toString());
        store.put(row);
        AtomicBoolean cancel = new AtomicBoolean(false);
        cancelFlags.put(id, cancel);
        final String runId = id;
        final File runDest = dest;
        JSONObject headers = src.optJSONObject("headers");
        Future<?> future = executor.submit(() -> runDownload(runId, url, headers, runDest, cancel));
        running.put(id, future);
        keepAlive();
        return row;
    }

    void cancel(String id) {
        AtomicBoolean flag = cancelFlags.get(id);
        if (flag != null) flag.set(true);
        Future<?> future = running.remove(id);
        if (future != null) future.cancel(true);
    }

    /** Stops the transfer if any, and removes the row and its file. */
    boolean delete(String id) {
        cancel(id);
        cancelFlags.remove(id);
        return store.delete(id);
    }

    private static class RetryableException extends Exception {
        RetryableException(String message) { super(message); }
    }

    private static String freshSession(String url) {
        if (url.indexOf("/transcode/") < 0) return url;
        String id = "smp-dl-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        return url.replaceAll("([?&](?:session|X-Plex-Session-Identifier)=)[^&]*", "$1" + id);
    }

    private void runDownload(String id, String url, JSONObject headers, File dest, AtomicBoolean cancel) {
        File partial = new File(dest.getAbsolutePath() + ".part");
        boolean transcode = url.indexOf("/transcode/") >= 0;
        if (transcode && partial.exists()) partial.delete();
        String lastError = "Download failed";
        try {
            updateStatus(id, "downloading", partial.exists() ? partial.length() : 0, -1, "");
            for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
                if (cancel.get() || Thread.currentThread().isInterrupted()) throw new InterruptedException("cancelled");
                try {
                    transferOnce(id, transcode ? freshSession(url) : url, headers, dest, partial, transcode, cancel);
                    return;
                } catch (RetryableException e) {
                    lastError = e.getMessage() == null ? "Download failed" : e.getMessage();
                    Log.w(TAG, "attempt " + (attempt + 1) + " failed: " + lastError);
                    if (transcode && partial.exists()) partial.delete();
                    long wait = BACKOFF_MS[Math.min(attempt, BACKOFF_MS.length - 1)];
                    updateStatus(id, "downloading", partial.exists() ? partial.length() : 0, -1, "Reconnecting… (" + lastError + ")");
                    Thread.sleep(wait);
                }
            }
            throw new RuntimeException(lastError);
        } catch (InterruptedException e) {
            partial.delete();
            dest.delete();
            // a cancelled copy leaves the list
            store.delete(id);
        } catch (Exception e) {
            Log.w(TAG, "download failed", e);
            long kept = partial.exists() ? partial.length() : 0;
            updateStatus(id, "error", kept, -1, e.getMessage() == null ? "Download failed" : e.getMessage());
        } finally {
            cancelFlags.remove(id);
            running.remove(id);
            keepAlive();
        }
    }

    private void transferOnce(String id, String url, JSONObject headers, File dest, File partial, boolean transcode, AtomicBoolean cancel)
        throws RetryableException, InterruptedException {
        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream out = null;
        try {
            long have = (!transcode && partial.exists()) ? partial.length() : 0;
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(CONNECT_MS);
            conn.setReadTimeout(READ_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "StreamPilot-MediaPlayer/1.0");
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (headers != null) {
                Iterator<String> keys = headers.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    Object value = headers.opt(key);
                    if (value != null) conn.setRequestProperty(key, String.valueOf(value));
                }
            }
            if (have > 0) conn.setRequestProperty("Range", "bytes=" + have + "-");
            int code = conn.getResponseCode();
            if (code == 416 && have > 0) {
                partial.delete();
                throw new RetryableException("Restarting download");
            }
            if (code < 200 || code >= 300) {
                String detail = "";
                try {
                    InputStream err = conn.getErrorStream();
                    if (err != null) {
                        byte[] eb = new byte[300];
                        int en = err.read(eb);
                        if (en > 0) detail = new String(eb, 0, en, "UTF-8").replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
                        err.close();
                    }
                } catch (Exception ignored) { SpLog.swallowed(ignored); }
                String message = "Download failed (" + code + ")" + (detail.isEmpty() ? "" : ": " + detail);
                boolean transientCode = code >= 500 || code == 408 || code == 429 || code == 423 || (transcode && code == 400);
                if (transientCode) throw new RetryableException(message);
                throw new RuntimeException(message);
            }
            boolean resumed = code == 206 && have > 0;
            if (!resumed) have = 0;
            long length = conn.getContentLengthLong();
            long total = length > 0 ? have + length : -1;
            in = new BufferedInputStream(conn.getInputStream());
            out = new FileOutputStream(partial, resumed);
            byte[] buf = new byte[64 * 1024];
            long written = have;
            long lastEmit = 0;
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (cancel.get() || Thread.currentThread().isInterrupted()) throw new InterruptedException("cancelled");
                out.write(buf, 0, n);
                written += n;
                long now = System.currentTimeMillis();
                if (now - lastEmit > 400 || (total > 0 && written >= total)) {
                    lastEmit = now;
                    updateStatus(id, "downloading", written, total, "");
                }
            }
            out.flush();
            out.close();
            out = null;
            if (total > 0 && written < total) throw new RetryableException("Connection dropped at " + (written * 100 / total) + "%");
            if (written <= 0) throw new RetryableException("Server sent no data");
            if (dest.exists() && !dest.delete()) Log.w(TAG, "Could not replace existing file");
            if (!partial.renameTo(dest)) {
                try (FileOutputStream fos = new FileOutputStream(dest);
                     InputStream fis = new BufferedInputStream(new java.io.FileInputStream(partial))) {
                    int c;
                    while ((c = fis.read(buf)) >= 0) fos.write(buf, 0, c);
                } catch (java.io.IOException e) {
                    throw new RetryableException("Could not save the file: " + e.getMessage());
                }
                partial.delete();
            }
            JSONObject row = store.get(id);
            if (row != null) {
                try {
                    row.put("status", "complete");
                    row.put("bytes", dest.length());
                    row.put("totalBytes", dest.length());
                    row.put("filePath", dest.getAbsolutePath());
                    row.put("localUrl", Uri.fromFile(dest).toString());
                    row.put("error", "");
                } catch (Exception ignored) { SpLog.swallowed(ignored); }
                store.put(row);
            }
            PhoneDownloads.INSTANCE.refresh();
        } catch (RetryableException | InterruptedException e) {
            throw e;
        } catch (java.io.IOException e) {
            throw new RetryableException(e.getMessage() == null ? "Network error" : e.getMessage());
        } finally {
            try { if (out != null) out.close(); } catch (Exception ignored) { /* ignore */ }
            try { if (in != null) in.close(); } catch (Exception ignored) { /* ignore */ }
            if (conn != null) conn.disconnect();
        }
    }

    /** Foreground service while any download runs, so Android keeps the app alive in the background. */
    private void keepAlive() {
        try {
            int active = running.size();
            if (active <= 0) { MediaDownloadService.hide(context); return; }
            MediaDownloadService.show(context, active == 1 ? "Downloading 1 title" : "Downloading " + active + " titles");
        } catch (Throwable t) {
            Log.w(TAG, "keepAlive failed", t);
        }
    }

    private long lastRefresh = 0;

    private void updateStatus(String id, String status, long bytes, long total, String error) {
        JSONObject row = store.get(id);
        if (row == null) return;
        try {
            row.put("status", status);
            if (bytes >= 0) row.put("bytes", bytes);
            if (total >= 0) row.put("totalBytes", total);
            if (error != null) row.put("error", error);
            store.put(row);
            long now = System.currentTimeMillis();
            if (!"downloading".equals(status) || now - lastRefresh > 1000) { lastRefresh = now; PhoneDownloads.INSTANCE.refresh(); }
        } catch (Exception e) {
            Log.w(TAG, "updateStatus failed", e);
        }
    }

    private static String extension(String fileName, String url) {
        String name = fileName == null ? "" : fileName;
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1) return name.substring(dot + 1);
        try {
            String path = Uri.parse(url).getLastPathSegment();
            if (path != null) {
                int d = path.lastIndexOf('.');
                if (d > 0 && d < path.length() - 1) return path.substring(d + 1);
            }
        } catch (Exception ignored) { SpLog.swallowed(ignored); }
        return "bin";
    }
}
