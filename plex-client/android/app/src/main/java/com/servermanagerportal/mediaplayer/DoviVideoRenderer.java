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
 * Video renderer that plays Dolby Vision profile 7 as profile 8.1 on devices whose decoder takes
 * profile 8 (see {@link DoviNative}). Without a Dolby Vision decoder nothing changes: the player
 * keeps using the HDR10 base layer as before.
 */
@UnstableApi
final class DoviVideoRenderer extends MediaCodecVideoRenderer {
    private static final String TAG = "DoviVideo";
    private final Context appContext;
    private boolean converting;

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

    @Override
    protected DecoderReuseEvaluation onInputFormatChanged(FormatHolder formatHolder) throws ExoPlaybackException {
        converting = false;
        Format f = formatHolder.format;
        if (f != null && DoviNative.available() && MimeTypes.VIDEO_DOLBY_VISION.equals(f.sampleMimeType)
            && f.codecs != null && f.codecs.matches("(?i)dvhe\\.07(\\..*)?")) {
            String level = f.codecs.length() > 8 ? f.codecs.substring(8) : ".06";
            Format p8 = f.buildUpon().setCodecs("dvhe.08" + level).build();
            if (decoderTakes(p8)) {
                formatHolder.format = p8;
                converting = true;
                Log.i(TAG, "Dolby Vision profile 7 -> 8.1 (" + f.codecs + " -> " + p8.codecs + ")");
            } else {
                Log.i(TAG, "No Dolby Vision profile 8 decoder; playing " + f.codecs + " as is");
            }
        }
        return super.onInputFormatChanged(formatHolder);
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
        if (converting && buffer.data != null && !buffer.isEncrypted()) DoviNative.rewriteSample(buffer.data, 4);
        super.onQueueInputBuffer(buffer);
    }
}
