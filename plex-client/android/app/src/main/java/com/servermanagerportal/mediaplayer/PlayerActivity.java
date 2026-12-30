package com.servermanagerportal.mediaplayer;

import com.servermanagerportal.mediaplayer.sptv.SptvController;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.app.UiModeManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Rational;
import android.view.Display;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.StateListDrawable;
import android.content.res.ColorStateList;
import androidx.core.graphics.drawable.RoundedBitmapDrawable;
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.VideoSize;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer;
import androidx.media3.decoder.ffmpeg.FfmpegLibrary;
import androidx.media3.exoplayer.audio.AudioCapabilities;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.text.TextOutput;
import androidx.media3.exoplayer.text.TextRenderer;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.trackselection.TrackSelector;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.session.MediaSession;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;


import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

@UnstableApi
public class PlayerActivity extends AppCompatActivity implements MusicQueueHost {
    private static final String TAG = "SmpPlayerActivity";
    /** Format id of the OpenSubtitles SubtitleConfiguration, so the selector can pin it. */
    private static final String SIDECAR_TEXT_ID = "smp-sidecar";
    private static final String USER_AGENT = "StreamPilot-MediaPlayer/1.0 (Android TV; ExoPlayer)";
    private static final String PREFS = "smp_player_prefs";

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_LOGO_URL = "logoUrl";
    public static final String EXTRA_OFFSET_MS = "offsetMs";
    public static final String EXTRA_HEADERS_JSON = "headersJson";
    public static final String EXTRA_SESSION_JSON = "sessionJson";
    public static final String EXTRA_SPEED = "speed";
    public static final String EXTRA_AUTOPLAY_NEXT = "autoplayNext";
    /** SPTV (the app's own TV guide): the channel this session plays. Such a session never tells Plex anything (no timeline, no watched mark, no Continue Watching). */
    public static final String EXTRA_SPTV_CHANNEL = "sptvChannel";
    public static final String EXTRA_SPTV_LABEL = "sptvLabel";
    public static final String EXTRA_AUTO_SKIP_INTRO = "autoSkipIntro";
    public static final String EXTRA_AUTO_SKIP_CREDITS = "autoSkipCredits";
    /** Settings → Accent colour (gold, orange, red, pink, purple, blue, teal, green). */
    public static final String EXTRA_ACCENT = "accent";
    /** Settings → Skip back / forward (seconds), controls timeout (seconds), clock. */
    public static final String EXTRA_SEEK_BACK_SEC = "seekBackSec";
    public static final String EXTRA_SEEK_FORWARD_SEC = "seekForwardSec";
    public static final String EXTRA_CONTROLS_TIMEOUT_SEC = "controlsTimeoutSec";
    public static final String EXTRA_SHOW_CLOCK = "showClock";
    public static final String EXTRA_ENDED = "ended";
    public static final String EXTRA_POSITION_MS = "positionMs";
    public static final String EXTRA_ERROR = "error";
    public static final String EXTRA_PLAY_NEXT = "playNext";
    public static final String EXTRA_NEXT_RATING_KEY = "nextRatingKey";
    public static final String EXTRA_PLAY_PREVIOUS = "playPrevious";
    public static final String EXTRA_WATCHED_HANDLED = "watchedHandled";
    public static final String EXTRA_PREVIOUS_RATING_KEY = "previousRatingKey";
    public static final String EXTRA_OPEN_PERSON = "openPerson";
    /** Set by PlayerLauncher: no page is listening for the close result, so this activity starts the next / previous title itself. */
    public static final String EXTRA_NATIVE_LAUNCH = "nativeLaunch";
    /** JSON array of rating keys: the queue a native launch was started with (next / previous come from it, not from the title's neighbours). */
    public static final String EXTRA_QUEUE = "nativeQueue";
    /** Native Live TV launch: the tuned channel as JSON, so channel changes and the stop on close stay in Kotlin. */
    public static final String EXTRA_LIVE_ITEM = "nativeLiveItem";
    /** 1 / 0: a free live channel starts on its best quality or not (Settings > Live TV); absent (-1) otherwise. */
    public static final String EXTRA_LIVE_BEST = "nativeLiveBest";
    private int liveBestExtra = -1;

    private ExoPlayer player;
    private DefaultHttpDataSource.Factory httpFactory;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private View chrome;
    private View topBar;
    private View bufferingView;
    private View burnOverlay;
    private Button burnCancelBtn;
    private TextView errorView;
    @Nullable private String burnCancelSubtitleId;
    private boolean burnInProgress;
    private SeekBar seekBar;
    private TextView timeView;
    private TextView speedLabel;
    private TextView titleView;
    private ImageView logoView;
    private ImageView artView;
    /** Music: the album in a CD jewel case that opens, with the disc spinning while it plays. */
    private CdCaseView cdView;
    /** Music, gapless: the next song lined up in the player (url, its session) and the song it was asked for. */
    private String gaplessUrl;
    private String gaplessSessionJson;
    private String gaplessHeadersJson;
    private String gaplessAskedFor = "";
    /** Music: synced lyrics under the CD (Plex's LRC lyrics, when the track has them). */
    private LyricsView lyricsView;
    private String lyricsKey = "";
    private TextView upNextLabel;
    private ImageButton playPauseBtn;
    private ImageButton prevEpisodeBtn;
    private ImageButton nextEpisodeBtn;
    /** Music: love the playing song (Plex's five-star / loved rating), beside Next. */
    private ImageButton loveBtn;
    private boolean musicLoved;
    /** Music: "Track 4 · Disc 2" from the page, and the file's format worked out here ("FLAC 24-bit / 96 kHz"). */
    private String musicTrackLine = "";
    private String musicFormatLine = "";
    /** Music: the file's format as a pill, centred under the seek bar. */
    private TextView musicFormatChip;
    private Button skipIntroBtn;
    private TextView upNextKicker;
    private TextView upNextCountdown;
    private ImageView upNextArt;
    /** Holds the still, its fade and the countdown ring; shown only once the still loads. */
    private View upNextArtFrame;
    private CountdownRingView upNextRing;
    private TextView upNextMeta;
    private TextView upNextSummary;
    private Button upNextPlayBtn;
    private Button upNextCreditsBtn;
    private boolean watchCreditsChosen;
    // "Keep watching" on the More like this card: stay on the credits (or a wrongly detected ending) with the card gone.
    private TextView statsView;
    private TextView modeChipView;
    private TextView resolutionChipView;
    private TextView subtitleChipView;
    private TextView audioFxChipView;
    private TextView videoCodecChipView;
    private TextView audioCodecChipView;
    private TextView bufferLabelView;
    private boolean statsVisible;
    private TextView clockView;
    private String lastClockLabel = "";
    private Button skipCreditsBtn;
    private Button qualityBtn;
    private Button audioBtn;
    private Button subsBtn;
    private Button versionBtn;
    private Button speedBtn;
    private Button sleepBtn;
    private Button externalBtn;
    private LinearLayout upNextRow;
    /** The small end-of-video button (next episode, or Skip credits on a film) and the poster screen. */
    private View nextPill;
    private TextView nextPillTitle;
    private TextView nextPillSub;
    private View nextPillBar;
    private View nextPillMore;
    private TextView nextPillMoreText;
    private View endScreen;
    private LinearLayout endRow;
    private boolean upNextButton = true;
    private boolean upNextStripOpen;
    /** When Back last arrived as a key, so the back dispatcher does not act on it again. */
    private long backKeyAtMs;
    private boolean upNextDismissed;
    /** The poster screen came up because the video finished: Back leaves the player. */
    private boolean endScreenFinished;
    private final Map<String, String> relatedThumbs = new HashMap<>();
    private View skipRow;
    private Button pipBtn;
    private Button chaptersBtn;
    private Button zoomBtn;
    private Button delayBtn;
    private Button repeatBtn;
    private ImageView seekPreview;
    /** Neighbour frames either side of the scrub preview: two before, two after. */
    private final ImageView[] seekStrip = new ImageView[4];
    private final android.util.LruCache<Long, Bitmap> stripFrames = new android.util.LruCache<>(48);
    private View menuScrim;
    private TextView menuTitle;
    private ScrollView menuScroll;
    private LinearLayout menuList;
    private TextView metaView;
    /** Title block parts (episode / movie): code tag, episode name, muted details. Empty = plain meta. */
    private View topFade;
    private View epRow;
    private TextView epCodeView;
    private TextView epNameView;
    private TextView detailsView;
    private String partsCode = "";
    private String partsName = "";
    private String partsDetails = "";
    private boolean hasMetaParts;
    private TextView remainingView;
    private TextView endsAtView;
    private TextView seekFlashView;
    private ImageButton settingsBtn;
    private ImageButton chaptersQuickBtn;
    /** Subtitles straight from the play bar (one press instead of Settings, then Subtitles). */
    private ImageButton subsQuickBtn;
    private TextView chapterLabel;
    private TextView seekChapterView;
    private ChapterTicksView chapterTicks;
    private String metaText = "";
    private final PlayerMenuNav menuNav = new PlayerMenuNav();
    private final PlayerKeyHandler keyHandler = new PlayerKeyHandler(new PlayerKeyHandler.Host() {
        @Override
        public boolean isOptionDialogShowing() {
            return PlayerActivity.this.isOptionDialogShowing();
        }

        @Override
        public void popMenuOrClose() {
            PlayerActivity.this.popMenuOrClose();
        }

        @Override
        public boolean isStatsKey(int keyCode) {
            return PlayerActivity.this.isStatsKey(keyCode);
        }

        @Override
        public boolean statsVisible() {
            return statsVisible;
        }

        @Override
        public void toggleStatsOverlay() {
            PlayerActivity.this.toggleStatsOverlay();
        }

        @Override
        public void hideStatsOverlay() {
            PlayerActivity.this.hideStatsOverlay();
        }

        @Override
        public boolean chromeVisible() {
            // a run of channel changes keeps counting as "OSD hidden" so Up / Down go on changing channel
            return chromeVisible && !(nativeLiveItem != null && android.os.SystemClock.uptimeMillis() - liveZapAt < 5000L);
        }

        @Override
        public void setChromeVisible(boolean visible) {
            PlayerActivity.this.setChromeVisible(visible);
        }

        @Override
        public void bumpChrome() {
            PlayerActivity.this.bumpChrome();
        }

        @Override
        public boolean seekHoldActive() {
            return seekHoldDirection != 0;
        }

        @Override
        public void startSeekHold(int direction) {
            PlayerActivity.this.startSeekHold(direction);
        }

        @Override
        public void stopSeekHold() {
            PlayerActivity.this.stopSeekHold();
        }

        @Override
        public boolean isUpNextVisible() {
            return PlayerActivity.this.isUpNextVisible();
        }

        @Override
        public boolean isUpNextFocused() {
            return PlayerActivity.this.isUpNextFocused();
        }

        @Override
        public void focusUpNextControls() {
            PlayerActivity.this.focusUpNextControls();
        }

        @Override
        public boolean isNextPillVisible() {
            return nextPill != null && nextPill.getVisibility() == View.VISIBLE;
        }

        @Override
        public void openUpNextStrip() {
            PlayerActivity.this.openUpNextStrip();
        }

        @Override
        public void closeUpNextStrip() {
            PlayerActivity.this.closeUpNextStrip();
        }

        @Override
        public void dismissNextPill() {
            dismissUpNextPill();
        }

        @Override
        public boolean isEndScreenVisible() {
            return PlayerActivity.this.isEndScreenVisible();
        }

        @Override
        public void closeEndScreen() {
            PlayerActivity.this.closeEndScreen();
        }

        @Override
        public boolean playbackEndedNow() {
            return playbackEnded || (player != null && player.getPlaybackState() == Player.STATE_ENDED);
        }

        @Override
        public boolean musicMode() {
            return musicMode;
        }

        @Override
        public void finishWithResult(boolean ended, boolean playNext) {
            PlayerActivity.this.finishWithResult(ended, playNext);
        }

        @Override
        public void minimizeToBrowse() {
            PlayerActivity.this.minimizeToBrowse();
        }

        @Override
        public boolean isPlaybackConfirmTarget() {
            return PlayerActivity.this.isPlaybackConfirmTarget();
        }

        @Override
        public boolean hasChapters() {
            return !chapters.isEmpty();
        }

        @Override
        public void skipChapter(int direction) {
            PlayerActivity.this.skipChapter(direction);
        }

        @Override
        public void skipNextFromPlugin() {
            PlayerActivity.this.skipNextFromPlugin();
        }

        @Override
        public void finishForPlayPrevious() {
            PlayerActivity.this.finishForPlayPrevious();
        }

        @Override
        public boolean liveMode() {
            return liveStream;
        }

        @Override
        public void liveChannelStep(int direction) {
            PlayerActivity.this.liveChannelStep(direction);
        }

        @Override
        public boolean sptvMode() {
            return sptv();
        }

        @Override
        public void sptvChannelStep(int direction) {
            PlayerActivity.this.sptvChannelStep(direction);
        }

        @Override
        public void sptvDigit(int digit) { PlayerActivity.this.sptvDigit(digit); }

        @Override
        public void sptvLastChannel() { PlayerActivity.this.sptvLastChannel(); }

        @Override
        public void sptvInfo() { PlayerActivity.this.sptvBanner("", 7000L); }

        @Override
        public boolean sptvOkBanner() { return PlayerActivity.this.sptvOkBanner(); }

        @Override
        public void showSettingsRoot() {
            PlayerActivity.this.showSettingsRoot();
        }

        @Override
        public void applyPlayPause(boolean play) {
            PlayerActivity.this.applyPlayPause(play);
        }

        @Override
        public void togglePlayPause() {
            PlayerActivity.this.togglePlayPause();
        }

        @Override
        public boolean okShowsControlsFirst() {
            // Only while it plays: OK on a paused picture resumes at once, controls up or not.
            return okShowsControls && player != null && player.getPlayWhenReady();
        }

        @Override
        public void focusPlayPauseButton() {
            if (playPauseBtn != null) playPauseBtn.requestFocus();
        }

        @Override
        public boolean isSeekBarFocused() {
            return getCurrentFocus() == seekBar;
        }

        @Override
        public boolean hasSettingsButton() {
            return settingsBtn != null;
        }

        @Override
        public boolean trySkipFromRemote() {
            return PlayerActivity.this.trySkipFromRemote();
        }

        @Override
        public boolean seekKeysFree() {
            // Controls up but the remote is on no control (they came up from a seek): Left /
            // Right keep seeking instead of moving onto Play.
            if (!chromeVisible || isOptionDialogShowing() || isUpNextVisible()) return false;
            View focus = getCurrentFocus();
            return focus == null || !focus.isShown() || focus.getId() == R.id.player_root;
        }

        @Override
        public boolean ensureControlFocus() {
            if (!chromeVisible || isOptionDialogShowing() || isUpNextVisible() || playPauseBtn == null) return false;
            View focus = getCurrentFocus();
            if (focus != null && focus.isShown() && focus.getId() != R.id.player_root) return false;
            setChromeSubtreeFocusable(true);
            return playPauseBtn.requestFocus();
        }

        @Override
        public boolean facesNamed() {
            return !chromeVisible && facesView != null && facesView.faceCount() > 0;
        }

        @Override
        public void stepFace(int direction) {
            if (facesView != null) facesView.step(direction);
        }

        @Override
        public boolean openPickedFace() {
            return PlayerActivity.this.openPickedFace();
        }

        @Override
        public boolean tagPickedFace() {
            return PlayerActivity.this.tagPickedFace();
        }

        @Override
        public boolean facesVisible() {
            return facesView != null && facesView.getVisibility() == View.VISIBLE;
        }

        @Override
        public void clearFaces() {
            cancelWhoIsOnScreen();
        }

        @Override
        public boolean castStripVisible() {
            return isCastStripVisible();
        }

        @Override
        public boolean castStripFocused() {
            return isCastStripFocused();
        }

        @Override
        public boolean canOpenCastStrip() {
            return PlayerActivity.this.canOpenCastStrip();
        }

        @Override
        public void showCastStrip() {
            PlayerActivity.this.showCastStrip();
        }

        @Override
        public void hideCastStrip() {
            PlayerActivity.this.hideCastStrip(true);
        }
    });
    private long seekBackMs = 10_000L;
    private long seekForwardMs = 10_000L;
    private long controlsTimeoutMs = 5_000L;
    private boolean showClock = true;
    /** Settings → Plex Video Player Layout: the controls are rearranged like the official Plex player. */
    private boolean plexLayout = false;
    private PlayerPlexLayout plex;
    /** Settings > Chapters: the chapter button, name, bar ticks and scrub name. Off hides them all. */
    private boolean showChapters = true;

    private long seekStepMs(int direction) {
        return direction < 0 ? seekBackMs : seekForwardMs;
    }

    private int seekHoldDirection;
    /** Where this run of seek presses started; the flash shows the total moved from here. */
    private long seekGestureOriginMs = -1;
    private long seekHoldStartedAtMs;
    /** Taps add up: the seek is applied once, a moment after the last press is released. */
    private static final long SEEK_COMMIT_DELAY_MS = 500L;
    private final Runnable seekCommitRunnable = new Runnable() {
        @Override
        public void run() {
            seekGestureOriginMs = -1;
            if (seekHoldDirection != 0 || scrubTargetMs < 0 || player == null || finishing) return;
            seekToContent(scrubTargetMs, true);
        }
    };

    /** Holding: the step grows the longer the key is held (x1, x2, x4, x8, x16). */
    private int seekHoldMultiplier() {
        long held = android.os.SystemClock.elapsedRealtime() - seekHoldStartedAtMs;
        if (held < 1500) return 1;
        if (held < 3000) return 2;
        if (held < 5000) return 4;
        if (held < 8000) return 8;
        return 16;
    }

    private final Runnable seekHoldRunnable = new Runnable() {
        @Override
        public void run() {
            if (seekHoldDirection == 0) return;
            // Move the clock only. One seek is applied when the key is released.
            previewSeekBy(seekHoldDirection * seekStepMs(seekHoldDirection) * seekHoldMultiplier());
            flashSeek(seekHoldDirection);
            mainHandler.postDelayed(this, 250);
        }
    };
    private final Runnable hideSeekFlashRunnable = new Runnable() {
        @Override
        public void run() {
            if (seekFlashView == null) return;
            seekFlashView.animate().cancel();
            seekFlashView.animate()
                .alpha(0f)
                .setDuration(180)
                .withEndAction(() -> {
                    if (seekFlashView != null) {
                        seekFlashView.setVisibility(View.GONE);
                        seekFlashView.setAlpha(1f);
                    }
                })
                .start();
        }
    };

    private boolean playbackEnded;
    private boolean playbackError;
    /** PMS ended this session; no more timeline pings, or it would start a fresh one. */
    private volatile boolean serverTerminated;
    private int streamFallbackStage;
    /** Bumped when a new stream starts so a pending failure exit does not close a recovered player. */
    private int errorGeneration;
    private boolean finishing;
    private boolean seekingUi;
    private boolean chromeVisible = true;
    private boolean skippedIntro;
    private boolean skippedCredits;
    /** Timed Skip Intro/Credits prompt (independent of OSD chrome). */
    private static final long SKIP_CHIP_VISIBLE_MS = 10_000L;
    /** True after we've offered the chip once for the current intro/credits visit. */
    private boolean skipIntroPromptOffered;
    private boolean skipCreditsPromptOffered;
    private boolean skipIntroChipActive;
    private boolean skipCreditsChipActive;
    private final Runnable hideSkipIntroChipRunnable = () -> {
        skipIntroChipActive = false;
        applySkipChipVisibility(false, skipCreditsChipActive);
    };
    private final Runnable hideSkipCreditsChipRunnable = () -> {
        skipCreditsChipActive = false;
        applySkipChipVisibility(skipIntroChipActive, false);
    };
    @Nullable
    private WatchNext.Entry watchNextEntry;
    private long lastWatchNextAtMs;
    private long lastWatchNextPosMs = -1;
    private boolean watchNextRemoved;
    private final PlayerSessionController sessionController = new PlayerSessionController(
        this,
        new PlayerSessionController.Host() {
            @Override
            public void applyPlayPause(boolean play) {
                PlayerActivity.this.applyPlayPause(play);
            }

            @Override
            public void seekToContent(long contentMs, boolean immediate) {
                PlayerActivity.this.seekToContent(contentMs, immediate);
            }

            @Override
            public void seekByWithFlash(long deltaMs) {
                PlayerActivity.this.seekByWithFlash(deltaMs);
            }

            @Override
            public long contentPositionMs() {
                return PlayerActivity.this.contentPositionMs();
            }

            @Override
            public long contentDurationMs() {
                return PlayerActivity.this.contentDurationMs();
            }

            @Override
            public long timelineOriginMs() {
                return timelineOriginMs;
            }
        }
    );
    private boolean userPaused;
    /**
     * Ignore the OK / Play press that opened the player, and audio-focus fights with
     * the WebView theme, until the first real frames. Episodes (resume + PMS) often
     * take longer than a movie to become READY, so a short window was not enough.
     */
    private long suppressPauseUntilElapsed;
    private static final long PAUSE_SUPPRESS_MS = 8000L;
    private static final long PAUSE_SUPPRESS_AFTER_PLAY_MS = 500L;
    private long lastToggleElapsedMs;
    private long pendingSeekMs;
    /** Content time already skipped by a transcode URL offset. Player time starts at 0. */
    private long timelineOriginMs;
    /** Resume offset passed with the current transcode. Cleared once the timeline is checked. */
    private long transcodeAnchorMs;
    private long scrubTargetMs = -1;
    /** Keep the bar on the scrubbed time until playback catches up. */
    private long scrubHoldUntilMs;
    private long pendingTranscodeSeekMs = -1;
    private long lastSeekTargetMs = -1;
    private long lastSeekAtMs;
    /** One HTTP failure after a seek can reload the stream. A second one is shown. */
    private boolean seekRecoveryUsed;
    /** Audio output died mid-playback (AudioTrack write failed, e.g. older Shield firmware). Rebuilt in place, a few times. */
    private int audioSinkRecoveries;
    /** The video renderer that decides how Dolby Vision plays (profile 7 / 8.1 / stripped), for one retry on a decoder failure. */
    private DoviVideoRenderer dviRenderer;
    /** Bitstream is on but the platform did not list TrueHD, so it was offered to the sink anyway. */
    private boolean forcedBitstream;
    /** That attempt failed once: TrueHD / DTS go back to being decoded by FFmpeg. */
    private boolean bitstreamForceFailed;
    /** Resume offset handed to a Direct Play file (checked once it is READY). */
    private long directStartMs;
    /** Already asked for an HLS stream because the Direct Play file cannot seek. */
    private boolean unseekableRemuxTried;
    /** The previous playlist 404s while a replacement stream is opening. Ignore that. */
    private boolean streamSwapInFlight;
    private float playbackSpeed = 1f;
    private boolean autoplayNext = true;
    private String sptvChannel = "";
    /** What SPTV does when this player closes: 0 nothing, 1 the channel carries on with its next programme, 2 / 3 channel up / down. */
    private int sptvAction;
    private boolean sptv() { return sptvChannel != null && !sptvChannel.isEmpty(); }
    private boolean autoSkipIntro;
    private boolean autoSkipCredits;
    /** off | manual | auto — prefer over autoSkip* booleans. */
    private String skipIntroMode = "manual";
    private String skipCreditsMode = "manual";
    private int rewindOnResumeSec;
    private boolean okShowsControls = true;
    private long pausePositionMs = -1;
    private int audioBoost = 100;
    private String burnSubtitles = "auto";
    private int subtitleDelayMs;
    /** Extra offset from voice-activity auto-sync (external SRT only). */
    private int subtitleAutoSyncOffsetMs;
    private boolean subtitleAutoSync;
    private boolean subtitleAutoSyncAvailable;
    private boolean audioPassthrough;
    /** Settings → Auto-lower quality: step down by itself instead of asking once. */
    private boolean autoQuality;
    private long lastAutoQualityDropAt;
    private static final long AUTO_QUALITY_COOLDOWN_MS = 20_000;
    private int cinemaTrailerCount;
    private final OffsettingSubtitleDecoderFactory subtitleDecoderFactory = new OffsettingSubtitleDecoderFactory();
    private long sleepUntilElapsedRealtime;
    private boolean sleepEndOfEpisode;
    /** Remaining play-next transitions before sleep stops (persisted across episodes). */
    private int sleepEpisodesRemaining;
    private boolean sleepEpisodeLimit;
    private boolean sleepAtCredits;
    private final List<OptionItem> relatedItems = new ArrayList<>();
    /** One person in the cast strip (from the session's "cast"). */
    private static final class CastMember {
        final String id;
        final String name;
        final String role;
        final String thumb;

        CastMember(String id, String name, String role, String thumb) {
            this.id = id;
            this.name = name;
            this.role = role;
            this.thumb = thumb;
        }
    }
    private final List<CastMember> castMembers = new ArrayList<>();
    /**
     * Who's on screen's list: the show's whole cast (the strip shows 24). Anyone missing from it
     * can never be named, which is most of the roster on a wrestling show. Falls back to castMembers.
     */
    private final List<CastMember> faceCastMembers = new ArrayList<>();
    private static final int FACE_CAST_MAX = 100;
    private View castPanel;
    private LinearLayout castRow;
    /** Names the cards were built from; rebuild only when the cast changes. */
    private String castBuiltFor = "";
    /** Cast photos already cropped round, by URL, so reopening the strip never refetches. */
    private final Map<String, Bitmap> castPhotos = new HashMap<>();
    /** OK on a cast card: JSON {id,name,thumb} handed back to the app on close. */
    @Nullable
    private String openPersonJson;
    /** Settings → Who's on screen: name the faces in the paused frame. */
    private boolean whoIsOnScreen;
    /** Settings > Who's on screen = Button on pause: scan only when the button is pressed. */
    private boolean whoIsOnScreenManual;
    private Button facesBtn;
    /** Settings > Player info chips: the Direct Play / resolution / codec chips and the buffered time. */
    private boolean showInfoChips = true;

    private void applyInfoChipsVisibility() {
        View badges = findViewById(R.id.player_osd_badges);
        if (badges != null) badges.setVisibility(showInfoChips ? View.VISIBLE : View.GONE);
        if (!showInfoChips && bufferLabelView != null) bufferLabelView.setVisibility(View.GONE);
    }
    /** The player was built untunneled for the faces (false on TV for 4K: they can't run there). */
    private boolean facesUntunneled;
    @Nullable
    private WhoIsOnScreen faceEngine;
    private FaceLabelsView facesView;
    private final Runnable whoIsOnScreenRunnable = this::runWhoIsOnScreen;
    /** Cast strip photos are 72dp circles; this is plenty and keeps two dozen of them small. */
    private static final int CAST_PHOTO_MAX_SIDE = 240;
    /** Who's on screen reads faces from photos shrunk to 320; decode a little above that. */
    private static final int FACE_PHOTO_MAX_SIDE = 480;
    /** Wait this long after a pause, so a quick pause and play never starts the work. */
    private static final long WHO_IS_ON_SCREEN_DELAY_MS = 700L;
    /** Consecutive seconds in STATE_BUFFERING while play-when-ready (stall nudge). */
    private int bufferingStreakSec;
    private boolean qualityNudgeOffered;
    private static final String[] QUALITY_LADDER = {
        "original", "1080-20", "1080-12", "1080-8", "720-4", "720-2", "480-1.5", "360-0.7"
    };

    private String currentUrl = "";
    /** What PMS reports this HLS session is doing ("Transcoding video, audio" / "Direct Stream"); empty until known. */
    private String transcodeDetail = "";
    /** The stream URL transcodeDetail belongs to; a new URL clears it and asks again. */
    private String transcodeDetailUrl = "";
    private int transcodeDetailGen = 0;
    private String headersJson = "";
    private String qualityId = "";
    private String audioStreamId = "";
    private String subtitleStreamId = "";
    private int mediaIndex;
    private long durationHintMs;
    private long introStartMs = -1;
    private long introEndMs = -1;
    private long creditsStartMs = -1;
    /** The credits start was read off the picture (Plex has no marker): the button uses it, automatic skipping never does. */
    private boolean creditsDetected;
    private boolean creditsSearched;
    private final java.util.concurrent.atomic.AtomicBoolean creditsSearchCancel = new java.util.concurrent.atomic.AtomicBoolean();
    private long creditsEndMs = -1;
    /** Plex marked the credits as the last thing in the file. */
    private boolean creditsFinal;
    /** Every stretch of credits, when there is more than one: {start, end, final}. The fields above are the one in play. */
    private final java.util.List<long[]> creditsList = new java.util.ArrayList<>();
    private long firstCreditsStartMs = -1;
    private String nextRatingKey = "";
    private String previousRatingKey = "";
    private String nextTitle = "";
    private String nextThumbUrl = "";
    /** "S2 · E5 · 42m" and a short synopsis for the Up Next card. */
    private String nextMeta = "";
    private String nextSummary = "";
    private String loadedUpNextThumb = "";
    private String streamMode = "";
    private boolean liveStream = false;
    private String liveDebug = "";
    private int streamWidth;
    private int streamHeight;
    private int streamBitrate;
    private String streamVideoCodec = "";
    private String streamAudioCodec = "";
    private String streamContainer = "";
    private String streamResolution = "";
    private String ratingKey = "";
    private String showKey = "";
    private String titleText = "";
    private String subtitleText = "";
    private String logoUrl = "";
    private String artUrl = "";
    /** Music: the artist picture for the CD print. */
    private String discUrl = "";
    private String loadedDiscUrl = "";
    /** Music: the album (for its other artwork on the open sleeve). */
    private String albumKey = "";
    private String loadedBookletAlbum = "";
    private boolean musicMode;
    private boolean minimized;
    private String pendingLogoUrl = "";
    private String loadedLogoUrl = "";
    private String loadedArtUrl = "";
    private int logoLoadGeneration;
    private final ExecutorService logoExecutor = Executors.newSingleThreadExecutor();
    /**
     * Plex timeline / scrobble pings. App-wide, not shut down with the activity: the final
     * "stopped" (and watched scrobble) is queued as the player closes for the next episode,
     * and onDestroy's shutdownNow() on logoExecutor used to cancel it — so Plex kept showing
     * the finished episode as playing until its session timed out.
     */
    private static final ExecutorService TIMELINE_EXECUTOR = Executors.newSingleThreadExecutor();
    /**
     * Newest routine timeline ping not yet sent. A slow server (4s timeouts) once let a ping
     * every 5s queue up behind each other, so by the end of an episode the pings still going
     * out were from ~2/3 through and Plex showed the last third unwatched. Only the newest
     * waits; stop and scrobble skip it.
     */
    private static final AtomicReference<Runnable> PENDING_ROUTINE_PING = new AtomicReference<>();
    /** Transcode seek decision calls: kept off the timeline queue so a slow ping can't delay one. */
    private static final ExecutorService SEEK_EXECUTOR = Executors.newSingleThreadExecutor();

    private final List<OptionItem> qualities = new ArrayList<>();
    private final List<OptionItem> audioTracks = new ArrayList<>();
    private final List<OptionItem> subtitles = new ArrayList<>();
    private final List<OptionItem> versions = new ArrayList<>();
    private final List<OptionItem> chapters = new ArrayList<>();
    private String previewThumbTemplate = "";
    private int previewMisses = 0;
    private float videoFrameRate;
    private boolean nightMode;
    private boolean matchFrameRate = true;
    /** Last Surface/window frame-rate apply — avoid re-switching HDMI every session tick. */
    private float appliedSurfaceFps = Float.NaN;
    private boolean appliedSurfaceMatch;
    /** Soft A/V resync after a display-mode switch settles. */
    /** When the refresh rate was switched before the picture was up; 0 = no resync owed. */
    private long frameRateSwitchedAtMs;
    /** An HDMI mode switch can take a couple of seconds to settle. */
    private static final long HDMI_SETTLE_MS = 2500;
    private final Runnable frameRateResyncRunnable = new Runnable() {
        @Override
        public void run() {
        if (player == null || finishing || userPaused || scrubTargetMs >= 0) return;
        if (!player.isPlaying() && !player.getPlayWhenReady()) return;
        // a resume seek still to come: resync after it, not at the opening frame
        if (playThenSeekMs > 0) {
            mainHandler.postDelayed(this, 500);
            return;
        }
        try {
            long pos = Math.max(0, player.getCurrentPosition());
            player.seekTo(pos);
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
    };
    /** ElapsedRealtime when mid-playback buffering began; 0 = not buffering. */
    private long bufferingStartedAtMs;
    private int subtitleSizePct = 100;
    private String subtitleColor = "#ffffff";
    private String subtitleBackground = "none";
    private String subtitlePosition = "bottom";
    private volatile int previewGeneration;
    private final DelayAudioProcessor delayAudioProcessor = new DelayAudioProcessor();
    private float videoZoom = 1f;
    private boolean videoFill;
    private int audioDelayMs;
    private int repeatMode;
    private String sidecarSubtitleUrl = "";
    private String sidecarSubtitleCodec = "";
    @Nullable private String pendingSidecarDownloadId;
    private boolean subtitleSearchPending;
    private boolean applyingTextTracks;
    private boolean applyingAudioTracks;
    private final PlexTimelineReporter timelineReporter = new PlexTimelineReporter(USER_AGENT);
    private int timelineKeepAliveTicks;

    private final Runnable hideChromeRunnable = () -> {
        if (isOptionDialogShowing()) return;
        setChromeVisible(false);
    };
    private final Runnable clearSwapRunnable = () -> {
        streamSwapInFlight = false;
        flushPendingTranscodeSeek();
    };
    /**
     * Resume target. Opening the file already at this time shows that frame and
     * then the clock never moves. Start at 0, and seek only after frames advance.
     */
    private long playThenSeekMs = -1;
    private boolean playThenSeekArmed;
    /** True once this open has produced a picture, even if isPlaying never flips. */
    private boolean resumeFrameSeen;
    private final Runnable playThenSeekRunnable = () -> {
        if (player == null || finishing || playThenSeekMs <= 0) return;
        if (userPaused) {
            playThenSeekArmed = false;
            return;
        }
        long target = playThenSeekMs;
        playThenSeekMs = -1;
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC);
        player.seekTo(target);
        player.setSeekParameters(SeekParameters.DEFAULT);
        player.setPlayWhenReady(true);
        try {
            player.play();
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    };
    /** Position when the resume kick was armed — only remux if it stays frozen. */
    private long resumeKickArmPosMs = -1;
    /** After resume/seek, some SoCs show a still frame with playWhenReady stuck ineffective. */
    private final Runnable resumePlayKickRunnable = () -> {
        // A short focus loss (Assistant, notification) holds playback on purpose.
        // The frozen clock is not a stuck decoder, so do not kick or remux.
        if (player == null || userPaused || finishing || focusSuppressed()) {
            resumeKickArmPosMs = -1;
            return;
        }
        // isPlaying never arrived. The opening frame is enough — seek to the
        // resume point on the file already open. Do not start another session.
        if (playThenSeekMs > 0) {
            player.setPlayWhenReady(true);
            try {
                player.play();
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            if (!playThenSeekArmed && (resumeFrameSeen || player.getPlaybackState() == Player.STATE_READY)) {
                armPlayThenSeek();
            }
            resumeKickArmPosMs = -1;
            return;
        }
        player.setPlayWhenReady(true);
        try {
            player.play();
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        resumeKickArmPosMs = -1;
    };
    private final Runnable directSeekRunnable = () -> {
        if (player == null || scrubTargetMs < 0) return;
        player.seekTo(Math.max(0, scrubTargetMs - timelineOriginMs));
        emitProgress("playing");
    };
    /** A transcode seek paused playback to wait for the restarted stream. */
    private boolean transcodeSeekWaiting;
    private final Runnable seekHoldSafetyRunnable = () -> {
        if (!transcodeSeekWaiting || player == null) return;
        transcodeSeekWaiting = false;
        if (!userPaused) player.setPlayWhenReady(true);
    };
    private final Runnable transcodeSeekRunnable = () -> {
        long target = pendingTranscodeSeekMs;
        pendingTranscodeSeekMs = -1;
        if (target < 0) return;
        markStreamSwap();
        // Pause only. stop()/clear here left Exo idle with a spinner and no playlist
        // while JS restarted PMS; the new URL never started playing.
        if (player != null && !userPaused) {
            transcodeSeekWaiting = true;
            player.setPlayWhenReady(false);
            mainHandler.removeCallbacks(seekHoldSafetyRunnable);
            mainHandler.postDelayed(seekHoldSafetyRunnable, 20000);
        }
        if (!nativeTranscodeSeek(target)) {
            requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex, target, "seek");
        }
    };
    /** Bumped per native transcode seek, so only the latest one swaps the stream. */
    private int nativeSeekGen;

    /**
     * Restart the open transcode at the seek target from here, without the WebView. Behind
     * this activity the page is hidden and its timers don't run, so a seek routed through JS
     * often never came back (the picture froze, then jumped back). Same session, new offset,
     * after PMS's decision call.
     */
    private boolean nativeTranscodeSeek(long targetMs) {
        final String next = PlaybackUrls.withTranscodeOffset(currentUrl, Math.max(0L, targetMs) / 1000L);
        final String decision = PlaybackUrls.transcodeDecisionUrl(next);
        if (next == null || decision == null) return false;
        final int gen = ++nativeSeekGen;
        final String headers = headersJson;
        setBufferingVisible(true);
        SEEK_EXECUTOR.execute(() -> {
            timelineReporter.httpPing(decision, null, "GET");
            mainHandler.post(() -> {
                if (gen != nativeSeekGen || finishing || player == null) return;
                applyUpdateSrc(next, headers, targetMs, true);
            });
        });
        return true;
    }
    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            updateProgressUi();
            updateWallClock();
            selectCredits();
            maybeFindCredits();
            notePlayback(false);
            maybeAutoSkip();
            maybeShowUpNext();
            if (statsVisible) refreshStatsOverlay();
            maybeSleepTimer();
            maybeQualityNudge();
            String state = "paused";
            if (player != null && player.isPlaying()) state = "playing";
            else if (player != null && player.getPlaybackState() == Player.STATE_BUFFERING) state = "buffering";
            emitProgress(state);
            timelineKeepAliveTicks += 1;
            if (timelineKeepAliveTicks % 5 == 0) PlayerBridge.get().keepHostWebViewAlive();
            mainHandler.postDelayed(this, 1000);
        }
    };
    private final Runnable progressEmitRunnable = new Runnable() {
        @Override
        public void run() {
            if (player != null && player.isPlaying()) {
                emitProgress("playing");
            }
            if (minimized) chipChanged();
            mainHandler.postDelayed(this, minimized ? 1000 : 5000);
        }
    };

    private static final String SUBTITLE_SEARCH_ID = "__search__";

    private static final class OptionItem {
        final String id;
        final String label;
        final String url;
        final String language;
        final String codec;
        /** Index among subtitles muxed into the file; -1 for sidecars / unknown. */
        int embeddedOrdinal = -1;
        /** OpenSubtitles hit PMS has yet to download; url is empty until JS resolves it. */
        String downloadKey = "";
        /** Audio: Plex channel count (6 = 5.1); 0 when unknown. */
        int channels;

        OptionItem(String id, String label) {
            this(id, label, "", "", "");
        }

        OptionItem(String id, String label, String url) {
            this(id, label, url, "", "");
        }

        OptionItem(String id, String label, String url, String language, String codec) {
            this.id = id;
            this.label = label;
            this.url = url == null ? "" : url;
            this.language = language == null ? "" : language;
            this.codec = codec == null ? "" : codec;
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        // Before super/inflate: drawables read ?attr/playerAccent from this overlay.
        applyAccentOverlay(getIntent() == null ? null : getIntent().getStringExtra(EXTRA_ACCENT));
        readUserPreferences(getIntent());
        super.onCreate(savedInstanceState);
        overridePendingTransition(0, 0);
        PlayerBridge.get().attachActivity(this);
        PlaybackCover.hideSoon();
        timelineReporter.terminationListener = (code, text) -> mainHandler.post(() -> onServerTerminated(text));        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
            WindowInsetsControllerCompat insets = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            if (insets != null) {
                insets.hide(WindowInsetsCompat.Type.systemBars());
                insets.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
            setContentView(R.layout.activity_player);
            bindViews();

            Intent intent = getIntent();
            nativeLiveItem = intent.getStringExtra(EXTRA_LIVE_ITEM);
            liveBestExtra = intent.getIntExtra(EXTRA_LIVE_BEST, -1);
            if (nativeLiveItem != null) showLiveBanner(nativeLiveItem);
            currentUrl = intent.getStringExtra(EXTRA_URL);
            String title = intent.getStringExtra(EXTRA_TITLE);
            titleText = title == null ? "" : title.trim();
            String extraLogo = intent.getStringExtra(EXTRA_LOGO_URL);
            logoUrl = extraLogo == null ? "" : extraLogo.trim();
            pendingSeekMs = Math.max(0, intent.getIntExtra(EXTRA_OFFSET_MS, 0));
            headersJson = intent.getStringExtra(EXTRA_HEADERS_JSON);
            playbackSpeed = intent.getFloatExtra(EXTRA_SPEED, 1f);
            autoplayNext = intent.getBooleanExtra(EXTRA_AUTOPLAY_NEXT, true);
            sptvChannel = intent.getStringExtra(EXTRA_SPTV_CHANNEL);
            if (sptvChannel == null) sptvChannel = "";
            if (sptv()) autoplayNext = false; // the channel, not Plex's neighbours, decides what comes next
            if (sptv()) mainHandler.postDelayed(() -> { if (!finishing) sptvBanner("", 6000L); }, 1200); // the channel's banner: number, name, now and next
            stillWatchingAfter = intent.getIntExtra("stillWatchingAfter", 3);
            // an episode that follows an autoplay within half a minute carries the streak on; any other start (the user's own) begins a new one
            if (android.os.SystemClock.elapsedRealtime() - autoplayAt > 30000L) autoplayStreak = 0;
            autoSkipIntro = intent.getBooleanExtra(EXTRA_AUTO_SKIP_INTRO, false);
            autoSkipCredits = intent.getBooleanExtra(EXTRA_AUTO_SKIP_CREDITS, false);
            skipIntroMode = autoSkipIntro ? "auto" : "manual";
            skipCreditsMode = autoSkipCredits ? "auto" : "manual";
            applySessionJson(intent.getStringExtra(EXTRA_SESSION_JSON));
            String sessionAudio = audioStreamId;
            String sessionSub = subtitleStreamId;
            restoreAvPrefs();
            restoreSleepPrefs();
            bufferingStreakSec = 0;
            qualityNudgeOffered = false;
            boolean avChanged = !String.valueOf(sessionAudio).equals(String.valueOf(audioStreamId))
                || !String.valueOf(sessionSub).equals(String.valueOf(subtitleStreamId));
            PlayerBridge.get().keepHostWebViewAlive();
            flashModeChip();

            if (currentUrl == null || currentUrl.trim().isEmpty()) {
                Log.e(TAG, "Missing playback url");
                finishWithResult(false, false);
                return;
            }
            currentUrl = currentUrl.trim();
            absorbTimelineFromUrl(currentUrl);
            applyTitleChrome();
            syncSidecarToSelectedSubtitle();

            Map<String, String> headers = headersWithCookies(currentUrl, PlaybackUrls.parseHeaders(headersJson));
            headers.put("Accept-Encoding", "identity");

            httpFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(USER_AGENT)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(8_000)
                .setReadTimeoutMs(15_000)
                .setDefaultRequestProperties(headers);

            // DefaultDataSource covers file:// (offline downloads) and http(s).
            DefaultDataSource.Factory dataSourceFactory = new DefaultDataSource.Factory(this, httpFactory);
            boolean localPlayback = PlaybackUrls.isLocalPlaybackUrl(currentUrl);

            // Direct Play of a 20–80 Mbps file only held ~1.5s / 4MB before, so a brief
            // LAN hitch stalled playback for 2–3 seconds. Keep a real buffer on the
            // network path; local files stay small. minBuffer must stay >= the
            // playback / rebuffer start thresholds or LoadControl throws.
            // A flat 48MB held under 4s of a 100 Mbps 4K remux, so every Wi-Fi dip
            // rebuffered. Size the byte cap from the stream bitrate and the heap the
            // device actually grants (largeHeap), and wait a little longer before
            // (re)starting very heavy files so the buffer has something to absorb peaks.
            int targetBytes = localPlayback ? 4 * 1024 * 1024 : networkBufferBytes(streamBitrate);
            boolean heavyStream = !localPlayback && streamKbps(streamBitrate) >= 60_000;
            DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    localPlayback ? 2_500 : 15_000,
                    localPlayback ? 10_000 : 50_000,
                    localPlayback ? 500 : (heavyStream ? 4_000 : 2_500),
                    localPlayback ? 1_000 : (heavyStream ? 8_000 : 5_000)
                )
                .setTargetBufferBytes(targetBytes)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();

            DefaultExtractorsFactory extractorsFactory = new DefaultExtractorsFactory();

            DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(this) {
                @Override
                protected void buildVideoRenderers(
                    Context context,
                    int extensionRendererMode,
                    MediaCodecSelector mediaCodecSelector,
                    boolean enableDecoderFallback,
                    Handler eventHandler,
                    androidx.media3.exoplayer.video.VideoRendererEventListener eventListener,
                    long allowedVideoJoiningTimeMs,
                    ArrayList<Renderer> out
                ) {
                    // Dolby Vision profile 7 plays as profile 8.1 (as Kodi does); everything else is the stock renderer
                    dviRenderer = new DoviVideoRenderer(context, mediaCodecSelector, enableDecoderFallback,
                        eventHandler, eventListener, allowedVideoJoiningTimeMs);
                    out.add(dviRenderer);
                }

                @Override
                protected AudioSink buildAudioSink(
                    Context context,
                    boolean enableFloatOutput,
                    boolean enableAudioTrackPlaybackParams
                ) {
                    // Bitstream on: some TVs / receivers (and Android's channel-mask list for them) leave
                    // TrueHD out of what they report even though they play it, which sent TrueHD + Atmos
                    // through FFmpeg as PCM. Plex and Kodi try the bitstream anyway: so do we, once.
                    AudioCapabilities forced = null;
                    forcedBitstream = false;
                    if (audioPassthrough && !bitstreamForceFailed) {
                        try {
                            AudioAttributes probe = new AudioAttributes.Builder()
                                .setUsage(C.USAGE_MEDIA)
                                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                                .build();
                            AudioCapabilities detected = AudioCapabilities.getCapabilities(
                                context, probe, null, Collections.<Integer>emptyList());
                            Log.i(TAG, "Audio output capabilities: " + detected);
                            // Also when TrueHD is listed: the platform often lists it only for channel layouts
                            // that miss a 7.1 / Atmos stream, which fell back to PCM just the same.
                            {
                                int[] known = {
                                    C.ENCODING_PCM_16BIT, C.ENCODING_AC3, C.ENCODING_E_AC3, C.ENCODING_E_AC3_JOC,
                                    C.ENCODING_DTS, C.ENCODING_DTS_HD, C.ENCODING_AC4,
                                };
                                ArrayList<Integer> have = new ArrayList<>();
                                for (int enc : known) if (detected.supportsEncoding(enc)) have.add(enc);
                                have.add(C.ENCODING_DOLBY_TRUEHD);
                                int[] list = new int[have.size()];
                                for (int i = 0; i < list.length; i++) list[i] = have.get(i);
                                forced = new AudioCapabilities(list, Math.max(8, detected.getMaxChannelCount()));
                                forcedBitstream = true;
                                Log.i(TAG, "Offering TrueHD to the output with any channel layout (bitstream is on)");
                            }
                        } catch (Throwable error) {
                            Log.w(TAG, "Audio capability check failed", error);
                        }
                    }
                    DefaultAudioSink.Builder sinkBuilder = forced != null
                        ? new DefaultAudioSink.Builder().setAudioCapabilities(forced)
                        : new DefaultAudioSink.Builder(context);
                    AudioSink sink = sinkBuilder
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .setAudioProcessors(new AudioProcessor[] { delayAudioProcessor })
                        .build();
                    if (audioPassthrough && !forcedBitstream) return sink;
                    // Bitstream off: never hand TrueHD / DTS to HDMI (that hard-crashed boxes whose
                    // TV claimed support it did not have). FFmpeg decodes them to PCM instead.
                    return new ForwardingAudioSink(sink) {
                        @Override
                        public boolean supportsFormat(Format format) {
                            return !blocksBitstream(format) && super.supportsFormat(format);
                        }

                        @Override
                        public int getFormatSupport(Format format) {
                            return blocksBitstream(format)
                                ? AudioSink.SINK_FORMAT_UNSUPPORTED
                                : super.getFormatSupport(format);
                        }
                    };
                }

                @Override
                protected void buildAudioRenderers(
                    Context context,
                    int extensionRendererMode,
                    MediaCodecSelector mediaCodecSelector,
                    boolean enableDecoderFallback,
                    AudioSink audioSink,
                    Handler eventHandler,
                    AudioRendererEventListener eventListener,
                    ArrayList<Renderer> out
                ) {
                    // Bitstream off: hide any platform TrueHD / DTS decoder too (the same crash), so
                    // those tracks always go to FFmpeg below.
                    // AAC / HE-AAC: many TV and Fire TV decoders downmix 5.1 AAC to stereo. Decode it with
                    // FFmpeg instead (as Kodi does) so the channels stay.
                    boolean aacViaFfmpeg = false;
                    try {
                        aacViaFfmpeg = FfmpegLibrary.isAvailable() && FfmpegLibrary.supportsFormat(MimeTypes.AUDIO_AAC)
                            && !PlaybackUrls.isTranscodeUrl(currentUrl);
                    } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                    final boolean hideAac = aacViaFfmpeg;
                    MediaCodecSelector selector = (mimeType, requiresSecureDecoder, requiresTunnelingDecoder) ->
                        ((!audioPassthrough && isBitstreamOnlyMime(mimeType)) || (hideAac && MimeTypes.AUDIO_AAC.equals(mimeType)))
                            ? java.util.Collections.emptyList()
                            : mediaCodecSelector.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
                    super.buildAudioRenderers(context, extensionRendererMode, selector,
                        enableDecoderFallback, audioSink, eventHandler, eventListener, out);
                    // After the platform renderer: TrueHD / DTS still go out as bitstream when the
                    // TV or receiver takes them; otherwise FFmpeg decodes them here (as Kodi does)
                    // instead of the file needing a server transcode. Video is untouched.
                    try {
                        if (FfmpegLibrary.isAvailable()) {
                            out.add(new FfmpegAudioRenderer(eventHandler, eventListener, audioSink));
                            Log.i(TAG, "FFmpeg audio decoder " + FfmpegLibrary.getVersion()
                                + " (truehd=" + FfmpegLibrary.supportsFormat(MimeTypes.AUDIO_TRUEHD)
                                + ", dts=" + FfmpegLibrary.supportsFormat(MimeTypes.AUDIO_DTS)
                                + ", dts-hd=" + FfmpegLibrary.supportsFormat(MimeTypes.AUDIO_DTS_HD) + ")");
                        } else {
                            Log.w(TAG, "FFmpeg audio decoder not available");
                        }
                    } catch (Throwable error) {
                        Log.w(TAG, "FFmpeg audio decoder failed to load", error);
                    }
                }

                @Override
                protected void buildTextRenderers(
                    Context context,
                    TextOutput output,
                    Looper outputLooper,
                    int extensionRendererMode,
                    ArrayList<Renderer> out
                ) {
                    out.add(new TextRenderer(output, outputLooper, subtitleDecoderFactory));
                }
            }
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
                .setEnableDecoderFallback(true);

            AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();

            // TV: tunneled video+audio keeps lip-sync on many SoCs (Plex-style). Phone
            // stays untunneled — overlays and some codecs are happier without it.
            DefaultTrackSelector trackSelector = new DefaultTrackSelector(this);
            // Who's on screen copies the paused picture off the surface, which tunneled video never
            // fills, so it plays untunneled, but never for 4K / HDR / Dolby Vision: those can need
            // tunneling to decode at all (4K Dolby Vision failed with Error 0xe without it).
            // Playback always wins; on those files the faces simply don't run.
            boolean bigVideo = streamHeight > 1100 || "4k".equalsIgnoreCase(streamResolution);
            facesUntunneled = whoIsOnScreen && !bigVideo;
            // Bitstream output plays untunneled too (like Kodi): a tunneled track hands audio to the
            // TV's own sync path, which on a Shield can lock the remote's volume. 4K still tunnels.
            boolean passthroughUntunneled = audioPassthrough && !bigVideo;
            if (isTelevision() && !facesUntunneled && !passthroughUntunneled) {
                trackSelector.setParameters(
                    trackSelector.buildUponParameters().setTunnelingEnabled(true)
                );
            }

            // Home trailers are an adaptive HLS ladder: start on the best rendition, not the lowest the estimator guesses
            if (liveBestExtra == 1 || (liveBestExtra != 0 && currentUrl != null && currentUrl.contains("provider.plex.tv"))) {
                trackSelector.setParameters(trackSelector.buildUponParameters()
                    .setForceHighestSupportedBitrate(true).setMaxVideoSize(Integer.MAX_VALUE, Integer.MAX_VALUE).setMaxVideoBitrate(Integer.MAX_VALUE));
            }

            // handleAudioFocus: pause for calls / other apps / Assistant and duck for
            // short prompts. Becoming noisy: pause when headphones or BT audio drop.
            player = new ExoPlayer.Builder(this, renderersFactory)
                .setTrackSelector(trackSelector)
                // MkvSeekIndexDataSource: MKVs whose index sits behind a second SeekHead stay seekable.
                .setMediaSourceFactory(new DefaultMediaSourceFactory(
                    new MkvSeekIndexDataSource.Factory(dataSourceFactory), extractorsFactory))
                .setLoadControl(loadControl)
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(localPlayback ? C.WAKE_MODE_LOCAL : C.WAKE_MODE_NETWORK)
                .build();
            player.setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT);
            owpPlayerReady();
            // Snap to the nearest keyframe so a seek does not download a long gap.
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC);
            applySpeed(playbackSpeed);
            applyNightMode();
            applyRepeatMode();
            applyAudioDelay(false);
            applyVideoZoom();
            applySubtitleDelay();

            PlayerView playerView = findViewById(R.id.player_view);
            playerView.setPlayer(player);
            playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER);
            playerView.setKeepScreenOn(true);
            playerView.setOnClickListener(v -> toggleChrome());
            applySubtitleLook(playerView);
            applyFrameRate(playerView);

            // If saved AV prefs need a different stream (image-sub burn, etc.), do NOT
            // prepare the opener URL first — swapping mid MediaCodec init hard-crashes
            // some Android TV SoCs. Wait for JS updateSrc instead.
            boolean needsAvRebuild = false;
            if (avChanged) {
                OptionItem restoredSub = findSubtitleOption(subtitleStreamId);
                boolean burn = subtitleNeedsBurn(restoredSub);
                // Text subs on Direct Play only need a track select — safe to prepare now.
                needsAvRebuild = burn || !PlaybackUrls.isDirectPlayUrl(currentUrl);
            }

            wirePlayerListener();
            sessionController.start(player);
            wireControls();
            if (plexLayout) {
                plex = new PlayerPlexLayout(this, new PlayerPlexLayout.Host() {
                    @Override public void openAudio() { if (audioBtn != null) audioBtn.performClick(); }
                });
                plex.apply();
                
                applyTitleChrome();
                updateModeChip();
            }
            updateActionVisibility();
            updateChipLabels();
            bumpChrome();
            // Do not focus Play yet: the OK that launched us is still in the queue.
            if (playerView != null) playerView.requestFocus();

            if (needsAvRebuild) {
                Log.i(TAG, "Deferring prepare for AV rebuild url=" + PlaybackUrls.summarizeUrl(currentUrl));
                userPaused = false;
                armPauseSuppress();
                player.setPlayWhenReady(true);
                setBufferingVisible(true);
                long offset = pendingSeekMs;
                requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex, offset);
            } else {
                Log.i(TAG, "Starting ExoPlayer url=" + PlaybackUrls.summarizeUrl(currentUrl));
                userPaused = false;
                armPauseSuppress();
                queueStartPosition(currentUrl, pendingSeekMs);
                pendingSeekMs = 0;
                player.setPlayWhenReady(true);
                player.prepare();
                try {
                    player.play();
                } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                applyAudioTrackPreference();
                applyTextTrackPreference();
                if (avChanged) notifyTracksOnlyChange();
            }
            // A second start (new source, retry) must not add a second 1s loop beside the first.
            mainHandler.removeCallbacks(tickRunnable);
            mainHandler.removeCallbacks(progressEmitRunnable);
            mainHandler.post(tickRunnable);
            mainHandler.postDelayed(progressEmitRunnable, 5000);
            updatePipVisibility();
        } catch (Throwable t) {
            Log.e(TAG, "PlayerActivity failed to start", t);
            playbackError = true;
            String detail = t.getClass().getSimpleName();
            if (t.getMessage() != null && !t.getMessage().isEmpty()) {
                detail = detail + ": " + t.getMessage();
            }
            if (detail.length() > 80) detail = detail.substring(0, 80);
            toast("Unable to start player (" + detail + ")");
            finishWithResult(false, false);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // back in front from the widget (or anywhere else): no longer playing behind the pages
        if (minimized) {
            minimized = false;
            PlayerBridge.get().setPlayerForeground(true);
            chipChanged();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    private void bindViews() {
        chrome = findViewById(R.id.player_chrome);
        topBar = findViewById(R.id.player_top);
        menuScrim = findViewById(R.id.player_menu_scrim);
        menuTitle = findViewById(R.id.player_menu_title);
        menuScroll = findViewById(R.id.player_menu_scroll);
        menuList = findViewById(R.id.player_menu_list);
        if (menuScrim != null) {
            menuScrim.setOnClickListener(v -> hideOptionSheet());
        }
        bufferingView = findViewById(R.id.player_buffering);
        burnOverlay = findViewById(R.id.player_burn_overlay);
        burnCancelBtn = findViewById(R.id.player_burn_cancel);
        if (burnCancelBtn != null) {
            burnCancelBtn.setOnClickListener(v -> cancelBurnInSubtitles());
        }
        errorView = findViewById(R.id.player_error);
        titleView = findViewById(R.id.player_title);
        modeChipView = findViewById(R.id.player_mode_chip);
        resolutionChipView = findViewById(R.id.player_resolution_chip);
        subtitleChipView = findViewById(R.id.player_subtitle_chip);
        audioFxChipView = findViewById(R.id.player_audiofx_chip);
        videoCodecChipView = findViewById(R.id.player_video_codec_chip);
        audioCodecChipView = findViewById(R.id.player_audio_codec_chip);
        bufferLabelView = findViewById(R.id.player_buffer_label);
        statsView = findViewById(R.id.player_stats);
        clockView = findViewById(R.id.player_clock);
        updateWallClock();
        logoView = findViewById(R.id.player_logo);
        artView = findViewById(R.id.player_art);
        TextView modeChipTemplate = findViewById(R.id.player_mode_chip);
        if (modeChipTemplate != null && modeChipTemplate.getParent() instanceof ViewGroup) {
            ViewGroup badgesRow = (ViewGroup) modeChipTemplate.getParent();
            musicFormatChip = new TextView(this);
            musicFormatChip.setBackground(modeChipTemplate.getBackground() != null
                ? modeChipTemplate.getBackground().getConstantState().newDrawable().mutate() : null);
            musicFormatChip.setTypeface(modeChipTemplate.getTypeface());
            musicFormatChip.setLetterSpacing(0.04f);
            musicFormatChip.setPadding(modeChipTemplate.getPaddingLeft(), modeChipTemplate.getPaddingTop(),
                modeChipTemplate.getPaddingRight(), modeChipTemplate.getPaddingBottom());
            musicFormatChip.setTextColor(modeChipTemplate.getTextColors());
            musicFormatChip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, modeChipTemplate.getTextSize() * 1.15f);
            musicFormatChip.setAllCaps(false);
            musicFormatChip.setVisibility(View.GONE);
            badgesRow.addView(musicFormatChip, 0, new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (artView != null && artView.getParent() instanceof android.widget.FrameLayout) {
            cdView = new CdCaseView(this);
            cdView.setVisibility(View.GONE);
            android.widget.FrameLayout.LayoutParams cdLp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(380 * getResources().getDisplayMetrics().density),
                android.view.Gravity.CENTER);
            android.widget.FrameLayout artParent = (android.widget.FrameLayout) artView.getParent();
            artParent.addView(cdView, artParent.indexOfChild(artView) + 1, cdLp);
            lyricsView = new LyricsView(this);
            lyricsView.setVisibility(View.GONE);
            lyricsView.setPosition(this::contentPositionMs);
            android.widget.FrameLayout.LayoutParams lyLp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(140 * getResources().getDisplayMetrics().density),
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
            lyLp.bottomMargin = Math.round(84 * getResources().getDisplayMetrics().density);
            artParent.addView(lyricsView, artParent.indexOfChild(cdView) + 1, lyLp);
        }
        seekBar = findViewById(R.id.player_seek);
        if (seekBar != null) {
            seekBar.setBackground(null);
            seekBar.setSplitTrack(false);
            // Focused seek bar: thicker, brighter track (the thumb grows via its state drawable).
            seekBar.setOnFocusChangeListener((v, hasFocus) -> {
                int progress = seekBar.getProgress();
                int secondary = seekBar.getSecondaryProgress();
                seekBar.setProgressDrawable(ContextCompat.getDrawable(this, hasFocus
                    ? R.drawable.player_seek_progress_focus
                    : R.drawable.player_seek_progress));
                seekBar.setProgress(progress);
                seekBar.setSecondaryProgress(secondary);
                // Focus stolen mid-scrub often drops the key-up; clear the hold so
                // Left/Right are not permanently swallowed by seekHoldActive.
                if (!hasFocus && seekHoldDirection != 0) {
                    stopSeekHold();
                }
            });
            if (Build.VERSION.SDK_INT >= 26) {
                seekBar.setDefaultFocusHighlightEnabled(false);
            }
        }
        timeView = findViewById(R.id.player_time);
        remainingView = findViewById(R.id.player_remaining);
        endsAtView = findViewById(R.id.player_ends_at);
        placeBadgesForWidth();
        speedLabel = findViewById(R.id.player_speed_label);
        metaView = findViewById(R.id.player_meta);
        topFade = findViewById(R.id.player_top_fade);
        epRow = findViewById(R.id.player_ep_row);
        epCodeView = findViewById(R.id.player_ep_code);
        epNameView = findViewById(R.id.player_ep_name);
        detailsView = findViewById(R.id.player_details);
        styleTitleBlock();
        seekFlashView = findViewById(R.id.player_seek_flash);
        playPauseBtn = findViewById(R.id.player_play_pause);
        prevEpisodeBtn = findViewById(R.id.player_prev_episode);
        nextEpisodeBtn = findViewById(R.id.player_next_episode);
        if (nextEpisodeBtn != null && nextEpisodeBtn.getParent() instanceof ViewGroup) {
            ViewGroup row = (ViewGroup) nextEpisodeBtn.getParent();
            loveBtn = new ImageButton(this);
            loveBtn.setId(View.generateViewId());
            loveBtn.setBackground(nextEpisodeBtn.getBackground() != null
                ? nextEpisodeBtn.getBackground().getConstantState().newDrawable().mutate() : null);
            loveBtn.setStateListAnimator(nextEpisodeBtn.getStateListAnimator() != null
                ? android.animation.AnimatorInflater.loadStateListAnimator(this, R.animator.player_focus_scale) : null);
            loveBtn.setImageTintList(nextEpisodeBtn.getImageTintList());
            loveBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            loveBtn.setPadding(nextEpisodeBtn.getPaddingLeft(), nextEpisodeBtn.getPaddingTop(),
                nextEpisodeBtn.getPaddingRight(), nextEpisodeBtn.getPaddingBottom());
            loveBtn.setFocusable(true);
            if (Build.VERSION.SDK_INT >= 26) loveBtn.setDefaultFocusHighlightEnabled(false);
            loveBtn.setContentDescription("Love");
            loveBtn.setImageResource(R.drawable.ic_player_heart);
            loveBtn.setVisibility(View.GONE);
            loveBtn.setNextFocusUpId(R.id.player_seek);
            loveBtn.setOnClickListener(v -> toggleLove());
            ViewGroup.LayoutParams src = nextEpisodeBtn.getLayoutParams();
            ViewGroup.MarginLayoutParams lp = src instanceof ViewGroup.MarginLayoutParams
                ? new android.widget.LinearLayout.LayoutParams((ViewGroup.MarginLayoutParams) src)
                : new android.widget.LinearLayout.LayoutParams(src.width, src.height);
            row.addView(loveBtn, row.indexOfChild(nextEpisodeBtn) + 1, lp);
        }
        settingsBtn = findViewById(R.id.player_settings);
        chaptersQuickBtn = findViewById(R.id.player_chapters_quick);
        subsQuickBtn = findViewById(R.id.player_subs_quick);
        chapterLabel = findViewById(R.id.player_chapter_label);
        seekChapterView = findViewById(R.id.player_seek_chapter);
        chapterTicks = findViewById(R.id.player_chapter_ticks);
        skipRow = findViewById(R.id.player_skip_row);
        skipIntroBtn = findViewById(R.id.player_skip_intro);
        skipCreditsBtn = findViewById(R.id.player_skip_credits);
        qualityBtn = findViewById(R.id.player_quality);
        audioBtn = findViewById(R.id.player_audio);
        subsBtn = findViewById(R.id.player_subs);
        versionBtn = findViewById(R.id.player_version);
        speedBtn = findViewById(R.id.player_speed);
        sleepBtn = findViewById(R.id.player_sleep);
        externalBtn = findViewById(R.id.player_external);
        upNextRow = findViewById(R.id.player_up_next);
        castPanel = findViewById(R.id.player_cast_panel);
        // Android 16 no longer sends Back as a key: take it from the dispatcher, same logic.
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (NativeScreensaver.INSTANCE.wake(PlayerActivity.this)) return;
                // Showing a playback error: Back leaves at once instead of waiting out the error timer.
                if (playbackError && !finishing) {
                    finishWithResult(false, false);
                    return;
                }
                // Some versions also send the same press as a key (onKeyDown): once is enough,
                // or one Back closes the strip and then hides the button under it too.
                long asKey = backKeyAtMs;
                backKeyAtMs = 0L;
                if (asKey != 0L && SystemClock.uptimeMillis() - asKey < 2000) return;
                keyHandler.onBack();
            }
        });
        facesView = findViewById(R.id.player_faces);
        castRow = findViewById(R.id.player_cast_row);
        View castScroll = findViewById(R.id.player_cast_scroll);
        if (castScroll != null) {
            // Swiping through the cast on a phone: same, don't hide mid-scroll.
            castScroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
                if (chromeVisible && x != oldX) bumpChrome();
            });
        }
        upNextArt = findViewById(R.id.player_up_next_art);
        upNextArtFrame = findViewById(R.id.player_up_next_art_frame);
        upNextRing = findViewById(R.id.player_up_next_ring);
        upNextMeta = findViewById(R.id.player_up_next_meta);
        upNextSummary = findViewById(R.id.player_up_next_summary);
        if (upNextArtFrame != null) {
            // Card is player_context_sheet (18dp, 6dp inset) — the still, its fade and the
            // ring all follow its inner curve.
            final float artRadius = 12f * getResources().getDisplayMetrics().density;
            upNextArtFrame.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), artRadius);
                }
            });
            upNextArtFrame.setClipToOutline(true);
        }
        upNextKicker = findViewById(R.id.player_up_next_kicker);
        upNextLabel = findViewById(R.id.player_up_next_label);
        upNextCountdown = findViewById(R.id.player_up_next_countdown);
        upNextPlayBtn = findViewById(R.id.player_up_next_play);
        upNextCreditsBtn = findViewById(R.id.player_up_next_credits);
        nextPill = findViewById(R.id.player_next_pill);
        nextPillTitle = findViewById(R.id.player_next_pill_title);
        nextPillSub = findViewById(R.id.player_next_pill_sub);
        nextPillBar = findViewById(R.id.player_next_pill_bar);
        nextPillMore = findViewById(R.id.player_next_pill_more);
        nextPillMoreText = findViewById(R.id.player_next_pill_more_text);
        endScreen = findViewById(R.id.player_end_screen);
        endRow = findViewById(R.id.player_end_row);
        if (nextPill != null) nextPill.setOnClickListener(v -> pressUpNextPill());
        if (nextPillMore != null) nextPillMore.setOnClickListener(v -> openUpNextStrip());
        if (upNextArtFrame != null && getResources().getConfiguration().screenWidthDp < 600) {
            ViewGroup.LayoutParams narrow = upNextArtFrame.getLayoutParams();
            narrow.width = 0;
            upNextArtFrame.setLayoutParams(narrow);
        }
        zoomBtn = findViewById(R.id.player_zoom);
        delayBtn = findViewById(R.id.player_delay);
        repeatBtn = findViewById(R.id.player_repeat);
        chaptersBtn = findViewById(R.id.player_chapters);
        pipBtn = findViewById(R.id.player_pip);
        facesBtn = findViewById(R.id.player_faces_button);
        seekPreview = findViewById(R.id.player_seek_preview);
        seekStrip[0] = findViewById(R.id.player_seek_l2);
        seekStrip[1] = findViewById(R.id.player_seek_l1);
        seekStrip[2] = findViewById(R.id.player_seek_r1);
        seekStrip[3] = findViewById(R.id.player_seek_r2);
        // Every text in the player in the app font (Settings → App font), each keeping its weight. Menu rows are
        // built later: they get it as they are added.
        applyAppFont(findViewById(R.id.player_root));
        applyHomeClockStyle();
        if (menuList instanceof ViewGroup) {
            ((ViewGroup) menuList).setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                @Override
                public void onChildViewAdded(View parent, View child) {
                    applyAppFont(child);
                }

                @Override
                public void onChildViewRemoved(View parent, View child) {
                }
            });
        }

        ImageButton close = findViewById(R.id.player_close);
        if (close != null) close.setOnClickListener(v -> finishWithResult(false, false));
        disableTvFocusBox(
            close,
            seekBar,
            playPauseBtn,
            prevEpisodeBtn,
            nextEpisodeBtn,
            settingsBtn,
            subsQuickBtn,
            findViewById(R.id.player_seek_back),
            findViewById(R.id.player_seek_fwd),
            skipIntroBtn,
            skipCreditsBtn,
            qualityBtn,
            audioBtn,
            subsBtn,
            versionBtn,
            speedBtn,
            sleepBtn,
            externalBtn,
            pipBtn,
            facesBtn,
            chaptersBtn,
            zoomBtn,
            delayBtn,
            repeatBtn,
            findViewById(R.id.player_up_next_play),
            findViewById(R.id.player_up_next_credits)
        );
    }

    /**
     * The app font on every TextView under {@code root}, at the weight each one had (bold stays bold, medium
     * stays medium). Subtitles keep their own style settings; the stats overlay stays monospace.
     */
    private void applyAppFont(@Nullable View root) {
        if (root == null || root == statsView || root instanceof PlayerView || root instanceof SubtitleView) return;
        if (root instanceof TextView) {
            TextView text = (TextView) root;
            Typeface current = text.getTypeface();
            int weight = 400;
            if (current != null) {
                weight = Build.VERSION.SDK_INT >= 28 ? current.getWeight() : (current.isBold() ? 700 : 400);
                if (current.isBold() && weight < 600) weight = 700;
            }
            text.setTypeface(NativeFonts.face(this, weight));
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) applyAppFont(group.getChildAt(i));
        }
    }

    /**
     * Top-left title block: the app font throughout, the episode code as an accent tag, and a soft fade from the
     * top-left corner so it stays readable over bright scenes.
     */
    private void styleTitleBlock() {
        if (titleView != null) titleView.setTypeface(NativeFonts.face(this, 700));
        if (metaView != null) metaView.setTypeface(NativeFonts.face(this, 500));
        if (epNameView != null) epNameView.setTypeface(NativeFonts.face(this, 600));
        if (detailsView != null) detailsView.setTypeface(NativeFonts.face(this, 500));
        float dp = getResources().getDisplayMetrics().density;
        android.util.TypedValue accentValue = new android.util.TypedValue();
        int accent = getTheme().resolveAttribute(R.attr.playerAccent, accentValue, true) ? accentValue.data : NativeTheme.gold;
        if (epCodeView != null) {
            epCodeView.setTypeface(NativeFonts.face(this, 800));
            GradientDrawable tag = new GradientDrawable();
            tag.setColor(accent | 0xFF000000);
            tag.setCornerRadius(5 * dp);
            epCodeView.setBackground(tag);
            // Dark text on a light accent, white on a dark one.
            int r = (accent >> 16) & 0xFF, g = (accent >> 8) & 0xFF, b = accent & 0xFF;
            epCodeView.setTextColor((r * 299 + g * 587 + b * 114) / 1000 > 140 ? 0xFF111111 : 0xFFFFFFFF);
        }
        if (topFade != null) {
            GradientDrawable fade = new GradientDrawable();
            fade.setGradientType(GradientDrawable.RADIAL_GRADIENT);
            fade.setGradientCenter(0f, 0f);
            fade.setGradientRadius(620 * dp);
            fade.setColors(new int[] { 0x99000000, 0x66000000, 0x26000000, 0x00000000 });
            topFade.setBackground(fade);
            // A circle from the corner, squashed into a wide ellipse: about 620 x 270dp of shade.
            topFade.setPivotX(0f);
            topFade.setPivotY(0f);
            topFade.setScaleY(0.44f);
        }
    }

    private void disableTvFocusBox(View... views) {
        if (Build.VERSION.SDK_INT < 26) return;
        for (View view : views) {
            if (view != null) view.setDefaultFocusHighlightEnabled(false);
        }
    }

    private void wireControls() {
        if (playPauseBtn != null) playPauseBtn.setOnClickListener(v -> togglePlayPause());
        if (prevEpisodeBtn != null) prevEpisodeBtn.setOnClickListener(v -> finishForPlayPrevious());
        if (nextEpisodeBtn != null) nextEpisodeBtn.setOnClickListener(v -> finishForPlayNextPressed());
        if (settingsBtn != null) settingsBtn.setOnClickListener(v -> showSettingsRoot());
        if (chaptersQuickBtn != null) chaptersQuickBtn.setOnClickListener(v -> showChaptersMenu());
        if (subsQuickBtn != null) subsQuickBtn.setOnClickListener(v -> {
            bumpChrome();
            showSubtitleMenu();
        });
        View seekBack = findViewById(R.id.player_seek_back);
        View seekFwd = findViewById(R.id.player_seek_fwd);
        // Touch screens have no D-pad: show the 10 s back / forward buttons beside play.
        if (!isTelevision()) {
            if (seekBack != null) seekBack.setVisibility(View.VISIBLE);
            if (seekFwd != null) seekFwd.setVisibility(View.VISIBLE);
        }
        if (seekBack != null) seekBack.setOnClickListener(v -> seekByWithFlash(-seekBackMs));
        if (seekFwd != null) seekFwd.setOnClickListener(v -> seekByWithFlash(seekForwardMs));
        if (skipIntroBtn != null) skipIntroBtn.setOnClickListener(v -> doSkipIntro());
        if (skipCreditsBtn != null) skipCreditsBtn.setOnClickListener(v -> doSkipCredits());
        View upNextPlay = findViewById(R.id.player_up_next_play);
        if (upNextPlay != null) upNextPlay.setOnClickListener(v -> finishForPlayNextPressed());
        if (qualityBtn != null) qualityBtn.setOnClickListener(v -> showOptionMenu(R.string.player_quality, "quality", qualities, qualityId));
        if (upNextPlayBtn != null) upNextPlayBtn.setOnClickListener(v -> finishForPlayNextPressed());
        if (upNextCreditsBtn != null) upNextCreditsBtn.setOnClickListener(v -> dismissUpNextWatchCredits());
        audioBtn.setOnClickListener(v -> showOptionMenu(R.string.player_audio, "audio", audioTracks, audioStreamId == null ? "" : audioStreamId));
        subsBtn.setOnClickListener(v -> showSubtitleMenu());
        versionBtn.setOnClickListener(v -> showOptionMenu(R.string.player_version, "version", versions, String.valueOf(mediaIndex)));
        speedBtn.setOnClickListener(v -> showSpeedMenu());
        if (zoomBtn != null) zoomBtn.setOnClickListener(v -> showZoomMenu());
        if (delayBtn != null) delayBtn.setOnClickListener(v -> showDelayMenu());
        if (repeatBtn != null) repeatBtn.setOnClickListener(v -> showRepeatMenu());
        sleepBtn.setOnClickListener(v -> showSleepMenu());
        externalBtn.setOnClickListener(v -> openExternalPlayer());
        if (pipBtn != null) pipBtn.setOnClickListener(v -> enterPip());
        if (facesBtn != null) facesBtn.setOnClickListener(v -> {
            if (facesView != null) facesView.clear();
            runWhoIsOnScreen();
        });
        if (chaptersBtn != null) {
            chaptersBtn.setOnClickListener(v -> showChaptersMenu());
        }

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser || player == null) return;
                long duration = contentDurationMs();
                if (duration <= 0) return;
                long pos = (long) ((progress / 1000.0) * duration);
                setTimeLabels(pos, duration);
                showSeekPreview(pos);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                seekingUi = true;
                bumpChrome();
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                hideSeekPreview();
                if (player == null) {
                    seekingUi = false;
                    return;
                }
                long duration = contentDurationMs();
                if (duration <= 0) {
                    seekingUi = false;
                    return;
                }
                long pos = (long) ((bar.getProgress() / 1000.0) * duration);
                seekToContent(pos, true);
                emitProgress("playing");
                bumpChrome();
            }
        });
        // SeekBar consumes Left/Right itself and only moves the thumb. Swallow those
        // keys here so a press on the bar actually changes the playback position.
        seekBar.setOnKeyListener((v, keyCode, event) -> {
            boolean seekKey = keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND
                || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
            if (!seekKey) return false;
            int direction = (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND)
                ? -1
                : 1;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) startSeekHold(direction);
                return true;
            }
            if (event.getAction() == KeyEvent.ACTION_UP) {
                stopSeekHold();
                return true;
            }
            return true;
        });
    }

    private void wirePlayerListener() {
        player.addListener(new Player.Listener() {
            @Override
            public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
                Log.i(TAG, "Gapless: transition reason=" + reason + " queued=" + (gaplessUrl != null)
                    + " idx=" + (player != null ? player.getCurrentMediaItemIndex() : -1)
                    + " match=" + (gaplessUrl != null && mediaItem != null && mediaItem.localConfiguration != null
                        && gaplessUrl.equals(String.valueOf(mediaItem.localConfiguration.uri))));
                if (gaplessUrl == null || mediaItem == null || mediaItem.localConfiguration == null) return;
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) return;
                if (!gaplessUrl.equals(String.valueOf(mediaItem.localConfiguration.uri))) return;
                onGaplessAdvanced();
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                boolean waitingToPlay = playbackState == Player.STATE_BUFFERING
                    || (playbackState == Player.STATE_READY && !player.isPlaying() && !userPaused
                        && !focusSuppressed());
                setBufferingVisible(waitingToPlay);
                if (playbackState == Player.STATE_BUFFERING) lastBufferAtMs = android.os.SystemClock.elapsedRealtime();
                if (playbackState == Player.STATE_BUFFERING) {
                    if (bufferingStartedAtMs <= 0 && resumeFrameSeen && !userPaused) {
                        bufferingStartedAtMs = android.os.SystemClock.elapsedRealtime();
                    }
                }
                if (playbackState == Player.STATE_READY) {
                    long bufferedForMs = bufferingStartedAtMs > 0
                        ? android.os.SystemClock.elapsedRealtime() - bufferingStartedAtMs
                        : 0;
                    bufferingStartedAtMs = 0;
                    playbackError = false;
                    hideError();
                    hideBurnInProgress();
                    // Resume point in a file that cannot seek (an MKV with no index): Exo quietly
                    // started at 0. Get a stream that starts at the resume point instead.
                    if (directStartMs > 5000 && directUnseekable()
                        && player.getCurrentPosition() < directStartMs - 5000) {
                        long resumeAt = directStartMs;
                        directStartMs = 0;
                        if (requestUnseekableRemux(resumeAt)) return;
                    }
                    directStartMs = 0;
                    if (pendingSeekMs > 0 && !PlaybackUrls.isTranscodeUrl(currentUrl)) {
                        long seekTo = pendingSeekMs;
                        pendingSeekMs = 0;
                        player.seekTo(seekTo);
                    } else {
                        pendingSeekMs = 0;
                        // Long mid-playback rebuffer can leave audio clock ahead of video.
                        // A same-position seek forces ExoPlayer to realign (Direct Play/remux).
                        if (bufferedForMs >= 3500
                            && resumeFrameSeen
                            && scrubTargetMs < 0
                            && !streamSwapInFlight
                            && !PlaybackUrls.isTranscodeUrl(currentUrl)) {
                            long pos = Math.max(0, player.getCurrentPosition());
                            player.seekTo(pos);
                        }
                    }
                    reconcileTranscodeOrigin();
                    long landed = timelineOriginMs + Math.max(0, player.getCurrentPosition());
                    if (scrubTargetMs < 0 || Math.abs(landed - scrubTargetMs) < 2500) {
                        seekingUi = false;
                        scrubTargetMs = -1;
                    }
                    if (!userPaused) {
                        player.setPlayWhenReady(true);
                        try {
                            player.play();
                        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                        if (PlaybackUrls.isDirectPlayUrl(currentUrl)) applyAudioTrackPreference();
                        mainHandler.removeCallbacks(resumePlayKickRunnable);
                        resumeKickArmPosMs = contentPositionMs();
                        mainHandler.postDelayed(resumePlayKickRunnable, 2500);
                    }
                    if (player.isPlaying()) {
                        mainHandler.removeCallbacks(hideChromeRunnable);
                        mainHandler.postDelayed(hideChromeRunnable, 2500);
                    }
                    applyVideoZoom();
                }
                if (playbackState == Player.STATE_ENDED) {
                    onPlaybackCompleted();
                }
                updatePlayPauseLabel();
            }

            @Override
            public void onRenderedFirstFrame() {
                resumeFrameSeen = true;
                View cover = findViewById(R.id.player_surface_cover);
                if (cover != null) cover.setVisibility(View.GONE);
                if (player != null && player.isPlaying()) setBufferingVisible(false);
                // Some TVs paint the first frame and never report isPlaying.
                // That used to leave resume stuck at the opening frame.
                armPlayThenSeek();
                if (frameRateSwitchedAtMs > 0) {
                    long settled = android.os.SystemClock.elapsedRealtime() - frameRateSwitchedAtMs;
                    frameRateSwitchedAtMs = 0;
                    mainHandler.removeCallbacks(frameRateResyncRunnable);
                    mainHandler.postDelayed(frameRateResyncRunnable, Math.max(450, HDMI_SETTLE_MS - settled));
                }
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                // posted: the pause paths set userPaused just after telling the player
                mainHandler.post(PlayerActivity.this::armPausedScreensaver);
                // Another app took audio focus for good, or headphones dropped. Treat it
                // as a user pause, or the resume kicks would start playback again.
                if (playWhenReady) return;
                if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
                    && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) return;
                if (pauseSuppressed()) {
                    mainHandler.post(() -> {
                        if (player == null || userPaused || finishing) return;
                        player.setPlayWhenReady(true);
                        try {
                            player.play();
                        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                    });
                    return;
                }
                pausePositionMs = contentPositionMs();
                userPaused = true;
                mainHandler.removeCallbacks(playThenSeekRunnable);
                mainHandler.removeCallbacks(resumePlayKickRunnable);
                setBufferingVisible(false);
                updatePlayPauseLabel();
                if (!minimized) bumpChrome();
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (cdView != null) cdView.setPlaying(isPlaying);
                // The decoder's format is only known once audio flows: fill in the format line then.
                if (isPlaying && musicMode) {
                    String fmt = describeMusicFormat();
                    if (!fmt.equals(musicFormatLine)) {
                        musicFormatLine = fmt;
                        applyTitleChrome();
                    }
                }
                // Only a pause the viewer chose: the moments before a film starts are "not playing"
                // too, and the test must never run while the player is still setting up.
                Log.i(TAG, "WhoIsOnScreen playing=" + isPlaying + " playWhenReady="
                    + (player != null && player.getPlayWhenReady()) + " userPaused=" + userPaused);
                if (isPlaying || (player != null && player.getPlayWhenReady())) cancelWhoIsOnScreen();
                else if (userPaused) scheduleWhoIsOnScreen();
                if (isPlaying) {
                    armPlayThenSeek();
                    releasePauseSuppressSoon();
                    if (playPauseBtn != null && getCurrentFocus() == null) {
                        playPauseBtn.requestFocus();
                    }
                }
                updatePlayPauseLabel();
                emitProgress(isPlaying ? "playing" : "paused");
                updatePipParams();
            }

            @Override
            public void onVideoSizeChanged(VideoSize videoSize) {
                updatePipParams();
                updateResolutionChip();
                updateCodecChips();
                updateSubtitleChip();
            }

            @Override
            public void onPositionDiscontinuity(
                @NonNull Player.PositionInfo oldPosition,
                @NonNull Player.PositionInfo newPosition,
                int reason) {
                // A seek while paused shows a new frame: drop the old names and look again.
                if (facesView != null && facesView.getVisibility() == View.VISIBLE) {
                    cancelWhoIsOnScreen();
                    if (player != null && !player.getPlayWhenReady() && userPaused) scheduleWhoIsOnScreen();
                }
            }

            @Override
            public void onTracksChanged(Tracks tracks) {
                boolean hasVideo = false;
                boolean hasAudio = false;
                for (Tracks.Group group : tracks.getGroups()) {
                    if (!group.isSelected()) continue;
                    int type = group.getType();
                    if (type == C.TRACK_TYPE_VIDEO) hasVideo = true;
                    if (type == C.TRACK_TYPE_AUDIO) hasAudio = true;
                }
                // Music is audio by design: the "no picture" warning is only for films and episodes.
                if (!hasVideo && hasAudio && !musicMode) {
                    toast("Audio only — this file may need a transcode for this TV");
                }
                if (musicMode) {
                    musicFormatLine = describeMusicFormat();
                    applyTitleChrome();
                }
                // Selected tracks set the codec pills (an audio switch changes one).
                updateCodecChips();
                updateSubtitleChip();
                if (PlaybackUrls.isDirectPlayUrl(currentUrl)) {
                    applyAudioTrackPreference();
                    applyTextTrackPreference();
                } else if (sidecarSubtitleUrl != null && !sidecarSubtitleUrl.isEmpty()) {
                    applyTextTrackPreference();
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                Log.e(TAG, "ExoPlayer error " + error.getErrorCodeName(), error);
                // The server ended the session: a fallback would only start a new one.
                if (serverTerminated) return;
                if (tryDolbyVisionStripRetry(error)) return;
                if (tryAudioSinkRecovery(error)) return;
                if (!liveStream && trySeekRecovery(error)) return;
                if (!liveStream && tryStreamFallback(error)) return;
                playbackError = true;
                String message = "Playback error: " + error.getErrorCodeName();
                // The underlying cause (socket reset, TLS, HTTP status …), so a screenshot says why.
                String cause = PlaybackUrls.describeCause(error);
                if (!cause.isEmpty()) message = message + "\n" + cause;
                if (!liveStream) {
                    // Which request the server refused (path only, no host or token): a screenshot of a 400 then says which stage failed.
                    String where = PlaybackUrls.describeRequest(currentUrl);
                    if (!where.isEmpty()) message = message + "\n" + where + " (fallback " + streamFallbackStage + ")";
                }
                if (liveStream) {
                    String extra = liveDebug != null && !liveDebug.isEmpty()
                        ? liveDebug
                        : PlaybackUrls.summarizeUrl(currentUrl);
                    if (extra != null && !extra.isEmpty()) message = message + "\n" + extra;
                }
                toast(message);
                showError(message);
                EventData data = new EventData();
                data.put("message", error.getErrorCodeName());
                PlayerBridge.get().emit("error", data);
                // Leave the dead player. Staying here traps the remote, and falling
                // through to the web player starts the same title again.
                // Give JS time to fetch an HLS URL (Direct Play → HLS) before closing.
                final int gen = errorGeneration;
                mainHandler.postDelayed(() -> {
                    if (finishing || gen != errorGeneration || !playbackError) return;
                    finishWithResult(false, false);
                }, 5000);
            }
        });
    }

    /**
     * A JS update built for another title than the one playing: a late reply from the previous
     * episode's session (subtitle search, auto-sync...) reaching the next episode's player. Applied,
     * it put the old title and info on screen and made this player report progress and "stopped"
     * for the old episode. Music and Live TV swap items in place on purpose, so they are exempt.
     */
    boolean isStaleSessionUpdate(@Nullable String sessionJson) {
        if (sessionJson == null || sessionJson.trim().isEmpty() || musicMode || liveStream) return false;
        if (ratingKey == null || ratingKey.isEmpty()) return false;
        try {
            JSONObject probe = new JSONObject(sessionJson);
            if (probe.optBoolean("music", false) || probe.optBoolean("live", false)) return false;
            String incoming = probe.optString("ratingKey", "");
            return !incoming.isEmpty() && !incoming.equals(ratingKey);
        } catch (Exception e) {
            return false;
        }
    }

    private String sessionServerId() {
        try {
            String raw = getIntent().getStringExtra(EXTRA_SESSION_JSON);
            return raw == null || raw.isEmpty() ? "" : new JSONObject(raw).optString("serverId", "");
        } catch (Throwable ignored) { return ""; }
    }

    /** Watch Together: hands the open player to the room, when a room is running (no effect otherwise). */
    private void owpPlayerReady() {
        try {
            if (player == null || musicMode || liveStream) return;
            String serverId = "";
            String raw = getIntent().getStringExtra(EXTRA_SESSION_JSON);
            if (raw != null && !raw.isEmpty()) serverId = new JSONObject(raw).optString("serverId", "");
            com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.INSTANCE.playerReady(this, player, ratingKey, serverId);
            com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.INSTANCE.setPeerAction(text -> { runOnUiThread(() -> AppToast.show(this, text, false)); return kotlin.Unit.INSTANCE; });
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    }

    void applySessionJson(@Nullable String sessionJson) {
        if (sessionJson == null || sessionJson.trim().isEmpty()) return;
        try {
            JSONObject root = new JSONObject(sessionJson);
            // Not "previousRatingKey": that field is the previous episode for the ⏮ button.
            String ratingKeyBefore = ratingKey;
            ratingKey = root.optString("ratingKey", ratingKey);
            showKey = root.optString("showKey", showKey);
            String nextRating = root.optString("ratingKey", ratingKey);
            if (nextRating != null && !nextRating.equals(ratingKey)) {
                watchCreditsChosen = false;
                upNextStripOpen = false;
                upNextDismissed = false;
                hideEndScreen();
            }
            ratingKey = nextRating;
            audioStreamId = root.optString("audioStreamId", audioStreamId);
            subtitleStreamId = root.optString("subtitleStreamId", subtitleStreamId);
            mediaIndex = root.optInt("mediaIndex", mediaIndex);
            durationHintMs = root.optLong("durationMs", durationHintMs);
            if (root.has("autoplayNext")) autoplayNext = root.optBoolean("autoplayNext", autoplayNext);
            if (root.has("autoSkipIntro")) autoSkipIntro = root.optBoolean("autoSkipIntro", autoSkipIntro);
            if (root.has("autoSkipCredits")) autoSkipCredits = root.optBoolean("autoSkipCredits", autoSkipCredits);
            if (root.has("skipIntroMode")) {
                skipIntroMode = normalizeSkipMode(root.optString("skipIntroMode", skipIntroMode), autoSkipIntro);
                autoSkipIntro = "auto".equals(skipIntroMode);
            } else if (root.has("autoSkipIntro")) {
                skipIntroMode = autoSkipIntro ? "auto" : "manual";
            }
            if (root.has("skipCreditsMode")) {
                skipCreditsMode = normalizeSkipMode(root.optString("skipCreditsMode", skipCreditsMode), autoSkipCredits);
                autoSkipCredits = "auto".equals(skipCreditsMode);
            } else if (root.has("autoSkipCredits")) {
                skipCreditsMode = autoSkipCredits ? "auto" : "manual";
            }
            if (root.has("upNextButton")) upNextButton = root.optBoolean("upNextButton", upNextButton);
            if (root.has("okShowsControls")) okShowsControls = root.optBoolean("okShowsControls", okShowsControls);
            if (root.has("rewindOnResumeSec")) {
                int n = root.optInt("rewindOnResumeSec", rewindOnResumeSec);
                if (n == 0 || n == 5 || n == 10 || n == 15 || n == 20 || n == 30) rewindOnResumeSec = n;
            }
            if (root.has("audioBoost")) {
                int n = root.optInt("audioBoost", audioBoost);
                if (n == 100 || n == 200 || n == 300) audioBoost = n;
            }
            if (root.has("burnSubtitles")) {
                String burn = root.optString("burnSubtitles", burnSubtitles);
                if ("always".equals(burn) || "image".equals(burn) || "auto".equals(burn)) burnSubtitles = burn;
            }
            if (root.has("subtitleDelayMs")) {
                subtitleDelayMs = Math.max(-5000, Math.min(5000, root.optInt("subtitleDelayMs", subtitleDelayMs)));
            }
            if (root.has("subtitleAutoSync")) subtitleAutoSync = root.optBoolean("subtitleAutoSync", subtitleAutoSync);
            if (root.has("subtitleAutoSyncAvailable")) {
                subtitleAutoSyncAvailable = root.optBoolean("subtitleAutoSyncAvailable", subtitleAutoSyncAvailable);
            }
            if (root.has("subtitleAutoSyncOffsetMs")) {
                subtitleAutoSyncOffsetMs = Math.max(-5000, Math.min(5000,
                    root.optInt("subtitleAutoSyncOffsetMs", subtitleAutoSyncOffsetMs)));
            }
            if (root.has("audioPassthrough")) audioPassthrough = root.optBoolean("audioPassthrough", audioPassthrough);
            if (root.has("autoQuality")) autoQuality = root.optBoolean("autoQuality", autoQuality);
            if (root.has("cinemaTrailerCount")) {
                cinemaTrailerCount = Math.max(0, Math.min(5, root.optInt("cinemaTrailerCount", cinemaTrailerCount)));
            }
            if (root.has("title")) {
                String nextTitleText = root.optString("title", "").trim();
                if (!nextTitleText.isEmpty()) titleText = nextTitleText;
            }
            if (root.has("subtitle")) {
                subtitleText = root.optString("subtitle", "").trim();
            }
            if (root.has("meta")) {
                metaText = root.optString("meta", "").trim();
            }
            if (root.has("metaParts")) {
                JSONObject parts = root.optJSONObject("metaParts");
                hasMetaParts = parts != null;
                partsCode = parts == null ? "" : parts.optString("code", "").trim();
                partsName = parts == null ? "" : parts.optString("name", "").trim();
                StringBuilder details = new StringBuilder();
                JSONArray list = parts == null ? null : parts.optJSONArray("details");
                for (int i = 0; list != null && i < list.length(); i++) {
                    String bit = list.optString(i, "").trim();
                    if (bit.isEmpty()) continue;
                    if (details.length() > 0) details.append("  ·  ");
                    details.append(bit);
                }
                partsDetails = details.toString();
            }
            if (root.has("logoUrl")) {
                logoUrl = root.optString("logoUrl", "").trim();
            }
            if (root.has("posterUrl")) {
                artUrl = root.optString("posterUrl", "").trim();
            }
            if (root.has("discUrl")) {
                discUrl = root.optString("discUrl", "").trim();
            }
            if (root.has("albumKey")) {
                albumKey = root.optString("albumKey", "").trim();
            }
            if (root.has("trackLine")) {
                musicTrackLine = root.optString("trackLine", "").trim();
            }
            if (root.has("loved")) {
                musicLoved = root.optBoolean("loved", false);
                applyLoveButton();
            }
            if (root.has("watchNext")) {
                applyWatchNextJson(root.optJSONObject("watchNext"));
            } else if (!String.valueOf(ratingKeyBefore).equals(String.valueOf(ratingKey))) {
                // A music / src update for another item without Watch Next data.
                applyWatchNextJson(null);
            }
            if (root.has("music")) {
                musicMode = root.optBoolean("music", musicMode);
            }
            // Watch Together: the next episode opened in this player; the room follows (and a host shares it).
            if (player != null && !String.valueOf(ratingKeyBefore).equals(String.valueOf(ratingKey))) owpPlayerReady();

            JSONObject markers = root.optJSONObject("markers");
            if (markers != null) {
                JSONObject intro = markers.optJSONObject("intro");
                if (intro != null) {
                    introStartMs = intro.optLong("startMs", -1);
                    introEndMs = intro.optLong("endMs", -1);
                }
                JSONObject credits = markers.optJSONObject("credits");
                if (credits != null) {
                    creditsStartMs = credits.optLong("startMs", -1);
                    creditsDetected = false;
                    if (credits.has("endMs")) creditsEndMs = credits.optLong("endMs", -1);
                    creditsFinal = credits.optBoolean("final", false);
                    firstCreditsStartMs = creditsStartMs;
                    creditsList.clear();
                    org.json.JSONArray all = markers.optJSONArray("creditsList");
                    for (int i = 0; all != null && i < all.length(); i++) {
                        JSONObject c = all.optJSONObject(i);
                        if (c != null) creditsList.add(new long[] {c.optLong("startMs", -1), c.optLong("endMs", -1), c.optBoolean("final") ? 1 : 0});
                    }
                }
            }

            JSONObject next = sptv() ? null : root.optJSONObject("nextItem"); // a channel plays what its guide says: no "Up next" box, no autoplay of the show's next episode, no gapless hop
            if (next != null) {
                nextRatingKey = next.optString("ratingKey", "");
                nextTitle = next.optString("title", "");
                nextThumbUrl = next.optString("thumb", "");
                nextMeta = next.optString("meta", "").trim();
                nextSummary = next.optString("summary", "").trim();
            }
            JSONObject previous = root.optJSONObject("previousItem");
            if (previous != null) {
                previousRatingKey = previous.optString("ratingKey", "");
            }
            applyEpisodeNavButtons();
            String prevMode = streamMode;
            if (root.has("playbackMode")) streamMode = root.optString("playbackMode", streamMode);
            if (root.has("live")) liveStream = root.optBoolean("live", liveStream);
            if (root.has("liveDebug")) liveDebug = root.optString("liveDebug", liveDebug);
            JSONObject source = root.optJSONObject("source");
            if (source != null) {
                streamWidth = source.optInt("width", streamWidth);
                streamHeight = source.optInt("height", streamHeight);
                streamBitrate = source.optInt("bitrate", streamBitrate);
                streamVideoCodec = source.optString("videoCodec", streamVideoCodec);
                streamAudioCodec = source.optString("audioCodec", streamAudioCodec);
                streamContainer = source.optString("container", streamContainer);
                streamResolution = source.optString("videoResolution", streamResolution);
            }
            if (root.has("infoChips")) {
                showInfoChips = root.optBoolean("infoChips", true);
                applyInfoChipsVisibility();
            }
            if (root.has("whoIsOnScreenManual")) {
                whoIsOnScreenManual = root.optBoolean("whoIsOnScreenManual", false);
            }
            if (root.has("whoIsOnScreen")) {
                whoIsOnScreen = root.optBoolean("whoIsOnScreen", false);
                Log.i(TAG, "WhoIsOnScreen setting from session: " + whoIsOnScreen);
                if (!whoIsOnScreen) cancelWhoIsOnScreen();
            }
            if (root.has("cast")) {
                castMembers.clear();
                JSONArray cast = root.optJSONArray("cast");
                if (cast != null) {
                    for (int i = 0; i < cast.length() && castMembers.size() < 24; i++) {
                        JSONObject row = cast.optJSONObject(i);
                        if (row == null) continue;
                        String name = row.optString("name", "").trim();
                        if (name.isEmpty()) continue;
                        castMembers.add(new CastMember(
                            row.optString("id", name),
                            name,
                            row.optString("role", "").trim(),
                            row.optString("thumb", "").trim()));
                    }
                }
                if (isCastStripVisible()) buildCastCards();
            }
            if (root.has("faceCast")) {
                faceCastMembers.clear();
                JSONArray faceCast = root.optJSONArray("faceCast");
                if (faceCast != null) {
                    for (int i = 0; i < faceCast.length() && faceCastMembers.size() < FACE_CAST_MAX; i++) {
                        JSONObject row = faceCast.optJSONObject(i);
                        if (row == null) continue;
                        String name = row.optString("name", "").trim();
                        if (name.isEmpty()) continue;
                        faceCastMembers.add(new CastMember(
                            row.optString("id", name),
                            name,
                            row.optString("role", "").trim(),
                            row.optString("thumb", "").trim()));
                    }
                }
            }
            if (root.has("relatedItems")) {
                relatedItems.clear();
                relatedThumbs.clear();
                JSONArray related = root.optJSONArray("relatedItems");
                if (related != null) {
                    for (int i = 0; i < related.length() && relatedItems.size() < 5; i++) {
                        JSONObject row = related.optJSONObject(i);
                        if (row == null) continue;
                        String key = row.optString("ratingKey", "");
                        String label = row.optString("title", "");
                        if (key.isEmpty() || label.isEmpty()) continue;
                        relatedItems.add(new OptionItem(key, label));
                        relatedThumbs.put(key, row.optString("thumb", ""));
                    }
                }
            }
            if (root.has("showChapters")) showChapters = root.optBoolean("showChapters", showChapters);
            if (root.has("nightMode")) nightMode = root.optBoolean("nightMode", nightMode);
            if (root.has("matchFrameRate")) matchFrameRate = root.optBoolean("matchFrameRate", matchFrameRate);
            if (root.has("videoZoom")) videoZoom = (float) root.optDouble("videoZoom", videoZoom);
            if (root.has("videoFill")) videoFill = root.optBoolean("videoFill", videoFill);
            if (root.has("audioDelayMs")) audioDelayMs = Math.max(0, Math.min(1000, root.optInt("audioDelayMs", audioDelayMs)));
            if (root.has("playbackMode") && streamMode != null && !streamMode.equals(prevMode)) {
                flashModeChip();
            }
            if (root.has("repeatMode")) {
                String mode = root.optString("repeatMode", "");
                if ("one".equalsIgnoreCase(mode) || "1".equals(mode)) repeatMode = Player.REPEAT_MODE_ONE;
                else if ("all".equalsIgnoreCase(mode) || "2".equals(mode)) repeatMode = Player.REPEAT_MODE_ALL;
                else if ("off".equalsIgnoreCase(mode) || "0".equals(mode)) repeatMode = Player.REPEAT_MODE_OFF;
            }
            if (root.has("sidecarSubtitleUrl")) sidecarSubtitleUrl = root.optString("sidecarSubtitleUrl", sidecarSubtitleUrl);
            if (root.has("frameRate")) videoFrameRate = (float) root.optDouble("frameRate", videoFrameRate);
            // Only a session that carries the address changes it: a partial update (related titles) must not wipe it.
            if (root.has("previewThumbTemplate")) {
                stripFrames.evictAll();
                previewThumbTemplate = root.isNull("previewThumbTemplate") ? "" : root.optString("previewThumbTemplate", "");
                previewMisses = 0;
            }
            timelineReporter.applySessionTimeline(root.optJSONObject("timeline"));
            JSONObject subtitleStyle = root.optJSONObject("subtitleStyle");
            if (subtitleStyle != null) {
                subtitleSizePct = subtitleStyle.optInt("size", subtitleSizePct);
                subtitleColor = subtitleStyle.optString("color", subtitleColor);
                subtitleBackground = subtitleStyle.optString("background", subtitleBackground);
                subtitlePosition = subtitleStyle.optString("position", subtitlePosition);
            }
            if (root.has("chapters")) {
                chapters.clear();
                JSONArray chapterRows = root.optJSONArray("chapters");
                if (chapterRows != null) {
                    for (int i = 0; i < chapterRows.length(); i++) {
                        JSONObject row = chapterRows.optJSONObject(i);
                        if (row == null) continue;
                        long startMs = row.optLong("startMs", -1);
                        if (startMs < 0) continue;
                        String title = row.optString("title", "Chapter " + (i + 1));
                        chapters.add(new OptionItem(String.valueOf(startMs), title));
                    }
                }
                applyEpisodeNavButtons();
                
            }

            if (root.has("qualities")) {
                qualities.clear();
                qualities.addAll(parseOptions(root.optJSONArray("qualities")));
            }
            if (root.has("audioTracks")) {
                audioTracks.clear();
                audioTracks.addAll(parseOptions(root.optJSONArray("audioTracks")));
            }
            if (root.has("subtitles")) {
                subtitles.clear();
                subtitles.addAll(parseOptions(root.optJSONArray("subtitles")));
            }
            if (root.has("versions")) {
                versions.clear();
                versions.addAll(parseOptions(root.optJSONArray("versions")));
            }
            JSONObject sidecarResolved = root.optJSONObject("sidecarResolved");
            runOnUiThread(() -> {
                if (sidecarResolved != null && pendingSidecarDownloadId != null
                    && pendingSidecarDownloadId.equals(sidecarResolved.optString("id", ""))) {
                    pendingSidecarDownloadId = null;
                    OptionItem picked = findSubtitleOption(sidecarResolved.optString("id", ""));
                    if (sidecarResolved.optBoolean("failed", false) || picked == null || picked.url.isEmpty()) {
                        toast(getString(R.string.player_subs_download_failed));
                    } else {
                        applySubtitleChoice(picked);
                    }
                }
                updateActionVisibility();
                updateChipLabels();
                applyTitleChrome();
                applyUpNextArt();
                if (statsVisible) refreshStatsOverlay();
                applyNightMode();
                applyRepeatMode();
                applyAudioDelay(false);
                applyVideoZoom();
                applySubtitleDelay();
                PlayerView view = findViewById(R.id.player_view);
                if (view != null) {
                    applySubtitleLook(view);
                    applyFrameRate(view);
                }
                probeSubtitleAutoSyncAvailability();
                if (subtitleAutoSync && subtitleAutoSyncAvailable && externalSrtSelected()
                    && subtitleAutoSyncOffsetMs == 0) {
                    requestSubtitleAutoSync();
                }
                if (subtitleSearchPending) {
                    subtitleSearchPending = false;
                    showSubtitleMenu();
                }
            });
        } catch (Exception e) {
            Log.w(TAG, "Failed to parse sessionJson", e);
        }
    }

    private void applyTitleChrome() {
        if (titleView != null) {
            String line = titleText == null ? "" : titleText;
            if (musicMode && subtitleText != null && !subtitleText.trim().isEmpty()) {
                line = line.isEmpty() ? subtitleText.trim() : (line + "\n" + subtitleText.trim());
            }
            titleView.setText(line);
        }
        if (metaView != null) {
            String meta = musicMode ? musicInfoLine() : (metaText == null ? "" : metaText.trim());
            if (meta.isEmpty() && !musicMode && subtitleText != null && !subtitleText.trim().isEmpty()) {
                meta = subtitleText.trim();
            }
            boolean parts = hasMetaParts && !musicMode;
            metaView.setText(meta);
            metaView.setVisibility(parts || meta.isEmpty() ? View.GONE : View.VISIBLE);
            if (epRow != null && epCodeView != null && epNameView != null) {
                boolean row = parts && (!partsCode.isEmpty() || !partsName.isEmpty());
                epRow.setVisibility(row ? View.VISIBLE : View.GONE);
                epCodeView.setText(partsCode);
                epCodeView.setVisibility(partsCode.isEmpty() ? View.GONE : View.VISIBLE);
                epNameView.setText(partsName);
                epNameView.setVisibility(partsName.isEmpty() ? View.GONE : View.VISIBLE);
            }
            if (detailsView != null) {
                detailsView.setText(partsDetails);
                detailsView.setVisibility(parts && !partsDetails.isEmpty() ? View.VISIBLE : View.GONE);
            }
            if (plex != null && !musicMode && detailsView != null) {
                String line = parts ? plex.detailsLine(partsCode, partsName, partsDetails) : "";
                detailsView.setText(line);
                detailsView.setVisibility(line.isEmpty() ? View.GONE : View.VISIBLE);
                plex.hideDetailsExtras(epRow);
            }
        }
        applyArtChrome();
        applyMusicLayout();
        if (musicMode) {
            if (logoView != null) {
                logoView.setVisibility(View.GONE);
                logoView.setImageDrawable(null);
            }
            return;
        }
        if (logoView == null) return;
        String url = logoUrl == null ? "" : logoUrl.trim();
        if (url.isEmpty()) {
            logoLoadGeneration += 1;
            pendingLogoUrl = "";
            loadedLogoUrl = "";
            showTitleText();
            return;
        }
        if (url.equals(loadedLogoUrl) && logoView.getVisibility() == View.VISIBLE) {
            logoView.setContentDescription(titleText);
            return;
        }
        if (url.equals(pendingLogoUrl)) return;
        pendingLogoUrl = url;
        showTitleText();
        final int gen = ++logoLoadGeneration;
        final String fetchUrl = url;
        final Map<String, String> imageHeaders = headersForImageUrl(fetchUrl);
        try {
            logoExecutor.execute(() -> {
                Bitmap bitmap = downloadLogoBitmap(fetchUrl, imageHeaders);
                if (bitmap != null) bitmap = trimTransparent(bitmap);
                final Bitmap ready = bitmap;
                mainHandler.post(() -> {
                    if (gen != logoLoadGeneration || isFinishing()) return;
                    if (ready == null || ready.getWidth() < 8 || ready.getHeight() < 8) {
                        pendingLogoUrl = "";
                        loadedLogoUrl = "";
                        showTitleText();
                        return;
                    }
                    sizeLogoForShape(ready);
                    logoView.setImageBitmap(ready);
                    logoView.setContentDescription(titleText);
                    logoView.setVisibility(View.VISIBLE);
                    if (titleView != null) titleView.setVisibility(View.GONE);
                    loadedLogoUrl = fetchUrl;
                    pendingLogoUrl = fetchUrl;
                });
            });
        } catch (Exception e) {
            Log.w(TAG, "Clear logo load skipped", e);
            pendingLogoUrl = "";
            showTitleText();
        }
    }

    /** Logo slot height (activity_player.xml) and the widest shape that still fills it. */
    private static final float LOGO_SLOT_DP = 58f;
    private static final float LOGO_FULL_RATIO = 2f;

    /**
     * Like the title pages, but stricter (the player logo sits over the picture): marks up to 2:1 fill the slot; wider wordmarks
     * (Gogglebox) shrink so they cover about the same area instead of spanning the screen.
     */
    private void sizeLogoForShape(Bitmap bitmap) {
        if (logoView == null || bitmap == null || bitmap.getHeight() < 1) return;
        float ratio = bitmap.getWidth() / (float) bitmap.getHeight();
        // Steeper than an area match: very wide wordmarks shrink well below a 2:1 mark.
        float scale = ratio > LOGO_FULL_RATIO ? (float) Math.pow(LOGO_FULL_RATIO / ratio, 0.75) : 1f;
        int height = Math.round(LOGO_SLOT_DP * scale * getResources().getDisplayMetrics().density);
        ViewGroup.LayoutParams params = logoView.getLayoutParams();
        if (params != null && params.height != height) {
            params.height = height;
            logoView.setLayoutParams(params);
        }
        // The slot (58dp min height) shrinks with the mark so the info lines sit right under it.
        setLogoSlotMinHeight(height);
    }

    private void setLogoSlotMinHeight(int px) {
        if (logoView == null || !(logoView.getParent() instanceof View)) return;
        View slot = (View) logoView.getParent();
        if (slot.getMinimumHeight() != px) slot.setMinimumHeight(px);
    }

    private void applyArtChrome() {
        if (artView == null) return;
        String url = artUrl == null ? "" : artUrl.trim();
        if (!musicMode || url.isEmpty()) {
            artView.setVisibility(View.GONE);
            artView.setImageDrawable(null);
            if (cdView != null) {
                cdView.reset();
                cdView.setVisibility(View.GONE);
            }
            showLyrics(false);
            lyricsKey = "";
            loadedArtUrl = "";
            return;
        }
        if (url.equals(loadedArtUrl) && (artView.getVisibility() == View.VISIBLE
            || (cdView != null && cdView.getVisibility() == View.VISIBLE))) {
            // Same album, next track: the case stays, the lyrics change.
            loadLyrics();
            return;
        }
        final String fetchUrl = url;
        final Map<String, String> imageHeaders = headersForImageUrl(fetchUrl);
        try {
            logoExecutor.execute(() -> {
                Bitmap bitmap = downloadLogoBitmap(fetchUrl, imageHeaders);
                final Bitmap ready = bitmap;
                mainHandler.post(() -> {
                    if (isFinishing()) return;
                    if (ready == null || ready.getWidth() < 8 || ready.getHeight() < 8) {
                        artView.setVisibility(View.GONE);
                        return;
                    }
                    chipArt = ready;
                    if (cdView != null) {
                        artView.setVisibility(View.GONE);
                        applyMusicStyle();
                        cdView.setArt(ready);
                        loadDiscArt();
                        loadBookletArt();
                        mainHandler.removeCallbacks(musicFade);
                        mainHandler.post(musicFade);
                        loadLyrics();
                        cdView.setPlaying(player != null && player.isPlaying());
                        cdView.setVisibility(View.VISIBLE);
                    } else {
                        artView.setImageBitmap(ready);
                        artView.setVisibility(View.VISIBLE);
                    }
                    loadedArtUrl = fetchUrl;
                });
            });
        } catch (Exception e) {
            Log.w(TAG, "Album art load skipped", e);
        }
    }

    /** Lyrics on: the CD moves up and shrinks a little to make room for three lines under it. */
    private android.content.SharedPreferences musicPrefs() {
        return getSharedPreferences("smp_player", MODE_PRIVATE);
    }

    /** CD or vinyl, and the beat pulse: the music player's look, chosen in its Settings sheet. */
    private void applyMusicStyle() {
        if (cdView == null) return;
        android.util.TypedValue accent = new android.util.TypedValue();
        int tint = getTheme().resolveAttribute(R.attr.playerAccent, accent, true) ? accent.data : NativeTheme.gold;
        cdView.setStyle(musicPrefs().getBoolean("vinyl", false), musicPrefs().getBoolean("pulse", true), tint);
    }

    /**
     * Crossfade (music): the track fades out over its last few seconds and the next one fades in, so songs run into
     * each other instead of stopping dead. Off unless chosen.
     */
    private final Runnable musicFade = new Runnable() {
        @Override
        public void run() {
            mainHandler.removeCallbacks(this);
            if (player == null || isFinishing()) return;
            int sec = musicMode ? musicPrefs().getInt("crossfadeSec", 0) : 0;
            float vol = 1f;
            if (sec > 0) {
                long fade = sec * 1000L;
                long pos = Math.max(0, contentPositionMs());
                long dur = contentDurationMs();
                vol = Math.min(1f, pos / (float) fade);
                if (dur > fade * 2) vol = Math.min(vol, Math.max(0f, (dur - pos) / (float) fade));
            }
            if (Math.abs(player.getVolume() - vol) > 0.01f) player.setVolume(vol);
            maybeAskGaplessNext();
            if (musicMode) mainHandler.postDelayed(this, 100);
        }
    };

    /** The player's Lyrics switch (Settings sheet), remembered on this device; on unless turned off. */
    private boolean lyricsEnabled() {
        return musicPrefs().getBoolean("lyricsOn", true);
    }

    private void showLyrics(boolean on) {
        if (lyricsView == null) return;
        on = on && lyricsEnabled();
        lyricsView.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) lyricsView.start();
        else lyricsView.stop();
        if (cdView != null) {
            float d = getResources().getDisplayMetrics().density;
            cdView.animate().translationY(on ? -96 * d : 0f).scaleX(on ? 0.74f : 1f).scaleY(on ? 0.74f : 1f)
                .setDuration(420).start();
        }
    }

    /** Synced lyrics for the playing track, from Plex (the track's lyrics stream, LRC). */
    private void loadLyrics() {
        if (lyricsView == null || !musicMode) return;
        final String key = ratingKey == null ? "" : ratingKey.trim();
        if (key.equals(lyricsKey)) return;
        lyricsKey = key;
        showLyrics(false);
        lyricsView.setLrc(null);
        if (key.isEmpty() || currentUrl == null || currentUrl.isEmpty()) return;
        final String origin;
        final String token;
        try {
            URI play = new URI(currentUrl);
            origin = play.getScheme() + "://" + play.getRawAuthority();
            String q = play.getRawQuery() == null ? "" : play.getRawQuery();
            String tok = "";
            for (String part : q.split("&")) {
                if (part.startsWith("X-Plex-Token=")) tok = part.substring("X-Plex-Token=".length());
            }
            token = tok;
        } catch (Exception e) {
            return;
        }
        try {
            logoExecutor.execute(() -> {
                String lrc = null;
                try {
                    String metaUrl = origin + "/library/metadata/" + java.net.URLEncoder.encode(key, "UTF-8")
                        + "?includeExternalMedia=1" + (token.isEmpty() ? "" : "&X-Plex-Token=" + token);
                    String json = fetchText(metaUrl, "application/json");
                    String streamKey = lyricsStreamKey(json);
                    if (streamKey != null) {
                        String lrcUrl = origin + streamKey + (token.isEmpty() ? "" : (streamKey.contains("?") ? "&" : "?") + "X-Plex-Token=" + token);
                        lrc = fetchText(lrcUrl, "*/*");
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Lyrics load skipped", e);
                }
                final String text = lrc;
                mainHandler.post(() -> {
                    if (isFinishing() || lyricsView == null || !key.equals(lyricsKey)) return;
                    showLyrics(lyricsView.setLrc(text));
                });
            });
        } catch (Exception e) {
            Log.w(TAG, "Lyrics load skipped", e);
        }
    }

    /** The track's lyrics stream (streamType 4), preferring time-synced LRC. */
    private static String lyricsStreamKey(String json) {
        if (json == null) return null;
        try {
            JSONArray meta = new JSONObject(json).optJSONObject("MediaContainer").optJSONArray("Metadata");
            if (meta == null || meta.length() == 0) return null;
            JSONArray media = meta.optJSONObject(0).optJSONArray("Media");
            String fallback = null;
            for (int m = 0; media != null && m < media.length(); m++) {
                JSONArray parts = media.optJSONObject(m).optJSONArray("Part");
                for (int p = 0; parts != null && p < parts.length(); p++) {
                    JSONArray streams = parts.optJSONObject(p).optJSONArray("Stream");
                    for (int i = 0; streams != null && i < streams.length(); i++) {
                        JSONObject st = streams.optJSONObject(i);
                        if (st == null || st.optInt("streamType") != 4) continue;
                        String k = st.optString("key", "");
                        if (k.isEmpty()) continue;
                        if ("lrc".equalsIgnoreCase(st.optString("codec", ""))) return k;
                        if (fallback == null) fallback = k;
                    }
                }
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }

    private String fetchText(String url, String accept) throws java.io.IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(8_000);
            conn.setReadTimeout(12_000);
            Map<String, String> headers = headersForImageUrl(url);
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) conn.setRequestProperty(entry.getKey(), entry.getValue());
            }
            conn.setRequestProperty("Accept", accept);
            if (conn.getResponseCode() >= 400) return null;
            try (java.io.InputStream in = conn.getInputStream()) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 512 * 1024) break;
                }
                return out.toString("UTF-8");
            }
        } finally {
            conn.disconnect();
        }
    }

    /**
     * The open sleeve's picture: another of the album's posters in Plex (an alternate or back cover), when it has one
     * that is not the cover already shown. Else the sleeve keeps the cover.
     */
    private void loadBookletArt() {
        if (cdView == null) return;
        final String album = albumKey == null ? "" : albumKey.trim();
        if (album.equals(loadedBookletAlbum)) return;
        loadedBookletAlbum = album;
        cdView.setBookletArt(null);
        if (album.isEmpty() || currentUrl == null || currentUrl.isEmpty()) return;
        final String origin;
        final String token;
        try {
            URI play = new URI(currentUrl);
            origin = play.getScheme() + "://" + play.getRawAuthority();
            String tok = "";
            String q = play.getRawQuery() == null ? "" : play.getRawQuery();
            for (String part : q.split("&")) if (part.startsWith("X-Plex-Token=")) tok = part.substring(13);
            token = tok;
        } catch (Exception e) {
            return;
        }
        logoExecutor.execute(() -> {
            Bitmap picked = null;
            try {
                String json = fetchText(origin + "/library/metadata/" + java.net.URLEncoder.encode(album, "UTF-8") + "/posters"
                    + (token.isEmpty() ? "" : "?X-Plex-Token=" + token), "application/json");
                JSONArray list = json == null ? null : new JSONObject(json).optJSONObject("MediaContainer").optJSONArray("Metadata");
                for (int i = 0; list != null && i < list.length() && picked == null; i++) {
                    JSONObject row = list.optJSONObject(i);
                    if (row == null || row.optBoolean("selected", false)) continue;
                    String key = row.optString("thumb", row.optString("key", ""));
                    if (key.isEmpty()) continue;
                    String url = key.startsWith("http") ? key
                        : origin + key + (token.isEmpty() ? "" : (key.contains("?") ? "&" : "?") + "X-Plex-Token=" + token);
                    picked = downloadLogoBitmap(url, headersForImageUrl(url), 900);
                }
            } catch (Exception e) {
                Log.w(TAG, "Sleeve art skipped", e);
            }
            final Bitmap ready = picked;
            mainHandler.post(() -> {
                if (isFinishing() || cdView == null || !album.equals(loadedBookletAlbum)) return;
                if (ready != null && ready.getWidth() >= 8 && ready.getHeight() >= 8) cdView.setBookletArt(ready);
            });
        });
    }

    /** The artist picture printed on the spinning CD (music); the cover stays on the disc until it arrives. */
    private void loadDiscArt() {
        if (cdView == null) return;
        final String url = discUrl == null ? "" : discUrl.trim();
        if (url.equals(loadedDiscUrl)) return;
        loadedDiscUrl = url;
        if (url.isEmpty()) {
            cdView.setDiscArt(null);
            return;
        }
        final Map<String, String> imageHeaders = headersForImageUrl(url);
        try {
            logoExecutor.execute(() -> {
                Bitmap bitmap = downloadLogoBitmap(url, imageHeaders);
                mainHandler.post(() -> {
                    if (isFinishing() || cdView == null || !url.equals(loadedDiscUrl)) return;
                    cdView.setDiscArt(bitmap != null && bitmap.getWidth() >= 8 && bitmap.getHeight() >= 8 ? bitmap : null);
                });
            });
        } catch (Exception e) {
            Log.w(TAG, "Disc art load skipped", e);
        }
    }

    private void setUpNextArtVisible(boolean visible) {
        View target = upNextArtFrame != null ? upNextArtFrame : upNextArt;
        if (target != null) target.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private boolean isUpNextArtVisible() {
        View target = upNextArtFrame != null ? upNextArtFrame : upNextArt;
        return target != null && target.getVisibility() == View.VISIBLE;
    }

    private void applyUpNextArt() {
        if (upNextArt == null) return;
        String url = nextThumbUrl == null ? "" : nextThumbUrl.trim();
        if (url.isEmpty()) {
            setUpNextArtVisible(false);
            upNextArt.setImageDrawable(null);
            loadedUpNextThumb = "";
            return;
        }
        if (url.equals(loadedUpNextThumb) && isUpNextArtVisible()) return;
        final String fetchUrl = url;
        final Map<String, String> imageHeaders = headersForImageUrl(fetchUrl);
        try {
            logoExecutor.execute(() -> {
                Bitmap bitmap = downloadLogoBitmap(fetchUrl, imageHeaders);
                final Bitmap ready = bitmap;
                mainHandler.post(() -> {
                    if (isFinishing() || upNextArt == null) return;
                    if (ready == null || ready.getWidth() < 8 || ready.getHeight() < 8) {
                        setUpNextArtVisible(false);
                        return;
                    }
                    upNextArt.setImageBitmap(ready);
                    setUpNextArtVisible(true);
                    loadedUpNextThumb = fetchUrl;
                });
            });
        } catch (Exception e) {
            Log.w(TAG, "Up next art load skipped", e);
        }
    }

    private boolean isStatsKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_INFO
            || keyCode == KeyEvent.KEYCODE_F1
            || keyCode == KeyEvent.KEYCODE_WINDOW;
    }

    private void toggleStatsOverlay() {
        statsVisible = !statsVisible;
        if (statsView != null) statsView.setVisibility(statsVisible ? View.VISIBLE : View.GONE);
        if (statsVisible) refreshStatsOverlay();
    }

    private void hideStatsOverlay() {
        statsVisible = false;
        if (statsView != null) statsView.setVisibility(View.GONE);
    }

    private String playbackModeLabel() {
        if (liveStream) return getString(R.string.player_live);
        String mode = streamMode == null ? "" : streamMode.trim();
        // The stream actually open decides: the JS mode stays "directPlay" when the player falls
        // back to HLS or a lower quality itself, which left the badge stuck on Direct Play.
        if (PlaybackUrls.isTranscodeUrl(currentUrl)) {
            if (!transcodeDetail.isEmpty() && currentUrl.equals(transcodeDetailUrl)) return transcodeDetail;
            return "directStream".equalsIgnoreCase(mode)
                ? getString(R.string.player_direct_stream)
                : getString(R.string.player_transcode);
        }
        if ("directPlay".equalsIgnoreCase(mode)) return getString(R.string.player_direct_play);
        if ("directStream".equalsIgnoreCase(mode)) return getString(R.string.player_direct_stream);
        if ("transcode".equalsIgnoreCase(mode) || PlaybackUrls.isTranscodeUrl(currentUrl)) {
            return getString(R.string.player_transcode);
        }
        if (currentUrl != null && (currentUrl.contains("/library/parts/") || currentUrl.contains("/file/"))) {
            return getString(R.string.player_direct_play);
        }
        return getString(R.string.player_direct_stream);
    }

    private String formatBitrateLabel(int bitrate) {
        if (bitrate <= 0) return "";
        double mbps = streamKbps(bitrate) / 1000.0;
        return String.format(Locale.US, "%.1f Mbps", mbps);
    }

    private String currentQualityLabel() {
        if (qualityId == null || qualityId.isEmpty()) return "";
        for (OptionItem row : qualities) {
            if (qualityId.equals(row.id)) return row.label;
        }
        return qualityId;
    }

    private String currentAudioLabel() {
        if (audioStreamId == null || audioStreamId.isEmpty()) return "";
        for (OptionItem row : audioTracks) {
            if (audioStreamId.equals(row.id)) return row.label;
        }
        return "";
    }

    /** Plex reports kbps; anything above 1 Gbps worth of kbps is really bits per second. */
    /** TrueHD and every DTS flavour: bitstream to HDMI, or decoded by FFmpeg. */
    private static boolean isBitstreamOnlyMime(String mimeType) {
        if (mimeType == null) return false;
        return MimeTypes.AUDIO_TRUEHD.equals(mimeType) || mimeType.startsWith("audio/vnd.dts");
    }

    /** TrueHD / DTS the sink must refuse: bitstream is off, or the forced attempt failed. */
    private boolean blocksBitstream(Format format) {
        return (!audioPassthrough || bitstreamForceFailed) && isBitstreamOnlyAudio(format);
    }

    private static boolean isBitstreamOnlyAudio(Format format) {
        return format != null && isBitstreamOnlyMime(format.sampleMimeType);
    }

    private static int streamKbps(int bitrate) {
        if (bitrate <= 0) return 0;
        return bitrate > 1_000_000 ? bitrate / 1000 : bitrate;
    }

    /**
     * Network buffer byte cap: about 40 seconds of the stream, never below the old 48MB,
     * and never more than 40% of the Java heap the allocator draws from (256MB ceiling).
     */
    private static int networkBufferBytes(int bitrate) {
        final long floor = 48L * 1024 * 1024;
        long heapCap = (long) (Runtime.getRuntime().maxMemory() * 0.4);
        long cap = Math.max(floor, Math.min(heapCap, 256L * 1024 * 1024));
        int kbps = streamKbps(bitrate);
        long wanted = kbps <= 0 ? floor : (long) kbps * 1000L / 8L * 40L;
        long bytes = Math.max(floor, Math.min(wanted, cap));
        Log.i(TAG, "Network buffer " + (bytes / (1024 * 1024)) + "MB for " + kbps + " kbps (heap "
            + (Runtime.getRuntime().maxMemory() / (1024 * 1024)) + "MB)");
        return (int) bytes;
    }

    private void refreshStatsOverlay() {
        if (statsView == null || !statsVisible) return;
        int width = streamWidth;
        int height = streamHeight;
        int bitrate = streamBitrate;
        String videoCodec = streamVideoCodec == null ? "" : streamVideoCodec.trim();
        String audioCodec = streamAudioCodec == null ? "" : streamAudioCodec.trim();
        if (player != null) {
            VideoSize size = player.getVideoSize();
            if (size != null) {
                if (size.width > 0) width = size.width;
                if (size.height > 0) height = size.height;
            }
            try {
                Tracks tracks = player.getCurrentTracks();
                for (Tracks.Group group : tracks.getGroups()) {
                    if (group.getType() != C.TRACK_TYPE_VIDEO && group.getType() != C.TRACK_TYPE_AUDIO) continue;
                    for (int i = 0; i < group.length; i++) {
                        if (!group.isTrackSelected(i)) continue;
                        Format format = group.getTrackFormat(i);
                        if (group.getType() == C.TRACK_TYPE_VIDEO) {
                            if (format.width > 0) width = format.width;
                            if (format.height > 0) height = format.height;
                            if (format.bitrate > 0) bitrate = format.bitrate;
                            if (format.sampleMimeType != null && videoCodec.isEmpty()) {
                                videoCodec = format.sampleMimeType.replace("video/", "");
                            }
                            if (format.codecs != null && !format.codecs.isEmpty()) videoCodec = format.codecs;
                        } else if (audioCodec.isEmpty()) {
                            if (format.sampleMimeType != null) audioCodec = format.sampleMimeType.replace("audio/", "");
                            if (format.codecs != null && !format.codecs.isEmpty()) audioCodec = format.codecs;
                        }
                    }
                }
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
        StringBuilder lines = new StringBuilder();
        lines.append(playbackModeLabel());
        String dims = "";
        if (width > 0 && height > 0) dims = width + "×" + height;
        else if (streamResolution != null && !streamResolution.trim().isEmpty()) dims = streamResolution.trim();
        if (!dims.isEmpty()) lines.append('\n').append(dims);
        String rate = formatBitrateLabel(bitrate);
        if (!rate.isEmpty()) lines.append('\n').append(rate);
        String codecs = "";
        if (!videoCodec.isEmpty() && !audioCodec.isEmpty()) codecs = videoCodec + " / " + audioCodec;
        else if (!videoCodec.isEmpty()) codecs = videoCodec;
        else if (!audioCodec.isEmpty()) codecs = audioCodec;
        if (!codecs.isEmpty()) lines.append('\n').append(codecs);
        if (streamContainer != null && !streamContainer.trim().isEmpty()) {
            lines.append('\n').append(streamContainer.trim().toUpperCase(Locale.US));
        }
        String quality = currentQualityLabel();
        if (!quality.isEmpty()) lines.append('\n').append(quality);
        String audio = currentAudioLabel();
        if (!audio.isEmpty()) lines.append('\n').append(audio);
        statsView.setText(lines.toString());
        statsView.setTypeface(Typeface.MONOSPACE);
    }

    private void showTitleText() {
        if (logoView != null) {
            logoView.setVisibility(View.GONE);
            logoView.setImageDrawable(null);
            setLogoSlotMinHeight(Math.round(LOGO_SLOT_DP * getResources().getDisplayMetrics().density));
        }
        if (titleView != null) titleView.setVisibility(View.VISIBLE);
    }

    private boolean hasCast() {
        return castPanel != null && castRow != null && !castMembers.isEmpty() && !liveStream && !musicMode;
    }

    private boolean isCastStripVisible() {
        return castPanel != null && castPanel.getVisibility() == View.VISIBLE;
    }

    private boolean isCastStripFocused() {
        View focus = getCurrentFocus();
        return focus != null && castRow != null && isCastStripVisible() && isDescendantOf(focus, castRow);
    }

    /** Down from the transport row (not the seek bar, except in the Plex layout) opens the strip. */
    private boolean canOpenCastStrip() {
        if (!hasCast() || isCastStripVisible()) return false;
        View focus = getCurrentFocus();
        return focus != null && (plex != null || focus != seekBar) && chrome != null && isDescendantOf(focus, chrome);
    }

    private void showCastStrip() {
        if (!hasCast()) return;
        buildCastCards();
        castPanel.setVisibility(View.VISIBLE);
        if (castRow.getChildCount() > 0) castRow.getChildAt(0).requestFocus();
        // Once laid out: Skip intro / credits rides up with the controls instead of covering the cast.
        castPanel.post(this::placeSkipRow);
    }

    /** Skip intro / credits sits above the cast strip while it is open (the controls move up by its height). */
    private void placeSkipRow() {
        if (skipRow == null) return;
        float lift = castPanel != null && castPanel.getVisibility() == View.VISIBLE ? castPanel.getHeight() : 0f;
        // The row's margin clears the controls. With them away it drops to where the Up next
        // button sits (32dp up, not 96dp), so the two end-of-video buttons line up.
        float drop = chromeVisible ? 0f : 64f * getResources().getDisplayMetrics().density;
        float to = drop - lift;
        if (Math.abs(skipRow.getTranslationY() - to) < 1f) return;
        skipRow.animate().translationY(to).setDuration(180)
            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    private void hideCastStrip(boolean focusPlay) {
        if (castPanel == null || !isCastStripVisible()) return;
        boolean hadFocus = isCastStripFocused();
        castPanel.setVisibility(View.GONE);
        placeSkipRow();
        if ((focusPlay || hadFocus) && chromeVisible && playPauseBtn != null) playPauseBtn.requestFocus();
    }

    private void buildCastCards() {
        if (castRow == null) return;
        StringBuilder sig = new StringBuilder();
        for (CastMember member : castMembers) sig.append(member.name).append('|');
        if (sig.toString().equals(castBuiltFor) && castRow.getChildCount() == castMembers.size()) return;
        castBuiltFor = sig.toString();
        castRow.removeAllViews();
        float dp = getResources().getDisplayMetrics().density;
        // Sized like the title page's Top Cast row (px at 1920): 180 photo, 198 card, 18 gap, 17 / 14 text.
        float u = getResources().getDisplayMetrics().widthPixels / 1920f;
        // Focus is a thin accent ring round the photo only: no box, the text stays white.
        ColorStateList nameColors = ColorStateList.valueOf(0xFFFFFFFF);
        ColorStateList roleColors = ColorStateList.valueOf(0xB3FFFFFF);
        android.util.TypedValue accentValue = new android.util.TypedValue();
        int accent = getTheme().resolveAttribute(R.attr.playerAccent, accentValue, true) ? accentValue.data : 0xFFFFFFFF;
        int lastId = 0;
        for (int i = 0; i < castMembers.size(); i++) {
            final CastMember member = castMembers.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setId(View.generateViewId());
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            card.setFocusable(true);
            card.setClickable(true);
            card.setPadding(0, Math.round(6 * u), 0, Math.round(6 * u));
            card.setBackground(new android.graphics.drawable.ColorDrawable(0x00000000));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(Math.round(198 * u), LinearLayout.LayoutParams.WRAP_CONTENT);
            cardLp.setMarginEnd(Math.round(18 * u));
            card.setLayoutParams(cardLp);

            ImageView photo = new ImageView(this);
            int size = Math.round(180 * u);
            photo.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(0x00000000);
            // The app's focus ring (Settings: ring colour / thickness), the same as Home and title pages.
            int ringColor = NativeHomeView.ringColor != 0 ? NativeHomeView.ringColor : Color.rgb(245, 245, 245);
            ring.setStroke(Math.max(1, Math.round(3 * dp * NativeHomeView.ringScale)), ringColor);
            StateListDrawable ringStates = new StateListDrawable();
            ringStates.addState(new int[] { android.R.attr.state_focused }, ring);
            ringStates.addState(new int[] {}, new android.graphics.drawable.ColorDrawable(0x00000000));
            photo.setForeground(ringStates);
            photo.setDuplicateParentStateEnabled(true);
            photo.setImageDrawable(new InitialsDrawable(member.name, 0x33FFFFFF, size, NativeFonts.face(this, 700)));
            card.addView(photo);
            loadCastPhoto(member.thumb, photo);

            TextView name = new TextView(this);
            name.setText(member.name);
            name.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 17 * u);
            name.setTypeface(NativeFonts.face(this, 700));
            name.setTextColor(nameColors);
            name.setDuplicateParentStateEnabled(true);
            name.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            nameLp.topMargin = Math.round(12 * u);
            name.setLayoutParams(nameLp);
            card.addView(name);

            if (!member.role.isEmpty()) {
                TextView role = new TextView(this);
                role.setText(member.role);
                role.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 14 * u);
                role.setTypeface(NativeFonts.face(this, 400));
                LinearLayout.LayoutParams roleLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                roleLp.topMargin = Math.round(3 * u);
                role.setLayoutParams(roleLp);
                role.setTextColor(roleColors);
                role.setDuplicateParentStateEnabled(true);
                role.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                role.setMaxLines(2);
                role.setEllipsize(TextUtils.TruncateAt.END);
                card.addView(role);
            }

            card.setOnClickListener(v -> openCastPerson(member));
            castRow.addView(card);
            if (i == 0) card.setNextFocusLeftId(card.getId());
            lastId = card.getId();
        }
        // The ends of the strip stay put instead of jumping up into the controls.
        View last = castRow.getChildCount() > 0 ? castRow.getChildAt(castRow.getChildCount() - 1) : null;
        if (last != null) last.setNextFocusRightId(lastId);
    }

    /** A cast member with no photo: a soft circle with their initials. */
    private static final class InitialsDrawable extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint text = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final String initials;
        private final int size;

        InitialsDrawable(String name, int color, int size, Typeface face) {
            this.size = size;
            fill.setColor(color);
            text.setColor(0xCCFFFFFF);
            text.setTextAlign(android.graphics.Paint.Align.CENTER);
            text.setTypeface(face);
            text.setTextSize(size * 0.36f);
            String[] parts = (name == null ? "" : name.trim()).split("\\s+");
            StringBuilder out = new StringBuilder();
            if (parts.length > 0 && !parts[0].isEmpty()) out.append(Character.toUpperCase(parts[0].charAt(0)));
            if (parts.length > 1 && !parts[parts.length - 1].isEmpty()) out.append(Character.toUpperCase(parts[parts.length - 1].charAt(0)));
            initials = out.toString();
        }

        @Override
        public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect b = getBounds();
            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            canvas.drawCircle(cx, cy, Math.min(b.width(), b.height()) / 2f, fill);
            canvas.drawText(initials, cx, cy - (text.descent() + text.ascent()) / 2f, text);
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable android.graphics.ColorFilter filter) { fill.setColorFilter(filter); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
    }

    private void loadCastPhoto(String url, ImageView target) {
        if (url == null || url.isEmpty()) return;
        Bitmap cached = castPhotos.get(url);
        if (cached != null) {
            target.setImageDrawable(roundPhoto(cached));
            return;
        }
        final Map<String, String> imageHeaders = headersForImageUrl(url);
        try {
            logoExecutor.execute(() -> {
                Bitmap raw = downloadLogoBitmap(url, imageHeaders, CAST_PHOTO_MAX_SIDE);
                // Portrait headshots: a square from just above the middle keeps the face.
                Bitmap square = null;
                if (raw != null && raw.getWidth() > 8 && raw.getHeight() > 8) {
                    int side = Math.min(raw.getWidth(), raw.getHeight());
                    int x = (raw.getWidth() - side) / 2;
                    int y = (raw.getHeight() - side) / 4;
                    square = Bitmap.createBitmap(raw, x, y, side, side);
                }
                final Bitmap ready = square;
                mainHandler.post(() -> {
                    if (ready == null || isFinishing()) return;
                    castPhotos.put(url, ready);
                    target.setImageDrawable(roundPhoto(ready));
                });
            });
        } catch (Exception e) {
            Log.w(TAG, "Cast photo load skipped", e);
        }
    }

    private RoundedBitmapDrawable roundPhoto(Bitmap bitmap) {
        RoundedBitmapDrawable round = RoundedBitmapDrawableFactory.create(getResources(), bitmap);
        round.setCircular(true);
        return round;
    }

    private void scheduleWhoIsOnScreen() {
        mainHandler.removeCallbacks(whoIsOnScreenRunnable);
        // "Button on pause": nothing runs by itself; the Who's on screen button appears instead.
        if (whoIsOnScreenManual) {
            setVisible(facesBtn, whoIsOnScreen && !liveStream && !musicMode && facesView != null && player != null
                && (!isTelevision() || facesUntunneled));
            return;
        }
        Log.i(TAG, "WhoIsOnScreen schedule: on=" + whoIsOnScreen + " live=" + liveStream + " music=" + musicMode
            + " view=" + (facesView != null) + " player=" + (player != null));
        if (!whoIsOnScreen || liveStream || musicMode || facesView == null || player == null) return;
        // Tunneled (TV, 4K): the picture can't be read, so stay quiet rather than fail every pause.
        if (isTelevision() && !facesUntunneled) return;
        mainHandler.postDelayed(whoIsOnScreenRunnable, WHO_IS_ON_SCREEN_DELAY_MS);
    }

    private void cancelWhoIsOnScreen() {
        mainHandler.removeCallbacks(whoIsOnScreenRunnable);
        if (player == null || player.getPlayWhenReady()) setVisible(facesBtn, false);
        if (faceEngine != null) faceEngine.cancel();
        if (facesView != null) facesView.clear();
    }

    private void runWhoIsOnScreen() {
        Log.i(TAG, "WhoIsOnScreen run: playWhenReady=" + (player != null && player.getPlayWhenReady())
            + " userPaused=" + userPaused + " state=" + (player == null ? -1 : player.getPlaybackState())
            + " cast=" + castMembers.size());
        if (player == null || player.getPlayWhenReady() || !userPaused || finishing || facesView == null) return;
        if (player.getPlaybackState() != Player.STATE_READY) return;
        List<WhoIsOnScreen.Person> people = new ArrayList<>();
        for (CastMember member : faceCastMembers.isEmpty() ? castMembers : faceCastMembers) {
            people.add(new WhoIsOnScreen.Person(member.id, member.name, member.role, member.thumb));
        }
        if (people.isEmpty()) return;
        if (faceEngine == null) faceEngine = new WhoIsOnScreen(this);
        PlayerView playerView = findViewById(R.id.player_view);
        View surface = playerView == null ? null : playerView.getVideoSurfaceView();
        if (!(surface instanceof SurfaceView) || surface.getWidth() < 16 || surface.getHeight() < 16) return;
        // Short on memory: skip the scan rather than let the system kill the whole app mid-pause.
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mem = new android.app.ActivityManager.MemoryInfo();
            if (am != null) {
                am.getMemoryInfo(mem);
                if (mem.lowMemory || mem.availMem < 350L * 1024L * 1024L) {
                    Log.w(TAG, "Who's on screen skipped: low memory (" + (mem.availMem / 1048576L) + " MB free)");
                    showFacesFailed();
                    return;
                }
            }
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        facesView.showStatus(getString(R.string.player_faces_looking));
        // Copy the paused picture off the surface (no second decoder), at most 1280 wide.
        int width = Math.min(960, surface.getWidth());
        int height = Math.max(1, Math.round(surface.getHeight() * (width / (float) surface.getWidth())));
        final Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        final long copyStarted = android.os.SystemClock.elapsedRealtime();
        try {
            android.view.PixelCopy.request((SurfaceView) surface, frame, copyResult -> {
                if (finishing || player == null || player.getPlayWhenReady() || facesView == null) return;
                if (copyResult != android.view.PixelCopy.SUCCESS || looksBlank(frame)) {
                    showFacesFailed();
                    return;
                }
                long frameMs = android.os.SystemClock.elapsedRealtime() - copyStarted;
                faceEngine.run(frame, frameMs, people,
                    url -> downloadLogoBitmap(url, headersForImageUrl(url), FACE_PHOTO_MAX_SIDE),
                    (index, total) -> mainHandler.post(() -> {
                        if (finishing || player == null || player.getPlayWhenReady() || facesView == null) return;
                        facesView.showStatus(getString(R.string.player_faces_learning, index, total));
                    }),
                    result -> mainHandler.post(() -> {
                        if (finishing || player == null || player.getPlayWhenReady() || facesView == null) return;
                        facesView.showResult(result, videoRectInFaces(result));
                    }));
            }, mainHandler);
        } catch (Throwable error) {
            Log.w(TAG, "Who's on screen frame copy failed", error);
            showFacesFailed();
        }
    }

    /** A short "couldn't read this shot" that clears itself. */
    private void showFacesFailed() {
        if (facesView == null) return;
        WhoIsOnScreen.Result failed = new WhoIsOnScreen.Result();
        failed.error = "frame";
        facesView.showResult(failed, new RectF());
    }

    /**
     * OK on a picked face: a named one leaves the player (place saved, as on Back) for that
     * person's page; an unnamed one asks "Who is this?".
     */
    private boolean openPickedFace() {
        WhoIsOnScreen.FoundFace face = facesView == null ? null : facesView.selectedFace();
        if (face == null) return false;
        if (face.person == null) return askWhoIsThis(face);
        WhoIsOnScreen.Person person = face.person;
        openCastPerson(new CastMember(person.id, person.name, person.role, person.thumb));
        return true;
    }

    /** Hold OK on a picked face: correct its name. */
    private boolean tagPickedFace() {
        WhoIsOnScreen.FoundFace face = facesView == null ? null : facesView.selectedFace();
        return face != null && askWhoIsThis(face);
    }

    /**
     * Everyone in the cast, closest match first. The pick names the face now and is kept as one
     * more reference for that person, so they are recognised in later scans and other titles.
     */
    private boolean askWhoIsThis(WhoIsOnScreen.FoundFace face) {
        if (face.ranked.isEmpty() || faceEngine == null) {
            toast(getString(R.string.player_no_options));
            return true;
        }
        final List<WhoIsOnScreen.Person> people = new ArrayList<>(face.ranked);
        String[] labels = new String[people.size()];
        int checked = 0;
        for (int i = 0; i < people.size(); i++) {
            WhoIsOnScreen.Person person = people.get(i);
            labels[i] = person.role == null || person.role.isEmpty()
                ? person.name
                : person.name + "  ·  " + person.role;
            if (person == face.person) checked = i;
        }
        showOptionSheet(getString(R.string.player_faces_unknown), labels, checked, which -> {
            WhoIsOnScreen.Person picked = people.get(which);
            if (facesView != null) facesView.nameFace(face, picked);
            faceEngine.learn(picked, face.vector);
            toast(getString(R.string.player_faces_learned, picked.name));
        }, PlayerMenuNav.Return.CLOSE);
        return true;
    }

    /** Tunneled playback (test turned on mid-film) leaves the copied picture black. */
    private static boolean looksBlank(Bitmap frame) {
        int stepX = Math.max(1, frame.getWidth() / 16);
        int stepY = Math.max(1, frame.getHeight() / 9);
        for (int y = stepY / 2; y < frame.getHeight(); y += stepY) {
            for (int x = stepX / 2; x < frame.getWidth(); x += stepX) {
                int p = frame.getPixel(x, y);
                if (((p >> 16) & 0xFF) > 12 || ((p >> 8) & 0xFF) > 12 || (p & 0xFF) > 12) return false;
            }
        }
        return true;
    }

    /** Where the picture sits inside the faces overlay: surface box (zoom included), then fit or fill. */
    private RectF videoRectInFaces(WhoIsOnScreen.Result result) {
        RectF out = new RectF(0, 0, facesView.getWidth(), facesView.getHeight());
        PlayerView playerView = findViewById(R.id.player_view);
        View surface = playerView == null ? null : playerView.getVideoSurfaceView();
        if (surface == null || surface.getWidth() == 0 || !(surface.getParent() instanceof View)) return out;
        RectF box = new RectF(0, 0, surface.getWidth(), surface.getHeight());
        surface.getMatrix().mapRect(box);
        box.offset(surface.getLeft(), surface.getTop());
        int[] parentAt = new int[2];
        int[] overlayAt = new int[2];
        ((View) surface.getParent()).getLocationInWindow(parentAt);
        facesView.getLocationInWindow(overlayAt);
        box.offset(parentAt[0] - overlayAt[0], parentAt[1] - overlayAt[1]);
        if (result.frameWidth <= 0 || result.frameHeight <= 0) return box;
        float frameAspect = (float) result.frameWidth / result.frameHeight;
        float boxAspect = box.width() / Math.max(1f, box.height());
        boolean fitWidth = videoFill ? frameAspect < boxAspect : frameAspect > boxAspect;
        float w = fitWidth ? box.width() : box.height() * frameAspect;
        float h = fitWidth ? box.width() / frameAspect : box.height();
        return new RectF(box.centerX() - w / 2f, box.centerY() - h / 2f, box.centerX() + w / 2f, box.centerY() + h / 2f);
    }

    /** OK on a cast card: leave the player (progress saved as on Back) and open that person. */
    private void openCastPerson(CastMember member) {
        try {
            JSONObject person = new JSONObject();
            person.put("id", member.id);
            person.put("name", member.name);
            person.put("thumb", member.thumb);
            openPersonJson = person.toString();
        } catch (Exception ignored) {
            openPersonJson = null;
        }
        finishWithResult(false, false);
    }

    private Bitmap downloadLogoBitmap(String url, Map<String, String> headers) {
        return downloadLogoBitmap(url, headers, 0);
    }

    /**
     * maxSide > 0 decodes already shrunk (power-of-two sampling) so the longest side lands at
     * maxSide..2×maxSide. A full TMDB headshot decoded at full size is ~24 MB; two dozen of those
     * pushed Android to throw away the app's main screen while the player was open.
     */
    private Bitmap downloadLogoBitmap(String url, Map<String, String> headers, int maxSide) {
        if (url == null || url.isEmpty() || "null".equals(url)) return null; // nothing to fetch (a title with no logo, or a JSON null that became the text "null"): not an error
        HttpURLConnection conn = null;
        try {
            URL parsed = new URL(url);
            conn = (HttpURLConnection) parsed.openConnection();
            conn.setConnectTimeout(8_000);
            conn.setReadTimeout(12_000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestMethod("GET");
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        conn.setRequestProperty(entry.getKey(), entry.getValue());
                    }
                }
            }
            if (conn.getRequestProperty("Accept") == null) {
                conn.setRequestProperty("Accept", "image/*,*/*;q=0.8");
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    if (out.size() > 4_000_000) return null;
                }
                byte[] data = out.toByteArray();
                if (data.length < 32) return null;
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                if (maxSide > 0) {
                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
                    int longest = Math.max(bounds.outWidth, bounds.outHeight);
                    // PNG sub-sampling drops pixels (jagged strokes): keep twice the size and let mipmaps shrink it.
                    int keep = "image/png".equalsIgnoreCase(bounds.outMimeType) ? 2 : 1;
                    int sample = 1;
                    while (longest / (sample * 2) >= maxSide * keep) sample *= 2;
                    opts.inSampleSize = sample;
                }
                Bitmap decoded = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
                if (decoded != null && decoded.hasAlpha()) decoded.setHasMipMap(true);
                return decoded;
            }
        } catch (Exception e) {
            Log.w(TAG, "Image download failed: " + e.getClass().getSimpleName() + " " + SpLog.msg(e));
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private Map<String, String> headersForImageUrl(String url) {
        Map<String, String> headers = headersWithCookies(url, PlaybackUrls.parseHeaders(headersJson));
        try {
            URI video = new URI(currentUrl);
            URI image = new URI(url);
            String videoHost = video.getHost();
            String imageHost = image.getHost();
            if (videoHost != null && imageHost != null && videoHost.equalsIgnoreCase(imageHost)) {
                return headers;
            }
        } catch (Exception ignored) { SpLog.swallowed(ignored); }
        Map<String, String> slim = new HashMap<>();
        slim.put("User-Agent", USER_AGENT);
        slim.put("Accept", "image/*,*/*;q=0.8");
        return slim;
    }

    private static Bitmap trimTransparent(Bitmap src) {
        if (src == null || !src.hasAlpha()) return src;
        int width = src.getWidth();
        int height = src.getHeight();
        if (width <= 2 || height <= 2) return src;
        int[] pixels = new int[width * height];
        src.getPixels(pixels, 0, width, 0, 0, width, height);
        int left = width;
        int top = height;
        int right = -1;
        int bottom = -1;
        for (int y = 0; y < height; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                int alpha = (pixels[row + x] >>> 24) & 0xFF;
                if (alpha <= 20) continue;
                if (x < left) left = x;
                if (x > right) right = x;
                if (y < top) top = y;
                if (y > bottom) bottom = y;
            }
        }
        if (right < left || bottom < top) return src;
        int pad = 2;
        left = Math.max(0, left - pad);
        top = Math.max(0, top - pad);
        right = Math.min(width - 1, right + pad);
        bottom = Math.min(height - 1, bottom + pad);
        int cropW = right - left + 1;
        int cropH = bottom - top + 1;
        if (cropW >= width - 1 && cropH >= height - 1) return src;
        try {
            return Bitmap.createBitmap(src, left, top, cropW, cropH);
        } catch (Exception ignored) {
            return src;
        }
    }

    private void applyNightMode() {
        applyPlaybackVolume();
    }

    private void applyPlaybackVolume() {
        if (player == null) return;
        float volume = nightMode ? 0.55f : 1f;
        if (!nightMode && audioBoost > 100) {
            // Soft nudge on Direct Play; real boost is the transcode audioBoost query.
            volume = Math.min(1.35f, audioBoost / 100f);
        }
        player.setVolume(volume);
    }

    private static String normalizeSkipMode(@Nullable String raw, boolean legacyAuto) {
        String mode = raw == null ? "" : raw.trim().toLowerCase(Locale.US);
        if ("off".equals(mode) || "manual".equals(mode) || "auto".equals(mode)) return mode;
        return legacyAuto ? "auto" : "manual";
    }

    private String skipModeLabel(String mode) {
        if ("off".equals(mode)) return getString(R.string.player_skip_off);
        if ("auto".equals(mode)) return getString(R.string.player_skip_auto);
        return getString(R.string.player_skip_manual);
    }

    private void emitSettings() {
        EventData data = new EventData();
        data.put("skipIntroMode", skipIntroMode);
        data.put("skipCreditsMode", skipCreditsMode);
        data.put("autoSkipIntro", "auto".equals(skipIntroMode));
        data.put("autoSkipCredits", "auto".equals(skipCreditsMode));
        data.put("rewindOnResumeSec", rewindOnResumeSec);
        data.put("audioBoost", audioBoost);
        data.put("burnSubtitles", burnSubtitles);
        data.put("subtitleDelayMs", subtitleDelayMs);
        data.put("subtitleAutoSync", subtitleAutoSync);
        data.put("audioPassthrough", audioPassthrough);
        data.put("cinemaTrailerCount", cinemaTrailerCount);
        data.put("cinemaTrailers", cinemaTrailerCount > 0);
        data.put("autoplayNext", autoplayNext);
        data.put("nightMode", nightMode);
        data.put("matchFrameRate", matchFrameRate);
        data.put("subtitleSize", subtitleSizePct);
        data.put("subtitleColor", subtitleColor);
        data.put("subtitleBackground", subtitleBackground);
        data.put("subtitlePosition", subtitlePosition);
        PlayerBridge.get().emit("settings", data);
    }

    private void rebuildStreamAfterSettings() {
        mainHandler.postDelayed(
            () -> requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex),
            60
        );
    }

    private boolean subtitlesCurrentlyBurned() {
        if (subtitleStreamId == null || subtitleStreamId.isEmpty()) return false;
        if (sidecarSubtitleUrl != null && !sidecarSubtitleUrl.isEmpty()) return false;
        OptionItem row = findSubtitleOption(subtitleStreamId);
        return subtitleNeedsBurn(row);
    }

    private void applySubtitleLook(PlayerView playerView) {
        if (playerView == null) return;
        SubtitleView subtitleView = playerView.getSubtitleView();
        if (subtitleView == null) return;
        int fg;
        try {
            fg = Color.parseColor(subtitleColor);
        } catch (Exception ignored) {
            fg = Color.WHITE;
        }
        int windowColor = Color.TRANSPARENT;
        if ("dim".equals(subtitleBackground)) windowColor = Color.argb(110, 0, 0, 0);
        else if ("solid".equals(subtitleBackground)) windowColor = Color.argb(220, 0, 0, 0);
        CaptionStyleCompat style = new CaptionStyleCompat(
            fg,
            Color.TRANSPARENT,
            windowColor,
            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
            Color.BLACK,
            // System sans-serif (Roboto) at regular weight, like Plex's player. Bold read
            // heavier than people were used to. ASS/SSA styling and <b> tags still apply.
            Typeface.create("sans-serif", Typeface.NORMAL)
        );
        subtitleView.setStyle(style);
        subtitleView.setFractionalTextSize(0.0533f * (Math.max(50, Math.min(200, subtitleSizePct)) / 100f));
        if ("top".equals(subtitlePosition)) {
            subtitleView.setBottomPaddingFraction(0.72f);
        } else if ("middle".equals(subtitlePosition)) {
            subtitleView.setBottomPaddingFraction(0.42f);
        } else {
            subtitleView.setBottomPaddingFraction(0.08f);
        }
    }

    private void applyFrameRate(PlayerView playerView) {
        if (playerView == null) return;
        boolean match = matchFrameRate && videoFrameRate > 0;
        // Session JSON refreshes often — do not re-switch HDMI for the same fps.
        if (match == appliedSurfaceMatch
            && (!match || Math.abs(appliedSurfaceFps - videoFrameRate) < 0.01f)) {
            return;
        }
        float targetFps = match ? videoFrameRate : 0f;
        // Non-seamless refresh changes belong on the window display mode. Using
        // Surface.setFrameRate(..., CHANGE_FRAME_RATE_ALWAYS) forces an HDMI
        // renegotiation that leaves audio out of sync on Google TV and many SoCs
        // (with Match frame rate off, the same file stays in sync).
        boolean modeChanged = false;
        if (Build.VERSION.SDK_INT >= 23) {
            modeChanged = applyDisplayModeForFrameRate(targetFps);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            View surfaceView = playerView.getVideoSurfaceView();
            if (surfaceView instanceof SurfaceView) {
                Surface surface = ((SurfaceView) surfaceView).getHolder().getSurface();
                if (surface != null && surface.isValid()) {
                    try {
                        if (match) {
                            // Hint only — ONLY_IF_SEAMLESS will not re-handshake HDMI.
                            surface.setFrameRate(
                                videoFrameRate,
                                Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                                Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS);
                        } else {
                            surface.setFrameRate(
                                0f,
                                Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                                Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS);
                        }
                    } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                }
            }
        }
        appliedSurfaceMatch = match;
        appliedSurfaceFps = match ? videoFrameRate : 0f;
        // After a real mode switch, ExoPlayer's audio clock can sit ahead of video
        // until we nudge it once HDMI has settled.
        mainHandler.removeCallbacks(frameRateResyncRunnable);
        // Before the first frame (the usual case at the start) the resync is owed until the picture is up.
        frameRateSwitchedAtMs = 0;
        if (modeChanged && resumeFrameSeen && player != null) {
            mainHandler.postDelayed(frameRateResyncRunnable, 450);
        } else if (modeChanged) {
            frameRateSwitchedAtMs = android.os.SystemClock.elapsedRealtime();
        }
    }

    /**
     * Pick a mode at the current resolution whose refresh is a whole multiple of fps.
     * 0 = system default. Returns true when the preferred mode actually changed.
     */
    private boolean applyDisplayModeForFrameRate(float fps) {
        if (Build.VERSION.SDK_INT < 23) return false;
        try {
            Window window = getWindow();
            Display display = getWindowManager().getDefaultDisplay();
            if (window == null || display == null) return false;
            int wanted = 0;
            if (fps > 0) {
                wanted = DisplayModeMatcher.pickModeId(
                    fps,
                    DisplayModeMatcher.Mode.of(display.getMode()),
                    DisplayModeMatcher.of(display.getSupportedModes())
                );
            }
            WindowManager.LayoutParams params = window.getAttributes();
            if (params.preferredDisplayModeId == wanted) return false;
            params.preferredDisplayModeId = wanted;
            window.setAttributes(params);
            return true;
        } catch (Throwable ignored) {
            /* display mode switching is best-effort */
            return false;
        }
    }

    private void armPauseSuppress() {
        suppressPauseUntilElapsed = android.os.SystemClock.elapsedRealtime() + PAUSE_SUPPRESS_MS;
    }

    private boolean pauseSuppressed() {
        return android.os.SystemClock.elapsedRealtime() < suppressPauseUntilElapsed;
    }

    /** Keep a short tail so the opening OK key-up cannot pause after the first frame. */
    private void releasePauseSuppressSoon() {
        long until = android.os.SystemClock.elapsedRealtime() + PAUSE_SUPPRESS_AFTER_PLAY_MS;
        if (suppressPauseUntilElapsed > until) suppressPauseUntilElapsed = until;
    }

    /** Playback is held by a short audio focus loss (Assistant, notification), not stuck. */
    private boolean focusSuppressed() {
        return player != null
            && player.getPlaybackSuppressionReason() == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS;
    }

    private interface OptionPick {
        void onPick(int index);
    }

    private boolean isOptionDialogShowing() {
        return menuScrim != null && menuScrim.getVisibility() == View.VISIBLE;
    }

    private void setChromeSubtreeFocusable(boolean focusable) {
        View[] bars = { chrome, topBar, findViewById(R.id.player_top_end), skipRow };
        for (View bar : bars) {
            if (!(bar instanceof ViewGroup)) continue;
            ((ViewGroup) bar).setDescendantFocusability(
                focusable ? ViewGroup.FOCUS_AFTER_DESCENDANTS : ViewGroup.FOCUS_BLOCK_DESCENDANTS
            );
        }
    }

    private boolean focusSkipChipIfVisible() {
        if (skipIntroChipActive && skipIntroBtn != null && skipIntroBtn.getVisibility() == View.VISIBLE) {
            return skipIntroBtn.requestFocus();
        }
        if (skipCreditsChipActive && skipCreditsBtn != null && skipCreditsBtn.getVisibility() == View.VISIBLE) {
            return skipCreditsBtn.requestFocus();
        }
        return false;
    }

    private void hideOptionSheet() {
        menuNav.reset();
        View focused = getCurrentFocus();
        if (focused != null && isDescendantOf(focused, menuScrim)) {
            focused.clearFocus();
        }
        if (menuList != null) menuList.removeAllViews();
        if (menuScrim != null) {
            menuScrim.setVisibility(View.GONE);
            menuScrim.clearFocus();
        }
        setChromeSubtreeFocusable(true);
        if (!finishing && !isFinishing() && !isDestroyed()) {
            bumpChrome();
            restoreChromeFocusAfterMenu();
        }
    }

    private static boolean isDescendantOf(@Nullable View child, @Nullable View ancestor) {
        return PlayerMenuRows.isDescendantOf(child, ancestor);
    }

    private void restoreChromeFocusAfterMenu() {
        final View target = settingsBtn != null && settingsBtn.getVisibility() == View.VISIBLE
            ? settingsBtn
            : playPauseBtn;
        if (target == null) return;
        // Menu rows are removed before this runs; wait a frame so Leanback can
        // attach focus to chrome controls again.
        target.post(() -> {
            if (finishing || isFinishing() || isDestroyed() || isOptionDialogShowing()) return;
            setChromeSubtreeFocusable(true);
            if (!target.requestFocus() && playPauseBtn != null && playPauseBtn != target) {
                playPauseBtn.requestFocus();
            }
        });
    }

    private void popMenuOrClose() {
        String top = menuNav.pop();
        if (top == null) {
            hideOptionSheet();
            return;
        }
        if ("settings".equals(top)) {
            showSettingsRoot();
        } else if ("playback".equals(top)) {
            showPlaybackOptionsMenu();
        } else if ("subtitle".equals(top)) {
            showSubtitlesRoot();
        } else if ("subAppear".equals(top)) {
            showSubtitleAppearanceMenu();
        } else if ("subSync".equals(top)) {
            showSubtitleSyncMenu();
        } else {
            hideOptionSheet();
        }
    }

    private void showSettingsRoot() {
        // Keep focus/scroll when rebuilding after an in-place toggle (not a fresh open).
        final boolean retainPosition = isOptionDialogShowing()
            && menuNav.topIs(PlayerMenuNav.SETTINGS);
        final String retainFocusLabel = retainPosition ? currentMenuFocusLabel() : null;
        final int retainScrollY = retainPosition && menuScroll != null ? menuScroll.getScrollY() : 0;

        bumpChrome();
        menuNav.openSettingsRoot();
        if (menuScrim == null || menuList == null) return;
        mainHandler.removeCallbacks(hideChromeRunnable);
        setChromeVisible(true);
        setChromeSubtreeFocusable(false);
        menuTitle.setText(R.string.player_settings);
        menuList.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);

        addSettingsRow(inflater, getString(R.string.player_quality), currentQualityLabel(),
            qualities.size() > 1 || !currentQualityLabel().isEmpty(),
            () -> {
                menuNav.push("quality");
                showOptionMenu(R.string.player_quality, "quality", qualities, qualityId);
            });
        String subId = subtitleStreamId == null ? "" : subtitleStreamId;
        String subLabel = subId.isEmpty() ? getString(R.string.player_subs_off) : labelFor(subtitles, subId);
        addSettingsRow(inflater, getString(R.string.player_subs), subLabel, !musicMode, () -> {
            menuNav.push("subtitle");
            showSubtitlesRoot();
        });
        addSettingsRow(inflater, getString(R.string.player_audio),
            labelFor(audioTracks, audioStreamId == null ? "" : audioStreamId),
            audioTracks.size() > 0,
            () -> {
                menuNav.push("audio");
                showOptionMenu(R.string.player_audio, "audio", audioTracks, audioStreamId == null ? "" : audioStreamId);
            });
        if (!musicMode && versions.size() > 1) {
            addSettingsRow(inflater, getString(R.string.player_version),
                labelFor(versions, String.valueOf(mediaIndex)), true, () -> {
                    menuNav.push("version");
                    showOptionMenu(R.string.player_version, "version", versions, String.valueOf(mediaIndex));
                });
        }

        addSettingsRow(inflater, getString(R.string.player_speed),
            String.format(Locale.US, "%.2g×", playbackSpeed), true, () -> {
                menuNav.push("speed");
                showSpeedMenu();
            });
        if (!musicMode) {
            String zoomLabel = videoFill
                ? getString(R.string.player_zoom_fill)
                : (Math.abs(videoZoom - 1f) < 0.01f
                    ? getString(R.string.player_zoom_fit)
                    : String.format(Locale.US, "%.2g×", videoZoom));
            addSettingsRow(inflater, getString(R.string.player_zoom), zoomLabel, true, () -> {
                menuNav.push("zoom");
                showZoomMenu();
            });
            addSettingsRow(inflater, getString(R.string.player_delay),
                audioDelayMs <= 0 ? getString(R.string.player_delay_off) : audioDelayMs + " ms",
                true, () -> {
                    menuNav.push("delay");
                    showDelayMenu();
                });
            addSettingsRow(inflater, getString(R.string.player_audio_boost),
                audioBoost + "%", true, () -> {
                    menuNav.push("boost");
                    showAudioBoostMenu();
                });
            addSettingsRow(inflater, getString(R.string.player_night_mode),
                nightMode ? getString(R.string.player_on) : getString(R.string.player_off),
                true, () -> {
                    nightMode = !nightMode;
                    applyNightMode();
                    emitSettings();
                    showSettingsRoot();
                });
            addSettingsRow(inflater, getString(R.string.player_audio_passthrough),
                audioPassthrough ? getString(R.string.player_on) : getString(R.string.player_off),
                true, () -> {
                    audioPassthrough = !audioPassthrough;
                    emitSettings();
                    rebuildStreamAfterSettings();
                    showSettingsRoot();
                });
            addSettingsRow(inflater, getString(R.string.player_match_frame_rate),
                matchFrameRate ? getString(R.string.player_on) : getString(R.string.player_off),
                true, () -> {
                    matchFrameRate = !matchFrameRate;
                    PlayerView view = findViewById(R.id.player_view);
                    if (view != null) applyFrameRate(view);
                    emitSettings();
                    showSettingsRoot();
                });
            addSettingsRow(inflater, getString(R.string.player_skip_intro_mode),
                skipModeLabel(skipIntroMode), true, () -> {
                    menuNav.push("skipIntro");
                    showSkipModeMenu(true);
                });
            addSettingsRow(inflater, getString(R.string.player_skip_credits_mode),
                skipModeLabel(skipCreditsMode), true, () -> {
                    menuNav.push("skipCredits");
                    showSkipModeMenu(false);
                });
            String rewindLabel = rewindOnResumeSec <= 0
                ? getString(R.string.player_rewind_off)
                : rewindOnResumeSec + "s";
            addSettingsRow(inflater, getString(R.string.player_rewind_resume), rewindLabel, true, () -> {
                menuNav.push("rewind");
                showRewindOnResumeMenu();
            });
            addSettingsRow(inflater, getString(R.string.player_autoplay_next),
                autoplayNext ? getString(R.string.player_on) : getString(R.string.player_off),
                true, () -> {
                    autoplayNext = !autoplayNext;
                    emitSettings();
                    showSettingsRoot();
                });
            addSettingsRow(inflater, getString(R.string.player_cinema_trailers),
                cinemaTrailerCount <= 0 ? getString(R.string.player_off) : String.valueOf(cinemaTrailerCount),
                true, () -> {
                    menuNav.push("cinema");
                    showCinemaTrailersMenu();
                });
        }
        int repeatRes = repeatMode == Player.REPEAT_MODE_ONE ? R.string.player_repeat_one
            : repeatMode == Player.REPEAT_MODE_ALL ? R.string.player_repeat_all
            : R.string.player_repeat_off;
        addSettingsRow(inflater, getString(R.string.player_repeat), getString(repeatRes), true, () -> {
            menuNav.push("repeat");
            showRepeatMenu();
        });
        addSettingsRow(inflater, getString(R.string.player_sleep), currentSleepLabel(), true, () -> {
            menuNav.push("sleep");
            showSleepMenu();
        });
        if (musicMode) {
            boolean queueOn = queueLayout();
            addSettingsRow(inflater, "Music screen", queueOn ? "Queue" : "Player", true, () -> {
                musicPrefs().edit().putBoolean("queueLayout", !queueOn).apply();
                applyMusicLayout();
                showSettingsRoot();
            });
        }
        if (musicMode && cdView != null) {
            boolean vinylOn = musicPrefs().getBoolean("vinyl", false);
            addSettingsRow(inflater, "Player", vinylOn ? "Vinyl" : "CD", true, () -> {
                musicPrefs().edit().putBoolean("vinyl", !vinylOn).apply();
                applyMusicStyle();
                showSettingsRoot();
            });
            boolean pulseOn = musicPrefs().getBoolean("pulse", true);
            addSettingsRow(inflater, "Beat pulse", getString(pulseOn ? R.string.player_on : R.string.player_off), true, () -> {
                musicPrefs().edit().putBoolean("pulse", !pulseOn).apply();
                applyMusicStyle();
                showSettingsRoot();
            });
            int fadeSec = musicPrefs().getInt("crossfadeSec", 0);
            addSettingsRow(inflater, "Crossfade", fadeSec <= 0 ? getString(R.string.player_off) : fadeSec + "s", true, () -> {
                int next = fadeSec <= 0 ? 3 : fadeSec == 3 ? 6 : 0;
                musicPrefs().edit().putInt("crossfadeSec", next).apply();
                showSettingsRoot();
            });
        }
        if (musicMode && lyricsView != null) {
            boolean lyricsOn = lyricsEnabled();
            addSettingsRow(inflater, "Lyrics", getString(lyricsOn ? R.string.player_on : R.string.player_off), true, () -> {
                musicPrefs().edit().putBoolean("lyricsOn", !lyricsOn).apply();
                showLyrics(!lyricsOn && lyricsView.hasLyrics());
                showSettingsRoot();
            });
        }
        if (!chapters.isEmpty()) {
            addSettingsRow(inflater, getString(R.string.player_chapters),
                String.valueOf(chapters.size()), true, () -> {
                    menuNav.push("chapters");
                    showChaptersMenu();
                });
        }
        if (!musicMode) {
            addSettingsRow(inflater, getString(R.string.player_media_info),
                statsVisible ? getString(R.string.player_on) : getString(R.string.player_off),
                true, () -> {
                    toggleStatsOverlay();
                    showSettingsRoot();
                });
        }
        if (!isTelevision()) {
            addSettingsRow(inflater, getString(R.string.player_external), "", true, () -> {
                hideOptionSheet();
                openExternalPlayer();
            });
        }
        if (pipBtn != null && pipBtn.getVisibility() == View.VISIBLE) {
            addSettingsRow(inflater, getString(R.string.player_pip), "", true, () -> {
                hideOptionSheet();
                enterPip();
            });
        }

        menuScrim.setVisibility(View.VISIBLE);
        if (retainFocusLabel != null && !retainFocusLabel.isEmpty()) {
            focusMenuRow(retainFocusLabel, retainScrollY);
        } else {
            focusFirstMenuRow();
        }
    }

    /** Back-stack alias — settings are flat on the root list now. */
    private void showPlaybackOptionsMenu() {
        showSettingsRoot();
    }

    @Nullable
    private String currentMenuFocusLabel() {
        return PlayerMenuRows.focusedRowLabel(menuList, getCurrentFocus());
    }

    private void focusMenuRow(@Nullable String label, int fallbackScrollY) {
        PlayerMenuRows.focusRow(menuList, menuScroll, label, fallbackScrollY);
    }

    private String currentSleepLabel() {
        if (sleepUntilElapsedRealtime > 0) {
            long left = sleepUntilElapsedRealtime - SystemClock.elapsedRealtime();
            if (left > 40 * 60_000L) return getString(R.string.player_sleep_45);
            if (left > 25 * 60_000L) return getString(R.string.player_sleep_30);
            if (left > 10 * 60_000L) return getString(R.string.player_sleep_15);
        }
        if (sleepEndOfEpisode) return getString(R.string.player_sleep_end);
        if (sleepEpisodeLimit && sleepEpisodesRemaining == 1) return getString(R.string.player_sleep_after_1);
        if (sleepEpisodeLimit && sleepEpisodesRemaining >= 2) return getString(R.string.player_sleep_after_2);
        if (sleepAtCredits) return getString(R.string.player_sleep_credits);
        return getString(R.string.player_sleep_off);
    }

    private void addSettingsRow(LayoutInflater inflater, String label, String value, boolean enabled, Runnable onClick) {
        addSettingsRow(inflater, label, value, enabled, /* selectable= */ enabled, onClick);
    }

    private void addSettingsRow(
        LayoutInflater inflater,
        String label,
        String value,
        boolean visible,
        boolean selectable,
        Runnable onClick
    ) {
        PlayerMenuRows.addSettingsRow(menuList, inflater, label, value, visible, selectable, onClick);
    }

    private void focusFirstMenuRow() {
        PlayerMenuRows.focusFirstRow(menuList, menuScroll);
    }

    private void afterMenuLeafPick(PlayerMenuNav.Return menuReturn) {
        updateChipLabels();
        if (menuReturn == PlayerMenuNav.Return.PLAYBACK) {
            showSettingsRoot();
            return;
        }
        if (menuReturn == PlayerMenuNav.Return.SUBTITLES) {
            menuNav.trimToSubtitles();
            showSubtitlesRoot();
            return;
        }
        if (menuReturn == PlayerMenuNav.Return.SETTINGS_ROOT || (menuNav.settingsTreeActive() && menuReturn == PlayerMenuNav.Return.CLOSE)) {
            showSettingsRoot();
            return;
        }
        hideOptionSheet();
    }

    private PlayerMenuNav.Return leafReturnTarget() {
        return menuNav.leafReturnTarget();
    }

    private void showOptionSheet(CharSequence title, String[] labels, int checkedIndex, OptionPick onPick) {
        showOptionSheet(title, labels, checkedIndex, onPick, leafReturnTarget());
    }

    private void showOptionSheet(CharSequence title, String[] labels, int checkedIndex, OptionPick onPick, PlayerMenuNav.Return menuReturn) {
        if (menuScrim == null || menuList == null || labels == null || labels.length == 0) {
            toast(getString(R.string.player_no_options));
            return;
        }
        chapterThumbGen++;
        mainHandler.removeCallbacks(hideChromeRunnable);
        setChromeVisible(true);
        setChromeSubtreeFocusable(false);
        menuTitle.setText(title);
        menuList.removeAllViews();
        int focusIndex = Math.max(0, Math.min(checkedIndex, labels.length - 1));
        LayoutInflater inflater = LayoutInflater.from(this);
        Button focusRow = null;
        for (int i = 0; i < labels.length; i++) {
            Button row = (Button) inflater.inflate(R.layout.player_menu_row, menuList, false);
            boolean selected = i == focusIndex;
            String label = labels[i] == null ? "" : labels[i].trim();
            row.setText(selected ? "✓  " + label : label);
            row.setSelected(selected);
            if (Build.VERSION.SDK_INT >= 26) row.setDefaultFocusHighlightEnabled(false);
            final int index = i;
            row.setOnClickListener(v -> {
                if (onPick != null) onPick.onPick(index);
                if (subtitleSearchPending || !isOptionDialogShowing()) {
                    if (subtitleSearchPending) hideOptionSheet();
                    return;
                }
                afterMenuLeafPick(menuReturn);
            });
            menuList.addView(row);
            if (selected) focusRow = row;
        }
        menuScrim.setVisibility(View.VISIBLE);
        final Button toFocus = focusRow != null ? focusRow : (Button) menuList.getChildAt(0);
        if (toFocus != null) {
            toFocus.post(() -> {
                if (menuScroll != null) {
                    menuScroll.scrollTo(0, Math.max(0, toFocus.getTop() - 24));
                }
                toFocus.requestFocus();
            });
        }
    }

    private int currentChapterIndex() {
        return chapterIndexAt(contentPositionMs());
    }

    private int chapterIndexAt(long pos) {
        if (chapters.isEmpty()) return -1;
        int idx = 0;
        for (int i = 0; i < chapters.size(); i++) {
            try {
                if (Long.parseLong(chapters.get(i).id) <= pos + 500) idx = i;
                else break;
            } catch (Exception ignored) { SpLog.swallowed(ignored); }
        }
        return idx;
    }

    private int ticksCount = -1;
    private long ticksDuration = -1;

    private void updateChapterTicks(long duration) {
        if (chapterTicks != null) chapterTicks.setVisibility(showChapters ? View.VISIBLE : View.GONE);
        if (!showChapters) return;
        if (chapterTicks == null || (ticksCount == chapters.size() && ticksDuration == duration)) return;
        ticksCount = chapters.size();
        ticksDuration = duration;
        long[] starts = new long[chapters.size()];
        for (int i = 0; i < starts.length; i++) {
            try {
                starts[i] = Long.parseLong(chapters.get(i).id);
            } catch (Exception ignored) {
                starts[i] = 0;
            }
        }
        chapterTicks.setChapters(starts, duration);
    }

    private void updateChapterLabel(long pos) {
        if (chapterLabel == null) return;
        int idx = chapterIndexAt(pos);
        if (idx < 0 || musicMode || !showChapters) {
            chapterLabel.setVisibility(View.GONE);
            return;
        }
        String name = chapters.get(idx).label;
        if (!name.contentEquals(chapterLabel.getText())) chapterLabel.setText(name);
        chapterLabel.setVisibility(View.VISIBLE);
    }

    private void showChaptersMenu() {
        if (chapters.isEmpty()) {
            toast(getString(R.string.player_no_options));
            menuNav.dropEmptyLeaf();
            return;
        }
        String[] labels = new String[chapters.size()];
        for (int i = 0; i < chapters.size(); i++) {
            labels[i] = chapters.get(i).label;
        }
        showOptionSheet(getString(R.string.player_chapters), labels, Math.max(0, currentChapterIndex()), which -> {
            try {
                long startMs = Long.parseLong(chapters.get(which).id);
                seekToContent(startMs, true);
            } catch (Exception ignored) { SpLog.swallowed(ignored); }
        });
        loadChapterThumbs();
    }

    /** Small frame from each chapter's start beside its row, fetched one by one so the list opens at once. */
    private void loadChapterThumbs() {
        if (previewThumbTemplate == null || previewThumbTemplate.isEmpty() || menuList == null) return;
        final int gen = ++chapterThumbGen;
        final int n = Math.min(chapters.size(), menuList.getChildCount());
        final float dp = getResources().getDisplayMetrics().density;
        final int w = Math.round(112 * dp);
        final int h = Math.round(63 * dp);
        logoExecutor.execute(() -> {
            for (int i = 0; i < n; i++) {
                if (gen != chapterThumbGen) return;
                Bitmap bmp = null;
                HttpURLConnection conn = null;
                try {
                    String url = previewThumbTemplate.replace("__OFFSET__", chapters.get(i).id);
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(2500);
                    conn.setReadTimeout(2500);
                    InputStream in = conn.getInputStream();
                    Bitmap raw = BitmapFactory.decodeStream(in);
                    in.close();
                    if (raw != null) {
                        bmp = Bitmap.createScaledBitmap(raw, w, h, true);
                        if (bmp != raw) raw.recycle();
                    }
                } catch (Exception ignored) { SpLog.swallowed(ignored); } finally {
                    if (conn != null) conn.disconnect();
                }
                final Bitmap ready = bmp;
                final int idx = i;
                mainHandler.post(() -> {
                    if (gen != chapterThumbGen || ready == null || idx >= menuList.getChildCount()) return;
                    View row = menuList.getChildAt(idx);
                    if (row instanceof Button) {
                        android.graphics.drawable.BitmapDrawable d =
                            new android.graphics.drawable.BitmapDrawable(getResources(), ready);
                        d.setBounds(0, 0, w, h);
                        ((Button) row).setCompoundDrawables(d, null, null, null);
                        ((Button) row).setCompoundDrawablePadding(Math.round(12 * dp));
                    }
                });
            }
        });
    }

    private int chapterThumbGen = 0;

    private void skipChapter(int direction) {
        if (chapters.isEmpty()) return;
        long pos = contentPositionMs();
        long target = -1;
        if (direction > 0) {
            for (OptionItem chapter : chapters) {
                try {
                    long startMs = Long.parseLong(chapter.id);
                    if (startMs > pos + 1200) {
                        target = startMs;
                        break;
                    }
                } catch (Exception ignored) { SpLog.swallowed(ignored); }
            }
        } else {
            for (int i = chapters.size() - 1; i >= 0; i--) {
                try {
                    long startMs = Long.parseLong(chapters.get(i).id);
                    if (startMs < pos - 1200) {
                        target = startMs;
                        break;
                    }
                } catch (Exception ignored) { SpLog.swallowed(ignored); }
            }
            if (target < 0) target = 0;
        }
        if (target >= 0) seekToContent(target, true);
        bumpChrome();
    }

    private void showSeekPreview(long positionMs) {
        if (seekPreview == null) return;
        int ci = chapterIndexAt(positionMs);
        if (seekChapterView != null) {
            if (ci >= 0 && !musicMode && showChapters) {
                seekChapterView.setText(chapters.get(ci).label);
                seekChapterView.setVisibility(View.VISIBLE);
            } else {
                seekChapterView.setVisibility(View.GONE);
            }
        }
        if (previewThumbTemplate == null || previewThumbTemplate.isEmpty() || previewMisses >= 3) {
            seekPreview.setVisibility(View.GONE);
            return;
        }
        final int gen = ++previewGeneration;
        final String url = previewThumbTemplate.replace("__OFFSET__", String.valueOf(Math.max(0, positionMs)));
        logoExecutor.execute(() -> {
            // Held seeks queue many frames: skip the ones already out of date before fetching.
            if (gen != previewGeneration) return;
            Bitmap bitmap = null;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(2500);
                conn.setInstanceFollowRedirects(true);
                InputStream in = conn.getInputStream();
                bitmap = BitmapFactory.decodeStream(in);
                in.close();
            } catch (Exception ignored) { SpLog.swallowed(ignored); } finally {
                if (conn != null) conn.disconnect();
            }
            final Bitmap ready = bitmap;
            mainHandler.post(() -> {
                if (gen != previewGeneration || seekPreview == null) {
                    if (ready != null) ready.recycle();
                    return;
                }
                if (ready != null) {
                    previewMisses = 0;
                    seekPreview.setImageBitmap(ready);
                    seekPreview.setVisibility(View.VISIBLE);
                    loadStripFrames(positionMs, gen);
                } else {
                    previewMisses++;
                    android.util.Log.w("SeekPreview", "no frame for " + url.replaceAll("X-Plex-Token=[^&]*", ""));
                }
            });
        });
    }

    private final Runnable hideSeekPreviewRunnable = this::hideSeekPreview;

    private void hideSeekPreview() {
        previewGeneration += 1;
        if (seekPreview != null) seekPreview.setVisibility(View.GONE);
        for (ImageView v : seekStrip) if (v != null) v.setVisibility(View.GONE);
        if (seekChapterView != null) seekChapterView.setVisibility(View.GONE);
    }

    /** Frames around the scrub point (spaced by a slice of the runtime), cached so a scrub reuses them. */
    private void loadStripFrames(final long centerMs, final int gen) {
        if (previewThumbTemplate == null || previewThumbTemplate.isEmpty()) return;
        final long duration = contentDurationMs();
        final long step = Math.max(10_000L, Math.min(120_000L, (duration / 48 / 5_000L) * 5_000L));
        final String template = previewThumbTemplate;
        final int w = Math.round(96 * getResources().getDisplayMetrics().density);
        final int h = Math.round(54 * getResources().getDisplayMetrics().density);
        final long[] offsets = {centerMs - 2 * step, centerMs - step, centerMs + step, centerMs + 2 * step};
        logoExecutor.execute(() -> {
            for (int i = 0; i < 4; i++) {
                if (gen != previewGeneration) return;
                final long off = offsets[i];
                if (off < 0 || (duration > 0 && off > duration)) {
                    final int slot = i;
                    mainHandler.post(() -> { if (gen == previewGeneration && seekStrip[slot] != null) seekStrip[slot].setVisibility(View.GONE); });
                    continue;
                }
                final long key = (off / 5_000L) * 5_000L;
                Bitmap bmp = stripFrames.get(key);
                if (bmp == null) {
                    HttpURLConnection conn = null;
                    try {
                        conn = (HttpURLConnection) new URL(template.replace("__OFFSET__", String.valueOf(key))).openConnection();
                        conn.setConnectTimeout(2500);
                        conn.setReadTimeout(2500);
                        InputStream in = conn.getInputStream();
                        Bitmap raw = BitmapFactory.decodeStream(in);
                        in.close();
                        if (raw != null) {
                            bmp = Bitmap.createScaledBitmap(raw, w, h, true);
                            if (bmp != raw) raw.recycle();
                            stripFrames.put(key, bmp);
                        }
                    } catch (Exception ignored) {
                        android.util.Log.w("SeekPreview", "strip frame failed " + ignored.getClass().getSimpleName());
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                }
                final Bitmap ready = bmp;
                final int slot = i;
                mainHandler.post(() -> {
                    if (gen != previewGeneration || seekStrip[slot] == null) return;
                    if (ready != null) {
                        seekStrip[slot].setImageBitmap(ready);
                        seekStrip[slot].setVisibility(View.VISIBLE);
                    } else {
                        seekStrip[slot].setVisibility(View.GONE);
                    }
                });
            }
        });
    }

    private void updateActionVisibility() {
        boolean tv = isTelevision();
        setVisible(qualityBtn, !musicMode && qualities.size() > 1);
        setVisible(audioBtn, audioTracks.size() > 1);
        setVisible(subsBtn, !musicMode);
        setVisible(versionBtn, !musicMode && versions.size() > 1);
        setVisible(speedBtn, true);
        setVisible(zoomBtn, !musicMode);
        setVisible(delayBtn, !musicMode);
        setVisible(repeatBtn, true);
        setVisible(sleepBtn, true);
        setVisible(externalBtn, !tv);
        setVisible(chaptersBtn, !chapters.isEmpty());
        updatePipVisibility();
    }

    private void setVisible(@Nullable View view, boolean visible) {
        if (view != null) {
            view.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void updateChipLabels() {
        setChipLabel(qualityBtn, R.string.player_quality, labelFor(qualities, qualityId));
        setChipLabel(audioBtn, R.string.player_audio, labelFor(audioTracks, audioStreamId));
        String subId = subtitleStreamId == null ? "" : subtitleStreamId;
        String subLabel = subId.isEmpty() ? getString(R.string.player_subs_off) : labelFor(subtitles, subId);
        setChipLabel(subsBtn, R.string.player_subs, subLabel);
        setChipLabel(versionBtn, R.string.player_version, labelFor(versions, String.valueOf(mediaIndex)));
        if (speedBtn != null) {
            speedBtn.setText(getString(R.string.player_speed) + " · "
                + String.format(Locale.US, "%.2g×", playbackSpeed));
        }
        if (zoomBtn != null) {
            String zoomLabel = videoFill
                ? getString(R.string.player_zoom_fill)
                : (Math.abs(videoZoom - 1f) < 0.01f
                    ? getString(R.string.player_zoom_fit)
                    : String.format(Locale.US, "%.2g×", videoZoom));
            setChipLabel(zoomBtn, R.string.player_zoom, zoomLabel);
        }
        if (delayBtn != null) {
            setChipLabel(delayBtn, R.string.player_delay, audioDelayMs <= 0
                ? getString(R.string.player_delay_off)
                : audioDelayMs + " ms");
        }
        if (repeatBtn != null) {
            int repeatRes = repeatMode == Player.REPEAT_MODE_ONE ? R.string.player_repeat_one
                : repeatMode == Player.REPEAT_MODE_ALL ? R.string.player_repeat_all
                : R.string.player_repeat_off;
            setChipLabel(repeatBtn, R.string.player_repeat, getString(repeatRes));
        }
        updateModeChip();
    }

    private static String labelFor(List<OptionItem> items, String id) {
        if (id == null) return "";
        for (OptionItem item : items) {
            if (item.id.equals(id)) return item.label;
        }
        return "";
    }

    private void setChipLabel(@Nullable Button button, int titleRes, @Nullable String detail) {
        if (button == null) return;
        String base = getString(titleRes);
        if (detail != null && !detail.isEmpty()) {
            String shortDetail = detail.length() > 28 ? detail.substring(0, 25) + "…" : detail;
            button.setText(base + " · " + shortDetail);
        } else {
            button.setText(base);
        }
    }

    private List<OptionItem> parseOptions(@Nullable JSONArray arr) {
        List<OptionItem> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject row = arr.optJSONObject(i);
            if (row == null) continue;
            String id = row.optString("id", "");
            String codec = row.optString("codec", "");
            String label = row.optString("label", id);
            if (id.isEmpty() && row.has("mediaIndex")) {
                id = String.valueOf(row.optInt("mediaIndex", i));
            }
            if (label.isEmpty() && !codec.isEmpty()) label = codec.toUpperCase(Locale.US);
            if (id.isEmpty() && label.isEmpty()) continue;
            if (id.isEmpty()) id = String.valueOf(i);
            if (label.isEmpty()) label = id;
            String language = row.optString("languageTag", "");
            if (language.isEmpty()) language = row.optString("language", "");
            OptionItem item = new OptionItem(id, label, row.optString("url", ""), language, codec);
            item.embeddedOrdinal = row.optInt("embeddedOrdinal", -1);
            item.downloadKey = row.optString("downloadKey", "");
            item.channels = row.optInt("channels", 0);
            out.add(item);
        }
        return out;
    }

    void applyUpdateSrc(String url, @Nullable String nextHeadersJson, long offsetMs) {
        applyUpdateSrc(url, nextHeadersJson, offsetMs, true);
    }

    void applyUpdateSrc(String url, @Nullable String nextHeadersJson, long offsetMs, boolean resetFallbackLadder) {
        if (player == null || url == null || url.trim().isEmpty()) return;
        errorGeneration++;
        final String previousUrl = currentUrl;
        currentUrl = url.trim();
        clearGapless();
        gaplessAskedFor = "";
        absorbTimelineFromUrl(currentUrl);
        // A new stream: the badge re-reads what it is (Direct Play / Direct Stream / Transcoding …).
        updateModeChip();
        if (nextHeadersJson != null && !nextHeadersJson.isEmpty()) {
            headersJson = nextHeadersJson;
        }
        if (httpFactory != null) {
            httpFactory.setDefaultRequestProperties(headersWithCookies(currentUrl, PlaybackUrls.parseHeaders(headersJson)));
        }
        pendingSeekMs = 0;
        scrubTargetMs = -1;
        seekingUi = false;
        bufferingStartedAtMs = 0;
        // New surface/stream: allow frame-rate matching to run again.
        appliedSurfaceFps = Float.NaN;
        appliedSurfaceMatch = false;
        // Intentional JS rebuild resets the ladder; native DP→HLS→1080 must keep its stage.
        if (resetFallbackLadder) streamFallbackStage = 0;
        streamSwapInFlight = false;
        mainHandler.removeCallbacks(clearSwapRunnable);
        skippedIntro = false;
        introAutoFromMs = -1;
        creditsAutoFromMs = -1;
        skippedCredits = false;
        clearSkipChips();
        playbackEnded = false;
        playbackError = false;
        hideError();
        // Keep burn overlay up until STATE_READY so the user still sees Cancel while PMS spins.
        clearSubtitleCues();
        applyAudioTrackPreference();
        applyTextTrackPreference();
        // HLS↔Direct Play and transcode→transcode both need a hard media reset.
        // setMediaItem alone can leave Exo on the previous HLS period, so a seek
        // keeps playing the old buffer instead of the restarted playlist.
        final boolean hardReset = (previousUrl != null && !previousUrl.isEmpty())
            && (PlaybackUrls.isTranscodeUrl(previousUrl) || PlaybackUrls.isTranscodeUrl(currentUrl));
        // stop() only when something is loaded — idle+stop left some TVs unable to play().
        if (player.getPlaybackState() != Player.STATE_IDLE || player.getMediaItemCount() > 0) {
            try {
                player.stop();
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
        if (hardReset) {
            try {
                player.clearMediaItems();
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
        queueStartPosition(currentUrl, offsetMs);
        transcodeSeekWaiting = false;
        mainHandler.removeCallbacks(seekHoldSafetyRunnable);
        player.setPlayWhenReady(!userPaused);
        player.prepare();
        if (!userPaused && offsetMs > 0) {
            mainHandler.removeCallbacks(resumePlayKickRunnable);
            resumeKickArmPosMs = offsetMs;
            mainHandler.postDelayed(resumePlayKickRunnable, 2500);
        }
        // Re-apply after prepare so Exo picks the intended audio/text tracks.
        applyAudioTrackPreference();
        applyTextTrackPreference();
        if (!minimized) bumpChrome();
        // Seek pressed during the swap — fire one coalesced restart, not a stack of sessions.
        if (pendingTranscodeSeekMs >= 0 && shouldRestartForSeek()) {
            mainHandler.removeCallbacks(transcodeSeekRunnable);
            mainHandler.postDelayed(transcodeSeekRunnable, 120);
        }
    }

    void applySeek(long positionMs) {
        seekToContent(positionMs, true);
    }

    void applySpeed(float speed) {
        playbackSpeed = Math.max(0.25f, Math.min(2f, speed));
        if (player != null) {
            player.setPlaybackParameters(new PlaybackParameters(playbackSpeed));
        }
        if (speedLabel != null) {
            speedLabel.setText(String.format(Locale.US, "%.2g×", playbackSpeed));
        }
        updateChipLabels();
    }

    private void showOptionMenu(int titleRes, String kind, List<OptionItem> items, String selectedId) {
        bumpChrome();
        if (items.isEmpty()) {
            toast(getString(R.string.player_no_options));
            menuNav.dropEmptyLeaf();
            return;
        }
        String currentLabel = labelFor(items, selectedId);
        if (currentLabel == null || currentLabel.isEmpty()) {
            if ("subtitle".equals(kind) && (selectedId == null || selectedId.isEmpty())) {
                currentLabel = getString(R.string.player_subs_off);
            }
        }
        String[] labels = new String[items.size()];
        int checked = 0;
        for (int i = 0; i < items.size(); i++) {
            OptionItem item = items.get(i);
            boolean selected = item.id.equals(selectedId == null ? "" : selectedId);
            labels[i] = selected ? ("✓  " + item.label) : ("    " + item.label);
            labels[i] = item.label;
            if (item.id.equals(selectedId == null ? "" : selectedId)) checked = i;
        }
        CharSequence title = currentLabel == null || currentLabel.isEmpty()
            ? getString(titleRes)
            : getString(titleRes) + "  ·  " + currentLabel;
        showOptionSheet(title, labels, checked, which -> {
            OptionItem picked = items.get(which);
            if ("version".equals(kind)) {
                try {
                    mediaIndex = Integer.parseInt(picked.id);
                } catch (Exception ignored) {
                    mediaIndex = which;
                }
                requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex);
            } else if ("quality".equals(kind)) {
                qualityId = picked.id;
                saveAvPrefs();
                requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex);
            } else if ("audio".equals(kind)) {
                audioStreamId = picked.id;
                saveAvPrefs();
                requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex);
            } else if ("subtitle".equals(kind)) {
                if (SUBTITLE_SEARCH_ID.equals(picked.id)) {
                    requestSubtitleSearch();
                    return;
                }
                applySubtitleChoice(picked);
            }
            updateChipLabels();
        });
    }

    private void showSpeedMenu() {
        bumpChrome();
        final float[] speeds = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};
        String[] labels = new String[speeds.length];
        int checked = 2;
        for (int i = 0; i < speeds.length; i++) {
            labels[i] = String.format(Locale.US, "%.2gx", speeds[i]);
            if (Math.abs(speeds[i] - playbackSpeed) < 0.01f) checked = i;
        }
        showOptionSheet(getString(R.string.player_speed), labels, checked, which -> {
            applySpeed(speeds[which]);
            updateChipLabels();
            EventData data = new EventData();
            data.put("speed", playbackSpeed);
            PlayerBridge.get().emit("speed", data);
        });
    }

    private void showSubtitlesRoot() {
        bumpChrome();
        menuNav.openSubtitlesRoot();
        if (menuScrim == null || menuList == null) return;
        mainHandler.removeCallbacks(hideChromeRunnable);
        setChromeVisible(true);
        setChromeSubtreeFocusable(false);
        menuTitle.setText(R.string.player_subs);
        menuList.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        String subId = subtitleStreamId == null ? "" : subtitleStreamId;
        String subLabel = subId.isEmpty() ? getString(R.string.player_subs_off) : labelFor(subtitles, subId);
        addSettingsRow(inflater, getString(R.string.player_subs_tracks), subLabel, true, () -> {
            menuNav.push("subTracks");
            showSubtitleMenu();
        });
        addSettingsRow(inflater, getString(R.string.player_subs_appearance), "", true, () -> {
            menuNav.push("subAppear");
            showSubtitleAppearanceMenu();
        });
        String delayLabel = subtitlesCurrentlyBurned()
            ? getString(R.string.player_subs_delay_burned)
            : (subtitleDelayMs == 0 ? getString(R.string.player_delay_off) : subtitleDelayMs + " ms");
        addSettingsRow(inflater, getString(R.string.player_subs_sync), delayLabel, true, () -> {
            menuNav.push("subSync");
            showSubtitleSyncMenu();
        });
        String burnLabel = "always".equals(burnSubtitles)
            ? getString(R.string.player_burn_always)
            : ("image".equals(burnSubtitles)
                ? getString(R.string.player_burn_image)
                : getString(R.string.player_burn_auto));
        addSettingsRow(inflater, getString(R.string.player_subs_burn), burnLabel, true, () -> {
            menuNav.push("subBurn");
            showBurnSubtitlesMenu();
        });
        menuScrim.setVisibility(View.VISIBLE);
        focusFirstMenuRow();
    }

    private void showSubtitleMenu() {
        List<OptionItem> withOff = new ArrayList<>();
        withOff.add(new OptionItem("", getString(R.string.player_subs_off)));
        withOff.add(new OptionItem(SUBTITLE_SEARCH_ID, getString(R.string.player_subs_search)));
        withOff.addAll(subtitles);
        showOptionMenu(R.string.player_subs, "subtitle", withOff, subtitleStreamId == null ? "" : subtitleStreamId);
    }

    private void showSubtitleAppearanceMenu() {
        bumpChrome();
        if (menuScrim == null || menuList == null) return;
        mainHandler.removeCallbacks(hideChromeRunnable);
        setChromeVisible(true);
        setChromeSubtreeFocusable(false);
        menuTitle.setText(R.string.player_subs_appearance);
        menuList.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        addSettingsRow(inflater, getString(R.string.player_subs_size), subtitleSizePct + "%", true, () -> {
            menuNav.push("subSize");
            showSubtitleSizeMenu();
        });
        addSettingsRow(inflater, getString(R.string.player_subs_color), subtitleColor, true, () -> {
            menuNav.push("subColor");
            showSubtitleColorMenu();
        });
        String bg = "dim".equals(subtitleBackground)
            ? getString(R.string.player_bg_dim)
            : ("solid".equals(subtitleBackground)
                ? getString(R.string.player_bg_solid)
                : getString(R.string.player_bg_none));
        addSettingsRow(inflater, getString(R.string.player_subs_background), bg, true, () -> {
            menuNav.push("subBg");
            showSubtitleBackgroundMenu();
        });
        String pos = "top".equals(subtitlePosition)
            ? getString(R.string.player_pos_top)
            : ("middle".equals(subtitlePosition)
                ? getString(R.string.player_pos_middle)
                : getString(R.string.player_pos_bottom));
        addSettingsRow(inflater, getString(R.string.player_subs_position), pos, true, () -> {
            menuNav.push("subPos");
            showSubtitlePositionMenu();
        });
        menuScrim.setVisibility(View.VISIBLE);
        focusFirstMenuRow();
    }

    private void showSubtitleSizeMenu() {
        // Keep in sync with PLAYER_SUBTITLE_SIZES (client/media-player/playerSettings.ts).
        final int[] sizes = {50, 60, 75, 100, 125, 150, 200};
        String[] labels = new String[sizes.length];
        int checked = 3;
        for (int i = 0; i < sizes.length; i++) {
            labels[i] = sizes[i] + "%";
            if (sizes[i] == subtitleSizePct) checked = i;
        }
        showOptionSheet(getString(R.string.player_subs_size), labels, checked, which -> {
            subtitleSizePct = sizes[which];
            PlayerView view = findViewById(R.id.player_view);
            if (view != null) applySubtitleLook(view);
            emitSettings();
        }, PlayerMenuNav.Return.SUBTITLES);
    }

    private void showSubtitleColorMenu() {
        final String[] colors = {"#ffffff", "#ffff00", "#00ffff", "#00ff00", "#ff9f1a", "#ff4d6d"};
        String[] labels = {"White", "Yellow", "Cyan", "Green", "Orange", "Pink"};
        int checked = 0;
        for (int i = 0; i < colors.length; i++) {
            if (colors[i].equalsIgnoreCase(subtitleColor)) checked = i;
        }
        showOptionSheet(getString(R.string.player_subs_color), labels, checked, which -> {
            subtitleColor = colors[which];
            PlayerView view = findViewById(R.id.player_view);
            if (view != null) applySubtitleLook(view);
            emitSettings();
        }, PlayerMenuNav.Return.SUBTITLES);
    }

    private void showSubtitleBackgroundMenu() {
        final String[] values = {"none", "dim", "solid"};
        String[] labels = {
            getString(R.string.player_bg_none),
            getString(R.string.player_bg_dim),
            getString(R.string.player_bg_solid),
        };
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(subtitleBackground)) checked = i;
        }
        showOptionSheet(getString(R.string.player_subs_background), labels, checked, which -> {
            subtitleBackground = values[which];
            PlayerView view = findViewById(R.id.player_view);
            if (view != null) applySubtitleLook(view);
            emitSettings();
        }, PlayerMenuNav.Return.SUBTITLES);
    }

    private void showSubtitlePositionMenu() {
        final String[] values = {"bottom", "middle", "top"};
        String[] labels = {
            getString(R.string.player_pos_bottom),
            getString(R.string.player_pos_middle),
            getString(R.string.player_pos_top),
        };
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(subtitlePosition)) checked = i;
        }
        showOptionSheet(getString(R.string.player_subs_position), labels, checked, which -> {
            subtitlePosition = values[which];
            PlayerView view = findViewById(R.id.player_view);
            if (view != null) applySubtitleLook(view);
            emitSettings();
        }, PlayerMenuNav.Return.SUBTITLES);
    }

    private void showSubtitleSyncMenu() {
        final boolean retainPosition = isOptionDialogShowing()
            && menuNav.topIs("subSync");
        final String retainFocusLabel = retainPosition ? currentMenuFocusLabel() : null;
        final int retainScrollY = retainPosition && menuScroll != null ? menuScroll.getScrollY() : 0;

        bumpChrome();
        if (menuScrim == null || menuList == null) return;
        mainHandler.removeCallbacks(hideChromeRunnable);
        setChromeVisible(true);
        setChromeSubtreeFocusable(false);
        menuTitle.setText(R.string.player_subs_sync);
        menuList.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        boolean burned = subtitlesCurrentlyBurned();
        if (burned) {
            addSettingsRow(inflater, getString(R.string.player_subs_delay),
                getString(R.string.player_subs_delay_burned), true, () ->
                    toast(getString(R.string.player_subs_delay_burned)));
        } else {
            String delayLabel = subtitleDelayMs == 0
                ? getString(R.string.player_delay_off)
                : subtitleDelayMs + " ms";
            addSettingsRow(inflater, getString(R.string.player_subs_delay), delayLabel, true, () -> {
                menuNav.push("subDelay");
                showSubtitleDelayMenu();
            });
        }
        boolean autoOk = subtitleAutoSyncAvailable && externalSrtSelected();
        String autoLabel = !subtitleAutoSyncAvailable
            ? getString(R.string.player_subs_auto_sync_unavailable)
            : (!externalSrtSelected()
                ? getString(R.string.player_subs_auto_sync_needs_srt)
                : (subtitleAutoSync ? getString(R.string.player_on) : getString(R.string.player_off)));
        addSettingsRow(inflater, getString(R.string.player_subs_auto_sync), autoLabel, true, autoOk, () -> {
            if (!subtitleAutoSyncAvailable) {
                toast(getString(R.string.player_subs_auto_sync_unavailable));
                return;
            }
            if (!externalSrtSelected()) {
                toast(getString(R.string.player_subs_auto_sync_needs_srt));
                return;
            }
            subtitleAutoSync = !subtitleAutoSync;
            if (subtitleAutoSync) {
                requestSubtitleAutoSync();
            } else {
                subtitleAutoSyncOffsetMs = 0;
                applySubtitleDelay();
            }
            emitSettings();
            showSubtitleSyncMenu();
        });
        menuScrim.setVisibility(View.VISIBLE);
        if (retainFocusLabel != null && !retainFocusLabel.isEmpty()) {
            focusMenuRow(retainFocusLabel, retainScrollY);
        } else {
            focusFirstMenuRow();
        }
    }

    private boolean externalSrtSelected() {
        if (sidecarSubtitleUrl != null && !sidecarSubtitleUrl.isEmpty()) return true;
        if (subtitleStreamId == null || subtitleStreamId.isEmpty()) return false;
        if (subtitlesCurrentlyBurned()) return false;
        OptionItem row = findSubtitleOption(subtitleStreamId);
        if (row == null) return false;
        String codec = row.codec == null ? "" : row.codec.trim().toLowerCase(Locale.US);
        return codec.contains("srt") || codec.contains("subrip") || codec.equals("webvtt") || codec.equals("vtt");
    }

    private boolean subtitleAutoSyncProbed;

    /** The native launch carries no page answer, so ask the server once whether this title has speech data for auto-sync. */
    private void probeSubtitleAutoSyncAvailability() {
        if (subtitleAutoSyncProbed || subtitleAutoSyncAvailable || ratingKey == null || ratingKey.isEmpty()) return;
        subtitleAutoSyncProbed = true;
        final String probeKey = ratingKey;
        final android.content.Context appCtx = getApplicationContext();
        new Thread(() -> {
            int[] answer = NativeSubtitleSync.run(appCtx, probeKey, "");
            if (answer == null || answer[0] != 1) return;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed() && probeKey.equals(ratingKey)) subtitleAutoSyncAvailable = true;
            });
        }, "subtitle-auto-sync-probe").start();
    }

    private void requestSubtitleAutoSync() {
        toast(getString(R.string.player_subs_auto_sync_working));
        final String syncKey = ratingKey == null ? "" : ratingKey;
        final String syncSidecar = sidecarSubtitleUrl == null ? "" : sidecarSubtitleUrl;
        final android.content.Context appCtx = getApplicationContext();
        new Thread(() -> {
            int[] answer = NativeSubtitleSync.run(appCtx, syncKey, syncSidecar);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !syncKey.equals(ratingKey)) return;
                if (answer == null) { requestSubtitleAutoSyncFromPage(); return; }
                subtitleAutoSync = true;
                subtitleAutoSyncAvailable = answer[0] == 1;
                subtitleAutoSyncOffsetMs = Math.max(-5000, Math.min(5000, answer[1]));
                applySubtitleDelay();
                emitSettings();
            });
        }, "subtitle-auto-sync").start();
    }

    /** The old route: the page does the sync and sends the answer back with a session update (only when the native lookup failed). */
    private void requestSubtitleAutoSyncFromPage() {
        EventData data = new EventData();
        data.put("ratingKey", ratingKey == null ? "" : ratingKey);
        data.put("subtitleStreamId", subtitleStreamId == null ? "" : subtitleStreamId);
        data.put("sidecarUrl", sidecarSubtitleUrl == null ? "" : sidecarSubtitleUrl);
        PlayerBridge.get().emit("subtitleAutoSync", data);
        toast(getString(R.string.player_subs_auto_sync_working));
    }

    private void showSubtitleDelayMenu() {
        if (subtitlesCurrentlyBurned()) {
            toast(getString(R.string.player_subs_delay_burned));
            return;
        }
        final int[] delays = {-5000, -4000, -3000, -2000, -1000, -500, -300, -200, -100, 0, 100, 200, 300, 500, 1000, 2000, 3000, 4000, 5000};
        String[] labels = new String[delays.length];
        int checked = 9;
        for (int i = 0; i < delays.length; i++) {
            labels[i] = delays[i] == 0 ? getString(R.string.player_delay_off) : delays[i] + " ms";
            if (delays[i] == subtitleDelayMs) checked = i;
        }
        showOptionSheet(getString(R.string.player_subs_delay), labels, checked, which -> {
            subtitleDelayMs = delays[which];
            applySubtitleDelay();
            emitSettings();
        }, PlayerMenuNav.Return.SUBTITLES);
    }

    private void showBurnSubtitlesMenu() {
        final String[] values = {"auto", "always", "image"};
        String[] labels = {
            getString(R.string.player_burn_auto),
            getString(R.string.player_burn_always),
            getString(R.string.player_burn_image),
        };
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(burnSubtitles)) checked = i;
        }
        showOptionSheet(getString(R.string.player_subs_burn), labels, checked, which -> {
            burnSubtitles = values[which];
            emitSettings();
            if (subtitleStreamId != null && !subtitleStreamId.isEmpty()) {
                rebuildStreamAfterSettings();
            }
        }, PlayerMenuNav.Return.SUBTITLES);
    }

    private void showAudioBoostMenu() {
        final int[] values = {100, 200, 300};
        String[] labels = {"100%", "200%", "300%"};
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == audioBoost) checked = i;
        }
        showOptionSheet(getString(R.string.player_audio_boost), labels, checked, which -> {
            int previous = audioBoost;
            audioBoost = values[which];
            applyPlaybackVolume();
            emitSettings();
            if (audioBoost != previous && PlaybackUrls.isTranscodeUrl(currentUrl)) {
                rebuildStreamAfterSettings();
            }
        });
    }

    private void showSkipModeMenu(boolean intro) {
        final String[] values = {"off", "manual", "auto"};
        String[] labels = {
            getString(R.string.player_skip_off),
            getString(R.string.player_skip_manual),
            getString(R.string.player_skip_auto),
        };
        String current = intro ? skipIntroMode : skipCreditsMode;
        int checked = 1;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) checked = i;
        }
        showOptionSheet(
            getString(intro ? R.string.player_skip_intro_mode : R.string.player_skip_credits_mode),
            labels,
            checked,
            which -> {
                if (intro) {
                    skipIntroMode = values[which];
                    autoSkipIntro = "auto".equals(skipIntroMode);
                } else {
                    skipCreditsMode = values[which];
                    autoSkipCredits = "auto".equals(skipCreditsMode);
                }
                emitSettings();
            }
        );
    }

    private void showRewindOnResumeMenu() {
        final int[] values = {0, 5, 10, 15, 20, 30};
        String[] labels = new String[values.length];
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = values[i] <= 0 ? getString(R.string.player_rewind_off) : values[i] + "s";
            if (values[i] == rewindOnResumeSec) checked = i;
        }
        showOptionSheet(getString(R.string.player_rewind_resume), labels, checked, which -> {
            rewindOnResumeSec = values[which];
            emitSettings();
        });
    }

    private void showCinemaTrailersMenu() {
        final int[] values = {0, 1, 2, 3, 4, 5};
        String[] labels = new String[values.length];
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = values[i] <= 0 ? getString(R.string.player_off) : String.valueOf(values[i]);
            if (values[i] == cinemaTrailerCount) checked = i;
        }
        showOptionSheet(getString(R.string.player_cinema_trailers), labels, checked, which -> {
            cinemaTrailerCount = values[which];
            emitSettings();
        });
    }

    private int effectiveSubtitleDelayMs() {
        int auto = (subtitleAutoSync && subtitleAutoSyncAvailable) ? subtitleAutoSyncOffsetMs : 0;
        return Math.max(-5000, Math.min(5000, subtitleDelayMs + auto));
    }

    private void applySubtitleDelay() {
        long offsetUs = effectiveSubtitleDelayMs() * 1000L;
        long previous = subtitleDecoderFactory.offsetUs();
        subtitleDecoderFactory.setOffsetUs(offsetUs);
        if (player == null || previous == offsetUs) return;
        // Flush text decoder so the new offset applies without a full stream rebuild.
        try {
            long pos = Math.max(0, contentPositionMs() - timelineOriginMs);
            player.seekTo(pos);
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    }

    /** Asks the page to search (the old path, kept as the fallback when the native search fails). */
    private void requestSubtitleSearchViaPage() {
        subtitleSearchPending = true;
        EventData data = new EventData();
        data.put("ratingKey", ratingKey == null ? "" : ratingKey);
        PlayerBridge.get().emit("subtitleSearch", data);
    }

    /** OpenSubtitles through the Kotlin routes (no WebView); the hits join the subtitle list and the menu opens on them. */
    private void requestSubtitleSearch() {
        toast(getString(R.string.player_subs_search));
        final String key = ratingKey == null ? "" : ratingKey;
        final android.content.Context appContext = getApplicationContext();
        new Thread(() -> {
            final String json = key.isEmpty() ? null : PlayerSubtitles.search(appContext, key, null);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (json == null) {
                    requestSubtitleSearchViaPage();
                    return;
                }
                try {
                    List<OptionItem> found = parseOptions(new JSONObject(json).optJSONArray("items"));
                    for (int i = subtitles.size() - 1; i >= 0; i--) {
                        String id = subtitles.get(i).id;
                        if (id != null && id.startsWith("os:")) subtitles.remove(i);
                    }
                    subtitles.addAll(found);
                    showSubtitleMenu();
                } catch (Exception e) {
                    requestSubtitleSearchViaPage();
                }
            });
        }, "smp-subtitle-search").start();
    }

    private void applySubtitleChoice(OptionItem picked) {
        if (picked.id != null && picked.id.startsWith("os:") && picked.url.isEmpty()) {
            if (picked.downloadKey.isEmpty()) return;
            // PMS downloads the hit first; JS answers with sessionJson.sidecarResolved.
            pendingSidecarDownloadId = picked.id;
            toast(getString(R.string.player_subs_downloading));
            final String key = ratingKey == null ? "" : ratingKey;
            final android.content.Context appContext = getApplicationContext();
            new Thread(() -> {
                final String json = key.isEmpty() ? null : PlayerSubtitles.download(appContext, key, null, picked.downloadKey);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    String url = "";
                    String codec = "";
                    try {
                        if (json != null) {
                            JSONObject got = new JSONObject(json);
                            url = got.optString("url", "");
                            codec = got.isNull("codec") ? "" : got.optString("codec", "");
                        }
                    } catch (Exception ignored) {
                        SpLog.swallowed(ignored);
                    }
                    if (url.isEmpty()) {
                        if (json == null) {
                            // Native could not reach Plex: ask the page, which answers through sidecarResolved.
                            EventData data = new EventData();
                            data.put("ratingKey", key);
                            data.put("id", picked.id);
                            data.put("key", picked.downloadKey);
                            PlayerBridge.get().emit("subtitleDownload", data);
                            return;
                        }
                        pendingSidecarDownloadId = null;
                        toast(getString(R.string.player_subs_download_failed));
                        return;
                    }
                    pendingSidecarDownloadId = null;
                    OptionItem resolved = new OptionItem(picked.id, picked.label, url, picked.language, codec);
                    for (int i = 0; i < subtitles.size(); i++) {
                        if (picked.id.equals(subtitles.get(i).id)) subtitles.set(i, resolved);
                    }
                    applySubtitleChoice(resolved);
                });
            }, "smp-subtitle-download").start();
            return;
        }
        String previousSidecar = sidecarSubtitleUrl;
        String previousSubtitleId = subtitleStreamId == null ? "" : subtitleStreamId;
        // The track already on (Off when off): nothing to change. On a server stream a pick restarts playback,
        // and re-picking the same choice did that for nothing (and could land at the wrong time).
        String pickedId = picked.id == null ? "" : picked.id;
        String pickedUrl = picked.url == null ? "" : picked.url.trim();
        if (pickedId.equals(previousSubtitleId) && pickedUrl.equals(previousSidecar == null ? "" : previousSidecar.trim())) return;
        subtitleStreamId = picked.id == null ? "" : picked.id;
        boolean sidecar = picked.url != null && !picked.url.trim().isEmpty();
        sidecarSubtitleUrl = sidecar ? picked.url : "";
        sidecarSubtitleCodec = sidecar ? picked.codec : "";
        saveAvPrefs();
        updateChipLabels();
        if (sidecar) {
            applyTextTrackPreference();
            reloadCurrentMedia();
            notifyTracksOnlyChange();
            return;
        }
        if (!previousSidecar.isEmpty()) reloadCurrentMedia();
        boolean off = subtitleStreamId.isEmpty();
        boolean burn = !off && subtitleNeedsBurn(picked);
        // Text / off on Direct Play: swap ExoPlayer text track — keep seekable bitstream.
        if (!burn && PlaybackUrls.isDirectPlayUrl(currentUrl)) {
            hideBurnInProgress();
            applyTextTrackPreference();
            notifyTracksOnlyChange();
            return;
        }
        if (burn) {
            // Cancel restores the track we had before this burn-in pick.
            showBurnInProgress(previousSubtitleId);
        } else {
            hideBurnInProgress();
        }
        requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex);
    }

    private void showBurnInProgress(@Nullable String cancelToSubtitleId) {
        burnInProgress = true;
        burnCancelSubtitleId = cancelToSubtitleId == null ? "" : cancelToSubtitleId;
        if (burnOverlay != null) burnOverlay.setVisibility(View.VISIBLE);
        setBufferingVisible(true);
        toast(getString(R.string.player_burning_subs));
        if (burnCancelBtn != null) burnCancelBtn.requestFocus();
    }

    private void hideBurnInProgress() {
        burnInProgress = false;
        burnCancelSubtitleId = null;
        if (burnOverlay != null) burnOverlay.setVisibility(View.GONE);
    }

    private void cancelBurnInSubtitles() {
        if (!burnInProgress) return;
        String restore = burnCancelSubtitleId == null ? "" : burnCancelSubtitleId;
        hideBurnInProgress();
        subtitleStreamId = restore;
        sidecarSubtitleUrl = "";
        saveAvPrefs();
        updateChipLabels();
        // Rebuild without image burn (Off or prior text track).
        requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex);
    }

    /**
     * Plex's pick (or the one remembered for this show) can be an external file such as
     * "English (SRT External)". Only the menu loaded those, so at start the player looked
     * for it inside the file, found nothing, and showed the first in-file track instead.
     * Direct Play only: a transcode gets its subtitles from the server.
     */
    private void syncSidecarToSelectedSubtitle() {
        if (!PlaybackUrls.isDirectPlayUrl(currentUrl)) return;
        if (subtitleStreamId == null || subtitleStreamId.isEmpty()) {
            sidecarSubtitleUrl = "";
            sidecarSubtitleCodec = "";
            return;
        }
        OptionItem row = findSubtitleOption(subtitleStreamId);
        if (row == null) return;
        boolean sidecar = row.url != null && !row.url.trim().isEmpty();
        sidecarSubtitleUrl = sidecar ? row.url : "";
        sidecarSubtitleCodec = sidecar ? row.codec : "";
    }

    @Nullable
    private OptionItem findSubtitleOption(@Nullable String id) {
        if (id == null || id.isEmpty()) return null;
        for (OptionItem row : subtitles) {
            if (id.equals(row.id)) return row;
        }
        return null;
    }

    @Nullable
    private OptionItem findAudioOption(@Nullable String id) {
        if (id == null || id.isEmpty()) return null;
        for (OptionItem row : audioTracks) {
            if (id.equals(row.id)) return row;
        }
        return null;
    }

    /**
     * ExoPlayer draws in-file PGS / VobSub / DVB on Direct Play, and overlays a sidecar
     * file when we have a URL. Burn only when the codec cannot be drawn, the user asked
     * to burn, or a picture track is on a transcode (HLS has no subtitle track).
     */
    private boolean subtitleNeedsBurn(@Nullable OptionItem row) {
        if (row == null) return false;
        if (row.url != null && !row.url.trim().isEmpty()) return false;
        if (TrackRules.subtitleCodecNeedsBurn(row.codec, burnSubtitles)) return true;
        if (!TrackRules.isImageSubtitle(row.codec)) return false;
        return row.embeddedOrdinal < 0 || !PlaybackUrls.isDirectPlayUrl(currentUrl);
    }

    @Nullable
    private String preferredTextLanguage() {
        OptionItem row = findSubtitleOption(subtitleStreamId);
        if (row == null) return null;
        if (row.language != null && !row.language.trim().isEmpty()) {
            String lang = row.language.trim();
            int dash = lang.indexOf('-');
            return dash > 0 ? lang.substring(0, dash) : lang;
        }
        String label = row.label == null ? "" : row.label.trim();
        if (label.length() >= 2 && label.length() <= 3 && label.chars().allMatch(Character::isLetter)) {
            return label.toLowerCase(Locale.US);
        }
        // "English (SRT)" / "eng · Forced"
        String head = label.split("[·(\\[]")[0].trim();
        if (head.length() >= 2 && head.length() <= 3 && head.chars().allMatch(Character::isLetter)) {
            return head.toLowerCase(Locale.US);
        }
        return null;
    }

    /**
     * Direct Play serves the whole file — Exo must pick the same audio we decided was
     * Direct Play–safe (e.g. AC3 instead of default TrueHD). Official Plex does this too.
     */
    private void applyAudioTrackPreference() {
        if (player == null || applyingAudioTracks) return;
        TrackSelector selector = player.getTrackSelector();
        if (!(selector instanceof DefaultTrackSelector)) return;
        DefaultTrackSelector dts = (DefaultTrackSelector) selector;
        OptionItem want = findAudioOption(audioStreamId);
        String wantLang = want != null ? TrackRules.normalizeLangTag(want.language) : "";
        String wantCodec = want != null && want.codec != null
            ? want.codec.trim().toLowerCase(Locale.US)
            : "";
        if (wantLang.isEmpty() && want != null && want.label != null) {
            String head = want.label.split("[·(\\[]")[0].trim();
            if (head.length() >= 2 && head.length() <= 3 && head.chars().allMatch(Character::isLetter)) {
                wantLang = head.toLowerCase(Locale.US);
            }
        }
        Tracks tracks = player.getCurrentTracks();
        TrackSelectionParameters.Builder builder = dts.getParameters().buildUpon();
        builder.clearOverridesOfType(C.TRACK_TYPE_AUDIO);
        if (!wantLang.isEmpty()) builder.setPreferredAudioLanguage(wantLang);

        int bestGroup = -1;
        int bestIndex = -1;
        int bestScore = -1;
        List<Tracks.Group> groups = tracks.getGroups();
        for (int g = 0; g < groups.size(); g++) {
            Tracks.Group group = groups.get(g);
            if (group.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i, false)) continue;
                Format format = group.getTrackFormat(i);
                String fmtCodec = TrackRules.formatAudioCodec(format);
                String fmtLang = TrackRules.normalizeLangTag(format.language);
                int score = 0;
                if (!wantCodec.isEmpty() && TrackRules.audioCodecMatches(fmtCodec, wantCodec)) score += 20;
                if (!wantLang.isEmpty() && !fmtLang.isEmpty() && fmtLang.equals(wantLang)) score += 10;
                // Prefer decoded/compatible tracks over bitstream when we asked for AC3/AAC.
                if (!wantCodec.isEmpty() && !TrackRules.isBitstreamAudioCodec(wantCodec) && TrackRules.isBitstreamAudioCodec(fmtCodec)) {
                    score -= 15;
                }
                if (wantCodec.isEmpty() && TrackRules.isBitstreamAudioCodec(fmtCodec)) score -= 5;
                if (score > bestScore) {
                    bestScore = score;
                    bestGroup = g;
                    bestIndex = i;
                }
            }
        }
        if (bestGroup >= 0 && bestIndex >= 0 && bestScore > 0) {
            Tracks.Group group = groups.get(bestGroup);
            builder.setOverrideForType(new TrackSelectionOverride(group.getMediaTrackGroup(), bestIndex));
        }
        applyingAudioTracks = true;
        try {
            dts.setParameters(builder.build());
        } catch (Throwable ignored) { SpLog.swallowed(ignored); } finally {
            applyingAudioTracks = false;
        }
    }

    private void clearSubtitleCues() {
        PlayerView playerView = findViewById(R.id.player_view);
        if (playerView == null) return;
        SubtitleView subtitleView = playerView.getSubtitleView();
        if (subtitleView != null) subtitleView.setCues(null);
    }

    private void applyTextTrackPreference() {
        if (player == null || applyingTextTracks) return;
        TrackSelector selector = player.getTrackSelector();
        if (!(selector instanceof DefaultTrackSelector)) return;
        DefaultTrackSelector dts = (DefaultTrackSelector) selector;
        TrackSelectionParameters.Builder builder = dts.getParameters().buildUpon();
        builder.clearOverridesOfType(C.TRACK_TYPE_TEXT);
        boolean sidecar = sidecarSubtitleUrl != null && !sidecarSubtitleUrl.trim().isEmpty();
        boolean off = subtitleStreamId == null || subtitleStreamId.isEmpty() || subtitleStreamId.startsWith("os:");
        OptionItem subRow = findSubtitleOption(subtitleStreamId);
        boolean burn = !off && subtitleNeedsBurn(subRow);
        // Burn-in paints captions in-frame. Keep Exo text off then so they do not stack.
        // HLS WebVTT (SRT transcode) still uses Exo text tracks.
        if (burn) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        } else if (off && !sidecar) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        } else if (!off && !sidecar) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
            builder.setSelectUndeterminedTextLanguage(true);
            String lang = preferredTextLanguage();
            if (lang != null && !lang.isEmpty()) {
                builder.setPreferredTextLanguage(lang);
            }
            // Language alone can't tell "Signs & Songs" from "Full" (common with ASS) and
            // skips non-default tracks — pin the exact in-file track like audio does.
            TrackSelectionOverride exact = embeddedTextOverride(subRow);
            if (exact != null) builder.setOverrideForType(exact);
        } else {
            // Sidecar SubtitleConfiguration owns captions — pin it over any embedded text.
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
            TrackSelectionOverride side = sidecarTextOverride();
            if (side != null) builder.setOverrideForType(side);
        }
        applyingTextTracks = true;
        try {
            dts.setParameters(builder.build());
        } finally {
            applyingTextTracks = false;
        }
    }

    @Nullable
    private TrackSelectionOverride sidecarTextOverride() {
        if (player == null) return null;
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < group.length; i++) {
                String id = group.getTrackFormat(i).id;
                if (id != null && id.endsWith(SIDECAR_TEXT_ID) && group.isTrackSupported(i, false)) {
                    return new TrackSelectionOverride(group.getMediaTrackGroup(), i);
                }
            }
        }
        return null;
    }

    /** Exo text track at the Plex row's in-file position, or null when it can't be trusted. */
    @Nullable
    private TrackSelectionOverride embeddedTextOverride(@Nullable OptionItem row) {
        if (player == null || row == null || row.embeddedOrdinal < 0) return null;
        int seen = 0;
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < group.length; i++) {
                if (seen++ != row.embeddedOrdinal) continue;
                if (!group.isTrackSupported(i, false)) return null;
                String want = TrackRules.normalizeLangTag(row.language);
                String have = TrackRules.normalizeLangTag(group.getTrackFormat(i).language);
                boolean langClash = !want.isEmpty() && !have.isEmpty() && !"und".equals(have)
                    && !want.startsWith(have) && !have.startsWith(want);
                return langClash ? null : new TrackSelectionOverride(group.getMediaTrackGroup(), i);
            }
        }
        return null;
    }

    /** Keep the audio / subtitle pick for this show or title (the web page does it from the stream event; no page is mounted here). */
    private void rememberAvChoice(String audioId, String subtitleId) {
        if (musicMode || liveStream || ratingKey == null || ratingKey.isEmpty()) return;
        final java.util.List<String[]> audioRows = new ArrayList<>();
        for (OptionItem item : audioTracks) audioRows.add(new String[] { nz(item.id), nz(item.language), nz(item.label) });
        final java.util.List<String[]> subRows = new ArrayList<>();
        for (OptionItem item : subtitles) subRows.add(new String[] { nz(item.id), nz(item.language), nz(item.label) });
        final android.content.Context appCtx = getApplicationContext();
        final String show = showKey;
        final String key = ratingKey;
        final String a = audioId == null ? "" : audioId;
        final String s = subtitleId == null ? "" : subtitleId;
        new Thread(() -> com.servermanagerportal.mediaplayer.data.PlayerAvChoice.remember(appCtx, show, key, a, s, audioRows, subRows),
            "av-choice-save").start();
    }

    private static String nz(@Nullable String value) {
        return value == null ? "" : value;
    }

    private void notifyTracksOnlyChange() {
        rememberAvChoice(audioStreamId, subtitleStreamId);
        EventData data = new EventData();
        data.put("qualityId", qualityId == null ? "" : qualityId);
        data.put("audioStreamId", audioStreamId == null ? "" : audioStreamId);
        data.put("subtitleStreamId", subtitleStreamId == null ? "" : subtitleStreamId);
        data.put("mediaIndex", mediaIndex);
        data.put("positionMs", Math.max(0, contentPositionMs()));
        data.put("reason", "tracks");
        PlayerBridge.get().emit("streamChange", data);
    }

    private void showZoomMenu() {
        bumpChrome();
        final float[] zooms = {1f, 1.1f, 1.25f, 1.5f, 2f};
        String[] labels = new String[zooms.length + 1];
        int checked = 0;
        labels[0] = getString(R.string.player_zoom_fit);
        if (!videoFill && Math.abs(videoZoom - 1f) < 0.01f) checked = 0;
        for (int i = 0; i < zooms.length; i++) {
            if (i == 0) continue;
            labels[i] = String.format(Locale.US, "%.2g×", zooms[i]);
            if (!videoFill && Math.abs(videoZoom - zooms[i]) < 0.01f) checked = i;
        }
        labels[zooms.length] = getString(R.string.player_zoom_fill);
        if (videoFill) checked = zooms.length;
        showOptionSheet(getString(R.string.player_zoom), labels, checked, which -> {
            videoFill = which == zooms.length;
            videoZoom = videoFill ? 1f : zooms[Math.min(which, zooms.length - 1)];
            applyVideoZoom();
            savePlayerLookPrefs();
            updateChipLabels();
        });
    }

    private void showDelayMenu() {
        bumpChrome();
        final int[] delays = {0, 25, 50, 75, 100, 150, 200, 250, 400, 500};
        String[] labels = new String[delays.length];
        int checked = 0;
        for (int i = 0; i < delays.length; i++) {
            labels[i] = delays[i] <= 0 ? getString(R.string.player_delay_off) : delays[i] + " ms";
            if (delays[i] == audioDelayMs) checked = i;
        }
        showOptionSheet(getString(R.string.player_delay), labels, checked, which -> {
            audioDelayMs = delays[which];
            applyAudioDelay(true);
            savePlayerLookPrefs();
            saveAvPrefs();
            updateChipLabels();
        });
    }

    private void showRepeatMenu() {
        bumpChrome();
        final int[] modes = {Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL};
        String[] labels = {
            getString(R.string.player_repeat_off),
            getString(R.string.player_repeat_one),
            getString(R.string.player_repeat_all),
        };
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == repeatMode) checked = i;
        }
        showOptionSheet(getString(R.string.player_repeat), labels, checked, which -> {
            repeatMode = modes[which];
            applyRepeatMode();
            savePlayerLookPrefs();
            updateChipLabels();
        });
    }

    private void applyVideoZoom() {
        PlayerView view = findViewById(R.id.player_view);
        if (player != null) {
            player.setVideoScalingMode(videoFill
                ? C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                : C.VIDEO_SCALING_MODE_SCALE_TO_FIT);
        }
        if (view == null) return;
        View surface = view.getVideoSurfaceView();
        if (surface == null) return;
        float zoom = videoFill ? 1f : Math.max(1f, Math.min(2f, videoZoom));
        surface.setScaleX(zoom);
        surface.setScaleY(zoom);
        surface.setPivotX(surface.getWidth() / 2f);
        surface.setPivotY(surface.getHeight() / 2f);
    }

    private void applyAudioDelay(boolean flush) {
        delayAudioProcessor.setDelayMs(audioDelayMs);
        if (flush && player != null) {
            long pos = contentPositionMs();
            player.seekTo(Math.max(0, pos - timelineOriginMs));
        }
    }

    private void applyRepeatMode() {
        if (player == null) return;
        player.setRepeatMode(repeatMode == Player.REPEAT_MODE_ONE
            ? Player.REPEAT_MODE_ONE
            : Player.REPEAT_MODE_OFF);
    }

    private void reloadCurrentMedia() {
        if (player == null || currentUrl == null || currentUrl.isEmpty()) return;
        long offset = contentPositionMs();
        if (player.getPlaybackState() != Player.STATE_IDLE || player.getMediaItemCount() > 0) {
            try {
                player.stop();
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
        queueStartPosition(currentUrl, PlaybackUrls.isTranscodeUrl(currentUrl) ? 0 : offset);
        player.setPlayWhenReady(!userPaused);
        player.prepare();
    }

    private void savePlayerLookPrefs() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putFloat("videoZoom", videoZoom)
            .putBoolean("videoFill", videoFill)
            .putInt("audioDelayMs", audioDelayMs)
            .putInt("repeatMode", repeatMode)
            .apply();
    }

    private String[] sleepLabels() {
        return new String[] {
            getString(R.string.player_sleep_off),
            getString(R.string.player_sleep_15),
            getString(R.string.player_sleep_30),
            getString(R.string.player_sleep_45),
            getString(R.string.player_sleep_end),
            getString(R.string.player_sleep_after_1),
            getString(R.string.player_sleep_after_2),
            getString(R.string.player_sleep_credits),
        };
    }

    /** One sleep choice (the menu's index): used by the menu and by the paired phone. */
    private void applySleepChoice(int which) {
        String[] labels = sleepLabels();
        if (which < 0 || which >= labels.length) return;
        sleepEndOfEpisode = false;
        sleepUntilElapsedRealtime = 0;
        sleepEpisodesRemaining = 0;
        sleepEpisodeLimit = false;
        sleepAtCredits = false;
        if (which == 1) sleepUntilElapsedRealtime = SystemClock.elapsedRealtime() + 15 * 60_000L;
        else if (which == 2) sleepUntilElapsedRealtime = SystemClock.elapsedRealtime() + 30 * 60_000L;
        else if (which == 3) sleepUntilElapsedRealtime = SystemClock.elapsedRealtime() + 45 * 60_000L;
        else if (which == 4) sleepEndOfEpisode = true;
        else if (which == 5) {
            sleepEpisodeLimit = true;
            sleepEpisodesRemaining = 1;
        } else if (which == 6) {
            sleepEpisodeLimit = true;
            sleepEpisodesRemaining = 2;
        } else if (which == 7) sleepAtCredits = true;
        persistSleepPrefs();
        toast(labels[which]);
    }

    private void showSleepMenu() {
        bumpChrome();
        String[] labels = sleepLabels();
        int checked = 0;
        if (sleepUntilElapsedRealtime > 0) {
            long left = sleepUntilElapsedRealtime - SystemClock.elapsedRealtime();
            if (left > 40 * 60_000L) checked = 3;
            else if (left > 25 * 60_000L) checked = 2;
            else if (left > 10 * 60_000L) checked = 1;
        }         else if (sleepEndOfEpisode) checked = 4;
        else if (sleepEpisodeLimit && sleepEpisodesRemaining == 1) checked = 5;
        else if (sleepEpisodeLimit && sleepEpisodesRemaining >= 2) checked = 6;
        else if (sleepAtCredits) checked = 7;
        showOptionSheet(getString(R.string.player_sleep), labels, checked, which -> applySleepChoice(which));
    }

    private void requestStreamChange(String q, String a, String s, int mi) {
        requestStreamChange(q, a, s, mi, contentPositionMs());
    }

    private void requestStreamChange(String q, String a, String s, int mi, long positionMs) {
        requestStreamChange(q, a, s, mi, positionMs, null);
    }

    private void requestStreamChange(String q, String a, String s, int mi, long positionMs, @Nullable String reason) {
        // A Direct Play seek must not open a new PMS session. That rebuild is what
        // stacks transcodes until the server falls over.
        if ("seek".equals(reason) && !PlaybackUrls.isTranscodeUrl(currentUrl)) return;
        // Coalesce with in-flight seek/quality rebuilds so PMS doesn't mint ghost sessions.
        markStreamSwap();
        setBufferingVisible(true);
        final String cur = currentUrl == null ? "" : currentUrl;
        final boolean pmsUrl = cur.startsWith("http") && !cur.contains("/api/media-player/");
        final java.util.List<PlayerStreamRebuild.Attempt> plan = !liveStream && pmsUrl && ratingKey != null && !ratingKey.isEmpty()
            ? PlayerStreamRebuild.attempts(q, PlaybackUrls.isTranscodeUrl(cur), reason) : null;
        if (plan == null) {
            emitStreamChange(q, a, s, mi, positionMs, reason, null, null);
            return;
        }
        // Rebuild here, without the page: the Kotlin /play route builds the stream. If that finds nothing the page still gets the request.
        final android.content.Context appContext = getApplicationContext();
        final String key = ratingKey;
        final String previous = timelineReporter.sessionId;
        final boolean hls = PlaybackUrls.isTranscodeUrl(cur);
        final long offset = Math.max(0, positionMs);
        final int swapGen = ++nativeRebuildGen;
        SEEK_EXECUTOR.execute(() -> {
            final String json = PlayerStreamRebuild.rebuild(appContext, key, null, previous, offset, q, a, s, mi, hls, reason);
            mainHandler.post(() -> {
                if (swapGen != nativeRebuildGen || finishing || player == null) return;
                String src = "";
                String sid = "";
                try {
                    if (json != null) {
                        JSONObject got = new JSONObject(json);
                        src = got.optString("src", "");
                        sid = got.optString("sessionId", "");
                    }
                } catch (Exception ignored) {
                    SpLog.swallowed(ignored);
                }
                if (src.isEmpty()) {
                    emitStreamChange(q, a, s, mi, positionMs, reason, null, null);
                    return;
                }
                applyUpdateSrc(src, headersJson, offset, true);
                emitStreamChange(q, a, s, mi, positionMs, reason, src, sid);
            });
        });
    }

    /** Bumped per native stream rebuild, so only the latest one swaps the stream. */
    private int nativeRebuildGen;

    /** Tells the page the choice; with `src` set the stream is already swapped and the page only keeps its state in step. */
    private void emitStreamChange(String q, String a, String s, int mi, long positionMs, @Nullable String reason, @Nullable String src, @Nullable String sessionId) {
        rememberAvChoice(a, s);
        EventData data = new EventData();
        data.put("qualityId", q == null ? "" : q);
        data.put("audioStreamId", a == null ? "" : a);
        data.put("subtitleStreamId", s == null ? "" : s);
        data.put("mediaIndex", mi);
        data.put("positionMs", Math.max(0, positionMs));
        if (reason != null && !reason.isEmpty()) data.put("reason", reason);
        if (src != null && !src.isEmpty()) {
            data.put("handled", true);
            data.put("src", src);
            if (sessionId != null && !sessionId.isEmpty()) data.put("sessionId", sessionId);
        }
        PlayerBridge.get().emit("streamChange", data);
    }

    private void openExternalPlayer() {
        bumpChrome();
        if (currentUrl == null || currentUrl.isEmpty()) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse(currentUrl), "video/*");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Intent chooser = Intent.createChooser(intent, getString(R.string.player_external));
            leavingForOurOwnScreen = true;
            startActivity(chooser);
            emitProgress("paused");
        } catch (Exception e) {
            toast("No external player found");
        }
    }

    private static final String PIP_PLAY_PAUSE_ACTION = "com.streampilot.mediaplayer.PIP_PLAY_PAUSE";
    private BroadcastReceiver pipReceiver;
    /** Our own screens (the external-player chooser) also count as "leaving"; they must not open the window. */
    private boolean leavingForOurOwnScreen;

    /** True when this device can show a picture-in-picture window at all. */
    private boolean canPip() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    /** The window takes the shape of the picture being played (16:9 until the size is known). */
    private Rational pipAspectRatio() {
        int width = 16;
        int height = 9;
        try {
            VideoSize size = player == null ? null : player.getVideoSize();
            if (size != null && size.width > 0 && size.height > 0) {
                width = Math.max(1, Math.round(size.width * (size.pixelWidthHeightRatio > 0 ? size.pixelWidthHeightRatio : 1f) * 100));
                height = size.height * 100;
            }
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        // Android refuses ratios outside roughly 1:2.39 to 2.39:1.
        double ratio = width / (double) height;
        if (ratio > 2.39) return new Rational(239, 100);
        if (ratio < 1 / 2.39) return new Rational(100, 239);
        return new Rational(width, height);
    }

    /** Play / pause on the little window itself. */
    @android.annotation.TargetApi(26) private RemoteAction pipPlayPauseAction() {
        boolean playing = player != null && player.getPlayWhenReady();
        String label = getString(playing ? R.string.player_pause : R.string.player_play);
        Intent intent = new Intent(PIP_PLAY_PAUSE_ACTION).setPackage(getPackageName());
        PendingIntent pending = PendingIntent.getBroadcast(this, 7, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new RemoteAction(
            Icon.createWithResource(this, playing ? R.drawable.ic_player_pause : R.drawable.ic_player_play),
            label, label, pending);
    }

    @android.annotation.TargetApi(26) private PictureInPictureParams pipParams() {
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder()
            .setAspectRatio(pipAspectRatio())
            .setActions(java.util.Collections.singletonList(pipPlayPauseAction()));
        return builder.build();
    }

    /** Keeps the window's shape and play / pause button right while it is showing. */
    @android.annotation.TargetApi(26) private void updatePipParams() {
        if (!canPip() || !isInPictureInPictureMode()) return;
        try {
            setPictureInPictureParams(pipParams());
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    }

    private void registerPipReceiver() {
        if (pipReceiver != null || !canPip()) return;
        pipReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || !PIP_PLAY_PAUSE_ACTION.equals(intent.getAction()) || player == null) return;
                applyPlayPause(!player.getPlayWhenReady());
                updatePipParams();
            }
        };
        ContextCompat.registerReceiver(this, pipReceiver, new IntentFilter(PIP_PLAY_PAUSE_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private void unregisterPipReceiver() {
        if (pipReceiver == null) return;
        try {
            unregisterReceiver(pipReceiver);
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        pipReceiver = null;
    }

    @android.annotation.TargetApi(26) private void enterPip() {
        if (!canPip() || finishing || player == null) return;
        if (isInPictureInPictureMode()) return;
        try {
            registerPipReceiver();
            enterPictureInPictureMode(pipParams());
            setChromeVisible(false);
        } catch (Exception e) {
            toast("PiP unavailable");
        }
    }

    /** Pressing Home (or swiping up) while something is playing shrinks it to a window instead of stopping it. */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (finishing || minimized || player == null || userPaused || leavingForOurOwnScreen) return;
        if (!player.getPlayWhenReady() || isInPictureInPictureMode()) return;
        enterPip();
    }

    private void updatePipVisibility() {
        // The button is for touch screens; on a TV the remote's Home button opens the window.
        boolean show = canPip() && !isTelevision();
        if (pipBtn != null) pipBtn.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private ViewGroup badgesHomeRow;
    private ViewGroup bufferedHome;
    private int bufferedHomeIndex;
    private ViewGroup.LayoutParams badgesHomeParams;

    /**
     * The delivery / resolution / codec chips sit centred on the transport row. On a phone in
     * portrait that row also holds the transport buttons, the time, the end time and the gear, so
     * they overlap: there the chips get their own line under the row instead.
     */
    private void placeBadgesForWidth() {
        View badges = findViewById(R.id.player_osd_badges);
        ViewGroup chrome = findViewById(R.id.player_chrome);
        if (badges == null || chrome == null || !(badges.getParent() instanceof ViewGroup)) return;
        if (badgesHomeRow == null) {
            badgesHomeRow = (ViewGroup) badges.getParent();
            badgesHomeParams = badges.getLayoutParams();
        }
        boolean narrow = !isTelevision() && getResources().getConfiguration().screenWidthDp < 600;
        boolean stacked = badges.getParent() == chrome;
        if (narrow == stacked) return;
        // "44s buffered" also collides with the end time in portrait: it rides along with the chips.
        View buffered = findViewById(R.id.player_buffer_label);
        if (buffered != null && buffered.getParent() instanceof ViewGroup && badges instanceof ViewGroup) {
            if (bufferedHome == null) {
                bufferedHome = (ViewGroup) buffered.getParent();
                bufferedHomeIndex = bufferedHome.indexOfChild(buffered);
            }
            ((ViewGroup) buffered.getParent()).removeView(buffered);
            if (narrow) ((ViewGroup) badges).addView(buffered);
            else bufferedHome.addView(buffered, Math.min(bufferedHomeIndex, bufferedHome.getChildCount()));
        }
        ((ViewGroup) badges.getParent()).removeView(badges);
        if (narrow) {
            int at = chrome.indexOfChild(badgesHomeRow) + 1;
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
            lp.topMargin = Math.round(8 * getResources().getDisplayMetrics().density);
            chrome.addView(badges, at, lp);
        } else {
            badgesHomeRow.addView(badges, badgesHomeParams);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        placeBadgesForWidth();
    }

    private boolean isTelevision() {
        UiModeManager ui = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        return ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    private void togglePlayPause() {
        if (player == null) return;
        // Debounce OK/click double-delivery on Android TV remotes.
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastToggleElapsedMs < 280) return;
        lastToggleElapsedMs = now;
        // Use playWhenReady — isPlaying is false while buffering and made Play a no-op/double-toggle.
        applyPlayPause(!player.getPlayWhenReady());
    }

    void applyPlayPause(boolean play) {
        if (player == null) return;
        if (!play) {
            if (pauseSuppressed()) return;
            pausePositionMs = contentPositionMs();
            userPaused = true;
            mainHandler.removeCallbacks(playThenSeekRunnable);
            player.setPlayWhenReady(false);
            try {
                player.pause();
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        } else {
            if (userPaused && rewindOnResumeSec > 0 && pausePositionMs >= 0) {
                long target = Math.max(0, pausePositionMs - (rewindOnResumeSec * 1000L));
                pausePositionMs = -1;
                seekToContent(target, true);
            } else {
                pausePositionMs = -1;
            }
            userPaused = false;
            player.setPlayWhenReady(true);
            try {
                player.play();
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            if (player.getPlaybackState() == Player.STATE_IDLE && player.getMediaItemCount() > 0) {
                try {
                    player.prepare();
                } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            }
        }
        updatePlayPauseLabel();
        if (!minimized) bumpChrome();
    }

    private void seekBy(long deltaMs) {
        seekToContent(contentPositionMs() + deltaMs, false);
        bumpChrome();
    }

    private void seekByWithFlash(long deltaMs) {
        seekBy(deltaMs);
        flashSeek(deltaMs < 0 ? -1 : 1);
    }

    private void flashSeek(int direction) {
        if (seekFlashView == null) return;
        bumpChrome();
        seekFlashView.animate().cancel();
        seekFlashView.setAlpha(1f);
        seekFlashView.setText(seekFlashLabel(direction));
        seekFlashView.setVisibility(View.VISIBLE);
        mainHandler.removeCallbacks(hideSeekFlashRunnable);
        mainHandler.postDelayed(hideSeekFlashRunnable, 900);
    }

    private void previewSeekBy(long deltaMs) {
        long duration = contentDurationMs();
        long base = scrubTargetMs >= 0 ? scrubTargetMs : contentPositionMs();
        long target = Math.max(0, base + deltaMs);
        if (duration > 0) target = Math.min(target, Math.max(0, duration - 1500));
        scrubTargetMs = target;
        seekingUi = true;
        scrubHoldUntilMs = android.os.SystemClock.elapsedRealtime() + 1600;
        if (duration > 0 && seekBar != null) {
            seekBar.setProgress((int) Math.min(1000, Math.max(0, (target * 1000L) / duration)));
        }
        setTimeLabels(target, Math.max(0, duration));
        showSeekPreview(target);
        mainHandler.removeCallbacks(hideSeekPreviewRunnable);
        mainHandler.postDelayed(hideSeekPreviewRunnable, 1300);
        bumpChrome();
        // Move the picture on each step. Direct Play only — no new server session.
        if (!shouldRestartForSeek()) {
            lastSeekTargetMs = target;
            lastSeekAtMs = android.os.SystemClock.elapsedRealtime();
            if (!streamSwapInFlight) seekRecoveryUsed = false;
            mainHandler.removeCallbacks(directSeekRunnable);
            mainHandler.postDelayed(directSeekRunnable, 160);
        }
    }

    /** Total moved by this run of presses: "+30" under a minute, "+1:30" beyond. */
    private String seekFlashLabel(int direction) {
        long moved = seekGestureOriginMs >= 0 && scrubTargetMs >= 0
            ? scrubTargetMs - seekGestureOriginMs
            : direction * seekStepMs(direction);
        long seconds = Math.round(Math.abs(moved) / 1000d);
        String sign = moved < 0 || (moved == 0 && direction < 0) ? "−" : "+";
        if (seconds < 60) return sign + seconds;
        return sign + (seconds / 60) + ":" + String.format(Locale.US, "%02d", seconds % 60);
    }

    private void startSeekHold(int direction) {
        mainHandler.removeCallbacks(seekCommitRunnable);
        if (seekGestureOriginMs < 0) {
            seekGestureOriginMs = scrubTargetMs >= 0 ? scrubTargetMs : contentPositionMs();
        }
        seekHoldDirection = direction < 0 ? -1 : 1;
        seekHoldStartedAtMs = android.os.SystemClock.elapsedRealtime();
        previewSeekBy(seekHoldDirection * seekStepMs(seekHoldDirection));
        flashSeek(seekHoldDirection);
        // Repeating steps start only when the remote really repeats the key (see dispatchKeyEvent). A timer from the
        // press turned a tap into a held, speeding-up rewind whenever a cheap remote's key-up arrived late.
        mainHandler.removeCallbacks(seekHoldRunnable);
        seekHoldRepeating = false;
    }

    private boolean seekHoldRepeating;

    private void stopSeekHold() {
        int direction = seekHoldDirection;
        seekHoldDirection = 0;
        seekHoldRepeating = false;
        mainHandler.removeCallbacks(seekHoldRunnable);
        if (direction == 0) return;
        // Not yet: another press within the delay adds to this one (one seek for the lot,
        // which on a transcode is one stream restart instead of one per press).
        scrubHoldUntilMs = android.os.SystemClock.elapsedRealtime() + 1600;
        mainHandler.removeCallbacks(seekCommitRunnable);
        mainHandler.postDelayed(seekCommitRunnable, SEEK_COMMIT_DELAY_MS);
    }

    private void setTimeLabels(long pos, long duration) {
        if (timeView != null) timeView.setText(formatClock(pos));
        updateChapterLabel(pos);
        updateChapterTicks(duration);
        long remaining = Math.max(0, duration - pos);
        if (remainingView != null) {
            remainingView.setText(duration > 0 ? ("-" + formatClock(remaining)) : "");
        }
        if (endsAtView != null) {
            if (duration <= 0 || remaining <= 0) {
                endsAtView.setVisibility(View.GONE);
            } else {
                endsAtView.setText(getString(plex != null ? R.string.player_ends_at_plex : R.string.player_ends_at, formatEndsAt(remaining)));
                endsAtView.setVisibility(View.VISIBLE);
            }
        }
        if (speedLabel != null) {
            boolean showSpeed = Math.abs(playbackSpeed - 1f) > 0.01f;
            speedLabel.setVisibility(showSpeed ? View.VISIBLE : View.GONE);
            if (showSpeed) {
                speedLabel.setText(String.format(Locale.US, "%.2g×", playbackSpeed));
            }
        }
    }

    private static String formatEndsAt(long remainingMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(System.currentTimeMillis() + Math.max(0, remainingMs));
        int hour = cal.get(Calendar.HOUR);
        if (hour == 0) hour = 12;
        int minute = cal.get(Calendar.MINUTE);
        String amPm = cal.get(Calendar.AM_PM) == Calendar.AM ? "AM" : "PM";
        return String.format(Locale.US, "%d:%02d %s", hour, minute, amPm);
    }

    private void doSkipIntro() {
        if (introEndMs < 0) return;
        seekToContent(introEndMs, true);
        skippedIntro = true;
        introAutoFromMs = -1;
        setSkipCountdown(skipIntroBtn, R.string.player_skip_intro, 0);
        dismissSkipIntroChip();
        emitProgress("playing");
    }

    /** With several stretches of credits, the one in play is the first that has not ended yet (else the last). */
    private void selectCredits() {
        if (creditsList.size() < 2) return;
        long pos = contentPositionMs();
        long[] now = creditsList.get(creditsList.size() - 1);
        for (long[] c : creditsList) {
            if (pos < c[1] - 500) { now = c; break; }
        }
        if (now[0] == creditsStartMs) return;
        creditsStartMs = now[0];
        creditsEndMs = now[1];
        creditsFinal = now[2] == 1;
        skippedCredits = false;
        upNextDismissed = false;
        creditsAutoFromMs = -1;
        skipCreditsPromptOffered = false;
        dismissSkipCreditsChip();
    }

    /** There is something after the credits (a scene, a preview): skipping them must not skip it. */
    private boolean moreAfterCredits() {
        long duration = contentDurationMs();
        return !creditsDetected && !creditsFinal && creditsStartMs >= 0 && creditsEndMs > creditsStartMs
            && duration - creditsEndMs >= 20_000;
    }

    private int creditsSkipLabel() {
        return moreAfterCredits() ? R.string.player_skip_to_scene : R.string.player_skip_credits;
    }

    private void doSkipCredits() {
        skippedCredits = true;
        dismissSkipCreditsChip();
        if (moreAfterCredits() && contentPositionMs() < creditsEndMs) {
            creditsAutoFromMs = -1;
            seekToContent(creditsEndMs, true);
            showNextPill(false);
            emitProgress("playing");
            return;
        }
        if (autoplayNext && nextRatingKey != null && !nextRatingKey.isEmpty()) {
            finishForPlayNext();
        } else if (endScreenWanted()) {
            onPlaybackCompleted(); // the poster screen, where the film's end would have put it
        } else {
            finishWithResult(true, false);
        }
    }

    private void clearSkipChips() {
        mainHandler.removeCallbacks(hideSkipIntroChipRunnable);
        mainHandler.removeCallbacks(hideSkipCreditsChipRunnable);
        skipIntroPromptOffered = false;
        skipCreditsPromptOffered = false;
        skipIntroChipActive = false;
        skipCreditsChipActive = false;
        applySkipChipVisibility(false, false);
    }

    private void dismissSkipIntroChip() {
        mainHandler.removeCallbacks(hideSkipIntroChipRunnable);
        skipIntroChipActive = false;
        applySkipChipVisibility(false, skipCreditsChipActive);
    }

    private void dismissSkipCreditsChip() {
        mainHandler.removeCallbacks(hideSkipCreditsChipRunnable);
        skipCreditsChipActive = false;
        applySkipChipVisibility(skipIntroChipActive, false);
    }

    private void applySkipChipVisibility(boolean showIntro, boolean showCredits) {
        if (skipIntroBtn != null) skipIntroBtn.setVisibility(showIntro ? View.VISIBLE : View.GONE);
        if (upNextButtonReplacesSkip()) showCredits = false;
        if (skipCreditsBtn != null) skipCreditsBtn.setVisibility(showCredits ? View.VISIBLE : View.GONE);
        if (skipRow != null) {
            skipRow.setVisibility((showIntro || showCredits) ? View.VISIBLE : View.GONE);
            placeSkipRow();
        }
    }

    private void armSkipIntroChip() {
        if (skipIntroPromptOffered) return;
        skipIntroPromptOffered = true;
        skipIntroChipActive = true;
        // Stays up for the whole intro (like Plex); maybeAutoSkip hides it when the intro ends.
        mainHandler.removeCallbacks(hideSkipIntroChipRunnable);
        applySkipChipVisibility(true, skipCreditsChipActive);
        if (skipIntroBtn != null && !isOptionDialogShowing()) {
            skipIntroBtn.requestFocus();
        }
    }

    private void armSkipCreditsChip() {
        if (skipCreditsPromptOffered) return;
        skipCreditsPromptOffered = true;
        skipCreditsChipActive = true;
        mainHandler.removeCallbacks(hideSkipCreditsChipRunnable);
        mainHandler.postDelayed(hideSkipCreditsChipRunnable, SKIP_CHIP_VISIBLE_MS);
        setSkipCountdown(skipCreditsBtn, creditsSkipLabel(), 0);
        applySkipChipVisibility(skipIntroChipActive, true);
        if (skipCreditsBtn != null && !upNextButtonReplacesSkip() && !isOptionDialogShowing() && !skipIntroChipActive) {
            skipCreditsBtn.requestFocus();
        }
    }

    private boolean inIntroRange() {
        if (sptv()) return false; // a channel is a stream: no Skip intro
        if (skippedIntro || introStartMs < 0 || introEndMs <= introStartMs) return false;
        long pos = contentPositionMs();
        return pos >= introStartMs && pos < introEndMs;
    }

    private boolean inCreditsRange() {
        if (sptv()) return false; // ... and no Skip credits
        if (skippedCredits || creditsStartMs < 0) return false;
        if (moreAfterCredits() && contentPositionMs() >= creditsEndMs) return false;
        return contentPositionMs() >= creditsStartMs;
    }

    private boolean trySkipFromRemote() {
        if (inIntroRange()) {
            doSkipIntro();
            return true;
        }
        if (inCreditsRange() && !upNextDismissed) {
            doSkipCredits();
            return true;
        }
        return false;
    }

    private static final long AUTO_SKIP_DELAY_MS = 5000;
    private long introAutoFromMs = -1;
    private long creditsAutoFromMs = -1;

    private void setSkipCountdown(Button btn, int labelRes, long leftMs) {
        if (btn == null) return;
        String base = getString(labelRes);
        btn.setText(leftMs > 0 ? base + " (" + ((leftMs + 999) / 1000) + ")" : base);
    }

    private void maybeAutoSkip() {
        if (player == null) return;
        if (sptv()) {
            if (skipIntroChipActive) dismissSkipIntroChip();
            if (skipCreditsChipActive) dismissSkipCreditsChip();
            return;
        }
        long pos = contentPositionMs();
        boolean introAuto = "auto".equals(skipIntroMode) || autoSkipIntro;
        boolean creditsAuto = "auto".equals(skipCreditsMode) || autoSkipCredits;
        boolean introOff = "off".equals(skipIntroMode);
        boolean creditsOff = "off".equals(skipCreditsMode);
        // Auto: show the Skip button with a short countdown (like the official app), then skip.
        // Counted in playback time, so pausing holds the countdown.
        boolean introAutoNow = introAuto && !skippedIntro && introStartMs >= 0 && introEndMs > introStartMs
            && pos >= introStartMs && pos < introEndMs;
        if (introAutoNow) {
            if (introAutoFromMs < 0 || pos < introAutoFromMs) introAutoFromMs = pos;
            long left = AUTO_SKIP_DELAY_MS - (pos - introAutoFromMs);
            if (left <= 0) {
                introAutoFromMs = -1;
                doSkipIntro();
            } else {
                setSkipCountdown(skipIntroBtn, R.string.player_skip_intro, left);
            }
        } else if (introAutoFromMs >= 0) {
            introAutoFromMs = -1;
            setSkipCountdown(skipIntroBtn, R.string.player_skip_intro, 0);
        }
        boolean creditsAutoNow = creditsAuto && !creditsDetected && !skippedCredits && creditsStartMs >= 0 && pos >= creditsStartMs;
        if (creditsAutoNow) {
            if (creditsAutoFromMs < 0 || pos < creditsAutoFromMs) creditsAutoFromMs = pos;
            long left = AUTO_SKIP_DELAY_MS - (pos - creditsAutoFromMs);
            if (left <= 0) {
                creditsAutoFromMs = -1;
                doSkipCredits();
                return;
            }
            setSkipCountdown(skipCreditsBtn, creditsSkipLabel(), left);
        } else if (creditsAutoFromMs >= 0) {
            creditsAutoFromMs = -1;
            setSkipCountdown(skipCreditsBtn, creditsSkipLabel(), 0);
        }
        boolean inIntro = !introOff && inIntroRange();
        boolean inCredits = !creditsOff && inCreditsRange();
        // Skip intro shows for the whole intro; Skip credits for 10s or until the window ends.
        // Chips live outside chrome so they remain visible with OSD hidden.
        if (inIntro) {
            armSkipIntroChip();
        } else {
            if (skipIntroChipActive) dismissSkipIntroChip();
            skipIntroPromptOffered = false;
        }
        if (inCredits) {
            armSkipCreditsChip();
        } else {
            if (skipCreditsChipActive) dismissSkipCreditsChip();
            skipCreditsPromptOffered = false;
        }
    }

    /**
     * Plex has no credits marker for this one, so the button would only come in the last 30 seconds.
     * In the last ten minutes, look through the end of it once, on an idle thread, for text on a dark
     * picture: from Plex's preview thumbnails, else (a file played as it is, up to 1080p, since a
     * second 4K decoder is more than a stick can give) by decoding the file.
     */
    private long lastBufferAtMs = -60_000L;

    private void maybeFindCredits() {
        if (creditsSearched || creditsStartMs >= 0 || !upNextButton || musicMode || liveStream || sptv() || player == null) return; // a channel shows no Skip credits, so it never pays for the search
        if (!player.isPlaying()) return;
        long pos = contentPositionMs();
        long duration = contentDurationMs();
        if (duration <= 0 || pos < duration / 2 || pos < duration - 10 * 60_000L) return;
        // the search is a second reader of the stream: not while this one is struggling (it asks again a second later)
        if (android.os.SystemClock.elapsedRealtime() - lastBufferAtMs < 20_000L) return;
        androidx.media3.common.VideoSize size = player.getVideoSize();
        if (size.width <= 0) return;
        creditsSearched = true;
        final android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        // decoding the file is a second video decoder and a second download: not on a low-memory stick
        final boolean decode = "directPlay".equalsIgnoreCase(streamMode) && !PlaybackUrls.isTranscodeUrl(currentUrl)
            && size.width <= 1920 && size.height <= 1200 && !(am != null && am.isLowRamDevice());
        final String thumbs = previewThumbTemplate;
        final String url = currentUrl;
        final String asked = ratingKey;
        final Map<String, String> headers = headersWithCookies(url, PlaybackUrls.parseHeaders(headersJson));
        Thread search = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            long found = CreditsDetector.detectFromThumbnails(thumbs, duration, creditsSearchCancel);
            if (found == CreditsDetector.UNREADABLE && decode) {
                found = CreditsDetector.detectFromFile(url, headers, duration, creditsSearchCancel);
            }
            Log.i(TAG, "Credits search: " + found);
            if (found < 0) return;
            final long result = found;
            mainHandler.post(() -> {
                if (finishing || isFinishing() || creditsStartMs >= 0 || !java.util.Objects.equals(asked, ratingKey)) return;
                creditsDetected = true;
                creditsStartMs = result;
            });
        }, "credits-search");
        Log.i(TAG, "No credits marker: searching the end of the file");
        search.start();
    }

    /**
     * The end of a video. While the credits roll there is one small button: the next episode (with
     * the autoplay countdown), or Skip credits on a film. Down on it opens more: the episode's
     * details, or More like this. A finished film shows the More like this posters full screen.
     */
    private void maybeShowUpNext() {
        if (upNextRow == null || nextPill == null) return;
        if (endScreenFinished) return;
        // Music runs straight on to the next track: nothing over the CD.
        if (musicMode || liveStream) {
            upNextRow.setVisibility(View.GONE);
            showNextPill(false);
            return;
        }
        long pos = contentPositionMs();
        long duration = contentDurationMs();
        boolean nearEnd = duration > 0 && pos >= Math.max(0, duration - 30_000);
        boolean inCredits = creditsStartMs >= 0 && pos >= creditsStartMs;
        if (!nearEnd && !inCredits) {
            upNextStripOpen = false;
            upNextDismissed = false;
        }
        boolean hasNext = nextRatingKey != null && !nextRatingKey.isEmpty();
        // Something after the credits: offer to skip to it, and stay out of its way while it plays.
        boolean more = moreAfterCredits();
        boolean sceneAhead = more && inCredits && pos < creditsEndMs && !skippedCredits && !watchCreditsChosen;
        boolean inScene = more && pos >= creditsEndMs;
        boolean upcoming = (nearEnd || (inCredits && !inScene)) && hasNext && !watchCreditsChosen;
        // Safety net for autoplay: the player normally reports "ended" and advances, but a stream that
        // stalls in its last moments (a Plex transcode whose playlist is not closed yet, a file a touch
        // longer than its metadata) never does. At the very end, advance anyway. finishForPlayNext
        // ignores a second call.
        if (upcoming && autoplayNext && !userPaused && duration > 0 && pos >= duration - 1_200) {
            finishForPlayNext();
            return;
        }
        boolean strip = upNextButton && upcoming && upNextStripOpen;
        boolean wasHidden = upNextRow.getVisibility() != View.VISIBLE;
        upNextRow.setVisibility(strip ? View.VISIBLE : View.GONE);
        boolean film = !hasNext && !relatedItems.isEmpty() && inCredits && !inScene && !skippedCredits;
        showNextPill(upNextButton && (upcoming || film || sceneAhead) && !strip && !upNextDismissed && !chromeVisible
            && !isEndScreenVisible() && !isOptionDialogShowing());
        if (!strip) return;
        fillUpNextStrip(pos, duration);
        if (wasHidden) {
            // Keep the strip usable: hide the controls so the D-pad does not open them, focus Play now.
            setChromeVisible(false);
            focusUpNextControls();
        } else if (!isUpNextFocused()) {
            focusUpNextControls();
        }
    }

    /** How much of the wait for the next video is left, 1 at the start of the credits. */
    private float upNextFractionLeft(long pos, long duration) {
        long windowStart = duration - 30_000;
        if (creditsStartMs >= 0) windowStart = Math.min(windowStart, creditsStartMs);
        long window = Math.max(1_000, duration - windowStart);
        return Math.max(0f, Math.min(1f, (duration - pos) / (float) window));
    }

    private void fillUpNextStrip(long pos, long duration) {
        if (upNextKicker != null) upNextKicker.setText(R.string.player_up_next);
        if (upNextLabel != null) {
            upNextLabel.setText(nextTitle.isEmpty() ? getString(R.string.player_up_next) : nextTitle);
        }
        applyUpNextArt();
        if (upNextMeta != null) {
            upNextMeta.setText(nextMeta);
            upNextMeta.setVisibility(nextMeta.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (upNextSummary != null) {
            upNextSummary.setText(nextSummary);
            upNextSummary.setVisibility(nextSummary.isEmpty() ? View.GONE : View.VISIBLE);
        }
        int seconds = duration > pos ? (int) Math.max(1, Math.ceil((duration - pos) / 1000.0)) : 0;
        boolean counting = autoplayNext && seconds > 0;
        // The ring sits on the still; with no still, the line of text counts down instead.
        boolean ring = counting && upNextRing != null && isUpNextArtVisible();
        if (upNextRing != null) {
            upNextRing.setVisibility(ring ? View.VISIBLE : View.GONE);
            if (ring) upNextRing.setCountdown(upNextFractionLeft(pos, duration), seconds);
        }
        if (upNextCountdown != null) {
            upNextCountdown.setVisibility(counting && !ring ? View.VISIBLE : View.GONE);
            if (counting && !ring) upNextCountdown.setText(getString(R.string.player_up_next_in, seconds));
        }
        if (upNextCreditsBtn != null) upNextCreditsBtn.setOnClickListener(v -> dismissUpNextWatchCredits());
        if (upNextPlayBtn != null) upNextPlayBtn.setOnClickListener(v -> finishForPlayNextPressed());
    }

    private void showNextPill(boolean show) {
        if (nextPill == null) return;
        if (!show) {
            if (nextPill.getVisibility() != View.VISIBLE) return;
            boolean had = nextPill.hasFocus();
            nextPill.setVisibility(View.GONE);
            View root = findViewById(R.id.player_root);
            if (had && root != null && !chromeVisible) root.requestFocus();
            return;
        }
        long pos = contentPositionMs();
        long duration = contentDurationMs();
        boolean hasNext = nextRatingKey != null && !nextRatingKey.isEmpty();
        // The automatic credits skip counts down on the button too.
        long autoLeft = creditsAutoFromMs >= 0 ? Math.max(0, AUTO_SKIP_DELAY_MS - (pos - creditsAutoFromMs)) : -1;
        boolean scene = moreAfterCredits() && !skippedCredits && pos >= creditsStartMs && pos < creditsEndMs;
        boolean counting = scene ? autoLeft >= 0 : hasNext && (autoplayNext || autoLeft >= 0);
        String title;
        String sub = "";
        if (scene) {
            title = getString(R.string.player_skip_to_scene);
            if (autoLeft >= 0) title += " (" + ((autoLeft + 999) / 1000) + ")";
            sub = getString(R.string.player_more_after_credits);
        } else if (hasNext) {
            java.util.regex.Matcher code = java.util.regex.Pattern.compile("^S\\d+ \u00b7 E\\d+").matcher(nextMeta);
            title = code.find() ? getString(R.string.player_next_code, code.group()) : getString(R.string.player_up_next);
            sub = nextTitle;
            if (counting) {
                long left = autoLeft >= 0 ? autoLeft : Math.max(0, duration - pos);
                int seconds = (int) Math.max(1, Math.ceil(left / 1000.0));
                String wait = seconds < 60 ? seconds + "s" : String.format(java.util.Locale.US, "%d:%02d", seconds / 60, seconds % 60);
                String in = getString(R.string.player_next_in, wait);
                sub = sub.isEmpty() ? in : sub + " \u00b7 " + in;
            }
        } else {
            title = getString(R.string.player_skip_credits);
            if (autoLeft >= 0) title += " (" + ((autoLeft + 999) / 1000) + ")";
        }
        nextPillTitle.setText(title);
        nextPillSub.setText(sub);
        nextPillSub.setVisibility(sub.isEmpty() ? View.GONE : View.VISIBLE);
        nextPillBar.setVisibility(counting ? View.VISIBLE : View.INVISIBLE);
        if (counting) {
            nextPillBar.setPivotX(0f);
            nextPillBar.setScaleX(autoLeft >= 0 ? autoLeft / (float) AUTO_SKIP_DELAY_MS : upNextFractionLeft(pos, duration));
        }
        nextPillMoreText.setText(hasNext ? R.string.player_more : R.string.player_more_like_this);
        View more = findViewById(R.id.player_next_pill_more);
        if (more != null) more.setVisibility(hasNext || !relatedItems.isEmpty() ? View.VISIBLE : View.GONE);
        boolean appearing = nextPill.getVisibility() != View.VISIBLE;
        nextPill.setVisibility(View.VISIBLE);
        if (appearing || !nextPill.hasFocus()) nextPill.requestFocus();
    }

    private void pressUpNextPill() {
        if (moreAfterCredits() && !skippedCredits && contentPositionMs() < creditsEndMs) doSkipCredits();
        else if (nextRatingKey != null && !nextRatingKey.isEmpty()) finishForPlayNextPressed();
        else doSkipCredits();
    }

    private void openUpNextStrip() {
        if (nextRatingKey != null && !nextRatingKey.isEmpty()) {
            upNextStripOpen = true;
            maybeShowUpNext();
        } else if (!relatedItems.isEmpty()) {
            showEndScreen(false);
        }
    }

    private void closeUpNextStrip() {
        upNextStripOpen = false;
        if (upNextRow != null) upNextRow.setVisibility(View.GONE);
        maybeShowUpNext();
    }

    private void dismissUpNextPill() {
        upNextDismissed = true;
        showNextPill(false);
    }

    /** The button stands in for the Skip credits chip whenever it has something to offer. */
    private boolean upNextButtonReplacesSkip() {
        if (!upNextButton || musicMode || liveStream) return false;
        return (nextRatingKey != null && !nextRatingKey.isEmpty()) || !relatedItems.isEmpty();
    }

    private boolean endScreenWanted() {
        return upNextButton && !musicMode && !liveStream && !relatedItems.isEmpty()
            && (nextRatingKey == null || nextRatingKey.isEmpty()) && endRow != null;
    }

    private boolean isEndScreenVisible() {
        return endScreen != null && endScreen.getVisibility() == View.VISIBLE;
    }

    private void showEndScreen(boolean finished) {
        if (endScreen == null || endRow == null || relatedItems.isEmpty()) return;
        boolean built = isEndScreenVisible();
        endScreenFinished = finished;
        if (finished && player != null) player.setPlayWhenReady(false);
        if (built) return;
        setChromeVisible(false);
        showNextPill(false);
        if (upNextRow != null) upNextRow.setVisibility(View.GONE);
        endRow.removeAllViews();
        float dp = getResources().getDisplayMetrics().density;
        for (OptionItem item : relatedItems) endRow.addView(endPoster(item, dp));
        endScreen.setVisibility(View.VISIBLE);
        if (endRow.getChildCount() > 0) endRow.getChildAt(0).requestFocus();
    }

    private View endPoster(OptionItem item, float dp) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setFocusable(true);
        card.setClickable(true);
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams((int) (136 * dp), ViewGroup.LayoutParams.WRAP_CONTENT);
        at.setMarginEnd((int) (14 * dp));
        card.setLayoutParams(at);
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        // Settings > Appearance: the same corners and focus ring as the posters on Home.
        final float corner = NativeHomeView.radiusPx(this);
        art.setBackgroundColor(0x22FFFFFF);
        art.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), corner);
            }
        });
        art.setClipToOutline(true);
        android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
        ring.setColor(0);
        ring.setCornerRadius(corner);
        ring.setStroke(Math.max(2, Math.round(3 * dp * NativeHomeView.ringScale)),
            NativeHomeView.ringColor != 0 ? NativeHomeView.ringColor : 0xFFF5F5F5);
        android.graphics.drawable.StateListDrawable focus = new android.graphics.drawable.StateListDrawable();
        focus.addState(new int[] { android.R.attr.state_focused }, ring);
        art.setForeground(focus);
        art.setDuplicateParentStateEnabled(true);
        card.addView(art, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (200 * dp)));
        TextView name = new TextView(this);
        name.setText(item.label);
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(13);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(0, (int) (8 * dp), 0, 0);
        card.addView(name);
        card.setOnClickListener(v -> playRelatedItem(item.id));
        String url = relatedThumbs.get(item.id);
        if (url != null && !url.trim().isEmpty()) {
            final String fetchUrl = url.trim();
            final Map<String, String> headers = headersForImageUrl(fetchUrl);
            try {
                logoExecutor.execute(() -> {
                    Bitmap bitmap = downloadLogoBitmap(fetchUrl, headers);
                    mainHandler.post(() -> {
                        if (!isFinishing() && bitmap != null) art.setImageBitmap(bitmap);
                    });
                });
            } catch (Exception e) {
                Log.w(TAG, "Poster load skipped", e);
            }
        }
        return card;
    }

    private void hideEndScreen() {
        endScreenFinished = false;
        if (endScreen != null) endScreen.setVisibility(View.GONE);
    }

    /** Back on the poster screen: leave a finished video, or go back to the credits still playing. */
    private void closeEndScreen() {
        if (endScreenFinished) {
            finishWithResult(true, false);
            return;
        }
        hideEndScreen();
        maybeShowUpNext();
    }

    private boolean isUpNextVisible() {
        return upNextRow != null && upNextRow.getVisibility() == View.VISIBLE;
    }

    private boolean isUpNextFocused() {
        View focus = getCurrentFocus();
        return focus != null && (focus == upNextPlayBtn || focus == upNextCreditsBtn);
    }

    private void focusUpNextControls() {
        if (!isUpNextVisible()) return;
        if (upNextPlayBtn != null && upNextPlayBtn.getVisibility() == View.VISIBLE) {
            upNextPlayBtn.requestFocus();
            return;
        }
        if (upNextCreditsBtn != null && upNextCreditsBtn.getVisibility() == View.VISIBLE) {
            upNextCreditsBtn.requestFocus();
        }
    }

    /** Set when a native launch's "More like this" pick closes this player: the title to start next. */
    private String relatedChainKey = null;

    private void playRelatedItem(String ratingKey) {
        if (ratingKey == null || ratingKey.isEmpty()) return;
        // A native launch has no page listening: this activity starts the picked title itself, like the next episode.
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_NATIVE_LAUNCH, false)) {
            relatedChainKey = ratingKey;
            finishWithResult(false, false); // not "ended": leaving mid-title must not mark it watched
            return;
        }
        EventData data = new EventData();
        data.put("ratingKey", ratingKey);
        PlayerBridge.get().emit("playRelated", data);
        finishWithResult(true, false);
    }

    private void dismissUpNextWatchCredits() {
        watchCreditsChosen = true;
        upNextStripOpen = false;
        autoplayNext = false;
        if (upNextRow != null) upNextRow.setVisibility(View.GONE);
        maybeShowUpNext();
    }

    private void maybeSleepTimer() {
        if (sleepAtCredits && inCreditsRange()) {
            clearSleepPrefs();
            if (player != null) player.pause();
            toast(getString(R.string.player_sleep_fired));
            finishWithResult(true, false);
            return;
        }
        if (sleepEndOfEpisode) return;
        if (sleepUntilElapsedRealtime <= 0) return;
        if (SystemClock.elapsedRealtime() >= sleepUntilElapsedRealtime) {
            clearSleepPrefs();
            if (player != null) player.pause();
            toast(getString(R.string.player_sleep_fired));
            finishWithResult(false, false);
        }
    }

    /** After N more: remaining=1 allows one play-next, then stops when that episode ends. */
    private boolean shouldStopForSleepEpisodes() {
        if (!sleepEpisodeLimit) return false;
        if (sleepEpisodesRemaining <= 0) return true;
        sleepEpisodesRemaining -= 1;
        return false;
    }

    private void updateProgressUi() {
        if (player == null) return;
        reconcileTranscodeOrigin();
        updateBufferedProgress();
        if (scrubTargetMs >= 0) {
            long playerPos = Math.max(0, timelineOriginMs + Math.max(0, player.getCurrentPosition()));
            boolean caughtUp = Math.abs(playerPos - scrubTargetMs) < 1500;
            boolean holding = android.os.SystemClock.elapsedRealtime() < scrubHoldUntilMs;
            if (seekHoldDirection != 0 || (!caughtUp && holding)) {
                long duration = contentDurationMs();
                if (duration > 0 && seekBar != null) {
                    seekBar.setProgress((int) Math.min(1000, Math.max(0, (scrubTargetMs * 1000L) / duration)));
                }
                if (timeView != null || remainingView != null || endsAtView != null) {
                    setTimeLabels(scrubTargetMs, Math.max(0, duration));
                }
                return;
            }
            scrubTargetMs = -1;
            seekingUi = false;
        } else if (seekingUi) {
            return;
        }
        long pos = contentPositionMs();
        long duration = contentDurationMs();
        if (duration > 0) {
            int progress = (int) Math.min(1000, Math.max(0, (pos * 1000L) / duration));
            seekBar.setProgress(progress);
        }
        setTimeLabels(pos, Math.max(0, duration));
        updatePlayPauseLabel();
    }

    /** Lighter band on the seek bar: how far ahead of the playhead the player has buffered. */
    private void updateBufferedProgress() {
        if (player == null || seekBar == null) return;
        long duration = contentDurationMs();
        if (duration <= 0) {
            seekBar.setSecondaryProgress(0);
            return;
        }
        long buffered = Math.max(0, timelineOriginMs + Math.max(0, player.getBufferedPosition()));
        seekBar.setSecondaryProgress((int) Math.min(1000, Math.max(0, (buffered * 1000L) / duration)));
        if (bufferLabelView == null) return;
        long position = Math.max(0, timelineOriginMs + Math.max(0, player.getCurrentPosition()));
        long aheadSec = Math.max(0, buffered - position) / 1000;
        boolean show = showInfoChips && !musicMode && aheadSec >= 1 && buffered < duration - 1000;
        if (!show) {
            bufferLabelView.setVisibility(View.GONE);
            return;
        }
        String ahead = aheadSec >= 60
            ? String.format(Locale.US, "%dm %02ds", aheadSec / 60, aheadSec % 60)
            : aheadSec + "s";
        bufferLabelView.setText(getString(R.string.player_buffered_ahead, ahead));
        bufferLabelView.setVisibility(View.VISIBLE);
    }

    private void updatePlayPauseLabel() {
        if (playPauseBtn == null || player == null) return;
        // Show Pause whenever we intend to play (incl. buffering), not only when frames advance.
        boolean playing = player.getPlayWhenReady() && !userPaused;
        playPauseBtn.setImageResource(playing ? R.drawable.ic_player_pause : R.drawable.ic_player_play);
        playPauseBtn.setContentDescription(getString(playing ? R.string.player_pause : R.string.player_play));
    }

    /** "Where was I?": what played, and where the remote was last used in it. */
    private String notedKey = "";
    private long notedAt, usedAt, usedPositionMs;
    private static boolean nextIsAwake = false;

    private void notePlayback(boolean now) {
        if (player == null || musicMode || liveStream || ratingKey == null || ratingKey.isEmpty()) return;
        long duration = contentDurationMs();
        if (duration < 4 * 60_000L) return; // trailers and pre-rolls
        long pos = contentPositionMs();
        if (!ratingKey.equals(notedKey)) {
            if (!player.isPlaying()) return;
            notedKey = ratingKey;
            notedAt = 0;
            // one they started themselves counts as used; one that autoplayed on does not
            boolean theirs = autoplayStreak == 0 || nextIsAwake;
            nextIsAwake = false;
            usedAt = theirs ? System.currentTimeMillis() : 0;
            usedPositionMs = theirs ? pos : 0;
        } else if (!now && android.os.SystemClock.elapsedRealtime() - notedAt < 15_000) {
            return;
        }
        notedAt = android.os.SystemClock.elapsedRealtime();
        java.util.regex.Matcher code = java.util.regex.Pattern.compile("^S\\d+ \u00b7 E\\d+").matcher(metaText);
        com.servermanagerportal.mediaplayer.data.PlayLog.INSTANCE.save(
            new com.servermanagerportal.mediaplayer.data.AppPrefs(this),
            new com.servermanagerportal.mediaplayer.data.PlayLog.Entry(ratingKey, sessionServerId(),
                subtitleText, titleText, code.find() ? code.group() : "", pos, System.currentTimeMillis(), usedAt, usedPositionMs),
            System.currentTimeMillis());
    }

    private void noteRemoteUse(KeyEvent event) {
        int code = event.getKeyCode();
        // Not Back (that is how a video left running gets closed next morning), and only while it is playing.
        if (event.getAction() != KeyEvent.ACTION_DOWN || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) return;
        if (player == null || !player.isPlaying() || !ratingKey.equals(notedKey)) return;
        usedAt = System.currentTimeMillis();
        usedPositionMs = contentPositionMs();
    }

    private void emitProgress(String state) {
        boolean seekBuffer = "buffering".equals(state)
            && (seekingUi || android.os.SystemClock.elapsedRealtime() - lastSeekAtMs < 4_000);
        // Closing: finishWithResult sends the one "stopped" ping itself (with the final position); a second one here doubled it.
        boolean closingStop = finishing && "stopped".equals(state);
        if (!seekBuffer && !closingStop) pingPlexTimeline(state);
        if (sptv() || player == null) return;
        EventData data = new EventData();
        data.put("state", state);
        data.put("positionMs", contentPositionMs());
        long duration = contentDurationMs();
        data.put("durationMs", Math.max(0, duration));
        data.put("ratingKey", ratingKey);
        PlayerBridge.get().emit("progress", data);
        maybeUpdateWatchNext(state);
    }

    private void applyWatchNextJson(@Nullable JSONObject json) {
        lastWatchNextAtMs = 0;
        lastWatchNextPosMs = -1;
        watchNextRemoved = false;
        if (json == null) {
            watchNextEntry = null;
            return;
        }
        WatchNext.Entry entry = new WatchNext.Entry();
        entry.ratingKey = ratingKey == null ? "" : ratingKey;
        entry.serverId = json.optString("serverId", "").trim();
        entry.episode = "episode".equals(json.optString("type", ""));
        entry.title = json.optString("title", "").trim();
        entry.episodeTitle = json.optString("episodeTitle", "").trim();
        entry.seasonNumber = json.optInt("seasonNumber", 0);
        entry.episodeNumber = json.optInt("episodeNumber", 0);
        entry.artUrl = json.optString("artUrl", "").trim();
        JSONObject headers = json.optJSONObject("artHeaders");
        if (headers != null) {
            Map<String, String> map = new HashMap<>();
            Iterator<String> keys = headers.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                map.put(key, headers.optString(key, ""));
            }
            entry.artHeaders = map;
        }
        watchNextEntry = entry.title.isEmpty() || entry.ratingKey.isEmpty() ? null : entry;
    }

    /**
     * Keep the TV home "Continue Watching" row in step: write on pause / stop and
     * once a minute while playing; drop the title once it counts as watched (90%,
     * the same line Plex uses).
     */
    private void maybeUpdateWatchNext(String state) {
        WatchNext.Entry entry = watchNextEntry;
        if (entry == null || musicMode || player == null) return;
        long duration = contentDurationMs();
        if (duration <= 0) return;
        long position = contentPositionMs();
        if (playbackEnded || position >= duration * 9 / 10) {
            if (!watchNextRemoved) {
                watchNextRemoved = true;
                WatchNext.remove(this, entry.serverId, entry.ratingKey);
            }
            return;
        }
        if (position < 30_000) return;
        boolean settled = "paused".equals(state) || "stopped".equals(state);
        long now = android.os.SystemClock.elapsedRealtime();
        // The 1s tick re-sends "paused" while paused. Only write when the spot moved.
        if (Math.abs(position - lastWatchNextPosMs) < 5_000) return;
        if (!settled && lastWatchNextAtMs > 0 && now - lastWatchNextAtMs < 60_000) return;
        lastWatchNextAtMs = now;
        lastWatchNextPosMs = position;
        watchNextRemoved = false;
        entry.positionMs = position;
        entry.durationMs = duration;
        WatchNext.publish(this, entry);
    }

    private void absorbTimelineFromUrl(String url) {
        timelineReporter.absorbFromUrl(url);
    }

    private boolean shouldMarkWatched(long positionMs, boolean ended) {
        if (ended || playbackEnded) return true;
        long durationMs = 0L;
        try {
            durationMs = contentDurationMs();
        } catch (Throwable ignored) {
            durationMs = Math.max(0L, durationHintMs);
        }
        return PlexTimelineReporter.isWatchedPosition(positionMs, durationMs, firstCreditsStartMs >= 0 ? firstCreditsStartMs : creditsStartMs);
    }

    /** Routine pings replace the one still waiting; stop / scrobble drop it and always go. */
    private static void queueTimelinePing(Runnable ping, boolean routine) {
        if (!routine) {
            PENDING_ROUTINE_PING.set(null);
            TIMELINE_EXECUTOR.execute(ping);
            return;
        }
        if (PENDING_ROUTINE_PING.getAndSet(ping) != null) return;
        TIMELINE_EXECUTOR.execute(() -> {
            Runnable latest = PENDING_ROUTINE_PING.getAndSet(null);
            if (latest != null) latest.run();
        });
    }

    /**
     * PMS marks a title watched by itself once a timeline it accepted passes its threshold
     * (90% or the credits, the same rule as {@link #shouldMarkWatched}). Scrobbling on top
     * of that counted every finished episode as two or three plays.
     */
    private boolean serverMarkedWatched() {
        long durationMs;
        try {
            durationMs = contentDurationMs();
        } catch (Throwable ignored) {
            durationMs = Math.max(0L, durationHintMs);
        }
        long confirmed = timelineReporter.confirmedPositionMs();
        return confirmed >= 0L && PlexTimelineReporter.isWatchedPosition(confirmed, durationMs, firstCreditsStartMs >= 0 ? firstCreditsStartMs : creditsStartMs);
    }

    /** True when the scrobble was queued. */
    private boolean scrobbleWatched() {
        if (sptv()) return false;
        absorbTimelineFromUrl(currentUrl);
        try {
            final String pingUrl = timelineReporter.buildScrobbleUrl(ratingKey);
            if (pingUrl == null) return false;
            queueTimelinePing(() -> timelineReporter.httpPing(pingUrl, null, "GET"), false);
            return true;
        } catch (Throwable e) {
            Log.w(TAG, "Plex scrobble skipped", e);
            return false;
        }
    }

    private void pingPlexTimeline(String rawState) {
        pingPlexTimeline(rawState, -1L);
    }

    private void pingPlexTimeline(String rawState, long positionOverrideMs) {
        if (sptv()) return; // SPTV never tells Plex what is playing
        String state = PlexTimelineReporter.normalizeState(rawState);
        if (serverTerminated && !"stopped".equals(state)) return;
        if (!timelineReporter.shouldPing(state, SystemClock.elapsedRealtime())) return;
        absorbTimelineFromUrl(currentUrl);
        if (ratingKey == null || ratingKey.trim().isEmpty()) return;
        long positionMs = 0L;
        long durationMs = Math.max(0L, durationHintMs);
        if (player != null) {
            try {
                positionMs = Math.max(0L, contentPositionMs());
                durationMs = Math.max(durationMs, contentDurationMs());
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
        if (positionOverrideMs >= 0L) positionMs = positionOverrideMs;
        final String pingState = state;
        final boolean routine = !"stopped".equals(state);
        final long pingPosition = positionMs;
        final long pingDuration = durationMs;
        if (timelineReporter.hasPmsCredentials()) {
            final String pingUrl = timelineReporter.buildPmsTimelineUrl(
                ratingKey, pingState, pingPosition, pingDuration, musicMode, audioStreamId, subtitleStreamId);
            if (pingUrl != null) {
                queueTimelinePing(() -> {
                    boolean ok = timelineReporter.httpPing(pingUrl, null, "GET");
                    if (ok && routine) timelineReporter.notePositionConfirmed(pingPosition);
                }, routine);
                return;
            }
        }
        final String portalUrl = PlexTimelineReporter.buildPortalTimelineUrl(currentUrl);
        if (portalUrl == null) return;
        final String body = timelineReporter.buildPortalTimelineBody(
            ratingKey, pingState, pingPosition, pingDuration, audioStreamId, subtitleStreamId);
        if (body == null) return;
        queueTimelinePing(() -> timelineReporter.httpPing(portalUrl, body, "POST"), routine);
    }

    private void toggleChrome() {
        setChromeVisible(!chromeVisible);
        if (chromeVisible) bumpChrome();
    }

    private void setChromeVisible(boolean visible) {
        // Nothing may pull the controls (and focus) up from under the session-ended box.
        if (visible && serverTerminated) return;
        boolean wasHidden = chrome == null || chrome.getVisibility() != View.VISIBLE;
        // A menu blocks focus on the controls while it is open. If one ever closed without
        // undoing that, the cog and seek bar could not be reached again: undo it whenever the
        // controls show with no menu up.
        if (visible && !isOptionDialogShowing()) setChromeSubtreeFocusable(true);
        chromeVisible = visible;
        if (visible && nextPill != null) nextPill.setVisibility(View.GONE); // the controls sit where it is
        placeSkipRow();
        int vis = visible ? View.VISIBLE : View.GONE;
        if (chrome != null) chrome.setVisibility(vis);
        // The cast strip is opened on demand: it never comes back with the controls by itself.
        if (!visible && castPanel != null) {
            castPanel.setVisibility(View.GONE);
            placeSkipRow();
        }
        if (topBar != null) topBar.setVisibility(vis);
        if (topFade != null) topFade.setVisibility(vis);
        View topEnd = findViewById(R.id.player_top_end);
        if (topEnd != null) topEnd.setVisibility(vis);
        setClockVisible(visible);
        if (visible && wasHidden && playPauseBtn != null && seekHoldDirection == 0) {
            // Up-next owns the remote while visible — do not steal focus to Play/Pause.
            // A seek-hold must keep the key, or the repeat is eaten as focus movement.
            if (!isUpNextVisible()) playPauseBtn.requestFocus();
        } else if (!visible && !isOptionDialogShowing() && seekHoldDirection == 0) {
            // Same hold guard as show: hiding chrome mid-scrub must not CANCEL the SeekBar key.
            if (isUpNextVisible()) {
                focusUpNextControls();
            } else if (!focusSkipChipIfVisible()) {
                View root = findViewById(R.id.player_root);
                if (root != null) root.requestFocus();
            }
        }
    }

    private void setBufferingVisible(boolean visible) {
        if (bufferingView != null) {
            bufferingView.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void showError(String message) {
        if (errorView == null) return;
        hideBurnInProgress();
        errorView.setText(message);
        errorView.setVisibility(View.VISIBLE);
        // the message and the player's controls must be seen
        if (queueView != null) queueView.setVisibility(View.GONE);
        setBufferingVisible(false);
        setChromeVisible(true);
        // No close button any more (Back closes the player); keep the remote on the controls.
        if (playPauseBtn != null) playPauseBtn.requestFocus();
    }

    /**
     * The server ended the session (e.g. "stop playback paused for X", or an admin Stop):
     * halt the player and show Plex's reason, the way the official apps do. OK closes.
     */
    private void onServerTerminated(String text) {
        if (serverTerminated || isFinishing()) return;
        serverTerminated = true;
        if (player != null) {
            try {
                player.setPlayWhenReady(false);
                player.stop();
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
        String message = text == null || text.trim().isEmpty()
            ? getString(R.string.player_session_ended_default)
            : text.trim();
        View scrim = findViewById(R.id.player_ended_scrim);
        if (scrim == null) {
            showError(message);
            return;
        }
        if (isOptionDialogShowing()) hideOptionSheet();
        hideError();
        setBufferingVisible(false);
        mainHandler.removeCallbacks(hideChromeRunnable);
        setChromeVisible(false);
        TextView messageView = findViewById(R.id.player_ended_message);
        if (messageView != null) messageView.setText(message);
        ImageView icon = findViewById(R.id.player_ended_icon);
        if (icon != null) {
            android.util.TypedValue accentValue = new android.util.TypedValue();
            int accent = getTheme().resolveAttribute(R.attr.playerAccent, accentValue, true)
                ? accentValue.data : 0xFFFFFFFF;
            android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
            ring.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            ring.setColor((accent & 0x00FFFFFF) | 0x29000000);
            icon.setBackground(ring);
            icon.setColorFilter(accent | 0xFF000000);
        }
        if (queueView != null) queueView.setVisibility(View.GONE);
        scrim.setAlpha(0f);
        scrim.setVisibility(View.VISIBLE);
        scrim.animate().alpha(1f).setDuration(180).start();
        View ok = findViewById(R.id.player_ended_ok);
        if (ok != null) {
            ok.setOnClickListener(v -> finishWithResult(false, false));
            ok.requestFocus();
        }
    }

    private boolean isEndedBoxShowing() {
        View scrim = findViewById(R.id.player_ended_scrim);
        return scrim != null && scrim.getVisibility() == View.VISIBLE;
    }

    private void hideError() {
        if (errorView != null) errorView.setVisibility(View.GONE);
        if (queueView != null && !isEndedBoxShowing()) queueView.setVisibility(View.VISIBLE);
    }

    private Map<String, String> headersWithCookies(String url, Map<String, String> incoming) {
        Map<String, String> headers = incoming == null ? new HashMap<>() : new HashMap<>(incoming);
        if (!headers.containsKey("User-Agent")) {
            headers.put("User-Agent", USER_AGENT);
        }
        if (!headers.containsKey("Accept-Encoding")) {
            headers.put("Accept-Encoding", "identity");
        }
        try {
            String cookie = null /* no WebView cookie jar */;
            if (cookie != null && !cookie.isEmpty()) {
                headers.put("Cookie", cookie);
            }
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        return headers;
    }

    private void bumpChrome() {
        if (inPictureInPicture()) return;
        setChromeVisible(true);
        mainHandler.removeCallbacks(hideChromeRunnable);
        mainHandler.postDelayed(hideChromeRunnable, controlsTimeoutMs);
    }

    private void restoreAvPrefs() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        videoZoom = prefs.getFloat("videoZoom", videoZoom);
        videoFill = prefs.getBoolean("videoFill", videoFill);
        audioDelayMs = prefs.getInt("audioDelayMs", audioDelayMs);
        repeatMode = prefs.getInt("repeatMode", repeatMode);
        if (ratingKey == null || ratingKey.isEmpty()) return;
        String key = prefsKey();
        if (prefs.contains(key + ":delay")) {
            audioDelayMs = Math.max(0, Math.min(1000, prefs.getInt(key + ":delay", audioDelayMs)));
        }
        // Audio and subtitles come from the session: the title page sends its pick, and the
        // app already remembers in-player changes per title (writeAvChoiceFromTracks). Matching
        // a saved language here overrode that pick every time, so a page choice was ignored
        // and a title stuck on whatever was saved (the first track, after an earlier bug).
    }

    private void saveAvPrefs() {
        if (ratingKey == null || ratingKey.isEmpty()) return;
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String key = prefsKey();
        prefs.edit()
            .putString(key + ":audio", audioStreamId == null ? "" : audioStreamId)
            .putString(key + ":sub", subtitleStreamId == null ? "" : subtitleStreamId)
            .putString(key + ":audioLang", TrackRules.trackLangKey(labelFor(audioTracks, audioStreamId)))
            .putString(key + ":subLang", subtitleStreamId == null || subtitleStreamId.isEmpty()
                ? "off"
                : TrackRules.trackLangKey(labelFor(subtitles, subtitleStreamId)))
            .putInt(key + ":delay", audioDelayMs)
            .apply();
    }

    private void persistSleepPrefs() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putLong("sleepUntil", sleepUntilElapsedRealtime)
            .putBoolean("sleepEndOfEpisode", sleepEndOfEpisode)
            .putInt("sleepEpisodesRemaining", sleepEpisodesRemaining)
            .putBoolean("sleepEpisodeLimit", sleepEpisodeLimit)
            .putBoolean("sleepAtCredits", sleepAtCredits)
            .apply();
    }

    private void restoreSleepPrefs() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        sleepUntilElapsedRealtime = prefs.getLong("sleepUntil", 0);
        if (sleepUntilElapsedRealtime > 0 && SystemClock.elapsedRealtime() >= sleepUntilElapsedRealtime) {
            sleepUntilElapsedRealtime = 0;
        }
        sleepEndOfEpisode = prefs.getBoolean("sleepEndOfEpisode", false);
        sleepEpisodesRemaining = prefs.getInt("sleepEpisodesRemaining", 0);
        sleepEpisodeLimit = prefs.getBoolean("sleepEpisodeLimit", false);
        sleepAtCredits = prefs.getBoolean("sleepAtCredits", false);
    }

    private void clearSleepPrefs() {
        sleepUntilElapsedRealtime = 0;
        sleepEndOfEpisode = false;
        sleepEpisodesRemaining = 0;
        sleepEpisodeLimit = false;
        sleepAtCredits = false;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .remove("sleepUntil")
            .remove("sleepEndOfEpisode")
            .remove("sleepEpisodesRemaining")
            .remove("sleepEpisodeLimit")
            .remove("sleepAtCredits")
            .apply();
    }

    private void flashModeChip() {
        updateModeChip();
    }

    /**
     * Ask PMS what this HLS session transcodes (GET /transcode/sessions, JSON), then show it on
     * the badge: "Transcoding video, audio, subs", or "Direct Stream" when everything is copied.
     * A session can take a moment to appear, so it retries a few times.
     */
    private void refreshTranscodeDetail() {
        final String url = currentUrl;
        if (!PlaybackUrls.isTranscodeUrl(url) || url.equals(transcodeDetailUrl)) return;
        transcodeDetailUrl = url;
        transcodeDetail = "";
        final int gen = ++transcodeDetailGen;
        final Uri parsed;
        try {
            parsed = Uri.parse(url);
        } catch (RuntimeException ignored) {
            return;
        }
        final String token = firstNonEmpty(parsed.getQueryParameter("X-Plex-Token"), parsed.getQueryParameter("access_token"));
        final String session = firstNonEmpty(parsed.getQueryParameter("session"), parsed.getQueryParameter("X-Plex-Session-Identifier"));
        if (token.isEmpty() || session.isEmpty() || parsed.getScheme() == null || parsed.getAuthority() == null) return;
        final String sessionsUrl = parsed.getScheme() + "://" + parsed.getAuthority()
            + "/transcode/sessions?X-Plex-Token=" + Uri.encode(token);
        fetchTranscodeDetail(sessionsUrl, session, gen, 0);
    }

    private void fetchTranscodeDetail(String sessionsUrl, String session, int gen, int attempt) {
        TIMELINE_EXECUTOR.execute(() -> {
            String label = null;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(sessionsUrl).openConnection();
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(4000);
                conn.setRequestProperty("Accept", "application/json");
                InputStream in = conn.getInputStream();
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                label = transcodeDetailLabel(new JSONObject(out.toString("UTF-8")), session);
            } catch (Exception ignored) { SpLog.swallowed(ignored); } finally {
                if (conn != null) conn.disconnect();
            }
            final String found = label;
            mainHandler.post(() -> {
                if (gen != transcodeDetailGen) return;
                if (found != null) {
                    transcodeDetail = found;
                    updateModeChip();
                } else if (attempt < 4) {
                    mainHandler.postDelayed(() -> {
                        if (gen == transcodeDetailGen) fetchTranscodeDetail(sessionsUrl, session, gen, attempt + 1);
                    }, 2500);
                }
            });
        });
    }

    /** Badge text for our session in a /transcode/sessions response, or null when it is not listed yet. */
    @Nullable
    private String transcodeDetailLabel(JSONObject root, String session) {
        JSONObject container = root.optJSONObject("MediaContainer");
        JSONArray rows = container == null ? null : container.optJSONArray("TranscodeSession");
        if (rows == null) return null;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String key = row.optString("key", "");
            if (!key.endsWith("/" + session) && !key.equals(session)) continue;
            List<String> parts = new ArrayList<>();
            if ("transcode".equalsIgnoreCase(row.optString("videoDecision", ""))) parts.add(getString(R.string.player_transcode_video));
            if ("transcode".equalsIgnoreCase(row.optString("audioDecision", ""))) parts.add(getString(R.string.player_transcode_audio));
            String subs = row.optString("subtitleDecision", "");
            if ("burn".equalsIgnoreCase(subs) || "transcode".equalsIgnoreCase(subs)) parts.add(getString(R.string.player_transcode_subs));
            if (parts.isEmpty()) return getString(R.string.player_direct_stream);
            return getString(R.string.player_transcoding_parts, TextUtils.join(", ", parts));
        }
        return null;
    }

    private static String firstNonEmpty(@Nullable String a, @Nullable String b) {
        if (a != null && !a.trim().isEmpty()) return a.trim();
        if (b != null && !b.trim().isEmpty()) return b.trim();
        return "";
    }

    /** Persistent OSD badge: Direct Play / Direct Stream / Transcode (+ quality). */
    private void updateModeChip() {
        if (modeChipView == null) return;
        refreshTranscodeDetail();
        if (musicMode) {
            modeChipView.setVisibility(View.GONE);
            updateResolutionChip();
            updateCodecChips();
            updateSubtitleChip();
            return;
        }
        String label = playbackModeLabel();
        if (label == null || label.trim().isEmpty()) {
            modeChipView.setVisibility(View.GONE);
            updateResolutionChip();
            updateCodecChips();
            updateSubtitleChip();
            return;
        }
        String quality = currentQualityLabel();
        // Keep the pill short on the transport row — mode only; quality lives in Settings.
        modeChipView.setText(label);
        modeChipView.setVisibility(View.VISIBLE);
        modeChipView.setContentDescription(quality.isEmpty() ? label : (label + " · " + quality));
        updateResolutionChip();
        updateCodecChips();
        updateSubtitleChip();
    }

    /** Badge beside the delivery mode: resolution of the video actually playing (4K, 1080p, …). */
    private void updateResolutionChip() {
        if (resolutionChipView == null) return;
        String label = musicMode || player == null ? "" : resolutionLabel(player.getVideoSize());
        boolean modeShown = modeChipView != null && modeChipView.getVisibility() == View.VISIBLE;
        if (label.isEmpty()) {
            resolutionChipView.setVisibility(View.GONE);
            return;
        }
        resolutionChipView.setText(label);
        resolutionChipView.setVisibility(View.VISIBLE);
        setChipStartMargin(resolutionChipView, modeShown);
    }

    /** Badges after resolution: the video and audio codecs actually playing (HEVC, EAC3 …). */
    private void updateCodecChips() {
        Format video = musicMode || player == null ? null : player.getVideoFormat();
        Format audio = musicMode || player == null ? null : player.getAudioFormat();
        setChip(videoCodecChipView, TrackRules.videoCodecBadge(video),
            chipShown(modeChipView) || chipShown(resolutionChipView));
        OptionItem row = musicMode ? null : findAudioOption(audioStreamId);
        String audioLabel = TrackRules.audioCodecBadge(audio);
        int channels = audio != null && audio.channelCount > 0 ? audio.channelCount : 0;
        if (audioLabel.isEmpty() && row != null && row.codec != null && !row.codec.isEmpty()) {
            // No decoder for it here (or not selected yet): name the Plex track we asked for.
            audioLabel = TrackRules.audioCodecBadge(new Format.Builder().setCodecs(row.codec).build());
            channels = 0;
        }
        if (channels <= 0 && row != null) channels = row.channels;
        String layout = TrackRules.channelLayout(channels);
        if (!audioLabel.isEmpty() && !layout.isEmpty()) audioLabel = audioLabel + " " + layout;
        setChip(audioCodecChipView, audioLabel,
            chipShown(modeChipView) || chipShown(resolutionChipView) || chipShown(videoCodecChipView));
    }

    private void setChip(@Nullable TextView chip, String label, boolean afterPrevious) {
        if (chip == null) return;
        if (label == null || label.isEmpty()) {
            chip.setVisibility(View.GONE);
            return;
        }
        chip.setText(label);
        chip.setVisibility(View.VISIBLE);
        setChipStartMargin(chip, afterPrevious);
    }

    private static boolean chipShown(@Nullable View chip) {
        return chip != null && chip.getVisibility() == View.VISIBLE;
    }

    /** Badge after the codecs: SRT / PGS / … for the subtitle currently in use. Hidden when Off. */
    private void updateSubtitleChip() {
        updateAudioFxChip();
        updatePlexChips();
        if (subtitleChipView == null) return;
        boolean modeShown = chipShown(modeChipView);
        boolean resolutionShown = chipShown(resolutionChipView)
            || chipShown(videoCodecChipView) || chipShown(audioCodecChipView);
        String label = musicMode ? "" : currentSubtitleFormatBadge();
        if (label.isEmpty()) {
            subtitleChipView.setVisibility(View.GONE);
            return;
        }
        subtitleChipView.setText(label);
        subtitleChipView.setVisibility(View.VISIBLE);
        setChipStartMargin(subtitleChipView, modeShown || resolutionShown);
    }

    /** Plex Video Player Layout: the format pills under the details, worded like the Plex player. */
    private void updatePlexChips() {
        if (plex == null) return;
        String mode = chipShown(modeChipView) ? String.valueOf(modeChipView.getText()) : "";
        String res = chipShown(resolutionChipView) ? String.valueOf(resolutionChipView.getText()) : "";
        String vc = chipShown(videoCodecChipView) ? String.valueOf(videoCodecChipView.getText()) : "";
        if (vc.equalsIgnoreCase("H264")) vc = "H.264";
        else if (vc.equalsIgnoreCase("H265")) vc = "H.265";
        String video = (res + " " + vc).trim();
        String ac = chipShown(audioCodecChipView) ? String.valueOf(audioCodecChipView.getText()) : "";
        String lang = "";
        OptionItem row = musicMode ? null : findAudioOption(audioStreamId);
        if (row != null) {
            if (row.language != null && !row.language.isEmpty()) {
                String n = java.util.Locale.forLanguageTag(row.language).getDisplayLanguage(java.util.Locale.ENGLISH);
                if (!n.isEmpty() && !n.equalsIgnoreCase(row.language)) lang = n;
            }
            if (lang.isEmpty() && row.label != null) {
                int i = row.label.indexOf(" (");
                if (i > 0) lang = row.label.substring(0, i);
            }
        }
        String sub = chipShown(subtitleChipView) ? String.valueOf(subtitleChipView.getText()) : "";
        plex.chips(mode, video, ac.isEmpty() ? "" : lang, ac, sub);
    }

    /** Pill while the server is applying Boost dialog / Normalize loudness (the stream URL carries the flags). */
    private void updateAudioFxChip() {
        if (audioFxChipView == null) return;
        String url = musicMode || liveStream || currentUrl == null ? "" : currentUrl;
        boolean dialog = url.contains("boostDialog=1");
        boolean loudness = url.contains("normalizeLoudness=1");
        if (!dialog && !loudness) {
            audioFxChipView.setVisibility(View.GONE);
            return;
        }
        audioFxChipView.setText(dialog && loudness ? "Dialog boost · Normalized" : dialog ? "Dialog boost" : "Normalized");
        audioFxChipView.setVisibility(View.VISIBLE);
        setChipStartMargin(audioFxChipView, true);
    }

    private String currentSubtitleFormatBadge() {
        if (subtitleStreamId == null || subtitleStreamId.isEmpty() || "0".equals(subtitleStreamId)) return "";
        OptionItem row = findSubtitleOption(subtitleStreamId);
        String codec = row != null ? row.codec : "";
        if ((codec == null || codec.isEmpty()) && sidecarSubtitleUrl != null && !sidecarSubtitleUrl.isEmpty()) {
            codec = sidecarSubtitleCodec;
        }
        String trackLabel = row != null ? row.label : "";
        return TrackRules.subtitleFormatBadge(codec, trackLabel);
    }

    private void setChipStartMargin(@Nullable View view, boolean afterPrevious) {
        if (view == null) return;
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
        int start = afterPrevious ? Math.round(8 * getResources().getDisplayMetrics().density) : 0;
        ((ViewGroup.MarginLayoutParams) params).setMarginStart(start);
        view.setLayoutParams(params);
    }

    /** Wide frames (1920x800 scope) go by width, 4:3 HD (1440x1080) by height. */
    static String resolutionLabel(@Nullable VideoSize size) {
        if (size == null || size.width <= 0 || size.height <= 0) return "";
        int w = size.width;
        int h = size.height;
        if (w >= 3200 || h >= 1800) return "4K";
        if (w >= 2200 || h >= 1300) return "1440p";
        if (w >= 1700 || h >= 900) return "1080p";
        if (w >= 1100 || h >= 650) return "720p";
        if (h >= 540) return "576p";
        return "SD";
    }

    @Nullable
    private String nextLowerQualityId() {
        String current = qualityId == null || qualityId.isEmpty() ? "original" : qualityId.trim();
        int idx = -1;
        for (int i = 0; i < QUALITY_LADDER.length; i++) {
            if (QUALITY_LADDER[i].equalsIgnoreCase(current)) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            // Unknown / auto — first step down from original.
            return "1080-12";
        }
        if (idx >= QUALITY_LADDER.length - 1) return null;
        return QUALITY_LADDER[idx + 1];
    }

    private String qualityLadderLabel(String id) {
        if (id == null || id.isEmpty()) return "";
        for (OptionItem row : qualities) {
            if (id.equals(row.id)) return row.label;
        }
        if ("original".equalsIgnoreCase(id)) return getString(R.string.player_direct_play);
        return id.replace("-", " · ");
    }

    private void maybeQualityNudge() {
        if (musicMode || player == null) return;
        if (qualityNudgeOffered && !autoQuality) return;
        // A seek buffer is not a reason to drop quality or start a transcode.
        if (seekingUi || android.os.SystemClock.elapsedRealtime() - lastSeekAtMs < 12_000) {
            bufferingStreakSec = 0;
            return;
        }
        if (streamSwapInFlight || userPaused || !player.getPlayWhenReady()
            || player.getPlaybackState() != Player.STATE_BUFFERING) {
            bufferingStreakSec = 0;
            return;
        }
        bufferingStreakSec += 1;
        if (autoQuality) {
            maybeAutoLowerQuality();
            return;
        }
        if (bufferingStreakSec < 10) return;
        String next = nextLowerQualityId();
        if (next == null || next.equalsIgnoreCase(qualityId)) {
            qualityNudgeOffered = true;
            return;
        }
        qualityNudgeOffered = true;
        bufferingStreakSec = 0;
        final String dropTo = next;
        String label = qualityLadderLabel(dropTo);
        String[] choices = {
            getString(R.string.player_quality_nudge_yes),
            getString(R.string.player_quality_nudge_no),
        };
        toast(getString(R.string.player_quality_nudge_body, label));
        showOptionSheet(
            getString(R.string.player_quality_nudge_title),
            choices,
            0,
            which -> {
                if (which != 0) return;
                qualityId = dropTo;
                updateChipLabels();
                flashModeChip();
                requestStreamChange(dropTo, audioStreamId, subtitleStreamId, mediaIndex);
            }
        );
    }

    /**
     * Auto-lower quality: after ~6s stuck buffering, drop one step on the ladder without
     * asking. A cooldown lets the new stream settle before it can step down again.
     */
    private void maybeAutoLowerQuality() {
        if (bufferingStreakSec < 6) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastAutoQualityDropAt > 0 && now - lastAutoQualityDropAt < AUTO_QUALITY_COOLDOWN_MS) return;
        String next = nextLowerQualityId();
        if (next == null || next.equalsIgnoreCase(qualityId)) return;
        lastAutoQualityDropAt = now;
        bufferingStreakSec = 0;
        qualityId = next;
        updateChipLabels();
        flashModeChip();
        toast(getString(R.string.player_quality_auto_lowered, qualityLadderLabel(next)));
        requestStreamChange(next, audioStreamId, subtitleStreamId, mediaIndex);
    }

    private String prefsKey() {
        return (showKey != null && !showKey.isEmpty()) ? ("show:" + showKey) : ("item:" + ratingKey);
    }

    private long contentPositionMs() {
        if (scrubTargetMs >= 0) return scrubTargetMs;
        // A restart onto a playlist that reports absolute time must not be reported as offset + position (25:22
        // became 50:43 on the server when the first "playing" report went out before the screen's tick).
        reconcileTranscodeOrigin();
        long pos = player != null ? Math.max(0, player.getCurrentPosition()) : 0;
        // A rebuilt stream is queued at its resume point (origin) while the player can still report the old stream's
        // position for a moment; origin + that stale position went out as a ping 28 s ahead (35 s read as 63 s).
        // A stream that counts from 0 cannot have played longer than the time since it was queued.
        if (transcodeAnchorMs >= 5000 && transcodeQueuedAtMs > 0 && PlaybackUrls.isTranscodeUrl(currentUrl)) {
            long sinceQueued = android.os.SystemClock.elapsedRealtime() - transcodeQueuedAtMs;
            if (pos > sinceQueued + 5000) pos = Math.max(0, sinceQueued);
        }
        return Math.max(0, timelineOriginMs + pos);
    }

    private long contentDurationMs() {
        if (durationHintMs > 0) return durationHintMs;
        long playerDuration = player != null ? player.getDuration() : 0;
        if (playerDuration > 0) return timelineOriginMs + playerDuration;
        return 0;
    }

    private boolean shouldRestartForSeek() {
        // Direct Play seeks inside the open file. Rebuilding the session on each
        // scrub starts another transcode and is what takes the server down.
        return PlaybackUrls.isTranscodeUrl(currentUrl);
    }

    /**
     * Some Plex playlists already report the resume time as the player position.
     * Adding that same offset again shows 58:14 when the title was stopped at 29:07.
     */
    /** When the current transcode stream was queued: tells "counts from the resume point" from "has played that long". */
    private long transcodeQueuedAtMs;

    private void reconcileTranscodeOrigin() {
        if (transcodeAnchorMs < 5000 || player == null || !PlaybackUrls.isTranscodeUrl(currentUrl)) return;
        // Not loaded yet: the position can still be the old stream's.
        if (player.getPlaybackState() == Player.STATE_IDLE) return;
        long playerPos = Math.max(0, player.getCurrentPosition());
        long anchor = transcodeAnchorMs;
        if (playerPos + 3000 < anchor) return;
        // A stream that counts from 0 reaches the resume point only by really playing that long. Only a position
        // well beyond the time since this stream was queued means the playlist reports absolute time.
        long sinceQueued = android.os.SystemClock.elapsedRealtime() - transcodeQueuedAtMs;
        if (transcodeQueuedAtMs > 0 && playerPos <= sinceQueued + 5000) {
            transcodeAnchorMs = 0;
            return;
        }
        transcodeAnchorMs = 0;
        if (playerPos > anchor + anchor / 2) {
            timelineOriginMs = 0;
            lastSeekTargetMs = anchor;
            lastSeekAtMs = android.os.SystemClock.elapsedRealtime();
            seekRecoveryUsed = false;
            player.seekTo(anchor);
            return;
        }
        timelineOriginMs = 0;
    }

    private void markStreamSwap() {
        streamSwapInFlight = true;
        mainHandler.removeCallbacks(clearSwapRunnable);
        mainHandler.postDelayed(clearSwapRunnable, 8000);
    }

    /** Apply a seek that only updated pendingTranscodeSeekMs while a swap was in flight. */
    private void flushPendingTranscodeSeek() {
        if (pendingTranscodeSeekMs < 0 || !shouldRestartForSeek() || finishing) return;
        if (streamSwapInFlight) return;
        mainHandler.removeCallbacks(transcodeSeekRunnable);
        mainHandler.postDelayed(transcodeSeekRunnable, 80);
    }

    private boolean isSeekIoError(PlaybackException error) {
        int code = error.errorCode;
        return code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
            || code == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
            || code == PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE;
    }

    /**
     * A seek that hits a rejected range or a dead transcode segment reloads
     * once at that timestamp. Errors from the stream being replaced are ignored.
     */
    /**
     * A video decoder that fails on a Dolby Vision stream (init, query, decoding, format beyond what it
     * takes) gets one more go as plain HEVC with the Dolby Vision data stripped, as Plezy does, before
     * any server fallback. The renderer keeps the choice, so the next prepare opens it that way.
     */
    private boolean tryDolbyVisionStripRetry(PlaybackException error) {
        int code = error.errorCode;
        if (code != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
            && code != PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
            && code != PlaybackException.ERROR_CODE_DECODING_FAILED
            && code != PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
            && code != PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED) {
            return false;
        }
        if (player == null || dviRenderer == null || !dviRenderer.requestStrip()) return false;
        Log.w(TAG, "Video decoder failed on Dolby Vision (" + error.getErrorCodeName() + "), retrying as plain HEVC");
        playbackError = false;
        hideError();
        long position = Math.max(0, player.getCurrentPosition());
        try {
            player.seekTo(position);
            player.prepare();
            if (!userPaused) player.setPlayWhenReady(true);
        } catch (Throwable t) {
            Log.e(TAG, "Dolby Vision retry failed", t);
            return false;
        }
        return true;
    }

    /**
     * ERROR_CODE_AUDIO_TRACK_WRITE_FAILED (-6 = dead object) leaves the player idle although sound was
     * playing. Preparing again rebuilds the audio sink at the same position, so a one-off audio
     * output hiccup does not end playback or show an error.
     */
    private boolean tryAudioSinkRecovery(PlaybackException error) {
        int code = error.errorCode;
        if (code != PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
            && code != PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED) {
            return false;
        }
        if (player == null || audioSinkRecoveries >= 3) return false;
        boolean flipped = false;
        if (forcedBitstream && !bitstreamForceFailed) {
            // The output refused the TrueHD we offered: stop offering it, FFmpeg decodes it instead.
            bitstreamForceFailed = true;
            flipped = true;
            Log.w(TAG, "Forced TrueHD bitstream failed, decoding it instead");
        }
        // A Direct Play track that still cannot open its output after that (TrueHD / DTS 7.1 the TV
        // or tunnelled output will not take as PCM either): retrying the same sink only repeats it,
        // so hand over to the server converting the audio (stream fallback) instead of an error.
        if (code == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED && !flipped
            && !PlaybackUrls.isTranscodeUrl(currentUrl)) {
            return false;
        }
        audioSinkRecoveries++;
        Log.w(TAG, "Audio output failed (" + error.getErrorCodeName() + "), rebuilding it, attempt " + audioSinkRecoveries);
        playbackError = false;
        hideError();
        long position = Math.max(0, player.getCurrentPosition());
        try {
            player.seekTo(position);
            player.prepare();
            if (!userPaused) player.setPlayWhenReady(true);
        } catch (Throwable t) {
            Log.e(TAG, "Audio output recovery failed", t);
            return false;
        }
        return true;
    }

    private boolean trySeekRecovery(PlaybackException error) {
        if (!isSeekIoError(error)) return false;
        if (streamSwapInFlight && PlaybackUrls.isTranscodeUrl(currentUrl)) return true;
        if (lastSeekTargetMs < 0 || player == null) return false;
        if (android.os.SystemClock.elapsedRealtime() - lastSeekAtMs > 12000) return false;
        playbackError = false;
        hideError();
        if (!PlaybackUrls.isTranscodeUrl(currentUrl)) {
            // Stay on the file already open. A second session is what crashes PMS.
            if (!seekRecoveryUsed) {
                seekRecoveryUsed = true;
                long target = Math.max(0, lastSeekTargetMs - timelineOriginMs);
                player.setSeekParameters(SeekParameters.CLOSEST_SYNC);
                player.seekTo(target);
                try {
                    player.prepare();
                } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                if (!userPaused) {
                    player.setPlayWhenReady(true);
                    try {
                        player.play();
                    } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                }
            }
            return true;
        }
        if (seekRecoveryUsed) return true;
        seekRecoveryUsed = true;
        long target = lastSeekTargetMs;
        scrubTargetMs = target;
        scrubHoldUntilMs = android.os.SystemClock.elapsedRealtime() + 8000;
        markStreamSwap();
        requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex, target, "seek");
        return true;
    }

    /** The film / episode is over: sleep timer, repeat, play next, or close. Also reached when the viewer seeks past the end. */
    private void onPlaybackCompleted() {
        if (player == null || finishing) return;
        playbackEnded = true;
        if (sptv() && !sleepEndOfEpisode) { sptvAction = 1; finishWithResult(true, false); return; } // the channel carries on
        if (sleepEndOfEpisode) {
                clearSleepPrefs();
                finishWithResult(true, false);
                return;
            }
            if (endScreenFinished) return;
            if (repeatMode == Player.REPEAT_MODE_ONE
                || (repeatMode == Player.REPEAT_MODE_ALL
                    && (nextRatingKey == null || nextRatingKey.isEmpty()))) {
                playbackEnded = false;
                player.seekTo(0);
                player.setPlayWhenReady(true);
                return;
            }
            if ((autoplayNext || repeatMode == Player.REPEAT_MODE_ALL)
                && nextRatingKey != null && !nextRatingKey.isEmpty()) {
                if (musicMode) requestPlayNextWithoutFinish();
                else finishForPlayNext();
            } else if (endScreenWanted()) {
                showEndScreen(true);
            } else if (autoplayNext && !musicMode && !liveStream) {
                // The next episode was not known here (its update arrived late or failed). The app
                // may know it from its own queue / neighbour lookup: say "play next" and let it
                // decide; with nothing to play it simply closes as before.
                finishWithResult(true, true);
            } else {
                finishWithResult(true, false);
            }
    }

    private void seekToContent(long contentMs, boolean immediate) {
        long duration = contentDurationMs();
        // Seeking to the very end (e.g. +10s until the credits run out) finishes the title, as if it had played out. Clamping to
        // just short of the end left the player parked there, waiting on a last second that never ended it.
        if (duration > 0 && contentMs >= duration - 1500 && !liveStream && !musicMode && !playbackEnded) {
            onPlaybackCompleted();
            return;
        }
        long target = Math.max(0, contentMs);
        if (duration > 0) target = Math.min(target, Math.max(0, duration - 1500));
        scrubTargetMs = target;
        lastSeekTargetMs = target;
        lastSeekAtMs = android.os.SystemClock.elapsedRealtime();
        if (!streamSwapInFlight) seekRecoveryUsed = false;
        seekingUi = true;
        if (duration > 0 && seekBar != null) {
            seekBar.setProgress((int) Math.min(1000, Math.max(0, (target * 1000L) / duration)));
        }
        if (timeView != null) {
            setTimeLabels(target, Math.max(0, duration));
        }
        bumpChrome();
        if (shouldRestartForSeek()) {
            scrubHoldUntilMs = android.os.SystemClock.elapsedRealtime() + 8000;
            pendingTranscodeSeekMs = target;
            mainHandler.removeCallbacks(transcodeSeekRunnable);
            // Never stack stream rebuilds while one is in flight — that mints ghost
            // Now Playing sessions on PMS. Coalesce to the latest target; clearSwapRunnable
            // (or applyUpdateSrc) starts the rebuild once the current swap finishes.
            if (streamSwapInFlight) return;
            // Debounce even "immediate" scrub releases so rapid seeks share one restart.
            mainHandler.postDelayed(transcodeSeekRunnable, immediate ? 180 : 400);
            return;
        }
        // A file that cannot seek (an MKV with no index) would jump back to 0 on every seek.
        if (directUnseekable() && requestUnseekableRemux(target)) return;
        scrubHoldUntilMs = android.os.SystemClock.elapsedRealtime() + 1600;
        mainHandler.removeCallbacks(directSeekRunnable);
        if (immediate) directSeekRunnable.run();
        else mainHandler.postDelayed(directSeekRunnable, 200);
    }

    /** Seek the already-open file to the resume point. One arm only. */
    private void armPlayThenSeek() {
        if (player == null || finishing || userPaused) return;
        if (playThenSeekMs <= 1500 || playThenSeekArmed) return;
        playThenSeekArmed = true;
        mainHandler.removeCallbacks(playThenSeekRunnable);
        mainHandler.postDelayed(playThenSeekRunnable, 350);
    }

    private void queueStartPosition(String url, long offsetMs) {
        if (player == null) return;
        MediaItem item = buildMediaItem(url);
        long start = Math.max(0, offsetMs);
        if (PlaybackUrls.isTranscodeUrl(url)) {
            playThenSeekMs = -1;
            playThenSeekArmed = false;
            resumeFrameSeen = false;
            mainHandler.removeCallbacks(playThenSeekRunnable);
            timelineOriginMs = start;
            transcodeAnchorMs = start;
            transcodeQueuedAtMs = android.os.SystemClock.elapsedRealtime();
            player.setMediaItem(item);
            return;
        }
        timelineOriginMs = 0;
        transcodeAnchorMs = 0;
        playThenSeekMs = -1;
        playThenSeekArmed = false;
        resumeFrameSeen = false;
        mainHandler.removeCallbacks(playThenSeekRunnable);
        // One range, at the resume offset. Opening at 0 and then seeking aborts
        // that read and starts another; the player then treats the glitch as a
        // failed Direct Play and opens a transcode on top of it. That second
        // session is what crashes PMS.
        directStartMs = start;
        if (start > 0) player.setMediaItem(item, start);
        else player.setMediaItem(item);
    }

    /** Direct Play of a file Exo cannot seek in (e.g. an MKV written without a Cues index). */
    private boolean directUnseekable() {
        if (player == null || currentUrl == null || PlaybackUrls.isTranscodeUrl(currentUrl)) return false;
        if (player.getCurrentTimeline().isEmpty()) return false;
        return !player.isCurrentMediaItemSeekable();
    }

    /**
     * Ask JS for an HLS stream starting at positionMs, which seeks fine. Once per title: when the
     * server refuses (transcoding off), the Direct Play keeps going rather than looping.
     */
    private boolean requestUnseekableRemux(long positionMs) {
        if (unseekableRemuxTried || streamSwapInFlight) return false;
        unseekableRemuxTried = true;
        Log.i(TAG, "Direct Play cannot seek (no index); asking for a stream at " + positionMs + "ms");
        requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex, positionMs, "unseekable");
        return true;
    }

    private static String sidecarSubtitleMime(String url, String codec) {
        String lowerUrl = url == null ? "" : url.toLowerCase(Locale.US);
        String c = codec == null ? "" : codec.toLowerCase(Locale.US);
        if (lowerUrl.contains(".vtt") || c.equals("vtt") || c.equals("webvtt")) return MimeTypes.TEXT_VTT;
        if (c.equals("ass") || c.equals("ssa")) return MimeTypes.TEXT_SSA;
        if (c.contains("pgs") || lowerUrl.contains(".sup")) return MimeTypes.APPLICATION_PGS;
        if (c.contains("vob") || c.contains("dvd")) return MimeTypes.APPLICATION_VOBSUB;
        if (c.contains("dvb")) return MimeTypes.APPLICATION_DVBSUBS;
        return MimeTypes.APPLICATION_SUBRIP;
    }

    private MediaItem buildMediaItem(String url) {
        MediaItem.Builder builder = new MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMediaId(url + "|" + System.nanoTime())
            .setMediaMetadata(sessionMetadata());
        String lower = url.toLowerCase(Locale.US);
        if (lower.contains(".m3u8") || lower.contains("/hls/")) {
            builder.setMimeType(MimeTypes.APPLICATION_M3U8);
        }
        if (sidecarSubtitleUrl != null && !sidecarSubtitleUrl.trim().isEmpty()) {
            String codec = sidecarSubtitleCodec == null ? "" : sidecarSubtitleCodec.toLowerCase(Locale.US);
            String mime = sidecarSubtitleMime(sidecarSubtitleUrl, codec);
            builder.setSubtitleConfigurations(Collections.singletonList(
                new MediaItem.SubtitleConfiguration.Builder(Uri.parse(sidecarSubtitleUrl))
                    .setId(SIDECAR_TEXT_ID)
                    .setMimeType(mime)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            ));
        }
        return builder.build();
    }

    private MediaMetadata sessionMetadata() {
        return PlayerSessionController.metadata(titleText, subtitleText, artUrl);
    }

    /**
     * ExoPlayer reports ERROR_CODE_IO_BAD_HTTP_STATUS when the portal returns JSON
     * (409 Direct Play refused, 502 transcode). Switch file→HLS, then Original→1080p.
     * plexDirect Direct Play uses /library/parts/ — rewrite that to a PMS HLS session.
     */
    private boolean tryStreamFallback(PlaybackException error) {
        if (liveStream) return false;
        int code = error.errorCode;
        boolean io = code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
            || code == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
            || code == PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE
            || code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
            || code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
            || code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
            || code == PlaybackException.ERROR_CODE_DECODING_FAILED;
        // The audio output refused a Direct Play track even after decoding it: the server converts the audio.
        boolean audioOut = code == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
            && currentUrl != null && !PlaybackUrls.isTranscodeUrl(currentUrl);
        if (audioOut) io = true;
        if (!io || currentUrl == null || currentUrl.isEmpty()) return false;
        // Direct Play stays on the open file. A decoder or seek glitch must not
        // open /video/:/transcode/universal/start.m3u8 — that second session
        // crashes PMS. Only an HTTP refusal (the server rejected the file) may
        // move to HLS, and applyUpdateSrc stops the file read first.
        if (!PlaybackUrls.isTranscodeUrl(currentUrl) && code != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && !audioOut) {
            return false;
        }
        String next = null;
        if (currentUrl.contains("/library/parts/") && streamFallbackStage < 1) {
            streamFallbackStage = 1;
            next = partsUrlToPmsHls(currentUrl, ratingKey, mediaIndex, contentPositionMs());
        } else if (currentUrl.contains("/file/") && streamFallbackStage < 1) {
            streamFallbackStage = 1;
            next = PlaybackUrls.fileUrlToHls(currentUrl);
        } else if ((currentUrl.contains("/hls/") || currentUrl.contains(".m3u8")) && streamFallbackStage < 2) {
            streamFallbackStage = 2;
            next = PlaybackUrls.withHlsQuality(currentUrl, "1080-12");
        }
        // Already on a PMS transcode playlist with nowhere left to go.
        if (next == null && currentUrl.contains("/video/:/transcode/")) return false;
        if (next == null || next.equals(currentUrl)) return false;
        Log.w(TAG, "Stream fallback → " + PlaybackUrls.summarizeUrl(next));
        final long offset = contentPositionMs();
        if (!PlaybackUrls.isTranscodeUrl(next)) {
            applyUpdateSrc(next, headersJson, offset, false);
            return true;
        }
        // A transcode session must be asked for its decision before the first start.m3u8, or Plex
        // answers that start with a 400 (the failure seen on Dolby Vision titles). The web player did
        // this too; the player's own first request must not be the first start.
        markStreamSwap();
        setBufferingVisible(true);
        final String target = next;
        final Map<String, String> sendHeaders = headersWithCookies(target, PlaybackUrls.parseHeaders(headersJson));
        final int gen = ++nativeRebuildGen;
        SEEK_EXECUTOR.execute(() -> {
            PlaybackUrls.warmTranscode(target, sendHeaders);
            mainHandler.post(() -> {
                if (gen != nativeRebuildGen || finishing || player == null) return;
                applyUpdateSrc(target, headersJson, offset, false);
            });
        });
        return true;
    }

    /** Direct Play fallback to PMS HLS with this session's timeline credentials. See PlaybackUrls. */
    @Nullable
    private String partsUrlToPmsHls(String partUrl, String key, int mediaIdx, long offsetMs) {
        OptionItem sub = findSubtitleOption(subtitleStreamId);
        boolean burnImage = sub != null && TrackRules.isImageSubtitle(sub.codec);
        return PlaybackUrls.partsUrlToPmsHls(
            partUrl, key, mediaIdx, offsetMs,
            timelineReporter.origin, timelineReporter.token, timelineReporter.clientId,
            timelineReporter.sessionId, audioStreamId,
            subtitleStreamId, burnImage
        );
    }

    private static String formatClock(long ms) {
        long totalSec = Math.max(0, ms / 1000);
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    /** The player's clock as Home draws it: same place, size, pill, colours and font (NativeChromeView). */
    private void applyHomeClockStyle() {
        if (clockView == null) return;
        clockView.setTypeface(NativeHomeView.font(this, 500));
        clockView.setLetterSpacing(0f);
        if (!NativeChromeView.clockKnown) return;
        clockView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, NativeChromeView.clockTextPx);
        clockView.setTextColor(NativeChromeView.clockTextColor);
        clockView.setGravity(android.view.Gravity.CENTER);
        clockView.setIncludeFontPadding(false);
        clockView.setPadding(0, 0, 0, 0);
        clockView.setMinWidth(0);
        clockView.setMinimumWidth(0);
        int bg = NativeChromeView.clockBgColor;
        if (bg != 0) {
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(bg);
            pill.setCornerRadius(NativeChromeView.clockHeightPx / 2f);
            clockView.setBackground(pill);
        } else {
            clockView.setBackground(null);
        }
        ViewGroup.LayoutParams lp = clockView.getLayoutParams();
        lp.width = Math.round(NativeChromeView.clockWidthPx);
        lp.height = Math.round(NativeChromeView.clockHeightPx);
        clockView.setLayoutParams(lp);
        View corner = findViewById(R.id.player_top_end);
        if (corner != null && corner.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) corner.getLayoutParams();
            m.topMargin = Math.round(NativeChromeView.clockTopPx);
            m.setMarginEnd(Math.round(NativeChromeView.clockRightPx));
            corner.setLayoutParams(m);
        }
    }

    private void updateWallClock() {
        if (clockView == null) return;
        Calendar cal = Calendar.getInstance();
        int minute = cal.get(Calendar.MINUTE);
        String label;
        if (NativeChromeView.clock24) {
            // Home's 24 hour clock (Settings: 24-hour clock): "00:42".
            label = String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), minute);
        } else {
            int hour = cal.get(Calendar.HOUR);
            if (hour == 0) hour = 12;
            String amPm = cal.get(Calendar.AM_PM) == Calendar.AM ? "AM" : "PM";
            label = String.format(Locale.US, "%d:%02d %s", hour, minute, amPm);
        }
        if (label.equals(lastClockLabel)) return;
        lastClockLabel = label;
        clockView.setText(label);
    }

    private boolean inPictureInPicture() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode();
    }

    private void setClockVisible(boolean visible) {
        if (clockView == null) return;
        clockView.setVisibility(visible && showClock && !inPictureInPicture() ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode);
        if (isInPictureInPictureMode) {
            // Nothing but the picture and the window's own play / pause button.
            mainHandler.removeCallbacks(hideChromeRunnable);
            setChromeVisible(false);
            updatePipParams();
        }
        setClockVisible(chromeVisible && !isInPictureInPictureMode);
    }

    private void toast(String msg) {
        try {
            AppToast.show(this, msg, false);
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    }

    /** A press on Next / Play now: like the web player, the skipped episode counts as watched only if its position does. */
    private void finishForPlayNextPressed() {
        finishForPlayNext(false);
    }

    private void finishForPlayNext() {
        finishForPlayNext(true);
    }

    // Settings > Playback > Still watching prompt: after this many autoplay episodes in a row, ask before the next one
    private int stillWatchingAfter = 3;
    private static int autoplayStreak = 0;
    private static long autoplayAt = 0L;
    private boolean stillAsked = false;

    private void finishForPlayNext(boolean ended) {
        if (finishing) return;
        if (nextRatingKey == null || nextRatingKey.isEmpty()) return;
        if (!ended) autoplayStreak = 0;
        if (ended && stillWatchingAfter > 0 && autoplayStreak >= stillWatchingAfter) {
            if (stillAsked) return;
            stillAsked = true;
            try { if (player != null) player.pause(); } catch (Exception ignored) { SpLog.swallowed(ignored); }
            new android.app.AlertDialog.Builder(this)
                .setTitle("Are you still watching?")
                .setMessage("Continue playing the next episode?")
                .setCancelable(false)
                .setPositiveButton("Continue", (d, w) -> { autoplayStreak = 0; stillAsked = false; nextIsAwake = true; autoplayAt = android.os.SystemClock.elapsedRealtime(); finishForPlayNext(true); })
                .setNegativeButton("Stop", (d, w) -> { autoplayStreak = 0; stillAsked = false; finishWithResult(true, false); })
                .show();
            return;
        }
        if (ended) { autoplayStreak++; autoplayAt = android.os.SystemClock.elapsedRealtime(); }
        if (shouldStopForSleepEpisodes()) {
            clearSleepPrefs();
            finishWithResult(ended, false);
            return;
        }
        persistSleepPrefs();
        finishWithResult(ended, true);
    }

    private void finishForPlayPrevious() {
        if (previousRatingKey == null || previousRatingKey.isEmpty()) return;
        if (musicMode && swapMusicNatively(previousRatingKey)) return;
        finishWithResult(false, false, true);
    }

    private void applyEpisodeNavButtons() {
        boolean hasPrev = previousRatingKey != null && !previousRatingKey.isEmpty();
        boolean hasNext = nextRatingKey != null && !nextRatingKey.isEmpty();
        if (prevEpisodeBtn != null) {
            prevEpisodeBtn.setVisibility(hasPrev ? View.VISIBLE : View.GONE);
            prevEpisodeBtn.setEnabled(hasPrev);
        }
        if (nextEpisodeBtn != null) {
            nextEpisodeBtn.setVisibility(hasNext ? View.VISIBLE : View.GONE);
            nextEpisodeBtn.setEnabled(hasNext);
        }
        if (playPauseBtn != null) {
            playPauseBtn.setNextFocusLeftId(hasPrev ? R.id.player_prev_episode : View.NO_ID);
            playPauseBtn.setNextFocusRightId(hasNext ? R.id.player_next_episode : R.id.player_settings);
        }
        boolean hasChap = !chapters.isEmpty() && !musicMode && showChapters;
        if (chaptersQuickBtn != null) {
            chaptersQuickBtn.setVisibility(hasChap ? View.VISIBLE : View.GONE);
            chaptersQuickBtn.setNextFocusLeftId(hasNext ? R.id.player_next_episode : R.id.player_play_pause);
        }
        if (playPauseBtn != null) {
            playPauseBtn.setNextFocusRightId(hasNext ? R.id.player_next_episode
                : (hasChap ? R.id.player_chapters_quick : R.id.player_settings));
        }
        if (nextEpisodeBtn != null) {
            nextEpisodeBtn.setNextFocusRightId(hasChap ? R.id.player_chapters_quick : R.id.player_settings);
        }
        if (settingsBtn != null) {
            settingsBtn.setNextFocusLeftId(hasChap ? R.id.player_chapters_quick
                : (hasNext ? R.id.player_next_episode : R.id.player_play_pause));
        }
        // Music: the heart sits after Next (or Play) and before Settings.
        if (loveBtn != null) {
            boolean love = musicMode;
            loveBtn.setVisibility(love ? View.VISIBLE : View.GONE);
            if (love) {
                int before = hasNext ? R.id.player_next_episode : R.id.player_play_pause;
                loveBtn.setNextFocusLeftId(before);
                loveBtn.setNextFocusRightId(R.id.player_settings);
                if (hasNext && nextEpisodeBtn != null) nextEpisodeBtn.setNextFocusRightId(loveBtn.getId());
                else if (playPauseBtn != null) playPauseBtn.setNextFocusRightId(loveBtn.getId());
                if (settingsBtn != null) settingsBtn.setNextFocusLeftId(loveBtn.getId());
            }
        }
        // Subtitles sits just before Settings (not for music): whatever led to Settings now leads to it.
        if (subsQuickBtn != null && settingsBtn != null) {
            boolean subs = !musicMode;
            subsQuickBtn.setVisibility(subs ? View.VISIBLE : View.GONE);
            if (subs) {
                int before = settingsBtn.getNextFocusLeftId();
                subsQuickBtn.setNextFocusLeftId(before);
                subsQuickBtn.setNextFocusRightId(R.id.player_settings);
                settingsBtn.setNextFocusLeftId(R.id.player_subs_quick);
                View[] leaders = {playPauseBtn, nextEpisodeBtn, chaptersQuickBtn, loveBtn};
                for (View v : leaders) {
                    if (v != null && v.getNextFocusRightId() == R.id.player_settings) v.setNextFocusRightId(R.id.player_subs_quick);
                }
            }
        }
    }

    private void applyLoveButton() {
        if (loveBtn == null) return;
        loveBtn.setImageResource(musicLoved ? R.drawable.ic_player_heart_filled : R.drawable.ic_player_heart);
        loveBtn.setContentDescription(musicLoved ? "Loved" : "Love");
    }

    /** Love / un-love the playing song in Plex (rating 10, or cleared), from the player itself. */
    private void toggleLove() {
        final String key = ratingKey == null ? "" : ratingKey.trim();
        if (key.isEmpty() || currentUrl == null || currentUrl.isEmpty()) return;
        final boolean next = !musicLoved;
        musicLoved = next;
        applyLoveButton();
        toast(next ? "Loved" : "Removed from loved");
        final String origin;
        final String token;
        try {
            URI play = new URI(currentUrl);
            origin = play.getScheme() + "://" + play.getRawAuthority();
            String tok = "";
            String q = play.getRawQuery() == null ? "" : play.getRawQuery();
            for (String part : q.split("&")) if (part.startsWith("X-Plex-Token=")) tok = part.substring(13);
            token = tok;
        } catch (Exception e) {
            return;
        }
        logoExecutor.execute(() -> {
            HttpURLConnection conn = null;
            try {
                String url = origin + "/:/rate?identifier=com.plexapp.plugins.library&key="
                    + java.net.URLEncoder.encode(key, "UTF-8") + "&rating=" + (next ? 10 : -1)
                    + (token.isEmpty() ? "" : "&X-Plex-Token=" + token);
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("PUT");
                conn.setConnectTimeout(8_000);
                conn.setReadTimeout(8_000);
                for (Map.Entry<String, String> entry : headersForImageUrl(url).entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) conn.setRequestProperty(entry.getKey(), entry.getValue());
                }
                int code = conn.getResponseCode();
                if (code >= 400) mainHandler.post(() -> { musicLoved = !next; applyLoveButton(); });
            } catch (Exception e) {
                mainHandler.post(() -> { musicLoved = !next; applyLoveButton(); });
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    /** "Track 4 · FLAC 24-bit / 96 kHz · Hi-Res" under the artist (music). */
    private String musicInfoLine() {
        // The format has its own pill under the seek bar; the line under the artist keeps the track number.
        if (musicFormatChip != null) {
            boolean show = musicMode && musicFormatLine != null && !musicFormatLine.isEmpty();
            musicFormatChip.setText(show ? musicFormatLine : "");
            musicFormatChip.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        return musicTrackLine == null ? "" : musicTrackLine;
    }

    /** The playing file's format: codec, then bit depth / sample rate for lossless, or the bitrate for lossy. */
    private String describeMusicFormat() {
        if (player == null) return "";
        Format f = player.getAudioFormat();
        if (f == null) return "";
        String mime = f.sampleMimeType == null ? "" : f.sampleMimeType.toLowerCase(java.util.Locale.ROOT);
        String codec = mime.contains("flac") ? "FLAC" : mime.contains("alac") ? "ALAC" : mime.contains("mpeg") && !mime.contains("mp4") ? "MP3"
            : mime.contains("mp4a") || mime.contains("aac") ? "AAC" : mime.contains("opus") ? "Opus" : mime.contains("vorbis") ? "Vorbis"
            : mime.contains("raw") || mime.contains("wav") ? "WAV" : mime.contains("ac3") ? "AC3" : "";
        boolean lossless = codec.equals("FLAC") || codec.equals("ALAC") || codec.equals("WAV");
        int bits = 0;
        if (f.pcmEncoding == C.ENCODING_PCM_24BIT) bits = 24;
        else if (f.pcmEncoding == C.ENCODING_PCM_32BIT || f.pcmEncoding == C.ENCODING_PCM_FLOAT) bits = 32;
        else if (f.pcmEncoding == C.ENCODING_PCM_16BIT) bits = 16;
        int rate = f.sampleRate > 0 ? f.sampleRate : 0;
        StringBuilder out = new StringBuilder(codec);
        if (lossless) {
            String detail = "";
            if (bits > 0) detail = bits + "-bit";
            if (rate > 0) {
                String khz = rate % 1000 == 0 ? String.valueOf(rate / 1000) : String.format(java.util.Locale.ROOT, "%.1f", rate / 1000f);
                detail = detail.isEmpty() ? khz + " kHz" : detail + " / " + khz + " kHz";
            }
            if (!detail.isEmpty()) out.append(out.length() > 0 ? " " : "").append(detail);
            if (bits >= 24 || rate > 48_000) out.append("  ·  Hi-Res");
        } else {
            int kbps = (f.averageBitrate > 0 ? f.averageBitrate : f.bitrate) / 1000;
            if (kbps > 0) out.append(out.length() > 0 ? " " : "").append(kbps).append(" kbps");
        }
        return out.toString().trim();
    }

    private void readUserPreferences(@Nullable Intent intent) {
        if (intent == null) return;
        seekBackMs = clampSeconds(intent.getIntExtra(EXTRA_SEEK_BACK_SEC, 10), 5, 60, 10) * 1000L;
        seekForwardMs = clampSeconds(intent.getIntExtra(EXTRA_SEEK_FORWARD_SEC, 10), 5, 60, 10) * 1000L;
        controlsTimeoutMs = clampSeconds(intent.getIntExtra(EXTRA_CONTROLS_TIMEOUT_SEC, 5), 3, 15, 5) * 1000L;
        showClock = intent.getBooleanExtra(EXTRA_SHOW_CLOCK, true);
        plexLayout = intent.getBooleanExtra("plexPlayerLayout", false);
    }

    private static int clampSeconds(int value, int min, int max, int fallback) {
        return value < min || value > max ? fallback : value;
    }

    private void applyAccentOverlay(@Nullable String accent) {
        int style;
        switch (accent == null ? "" : accent) {
            case "orange": style = R.style.PlayerAccent_Orange; break;
            case "red": style = R.style.PlayerAccent_Red; break;
            case "pink": style = R.style.PlayerAccent_Pink; break;
            case "purple": style = R.style.PlayerAccent_Purple; break;
            case "blue": style = R.style.PlayerAccent_Blue; break;
            case "teal": style = R.style.PlayerAccent_Teal; break;
            case "green": style = R.style.PlayerAccent_Green; break;
            case "white": style = R.style.PlayerAccent_White; break;
            default: return; // gold: PlayerTheme already carries it
        }
        getTheme().applyStyle(style, true);
    }

    /**
     * Live TV channel change. JS tunes the new channel and swaps it in with updateSrc;
     * the old stream stops now, so the tuner is free and its end is not shown as an error.
     */
    // ---- the phone remote (see TvRemote) ----

    /** The player in front, for the paired phone to read and steer. */
    static volatile PlayerActivity remoteCurrent;

    /** What the phone shows: what is playing, where, and the audio and subtitle choices. Main thread. */
    String remoteState() {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            o.put("playing", player != null && player.getPlayWhenReady());
            o.put("pos", contentPositionMs());
            o.put("dur", contentDurationMs());
            o.put("title", titleText == null ? "" : titleText);
            o.put("sub", subtitleText == null ? "" : subtitleText);
            o.put("sptv", sptv());
            o.put("key", ratingKey == null ? "" : ratingKey);
            o.put("hasNext", sptv() || (nextRatingKey != null && !nextRatingKey.isEmpty()));
            o.put("audioId", audioStreamId == null ? "" : audioStreamId);
            o.put("subId", subtitleStreamId == null ? "" : subtitleStreamId);
            org.json.JSONArray a = new org.json.JSONArray();
            for (OptionItem i : audioTracks) a.put(new org.json.JSONObject().put("id", i.id).put("label", i.label));
            o.put("audio", a);
            org.json.JSONArray s = new org.json.JSONArray();
            for (OptionItem i : subtitles) s.put(new org.json.JSONObject().put("id", i.id).put("label", i.label));
            o.put("subs", s);
            o.put("sleepLeftMs", sleepUntilElapsedRealtime > 0 ? Math.max(0, sleepUntilElapsedRealtime - SystemClock.elapsedRealtime()) : -1);
            o.put("sleepMode", sleepEndOfEpisode ? "end" : sleepAtCredits ? "credits" : sleepEpisodeLimit ? "episodes" : "");
        } catch (Exception ignored) { SpLog.swallowed(ignored); }
        return o.toString();
    }

    /** A command from the phone: play, pause, toggle, seekBy, seekTo, next, prev, stop, audio, sub. Main thread. */
    boolean remoteDo(String cmd, long arg, String id) {
        if (finishing || player == null) return false;
        switch (cmd) {
            case "play": applyPlayPause(true); return true;
            case "pause": applyPlayPause(false); return true;
            case "toggle": applyPlayPause(!player.getPlayWhenReady()); return true;
            case "seekBy": seekBy(arg); return true;
            case "seekTo": seekToContent(Math.max(0, arg), true); bumpChrome(); return true;
            case "next": if (sptv()) sptvChannelStep(1); else finishForPlayNextPressed(); return true;
            case "prev": if (sptv()) sptvChannelStep(-1); else finishForPlayPrevious(); return true;
            case "stop": finishWithResult(false, false); return true;
            case "sleep": applySleepChoice((int) arg); return true;
            case "audio":
                audioStreamId = id == null ? "" : id;
                saveAvPrefs();
                requestStreamChange(qualityId, audioStreamId, subtitleStreamId, mediaIndex);
                updateChipLabels();
                return true;
            case "sub":
                if (id == null || id.isEmpty()) { applySubtitleChoice(new OptionItem("", getString(R.string.player_subs_off))); updateChipLabels(); return true; }
                for (OptionItem i : subtitles) if (id.equals(i.id)) { applySubtitleChoice(i); updateChipLabels(); return true; }
                return false;
            default: return false;
        }
    }

    /** SPTV channel up / down: this player closes and the neighbouring channel opens on what is on air there. */
    void sptvChannelStep(int direction) {
        if (!sptv() || finishing) return;
        sptvAction = direction > 0 ? 2 : 3;
        finishWithResult(false, false);
    }

    /** The number being typed for an SPTV channel (empty when none). */
    private final StringBuilder sptvDigits = new StringBuilder();
    private final Runnable sptvTune = () -> {
        String typed = sptvDigits.toString();
        sptvDigits.setLength(0);
        if (typed.isEmpty() || !sptv() || finishing) return;
        sptvTarget = typed;
        sptvAction = 5;
        finishWithResult(false, false);
    };
    private String sptvTarget = "";

    /** SPTV: a number key. Typing 5 then waiting tunes channel 5; three digits tune at once. */
    void sptvDigit(int digit) {
        if (!sptv() || finishing) return;
        if (sptvDigits.length() < 3) sptvDigits.append(digit);
        mainHandler.removeCallbacks(sptvTune);
        LiveBanner.Info i = new LiveBanner.Info();
        i.number = sptvDigits.toString();
        i.name = "Channel number";
        LiveBanner.show(this, i, 3000L);
        mainHandler.postDelayed(sptvTune, sptvDigits.length() >= 3 ? 0L : 1600L);
    }

    /** SPTV: back to the channel watched before this one. */
    void sptvLastChannel() {
        if (!sptv() || finishing) return;
        sptvAction = 4;
        finishWithResult(false, false);
    }

    /** SPTV: the strip with this channel's number, name, what is on and what is next. */
    private long sptvBannerUntil;

    /** OK on a playing channel shows what is on and next first (a second OK, while it is up, opens the controls). Returns true when it showed the banner. */
    boolean sptvOkBanner() {
        if (finishing) return false;
        boolean live = liveStream && nativeLiveItem != null && !sptv();
        if (!sptv() && !live) return false;
        if (android.os.SystemClock.elapsedRealtime() < sptvBannerUntil) return false;
        if (live) { sptvBannerUntil = android.os.SystemClock.elapsedRealtime() + 6000L; showLiveBanner(nativeLiveItem); }
        else sptvBanner("", 6000L);
        return true;
    }

    void sptvBanner(String unused, long showMs) {
        if (!sptv() || finishing) return;
        sptvBannerUntil = android.os.SystemClock.elapsedRealtime() + showMs;
        final android.content.Context app = getApplicationContext();
        final String channel = sptvChannel;
        new Thread(() -> {
            try {
                org.json.JSONObject o = new org.json.JSONObject(SptvController.INSTANCE.bannerJson(app, channel));
                LiveBanner.Info i = new LiveBanner.Info();
                i.number = o.optString("number"); i.name = o.optString("name");
                i.nowTitle = o.optString("nowTitle"); i.nowSub = o.optString("nowSub"); i.nowFrom = o.optLong("nowFrom"); i.nowTo = o.optLong("nowTo");
                i.nextTitle = o.optString("nextTitle"); i.nextFrom = o.optLong("nextFrom"); i.nextTo = o.optLong("nextTo");
                i.laterTitle = o.optString("laterTitle"); i.laterFrom = o.optLong("laterFrom");
                i.at = System.currentTimeMillis() / 1000;
                LiveBanner.show(PlayerActivity.this, i, showMs);
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }).start();
    }

    void liveChannelStep(int direction) {
        if (!liveStream || player == null) return;
        errorGeneration++;
        playbackError = false;
        hideError();
        try {
            player.stop();
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        // OSD stays hidden so the next Up/Down keeps changing channel.
        if (nativeLiveItem != null) {
            // the OSD stays out of the way while changing channel, and Up / Down keep changing it (not moving to the seek bar)
            liveZapAt = android.os.SystemClock.uptimeMillis();
            setChromeVisible(false);
            LiveBanner.changing(this, direction);
        } else toast(getString(direction > 0 ? R.string.player_channel_up : R.string.player_channel_down));
        if (nativeLiveItem != null) { nativeLiveZap(direction > 0 ? 1 : -1); return; }
        EventData data = new EventData();
        data.put("direction", direction > 0 ? 1 : -1);
        PlayerBridge.get().emit("liveChannel", data);
    }

    // ---- native Live TV (launched from Kotlin: no page to tune for us) ----
    private String nativeLiveItem;
    private int liveZapSteps;
    private int liveZapGen;

    /** Each tune starts a tuner and a transcode on the server, so a run of presses costs one: wait for the last, then tune. */
    private void nativeLiveZap(int direction) {
        liveZapSteps += direction;
        previewLiveBanner(liveZapSteps);
        final int gen = ++liveZapGen;
        mainHandler.postDelayed(() -> {
            if (gen != liveZapGen || finishing || nativeLiveItem == null) return;
            final int steps = liveZapSteps;
            liveZapSteps = 0;
            final String current = nativeLiveItem;
            final android.content.Context app = getApplicationContext();
            SEEK_EXECUTOR.execute(() -> {
                PlayerLauncher.Live live = null;
                try { live = PlayerLauncher.liveStep(app, new JSONObject(current), steps); } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                final PlayerLauncher.Live result = live;
                runOnUiThread(() -> {
                    if (gen != liveZapGen || finishing || player == null) return;
                    if (result == null) { toast("Could not change channel."); return; }
                    nativeLiveItem = result.getItem().toString();
                    applyLiveBest(result.getBest());
                    applySessionJson(result.getSession().toString());
                    applyUpdateSrc(result.getSrc(), result.getHeaders(), 0L);
                    showLiveBanner(nativeLiveItem);
                });
            });
        }, 700);
    }

    // ---- channel banner: cache of now / next for the channels around the current one ----
    private final java.util.HashMap<String, LiveBanner.Info> bannerCache = new java.util.HashMap<>();
    private int bannerPrefetchGen;
    private long liveZapAt;

    private static String bannerKey(JSONObject item) { return item.optString("liveDvrId", "") + "|" + item.optString("liveChannelId", ""); }

    private static LiveBanner.Info basicBanner(JSONObject item) {
        LiveBanner.Info i = new LiveBanner.Info();
        i.number = item.optString("liveChannelNumber", "");
        i.name = item.optString("liveChannelTitle", "");
        i.logo = item.optString("thumb", "");
        return i;
    }

    /** A cached banner that still describes what is on now. */
    private LiveBanner.Info cachedBanner(JSONObject item) {
        long nowSec = System.currentTimeMillis() / 1000;
        synchronized (bannerCache) {
            LiveBanner.Info i = bannerCache.get(bannerKey(item));
            return i != null && i.nowTo > nowSec && nowSec - i.at < 1200 ? i : null;
        }
    }

    /** Looks the channel's now / next up (caching it); null when the guide has none. */
    private LiveBanner.Info lookupBanner(android.content.Context app, JSONObject item) {
        LiveBanner.Info i = LiveBanner.infoFrom(PlayerLauncher.liveNowNext(app, item), System.currentTimeMillis() / 1000);
        if (i != null && i.nowTo > 0) synchronized (bannerCache) { bannerCache.put(bannerKey(item), i); }
        return i;
    }

    /** While zapping: the channel being stepped to, with what is on it when that is already known, before it has tuned. */
    private void previewLiveBanner(final int steps) {
        final String current = nativeLiveItem;
        if (current == null) return;
        final android.content.Context app = getApplicationContext();
        SEEK_EXECUTOR.execute(() -> {
            try {
                JSONObject target = PlayerLauncher.liveTarget(app, new JSONObject(current), steps);
                if (target == null || finishing || steps != liveZapSteps) return;
                LiveBanner.Info cached = cachedBanner(target);
                LiveBanner.show(PlayerActivity.this, cached != null ? cached : basicBanner(target), 10_000L);
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        });
    }

    /** A change of channel can cross between a free channel and a local one: set the start-on-best-quality choice for the new one. */
    private void applyLiveBest(int best) {
        if (player == null) return;
        try {
            TrackSelector selector = player.getTrackSelector();
            if (!(selector instanceof DefaultTrackSelector)) return;
            DefaultTrackSelector dts = (DefaultTrackSelector) selector;
            dts.setParameters(dts.buildUponParameters().setForceHighestSupportedBitrate(best == 1));
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    }

    /** The channel banner (channel, now, next) for the live item: from the cache when the neighbours were already loaded. */
    private void showLiveBanner(final String itemJson) {
        final android.content.Context app = getApplicationContext();
        boolean plexFree = false;
        try {
            JSONObject first = new JSONObject(itemJson);
            plexFree = "plexfree".equals(first.optString("liveDvrId", ""));
            LiveBanner.Info cached = cachedBanner(first);
            if (cached != null) LiveBanner.show(this, cached);
            else if (plexFree) {
                // Plex's free channels share one rate-limited host for the guide and the stream: show the channel at once, let the
                // stream start first, and look up now / next afterwards (a lookup beside the stream request got a 429)
                LiveBanner.show(this, basicBanner(first));
            }
            if (cached != null) { prefetchBanners(itemJson, plexFree ? 5000L : 1500L, plexFree); return; }
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        final boolean slow = plexFree;
        mainHandler.postDelayed(() -> SEEK_EXECUTOR.execute(() -> {
            try {
                if (finishing || !itemJson.equals(nativeLiveItem)) return;
                JSONObject item = new JSONObject(itemJson);
                LiveBanner.Info info = lookupBanner(app, item);
                if (info == null) info = basicBanner(item);
                if (finishing) return;
                LiveBanner.show(PlayerActivity.this, info);
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            prefetchBanners(itemJson, slow ? 1500L : 800L, slow);
        }), plexFree ? 4000L : 0L);
    }

    /** Loads now / next for the five channels either side, nearest first, so a change of channel shows its banner at once. */
    private void prefetchBanners(final String itemJson, final long delay, final boolean slow) {
        final int gen = ++bannerPrefetchGen;
        final android.content.Context app = getApplicationContext();
        mainHandler.postDelayed(() -> SEEK_EXECUTOR.execute(() -> {
            try {
                if (gen != bannerPrefetchGen || finishing || !itemJson.equals(nativeLiveItem)) return;
                org.json.JSONArray around = PlayerLauncher.liveNeighbours(app, new JSONObject(itemJson), 5);
                for (int k = 0; around != null && k < around.length(); k++) {
                    if (gen != bannerPrefetchGen || finishing || !itemJson.equals(nativeLiveItem)) return;
                    JSONObject target = around.optJSONObject(k);
                    if (target == null || cachedBanner(target) != null) continue;
                    lookupBanner(app, target);
                    try { Thread.sleep(slow ? 700L : 250L); } catch (InterruptedException e) { return; }
                }
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }), delay);
    }

    /** The tuner is held until it is stopped: let go of it when the player closes. */
    private void nativeLiveRelease() {
        final String current = nativeLiveItem;
        if (current == null) return;
        nativeLiveItem = null;
        final android.content.Context app = getApplicationContext();
        SEEK_EXECUTOR.execute(() -> {
            try { PlayerLauncher.liveStop(app, new JSONObject(current)); } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        });
    }

    /** Music: ~25 s before the end, ask the page to line up the next song (once per song). */
    private void maybeAskGaplessNext() {
        if (!musicMode || player == null || gaplessUrl != null) return;
        if (!autoplayNext || repeatMode == Player.REPEAT_MODE_ONE || sleepEndOfEpisode) return;
        if (nextRatingKey == null || nextRatingKey.isEmpty() || nextRatingKey.equals(gaplessAskedFor)) return;
        long dur = contentDurationMs();
        long pos = contentPositionMs();
        if (dur <= 0 || dur - pos > 25_000 || dur - pos < 1_500) return;
        gaplessAskedFor = nextRatingKey;
        EventData data = new EventData();
        data.put("ratingKey", nextRatingKey);
        PlayerBridge.get().emit("prepareNext", data);
    }

    private void clearGapless() {
        gaplessUrl = null;
        gaplessSessionJson = null;
        gaplessHeadersJson = null;
    }

    /** The player moved on to the lined-up song: take its session (title, art, lyrics) and tell the page. */
    private void onGaplessAdvanced() {
        String url = gaplessUrl;
        String sessionJson = gaplessSessionJson;
        String headers = gaplessHeadersJson;
        clearGapless();
        if (url == null || player == null) return;
        currentUrl = url;
        absorbTimelineFromUrl(currentUrl);
        if (headers != null && !headers.isEmpty()) {
            headersJson = headers;
            if (httpFactory != null) {
                httpFactory.setDefaultRequestProperties(headersWithCookies(currentUrl, PlaybackUrls.parseHeaders(headersJson)));
            }
        }
        timelineOriginMs = 0;
        transcodeAnchorMs = 0;
        playbackEnded = false;
        musicFormatLine = "";
        // The song before is done: keep the player's list to the one playing.
        final int index = player.getCurrentMediaItemIndex();
        if (index > 0) mainHandler.post(() -> {
            try {
                if (player != null && player.getCurrentMediaItemIndex() > 0) player.removeMediaItems(0, player.getCurrentMediaItemIndex());
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        });
        if (sessionJson != null && !sessionJson.isEmpty()) applySessionJson(sessionJson);
        EventData data = new EventData();
        data.put("ratingKey", ratingKey);
        PlayerBridge.get().emit("advanced", data);
        Log.i(TAG, "Gapless: moved on to " + ratingKey);
    }

    private boolean musicSwapBusy = false;
    /** The queue of the song picked last while this player was already running (it replaces the launch's own). */
    private String liveQueueJson = null;

    /** Native launch of a song: no page to swap the track, so the next / previous one is built here and put into the running player. */
    private boolean swapMusicNatively(final String key) {
        if (key == null || key.isEmpty() || getIntent() == null || !getIntent().getBooleanExtra(EXTRA_NATIVE_LAUNCH, false)) return false;
        if (musicSwapBusy) return true;
        musicSwapBusy = true;
        final String queueJson = liveQueueJson != null ? liveQueueJson : getIntent().getStringExtra(EXTRA_QUEUE);
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            Intent built = null;
            try {
                java.util.List<String> queue = null;
                if (queueJson != null) {
                    org.json.JSONArray a = new org.json.JSONArray(queueJson);
                    queue = new java.util.ArrayList<>();
                    for (int i = 0; i < a.length(); i++) queue.add(a.getString(i));
                }
                built = PlayerLauncher.intent(app, key, null, 0L, null, false, false, queue, null);
            } catch (Throwable t) { Log.w(TAG, "Music swap failed", t); }
            final Intent result = built;
            mainHandler.post(() -> {
                musicSwapBusy = false;
                if (finishing || player == null) return;
                if (result == null) { finishWithResult(true, false); return; }
                String sessionJson = result.getStringExtra(EXTRA_SESSION_JSON);
                boolean isSong = true;
                try { isSong = sessionJson != null && new JSONObject(sessionJson).optBoolean("music", false); } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                if (!isSong) {
                    // A film picked while a song plays: stop the song and play it in its own player.
                    PlayerBridge.get().setPlayerForeground(true);
                    result.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(result);
                    finishWithResult(false, false);
                    return;
                }
                applyUpdateSrc(result.getStringExtra(EXTRA_URL), result.getStringExtra(EXTRA_HEADERS_JSON), 0L);
                if (sessionJson != null && !sessionJson.isEmpty()) applySessionJson(sessionJson);
                EventData advanced = new EventData();
                advanced.put("ratingKey", key);
                PlayerBridge.get().emit("advanced", advanced);
            });
        }, "music-swap").start();
        return true;
    }

    private void requestPlayNextWithoutFinish() {
        if (nextRatingKey == null || nextRatingKey.isEmpty()) return;
        if (swapMusicNatively(nextRatingKey)) return;
        EventData data = new EventData();
        data.put("ratingKey", nextRatingKey);
        PlayerBridge.get().emit("playNext", data);
    }

    void skipNextFromPlugin() {
        if (nextRatingKey == null || nextRatingKey.isEmpty()) return;
        if (musicMode && gaplessUrl != null && player != null && player.hasNextMediaItem()) {
            player.seekToNextMediaItem();
            return;
        }
        if (musicMode) requestPlayNextWithoutFinish();
        else finishForPlayNext();
    }

    private Bitmap chipArt;

    // ----- the music "Queue" screen ----------------------------------------------------

    private MusicQueueView queueView;

    private boolean queueLayout() {
        return musicPrefs().getBoolean("queueLayout", false);
    }

    /** Shows or removes the Queue screen as the setting and what is playing ask. */
    private void applyMusicLayout() {
        boolean want = musicMode && !finishing && queueLayout();
        if (!want) {
            if (queueView != null) {
                ((ViewGroup) queueView.getParent()).removeView(queueView);
                queueView.release();
                queueView = null;
            }
            return;
        }
        if (queueView == null) {
            View scrim = findViewById(R.id.player_menu_scrim);
            if (scrim == null || !(scrim.getParent() instanceof ViewGroup)) return;
            ViewGroup parent = (ViewGroup) scrim.getParent();
            queueView = new MusicQueueView(this, this);
            // under the menu sheet, over everything else
            parent.addView(queueView, parent.indexOfChild(scrim), new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
            queueView.setElevation(40 * getResources().getDisplayMetrics().density);
            scrim.setElevation(41 * getResources().getDisplayMetrics().density);
        }
        queueView.refresh();
    }

    public List<String> musicQueue() {
        String json = liveQueueJson != null ? liveQueueJson : getIntent() != null ? getIntent().getStringExtra(EXTRA_QUEUE) : null;
        List<String> out = new ArrayList<>();
        if (json == null) return out;
        try {
            org.json.JSONArray a = new org.json.JSONArray(json);
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Throwable t) { SpLog.swallowed(t); }
        return out;
    }

    public String musicKey() { return ratingKey == null ? "" : ratingKey; }
    @Nullable
    public JSONObject musicRow(String key) {
        String server = sessionServerId();
        return MusicQueueViewKt.queueRowFor(getApplicationContext(), key, sessionServerId());
    }
    public Bitmap musicArt() { return chipArt; }
    public String musicTitle() { return titleText == null ? "" : titleText; }
    public String musicAlbumLine() { return subtitleText == null ? "" : subtitleText; }
    public String musicFormat() { return musicFormatLine; }
    public long musicPositionMs() { return player == null ? 0L : Math.max(0L, contentPositionMs()); }
    public long musicDurationMs() { return player == null ? 0L : Math.max(0L, contentDurationMs()); }
    public boolean musicPlaying() { return player != null && player.getPlayWhenReady(); }
    public boolean musicVinyl() { return musicPrefs().getBoolean("vinyl", false); }
    /** 0 = off, 1 = this song, 2 = the queue. */
    public int musicRepeat() { return repeatMode == Player.REPEAT_MODE_ONE ? 1 : repeatMode == Player.REPEAT_MODE_ALL ? 2 : 0; }

    public int musicAccent() {
        android.util.TypedValue accent = new android.util.TypedValue();
        return getTheme().resolveAttribute(R.attr.playerAccent, accent, true) ? accent.data : NativeTheme.gold;
    }

    @Nullable
    public String musicClock() {
        return clockView != null && clockView.getVisibility() == View.VISIBLE ? clockView.getText().toString() : null;
    }

    /** A queue row's cover. Blocking: called off the UI thread. */
    @Nullable
    public Bitmap musicPicture(String url) {
        return downloadLogoBitmap(url, headersForImageUrl(url));
    }

    public void musicToggle() { togglePlayPause(); }
    public void musicNext() { requestPlayNextWithoutFinish(); }
    public void musicPrevious() { finishForPlayPrevious(); }
    public void musicPlay(String key) { swapMusicNatively(key); }
    public void musicMore() { showSettingsRoot(); }
    public void musicCycleRepeat() { showRepeatMenu(); }

    public void musicSeekBy(long deltaMs) {
        long dur = musicDurationMs();
        long to = Math.max(0L, musicPositionMs() + deltaMs);
        applySeek(dur > 0 ? Math.min(to, dur - 1000L) : to);
    }

    /** Mixes the songs still to come. */
    public void musicShuffle() {
        List<String> keys = musicQueue();
        int at = keys.indexOf(musicKey());
        if (at < 0 || keys.size() - at < 3) return;
        java.util.Collections.shuffle(keys.subList(at + 1, keys.size()));
        liveQueueJson = new org.json.JSONArray(keys).toString();
        nextRatingKey = keys.get(at + 1);
        clearGapless();
        gaplessAskedFor = "";
        if (queueView != null) queueView.refresh();
    }

    /** The album picture the player has loaded, for the now-playing widget. */
    @Nullable
    Bitmap chipArt() {
        return chipArt;
    }

    /** What the now-playing widget shows while the song plays behind the app's pages; null when there is none. */
    @Nullable
    JSONObject nowPlayingChip() {
        if (!musicMode || !minimized || finishing || player == null) return null;
        try {
            JSONObject o = new JSONObject();
            o.put("title", titleText == null ? "" : titleText);
            o.put("artist", subtitleText == null ? "" : subtitleText);
            o.put("art", artUrl == null ? "" : artUrl);
            o.put("paused", !player.getPlayWhenReady());
            long pos = Math.max(0L, contentPositionMs());
            long dur = Math.max(0L, contentDurationMs());
            o.put("pos", pos);
            o.put("dur", dur);
            o.put("progress", dur > 0 ? Math.min(1.0, pos / (double) dur) : 0);
            return o;
        } catch (Throwable t) {
            SpLog.swallowed(t);
            return null;
        }
    }

    /** The widget's buttons. */
    void toggleFromChip() {
        togglePlayPause();
        chipChanged();
    }

    private String chipShown = "";

    /** Draws the widget again when the song, its state or its picture changed (its own clock moves the bar). */
    private void chipChanged() {
        String now = !musicMode || !minimized || finishing || player == null ? ""
            : ratingKey + "|" + player.getPlayWhenReady() + "|" + titleText + "|" + artUrl + "|" + (contentDurationMs() > 0);
        if (now.equals(chipShown)) return;
        chipShown = now;
        NativeChrome.INSTANCE.refresh();
    }

    void minimizeToBrowse() {
        if (!musicMode) {
            finishWithResult(false, false);
            return;
        }
        minimized = true;
        PlayerBridge.get().setPlayerForeground(false);
        EventData data = new EventData();
        data.put("positionMs", contentPositionMs());
        data.put("durationMs", contentDurationMs());
        data.put("state", player != null && player.isPlaying() ? "playing" : "paused");
        data.put("ratingKey", ratingKey);
        data.put("title", titleText);
        data.put("subtitle", subtitleText);
        PlayerBridge.get().emit("minimized", data);
        chipChanged();
        mainHandler.removeCallbacks(progressEmitRunnable);
        mainHandler.postDelayed(progressEmitRunnable, 1000);
        try {
            Intent home = new Intent(this, MainActivity.class);
            home.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(home);
        } catch (Throwable ignored) {
            minimized = false;
            finishWithResult(false, false);
        }
    }

    private void finishWithResult(boolean ended, boolean playNext) {
        finishWithResult(ended, playNext, false);
    }

    private void finishWithResult(boolean ended, boolean playNext, boolean playPrevious) {
        if (finishing) return;
        finishing = true;
        chipChanged();
        nativeLiveRelease();
        cancelWhoIsOnScreen();
        mainHandler.removeCallbacks(tickRunnable);
        mainHandler.removeCallbacks(progressEmitRunnable);
        mainHandler.removeCallbacks(frameRateResyncRunnable);
        hideStatsOverlay();
        mainHandler.removeCallbacks(hideChromeRunnable);
        long positionMs = 0L;
        if (player != null) {
            try {
                positionMs = contentPositionMs();
                if (!sptv()) try { NativeBoot.INSTANCE.playbackStopped(ratingKey, positionMs, contentDurationMs(), ended || playbackEnded, sessionServerId()); } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                emitProgress("stopped");
                player.setPlayWhenReady(false);
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
        boolean endedOut = ended || playbackEnded;
        boolean errorOut = playbackError && !ended && !playbackEnded;
        // titles lined up from the paired phone play before the usual next episode
        if (endedOut && !errorOut && !sptv() && TvQueue.hasNext()) {
            playNext = false;
            TvQueue.playNextSoon(getApplicationContext());
        }

        boolean markWatched = !sptv() && shouldMarkWatched(positionMs, endedOut);
        // Mark watched once: PMS already did if it accepted a timeline past the threshold.
        boolean watchedHandled = markWatched && (serverMarkedWatched() || scrobbleWatched());
        EventData closed = new EventData();
        closed.put("ended", endedOut);
        closed.put("watchedHandled", watchedHandled);
        closed.put("positionMs", positionMs);
        closed.put("error", errorOut);
        closed.put("playNext", playNext);
        if (playNext && nextRatingKey != null && !nextRatingKey.isEmpty()) {
            closed.put("nextRatingKey", nextRatingKey);
        }
        closed.put("playPrevious", playPrevious);
        if (playPrevious && previousRatingKey != null && !previousRatingKey.isEmpty()) {
            closed.put("previousRatingKey", previousRatingKey);
        }
        if (openPersonJson != null) closed.put("openPerson", openPersonJson);
        PlayerBridge.get().setPlayerForeground(false);
        PlayerBridge.get().keepHostWebViewAlive();
        PlayerBridge.get().emit("closed", closed);
        if (markWatched) {
            pingPlexTimeline("stopped", 0L);
        } else {
            pingPlexTimeline("stopped");
        }

        // Hide the surface immediately so the WebView behind is visible while
        // Android tears this activity down — otherwise the user sees a lingering
        // black screen for up to a second on TV.
        PlayerView playerView = findViewById(R.id.player_view);
        if (playerView != null) playerView.setVisibility(View.GONE);
        View root = findViewById(android.R.id.content);
        if (root != null) root.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        try {
            getWindow().getDecorView().setBackgroundColor(android.graphics.Color.TRANSPARENT);
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }

        Intent data = new Intent();
        data.putExtra(EXTRA_ENDED, endedOut);
        data.putExtra(EXTRA_POSITION_MS, positionMs);
        data.putExtra(EXTRA_ERROR, errorOut);
        data.putExtra(EXTRA_PLAY_NEXT, playNext);
        if (playNext && nextRatingKey != null) {
            data.putExtra(EXTRA_NEXT_RATING_KEY, nextRatingKey);
        }
        data.putExtra(EXTRA_PLAY_PREVIOUS, playPrevious);
        if (playPrevious && previousRatingKey != null) {
            data.putExtra(EXTRA_PREVIOUS_RATING_KEY, previousRatingKey);
        }
        data.putExtra(EXTRA_WATCHED_HANDLED, watchedHandled);
        if (openPersonJson != null) data.putExtra(EXTRA_OPEN_PERSON, openPersonJson);
        setResult(RESULT_OK, data);

        // Always bring the WebView host forward before teardown — including
        // autoplay-next — so binge chains are not stuck on a black player
        // window while JS starts the next episode (Back was dead during that gap).
        // Next episode: cover the app (its native rails and text too) until the next player opens, so the
        // episode page does not flash up in between.
        final boolean nativeLaunch = getIntent() != null && getIntent().getBooleanExtra(EXTRA_NATIVE_LAUNCH, false);
        final String chainKey = !nativeLaunch || musicMode || liveStream ? null
            : (relatedChainKey != null ? relatedChainKey : playNext && nextRatingKey != null && !nextRatingKey.isEmpty() ? nextRatingKey
            : (playPrevious && previousRatingKey != null && !previousRatingKey.isEmpty() ? previousRatingKey : null));
        if (chainKey != null) {
            // The next title starts from here (the page is not in the loop); the app stays underneath.
            PlayerLauncher.chain(getApplicationContext(), chainKey, getIntent() != null ? getIntent().getStringExtra(EXTRA_QUEUE) : null);
        }
        final boolean sptvThen = sptv() && sptvAction != 0 && !errorOut;
        if (sptvThen) {
            // the channel plays its next programme (or the neighbouring channel) from here; the app stays underneath
            SptvController.INSTANCE.afterPlayer(getApplicationContext(), sptvChannel, sptvAction, ratingKey, sptvTarget);
        }
        if (playNext && !musicMode && !liveStream && !nativeLaunch) PlaybackCover.show();
        if (sptvThen) PlaybackCover.show(); // the next programme / channel opens under a black cover: the guide never flashes between them
        if (!musicMode && chainKey == null && !sptvThen) {
            try {
                Intent home = new Intent(this, MainActivity.class);
                home.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(home);
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }

        finish();
        try {
            overridePendingTransition(0, 0);
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        noteRemoteUse(event);
        if (NativeScreensaver.INSTANCE.playerKey(this, event)) return true;
        if (seekHoldDirection != 0 && !seekHoldRepeating && event.getAction() == KeyEvent.ACTION_DOWN
            && event.getRepeatCount() > 0) {
            int k = event.getKeyCode();
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT
                || k == KeyEvent.KEYCODE_MEDIA_REWIND || k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                seekHoldRepeating = true;
                seekHoldStartedAtMs = android.os.SystemClock.elapsedRealtime();
                mainHandler.removeCallbacks(seekHoldRunnable);
                mainHandler.post(seekHoldRunnable);
            }
        }
        // Moving along the cast strip is activity: keep the controls (and the strip) up.
        if (isEndedBoxShowing()) {
            // The session-ended box owns the remote: OK presses its button, Back closes too.
            int key = event.getKeyCode();
            if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_ESCAPE) {
                if (event.getAction() == KeyEvent.ACTION_UP) finishWithResult(false, false);
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                    || key == KeyEvent.KEYCODE_NUMPAD_ENTER || key == KeyEvent.KEYCODE_BUTTON_A) {
                View ok = findViewById(R.id.player_ended_ok);
                if (ok != null && !ok.isFocused()) ok.requestFocus();
                return super.dispatchKeyEvent(event);
            }
            return true;
        }
        if (queueView != null && queueView.getVisibility() == View.VISIBLE && !isOptionDialogShowing() && queueView.onKey(event)) return true;
        if (event.getAction() == KeyEvent.ACTION_DOWN && isCastStripFocused()) bumpChrome();
        PlayerKeyHandler.Result result = keyHandler.dispatchKeyEvent(event);
        if (result == PlayerKeyHandler.Result.SUPER) return super.dispatchKeyEvent(event);
        return result == PlayerKeyHandler.Result.HANDLED;
    }

    @Override
    public boolean onKeyLongPress(int keyCode, KeyEvent event) {
        PlayerKeyHandler.Result result = keyHandler.onKeyLongPress(keyCode);
        if (result == PlayerKeyHandler.Result.SUPER) return super.onKeyLongPress(keyCode, event);
        return result == PlayerKeyHandler.Result.HANDLED;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) backKeyAtMs = SystemClock.uptimeMillis();
        PlayerKeyHandler.Result result = keyHandler.onKeyDown(keyCode, event);
        if (result == PlayerKeyHandler.Result.SUPER) return super.onKeyDown(keyCode, event);
        return result == PlayerKeyHandler.Result.HANDLED;
    }

    private boolean isPlaybackConfirmTarget() {
        View focus = getCurrentFocus();
        if (focus == playPauseBtn || focus == seekBar) return true;
        if (focus == null) return true;
        int id = focus.getId();
        return id == R.id.player_root || id == R.id.player_view;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        PlayerKeyHandler.Result result = keyHandler.onKeyUp(keyCode);
        if (result == PlayerKeyHandler.Result.SUPER) return super.onKeyUp(keyCode, event);
        return result == PlayerKeyHandler.Result.HANDLED;
    }

    @Override
    protected void onStart() {
        super.onStart();
        remoteCurrent = this;
        PlayerBridge.get().keepHostWebViewAlive();
        leavingForOurOwnScreen = false;
        if (player != null && !userPaused) player.setPlayWhenReady(true);
        if (finishing) return;
    }

    /** A paused video idles into the screensaver, like Home does; music keeps its own screens. */
    private void armPausedScreensaver() {
        NativeScreensaver.INSTANCE.playerPaused(this, () -> player != null && !player.getPlayWhenReady() && userPaused
            && !finishing && !minimized && !musicMode && !isEndedBoxShowing() && !inPictureInPicture());
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && player != null) armPausedScreensaver();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!notedKey.isEmpty()) notePlayback(true);
        NativeScreensaver.INSTANCE.playerGone(this);
        // The window's close button stops the activity while it is still a window: end playback
        // properly (position saved) instead of leaving a film playing with nothing on screen.
        if (player != null && !finishing && !minimized && inPictureInPicture()) {
            finishWithResult(false, false);
            return;
        }
        if (player != null && !finishing && !minimized && !isInPictureInPictureMode()) {
            try {
                player.pause();
                emitProgress("paused");
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
    }

    @Override
    protected void onDestroy() {
        if (remoteCurrent == this) remoteCurrent = null;
        creditsSearchCancel.set(true);
        com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.INSTANCE.setPeerAction(null);
        com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.INSTANCE.playerGone();
        nativeLiveRelease();
        unregisterPipReceiver();
        PlayerBridge.get().detachActivity(this);
        if (faceEngine != null) faceEngine.shutdown();
        // The face model and detectors are only for the player: free them for browsing.
        WhoIsOnScreen.release();
        castPhotos.clear();
        logoLoadGeneration += 1;
        pendingLogoUrl = "";
        loadedLogoUrl = "";
        try {
            logoExecutor.shutdownNow();
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        mainHandler.removeCallbacksAndMessages(null);
        sessionController.release();
        PlayerView playerView = findViewById(R.id.player_view);
        if (playerView != null) playerView.setPlayer(null);
        if (menuScrim != null) menuScrim.setVisibility(View.GONE);
        if (menuList != null) menuList.removeAllViews();
        final ExoPlayer exiting = player;
        player = null;
        super.onDestroy();
        if (exiting != null) {
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    exiting.release();
                } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            });
        }
    }
}
