package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

/**
 * The remote can never be left with nothing to move, on any screen.
 *
 * Each section (menu, library header, grid, rows, title page, settings...) hands the remote on by blocking its own
 * focus ({@code setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS)}) and sending an event; the receiver then focuses
 * itself. If the receiver does not take it (a race, a page that closed, a row that went away) Android focus stays
 * stranded inside the blocked section: no focus ring anywhere, and presses do nothing. In normal use the focused
 * view never sits under a blocked section (checked on every screen), so that, no focus, or focus on a hidden view,
 * means focus was lost.
 *
 * Checked a moment after every press (so the ring comes back by itself) and on the next D-pad press. Recovery goes to
 * the page on screen through its own focus entry (title page, settings, search, library grid, Home rows); when focus
 * was lost inside the page itself (it handed off and nothing took it, usually Left to the menu) the side menu first.
 * Nothing is checked while a dialog, menu, What's New, the screensaver or the player has the remote.
 */
final class NativeFocusGuard {
    private NativeFocusGuard() {}

    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static java.lang.ref.WeakReference<Activity> act = new java.lang.ref.WeakReference<>(null);
    private static final Runnable check = () -> {
        Activity a = act.get();
        if (a == null || a.isFinishing()) return;
        String why = lost(a);
        if (why != null) recover(a, why + " after a press");
    };

    private static View rest;

    /** A 1-px focusable view where Android puts the remote when nothing else will take it (window start, a screen that closed). */
    static void addRest(ViewGroup root) {
        rest = new View(root.getContext());
        rest.setFocusable(true);
        rest.setFocusableInTouchMode(true);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            rest.setDefaultFocusHighlightEnabled(false);
            rest.setFocusedByDefault(true);
        }
        root.addView(rest, new ViewGroup.LayoutParams(1, 1));
    }

    static boolean resting(View f) { return f != null && f == rest; }

    /**
     * A screen let go of the remote without naming who takes it (it closed, a page left): it rests, and if no screen
     * has picked it up a moment later, the page on screen gets it.
     */
    static void handBack(Activity activity) {
        if (rest == null) return;
        if (!rest.requestFocus(View.FOCUS_DOWN, null)) rest.requestFocus();
        act = new java.lang.ref.WeakReference<>(activity);
        restedAt = android.os.SystemClock.uptimeMillis();
        ui.removeCallbacks(check);
        ui.postDelayed(check, 400);
    }

    private static boolean navKey(int code) {
        return code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
            || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
            || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
            || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
    }

    private static int swallowUp = -1;
    private static long strandedSince;
    private static long restedAt;
    private static long busySince, busySeen;

    /**
     * Before a key is handled (no dialog/menu has taken it, the player is not up). True when the press found nothing
     * focused at all and was used to put focus back (its key-up is swallowed too, so OK does not then open something).
     */
    static boolean onKey(Activity activity, KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_UP && event.getKeyCode() == swallowUp) { swallowUp = -1; return true; }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        act = new java.lang.ref.WeakReference<>(activity);
        // a moment after any press: a hand-off that nobody took shows no ring, so put it back without waiting for another press
        ui.removeCallbacks(check);
        ui.postDelayed(check, 650);
        if (!navKey(event.getKeyCode())) return false;
        String why = lost(activity);
        if (why == null) { strandedSince = 0; return false; }
        long now = android.os.SystemClock.uptimeMillis();
        if (strandedSince == 0) strandedSince = now;
        if (why.startsWith("resting") && now - restedAt < 400) {
            // mid hand-over (Home <-> menu takes a moment): a quick press waits for it, instead of the remote being forced somewhere
            ui.removeCallbacks(check);
            ui.postDelayed(check, 450);
            swallowUp = event.getKeyCode();
            return true;
        }
        // (someone hammering the remote because it is stuck must not keep putting the check off: after a moment, act now)
        if ((why.startsWith("stranded") || why.startsWith("on a list")) && now - strandedSince < 900) {
            // the section holding it may still pass this press on (a slow hand-off): let it, and check again shortly after
            ui.removeCallbacks(check);
            ui.postDelayed(check, 300);
            return false;
        }
        boolean ok = recover(activity, why + " on " + KeyEvent.keyCodeToString(event.getKeyCode()));
        strandedSince = 0;
        if (ok) swallowUp = event.getKeyCode();
        return ok;
    }

    /** Why focus counts as lost, or null when it is fine (or something else has the remote now). */
    private static String lost(Activity a) {
        if (PlayerBridge.get().isPlayerForeground()) return null;
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null) return null;
        for (int i = 0; i < content.getChildCount(); i++) {
            View c = content.getChildAt(i);
            if (c.getVisibility() == View.VISIBLE && (c instanceof NativeDialogView || c instanceof NativeMenuView
                || c instanceof NativeWhatsNewView || c instanceof NativeScreensaverView || c instanceof NativeLibrariesView || c instanceof NativeProfileView)) return null;
        }
        // a Home menu row is at work: the card gets the remote back when it is done. Only for so long: a row that never
        // finished used to switch this whole check off until the app was restarted.
        if (NativeNavigator.getGhostBusy()) {
            long now = android.os.SystemClock.uptimeMillis();
            if (busySince == 0 || now - busySeen > 5000) busySince = now;
            busySeen = now;
            if (now - busySince < 10_000) return null;
        } else busySince = 0;
        if (!anyPage(content)) return null; // still starting up: nothing to give it to yet
        View f = a.getCurrentFocus();
        if (f == null) return "no focus";
        if (!f.isShown()) return "focus on a hidden " + f.getClass().getSimpleName();
        if (f == rest) return "resting";
        ViewGroup blocked = blockedSection(f);
        if (blocked != null) return "stranded in " + blocked.getClass().getSimpleName();
        // the list itself has the remote instead of one of its cards (rows redrawn under it): no ring, arrows do nothing
        if (f instanceof androidx.recyclerview.widget.RecyclerView && ((androidx.recyclerview.widget.RecyclerView) f).getChildCount() > 0) return "on a list, no card";
        // Home's picture stays behind a title page or Settings: the remote down there moves things nobody can see
        if (within(f, NativeHomeView.class) && (find(content, NativePageView.class) != null || find(content, NativeSettingsView.class) != null)) return "behind the page";
        return null;
    }

    private static boolean within(View f, Class<?> cls) {
        for (View v = f; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) if (cls.isInstance(v)) return true;
        return false;
    }

    private static ViewGroup blockedSection(View f) {
        ViewGroup hit = null;
        for (ViewParent p = f.getParent(); p instanceof ViewGroup; p = p.getParent()) {
            ViewGroup g = (ViewGroup) p;
            if (g.getId() == android.R.id.content) break;
            if (g.getDescendantFocusability() == ViewGroup.FOCUS_BLOCK_DESCENDANTS) hit = g;
        }
        return hit;
    }

    @SuppressWarnings("unchecked")
    private static <T extends View> T find(View v, Class<T> cls) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (cls.isInstance(v)) return v.isShown() ? (T) v : null;
        if (!(v instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) v;
        for (int i = g.getChildCount() - 1; i >= 0; i--) {
            T t = find(g.getChildAt(i), cls);
            if (t != null) return t;
        }
        return null;
    }

    private static boolean anyPage(ViewGroup content) {
        return find(content, NativePageView.class) != null || find(content, NativeSettingsView.class) != null
            || find(content, NativeSearchView.class) != null || find(content, NativeLibManager.class) != null
            || find(content, NativeBrowseGrid.class) != null || find(content, NativeHomeView.class) != null;
    }

    /** The page on screen takes the remote through its own way in (which also restores where it was). */
    private static boolean focusPage(ViewGroup content) {
        NativeHomePlugin plugin = NativeHomePlugin.instance;
        if (plugin == null) return false;
        if (find(content, NativePageView.class) != null) { plugin.focusPageNative(); return true; }
        if (find(content, NativeSettingsView.class) != null) { plugin.focusSettingsKey(""); return true; }
        if (find(content, NativeSearchView.class) != null) { plugin.focusSearchNative(""); return true; }
        NativeLibManager libs = find(content, NativeLibManager.class);
        if (libs != null) { libs.focusKey(""); return true; }
        if (find(content, NativeBrowseGrid.class) != null) { plugin.focusBrowseKey(NativeBrowse.INSTANCE.getLastCard()); return true; }
        if (find(content, NativeHomeView.class) != null) { plugin.focusRowsNative(); return true; }
        return false;
    }

    /** Whether [f] is inside the page itself (title page, settings... or the Home / library rows), not the menu or a header. */
    private static boolean inPage(View f) {
        for (View v = f; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            if (v instanceof NativePageView || v instanceof NativeSettingsView || v instanceof NativeSearchView
                || v instanceof NativeLibManager || v instanceof NativeBrowseGrid || v instanceof NativeHomeView) return true;
        }
        return false;
    }

    private static boolean recover(Activity a, String why) {
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null) return false;
        View f = a.getCurrentFocus();
        String how = null;
        try {
            // lost inside the page: it let go (nearly always Left to the menu) and nothing took it
            if (f != null && inPage(f) && !why.startsWith("on a list") && !why.startsWith("behind") && NativeChrome.INSTANCE.getOn()) {
                NativeChrome.INSTANCE.openMenu();
                if (lost(a) == null) how = "menu";
            }
            if (how == null && focusPage(content) && lost(a) == null) how = "page";
            if (how == null && NativeChrome.INSTANCE.getOn()) {
                NativeChrome.INSTANCE.openMenu();
                if (lost(a) == null) how = "menu";
            }
            for (int i = content.getChildCount() - 1; how == null && i >= 0; i--) {
                // last resort: the topmost showing section takes it as it is
                View c = content.getChildAt(i);
                if (!c.isShown()) continue;
                if (c instanceof ViewGroup) ((ViewGroup) c).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
                if (c.requestFocus() && lost(a) == null) how = "top view " + c.getClass().getSimpleName();
            }
        } catch (Throwable t) { SpLog.swallowed(t); }
        // Settings > Logs > Events: so a report of "the remote stopped working" comes with what happened
        NativeAppLog.INSTANCE.add("remote", "Remote focus was lost (" + why + "): " + (how == null ? "nothing would take it" : "back on the " + how));
        android.util.Log.w("FocusGuard", why + " (" + (f == null ? "none" : f.getClass().getSimpleName()) + "): " + (how == null ? "nothing would take it" : "back on the " + how));
        return how != null;
    }
}
