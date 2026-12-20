package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.os.Handler;
import android.util.Log;

import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.FormatHolder;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

import java.util.List;

/**
 * Video renderer that decides how a Dolby Vision file plays, the way Plezy does:
 * <ul>
 * <li>the display takes no Dolby Vision: play the HDR10 base layer as plain HEVC, Dolby Vision data stripped;</li>
 * <li>profile 7 and the decoder takes it natively: leave it alone;</li>
 * <li>profile 7 and the decoder takes only profile 8: play it as 8.1 (see {@link DoviNative});</li>
 * <li>profile 7 with neither: plain HEVC, stripped;</li>
 * <li>profile 8 on a display without Dolby Vision: plain HEVC, stripped; otherwise as is, minus HDR10+ data
 *     (a Dolby Vision decoder and HDR10+ metadata fight over the picture).</li>
 * </ul>
 * A decoder that fails on a Dolby Vision stream gets one retry as stripped HEVC ({@link #requestStrip()}).
 */
@UnstableApi
final class DoviVideoRenderer extends MediaCodecVideoRenderer {
    private static final String TAG = "DoviVideo";
    private static final int NONE = 0, CONVERT = 1, STRIP = 2, NATIVE_DV = 3;
    private final Context appContext;
    private int mode = NONE;
    private int lengthSize = 4;
    private volatile boolean dolbyVision;
    private volatile boolean forceStrip;
    private boolean stripRetryUsed;

    DoviVideoRenderer(Context context, MediaCodecSelector selector, boolean enableDecoderFallback,
                      Handler handler, VideoRendererEventListener listener, long joiningMs) {
        super(new MediaCodecVideoRenderer.Builder(context)
            .setMediaCodecSelector(selector)
            .setAllowedJoiningTimeMs(joiningMs)
            .setEnableDecoderFallback(enableDecoderFallback)
            .setEventHandler(handler)
            .setEventListener(listener)
            .setMaxDroppedFramesToNotify(50));
        appContext = context.getApplicationContext();
    }

    /** True while a Dolby Vision stream is open and has not been stripped yet. */
    boolean canRetryStripped() {
        return dolbyVision && mode != STRIP && !stripRetryUsed;
    }

    /** After a decoder failure on Dolby Vision: play the base layer as plain HEVC from the next prepare. */
    boolean requestStrip() {
        if (!canRetryStripped()) return false;
        stripRetryUsed = true;
        forceStrip = true;
        return true;
    }

    @Override
    protected DecoderReuseEvaluation onInputFormatChanged(FormatHolder formatHolder) throws ExoPlaybackException {
        mode = NONE;
        dolbyVision = false;
        Format f = formatHolder.format;
        if (f != null && MimeTypes.VIDEO_DOLBY_VISION.equals(f.sampleMimeType)) {
            dolbyVision = true;
            lengthSize = f.initializationData.isEmpty() ? 4 : DvSanitizer.lengthSizeFromHvcc(f.initializationData.get(0));
            String codecs = f.codecs == null ? "" : f.codecs;
            boolean p7 = codecs.matches("(?i)dv(he|h1)\\.07(\\..*)?");
            boolean p8 = codecs.matches("(?i)dv(he|h1)\\.08(\\..*)?");
            boolean displayDv = displayTakesDolbyVision();
            if (p7 || p8) {
                if (forceStrip || !displayDv) {
                    mode = STRIP;
                } else if (p7) {
                    if (decoderTakes(f)) {
                        mode = NATIVE_DV;
                    } else if (DoviNative.available() && decoderTakes(profile8(f))) {
                        formatHolder.format = profile8(f);
                        mode = CONVERT;
                    } else {
                        mode = STRIP;
                    }
                } else {
                    mode = NATIVE_DV;
                }
                if (mode == STRIP) {
                    formatHolder.format = f.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs(null).build();
                }
                Log.i(TAG, "Dolby Vision " + codecs + ": " + (mode == STRIP ? "plain HEVC, Dolby Vision data stripped"
                    : mode == CONVERT ? "profile 7 -> 8.1" : "native") + " (display Dolby Vision=" + displayDv
                    + (forceStrip ? ", retry after a decoder failure" : "") + ")");
            }
        }
        return super.onInputFormatChanged(formatHolder);
    }

    private static Format profile8(Format f) {
        String level = f.codecs != null && f.codecs.length() > 8 ? f.codecs.substring(8) : ".06";
        return f.buildUpon().setCodecs("dvhe.08" + level).build();
    }

    /** Whether the active display lists Dolby Vision (read before any display-mode switch). */
    private boolean displayTakesDolbyVision() {
        try {
            android.hardware.display.DisplayManager dm = (android.hardware.display.DisplayManager)
                appContext.getSystemService(Context.DISPLAY_SERVICE);
            android.view.Display d = dm == null ? null : dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            if (d == null) return true;
            int[] types = null;
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                android.view.Display.Mode m = d.getMode();
                if (m != null) types = m.getSupportedHdrTypes();
            }
            if (types == null) {
                android.view.Display.HdrCapabilities caps = d.getHdrCapabilities();
                if (caps == null) return true;
                types = caps.getSupportedHdrTypes();
            }
            for (int t : types) if (t == android.view.Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION) return true;
            return false;
        } catch (Throwable t) {
            Log.w(TAG, "display Dolby Vision query failed", t);
            return true;
        }
    }

    private boolean decoderTakes(Format format) {
        try {
            List<MediaCodecInfo> infos = MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false);
            for (MediaCodecInfo info : infos) if (info.isFormatSupported(appContext, format)) return true;
        } catch (Throwable t) {
            Log.w(TAG, "decoder query failed", t);
        }
        return false;
    }

    @Override
    protected void onQueueInputBuffer(DecoderInputBuffer buffer) throws ExoPlaybackException {
        if (buffer.data != null && !buffer.isEncrypted()) {
            if (mode == CONVERT) DoviNative.rewriteSample(buffer.data, lengthSize);
            else if (mode == STRIP) DvSanitizer.strip(buffer.data, lengthSize, true, false);
            else if (mode == NATIVE_DV) DvSanitizer.strip(buffer.data, lengthSize, false, true);
        }
        super.onQueueInputBuffer(buffer);
    }
}
