package com.servermanagerportal.mediaplayer;

import android.view.KeyEvent;

/**
 * Remote / keyboard handling for {@link PlayerActivity}: Back, OK, D-pad, media keys
 * and the long-press stats overlay. Decides what each key does in the current player
 * state; the activity performs it through {@link Host} and forwards to Android when
 * the result is {@link Result#SUPER}.
 */
final class PlayerKeyHandler {
    /** What the activity's key override should return. */
    enum Result {
        /** Consumed: return true. */
        HANDLED,
        /** Not consumed and not forwarded: return false. */
        IGNORED,
        /** Let Android handle it: return super.onKey…(). */
        SUPER
    }

    /** Player state and actions the key rules need. */
    interface Host {
        boolean isOptionDialogShowing();

        void popMenuOrClose();

        boolean isStatsKey(int keyCode);

        boolean statsVisible();

        void toggleStatsOverlay();

        void hideStatsOverlay();

        boolean chromeVisible();

        void setChromeVisible(boolean visible);

        void bumpChrome();

        boolean seekHoldActive();

        void startSeekHold(int direction);

        void stopSeekHold();

        boolean isUpNextVisible();

        boolean isUpNextFocused();

        void focusUpNextControls();

        /** The small end-of-video button is up (next episode / Skip credits). */
        boolean isNextPillVisible();

        /** Down on the button: the next episode's details, or More like this on a film. */
        void openUpNextStrip();

        void closeUpNextStrip();

        void dismissNextPill();

        /** The More like this posters fill the screen. */
        boolean isEndScreenVisible();

        void closeEndScreen();

        /** playbackEnded, or the player reports STATE_ENDED. */
        boolean playbackEndedNow();

        boolean musicMode();

        void finishWithResult(boolean ended, boolean playNext);

        void minimizeToBrowse();

        /** Focus is on Play/Pause, the seek bar, or nothing in particular. */
        boolean isPlaybackConfirmTarget();

        boolean hasChapters();

        void skipChapter(int direction);

        void skipNextFromPlugin();

        void finishForPlayPrevious();

        /** Playing a Live TV channel (no seeking, no next/previous item). */
        boolean liveMode();

        /** An SPTV channel is playing: CH+ / CH- step between SPTV channels. */
        boolean sptvMode();

        /** OK on a playing SPTV channel: shows the now / next banner first. True when it did (so the controls stay down). */
        boolean sptvOkBanner();

        void sptvChannelStep(int direction);

        /** A number key while an SPTV channel plays: typing a channel number. */
        void sptvDigit(int digit);

        /** Back to the channel watched before this one. */
        void sptvLastChannel();

        /** Show the now and next strip. */
        void sptvInfo();

        /** Live TV: ask JS to tune the next (+1) or previous (-1) channel. */
        void liveChannelStep(int direction);

        void showSettingsRoot();

        void applyPlayPause(boolean play);

        void togglePlayPause();

        /** Playing, with the setting on: OK with the controls hidden only brings them up. */
        boolean okShowsControlsFirst();

        void focusPlayPauseButton();

        boolean isSeekBarFocused();

        boolean hasSettingsButton();

        /** OK on a visible skip-intro / skip-credits chip. */
        boolean trySkipFromRemote();

        /**
         * Controls showing but nothing visible has focus (the remote would go nowhere): put it
         * on Play/Pause. True when it moved focus.
         */
        boolean ensureControlFocus();

        /** Controls showing with focus on none of them: Left / Right still seek. */
        boolean seekKeysFree();

        /** Who's on screen labels are drawn over the paused picture. */
        boolean facesVisible();

        /** Names are up and the controls hidden: Left / Right pick a face, OK opens it. */
        boolean facesNamed();

        void stepFace(int direction);

        /** OK on a picked face. False when none is picked (OK then resumes as usual). */
        boolean openPickedFace();

        /** Hold OK on a picked face: "Who is this?" to name or correct it. */
        boolean tagPickedFace();

        void clearFaces();

        /** Cast strip under the transport row (second Down). */
        boolean castStripVisible();

        boolean castStripFocused();

        boolean canOpenCastStrip();

        void showCastStrip();

        /** Close the strip and put focus back on Play/Pause. */
        void hideCastStrip();
    }

    private final Host host;
    /** Swallow the key-up that ends a long press. */
    private boolean confirmLongPress;
    /**
     * OK / play-pause went down in this player. The press on Watch that opens the player
     * goes down in the browse screen and can release here; that release must not pause.
     */
    private boolean confirmDownSeen;

    PlayerKeyHandler(Host host) {
        this.host = host;
    }

    private static boolean isConfirm(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_CENTER
            || keyCode == KeyEvent.KEYCODE_ENTER
            || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    Result dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (host.isOptionDialogShowing()) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    host.popMenuOrClose();
                }
                return Result.HANDLED;
            }
            return Result.SUPER;
        }
        boolean confirm = isConfirm(keyCode);
        boolean mediaToggle = keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        if ((confirm || mediaToggle)
            && event.getAction() == KeyEvent.ACTION_DOWN
            && event.getRepeatCount() == 0) {
            confirmDownSeen = true;
            event.startTracking();
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN && host.isStatsKey(keyCode)) {
            host.toggleStatsOverlay();
            return Result.HANDLED;
        }
        return Result.SUPER;
    }

    /**
     * Back from the remote. Older Android sends it as a key (onKeyDown); Android 16 apps get it
     * only through the back dispatcher, which by default just closed the player: the controls,
     * menus, cast strip and face labels never got their Back. Both paths land here.
     */
    Result onBack() {
        if (host.isOptionDialogShowing()) {
            host.popMenuOrClose();
            return Result.HANDLED;
        }
        host.stopSeekHold();
        if (host.isEndScreenVisible()) {
            host.closeEndScreen();
            return Result.HANDLED;
        }
        if (host.isUpNextVisible() && !host.chromeVisible()) {
            host.closeUpNextStrip();
            return Result.HANDLED;
        }
        if (host.castStripVisible()) {
            host.hideCastStrip();
            host.bumpChrome();
            return Result.HANDLED;
        }
        if (!host.chromeVisible() && host.facesVisible()) {
            host.clearFaces();
            return Result.HANDLED;
        }
        if (host.chromeVisible()) {
            host.setChromeVisible(false);
            if (host.isUpNextVisible()) host.focusUpNextControls();
            return Result.HANDLED;
        }
        if (host.isNextPillVisible()) {
            host.dismissNextPill();
            return Result.HANDLED;
        }
        if (host.playbackEndedNow()) {
            host.finishWithResult(true, false);
            return Result.HANDLED;
        }
        if (host.statsVisible()) {
            host.hideStatsOverlay();
            return Result.HANDLED;
        }
        if (host.musicMode()) {
            host.minimizeToBrowse();
            return Result.HANDLED;
        }
        host.finishWithResult(false, false);
        return Result.HANDLED;
    }

    Result onKeyLongPress(int keyCode) {
        if (isConfirm(keyCode) && host.facesNamed() && host.tagPickedFace()) {
            confirmLongPress = true;
            return Result.HANDLED;
        }
        if (isConfirm(keyCode) || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            confirmLongPress = true;
            host.toggleStatsOverlay();
            return Result.HANDLED;
        }
        return Result.SUPER;
    }

    Result onKeyDown(int keyCode, KeyEvent event) {
        if (host.isOptionDialogShowing()) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                if (event.getRepeatCount() == 0) host.popMenuOrClose();
                return Result.HANDLED;
            }
            return Result.SUPER;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            return onBack();
        }

        boolean mediaToggle = keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        boolean mediaPlay = keyCode == KeyEvent.KEYCODE_MEDIA_PLAY;
        boolean mediaPause = keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE;
        boolean confirm = isConfirm(keyCode);

        // The poster screen owns the remote: the D-pad walks the posters, OK opens one.
        if (host.isEndScreenVisible()) {
            boolean walk = keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
            return walk || confirm ? Result.SUPER : Result.HANDLED;
        }

        if ((confirm || mediaToggle) && host.isPlaybackConfirmTarget()) {
            event.startTracking();
            return Result.HANDLED;
        }

        if (keyCode == KeyEvent.KEYCODE_MEDIA_STOP) {
            host.finishWithResult(false, false);
            return Result.HANDLED;
        }
        if (host.sptvMode()) {
            // SPTV: CH+ / CH- (and, with the controls hidden, Up / Down) change channel; next / previous do too.
            boolean channelKey = keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN
                || keyCode == KeyEvent.KEYCODE_MEDIA_NEXT || keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            int digit = keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9 ? keyCode - KeyEvent.KEYCODE_0
                : keyCode >= KeyEvent.KEYCODE_NUMPAD_0 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9 ? keyCode - KeyEvent.KEYCODE_NUMPAD_0 : -1;
            if (digit >= 0) { if (event.getRepeatCount() == 0) host.sptvDigit(digit); return Result.HANDLED; }
            if (keyCode == KeyEvent.KEYCODE_LAST_CHANNEL) { if (event.getRepeatCount() == 0) host.sptvLastChannel(); return Result.HANDLED; }
            if (keyCode == KeyEvent.KEYCODE_INFO) { if (event.getRepeatCount() == 0) host.sptvInfo(); return Result.HANDLED; }
            boolean dpadChannel = keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN; // always: the controls open with OK, Up / Down are the channel keys
            if (channelKey || dpadChannel) {
                host.sptvChannelStep(keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_MEDIA_NEXT || keyCode == KeyEvent.KEYCODE_DPAD_UP ? 1 : -1);
                return Result.HANDLED;
            }
        }
        if (host.liveMode()) {
            // Live TV: CH+/CH- and next/previous change channel. With the OSD hidden,
            // Up/Down do too (Up = next channel), like a TV.
            boolean channelKey = keyCode == KeyEvent.KEYCODE_CHANNEL_UP
                || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN
                || keyCode == KeyEvent.KEYCODE_MEDIA_NEXT
                || keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            boolean dpadChannel = !host.chromeVisible()
                && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN);
            if (channelKey || dpadChannel) {
                boolean up = keyCode == KeyEvent.KEYCODE_CHANNEL_UP
                    || keyCode == KeyEvent.KEYCODE_MEDIA_NEXT
                    || keyCode == KeyEvent.KEYCODE_DPAD_UP;
                host.liveChannelStep(up ? 1 : -1);
                return Result.HANDLED;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT || keyCode == KeyEvent.KEYCODE_CHANNEL_UP) {
            if (host.hasChapters()) host.skipChapter(1);
            else host.skipNextFromPlugin();
            return Result.HANDLED;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN) {
            if (host.hasChapters()) host.skipChapter(-1);
            else host.finishForPlayPrevious();
            return Result.HANDLED;
        }

        // Who's on screen: with names up, Left / Right walk between faces instead of seeking.
        // Up / Down still bring the controls (and their seek bar) back.
        if (host.facesNamed()
            && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            host.stepFace(keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
            return Result.HANDLED;
        }

        boolean seekLeft = keyCode == KeyEvent.KEYCODE_MEDIA_REWIND || keyCode == KeyEvent.KEYCODE_DPAD_LEFT;
        boolean seekRight = keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
        // Hold already running: swallow key *repeats* so chrome focus cannot steal them.
        // A fresh DOWN (repeatCount == 0) means the previous UP was lost — restart the hold
        // or the play bar only seeks once until chrome is toggled.
        if (host.seekHoldActive() && (seekLeft || seekRight)) {
            if (event.getRepeatCount() > 0) return Result.HANDLED;
            host.startSeekHold(seekLeft ? -1 : 1);
            return Result.HANDLED;
        }

        if (!host.chromeVisible()) {
            // Up-next card: D-pad must move between its buttons, not open the OSD / seek.
            if (host.isUpNextVisible()) {
                if (!host.isUpNextFocused()) host.focusUpNextControls();
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                    || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    || keyCode == KeyEvent.KEYCODE_DPAD_UP
                    || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        return Result.SUPER;
                    }
                    return Result.HANDLED;
                }
                if (confirm) {
                    // Let onKeyUp / the focused button handle OK — do not toggle play/pause.
                    return Result.SUPER;
                }
                if (keyCode == KeyEvent.KEYCODE_MENU) {
                    host.bumpChrome();
                    host.showSettingsRoot();
                    return Result.HANDLED;
                }
            }
            if (mediaPause) {
                host.applyPlayPause(false);
                return Result.HANDLED;
            }
            if (mediaPlay) {
                host.applyPlayPause(true);
                return Result.HANDLED;
            }
            if (host.isNextPillVisible()) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    host.openUpNextStrip();
                    return Result.HANDLED;
                }
                if (mediaToggle) {
                    host.togglePlayPause();
                    return Result.HANDLED;
                }
            }
            if (seekLeft || seekRight) {
                if (event.getRepeatCount() == 0) host.startSeekHold(seekLeft ? -1 : 1);
                return Result.HANDLED;
            }
            if (keyCode == KeyEvent.KEYCODE_MENU) {
                host.bumpChrome();
                host.showSettingsRoot();
                return Result.HANDLED;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                host.bumpChrome();
                host.focusPlayPauseButton();
                return Result.HANDLED;
            }
            return Result.SUPER;
        }

        // Chrome visible but up-next is on screen — keep focus on the card, don't refill OSD timer onto Play.
        if (host.isUpNextVisible() && host.isUpNextFocused()) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || confirm) {
                return Result.SUPER;
            }
        }

        boolean dpad = keyCode == KeyEvent.KEYCODE_DPAD_UP
            || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
            || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
            || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
        if ((seekLeft || seekRight) && host.seekKeysFree()) {
            if (event.getRepeatCount() == 0) host.startSeekHold(seekLeft ? -1 : 1);
            return Result.HANDLED;
        }
        if (dpad && host.ensureControlFocus()) {
            host.bumpChrome();
            return Result.HANDLED;
        }

        // Cast strip: a second Down from the transport row opens it; Up, Down or Back close it.
        if (host.castStripFocused()) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                host.hideCastStrip();
                host.bumpChrome();
                return Result.HANDLED;
            }
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && host.canOpenCastStrip()) {
            host.showCastStrip();
            host.bumpChrome();
            return Result.HANDLED;
        }

        host.bumpChrome();
        boolean seekFocused = host.isSeekBarFocused();
        if (mediaPause) {
            host.applyPlayPause(false);
            return Result.HANDLED;
        }
        if (mediaPlay) {
            host.applyPlayPause(true);
            return Result.HANDLED;
        }
        if (mediaToggle) {
            host.togglePlayPause();
            return Result.HANDLED;
        }
        if (seekFocused && (seekLeft || seekRight)) {
            // SeekBar OnKeyListener handles hold; avoid double-seek here.
            return Result.IGNORED;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_REWIND || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            if (event.getRepeatCount() == 0) {
                host.startSeekHold(keyCode == KeyEvent.KEYCODE_MEDIA_REWIND ? -1 : 1);
            }
            return Result.HANDLED;
        }
        if (keyCode == KeyEvent.KEYCODE_MENU && host.hasSettingsButton()) {
            host.showSettingsRoot();
            return Result.HANDLED;
        }
        return Result.SUPER;
    }

    Result onKeyUp(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT
            || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
            || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND
            || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            host.stopSeekHold();
        }
        boolean mediaToggle = keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        boolean confirm = isConfirm(keyCode);
        if (confirm || mediaToggle) {
            boolean downSeen = confirmDownSeen;
            confirmDownSeen = false;
            if (confirmLongPress) {
                confirmLongPress = false;
                return Result.HANDLED;
            }
            if (host.isOptionDialogShowing()) return Result.SUPER;
            // Up-next Play now / Watch credits must receive OK — never toggle the OSD.
            if (host.isUpNextVisible()) {
                if (!host.isUpNextFocused()) host.focusUpNextControls();
                if (host.isUpNextFocused() || !host.isPlaybackConfirmTarget()) {
                    return Result.SUPER;
                }
            }
            if (!host.isPlaybackConfirmTarget()) return Result.SUPER;
            if (!downSeen) return Result.HANDLED;
            if (confirm && !host.chromeVisible() && host.sptvOkBanner()) return Result.HANDLED;
            if (!host.chromeVisible() && confirm && host.trySkipFromRemote()) return Result.HANDLED;
            if (confirm && host.facesNamed() && host.openPickedFace()) return Result.HANDLED;
            // Look without stopping: the first OK shows the controls and info, with the remote
            // on Play/Pause. The play/pause key still pauses straight away.
            if (confirm && !host.chromeVisible() && !host.facesNamed() && !host.musicMode()
                && host.okShowsControlsFirst()) {
                host.bumpChrome();
                host.focusPlayPauseButton();
                return Result.HANDLED;
            }
            host.togglePlayPause();
            return Result.HANDLED;
        }
        return Result.SUPER;
    }
}
