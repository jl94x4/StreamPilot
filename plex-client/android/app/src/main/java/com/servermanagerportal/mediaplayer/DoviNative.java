package com.servermanagerportal.mediaplayer;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/**
 * Dolby Vision profile 7 -> 8.1, the way Kodi does it: drop the enhancement layer and rewrite each
 * frame's RPU with libdovi so a normal single-layer Dolby Vision decoder plays it as Dolby Vision.
 */
final class DoviNative {
    private static final String TAG = "DoviNative";
    private static final boolean LOADED = load();

    private DoviNative() {}

    private static boolean load() {
        try {
            System.loadLibrary("dovi_jni");
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "libdovi not available: " + t.getMessage());
            return false;
        }
    }

    static boolean available() {
        return LOADED;
    }

    /** One HEVC UNSPEC62 NAL unit (2-byte header, emulation prevention intact) -> the same as profile 8.1; null on failure. */
    private static native byte[] convertRpu(byte[] nal);

    /**
     * Rewrites one length-prefixed HEVC sample in place: enhancement-layer NAL units (type 63) are
     * removed and RPU NAL units (type 62) become profile 8.1. Anything unexpected leaves the sample
     * untouched. Returns true when the sample was changed.
     */
    static boolean rewriteSample(ByteBuffer data, int lengthSize) {
        if (!LOADED || data == null || data.isReadOnly() || lengthSize < 1 || lengthSize > 4) return false;
        int start = data.position();
        int end = data.limit();
        int size = end - start;
        if (size <= lengthSize) return false;
        byte[] in = new byte[size];
        data.get(in);
        data.position(start);

        ByteArrayOutputStream out = new ByteArrayOutputStream(size);
        boolean changed = false;
        int pos = 0;
        while (pos < size) {
            if (pos + lengthSize > size) return false;
            int len = 0;
            for (int i = 0; i < lengthSize; i++) len = (len << 8) | (in[pos + i] & 0xFF);
            int nalStart = pos + lengthSize;
            if (len < 2 || len < 0 || nalStart + len > size) return false;
            int type = (in[nalStart] >> 1) & 0x3F;
            if (type == 63) {
                changed = true; // enhancement layer
            } else if (type == 62) {
                byte[] nal = new byte[len];
                System.arraycopy(in, nalStart, nal, 0, len);
                byte[] conv = null;
                try { conv = convertRpu(nal); } catch (Throwable t) { Log.w(TAG, "RPU convert failed", t); }
                byte[] use = conv != null ? conv : nal;
                if (conv != null) changed = true;
                writeLen(out, use.length, lengthSize);
                out.write(use, 0, use.length);
            } else {
                out.write(in, pos, lengthSize + len);
            }
            pos = nalStart + len;
        }
        if (!changed) return false;
        byte[] res = out.toByteArray();
        if (res.length > data.capacity() - start) return false;
        data.position(start);
        data.limit(start + res.length);
        data.put(res);
        data.position(start);
        data.limit(start + res.length);
        return true;
    }

    private static void writeLen(ByteArrayOutputStream out, int len, int lengthSize) {
        for (int i = lengthSize - 1; i >= 0; i--) out.write((len >> (8 * i)) & 0xFF);
    }
}
