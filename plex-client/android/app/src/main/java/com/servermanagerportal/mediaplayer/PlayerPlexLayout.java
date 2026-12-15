package com.servermanagerportal.mediaplayer;

import android.animation.AnimatorInflater;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Settings → Plex Video Player Layout. Rearranges the player's own views (nothing is rebuilt) to the official Plex
 * player: logo, one details line and format pills at the top left, clock and end time at the top right, the
 * previous / next / subtitles / audio / settings buttons above a thick progress bar with the times under it, and
 * the cast strip still opening on Down. The play button stays
 * in the tree but invisible: anything that asked it for focus lands on the progress bar instead (OK pauses there).
 */
final class PlayerPlexLayout {
    interface Host {
        void openAudio();
    }

    private final Activity a;
    private final Host host;
    private final float d;

    private LinearLayout chipsRow;
    private TextView modeChip, videoChip, audioChip, subChip;
    private View chrome;
    private SeekBar seek;
    private ImageButton audioBtn;

    PlayerPlexLayout(Activity a, Host host) {
        this.a = a;
        this.host = host;
        this.d = a.getResources().getDisplayMetrics().density;
    }

    private int dp(float v) { return Math.round(v * d); }

    private <T extends View> T find(int id) { return a.findViewById(id); }

    void apply() {
        chrome = find(R.id.player_chrome);
        seek = find(R.id.player_seek);
        ViewGroup chromeGroup = (ViewGroup) chrome;
        chrome.setPadding(dp(36), chrome.getPaddingTop(), dp(36), dp(30));

        // ---- top left: logo, one details line, format pills
        View top = find(R.id.player_top);
        top.setPadding(dp(36), dp(26), top.getPaddingRight(), top.getPaddingBottom());
        View logo = find(R.id.player_logo);
        if (logo != null) {
            ViewGroup.LayoutParams lp = logo.getLayoutParams();
            lp.height = dp(44);
            logo.setLayoutParams(lp);
        }
        TextView details = find(R.id.player_details);
        if (details != null) {
            details.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            ((ViewGroup.MarginLayoutParams) details.getLayoutParams()).topMargin = dp(8);
            ViewGroup titleBlock = (ViewGroup) details.getParent();
            chipsRow = new LinearLayout(a);
            chipsRow.setOrientation(LinearLayout.HORIZONTAL);
            chipsRow.setGravity(Gravity.CENTER_VERTICAL);
            chipsRow.setVisibility(View.GONE);
            modeChip = pill();
            videoChip = pill();
            audioChip = pill();
            subChip = pill();
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = dp(10);
            titleBlock.addView(chipsRow, titleBlock.indexOfChild(details) + 1, rowLp);
        }

        // ---- top right: plain clock with the end time under it
        TextView clock = find(R.id.player_clock);
        TextView ends = find(R.id.player_ends_at);
        ViewGroup topEnd = find(R.id.player_top_end);
        if (topEnd != null) {
            FrameLayout.LayoutParams tl = (FrameLayout.LayoutParams) topEnd.getLayoutParams();
            tl.topMargin = dp(26);
            tl.setMarginEnd(dp(36));
            topEnd.setLayoutParams(tl);
            if (topEnd instanceof LinearLayout) ((LinearLayout) topEnd).setGravity(Gravity.END);
        }
        if (clock != null) {
            // the same grey pill as Home's clock, right-aligned over the end time
            clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        }
        if (ends != null && topEnd != null && ends.getParent() instanceof ViewGroup) {
            ((ViewGroup) ends.getParent()).removeView(ends);
            LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            el.topMargin = dp(6);
            ends.setBackgroundResource(R.drawable.player_clock_pill);
            ends.setPadding(dp(10), dp(5), dp(10), dp(5));
            ends.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            ends.setTextColor(0xE6FFFFFF);
            ends.setGravity(Gravity.CENTER);
            topEnd.addView(ends, 1, el);
        }

        // ---- bottom: buttons row above the bar, times under it
        View seekFrame = (View) seek.getParent();
        LinearLayout buttons = new LinearLayout(a);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        buttons.setClipChildren(false);
        buttons.setClipToPadding(false);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.bottomMargin = dp(2);
        chromeGroup.addView(buttons, chromeGroup.indexOfChild(seekFrame), bl);

        ImageButton prev = find(R.id.player_prev_episode);
        ImageButton next = find(R.id.player_next_episode);
        ImageButton subs = find(R.id.player_subs_quick);
        ImageButton settings = find(R.id.player_settings);
        audioBtn = new ImageButton(a);
        audioBtn.setId(View.generateViewId());
        audioBtn.setImageResource(R.drawable.ic_player_audio);
        audioBtn.setContentDescription(a.getString(R.string.player_audio));
        audioBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        audioBtn.setBackgroundResource(R.drawable.player_control_icon_bg);
        audioBtn.setImageTintList(a.getColorStateList(R.color.player_transport_icon));
        audioBtn.setFocusable(true);
        audioBtn.setOnClickListener(v -> host.openAudio());
        try {
            audioBtn.setStateListAnimator(AnimatorInflater.loadStateListAnimator(a, R.animator.player_focus_scale));
        } catch (Exception ignored) { SpLog.swallowed(ignored); }
        ImageButton[] order = { prev, next, subs, audioBtn, settings };
        for (ImageButton b : order) {
            if (b == null) continue;
            if (b.getParent() instanceof ViewGroup) ((ViewGroup) b.getParent()).removeView(b);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(42), dp(42));
            p.setMarginStart(dp(4));
            p.setMarginEnd(0);
            b.setPadding(dp(13), dp(13), dp(13), dp(13));
            b.setMinimumWidth(dp(42));
            b.setMinimumHeight(dp(42));
            b.setNextFocusLeftId(View.NO_ID);
            b.setNextFocusRightId(View.NO_ID);
            b.setNextFocusDownId(seek.getId());
            b.setNextFocusUpId(View.NO_ID);
            buttons.addView(b, p);
        }
        buttons.setPadding(0, 0, dp(2), 0);
        seek.setNextFocusUpId(subs != null ? subs.getId() : View.NO_ID);
        seek.setProgressDrawable(a.getDrawable(R.drawable.player_seek_progress_plex));
        seek.setThumb(a.getDrawable(R.drawable.player_seek_thumb_plex));
        seek.setThumbOffset(dp(13));
        seek.setNextFocusDownId(View.NO_ID);

        // the old transport row is now only the times under the bar
        View play = find(R.id.player_play_pause);
        if (play != null) {
            ViewGroup.LayoutParams pl = play.getLayoutParams();
            pl.width = 1;
            pl.height = 1;
            play.setLayoutParams(pl);
            play.setMinimumWidth(0);
            play.setMinimumHeight(0);
            play.setAlpha(0f);
            play.setNextFocusUpId(View.NO_ID);
            play.setNextFocusLeftId(View.NO_ID);
            play.setNextFocusRightId(View.NO_ID);
            play.setOnFocusChangeListener((v, has) -> { if (has && seek != null) seek.post(() -> seek.requestFocus()); });
        }
        int[] gone = { R.id.player_osd_badges, R.id.player_buffer_label, R.id.player_speed_label, R.id.player_seek_back,
            R.id.player_seek_fwd, R.id.player_chapters_quick, R.id.player_chapter_label };
        for (int id : gone) {
            View v = find(id);
            if (v == null) continue;
            if ((id == R.id.player_chapters_quick || id == R.id.player_buffer_label || id == R.id.player_chapter_label || id == R.id.player_speed_label) && v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
            else v.setVisibility(View.GONE);
        }
        TextView time = find(R.id.player_time);
        TextView rem = find(R.id.player_remaining);
        if (time != null) {
            time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            ((ViewGroup.MarginLayoutParams) time.getLayoutParams()).setMarginStart(dp(9));
        }
        if (rem != null) {
            rem.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            ((ViewGroup.MarginLayoutParams) rem.getLayoutParams()).setMarginEnd(dp(9));
        }
    }

    private TextView pill() {
        TextView t = new TextView(a);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        t.setTextColor(0xE6FFFFFF);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        t.setPadding(dp(9), dp(4), dp(9), dp(4));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xCC1C1C1C);
        g.setStroke(Math.max(1, dp(0.5f)), 0x40FFFFFF);
        g.setCornerRadius(dp(4));
        t.setBackground(g);
        t.setVisibility(View.GONE);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMarginEnd(dp(6));
        chipsRow.addView(t, p);
        return t;
    }

    // ---------------------------------------------------------------- text

    private static final Pattern HM = Pattern.compile("^(\\d+)h(?:\\s*(\\d+)m)?$");
    private static final Pattern MIN = Pattern.compile("^(\\d+)m$");

    /** "S2 • E1 • Face the Press • Sep 15, 1970 • 30 minutes" from the player's own pieces. */
    String detailsLine(String code, String name, String details) {
        List<String> out = new ArrayList<>();
        String c = code == null ? "" : code.trim();
        if (!c.isEmpty()) {
            Matcher m = Pattern.compile("^(S\\d+)\\s*[·•.\\-]?\\s*(E\\d+.*)$", Pattern.CASE_INSENSITIVE).matcher(c);
            if (m.matches()) { out.add(m.group(1)); out.add(m.group(2)); } else out.add(c);
        }
        if (name != null && !name.trim().isEmpty()) out.add(name.trim());
        if (details != null) {
            for (String bit : details.split("\\s*·\\s*")) {
                String b = bit.trim();
                if (b.isEmpty()) continue;
                Matcher hm = HM.matcher(b);
                Matcher mm = MIN.matcher(b);
                if (hm.matches()) {
                    int h = Integer.parseInt(hm.group(1));
                    String s = h + (h == 1 ? " hour" : " hours");
                    if (hm.group(2) != null) { int mi = Integer.parseInt(hm.group(2)); if (mi > 0) s += " " + mi + (mi == 1 ? " minute" : " minutes"); }
                    out.add(s);
                } else if (mm.matches()) {
                    int mi = Integer.parseInt(mm.group(1));
                    out.add(mi + (mi == 1 ? " minute" : " minutes"));
                } else out.add(b);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String s : out) { if (sb.length() > 0) sb.append(" • "); sb.append(s); }
        return sb.toString();
    }

    /** Pills under the details: delivery, picture, audio, subtitles. An empty string hides that pill. */
    void chips(String mode, String video, String audioLang, String audio, String subtitle) {
        if (chipsRow == null) return;
        set(modeChip, mode);
        set(videoChip, video);
        String au = ((audioLang == null ? "" : audioLang.trim()) + " " + (audio == null ? "" : audio.trim())).trim();
        set(audioChip, au);
        set(subChip, subtitle);
        boolean any = modeChip.getVisibility() == View.VISIBLE || videoChip.getVisibility() == View.VISIBLE
            || audioChip.getVisibility() == View.VISIBLE || subChip.getVisibility() == View.VISIBLE;
        chipsRow.setVisibility(any ? View.VISIBLE : View.GONE);
    }

    private static void set(TextView t, String s) {
        if (s == null || s.trim().isEmpty()) { t.setVisibility(View.GONE); return; }
        if (!s.contentEquals(t.getText())) t.setText(s);
        t.setVisibility(View.VISIBLE);
    }

    void hideDetailsExtras(View epRow) { if (epRow != null) epRow.setVisibility(View.GONE); }
}
