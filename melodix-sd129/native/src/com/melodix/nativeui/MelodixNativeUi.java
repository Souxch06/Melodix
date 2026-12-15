package com.melodix.nativeui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.EditText;
import android.net.Uri;
import android.view.KeyEvent;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Melodix native UI over SpotiDuck 1.2.9 (first delivery: frame, Home, mini-player, bottom bar).
 *
 * The SpotiDuck WebView (MainActivity.G) stays alive under this layer and keeps the engine: playback, MediaSession,
 * notification. This layer only reads state through evaluateJavascript (Spotify's page and SpotiDuck's window.track,
 * window.mediaLib…) and sends SpotiDuck's existing commands (window.actPlayPause / actSkipForward / actSkipBack).
 * Screens not migrated yet show Spotify's web page. Original Melodix code: no Spotify code, font or icon is used.
 */
public final class MelodixNativeUi {
    // Layout facts of Spotify Android's mobile UI (Encore dimens), re-implemented: spacing and touch targets.
    private static final int BG = 0xff121212, SURFACE = 0xff1f1f1f, MINI = 0xff2a2a2a, TEXT = 0xffffffff,
            SUBDUED = 0xffb3b3b3, NAV_INACTIVE = 0xffa7a7a7,
            CHIP = MINI, SKELETON = 0xff242424, ROW_PRESS = 0xff282828, AVATAR_NONE = 0xff303030, BANNER = 0xcc8a1c1c;
    // Shared list dimensions (dp / sp), Spotify Android proportions.
    static final int SIDE_PAD = 16, GUTTER = 12, CHIP_H = 32, CHIP_TAP = 48, CHIP_R = 16, CHIP_SP = 14, SECTION_SP = 22,
            ROW_COVER = 56, ROW_NUM_COVER = 48, ROW_VPAD = 4, COVER_R = 4, SHEET_ROW = 56, SHEET_R = 16;
    /** Cover side in dp of a list row: a numbered track row is smaller than a browse row. */
    static int rowCoverDp(boolean numbered) { return numbered ? ROW_NUM_COVER : ROW_COVER; }
    /** Corner radius in dp of a cover of the given size: artists are round, the rest 4 dp. */
    static int coverRadiusDp(boolean artist, int sizeDp) { return artist ? sizeDp / 2 : COVER_R; }
    /** Active chip: white with black text; inactive: surface with white text. */
    private void styleChip(TextView c, boolean on) {
        setOn(c, on);
        c.setBackground(pill(on ? GREEN : CHIP, CHIP_R)); // the selected chip is the accent green with black text, as on Spotify Android
        c.setTextColor(on ? 0xff000000 : TEXT);
    }
    private static final String TAB_HOME = "home", TAB_SEARCH = "search", TAB_LIBRARY = "library", TAB_CREATE = "create"; // create is an action (new playlist), never a page

    private final Activity activity;
    // Single choke point of every Runnable posted to the main looper: an exception is recorded (Diagnostic "Interne") instead of killing the app and its music.
    private final Handler main = new Handler(Looper.getMainLooper()) {
        @Override public void dispatchMessage(android.os.Message m) {
            try { super.dispatchMessage(m); } catch (Throwable t) { internalError("main", t); }
        }
    };
    // A Throwable in a background task (image decode, colour count, file write) reached the thread's default handler, which kills the whole app.
    // It is now recorded like the main thread's (log, Diagnostic "Interne", toast at most once a minute) on the main thread; the pool replaces the thread.
    private final ExecutorService io = Executors.newFixedThreadPool(6, new java.util.concurrent.ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "melodix-io");
            t.setUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() { @Override public void uncaughtException(Thread th, final Throwable e) {
                if (e instanceof ThreadDeath) return;
                android.util.Log.e("MelodixNativeUi", "background task failed: " + e.getClass().getSimpleName());
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() { @Override public void run() { internalError("io", e); } });
            } });
            return t;
        }
    });
    private final LruCache<String, Bitmap> images = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private FrameLayout root;
    private LinearLayout homeContent;
    private View pageArea;
    private PullRefresh homePull, libPull;
    private LinearLayout searchPane, searchResults;
    private EditText searchInput;
    private TextView searchStatus;
    private int searchToken;
    private LinearLayout libraryPane, libraryRows, libraryChips, libraryHead, detailBar;
    private TextView detailBarTitle;
    private float detailBarAlpha;
    private int detailTopColor; private String detailTopHref = ""; // cover colour of the page last coloured: kept across re-renders so the header gradient never flashes grey
    private int heroCoverDp() { android.util.DisplayMetrics m = activity.getResources().getDisplayMetrics(); return Hero.cover((int) (m.widthPixels / m.density), (int) (m.heightPixels / m.density)); }
    private JSONArray libItems;
    private String libFilter = "", libQuery = "";
    private TextView sortChip, newPlaylistChip;
    private long capsProbedAt;
    private LinearLayout libraryTools;
    private boolean libGrid;
    private TextView libraryStatus;
    private int libToken;
    private boolean detailOpen;
    // True only after the user asks to log in: until then a WebView left on the login domain (after a restart) goes back to Spotify home, and the native home shows.
    private boolean loginRequested;
    private boolean homeRequested;
    private String detailHref = "";
    private final NavStack backStack = new NavStack(); // each tab's opened pages, as Spotify keeps one back stack per tab

    /** Sleep timer state machine (pure): a delay in minutes, or the end of the track playing when it was set. */
    static final class SleepTimer {
        private long endAt;      // uptime ms the delay ends, 0 = no delay
        private String track;    // title the end-of-track mode watches, null = not in that mode
        void start(long now, int minutes) { endAt = now + minutes * 60000L; track = null; }
        void startEndOfTrack(String title) { endAt = 0; track = title == null ? "" : title; }
        void cancel() { endAt = 0; track = null; }
        boolean active() { return endAt != 0 || track != null; }
        boolean endOfTrack() { return track != null; }
        /** Remaining ms of the delay (0 when none or over). */
        long remaining(long now) { return endAt == 0 ? 0 : Math.max(0, endAt - now); }
        boolean delayDue(long now) { return endAt != 0 && now >= endAt; }
        static final int END_MS = 1500;
        /** End-of-track mode: the title changed, or the track reached its end (the last second). */
        boolean trackDue(String cur, double pos, double dur) {
            if (track == null) return false;
            if (!track.isEmpty() && cur != null && !cur.isEmpty() && !cur.equals(track)) return true;
            return dur > 0 && pos >= dur - END_MS; // the engine reports milliseconds: the last 1.5 s, so one 1 s poll always lands inside
        }
        /** Pausing is a toggle: only ever sent while the engine reports it is playing. */
        static boolean shouldPause(boolean enginePlaying) { return enginePlaying; }
        String label(long now) { return track != null ? "fin du titre" : (remaining(now) + 59999) / 60000 + " min"; }
    }

    /** Back stacks of opened page hrefs, one per tab; the top is the page shown. The tab itself is the root under its stack. */
    /** Who may drive (navigate / scroll) the ONE hidden WebView page. A reader asks with a priority; an equal or higher one takes over,
     *  a lower one (the background home scan) is refused while another owner holds it. A lease expires after its ttl, so a reader that died
     *  never blocks the page. Pure: the clock is passed in. */
    static final class PageLease {
        static final int BACKGROUND = 1, TASK = 2, USER = 3; // home scan < short maintenance task (preferences bridge) < a read the user asked for
        private String owner; private int prio; private long until;
        boolean tryAcquire(String who, int p, long now, long ttl) {
            if (owner != null && now < until && !owner.equals(who) && p < prio) return false;
            owner = who; prio = p; until = now + ttl;
            return true;
        }
        boolean owns(String who, long now) { return owner != null && owner.equals(who) && now < until; }
        void release(String who) { if (owner != null && owner.equals(who)) { owner = null; prio = 0; } }
        String owner(long now) { return owner != null && now < until ? owner : null; }
    }
    private final PageLease lease = new PageLease();
    private long now() { return android.os.SystemClock.uptimeMillis(); }

    /** The minimum of the navigation that survives a restart: tab, open page, its scroll, and when. null = nothing usable (absent, damaged, older than maxAge). */
    static String encodeNav(String tab, String href, int scroll, long at) {
        try { return new JSONObject().put("tab", tab).put("href", href == null ? "" : href).put("y", scroll).put("at", at).toString(); } catch (Exception e) { return ""; }
    }
    static String[] decodeNav(String json, long now, long maxAge) {
        try {
            if (json == null || json.isEmpty()) return null;
            JSONObject o = new JSONObject(json);
            String tab = o.optString("tab");
            if (!(tab.equals("home") || tab.equals("search") || tab.equals("library"))) return null;
            long at = o.optLong("at", 0);
            if (now - at > maxAge || now < at) return null;
            String href = o.optString("href");
            if (!href.isEmpty() && !href.startsWith("/")) href = "";
            return new String[] { tab, href, String.valueOf(o.optInt("y", 0)) };
        } catch (Exception e) { return null; }
    }
    private void saveNav() {
        try { settingsPrefs().edit().putString("nav_state", encodeNav(tab, detailOpen ? detailHref : "", libScroll == null ? 0 : libScroll.getScrollY(), System.currentTimeMillis())).apply(); } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "nav state not saved: " + e.getClass().getSimpleName()); }
    }
    /** Réglages > Accueil > Onglet au lancement: a fixed tab ("home", "search", "library") wins over the saved one (and opens no page); anything else keeps the restored state. */
    static String[] startNav(String mode, String[] restored) {
        if (TAB_HOME.equals(mode) || TAB_SEARCH.equals(mode) || TAB_LIBRARY.equals(mode)) return new String[] { mode, "", "0" };
        return restored;
    }
    private void restoreNav() {
        String rawNav = prefStr("nav_state", "");
        String[] n = startNav(prefStr("start_tab", "last"), decodeNav(rawNav, System.currentTimeMillis(), 6L * 3600 * 1000));
        // Decision log (tab and page only, no data): explains a restore that lands on the home (the saved state may have been overwritten by the default tab before this ran).
        android.util.Log.i("MelodixNativeUi", "nav restore saved=" + (rawNav.isEmpty() ? "none" : redact(rawNav.length() > 120 ? rawNav.substring(0, 120) : rawNav)) + " -> " + (n == null ? "nothing (absent, expired or invalid)" : n[0] + " " + n[1]));
        if (n == null || (n[0].equals(TAB_HOME) && n[1].isEmpty())) return;
        selectTab(n[0]);
        if (!n[1].isEmpty() && backStack.top(n[0]) == null) { openDetail(n[1]); final int y = Integer.parseInt(n[2]); if (y > 0) libScroll.postDelayed(new Runnable() { @Override public void run() { libScroll.scrollTo(0, y); } }, 600); }
    }

    static final class NavStack {
        static final int CAP = 50; // memory sanity only: hours of tapping through pages must not grow a list forever; the oldest goes
        private final java.util.HashMap<String, java.util.ArrayList<String>> stacks = new java.util.HashMap<String, java.util.ArrayList<String>>();
        private java.util.ArrayList<String> of(String tab) {
            java.util.ArrayList<String> l = stacks.get(tab);
            if (l == null) stacks.put(tab, l = new java.util.ArrayList<String>());
            return l;
        }
        /** Opens a page on the tab; the page already on top (a refresh, a reopen on Back) is not stacked twice. */
        void push(String tab, String href) {
            java.util.ArrayList<String> l = of(tab);
            if (href.equals(top(tab))) return;
            l.add(href);
            if (l.size() > CAP) l.remove(0);
        }
        /** A page opened from the tab's root starts a fresh stack, except the tab's own last page reopened on a tab switch. */
        void open(String tab, String href, boolean fromRoot) {
            if (fromRoot && !href.equals(top(tab))) clear(tab);
            push(tab, href);
        }
        /** Leaves the page shown; returns the page now on top, null at the tab's root. */
        String pop(String tab) {
            java.util.ArrayList<String> l = of(tab);
            if (!l.isEmpty()) l.remove(l.size() - 1);
            return top(tab);
        }
        String top(String tab) { java.util.ArrayList<String> l = of(tab); return l.isEmpty() ? null : l.get(l.size() - 1); }
        int size(String tab) { return of(tab).size(); }
        void clear(String tab) { of(tab).clear(); }
    }

    /** How a screen change is drawn. One rule removes the dark gap on Back: the screen being revealed is never faded in from transparent
     *  while the one leaving fades out (both nearly transparent = the background shows); one of them always stays opaque. */
    static final class Transition {
        static final int NONE = 0, COVER = 1, SWAP = 2, PEEL = 3, FADE = 4;
        /** Opening a page: from a tab's root it slides over the root (COVER); from another page the content is swapped in place (SWAP). */
        static int open(boolean wasDetail) { return wasDetail ? SWAP : COVER; }
        /** Going back: to a page of the stack, swapped in place; to the tab's root, the page peels away over the opaque root. */
        static int back(boolean toPage) { return toPage ? SWAP : PEEL; }
        /** Selecting a tab: nothing for the current one (a re-tap), otherwise a short fade. */
        static int tab(boolean retap) { return retap ? NONE : FADE; }
    }

    /** The rows' staggered fade-in is played once per new content, never again for the same content re-rendered (a batch of titles
     *  arriving, a sort, a return from the cache): replaying it made the first ten rows vanish and reappear on every render. */
    /** Detail-page hero sizes in dp. */
    static final class Hero {
        /** Album/playlist cover: min(52 % of the width, 26 % of the height), clamped 160..232 dp. */
        static int cover(int widthDp, int heightDp) { return (int) Math.max(160, Math.min(232, Math.min(widthDp * 0.52, heightDp * 0.26))); }
        /** Height in dp of the header above the first track row (status bar excluded): cover, title 16 top + 32, meta 4 + 18, actions 12 + 56 + 12, optional owner row 30 and search row 5 + 44; the back arrow overlaps the cover's row. */
        static int headerHeightDp(int widthDp, int heightDp, boolean searchRow, boolean ownerRow) { return 4 + cover(widthDp, heightDp) + 16 + 32 + 4 + 18 + 12 + PLAY + 12 + (ownerRow ? 30 : 0) + (searchRow ? 49 : 0); }
        static final int AVATAR = 200, PLAY = 48, GLYPH = 32, TARGET = 48; // 200 dp: the round artist picture kept its size on the real render (120 looked small)
        /** Meta line under the title: "Playlist \u2022 owner \u2022 12 titres \u2022 45 min"; every part only when really known. */
        /** What the header says about the size of the list, never a count of rows that are merely on screen as if it were the total.
         *  announced = the total the page's own header states (0 when unknown); complete = the scroll read reached the real end;
         *  loading = a read is still running; popular = an artist page, whose rows are only the popular tracks. "" means: nothing read yet (the caller shows "chargement…" while a read runs). */
        static String countLabel(int announced, int rows, boolean complete, boolean loading, boolean popular) {
            if (popular) return rows > 0 ? rows + (rows > 1 ? " titres populaires" : " titre populaire") : "";
            int n;
            if (announced > 0 && rows > 0 && rows < announced && !complete && !loading) return rows + " sur " + announced + " titres"; // the read ended short of the announced total: both numbers, never the rows as the total nor the announced total as if every row was there: what was read, said so (the gap note gives the total)
            if (announced > 0) n = Math.max(announced, rows); // a total cannot be lower than what was seen
            else if (complete && rows > 0) n = rows;
            else if (rows > 0) return rows + (rows > 1 ? " titres lus" : " titre lu"); // no total announced and the read not (yet) at its real end: only what was read so far, said so (a read without a total needs ~24 s of quiet to be sure it ended)
            else return "";
            return n + (n > 1 ? " titres" : " titre");
        }
        /** The meta line with an already decided count label. */
        static String metaWith(String kind, String owner, String countLabel, long ms) {
            StringBuilder b = new StringBuilder();
            String[] parts = { kind, owner, countLabel, duration(ms) };
            for (String p : parts) if (p != null && !p.trim().isEmpty()) b.append(b.length() > 0 ? " \u2022 " : "").append(p.trim());
            return b.toString();
        }
        static String meta(String kind, String owner, int n, long ms) {
            StringBuilder b = new StringBuilder();
            String[] parts = { kind, owner, n > 0 ? n + (n > 1 ? " titres" : " titre") : "", duration(ms) };
            for (String p : parts) if (p != null && !p.trim().isEmpty()) b.append(b.length() > 0 ? " \u2022 " : "").append(p.trim());
            return b.toString();
        }
        /** 0 (unknown) -> "", under an hour "45 min", otherwise "1 h 05". */
        static String duration(long ms) {
            if (ms <= 0) return "";
            long min = (ms + 30000) / 60000;
            return min < 60 ? Math.max(1, min) + " min" : (min / 60) + " h " + (min % 60 < 10 ? "0" : "") + (min % 60) + " min";
        }
        /** Which icon buttons the action row shows: share and the page menu need a public link and a finished read; shuffle needs the finished read. */
        static java.util.List<String> actions(String href, boolean provisional, boolean hasLink) {
            java.util.List<String> l = new java.util.ArrayList<String>();
            if (hasLink && !provisional) { l.add("share"); l.add("dots"); }
            if (!provisional) l.add("shuffle");
            return l;
        }
        /** In-page search and sort: playlists, albums and liked songs only (not an artist's short fixed list), from 8 rows. */
        static boolean searchSort(int rows, boolean artist) { return !artist && rows >= 8; }
        /** Count line of a filtered list: "X sur N", plus an honest note while the read is not finished. "" without a query. */
        static String filterCount(int shown, int held, boolean query, boolean complete) {
            if (!query) return "";
            return shown + " sur " + held + (complete ? "" : " \u2022 recherche dans les " + held + " titres lus");
        }
        static String sortLabel(int mode) { return mode == 1 ? "Titre A-Z" : mode == 2 ? "Artiste A-Z" : "Ordre"; }
        /** A row is the playing one when its track link equals the player's (query strings ignored). */
        /** The open page's big button shows Pause only when this very page started the playback (the engine does not tell which list is playing: the page that asked is remembered) and audio is playing. */
        static boolean ctxPlaying(String ctx, String page, boolean playing) {
            return playing && ctx != null && page != null && !ctx.isEmpty() && ctx.split("[?#]")[0].equals(page.split("[?#]")[0]);
        }
        /** The in-page search is restored after a re-render only on the page it was typed on, and only when it was open or held text. */
        static boolean keepQuery(String forHref, String href, boolean open, String q) { return href != null && href.equals(forHref) && (open || (q != null && !q.isEmpty())); }
        static boolean sameTrack(String a, String b) { return a != null && b != null && a.startsWith("/track/") && b.startsWith("/track/") && a.split("[?#]")[0].equals(b.split("[?#]")[0]); }
        static boolean nowPlaying(String rowHref, String cur) {
            if (rowHref == null || cur == null || !rowHref.startsWith("/track/") || !cur.startsWith("/track/")) return false;
            return rowHref.split("[?#]")[0].equals(cur.split("[?#]")[0]);
        }
        /** Total duration only when every row reports one ("ms"): a partial sum would be a wrong number. */
        static long totalMs(JSONArray a) {
            long t = 0;
            for (int i = 0; a != null && i < a.length(); i++) { JSONObject r = a.optJSONObject(i); long m = r == null ? 0 : r.optLong("ms"); if (m <= 0) return 0; t += m; }
            return t;
        }
    }

    /** Pure look metrics of the home and the detail header (JVM-tested). */
    static final class Look {
        /** Home card side in dp: the same 150 on every shelf (the width only matters on very narrow screens). */
        static int card(int widthDp) { return widthDp < 340 ? 140 : 150; }
        /** Decode side in px of a picture slot: Économiseur de données = 60 % of what the view asks (never above it, never under 16 px). */
        /** Motion from the Spotify 9.2.4 APK: bottom_sheet_slide_duration 150 ms, loading_track_row_shimmer_duration 1200 ms. */
        static final int SHEET_MS = 150, SHIMMER_MS = 1200;
        static int imageSize(int requested, boolean dataSaver) { return !dataSaver || requested <= 0 ? requested : Math.min(requested, Math.max(16, requested * 6 / 10)); }
        /** A background refresh delay: three times longer with the data saver. */
        static long refreshMs(long base, boolean dataSaver) { return dataSaver ? base * 3 : base; }
        /** Minimum gap between two reads of Spotify's home page: every poll tick normally, 5 s with the data saver. */
        static long homeReadGapMs(boolean dataSaver) { return dataSaver ? 5000 : 0; }
        /** Quick tiles: Spotify's own first, then recently played / viewed pages (real history, no duplicates by link), at most `max`. */
        /** The home page's own quick-access grid is its first block when that block is made of compact tiles: 4 to 12 items, none with a second line (shelf cards have an owner / artist line). Returns {quick, rest}, or null when the first shelf is not such a grid. */
        static JSONObject splitQuick(JSONArray shelves) {
            JSONObject first = shelves == null ? null : shelves.optJSONObject(0);
            JSONArray it = first == null ? null : first.optJSONArray("items");
            if (it == null || it.length() < 4 || it.length() > 12) return null;
            for (int i = 0; i < it.length(); i++) { JSONObject o = it.optJSONObject(i); if (o == null || !o.optString("s").isEmpty() || o.optString("t").isEmpty() || o.optString("h").isEmpty()) return null; }
            JSONArray rest = new JSONArray();
            for (int i = 1; i < shelves.length(); i++) rest.put(shelves.opt(i));
            try { return new JSONObject().put("quick", it).put("rest", rest); } catch (Exception e) { return null; }
        }
        static JSONArray quickItems(JSONArray quick, JSONArray played, JSONArray viewed, int max) {
            JSONArray out = new JSONArray();
            java.util.HashSet<String> seen = new java.util.HashSet<String>();
            JSONArray[] src = { quick, played, viewed };
            for (int s = 0; s < 3; s++) for (int i = 0; src[s] != null && i < src[s].length() && out.length() < max; i++) {
                JSONObject o = src[s].optJSONObject(i);
                if (o == null || o.optString("t").isEmpty() || o.optString("h").isEmpty() || !o.optString("h").matches("/(album|playlist|artist|show)/.*|/collection/tracks") || !seen.add(o.optString("h"))) continue;
                out.put(o);
            }
            return out;
        }
    /** Entrance animations play only when enabled and the content differs from what the view last showed (a refresh with the same content never flashes). */
    static boolean shouldAnimate(String prevSig, String newSig, boolean animationsEnabled) { return animationsEnabled && newSig != null && !newSig.equals(prevSig); }
        /** The playlist name replaces the page title in the top bar once the title (cover + name) has scrolled out of sight. */
        static boolean stickyShown(int scrollPx, int coverDp, float density) { return stickyAlpha(scrollPx, coverDp, density) > 0f; }
        /** Opacity of the overlay top bar: 0 until the cover is 60 % scrolled away, 1 once the title is gone (coverDp + 40), linear between; rounded to 0.05 so the view is touched rarely. */
        static float stickyAlpha(int scrollPx, int coverDp, float density) {
            float from = coverDp * 0.6f * density, to = (coverDp + 40) * density;
            float t = Math.max(0f, Math.min(1f, (scrollPx - from) / (to - from)));
            return Math.round(t * 20f) / 20f;
        }
        /** Header gradient top for a cover's average colour: brightness clamped 0.22..0.5, saturation capped; 0 (unknown) gives a neutral grey. */
        static int headerTop(int avg) {
            if (avg == 0) return 0xff2a2a2a;
            float[] f = hsv(avg);
            return fromHsv(f[0], Math.min(f[1], 0.75f), Math.max(0.22f, Math.min(0.5f, f[2] * 0.6f)));
        }
    }

    static final class Stagger {
        static boolean animate(java.util.HashMap<Integer, String> last, int boxId, String key) {
            if (key.equals(last.get(boxId))) return false;
            last.put(boxId, key);
            return true;
        }
    }
    /** How much of the screen the stacked panes cover: 1 - the product of what each lets through. 1.0 = nothing of the background shows;
     *  a cross-fade of two panes in opposite directions dips to 0.75 in the middle, which is the blink seen on Back. */
    static float coverage(float... alphas) {
        float through = 1f;
        for (float a : alphas) through *= 1f - Math.max(0f, Math.min(1f, a));
        return 1f - through;
    }
    private final java.util.HashMap<String, String> shelfSigs = new java.util.HashMap<String, String>(); // shelf title -> content last drawn
    private final java.util.HashMap<Integer, String> staggerLast = new java.util.HashMap<Integer, String>();
    private boolean suppressStagger; // set on a Back / swap: the page is shown again, not newly opened
    private boolean tabRestore;      // openDetail called by selectTab to put a tab's last page back: it is shown again, not newly opened

    /** Where each page was scrolled when it was left, so Back finds it again. Bounded for memory sanity only (oldest dropped). */
    static final class ScrollMem {
        static final int CAP = 100;
        private final java.util.LinkedHashMap<String, Integer> m = new java.util.LinkedHashMap<String, Integer>();
        void put(String key, int y) {
            if (key == null) return;
            m.remove(key);
            m.put(key, Math.max(0, y));
            if (m.size() > CAP) m.remove(m.keySet().iterator().next());
        }
        int get(String key) { Integer y = key == null ? null : m.get(key); return y == null ? 0 : y; }
    }
    private double fullDur;
    private boolean seeking;
    private double basePos, baseDur;
    private long realAt, advanceAt; private double rawPos = -1; private boolean stalled;
    private long baseAt;
    private boolean basePlaying;
    private TextView fullCaption;
    /** While playing, the bars move 10 times a second from the last real position instead of jumping once a second. */
    private final Runnable progressTick = new Runnable() { @Override public void run() {
        if (!basePlaying || stopped || activity.isFinishing() || activity.isDestroyed()) return; // also ends with the activity; stopped: no painting, the return's state read restarts it
        // Without a known duration the position is shown as the engine reported it: it is not advanced on a guess.
        long nt = android.os.SystemClock.uptimeMillis();
        double pos = interpPos(basePos, baseDur, baseAt, nt, interpFresh(realAt, nt) && !stalled); // milliseconds, as the engine reports them
        paintMini(pos, baseDur);
        if (!seeking && fullPane.getVisibility() == View.VISIBLE) paintProgress(pos, baseDur);
        main.postDelayed(this, 100);
    } };

    /** A toggle's real state as the view's selected state (read by accessibility services and by the smoke test). */
    private static void setOn(View v, boolean on) {
        v.setSelected(on);
        if (!(v.getTag(0x7f0b0001) instanceof Boolean)) { // one delegate per view: the node reports checkable + checked from the live selected state
            v.setTag(0x7f0b0001, Boolean.TRUE);
            v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View h, android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(h, info);
                    info.setCheckable(true); info.setChecked(h.isSelected());
                }
            });
        }
    }

    /** Rows and tiles that have no description of their own are read as their visible texts (title, artist, kind). */
    private static void describeRows(ViewGroup box) {
        for (int i = 0; i < box.getChildCount(); i++) {
            View r = box.getChildAt(i);
            if (!(r instanceof ViewGroup) || !r.isClickable() || r.getContentDescription() != null) continue;
            StringBuilder sb = new StringBuilder();
            collectTexts((ViewGroup) r, sb);
            if (sb.length() > 0) r.setContentDescription(sb.toString());
        }
    }
    private static void collectTexts(ViewGroup g, StringBuilder sb) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof TextView && ((TextView) c).getText().length() > 0) sb.append(sb.length() > 0 ? ", " : "").append(((TextView) c).getText());
            else if (c instanceof ViewGroup) collectTexts((ViewGroup) c, sb);
        }
    }

    /** Position (ms) shown now: the last real one plus the time since, never past the duration; no known duration = not advanced on a guess. */
    static double interpPos(double basePos, double baseDur, long baseAt, long now, boolean playing) {
        if (!playing || !(baseDur > 0)) return basePos;
        return Math.min(basePos + Math.max(0, now - baseAt), baseDur);
    }
    /** The bar is moved on a guess for at most 15 s after the last real read of the engine's progress bar (or a seek): a bar absent for long stops, never runs on. */
    static boolean interpFresh(long realAt, long now) { return now - realAt < 15000; }
    /** Playing, bar present, page online, and the position has not advanced for 10 s: shown frozen (stalled or buffering), never as a moving bar. */
    static boolean playStalled(long now, long advanceAt, boolean playing, boolean posRead, boolean online) { return playing && posRead && online && advanceAt != 0 && now - advanceAt >= 10000; }
    /** A reported position kept inside 0..dur (dur unknown: only the negative/NaN guard). */
    static double clampPos(double pos, double dur) {
        if (Double.isNaN(pos) || pos < 0) return 0;
        return dur > 0 && !Double.isInfinite(dur) ? Math.min(pos, dur) : pos;
    }
    /** An optimistic hold ends when it has expired or the engine already agrees with what is shown. */
    static boolean holdSettled(long now, long hold, boolean engineAgrees) { return now >= hold || engineAgrees; }
    /** Spotify's shuffle button: aria-checked "true" is shuffle, "mixed" is smart shuffle (also a shuffled queue); anything else is off. */
    static boolean shuffleAria(String a) { return "true".equals(a) || "mixed".equals(a); }
    /** What the shuffle control shows: a read without the button (track change, page not ready) is no read, so it never turns the display off. */
    static boolean shuffleShown(long now, long hold, boolean cur, boolean present, boolean engineOn) {
        return !present ? cur : holdSettled(now, hold, engineOn == cur) ? engineOn : cur;
    }
    /** Same rule for repeat (0 off, 1 all, 2 one): no repeat button in the page is no read. */
    static int repeatShown(long now, long hold, int cur, boolean present, int engine) { return !present ? cur : holdSettled(now, hold, engine == cur) ? engine : cur; }
    /** No progress bar in the page on the track already shown is no read (it would draw 0:00 / 0:00); a new track is accepted. */
    static boolean posKept(boolean posRead, boolean sameTrack) { return !posRead && sameTrack; }
    /** Whether the retry fires: the engine still differs from the pressed target, and no newer press replaced it. */
    static boolean shuffleRetry(boolean present, boolean engineOn, boolean target, int pressId, int nowId) { return present && engineOn != target && pressId == nowId; }
    /** The engine only has a toggle: it is called only when the button's real state differs from the target (never a blind flip). */
    static String shuffleCall(boolean target) {
        return "(function(){var b=document.querySelector('button[data-testid=\"control-button-shuffle\"]');"
            + "return !b||((b.getAttribute('aria-checked')==='true'||b.getAttribute('aria-checked')==='mixed')!==" + target + ");})()&&window.actShuffle&&window.actShuffle()";
    }
    /** Where the bar should be after a seek to target at seekAt: the target, moving on if playing. */
    static double seekExpected(double target, long seekAt, long now, boolean playing) { return target + (playing ? Math.max(0, now - seekAt) : 0); }
    /** The displayed seek position is kept while the hold lasts and the engine is still reporting somewhere else than expected. */
    static boolean seekHeld(long now, long until, double enginePos, double expected, double tol) { return until != 0 && now < until && Math.abs(enginePos - expected) > tol; }
    /** A tap is taken when the same command was not taken within gap ms (double taps and key repeats are one). */
    static boolean tapOk(long now, long last, long gap) { return last == 0 || now - last >= gap || now < last; }
    /** An empty track is shown as nothing only after it lasted grace ms: a track change or page reload reads empty for a moment. */
    static boolean hideDue(long now, long emptySince, long grace) { return emptySince != 0 && now - emptySince >= grace; }
    /** Toasts of failed commands are spaced out; the record below keeps every one. */
    static boolean toastDue(long now, long last, long gap) { return last == 0 || now - last >= gap || now < last; }
    /** The last 5 engine command failures, newest last: "name: reason (HH:mm:ss)". */
    static final class FailLog {
        private final java.util.ArrayList<String> rows = new java.util.ArrayList<String>();
        void add(String name, String reason, long wallMs) {
            rows.add((name.isEmpty() ? "?" : name) + ": " + reason + " (" + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.FRANCE).format(new java.util.Date(wallMs)) + ")");
            while (rows.size() > 5) rows.remove(0);
        }
        int size() { return rows.size(); }
        String text() { StringBuilder b = new StringBuilder(); for (String r : rows) b.append(b.length() > 0 ? "\n" : "").append(r); return b.toString(); }
    }
    private final FailLog cmdFails = new FailLog();
    private long lastFailToast;
    private final java.util.HashMap<String, Long> lastTap = new java.util.HashMap<String, Long>();
    /** true when this command may go now (and is then recorded as taken). */
    private boolean tap(String key) {
        long now = android.os.SystemClock.uptimeMillis(); Long l = lastTap.get(key);
        if (!tapOk(now, l == null ? 0 : l, 150)) return false;
        lastTap.put(key, now); return true;
    }
    private long emptySince;
    private double seekTarget; private long seekAt, seekUntil; private String seekTrack = "";

    private void paintMini(double pos, double dur) {
        View track = (View) miniProgress.getParent();
        int w = track.getWidth();
        // scaleX only redraws: a width change here (10 times a second) was a layout + accessibility event each time, which kept uiautomator and TalkBack from ever seeing an idle window
        miniProgress.setFraction(dur > 0 && w > 0 ? (float) Math.max(0, Math.min(1, pos / dur)) : 0f);
    }
    private double lastPos;
    private Thumb fullThumb;
    private TextView fullElapsed, fullRemaining;
    private ToolIcon fullHeart, fullShuffle, fullRepeat, miniHeart;
    private FrameLayout fullCoverBox;
    private static int GREEN = 0xff1ed760; // the accent: the user's choice in Réglages, read once at start
    private static boolean animations = true;
    private static boolean showUnplayable = true; // Spotify 9.2.4 "Show unplayable songs" (pref show_unplayable, default on: they stay visible, greyed)
    static boolean hidesRow(boolean trackList, boolean showUnplayable, int unavailable) { return trackList && !showUnplayable && unavailable == 1; }
    private static boolean dataSaver; // effective Économiseur de données (pref data_saver_mode): smaller covers, slower refreshes
    static final String[] SAVER_MODES = { "auto", "on", "off" }, SAVER_LABELS = { "Automatique", "Toujours activé", "Toujours désactivé" };
    /** Effective data saver: "on" always, "off" never, "auto" when Android's Data Saver restricts background data. */
    static boolean dataSaverOn(String mode, boolean androidSaver) { return "on".equals(mode) || ("auto".equals(mode) && androidSaver); }
    /** The stored mode; an older install that had switched the old toggle on keeps it on, otherwise Automatique (Spotify's default). */
    static String saverModeOf(String stored, boolean oldSwitchOn) { return java.util.Arrays.asList(SAVER_MODES).contains(stored) ? stored : oldSwitchOn ? "on" : "auto"; }
    private String saverMode() { return saverModeOf(prefStr("data_saver_mode", ""), pref("data_saver", false)); }
    private boolean androidSaver() {
        try { android.net.ConnectivityManager cm = (android.net.ConnectivityManager) activity.getSystemService(Context.CONNECTIVITY_SERVICE);
              return cm != null && android.os.Build.VERSION.SDK_INT >= 24 && cm.getRestrictBackgroundStatus() == android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED; }
        catch (Exception e) { return false; }
    }
    private void applySaver() { dataSaver = dataSaverOn(saverMode(), androidSaver()); }

    /** Long titles scroll (Spotify does the same) instead of being cut. */
    private static void marquee(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        t.setMarqueeRepeatLimit(-1);
        t.setHorizontallyScrolling(true);
        t.setSelected(true);
    }

    /** {hue 0..360, saturation 0..1, value 0..1} of an opaque colour (plain Java: no framework call, testable on a JVM). */
    static float[] hsv(int c) {
        float r = ((c >> 16) & 255) / 255f, g = ((c >> 8) & 255) / 255f, b = (c & 255) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), d = max - min, h;
        if (d == 0) h = 0;
        else if (max == r) h = 60f * (((g - b) / d) % 6f);
        else if (max == g) h = 60f * ((b - r) / d + 2f);
        else h = 60f * ((r - g) / d + 4f);
        if (h < 0) h += 360f;
        return new float[] { h, max == 0 ? 0 : d / max, max };
    }

    static int fromHsv(float h, float sat, float v) {
        float c = v * sat, x = c * (1f - Math.abs((h / 60f) % 2f - 1f)), m = v - c, r, g, b;
        int sector = ((int) (h / 60f)) % 6;
        switch (sector) {
            case 0: r = c; g = x; b = 0; break;
            case 1: r = x; g = c; b = 0; break;
            case 2: r = 0; g = c; b = x; break;
            case 3: r = 0; g = x; b = c; break;
            case 4: r = x; g = 0; b = c; break;
            default: r = c; g = 0; b = x; break;
        }
        return 0xff000000 | (Math.round((r + m) * 255) << 16) | (Math.round((g + m) * 255) << 8) | Math.round((b + m) * 255);
    }

    /** The colour a cover is remembered by: the most saturated, most present hue family (a small blue sleeve on a grey
     *  photo is blue), or the plain average when the cover has no real colour (greys, black and white). */
    static int dominantColor(int[] px) {
        double[] w = new double[12], rs = new double[12], gs = new double[12], bs = new double[12];
        double ar = 0, ag = 0, ab = 0; int n = 0;
        for (int c : px) {
            if (((c >>> 24) & 255) < 200) continue;
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            ar += r; ag += g; ab += b; n++;
            float[] f = hsv(c);
            double wt = f[1] * f[1] * f[2];
            int k = Math.min(11, (int) (f[0] / 30f));
            w[k] += wt; rs[k] += r * wt; gs[k] += g * wt; bs[k] += b * wt;
        }
        if (n == 0) return AVATAR_NONE;
        int best = 0;
        for (int k = 1; k < 12; k++) if (w[k] > w[best]) best = k;
        if (w[best] < 0.02 * n) return 0xff000000 | ((int) (ar / n) << 16) | ((int) (ag / n) << 8) | (int) (ab / n);
        return 0xff000000 | ((int) (rs[best] / w[best]) << 16) | ((int) (gs[best] / w[best]) << 8) | (int) (bs[best] / w[best]);
    }

    /** The colour with its brightness capped (hue and saturation kept): a backdrop that text and white controls stay readable on. */
    static int tone(int color, float maxValue) {
        float[] f = hsv(color);
        return fromHsv(f[0], f[1], Math.min(f[2], maxValue));
    }

    /** The query moved to the front of the history (case-insensitive, no duplicate), cut to max entries; blank queries are ignored. */
    static JSONArray pushRecent(JSONArray recents, String q, int max) {
        JSONArray out = new JSONArray();
        String t = q == null ? "" : q.trim();
        if (t.isEmpty()) return recents == null ? out : recents;
        out.put(t);
        for (int i = 0; recents != null && i < recents.length() && out.length() < max; i++) {
            String r = recents.optString(i);
            if (!r.isEmpty() && !r.equalsIgnoreCase(t)) out.put(r);
        }
        return out;
    }

    /** A history of items, newest first, one entry per key (the link, or the title when there is none), at most max. */
    static JSONArray pushHistory(JSONArray hist, JSONObject item, int max) {
        JSONArray out = new JSONArray();
        if (item == null || item.optString("t").isEmpty()) return hist == null ? out : hist;
        String key = histKey(item);
        out.put(item);
        for (int i = 0; hist != null && i < hist.length() && out.length() < max; i++) {
            JSONObject r = hist.optJSONObject(i);
            if (r != null && !histKey(r).equals(key)) out.put(r);
        }
        return out;
    }
    private static String histKey(JSONObject o) { return o.optString("h").isEmpty() ? "t:" + o.optString("t") + "|" + o.optString("s") : o.optString("h"); }

    /** Storage logic of the played-tracks log: one JSON object per track (t title, s artist, i cover, th track, al album, ar artist, cx context page, ts time). */
    static final class PlayLog {
        // shortcut: the cap only bounds memory/prefs size (SharedPreferences string), not a product limit; raise it if a longer history is wanted.
        static final int CAP = 100;
        static JSONObject entry(String title, String artist, String cover, String track, String album, String artistHref, String ctx, long ts) throws org.json.JSONException {
            JSONObject o = new JSONObject().put("t", title).put("s", artist).put("i", cover).put("ts", ts);
            if (track != null && !track.isEmpty()) o.put("th", track);
            if (album != null && !album.isEmpty()) o.put("al", album);
            if (artistHref != null && !artistHref.isEmpty()) o.put("ar", artistHref);
            if (ctx != null && !ctx.isEmpty()) o.put("cx", ctx);
            return o;
        }
        private static boolean same(JSONObject a, JSONObject b) {
            String x = a.optString("th"), y = b.optString("th");
            if (!x.isEmpty() && !y.isEmpty()) return x.equals(y);
            return a.optString("t").equals(b.optString("t")) && a.optString("s").equals(b.optString("s"));
        }
        /** The entry first, older copies of the same track dropped (their links kept when the new one has none), cut to CAP. */
        static JSONArray append(JSONArray log, JSONObject e) throws org.json.JSONException {
            JSONArray out = new JSONArray();
            if (e == null || e.optString("t").isEmpty()) return log == null ? out : log;
            out.put(e);
            for (int i = 0; log != null && i < log.length() && out.length() < CAP; i++) {
                JSONObject r = log.optJSONObject(i);
                if (r == null) continue;
                if (!same(r, e)) { out.put(r); continue; }
                for (String k : new String[] { "th", "al", "ar", "cx" }) if (e.optString(k).isEmpty() && !r.optString(k).isEmpty()) e.put(k, r.optString(k));
            }
            return out;
        }
        static String serialize(JSONArray log) { return log == null ? "[]" : log.toString(); }
        static JSONArray parse(String s) { try { return s == null ? new JSONArray() : new JSONArray(s); } catch (Exception e) { return new JSONArray(); } }
        /** The page a history tap opens: album, else artist, else the track page; empty when the entry holds no real link. */
        static String openHref(JSONObject o) {
            for (String k : new String[] { "al", "ar", "th" }) if (!o.optString(k).isEmpty()) return o.optString(k);
            return "";
        }
        /** Whether "Reprendre" has something real to reopen. */
        static boolean resumable(JSONObject o) { return o != null && (!o.optString("th").isEmpty() || !o.optString("cx").isEmpty() || !o.optString("al").isEmpty()); }
    }

    /** The Spotify URI of an item from its page path ("/album/ID" gives "spotify:album:ID"); empty when the path is not an item page. */
    static String uriOf(String href) {
        if (href == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^/(track|album|artist|playlist)/([A-Za-z0-9]+)").matcher(noLocale(href).split("[?#]")[0]);
        return m.find() ? "spotify:" + m.group(1) + ":" + m.group(2) : "";
    }

    /** "/intl-fr/track/ID" -> "/track/ID": Spotify's locale prefix is not part of an item's address. */
    static String noLocale(String href) { return href.replaceFirst("^/intl-[A-Za-z]{2}(-[A-Za-z]{2,4})?(?=/)", ""); }

    /** The public Spotify link of an item, from its page path; empty when the path is not an item page. */
    static String shareLink(String href) {
        if (href == null) return "";
        String path = noLocale(href).split("[?#]")[0];
        return path.matches("/(track|album|artist|playlist|show|episode|user)/[A-Za-z0-9._~%-]+") ? "https://open.spotify.com" + path : "";
    }

    /** What an item page is, from its path: album, playlist, artiste, titre, podcast; empty when unknown. */
    static String kindOf(String href) {
        if (href == null) return "";
        href = noLocale(href);
        return href.startsWith("/album/") ? "album" : href.startsWith("/playlist/") ? "playlist" : href.startsWith("/artist/") ? "artiste"
                : href.startsWith("/track/") ? "titre" : (href.startsWith("/show/") || href.startsWith("/episode/")) ? "podcast" : "";
    }

    /** A position or duration as the engine reports it (milliseconds, as read from a real device) shown as m:ss. */
    static String clockMs(double ms) { return clock(ms / 1000.0); }

    private static String clock(double sec) {
        int t = (int) Math.max(0, Math.round(sec));
        return (t / 60) + ":" + (t % 60 < 10 ? "0" : "") + (t % 60);
    }
    private LinearLayout settingsPane;
    private ScrollView settingsScroll; // the Paramètres page is taller than the screen: it scrolls
    private LinearLayout fullPane;
    private ImageView fullArt;
    private TextView fullTitle, fullArtist;
    private FillBar fullProgress;
    private PlayIcon fullPlay;
    private String lastFullCover = "";
    private String curArtist = "", curCover = ""; private String curAlbumHref = "", curArtistHref = "", curTrackHref = ""; // links of the playing track, read from Spotify's now-playing widget
    private LinearLayout mini;
    private ImageView miniArt;
    private TextView miniTitle;
    private PlayIcon miniPlay;
    private FillBar miniProgress;
    private LinearLayout nav;
    private String tab = TAB_HOME;
    private String lastHome = "", lastHomeRaw;
    private String homeFilter = "";

    // shortcut: whole JSON strings in one small prefs file of the native layer (not SpotiDuck's prefs); fine for a few
    // hundred kB, move to files if a cached page grows beyond that.
    private android.content.SharedPreferences uiCache() { return activity.getSharedPreferences("melodix_native_ui_cache", Context.MODE_PRIVATE); }
    /** A value of another type under the key (a format changed between versions) reads as absent instead of crashing. */
    private String cacheStr(String key) { try { return uiCache().getString(key, null); } catch (ClassCastException e) { return null; } }
    private void saveCache(String key, String value) { uiCache().edit().putString(key, value).apply(); }
    private String lastPath = "";
    private String lastMiniCover = "";

    private MelodixNativeUi(Activity a) { activity = a; }

    /** Called once at the end of MainActivity.onCreate (smali hook). */
    public static void attach(final Activity a) {
        android.util.Log.i("MelodixNativeUi", "attach");
        final MelodixNativeUi ui = new MelodixNativeUi(a);
        ui.attachAt = android.os.SystemClock.uptimeMillis();
        ui.diagStart("Accueil");
        String lc = a.getIntent() == null ? null : a.getIntent().getStringExtra("melodix_layout_check");
        if ("full".equals(lc) || "mini".equals(lc)) ui.layoutCheck = lc;
        // Test launches only (set by the smoke, never by a normal launch): the home is shown with no section, the stalled state.
        ui.homeStallTest = "stall".equals(a.getIntent() == null ? null : a.getIntent().getStringExtra("melodix_test_home"));
        ui.watchLifecycle();
        a.getWindow().getDecorView().post(new Runnable() { @Override public void run() { ui.build(); ui.tickRun.run(); } });
        ui.interceptBack();
        // The native layer replaces SpotiDuck's top button from the first frame (it flashed before the first tick).
        final View bs = a.findViewById(a.getResources().getIdentifier("btnSettings", "id", a.getPackageName()));
        if (bs != null) {
            bs.setVisibility(View.GONE);
            // SpotiDuck's own top button is hidden again the moment its code shows it, not at the next one-second tick (no flash over the gear).
            ui.btnGl = new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() {
                    if (bs.getVisibility() == View.VISIBLE && (ui.root == null || ui.root.getVisibility() == View.VISIBLE)) bs.setVisibility(View.GONE); // also before the native layer is built
                }
            };
            ui.btnView = bs;
            bs.getViewTreeObserver().addOnGlobalLayoutListener(ui.btnGl);
        }
    }

    // The Android back key reaches the window before any view, so the native back handling no longer depends on which view holds the focus.
    private Window.Callback origWindowCb; // restored by cleanup so the dead activity does not keep this class through the proxy
    private void interceptBack() {
        final Window window = activity.getWindow();
        final Window.Callback original = window.getCallback();
        origWindowCb = original;
        window.setCallback((Window.Callback) java.lang.reflect.Proxy.newProxyInstance(
                Window.Callback.class.getClassLoader(), new Class<?>[] { Window.Callback.class },
                new java.lang.reflect.InvocationHandler() {
                    @Override public Object invoke(Object proxy, java.lang.reflect.Method m, Object[] args) throws Throwable {
                        if ("dispatchKeyEvent".equals(m.getName()) && args != null && args[0] instanceof KeyEvent) {
                            KeyEvent e = (KeyEvent) args[0];
                            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) android.util.Log.i("MelodixNativeUi", "back action=" + e.getAction() + " detailOpen=" + detailOpen + " fullPane=" + (fullPane != null));
                            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP && fullPane != null && handleBack()) return Boolean.TRUE;
                        }
                        try { return m.invoke(original, args); }
                        catch (java.lang.reflect.InvocationTargetException ex) { throw ex.getCause(); }
                    }
                }));
    }

    private int dp(float v) { return Math.round(v * activity.getResources().getDisplayMetrics().density); }

    private WebView web() {
        try {
            Object w = activity.getClass().getField("G").get(activity);
            return w instanceof WebView ? (WebView) w : null;
        } catch (Exception e) { return null; }
    }

    // ---------------------------------------------------------------- stability: contained errors, background, memory
    /** At most one toast per 60 s for contained internal errors. */
    static boolean toastDue(long last, long now) { return last == 0 || now - last >= 60000; }
    /** Delay before the next state read: 0.5 s in front (a title, a pause or a skip shows within half a second); stopped (background, screen off) 3 s while playing or a sleep timer runs, else 10 s. */
    static long tickDelay(boolean stopped, boolean playing, boolean sleepActive) { return !stopped ? 500 : (playing || sleepActive) ? 3000 : 10000; }
    /** Bytes of the picture cache to keep for a ComponentCallbacks2 trim level (UI hidden 20, moderate 5, low 10, critical 15, background 40+). */
    static int trimTarget(int level, int max) {
        if (level >= 40 || (level >= 15 && level < 20)) return 0;
        if (level >= 10 && level < 15) return max / 4;
        if (level >= 5 && level < 10) return max / 2;
        if (level == 20) return max / 2;
        return max;
    }
    private long lastErrToast;
    private int internalErrors;
    /** Records a contained error (class and message only): log, Diagnostic "Interne" (copyable), at most one toast a minute. Never silent. */
    private void internalError(String where, Throwable t) {
        try {
            if (t instanceof ThreadDeath) throw (ThreadDeath) t;
            if (t instanceof OutOfMemoryError) { images.evictAll(); detailCache.clear(); lastHomeRaw = null; } // real relief before going on
            String msg = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
            if (msg.length() > 200) msg = msg.substring(0, 200);
            android.util.Log.e("MelodixNativeUi", "contained error in " + where + ": " + redact(msg));
            internalErrors++;
            diag("Interne", "erreur", internalErrors, where, msg, "", "");
            long now = android.os.SystemClock.uptimeMillis();
            if (toastDue(lastErrToast, now)) { lastErrToast = now; android.widget.Toast.makeText(activity, "Erreur interne enregistrée (Paramètres > Diagnostic)", android.widget.Toast.LENGTH_SHORT).show(); }
        } catch (ThreadDeath td) { throw td; } catch (Throwable ignored) { /* the recorder itself must not crash the app */ }
    }

    private boolean stopped; // activity not started: background or screen off
    private android.app.Application.ActivityLifecycleCallbacks lifeCb;
    private android.content.ComponentCallbacks2 memCb;
    private void watchLifecycle() {
        lifeCb = new android.app.Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityStarted(Activity a) { if (a == activity && stopped) { stopped = false; main.removeCallbacks(tickRun); main.post(tickRun); } } // an immediate state read on return
            @Override public void onActivityStopped(Activity a) { if (a == activity) { stopped = true; flushDetails(); } }
            @Override public void onActivityCreated(Activity a, android.os.Bundle b) { }
            @Override public void onActivityResumed(Activity a) { if (a == activity) applySaver(); } // Android's Data Saver may have changed meanwhile ("Automatique")
            @Override public void onActivityPaused(Activity a) { if (a == activity) { flushDetails(); saveNav(); } }
            @Override public void onActivitySaveInstanceState(Activity a, android.os.Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        };
        memCb = new android.content.ComponentCallbacks2() {
            @Override public void onTrimMemory(int level) {
                images.trimToSize(trimTarget(level, 24 * 1024 * 1024));
                if (level >= 15) { detailCache.clear(); lastHomeRaw = null; }
            }
            @Override public void onLowMemory() { images.evictAll(); detailCache.clear(); lastHomeRaw = null; }
            @Override public void onConfigurationChanged(android.content.res.Configuration c) { }
        };
        try { activity.getApplication().registerActivityLifecycleCallbacks(lifeCb); activity.registerComponentCallbacks(memCb); }
        catch (Exception e) { android.util.Log.w("MelodixNativeUi", "lifecycle watch: " + e); }
    }

    private boolean dead() { return activity.isFinishing() || activity.isDestroyed(); }

    private void js(String code, final ValueCallback<String> cb) {
        WebView w = dead() ? null : web(); // a destroyed activity's WebView is never touched
        if (w != null) w.evaluateJavascript(code, cb == null ? null : new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) { try { cb.onReceiveValue(v); } catch (Throwable t) { internalError("js", t); } }
        });
        else if (cb != null) main.post(new Runnable() { @Override public void run() { cb.onReceiveValue(null); } }); // no page now: the caller still gets its answer (null)
    }

    // ---------------------------------------------------------------- layout
    private void build() {
        android.util.Log.i("MelodixNativeUi", "build");
        restoreCache();
        libGrid = "grid".equals(prefStr("lib_layout", "list"));
        animations = pref("animations", true);
        applySaver(); showUnplayable = pref("show_unplayable", true);
        if (!io.isShutdown()) io.execute(new Runnable() { @Override public void run() { trimImageCache(); } }); // a cache filled before the limit existed
        try { GREEN = Color.parseColor(prefStr("accent", "#1ed760")); } catch (Exception e) { GREEN = 0xff1ed760; }
        libFilter = prefStr("lib_filter", "");
        libSort = prefStr("lib_sort", "recent");
        ViewGroup content = (ViewGroup) activity.findViewById(android.R.id.content);
        root = new FrameLayout(activity);
        root.setTag("melodix-native-ui");
        root.setBackgroundColor(BG);
        root.setElevation(dp(20));
        root.setClickable(true); // touches never reach the WebView under the native layer

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        homeContent = new LinearLayout(activity);
        homeContent.setOrientation(LinearLayout.VERTICAL);
        homeContent.setPadding(0, 0, 0, listClearance());
        scroll.addView(homeContent, new ScrollView.LayoutParams(-1, -2));
        homePull = new PullRefresh(activity, scroll, GREEN, new Runnable() { @Override public void run() {
            homeScanTok++; homeScanStarted = false; navigate("/"); // the shelves on screen stay until the new read replaces them; tick restarts the scan
        } });
        pageArea = homePull;
        root.addView(homePull, new FrameLayout.LayoutParams(-1, -1));
        searchPane = buildSearchPane();
        searchPane.setVisibility(View.GONE);
        paneSide = dp(SIDE_PAD);
        capPane(searchPane);
        root.addView(searchPane, new FrameLayout.LayoutParams(-1, -1));
        libraryPane = buildLibraryPane();
        libraryPane.setVisibility(View.GONE);
        capPane(libraryPane);
        root.addView(libraryPane, new FrameLayout.LayoutParams(-1, -1));
        root.addView(detailBar, new FrameLayout.LayoutParams(-1, dp(56), Gravity.TOP)); // overlay above the list; height grows with the status-bar inset (pageAreaTop)

        // Bottom gradient under the mini-player and the bar (Spotify MainLayout bottom_gradient).
        View fade = bottomFade = new View(activity) { // solid black behind the mini-player and the bar, then a fade up to the end of the list's clearance
            private final Paint fp = new Paint();
            @Override protected void onDraw(Canvas c) {
                float h = getHeight(), solid = Math.min(1f, barsHeight / Math.max(1f, h));
                fp.setShader(new android.graphics.LinearGradient(0, h, 0, 0, new int[] { 0xff000000, 0xff000000, 0x00000000 }, new float[] { 0f, solid, 1f }, android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(0, 0, getWidth(), h, fp);
            }
        };
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-1, dp(230), Gravity.BOTTOM);
        root.addView(fade, fp);

        LinearLayout bottom = new LinearLayout(activity); bottomBar = bottom;
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.addView(buildMini(), new LinearLayout.LayoutParams(-1, -2));
        bottom.addView(buildNav(), new LinearLayout.LayoutParams(-1, -2));
        root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        bottom.addOnLayoutChangeListener(new View.OnLayoutChangeListener() { // mini shown/hidden, nav hidden by the keyboard, inset change
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                int h = b - t;
                if (h != barsHeight) { barsHeight = h; applyClearance(); }
            }
        });
        fullPane = buildFullPane();
        fullPane.setVisibility(View.GONE);
        root.addView(fullPane, new FrameLayout.LayoutParams(-1, -1)); // above the bar: the full player covers the screen
        mini.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showFull(true); } });
        settingsPane = buildSettingsPane();
        settingsScroll = new ScrollView(activity);
        settingsScroll.setBackgroundColor(BG);
        final ScrollView.LayoutParams spLp = new ScrollView.LayoutParams(-1, -2);
        spLp.gravity = Gravity.CENTER_HORIZONTAL;
        settingsScroll.addView(settingsPane, spLp);
        // Content width capped at 640 dp, re-evaluated at every layout: the width changes on rotation (the activity is not recreated).
        settingsScroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                int want = Math.min(r - l, dp(640));
                if (r > l && spLp.width != want) { spLp.width = want; settingsPane.setLayoutParams(spLp); }
            }
        });
        settingsScroll.setVisibility(View.GONE);
        root.addView(settingsScroll, new FrameLayout.LayoutParams(-1, -1));
        netBanner = text("Pas de connexion", 12, TEXT, true);
        netBanner.setGravity(Gravity.CENTER);
        netBanner.setBackgroundColor(BANNER);
        netBanner.setVisibility(View.GONE);
        root.addView(netBanner, new FrameLayout.LayoutParams(-1, dp(24), Gravity.TOP));
        watchNetwork();
        buildSheet();
        root.addView(sheetLayer, new FrameLayout.LayoutParams(-1, -1)); // above every pane
        final View bottomView = bottom;
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                bottomView.setPadding(0, 0, 0, in.getSystemWindowInsetBottom());
                navInset = in.getSystemWindowInsetBottom();
                pageAreaTop(in.getSystemWindowInsetTop());
                return in;
            }
        });
        root.setVisibility(View.VISIBLE); // Home shows at once; tick/showWeb decide afterwards
        // Insert the native layer INSIDE SpotiDuck's webViewContainer, as a sibling of the WebView, not above the activity.
        // The WebView stays attached and alive (playback continues); it is hidden by showWeb on native screens.
        View wvc = webContainer();
        if (wvc instanceof ViewGroup) ((ViewGroup) wvc).addView(root, new FrameLayout.LayoutParams(-1, -1));
        else content.addView(root, new FrameLayout.LayoutParams(-1, -1));
        android.util.Log.i("MelodixNativeUi", "root added to content: " + (content != null));
        root.requestApplyInsets();
        // Android back: close the native pane on top (full player, Réglages, detail), then go back to Accueil; only then leave the app.
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int keyCode, KeyEvent e) {
                if (keyCode != KeyEvent.KEYCODE_BACK || e.getAction() != KeyEvent.ACTION_UP) return false;
                return handleBack();
            }
        });
        String home = cacheStr("home");
        renderHome(home == null ? null : parse(home)); // last home at once; Spotify's live home replaces it on the next tick
        panel(home == null ? "home-skeleton" : "home-cache", attachAt);
        main.postDelayed(new Runnable() { @Override public void run() { if (!dead()) restoreNav(); } }, 1500); // the tab and page left at the last exit, if recent
        // Diagnostic: real sizes after layout (logged for the CI evidence).
        root.post(new Runnable() { @Override public void run() {
            android.util.Log.i("MelodixNativeUi", "layout root=" + root.getWidth() + "x" + root.getHeight()
                    + " vis=" + root.getVisibility() + " parent=" + (root.getParent() == null ? "none" : root.getParent().getClass().getSimpleName())
                    + " scroll=" + ((View) pageArea).getWidth() + "x" + ((View) pageArea).getHeight()
                    + " home=" + homeContent.getWidth() + "x" + homeContent.getHeight() + " children=" + homeContent.getChildCount()
                    + " rootIndex=" + (root.getParent() instanceof ViewGroup ? ((ViewGroup) root.getParent()).indexOfChild(root) + "/" + ((ViewGroup) root.getParent()).getChildCount() : -1));
        } });
    }

    /** Bottom padding that keeps the last row of every list above the mini-player and the bottom bar (their measured height + slack). */
    static int clearance(int barsHeight, int slack) { return Math.max(0, barsHeight) + slack; }
    private int barsHeight;
    private int topInset;
    private int listClearance() { return barsHeight > 0 ? clearance(barsHeight, dp(16)) : dp(170); } // 170 dp until the first layout
    private View bottomFade;
    private void applyClearance() {
        int c = listClearance();
        // The fade ends where the list's end clearance ends: a last row or a Réessayer button at the end of a list is never dimmed (it was 96 % black up to 115 dp above the bar).
        if (bottomFade != null && bottomFade.getLayoutParams().height != c) { bottomFade.getLayoutParams().height = c; bottomFade.requestLayout(); }
        if (homeContent != null) homeContent.setPadding(0, topInset + dp(8), 0, c);
        if (searchResults != null) searchResults.setPadding(0, 0, 0, c);
        if (libraryRows != null) libraryRows.setPadding(0, 0, 0, c);
    }

    /** Side padding of a pane `width` px wide whose content is capped at `cap` px and centred; never below the normal margin `base`. */
    static int sidePad(int width, int cap, int base) { return Math.max(base, (width - cap) / 2); }
    private int paneSide; // current side padding of the search and library panes (landscape / tablet cap), set at layout time

    private void capPane(final LinearLayout pane) {
        pane.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                int side = sidePad(r - l, dp(640), dp(SIDE_PAD));
                if (r > l && side != paneSide) {
                    paneSide = side;
                    if (searchPane != null) searchPane.setPadding(side, searchPane.getPaddingTop(), side, 0);
                    if (libraryPane != null) libraryPane.setPadding(side, libraryPane.getPaddingTop(), side, 0);
                    if (searchChipBar != null) { // the chip row still reaches the screen edge: it spans the wider padding and gives it back
                        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) searchChipBar.getLayoutParams();
                        lp.leftMargin = -side; lp.rightMargin = -side;
                        searchChipBar.setLayoutParams(lp);
                        searchChipBar.setPadding(side, 0, side, 0);
                    }
                }
            }
        });
    }

    private void pageAreaTop(int top) {
        topInset = top;
        if (netBanner != null) netBanner.setPadding(0, top, 0, 0);
        if (netBanner != null) netBanner.setLayoutParams(new FrameLayout.LayoutParams(-1, top + dp(24), Gravity.TOP));
        if (homeContent != null) homeContent.setPadding(0, top + dp(8), 0, listClearance());
        if (searchPane != null) searchPane.setPadding(paneSide, top + dp(8), paneSide, 0);
        if (libraryPane != null) libraryPane.setPadding(paneSide, top + dp(8), paneSide, 0);
        if (detailBar != null) { detailBar.setPadding(0, top, 0, 0); detailBar.getLayoutParams().height = top + dp(56); }
        if (settingsPane != null) settingsPane.setPadding(dp(16), top + dp(8), dp(16), dp(24));
        if (fullPane != null) fullPane.setPadding(dp(24), top + dp(8), dp(24), dp(32));
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** A pane entering: fades in while sliding in from dx pixels to the right (0 = fade only). */
    private static void enter(View v, float dx) {
        v.animate().cancel();
        if (!animations) { v.setAlpha(1f); v.setTranslationX(0f); return; }
        v.setAlpha(0f);
        v.setTranslationX(dx);
        v.animate().alpha(1f).translationX(0f).setDuration(200).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    /** A page leaving: it slides a little to the right while fading, then `done` hides it (skipped when animations are off). */
    private void exit(final View v, final Runnable done) {
        if (!animations) { done.run(); return; }
        v.animate().cancel();
        v.animate().alpha(0f).translationX(dp(28)).setDuration(140).withEndAction(new Runnable() { @Override public void run() {
            if (!detailOpen) done.run(); // a detail opened again meanwhile keeps its pane
        } }).start();
    }

    private static void rest(View v) { v.animate().cancel(); v.setAlpha(1f); v.setTranslationX(0f); }

    /** A page sliding in over the screen it covers: that screen stays visible underneath and `covered` hides it once it is covered. */
    private static void coverIn(View v, float dx, final Runnable covered) {
        v.animate().cancel();
        if (!animations) { v.setAlpha(1f); v.setTranslationX(0f); if (covered != null) covered.run(); return; }
        v.setAlpha(0f);
        v.setTranslationX(dx);
        android.view.ViewPropertyAnimator a = v.animate().alpha(1f).translationX(0f).setDuration(200).setInterpolator(new android.view.animation.DecelerateInterpolator());
        if (covered != null) a.withEndAction(covered);
        a.start();
    }

    /** A short fade that starts from a partly visible state (never from fully transparent): a tab change does not go through black. */
    private static void fadeIn(View v, float from) {
        v.animate().cancel();
        if (!animations) { v.setAlpha(1f); v.setTranslationX(0f); return; }
        v.setAlpha(from);
        v.setTranslationX(0f);
        v.animate().alpha(1f).setDuration(160).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    /** Slides in without touching the opacity: for a pane whose content was just replaced in place (nothing underneath to cross-fade with). */
    private static void slideIn(View v, float dx) {
        v.animate().cancel();
        v.setAlpha(1f);
        if (!animations) { v.setTranslationX(0f); return; }
        v.setTranslationX(dx);
        v.animate().translationX(0f).setDuration(180).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    // Scroll of the pane that shows the library list and the detail pages (one ScrollView, content replaced in place).
    private ScrollView libScroll;
    private final ScrollMem scrollMem = new ScrollMem();
    private String scrollRestoreKey; // the page Back is returning to: only then is its scroll restored (a forward open starts at the top)
    private void saveScroll() {
        if (libScroll != null && libraryPane != null && libraryPane.getVisibility() == View.VISIBLE)
            scrollMem.put(detailOpen ? detailHref : "lib-root", libScroll.getScrollY());
    }
    private void restoreScroll(final String key) {
        if (libScroll == null) return;
        final int y = scrollMem.get(key);
        if (y <= 0) return;
        if (rowsPending > 0) scrollWait = y; // rows still being added: scrolling now would clamp to the half-built list
        else libScroll.post(new Runnable() { @Override public void run() { libScroll.scrollTo(0, y); } });
    }
    private int rowsPending, scrollWait; // chunk continuations outstanding; a scroll offset waiting for them
    private void rowsStep() {
        if (rowsPending > 0 || scrollWait <= 0 || libScroll == null) return;
        final int y = scrollWait; scrollWait = 0;
        libScroll.post(new Runnable() { @Override public void run() { libScroll.scrollTo(0, y); } });
    }

    /** Rows of a list appear one after the other (first ten only). View animations: they do not collide with pressFx. */
    private static void stagger(View row, int i) {
        if (i >= 10 || !animations) return;
        android.view.animation.AlphaAnimation a = new android.view.animation.AlphaAnimation(0f, 1f);
        a.setDuration(180);
        a.setStartOffset(i * 25L);
        a.setFillBefore(true);
        row.startAnimation(a);
    }

    /** Rows of a sheet rise and fade in one after the other (first twelve), once the sheet slides up. */
    private static void riseRows(ViewGroup g, int from) {
        if (!animations || g == null) return;
        float dy = g.getResources().getDisplayMetrics().density * 14f;
        for (int i = from, k = 0; i < g.getChildCount() && k < 12; i++, k++) {
            View v = g.getChildAt(i);
            v.setAlpha(0f); v.setTranslationY(dy);
            v.animate().alpha(1f).translationY(0f).setDuration(220).setStartDelay(60L + k * 30L).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
    }

    private static void pressFx(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View t, MotionEvent e) {
                int a = e.getActionMasked();
                if (!animations) return false; // Réglages: animations off
                if (a == MotionEvent.ACTION_DOWN) t.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start();
                else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) t.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                return false; // the click still happens
            }
        });
    }

    /** A chip's pill: drawn CHIP_H tall, centred in a CHIP_TAP (48 dp) view, so the touch target is 48 dp and the look is unchanged. */
    private android.graphics.drawable.Drawable pill(int color, float radiusDp) {
        int v = dp((CHIP_TAP - CHIP_H) / 2);
        // getPadding() false: View.setBackground would otherwise replace the chip's own horizontal padding by the inset's (0), leaving the text on the pill's edges
        return new android.graphics.drawable.InsetDrawable(round(color, radiusDp), 0, v, 0, v) {
            @Override public boolean getPadding(android.graphics.Rect padding) { padding.set(0, 0, 0, 0); return false; }
        };
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private void clip(View v, final float radiusDp) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(radiusDp)); }
        });
        v.setClipToOutline(true);
    }

    // ---------------------------------------------------------------- mini-player
    static final int MINI_CARD_DP = 58, MINI_ART_DP = 40, MINI_LINE_DP = 2, NAV_BAR_DP = 56, NAV_ICON_DP = 28, NAV_LABEL_SP = 11;
    /** Vertical padding of the mini row so that row + progress line is exactly the card height around the cover. */
    static int miniRowPad() { return (MINI_CARD_DP - MINI_LINE_DP - MINI_ART_DP) / 2; }
    /** Width left to the title block of the mini row: screen minus card margins, cover, paddings and the three 48 dp controls. */
    static int miniTextWidth(int screenDp) { return screenDp - 16 - (8 + MINI_ART_DP + 8 + 8 + 4) - 2 * 48; }
    /** Width of one bottom-bar tab: the screen shared by four (Accueil, Rechercher, Bibliothèque, Créer), the narrowest case. */
    static int navTabWidth(int screenDp) { return screenDp / 4; }
    /** Longest tab label ("Bibliothèque") and bold glyph width as a fraction of the text size (generous). */
    static final int NAV_LONGEST_CHARS = 12; static final float NAV_CHAR_EM = 0.52f;
    /** Label size in dp: 11 sp scaled by the user's font scale, but never so large that the longest label overflows its tab (320 dp, 1.3x stay unclipped). */
    static float navLabelDp(float screenDp, float fontScale) {
        float fit = (navTabWidth((int) screenDp) - 4) / (NAV_LONGEST_CHARS * NAV_CHAR_EM);
        return Math.min(NAV_LABEL_SP * Math.max(1f, fontScale), Math.max(NAV_LABEL_SP, fit));
    }
    private View buildMini() {
        mini = new LinearLayout(activity);
        mini.setOrientation(LinearLayout.VERTICAL);
        mini.setBackground(round(MINI, 8));
        mini.setVisibility(View.GONE);
        mini.setElevation(dp(4));
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(miniRowPad()), dp(4), dp(miniRowPad())); // card 64 dp = row + 2 dp progress line
        miniArt = new ImageView(activity);
        miniArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniArt.setBackground(round(SURFACE, 4));
        miniArt.setContentDescription("Pochette du titre");
        clip(miniArt, 4);
        row.addView(miniArt, new LinearLayout.LayoutParams(dp(MINI_ART_DP), dp(MINI_ART_DP))); // 40 dp cover, 8 dp around it (real capture: 111 px at 2.75)
        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(8), 0, dp(8), 0); // spacer_8 [res nowplayingmini_default]
        miniTitle = text("", 14, TEXT, false); // one line "Titre • Artiste", title bold, artist 70 % (real capture)
        marquee(miniTitle);
        info.addView(miniTitle);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
        miniHeart = new ToolIcon(activity, "heart");
        miniHeart.setScale(0.6f);
        miniHeart.setContentDescription("J\u2019aime");
        miniHeart.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { toggleFav(v); } });
        row.addView(miniHeart, new LinearLayout.LayoutParams(dp(48), dp(48))); // 48 dp touch target, as the other mini controls
        miniPlay = new PlayIcon(activity);
        miniPlay.setGlyphFactor(0.855f); // bare white triangle 16 dp tall, 14.5 dp wide (real capture: 44 x 40 px at 2.75)
        miniPlay.setContentDescription("Lecture");
        miniPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePlay(v); }
        });
        // Touch target 48dp around a 40dp play glyph (mini_primary_button_size 40dp [res]).
        row.addView(miniPlay, new LinearLayout.LayoutParams(dp(48), dp(48)));
        // No next button: the real capture's mini-player has none; the swipe below does next/previous.
        mini.addView(row, new LinearLayout.LayoutParams(-1, -2));
        // Swipe the card like Spotify's carousel: left = next track, right = previous (the real SpotiDuck commands).
        mini.setOnTouchListener(new View.OnTouchListener() {
            private float x0, y0; private boolean drag;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: x0 = e.getRawX(); y0 = e.getRawY(); drag = false; return false;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                        if (!drag && Math.abs(dx) > dp(12) && Math.abs(dx) > Math.abs(dy) * 1.5f) { drag = true; v.setPressed(false); }
                        if (drag) { v.setTranslationX(dx * 0.6f); return true; }
                        return false;
                    }
                    case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL: {
                        if (!drag) return false;
                        float dx = e.getRawX() - x0;
                        v.setPressed(false);
                        v.animate().translationX(0f).setDuration(180).start();
                        if (e.getActionMasked() == MotionEvent.ACTION_UP && Math.abs(dx) > dp(80)) {
                            buzz(v);
                            { showSkipGuess(dx < 0 ? 1 : -1); act(dx < 0 ? "window.actSkipForward&&window.actSkipForward()" : "window.actSkipBack&&window.actSkipBack()"); }
                        }
                        drag = false;
                        return true;
                    }
                    default: return false;
                }
            }
        });
        FrameLayout track = new FrameLayout(activity);
        track.setBackgroundColor(0x1affffff); // white 10 % over the card colour: (92,30,16) -> (108,52,38) on the capture
        miniProgress = new FillBar(activity);
        track.addView(miniProgress, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, dp(MINI_LINE_DP));
        tp.leftMargin = tp.rightMargin = dp(8); // the capture's line starts 8 dp inside the card and sits on its bottom edge
        clip(mini, 8);
        mini.addView(track, tp);
        FrameLayout wrap = new FrameLayout(activity);
        wrap.setPadding(dp(8), 0, dp(8), 0);
        wrap.addView(mini, new FrameLayout.LayoutParams(-1, -2));
        return wrap;
    }

    /** The end of an optimistic display: the engine either confirmed it or did not (then the control goes back). Logged for the tests. */
    private static void settled(String what, Object shown, Object engine) {
        android.util.Log.i("MelodixNativeUi", "settled " + what + " shown=" + shown + " engine=" + engine + (String.valueOf(shown).equals(String.valueOf(engine)) ? " confirmed" : " reverted"));
    }

    private String playCtxHref = ""; // the page (playlist/album) the user last started playback from
    private PlayIcon heroPlay;       // the open page's big button
    /** The collapsed top bar belongs to an open page: it only followed the scroll position, so after scrolling down and leaving (Back, the bar's own arrow)
     *  it stayed on top of the Home until the next scroll. */
    private void hideSticky() { if (detailBar != null) { detailBar.setVisibility(View.GONE); detailBarAlpha = 0f; } }
    private void paintHero(boolean playing) {
        if (heroPlay == null) return;
        boolean on = Hero.ctxPlaying(playCtxHref, detailHref, playing);
        heroPlay.setPlaying(on); heroPlay.setContentDescription(on ? "Pause" : "Lire");
    }
    private void paintPlaying(boolean playing) {
        paintHero(playing);
        miniPlay.setPlaying(playing);
        miniPlay.setContentDescription(playing ? "Pause" : "Lecture");
        fullPlay.setPlaying(playing);
        fullPlay.setContentDescription(playing ? "Pause" : "Lecture");
    }
    /** The state a toggle announces (TalkBack, uiautomator): kind shuffle/fav 0|1, repeat 0 off, 1 all, 2 one. Empty for an unknown kind or state. */
    static String stateText(String kind, int state) {
        if ("shuffle".equals(kind)) return state == 0 ? "D\u00e9sactiv\u00e9" : state == 1 ? "Activ\u00e9" : "";
        if ("repeat".equals(kind)) return state == 0 ? "D\u00e9sactiv\u00e9e" : state == 1 ? "Tout" : state == 2 ? "Un titre" : "";
        if ("fav".equals(kind)) return state == 0 ? "Non aim\u00e9" : state == 1 ? "Aim\u00e9" : "";
        return "";
    }
    /** setStateDescription exists from API 30 only (the dex is compiled against API 25): called by reflection, a failure is silent. */
    private static void setStateText(View v, String t) {
        if (android.os.Build.VERSION.SDK_INT < 30 || t.isEmpty()) return;
        try { View.class.getMethod("setStateDescription", CharSequence.class).invoke(v, t); } catch (Throwable ignore) { }
    }
    private void paintShuffle(boolean on) { fullShuffle.setTint(on ? GREEN : TEXT); setOn(fullShuffle, on); setStateText(fullShuffle, stateText("shuffle", on ? 1 : 0)); }
    private void paintRepeat(int rp) {
        fullRepeat.setKind(rp == 2 ? "repeat_one" : "repeat");
        fullRepeat.setTint(rp > 0 ? GREEN : TEXT);
        setOn(fullRepeat, rp > 0); setStateText(fullRepeat, stateText("repeat", rp));
    }
    private void paintFav(boolean fav) {
        if (lastFavSeen != null && lastFavSeen != fav) { likedMap.clear(); dropLikedPage(); } // the like state changed elsewhere: the rows' answers are stale
        lastFavSeen = fav;
        fullHeart.setKind(fav ? "heart_on" : "heart");
        fullHeart.setTint(fav ? GREEN : TEXT);
        setOn(fullHeart, fav); setOn(miniHeart, fav);
        setStateText(fullHeart, stateText("fav", fav ? 1 : 0)); setStateText(miniHeart, stateText("fav", fav ? 1 : 0));
        fullHeart.setContentDescription(fav ? "Retirer des titres aim\u00e9s" : "J\u2019aime");
        miniHeart.setKind(fav ? "heart_on" : "heart");
        miniHeart.setTint(fav ? GREEN : TEXT);
        miniHeart.setContentDescription(fav ? "Retirer des titres aim\u00e9s" : "J\u2019aime");
    }
    /** A small pop on the control that was pressed, so a press is never visually inert. */
    private void pop(View v) {
        if (!animations) return;
        v.animate().cancel();
        v.setScaleX(0.8f); v.setScaleY(0.8f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(new android.view.animation.OvershootInterpolator(2.2f)).start();
    }
    /** The engine's actPlayPause takes an explicit target and does nothing when it already matches: a toggle (null) could invert a stale display. */
    static String playCall(boolean play) { return "window.actPlayPause&&window.actPlayPause(" + play + ")"; }
    private void togglePlay(View v) {
        if (!tap("play")) return; // a double tap is one command: the display and the engine would otherwise run two steps apart
        buzz(v);
        curPlaying = !curPlaying; holdPlay = android.os.SystemClock.uptimeMillis() + 1500;
        android.util.Log.i("MelodixNativeUi", "press play shown=" + curPlaying);
        paintPlaying(curPlaying); pop(v);
        main.removeCallbacks(progressTick);
        basePlaying = curPlaying; baseAt = android.os.SystemClock.uptimeMillis();
        if (basePlaying) main.postDelayed(progressTick, 100);
        act(playCall(curPlaying)); // explicit target, never a blind toggle
        if (curPlaying) playRetry(++playPress, 0);
    }
    /** After a restart the first play command can be taken without any sound (the page is not yet the active device): while the engine still says "paused" the same explicit command is sent again, twice at most, so one press is enough. */
    private int playPress;
    private void playRetry(final int id, final int n) {
        main.postDelayed(new Runnable() { @Override public void run() {
            if (dead() || id != playPress || !curPlaying) return; // a newer press, or the user paused meanwhile
            js(STATE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                JSONObject st = parse(v);
                if (dead() || id != playPress || !curPlaying || st == null || !"open.spotify.com".equals(st.optString("host")) || st.optBoolean("playing", false)) return;
                android.util.Log.i("MelodixNativeUi", "play retry " + (n + 1) + ": the engine still says paused");
                holdPlay = android.os.SystemClock.uptimeMillis() + 1500;
                act(playCall(true));
                if (n < 3) playRetry(id, n + 1);
            } });
        } }, n == 0 ? 700 : 900 + 300 * n);
    }
    private void toggleShuffle(View v) {
        if (!tap("shuffle")) return; // a double tap is one command: the display and the engine would otherwise run two steps apart
        buzz(v);
        curShuffle = !curShuffle; holdShuffle = android.os.SystemClock.uptimeMillis() + 1500;
        android.util.Log.i("MelodixNativeUi", "press shuffle shown=" + curShuffle);
        paintShuffle(curShuffle); pop(v);
        act(shuffleCall(curShuffle));
        final boolean target = curShuffle; final int id = ++shufflePress;
        main.postDelayed(new Runnable() { @Override public void run() { // one retry when the engine did not take the command
            js(STATE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                JSONObject st = parse(v);
                if (st == null || !shuffleRetry(st.optBoolean("shuffleRead"), st.optBoolean("shuffle"), target, id, shufflePress)) return;
                android.util.Log.i("MelodixNativeUi", "shuffle retry target=" + target + " engine=" + st.optBoolean("shuffle"));
                holdShuffle = android.os.SystemClock.uptimeMillis() + 1500;
                act(shuffleCall(target));
            } });
        } }, 900);
    }
    private int shufflePress;
    private void toggleRepeat(View v) {
        if (!tap("repeat")) return; // a double tap is one command: the display and the engine would otherwise run two steps apart
        buzz(v);
        curRepeat = (curRepeat + 1) % 3; holdRepeat = android.os.SystemClock.uptimeMillis() + 1500; // the engine's own order: off, all, one
        android.util.Log.i("MelodixNativeUi", "press repeat shown=" + curRepeat);
        paintRepeat(curRepeat); pop(v);
        act("window.actRepeat&&window.actRepeat()");
    }
    /** A like/unlike changes Titres likés: its saved copy is dropped so a reopen never shows the old list. */
    private void dropLikedPage() { detailCache.remove("/collection/tracks"); detailFull.remove("/collection/tracks"); saveDetails("/collection/tracks"); } // the page is gone from the cache: the next snapshot no longer holds it
    private void toggleFav(View v) {
        if (!tap("fav")) return; // a double tap is one command: the display and the engine would otherwise run two steps apart
        buzz(v); dropLikedPage();
        curFav = !curFav; holdFav = android.os.SystemClock.uptimeMillis() + 1500;
        android.util.Log.i("MelodixNativeUi", "press fav shown=" + curFav);
        paintFav(curFav); pop(v);
        act("window.actAddToFav&&window.actAddToFav()");
    }

    /** Optimistic holds and the running bar end with the session (player gone, page reloaded): the next read is taken as it is. */
    private void clearPlayerState() {
        holdPlay = holdShuffle = holdRepeat = holdFav = 0; seekUntil = 0;
        curPlaying = false; basePlaying = false; stalled = false; advanceAt = 0; rawPos = -1;
        main.removeCallbacks(progressTick);
    }

    private void updateMini(JSONObject s) {
        probeCreate(); // throttled: decides whether the bottom bar's Créer tab can work
        String title = s.optString("track", "");
        if (title.isEmpty() && !layoutCheck.isEmpty()) {
            // Layout check (test launch only): the player panes stay on screen in their honest empty state, with no track and no
            // data, so their geometry and controls can be captured. Nothing is played or simulated.
            mini.setVisibility(View.VISIBLE);
            if ("full".equals(layoutCheck) && fullPane.getVisibility() != View.VISIBLE) showFull(true);
            return;
        }
        long nowE = android.os.SystemClock.uptimeMillis();
        // A tapped row shows at once in the mini and full players while the engine still reports the previous track (display only: the logic below keeps reading the engine's own title)
        if (!optTitle.isEmpty() && (nowE >= optUntil || title.equals(optTitle))) optTitle = "";
        final boolean optHold = !optTitle.isEmpty() && !title.isEmpty();
        final String dTitle = optHold ? optTitle : title, dArtist = optHold ? optArtist : s.optString("artist", ""), dCover = optHold && !optCover.isEmpty() ? optCover : s.optString("cover", "");
        if (!title.isEmpty()) emptySince = 0;
        else if (emptySince == 0) emptySince = nowE;
        if (title.isEmpty() && !hideDue(nowE, emptySince, 2000)) return; // a track change or page reload reads empty for a moment: the player stays
        if (title.isEmpty()) { // nothing playing for 2 s: no mini-player, and no full player showing a track that is gone
            mini.setVisibility(View.GONE);
            if (fullPane.getVisibility() == View.VISIBLE) showFull(false);
            clearPlayerState(); // the session ended: no optimistic hold or running bar outlives the track
            return;
        }
        if (mini.getVisibility() != View.VISIBLE) {
            mini.setVisibility(View.VISIBLE);
            mini.setTranslationY(dp(24)); mini.setAlpha(0f);
            mini.animate().translationY(0f).alpha(1f).setDuration(220).start();
        }
        miniTitleOnly = title;
        setMiniLine(dTitle, dArtist);
        if (!title.equals(lastLoggedTrack)) { lastLoggedTrack = title; holdFav = 0; android.util.Log.i("MelodixNativeUi", "state " + s); refreshQueue(); } // what the engine reported for this track; an open queue is read again
        if (s.optBoolean("playing", false)) recordPlayed(title, s.optString("artist", ""), s.optString("cover", ""));
        long now = android.os.SystemClock.uptimeMillis();
        boolean ep = s.optBoolean("playing", false);
        if (holdSettled(now, holdPlay, ep == curPlaying)) { if (holdPlay != 0) settled("play", curPlaying, ep); holdPlay = 0; curPlaying = ep; }
        boolean playing = curPlaying;
        paintPlaying(playing);
        if (sleep.delayDue(android.os.SystemClock.elapsedRealtime())) sleepRun.run(); // the posted timer can be late in doze: the first state tick after the due time fires it
        if (sleep.active()) {
            if (sleep.endOfTrack() && sleep.trackDue(title, s.optDouble("pos", 0), s.optDouble("dur", 0))) {
                sleep.cancel();
                if (SleepTimer.shouldPause(ep)) act("window.actPlayPause&&window.actPlayPause(false)"); // explicit pause: never starts playback if the state changed meanwhile
            }
            paintSleep();
        }
        double pos = s.optDouble("pos", 0), dur = s.optDouble("dur", 0);
        if (posKept(s.optBoolean("posRead", true), title.equals(baseTitle))) { pos = interpPos(basePos, baseDur, baseAt, now, playing && interpFresh(realAt, now) && !stalled); dur = baseDur; } // bar absent mid-change: not a real 0:00
        boolean sameT = title.equals(baseTitle);
        baseTitle = title;
        double rp = s.optDouble("pos", 0);
        if (s.optBoolean("posRead", true)) { // a real read: the guess window restarts; the stall clock restarts when the position moved, paused, or a new track
            realAt = now;
            if (!playing || !sameT || seekUntil != 0 || Math.abs(rp - rawPos) >= 250) advanceAt = now;
            rawPos = rp;
        } else if (!sameT) { advanceAt = 0; rawPos = -1; realAt = now; }
        boolean st = playStalled(now, advanceAt, playing, s.optBoolean("posRead", true), !offline);
        if (st != stalled) android.util.Log.i("MelodixNativeUi", "player stalled=" + st + " pos=" + rp);
        stalled = st;
        if (seekUntil != 0) { // after a seek the bar stays at the asked point until the engine reports it (or the hold expires, or the track changes)
            double exp = seekExpected(seekTarget, seekAt, now, playing);
            if (title.equals(seekTrack) && seekHeld(now, seekUntil, pos, exp, 2500)) pos = exp; else seekUntil = 0;
        }
        fullDur = dur;
        lastPos = pos;
        basePos = pos; baseDur = dur; baseAt = android.os.SystemClock.uptimeMillis(); basePlaying = playing && !stalled;
        main.removeCallbacks(progressTick);
        paintMini(pos, dur);
        if (basePlaying) main.postDelayed(progressTick, 100);
        final String cover = dCover;
        if (!cover.equals(lastMiniCover)) {
            lastMiniCover = cover;
            load(miniArt, cover, 48, new ValueCallback<Bitmap>() {
                @Override public void onReceiveValue(final Bitmap b) {
                    if (io.isShutdown()) return;
                    io.execute(new Runnable() { @Override public void run() { // scaling and colour counting off the UI thread
                        int[] px = new int[16 * 16];
                        Bitmap small = Bitmap.createScaledBitmap(b, 16, 16, true);
                        small.getPixels(px, 0, 16, 0, 0, 16, 16);
                        final int c = dominantColor(px);
                        main.post(new Runnable() { @Override public void run() {
                            if (dead() || !cover.equals(lastMiniCover)) return; // the track changed meanwhile
                            mini.setBackground(round(tone(c, 0.34f), 8));
                            fullPane.setBackground(playerBg(tone(c, 0.55f), tone(c, 0.22f), BG)); lyricsColor = tone(c, 0.45f); if (lyricsPane != null) lyricsPane.setBackgroundColor(lyricsColor);
                        } });
                    } });
                }
            }, true, title);
        }
        // Full player: the same real SpotiDuck state as the mini-player.
        if (animations && !dTitle.equals(String.valueOf(fullTitle.getText())) && fullPane.getVisibility() == View.VISIBLE) {
            fullTitle.setAlpha(0.35f); fullArtist.setAlpha(0.35f);
            fullTitle.animate().alpha(1f).setDuration(140).start(); fullArtist.animate().alpha(1f).setDuration(140).start();
        }
        setIfChanged(fullTitle, dTitle);
        setIfChanged(fullArtist, dArtist);
        JSONArray ah = s.optJSONArray("artistHrefs");
        curAlbumHref = s.optString("albumHref", ""); curArtistHref = ah != null ? ah.optString(0, "") : ""; { String prevTrack = curTrackHref; curTrackHref = s.optString("trackHref", ""); curTitle = title; curArtist = s.optString("artist", ""); curCover = s.optString("cover", ""); if (!curTrackHref.equals(prevTrack)) { optNow = ""; checkNext(prevTrack); } } // the real player answers: the tap's own guess is dropped
        refreshNowRows();
        fullTitle.setClickable(!curAlbumHref.isEmpty()); fullArtist.setClickable(!curArtistHref.isEmpty()); // no link read: the touch stays on the pane (swipe)
        if (!seeking) paintProgress(pos, dur);
        if (!cover.equals(lastFullCover)) { lastFullCover = cover; load(fullArt, cover, 360, null, true); }
        // The toggles show the state read from the player (green = on); a press is shown at once and the engine's answer settles it.
        boolean es = s.optBoolean("shuffle");
        boolean shNew = shuffleShown(now, holdShuffle, curShuffle, s.optBoolean("shuffleRead"), es);
        if (s.optBoolean("shuffleRead") && shNew == es && (holdShuffle == 0 || now >= holdShuffle || es == curShuffle)) { if (holdShuffle != 0) settled("shuffle", curShuffle, es); holdShuffle = 0; }
        curShuffle = shNew;
        paintShuffle(curShuffle);
        int er = s.optInt("repeat", 0);
        if (s.optBoolean("repeatRead", true) && holdSettled(now, holdRepeat, er == curRepeat)) { if (holdRepeat != 0) settled("repeat", curRepeat, er); holdRepeat = 0; curRepeat = er; }
        paintRepeat(curRepeat);
        boolean ef = s.optBoolean("fav");
        if (s.optBoolean("favRead", true) && holdSettled(now, holdFav, ef == curFav)) { if (holdFav != 0) settled("fav", curFav, ef); holdFav = 0; curFav = ef; }
        paintFav(curFav);
        // The cover shrinks a little while paused and grows back when playing, as in Spotify.
        float coverScale = playing || !pref("player_shrink", true) ? 1f : 0.95f;
        if (Math.abs(fullArt.getScaleX() - coverScale) > 0.001f && fullPane.getVisibility() == View.VISIBLE) fullArt.animate().scaleX(coverScale).scaleY(coverScale).setDuration(260).start();
        else if (fullPane.getVisibility() != View.VISIBLE) { fullArt.setScaleX(coverScale); fullArt.setScaleY(coverScale); }
    }

    /** Progress bar, thumb and the two times of the full player, for a position inside a track of dur seconds. */
    /** The thumb grows while the finger is on the seek bar, so the point being set is easy to see; it returns to 12 dp on release. */
    private void growThumb(boolean on) {
        float k = on ? 1.5f : 1f;
        if (animations) { // a value animator drawing in onDraw: View.setScaleX would be an accessibility event per frame
            final float from = fullThumb.grow;
            android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(from, k).setDuration(120);
            va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() { @Override public void onAnimationUpdate(android.animation.ValueAnimator a) { fullThumb.setGrow((Float) a.getAnimatedValue()); } });
            va.start();
        } else fullThumb.setGrow(k);
    }

    /** A text rewritten 10 times a second must not be re-set when it did not change: each set is an accessibility event. */
    private String miniTitleOnly = "";
    /** "Titre • Artiste": title and bullet bold white, artist regular at 70 % (the capture's mini-player line). */
    private void setMiniLine(String title, String artist) {
        String line = artist.isEmpty() ? title : title + " \u2022 " + artist;
        if (line.contentEquals(miniTitle.getText())) return;
        android.text.SpannableString ss = new android.text.SpannableString(line);
        int b = artist.isEmpty() ? title.length() : title.length() + 2;
        ss.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, b, 0);
        if (b < line.length()) ss.setSpan(new android.text.style.ForegroundColorSpan(0xb3ffffff), b + 1, line.length(), 0);
        miniTitle.setText(ss);
    }
    private static void setIfChanged(TextView t, String s) { if (!s.contentEquals(t.getText())) t.setText(s); }

    private void paintProgress(double pos, double dur) {
        View ft = (View) fullProgress.getParent();
        int w = ft.getWidth();
        // The engine reports milliseconds. A missing, non-numeric or negative value is not shown as a time: unknown total is "--:--".
        boolean known = dur > 0 && !Double.isInfinite(dur) && !Double.isNaN(dur);
        double at = clampPos(pos, dur);
        double f = known ? at / dur : 0;
        fullProgress.setFraction((float) f); // drawn in onDraw: see FillBar
        fullThumb.setFraction((float) f);
        setIfChanged(fullElapsed, clockMs(at));
        setIfChanged(fullRemaining, known ? "-" + clockMs(dur - at) : "--:--");
        if (!seeking && fullThumb.getParent() instanceof View) setStateText((View) fullThumb.getParent(), known ? clockMs(at) + " sur " + clockMs(dur) : ""); // TalkBack reads the position, not only "Progression" (set only between drags: it would speak at every move)
    }

    // ---------------------------------------------------------------- bottom bar
    private View buildNav() {
        nav = new LinearLayout(activity);
        // Like Spotify, the bottom bar steps aside while the keyboard is open instead of covering the results.
        root.getViewTreeObserver().addOnGlobalLayoutListener(imeGl = new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                android.graphics.Rect r = new android.graphics.Rect();
                root.getWindowVisibleDisplayFrame(r);
                boolean ime = root.getRootView().getHeight() - r.bottom > dp(200);
                int want = ime ? View.GONE : View.VISIBLE;
                if (nav.getVisibility() != want) nav.setVisibility(want);
            }
        });
        nav.setPadding(0, 0, 0, 0);
        String[][] tabs = {{TAB_HOME, "Accueil"}, {TAB_SEARCH, "Rechercher"}, {TAB_LIBRARY, "Bibliothèque"}, {TAB_CREATE, "Créer"}};
        for (final String[] t : tabs) {
            LinearLayout b = new LinearLayout(activity);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setGravity(Gravity.CENTER);
            b.setTag(t[0]);
            b.setMinimumHeight(dp(NAV_BAR_DP));
            b.setContentDescription(t[1]);
            NavIcon icon = new NavIcon(activity, t[0]);
            b.addView(icon, new LinearLayout.LayoutParams(dp(NAV_ICON_DP), dp(NAV_ICON_DP)));
            TextView l = text(t[1], NAV_LABEL_SP, NAV_INACTIVE, false);
            l.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, navLabelDp(activity.getResources().getDisplayMetrics().widthPixels / activity.getResources().getDisplayMetrics().density, activity.getResources().getConfiguration().fontScale));
            l.setGravity(Gravity.CENTER);
            l.setSingleLine(true); l.setEllipsize(TextUtils.TruncateAt.END); // never wraps or clips on 360 dp
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = dp(5); // capture: icon box to label line box ~5.5 dp
            b.addView(l, lp);
            b.setPadding(dp(2), 0, dp(2), 0);
            final boolean create = TAB_CREATE.equals(t[0]);
            if (create) { createTab = b; b.setVisibility(View.GONE); } // shown only once the engine reports it can create playlists
            b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); if (create) createPlaylistDialog(); else selectTab(t[0]); } });
            nav.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        paintNav();
        return nav;
    }

    private View createTab;
    private void paintNav() {
        for (int i = 0; i < nav.getChildCount(); i++) {
            LinearLayout b = (LinearLayout) nav.getChildAt(i);
            boolean on = tab.equals(b.getTag());
            ((NavIcon) b.getChildAt(0)).setActive(on);
            TextView l = (TextView) b.getChildAt(1);
            l.setTextColor(on ? TEXT : NAV_INACTIVE);
            l.setTypeface(Typeface.create("sans-serif", on ? Typeface.BOLD : Typeface.NORMAL));
            b.setSelected(on);
        }
    }

    private void selectTab(String t) {
        final long t0 = android.os.SystemClock.uptimeMillis();
        final boolean retap = t.equals(tab);
        saveScroll(); // before detailOpen is reset: the page being left keeps its scroll
        tab = t;
        android.util.Log.i("MelodixNativeUi", "selectTab resets detailOpen t=" + t);
        detailOpen = false; detailReading = false; webPrerender = false; // the root is shown first; a tab switched to reopens its own last page below
        lease.release("detail"); hideSticky();
        if (!TAB_LIBRARY.equals(t) && libReadingTok == -1) lease.release("lib");
        if (!TAB_SEARCH.equals(t)) lease.release("search"); // a search left for another tab: its 60 s lease kept the Home scan out for a minute // its 300 s lease otherwise kept the Home scan out for minutes after a visit to the library
        playAfterRenderHref = null;
        if (retap) backStack.clear(t); // re-tapping the current tab returns to its root, as on Spotify
        paintNav();
        if (TAB_HOME.equals(t)) { if (!"/".equals(lastPath)) navigate("/"); showWeb(false); }
        else if (TAB_SEARCH.equals(t)) { showWeb(false); if (!lastPath.startsWith("/search")) navigate("/search"); logSearchLayout("tab");
            if (searchInput != null && searchInput.getText().toString().trim().isEmpty()) showSearchHome(); } // reads "Parcourir tout" again
        else if (TAB_LIBRARY.equals(t)) { showWeb(false); suppressStagger = true; loadLibrary(); if (!retap) restoreScroll("lib-root"); }
        else { showWeb(true); }
        View shownPane = TAB_HOME.equals(t) ? (View) pageArea : TAB_SEARCH.equals(t) ? (View) searchPane : TAB_LIBRARY.equals(t) ? (View) libraryPane : null;
        if (shownPane != null && shownPane.getVisibility() == View.VISIBLE) {
            rest(libraryPane);
            if (Transition.tab(retap) == Transition.FADE) fadeIn(shownPane, 0.55f); else rest(shownPane); // a re-tap redraws nothing
        }
        String last = backStack.top(t);
        if (last != null) {
            // showWeb() just reset the panes to the tab's root: the tab's own last page is put back in place, not opened anew
            // (no slide, no row fade-in, scroll found again).
            if (!retap) scrollRestoreKey = last;
            tabRestore = true;
            try { openDetail(last); } finally { tabRestore = false; }
        } // switching tabs keeps each tab's stack: the user finds the page they left there
        saveNav();
        panel("tab-" + t, t0);
    }

    /**
     * show=true : page Spotify web (connexion, pages non migrées) → WebView visible, couche native cachée.
     * show=false : écran natif Melodix → WebView réellement masquée (GONE, pas recouverte), couche native affichée.
     * The WebView itself is never destroyed or paused: playback keeps running underneath.
     */
    private TextView accountSub, accountBtn;

    private void rerenderHome() { renderHome(parse(lastHome.isEmpty() ? cacheStr("home") : lastHome)); }

    private JSONArray history(String key) {
        try { String v = cacheStr(key); return v == null ? new JSONArray() : new JSONArray(v); } catch (Exception e) { return new JSONArray(); }
    }
    private void record(String key, JSONObject item) {
        saveCache(key, pushHistory(history(key), item, 20).toString());
    }
    private String lastPlayedKey = "", lastLoggedTrack = "", searchRetried = "";
    // What the controls show. A press changes the display at once; the engine's own answer is read right after and, from then on, wins:
    // a refused command is shown reverting within a second, never as done. hold* = until when the shown state is kept against a stale read.
    private boolean curPlaying, curShuffle, curFav;
    private int curRepeat;
    private String baseTitle = "";
    private long holdPlay, holdShuffle, holdRepeat, holdFav;
    private void recordPlayed(String title, String artist, String cover) {
        String k = title + "|" + artist + "|" + curTrackHref + "|" + curAlbumHref; // links often arrive a tick after the title: the entry is then completed
        if (k.equals(lastPlayedKey)) return;
        lastPlayedKey = k;
        // the page open while the track starts is its context only when it is a playlist or album page
        String ctx = detailHref.startsWith("/playlist/") || detailHref.startsWith("/album/") ? detailHref : curAlbumHref;
        try { saveCache("played", PlayLog.serialize(PlayLog.append(history("played"), PlayLog.entry(title, artist, cover, curTrackHref, curAlbumHref, curArtistHref, ctx, System.currentTimeMillis())))); } catch (Exception ignored) { }
    }
    /** Opens the native search on a title and artist: the real way to reach a song played before (no link is read for it). */
    private void searchFor(String q) {
        backStack.clear(TAB_SEARCH); // a new search is the tab's root: its old pages must not cover the results
        selectTab(TAB_SEARCH);
        searchInput.setText(q);
        searchInput.setSelection(q.length());
        runSearch(q);
    }
    private static final String[][] HOME_FIXED = { { "resume", "Reprendre la lecture" }, { "recent", "Écoutés récemment" },
            { "viewed", "Consultés récemment" }, { "artists", "Artistes écoutés" } };

    /** Keys of the sections to show, in the user's saved order; keys not saved yet follow in their default order. */
    static java.util.List<String> orderKeys(java.util.List<String> available, JSONArray saved) {
        java.util.ArrayList<String> out = new java.util.ArrayList<String>();
        for (int i = 0; saved != null && i < saved.length(); i++) { String k = saved.optString(i); if (available.contains(k) && !out.contains(k)) out.add(k); }
        for (String k : available) if (!out.contains(k)) out.add(k);
        return out;
    }

    private JSONArray prefArray(String key) {
        try { return new JSONArray(prefStr(key, "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    private boolean homeHidden(String key) {
        JSONArray h = prefArray("home_hidden");
        for (int i = 0; i < h.length(); i++) if (key.equals(h.optString(i))) return true;
        return false;
    }
    /** Every section the user can place: the four personal ones, then Spotify's own shelves as last read. */
    private java.util.List<String> homeKeys() {
        java.util.ArrayList<String> k = new java.util.ArrayList<String>();
        for (String[] f : HOME_FIXED) k.add(f[0]);
        JSONObject d = parse(lastHome.isEmpty() ? cacheStr("home") : lastHome);
        JSONArray sh = d == null ? null : d.optJSONArray("shelves");
        k.addAll(shelfKeys(sh));
        return k;
    }
    /** "s:" + title for each Spotify shelf; a later shelf with a title already used gets "#2", "#3"… so none is dropped. */
    static java.util.List<String> shelfKeys(JSONArray sh) {
        java.util.ArrayList<String> k = new java.util.ArrayList<String>();
        for (int i = 0; sh != null && i < sh.length(); i++) {
            JSONObject o = sh.optJSONObject(i);
            String base = "s:" + (o == null ? "" : o.optString("t")), key = base;
            for (int n = 2; k.contains(key); n++) key = base + "#" + n;
            k.add(key);
        }
        return k;
    }
    private static String homeLabel(String key) {
        for (String[] f : HOME_FIXED) if (f[0].equals(key)) return f[1];
        return key.startsWith("s:") ? key.substring(2) : key;
    }
    private void moveHome(String key, int by) {
        java.util.List<String> ord = orderKeys(homeKeys(), prefArray("home_order"));
        if (!moveItem(ord, ord.indexOf(key), by)) return;
        settingsPrefs().edit().putString("home_order", new JSONArray(ord).toString()).apply();
        rerenderHome(); renderSettings();
    }
    private void toggleHome(String key) {
        JSONArray h = prefArray("home_hidden"), n = new JSONArray();
        boolean was = false;
        for (int i = 0; i < h.length(); i++) { if (key.equals(h.optString(i))) was = true; else n.put(h.optString(i)); }
        if (!was) n.put(key);
        settingsPrefs().edit().putString("home_hidden", n.toString()).apply();
        rerenderHome(); renderSettings();
    }

    /** Distinct artists of the songs played here, newest first: a suggestion made only from the user's own listening. */
    private JSONArray playedArtists() {
        JSONArray pl = playedHistory(), out = new JSONArray();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        for (int i = 0; i < pl.length() && out.length() < 12; i++) {
            JSONObject o = pl.optJSONObject(i);
            String a = o == null ? "" : o.optString("s").split(",")[0].trim();
            if (a.isEmpty() || !seen.add(norm(a))) continue;
            try { out.put(new JSONObject().put("t", a).put("s", "Artiste").put("i", o.optString("i")).put("round", true).put("h", o.optString("ar"))); } catch (Exception ignored) { }
        }
        return out;
    }

    // Local listening/viewing history is stored per device, not per account: it stays on disk but is not SHOWN to a signed-out view.
    private JSONArray playedHistory() { return history("played"); } // local to the device: not account data, shown whatever the account state
    private JSONArray viewedHistory() { return history("viewed"); }

    /** The profile row's second line: only what is true. Unknown (home not read yet, page broken) = nothing. */
    static String accountStatus(boolean in, boolean out) { return in ? "Afficher le profil" : out ? "Non connect\u00e9" : ""; }

    private void refreshAccount() {
        if (accountSub == null) return;
        boolean out = sess == 2, in = sess == 1;
        accountSub.setText(accountStatus(in, out)); // unknown state: no line at all
        accountSub.setVisibility(accountStatus(in, out).isEmpty() ? View.GONE : View.VISIBLE);
        accountBtn.setVisibility(out ? View.VISIBLE : View.GONE);
    }

    private void showSettings(boolean show) {
        long t0 = android.os.SystemClock.uptimeMillis();
        if (show) { settingsPage = "root"; refreshSizes(); renderSettings(); settingsScroll.scrollTo(0, 0); }
        settingsScroll.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) enter(settingsScroll, dp(40)); else rest(settingsScroll);
        if (show) panel("settings", t0);
    }

    // ---------------------------------------------------------------- Réglages: categories and native sub-pages. Every row is real:
    // the engine's Canvas flag, the engine's own preferences screen, and Melodix's own settings and data.
    private String settingsPage = "root";
    private String libSort = "recent";

    private android.content.SharedPreferences settingsPrefs() { return activity.getSharedPreferences("melodix_native_settings", Context.MODE_PRIVATE); }
    private boolean pref(String key, boolean def) { try { return settingsPrefs().getBoolean(key, def); } catch (ClassCastException e) { return def; } }
    private String prefStr(String key, String def) { try { return settingsPrefs().getString(key, def); } catch (ClassCastException e) { return def; } }

    /** A tap's haptic feedback, unless the user turned it off in Réglages > Lecteur. */
    private void buzz(View v) { buzz(v, android.view.HapticFeedbackConstants.VIRTUAL_KEY); }
    private void buzz(View v, int kind) { if (pref("haptics", true)) v.performHapticFeedback(kind); }

    private LinearLayout buildSettingsPane() {
        LinearLayout p = new LinearLayout(activity);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackgroundColor(BG);
        p.setPadding(dp(16), dp(8), dp(16), dp(24));
        return p;
    }

    private String settingsParent = "root"; // where the radio page returns to
    private String radioTitle = ""; private String[] radioLabels = new String[0]; private int radioSel = -1; private IntAction radioAction;
    private String profileName = "", profileHref = "";
    private TextView accountName;
    private JSONObject webPrefs; private long webPrefsAt; private boolean webPrefsBusy; // Spotify's preferences page, as last read (null = never read)

    private void openSettingsPage(String page) { openSettingsPage(page, true); }
    private void openSettingsPage(String page, boolean forward) {
        boolean slide = settingsSlides(settingsPage, page, forward, animations), same = page.equals(settingsPage);
        settingsPage = page;
        renderSettings();
        if (!same) settingsScroll.scrollTo(0, 0); // the same page again keeps its place
        // Forward to a different page: it slides in (opacity untouched). Back, or the same page again: no replay at all.
        if (settingsScroll.getVisibility() == View.VISIBLE) { if (slide) slideIn(settingsScroll, dp(40)); else rest(settingsScroll); }
        if (forward && WEB_PAGES.contains(page)) ensureWebPrefs(false);
        if (forward && "data".equals(page)) refreshSizes();
    }

    /** A radio page: the choices are drawn as radio rows; a tap runs the action, then goes back to the page that opened it. */
    private void openRadio(String title, String[] labels, int selected, IntAction action) {
        settingsParent = settingsPage; radioTitle = title; radioLabels = labels; radioSel = selected; radioAction = action;
        openSettingsPage("radio");
    }

    /** Back inside Réglages: a sub-page returns to the root, a radio page to the page that opened it, the root closes the pane. */
    private void settingsBack() {
        String t = settingsBackTarget(settingsPage, settingsParent);
        if (t == null) showSettings(false); else openSettingsPage(t, false);
    }

    /** Whether a settings page change plays the slide: forward only, to another page, with animations on. */
    static boolean settingsSlides(String from, String to, boolean forward, boolean anim) { return anim && forward && to != null && !to.equals(from); }

    /** Where Back goes from a settings page: null = close Réglages. */
    static String settingsBackTarget(String page, String parent) {
        if ("root".equals(page)) return null;
        if ("radio".equals(page) && parent != null && !parent.isEmpty() && !"radio".equals(parent)) return parent;
        return "root";
    }

    static String settingsTitle(String page) {
        return "home".equals(page) ? "Accueil" : "library".equals(page) ? "Bibliothèque" : "appearance".equals(page) ? "Thème et accent"
                : "content".equals(page) ? "Contenu et affichage" : "playback".equals(page) ? "Lecture" : "quality".equals(page) ? "Qualité audio"
                : "data".equals(page) ? "Données et stockage" : "access".equals(page) ? "Accessibilité" : "about".equals(page) ? "À propos" : "diagnostic".equals(page) ? "Diagnostic" : "Paramètres et confidentialité";
    }

    private void renderSettings() {
        final LinearLayout p = settingsPane;
        clearBox(p);
        LinearLayout bar = new LinearLayout(activity);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        ToolIcon back = new ToolIcon(activity, "s_back");
        back.setContentDescription("Retour");
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { settingsBack(); } });
        bar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = text("radio".equals(settingsPage) ? radioTitle : settingsTitle(settingsPage), 20, TEXT, true);
        title.setPadding(dp(8), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams barl = new LinearLayout.LayoutParams(-1, dp(56));
        barl.leftMargin = -dp(10); // the arrow's own padding lines it up with the rows
        p.addView(bar, barl);
        if (!SUB_PAGES.contains(settingsPage)) { settingsRoot(p); return; }
        // A page is flat on the page background: bold small group headers, full-width 64 dp rows, no cards.
        if ("home".equals(settingsPage)) settingsHome(p);
        else if ("library".equals(settingsPage)) settingsLibrary(p);
        else if ("content".equals(settingsPage)) settingsContent(p);
        else if ("playback".equals(settingsPage)) settingsPlayback(p);
        else if ("quality".equals(settingsPage)) settingsQuality(p);
        else if ("data".equals(settingsPage)) settingsData(p);
        else if ("appearance".equals(settingsPage)) settingsAppearance(p);
        else if ("about".equals(settingsPage)) settingsAbout(p);
        else if ("access".equals(settingsPage)) settingsAccess(p);
        else if ("radio".equals(settingsPage)) settingsRadio(p);
        else settingsDiagnostic(p);
    }

    static final java.util.List<String> SUB_PAGES = java.util.Arrays.asList("home", "library", "content", "playback", "quality", "data", "appearance", "about", "diagnostic", "radio", "access");
    static final java.util.List<String> WEB_PAGES = java.util.Arrays.asList("content", "playback", "quality"); // the pages whose rows come from Spotify's preferences page

    // Root = Spotify Android's "Paramètres et confidentialité": profile row, then bold group headers over 64 dp rows.
    private void settingsRoot(LinearLayout p) {
        addProfileHeader(p);
        p.addView(settingsSection("Compte"));
        p.addView(iconRow("premium", settingsRow("Plan Premium", "Votre abonnement, sur le site de Spotify", linkClick("premium"))));
        p.addView(iconRow("shield", settingsRow("Données personnelles", "Vos informations et leur utilisation, sur le site de Spotify", linkClick("data"))));
        p.addView(iconRow("lock", settingsRow("Confidentialité", "La politique de confidentialité de Spotify", linkClick("privacy"))));
        p.addView(settingsSection("Contenu et affichage"));
        p.addView(iconRow("language", valueRow("Langue de l’appli", "", languageName(java.util.Locale.getDefault()), systemClick("applocale"))));
        p.addView(iconRow("content", settingsRow("Contenu et affichage", "Contenu explicite, Canvas, langue de Spotify", pageClick("content"))));
        p.addView(iconRow("theme", valueRow("Thème et accent", "", accentName(prefStr("accent", "#1ed760")), pageClick("appearance"))));
        p.addView(iconRow("home", settingsRow("Accueil", "Sections affichées et leur ordre", pageClick("home"))));
        p.addView(iconRow("library", settingsRow("Bibliothèque", "Tri et affichage par défaut", pageClick("library"))));
        p.addView(settingsSection("Lecture"));
        p.addView(iconRow("play", settingsRow("Lecture", "Lecture automatique, fondu enchaîné, volume, pochette, retour haptique", pageClick("playback"))));
        if (equalizerAvailable()) p.addView(iconRow("speaker", settingsRow("Égaliseur", "L’égaliseur du système Android (réglage de l’appareil, pas du moteur)", new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); openEqualizer(); } })));
        p.addView(settingsSection("Qualité audio"));
        String q = webPrefState(webPrefs, "quality");
        p.addView(iconRow("quality", valueRow("Qualité du flux", "", "select".equals(q) ? selectLabel(webPrefs, "quality") : "", pageClick("quality"))));
        p.addView(settingsSection("Appareils"));
        p.addView(iconRow("speaker", settingsRow("Appareils audio et Bluetooth", "Les réglages Bluetooth d’Android", systemClick("bluetooth"))));
        p.addView(settingsSection("Notifications"));
        p.addView(iconRow("bell", settingsRow("Notifications", "Les réglages de notification de Melodix dans Android", systemClick("notifications"))));
        p.addView(settingsSection("Données et stockage"));
        p.addView(iconRow("storage", settingsRow("Données et stockage", "Cache d’images : " + (imgBytes < 0 ? "…" : formatBytes(imgBytes)) + ", historiques, économiseur", pageClick("data"))));
        p.addView(settingsSection("Accessibilité"));
        LinearLayout acc = settingsRow("Accessibilité", "Taille du texte, réduction des animations, retour haptique", pageClick("access"));
        acc.setPadding(acc.getPaddingLeft() + dp(40), acc.getPaddingTop(), acc.getPaddingRight(), acc.getPaddingBottom()); // no icon fits: aligned with the rows that have one
        p.addView(acc);
        p.addView(settingsSection("À propos"));
        p.addView(iconRow("info", valueRow("À propos", "", versionName(), pageClick("about"))));
        if (pref("diagnostic", true)) {
            p.addView(settingsSection("Diagnostic"));
            p.addView(iconRow("pulse", settingsRow("Diagnostic", "Chargements, données et erreurs (temporaire)", pageClick("diagnostic"))));
        }
        if (sess == 1) {
            p.addView(outlinedButton("Se déconnecter", "Se déconnecter de Spotify", new Runnable() { @Override public void run() {
                confirm("Se déconnecter ?", "Spotify sera déconnecté sur cet appareil. Vos réglages Melodix sont conservés.", "Se déconnecter", new Runnable() { @Override public void run() { logout(); } });
            } }, false));
        }
    }

    /** A row with its 24 dp leading icon (Spotify's settings root). */
    private LinearLayout iconRow(String icon, LinearLayout line) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(24), dp(24));
        lp.rightMargin = dp(16);
        line.addView(new SettingsGlyph(activity, icon, TEXT), 0, lp);
        return line;
    }

    private View.OnClickListener pageClick(final String page) { return new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); openSettingsPage(page); } }; }
    private View.OnClickListener linkClick(final String key) { return new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); openSystemUrl(spotifyUrl(key)); } }; }
    private View.OnClickListener systemClick(final String key) { return new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); openSystem(key); } }; }

    private void addProfileHeader(LinearLayout p) {
        // Profile row: avatar, name and "Afficher le profil", read from Spotify's page (signed in or not); the real login action when signed out.
        LinearLayout card = new LinearLayout(activity);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(dp(80));
        FrameLayout avatar = new FrameLayout(activity);
        avatar.setBackground(round(CHIP, 28));
        ToolIcon who = new ToolIcon(activity, "user");
        who.setClickable(false);
        avatar.addView(who, new FrameLayout.LayoutParams(dp(56), dp(56)));
        card.addView(avatar, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout acol = new LinearLayout(activity);
        acol.setOrientation(LinearLayout.VERTICAL);
        acol.setPadding(dp(16), 0, dp(8), 0);
        accountName = text(profileDisplayName(profileName), 20, TEXT, true);
        acol.addView(accountName);
        accountSub = text("", 13, SUBDUED, false);
        acol.addView(accountSub);
        card.addView(acol, new LinearLayout.LayoutParams(0, -2, 1f));
        accountBtn = text("Se connecter", 14, 0xff000000, true);
        accountBtn.setGravity(Gravity.CENTER);
        accountBtn.setBackground(round(TEXT, 20));
        accountBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        accountBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { login(); } });
        card.addView(accountBtn);
        final SettingsGlyph chev = new SettingsGlyph(activity, "chevron", SUBDUED);
        card.addView(chev, new LinearLayout.LayoutParams(dp(24), dp(24)));
        card.setClickable(true);
        card.setContentDescription("Afficher le profil");
        card.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v);
            if (sess == 2) login();
            else if (sess == 1 && profileHref.startsWith("/")) { showSettings(false); showWeb(true); navigate(profileHref); } // Spotify's own profile page, in the WebView
            else toast(sess == 1 ? "Profil introuvable sur la page Spotify" : "État du compte inconnu");
        } });
        pressFx(card);
        p.addView(card, new LinearLayout.LayoutParams(-1, -2));
        refreshAccount();
        // BEST EFFORT, selectors unverified: the name and profile link of Spotify's user widget.
        js(PROFILE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject o = parse(v);
            if (o == null) return;
            profileName = o.optString("n"); profileHref = o.optString("h");
            if (accountName != null && !profileDisplayName(profileName).equals(accountName.getText().toString())) accountName.setText(profileDisplayName(profileName));
        } });
    }

    private void login() {
        showSettings(false);
        loginRequested = true;
        showWeb(true); // the official Spotify login page, in the WebView
        js("(function(){var b=document.querySelector('[data-testid=\"login-button\"]');if(b)b.click();})()", null);
    }

    /** Real logout, through Spotify's own page like a user would: open the user menu, click its logout entry. BEST EFFORT (selectors unverified);
     *  when the page has no such entry the failure is shown, nothing is faked. */
    private void logout() {
        js(LOGOUT_OPEN_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (v == null || !v.contains("opened")) { toast("Compte introuvable sur la page Spotify : déconnexion impossible"); return; }
            main.postDelayed(new Runnable() { @Override public void run() {
                js(LOGOUT_CLICK_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String r) {
                    if (r != null && r.contains("ok")) { toast("Déconnexion demandée à Spotify"); wasIn = false; showSettings(false); }
                    else toast("Entrée « Se déconnecter » introuvable sur la page Spotify");
                } });
            } }, 700);
        } });
    }

    // BEST EFFORT, selectors UNVERIFIED (no Spotify page could be loaded here): the user widget's name and profile link.
    static final String PROFILE_JS = "(function(){var u=document.querySelector('[data-testid=\"user-widget-link\"]');if(!u)return '';"
            + "var n=document.querySelector('[data-testid=\"user-widget-name\"]');"
            + "return JSON.stringify({n:((n&&n.textContent)||u.getAttribute('aria-label')||u.getAttribute('title')||'').trim(),h:(u.getAttribute('href')||'').split('?')[0]});})()";
    // BEST EFFORT, selectors UNVERIFIED: open Spotify's user menu, then click its logout entry (test id, else visible text).
    static final String LOGOUT_OPEN_JS = "(function(){var u=document.querySelector('[data-testid=\"user-widget-link\"],[data-testid=\"user-widget-avatar\"]');if(!u)return 'nouser';u.click();return 'opened';})()";
    static final String LOGOUT_CLICK_JS = "(function(){var e=document.querySelector('[data-testid=\"user-widget-dropdown-logout\"]');"
            + "if(!e)e=[].slice.call(document.querySelectorAll('[role=menuitem],button,a')).filter(function(x){return /^(se d[ée]connecter|log out|logout)$/i.test((x.textContent||'').trim());})[0];"
            + "if(!e)return 'nomenu';e.click();return 'ok';})()";

    static String profileDisplayName(String raw) {
        String s = raw == null ? "" : raw.replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? "Compte Spotify" : s;
    }

    /** The real Spotify pages (account pages live on www.spotify.com, another origin than the engine's open.spotify.com: they open in the system browser). */
    static String spotifyUrl(String key) {
        String b = "https://www.spotify.com/";
        return "premium".equals(key) ? b + "account/subscription/" : "data".equals(key) ? b + "account/privacy/" : "privacy".equals(key) ? b + "legal/privacy-policy/"
                : "terms".equals(key) ? b + "legal/end-user-agreement/" : "cookies".equals(key) ? b + "legal/cookies-policy/" : "support".equals(key) ? "https://support.spotify.com/" : "overview".equals(key) ? b + "account/overview/" : b;
    }

    /** The Android settings screen of a row. */
    static String systemAction(String key) {
        return "applocale".equals(key) ? "android.settings.APP_LOCALE_SETTINGS" : "notifications".equals(key) ? "android.settings.APP_NOTIFICATION_SETTINGS"
                : "bluetooth".equals(key) ? "android.settings.BLUETOOTH_SETTINGS" : "battery".equals(key) ? "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS"
                : "accessibility".equals(key) ? "android.settings.ACCESSIBILITY_SETTINGS" : "datasaver".equals(key) ? "android.settings.IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS" : "storage".equals(key) ? "android.settings.APPLICATION_DETAILS_SETTINGS" : "android.settings.SETTINGS";
    }

    private void openSystem(String key) {
        String pkg = activity.getPackageName();
        Intent i = new Intent(systemAction(key));
        if ("notifications".equals(key)) i.putExtra("android.provider.extra.APP_PACKAGE", pkg);
        else if ("applocale".equals(key) || "storage".equals(key) || "datasaver".equals(key)) i.setData(android.net.Uri.parse("package:" + pkg));
        try { activity.startActivity(i); }
        catch (Exception e) {
            if ("applocale".equals(key)) { try { activity.startActivity(new Intent("android.settings.LOCALE_SETTINGS")); return; } catch (Exception ignored) { } }
            toast("Réglage indisponible sur cet appareil");
        }
    }

    private void openSystemUrl(String url) {
        try { activity.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)); }
        catch (Exception e) { toast("Aucun navigateur pour ouvrir ce lien"); }
    }

    static String languageName(java.util.Locale l) {
        String n = l.getDisplayLanguage(l);
        return n.isEmpty() ? "" : n.substring(0, 1).toUpperCase(l) + n.substring(1);
    }

    // ---------------------------------------------------------------- Spotify's web preferences page (open.spotify.com/preferences), read and driven like the player.
    // BEST EFFORT, selectors UNVERIFIED: controls are found by their visible/aria label text (FR and EN), switches by input[type=checkbox] / role=switch,
    // choices by <select>. A control the page does not have is "absent" (its row is omitted); a page that cannot be read is "unread" (row shows "Non lu").
    static final String WEBPREFS_JS = "function(op,key,val){"
            + "var K={explicit:/contenu explicite|explicit content/i,autoplay:/lecture automatique|autoplay/i,crossfade:/fondu|crossfade/i,automix:/automix/i,"
            + "gapless:/sans blanc|gapless|sans interruption/i,normalize:/normalis|normalize/i,mono:/\\bmono\\b/i,"
            + "quality:/qualit[eé] (du flux|audio|de streaming)|streaming quality|audio quality/i,language:/^(langue|language)/i,volume:/niveau (du|de) volume|volume level/i,xfade:/fondu|crossfade/i};"
            + "var SW='input[type=checkbox],[role=switch],[role=checkbox]';"
            + "function tx(e){return String((e&&(e.innerText||e.textContent))||'').replace(/\\s+/g,' ').trim();}"
            + "function lab(c){var s=c.getAttribute('aria-label');if(s)return s;"
            + "if(c.id){var l=document.querySelector('label[for=\"'+c.id+'\"]');if(l)return tx(l);}"
            + "var lb=c.getAttribute('aria-labelledby');if(lb){var e=document.getElementById(lb.split(' ')[0]);if(e)return tx(e);}"
            + "var a=c;for(var i=0;i<5&&a.parentElement;i++){a=a.parentElement;var t=tx(a);if(t&&t.length<160)return t;}return '';}"
            + "function find(re,sel){var l=[].slice.call(document.querySelectorAll(sel));for(var i=0;i<l.length;i++){if(re.test(lab(l[i])))return l[i];}return null;}"
            + "function on(c){if(c.tagName==='INPUT')return !!c.checked;return c.getAttribute('aria-checked')==='true';}"
            + "if(op==='set'){var re=K[key];if(!re)return JSON.stringify({ok:0,e:'key'});"
            + "if(key==='xfade'){var r=find(re,'input[type=range]');if(!r)return JSON.stringify({ok:0,e:'absent'});var dr=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');if(dr&&dr.set)dr.set.call(r,val);else r.value=val;"
            + "r.dispatchEvent(new Event('input',{bubbles:true}));r.dispatchEvent(new Event('change',{bubbles:true}));return JSON.stringify({ok:1});}"
            + "if(key==='quality'||key==='language'||key==='volume'){var s=find(re,'select');if(!s)return JSON.stringify({ok:0,e:'absent'});"
            + "var d=Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype,'value');if(d&&d.set)d.set.call(s,val);else s.value=val;"
            + "s.dispatchEvent(new Event('input',{bubbles:true}));s.dispatchEvent(new Event('change',{bubbles:true}));return JSON.stringify({ok:1});}"
            + "var c=find(re,SW);if(!c)return JSON.stringify({ok:0,e:'absent'});if(on(c)!==(val==='on'))c.click();return JSON.stringify({ok:1});}"
            + "var ready=/preferences/.test(location.pathname)&&document.querySelectorAll(SW+',select').length>0;var out={ready:ready,v:{}};"
            + "if(!ready)return JSON.stringify(out);"
            + "for(var k in K){if(k==='xfade'){var r2=find(K[k],'input[type=range]');if(r2)out.v[k]={t:'range',cur:+r2.value,min:+(r2.min||0),max:+(r2.max||12)};continue;}if(k==='quality'||k==='language'||k==='volume'){var s2=find(K[k],'select');if(s2)out.v[k]={t:'select',cur:s2.value,o:[].map.call(s2.options,function(x){return {v:x.value,t:tx(x)};})};}"
            + "else{var c2=find(K[k],SW);if(c2)out.v[k]={t:'switch',on:on(c2)};}}"
            + "return JSON.stringify(out);}";

    /** The page-side call: WEBPREFS_JS applied to (op, key, val). op = "read" or "set". */
    static String webPrefsCall(String op, String key, String val) {
        return "(" + WEBPREFS_JS + ")(" + JSONObject.quote(op) + "," + JSONObject.quote(key) + "," + JSONObject.quote(val) + ")";
    }

    /** "on" / "off" / "select" (control found) / "absent" (page read, no such control) / "unread" (page not readable): the honest state of a web setting. */
    static String webPrefState(JSONObject prefs, String key) {
        if (prefs == null || !prefs.optBoolean("ready")) return "unread";
        JSONObject v = prefs.optJSONObject("v"), c = v == null ? null : v.optJSONObject(key);
        if (c == null) return "absent";
        return "select".equals(c.optString("t")) ? "select" : "range".equals(c.optString("t")) ? "range" : c.optBoolean("on") ? "on" : "off";
    }

    /** The option labels (values = false) or values (values = true) of a web <select>, as the page lists them. */
    static String[] selectOptions(JSONObject prefs, String key, boolean values) {
        JSONObject v = prefs == null ? null : prefs.optJSONObject("v"), c = v == null ? null : v.optJSONObject(key);
        JSONArray o = c == null ? null : c.optJSONArray("o");
        String[] r = new String[o == null ? 0 : o.length()];
        for (int i = 0; i < r.length; i++) { JSONObject x = o.optJSONObject(i); r[i] = x == null ? "" : x.optString(values ? "v" : "t"); }
        return r;
    }

    static int selectIndex(JSONObject prefs, String key) {
        JSONObject v = prefs == null ? null : prefs.optJSONObject("v"), c = v == null ? null : v.optJSONObject(key);
        String cur = c == null ? null : c.optString("cur"), vs[] = selectOptions(prefs, key, true);
        for (int i = 0; cur != null && i < vs.length; i++) if (vs[i].equals(cur)) return i;
        return -1;
    }

    static String selectLabel(JSONObject prefs, String key) {
        int i = selectIndex(prefs, key);
        return i < 0 ? "" : selectOptions(prefs, key, false)[i];
    }

    static String webValueText(String state, boolean busy) { return "unread".equals(state) ? (busy ? "Lecture…" : "Non lu") : ""; }

    private void ensureWebPrefs(boolean force) {
        if (webPrefsBusy && android.os.SystemClock.uptimeMillis() - webPrefsStartedAt > 30000) webPrefsBusy = false; // a read whose callbacks never came back does not lock the bridge
        if (webPrefsBusy || dead()) return;
        if (!force && webPrefs != null && webPrefs.optBoolean("ready") && android.os.SystemClock.uptimeMillis() - webPrefsAt < 120000) return;
        if (sess == 2) return; // signed out: the preferences page is not available, rows stay "Non lu"
        webPrefsRun("read", "", "", webRefresh);
    }

    private final Runnable webRefresh = new Runnable() { @Override public void run() {
        if (settingsScroll != null && settingsScroll.getVisibility() == View.VISIBLE && WEB_PAGES.contains(settingsPage)) renderSettings();
    } };

    /** Opens the preferences page in the hidden WebView (same-origin, the player keeps playing), waits for its controls, reads or sets, then returns to the page it was on. */
    private void webPrefsRun(final String op, final String key, final String val, final Runnable done) {
        if (webPrefsBusy && android.os.SystemClock.uptimeMillis() - webPrefsStartedAt > 30000) webPrefsBusy = false;
        if (webPrefsBusy || dead()) return;
        webPrefsBusy = true;
        if ("read".equals(op) && done != null) main.post(done); // shows "Lecture…"
        webPrefsStartedAt = android.os.SystemClock.uptimeMillis();
        withHiddenPage("preferences", new Runnable() { @Override public void run() {
            js("location.pathname", new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                navigate("/preferences");
                webPrefsPoll(op, key, val, backPath(v), 0, done);
            } });
        } });
    }

    private long webPrefsStartedAt;
    /** The one entry through which the bridge takes the hidden page (agent 3's page lease wraps this). Runs body now. */
    private void withHiddenPage(String why, Runnable body) {
        // lowest priority: a playlist, library or search read in progress keeps the page; the bridge then waits for the next tap instead of navigating under it
        if (!lease.tryAcquire("prefs", PageLease.TASK, now(), 25000)) { webPrefsBusy = false; toast("Une lecture est en cours : réessayez dans un instant"); return; }
        body.run();
    }

    private void webPrefsPoll(final String op, final String key, final String val, final String back, final int n, final Runnable done) {
        main.postDelayed(new Runnable() { @Override public void run() {
            js(webPrefsCall("read", "", ""), new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                JSONObject r = parse(v);
                if (r != null && r.optBoolean("ready")) {
                    if (!"set".equals(op)) { webPrefsFinish(r, back, done); return; }
                    js(webPrefsCall("set", key, val), new ValueCallback<String>() { @Override public void onReceiveValue(String sv) {
                        JSONObject so = parse(sv);
                        if (so == null || so.optInt("ok") != 1) toast("Spotify n’a pas appliqué ce réglage");
                        main.postDelayed(new Runnable() { @Override public void run() {
                            js(webPrefsCall("read", "", ""), new ValueCallback<String>() { @Override public void onReceiveValue(String rv) { webPrefsFinish(parse(rv), back, done); } });
                        } }, 700);
                    } });
                } else if (n >= 16 || dead()) webPrefsFinish(r, back, done);
                else webPrefsPoll(op, key, val, back, n + 1, done);
            } });
        } }, n == 0 ? 600 : 400);
    }

    private void webPrefsFinish(JSONObject r, String back, Runnable done) {
        webPrefs = r; webPrefsAt = android.os.SystemClock.uptimeMillis(); webPrefsBusy = false; lease.release("prefs");
        // back to the page it was on, but only if the hidden page is still on /preferences (the user may have gone elsewhere meanwhile)
        final String to = back;
        js("location.pathname", new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (v == null || v.contains("/preferences")) navigate(to);
        } });
        if (done != null) done.run();
    }

    private static void addIf(LinearLayout p, View v) { if (v != null) p.addView(v); }

    /** A Spotify switch read from the preferences page: the real switch when read, "Non lu" (tap = read again) when not, no row when the page lacks it. */
    private View webSwitchRow(final String key, final String title, final String sub) {
        final String st = webPrefState(webPrefs, key);
        if ("absent".equals(st) || "select".equals(st)) return null;
        if (!"on".equals(st) && !"off".equals(st)) {
            return valueRow(title, sub, webValueText(st, webPrefsBusy), new View.OnClickListener() { @Override public void onClick(View v) {
                buzz(v); if (webPrefsBusy) return; toast("Lecture des préférences de Spotify…"); ensureWebPrefs(true);
            } });
        }
        LinearLayout line = new LinearLayout(activity);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.addView(settingsRow(title, sub, null), new LinearLayout.LayoutParams(0, -2, 1f));
        final SettingsToggle sw = styledSwitch("on".equals(st));
        sw.setContentDescription(title);
        line.addView(sw);
        line.setClickable(true);
        line.setContentDescription(title);
        line.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v);
            if (webPrefsBusy) return;
            boolean now = !sw.isChecked();
            sw.setChecked(now, animations);
            webPrefsRun("set", key, now ? "on" : "off", webRefresh); // the page is read again afterwards: the row then shows what Spotify really holds
        } });
        pressFx(line);
        return line;
    }

    /** A Spotify <select> as a value row opening a radio page of the page's own options. */
    private View webSelectRow(final String key, final String title) {
        final String st = webPrefState(webPrefs, key);
        if ("absent".equals(st)) return null;
        if (!"select".equals(st)) return valueRow(title, "", webValueText(st, webPrefsBusy), new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v); if (webPrefsBusy) return; toast("Lecture des préférences de Spotify…"); ensureWebPrefs(true);
        } });
        final String[] labels = selectOptions(webPrefs, key, false), values = selectOptions(webPrefs, key, true);
        return valueRow(title, "", selectLabel(webPrefs, key), new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v);
            openRadio(title, labels, selectIndex(webPrefs, key), new IntAction() { @Override public void run(int i) { webPrefsRun("set", key, values[i], webRefresh); } });
        } });
    }

    /** Seconds offered for a web range (the crossfade length): the usual steps that fall inside the page's own min..max. */
    static int[] rangeSteps(int min, int max) {
        int[] all = { 0, 1, 2, 3, 4, 5, 6, 8, 10, 12 }; int n = 0;
        for (int v : all) if (v >= min && v <= max) n++;
        int[] r = new int[n]; n = 0; for (int v : all) if (v >= min && v <= max) r[n++] = v; return r;
    }
    /** A range control of Spotify's preferences page (crossfade length), as a choice of seconds; absent from the page = no row. */
    private View webRangeRow(final String key, final String title, String sub) {
        final String st = webPrefState(webPrefs, key);
        if (!"range".equals(st)) return null;
        JSONObject c = webPrefs.optJSONObject("v").optJSONObject(key);
        final int[] steps = rangeSteps(c.optInt("min", 0), c.optInt("max", 12));
        if (steps.length == 0) return null;
        final String[] labels = new String[steps.length]; int cur = 0;
        for (int i = 0; i < steps.length; i++) { labels[i] = steps[i] + " s"; if (steps[i] <= c.optInt("cur")) cur = i; }
        final int curI = cur;
        return valueRow(title, sub, c.optInt("cur") + " s", new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v); openRadio(title, labels, curI, new IntAction() { @Override public void run(int i) { webPrefsRun("set", key, String.valueOf(steps[i]), webRefresh); } });
        } });
    }

    private void webNote(LinearLayout p) {
        if (webPrefs == null || !webPrefs.optBoolean("ready")) p.addView(note(sess == 2 ? "Non lu : connectez-vous à Spotify pour lire ces réglages."
                : webPrefsBusy ? "Lecture de la page des préférences de Spotify…" : "Non lu : la page des préférences de Spotify n’a pas pu être lue. Touchez une ligne pour réessayer."));
        else p.addView(note("Ces réglages sont ceux de la page des préférences de Spotify (open.spotify.com/preferences), lus et modifiés sur cette page. Un réglage que la page n’a pas n’est pas affiché."));
    }

    private void settingsContent(LinearLayout p) {
        p.addView(settingsSection("Contenu"));
        addIf(p, webSwitchRow("explicit", "Contenu explicite", "Autoriser la lecture de contenu signalé comme explicite"));
        addIf(p, webSelectRow("language", "Langue de Spotify"));
        p.addView(settingsSection("Affichage"));
        p.addView(switchRow("Afficher les titres indisponibles", "Les titres indisponibles (retirés par l’artiste ou absents dans votre pays) restent visibles, grisés. Désactivé : ils sont masqués ; le nombre de titres de la playlist ne change pas.", "show_unplayable", true, new Runnable() { @Override public void run() { showUnplayable = pref("show_unplayable", true); } }));
        addCanvasRow(p);
        webNote(p);
    }

    private void settingsPlayback(LinearLayout p) {
        // Sections and descriptions follow Spotify 9.2.4 (strings of its settings; the French wording is ours, not Spotify's).
        p.addView(settingsSection("Transitions entre les titres"));
        addIf(p, webSwitchRow("crossfade", "Fondu enchaîné", "Règle la durée du fondu et du chevauchement entre les titres."));
        addIf(p, webRangeRow("xfade", "Durée du fondu", "Durée du fondu et du chevauchement entre deux titres"));
        addIf(p, webSwitchRow("gapless", "Lecture sans blanc", "Supprime les blancs ou les pauses entre les titres."));
        addIf(p, webSwitchRow("automix", "Automix", "Enchaîne les titres sans coupure dans certaines playlists."));
        p.addView(settingsSection("Contrôles d’écoute"));
        addIf(p, webSwitchRow("autoplay", "Lecture automatique", "Un contenu similaire est lu quand celui que vous écoutez se termine."));
        addIf(p, webSwitchRow("mono", "Audio mono", "Les enceintes gauche et droite jouent le même son."));
        p.addView(settingsSection("Volume"));
        addIf(p, webSwitchRow("normalize", "Normalisation du volume", "Règle le même niveau sonore pour tous les titres."));
        addIf(p, webSelectRow("volume", "Niveau du volume"));
        p.addView(settingsSection("Lecteur Melodix"));
        p.addView(switchRow("Pochette réduite en pause", "La pochette du lecteur rétrécit quand la lecture est en pause", "player_shrink", true, null));
        p.addView(switchRow("Retour haptique", "Une vibration légère sur les boutons et les gestes", "haptics", true, null));
        p.addView(switchRow("Écran allumé dans le lecteur", "L’écran ne s’éteint pas tant que le lecteur plein écran est ouvert", "keep_screen_on", false, new Runnable() { @Override public void run() { applyKeepOn(fullPane.getVisibility() == View.VISIBLE && !fullClosing); } }));
        p.addView(settingsSection("Moteur SpotiDuck"));
        p.addView(settingsRow("Préférences du moteur", "Proxy, bloqueur de publicités, lecture automatique, veille, langue", new View.OnClickListener() {
            @Override public void onClick(View v) { buzz(v); activity.startActivity(new Intent().setClassName(activity, "com.melodix.music.SettingsActivity")); }
        }));
        webNote(p);
    }

    private void settingsQuality(final LinearLayout p) {
        p.addView(settingsSection("Qualité du flux"));
        String st = webPrefState(webPrefs, "quality");
        if ("select".equals(st)) {
            final String[] labels = selectOptions(webPrefs, "quality", false), values = selectOptions(webPrefs, "quality", true);
            int cur = selectIndex(webPrefs, "quality");
            for (int i = 0; i < labels.length; i++) {
                final int k = i;
                p.addView(radioRow(labels[i], "", i == cur, new View.OnClickListener() { @Override public void onClick(View v) {
                    buzz(v); if (!webPrefsBusy) webPrefsRun("set", "quality", values[k], webRefresh);
                } }));
            }
            p.addView(note("Qualité proposée par la page des préférences de Spotify, appliquée sur cette page."));
        } else if ("absent".equals(st)) p.addView(note("La page des préférences de Spotify ne propose pas de réglage de qualité : rien à afficher."));
        else {
            webNote(p);
            p.addView(outlinedButton("Réessayer", "Lire à nouveau les préférences de Spotify", new Runnable() { @Override public void run() { ensureWebPrefs(true); } }, false));
        }
    }

    private void settingsRadio(LinearLayout p) {
        for (int i = 0; i < radioLabels.length; i++) {
            final int k = i;
            p.addView(radioRow(radioLabels[i], "", i == radioSel, new View.OnClickListener() { @Override public void onClick(View v) {
                buzz(v);
                IntAction a = radioAction;
                settingsBack();
                if (a != null) a.run(k);
            } }));
        }
    }

    private View radioRow(String title, String sub, boolean selected, View.OnClickListener c) {
        LinearLayout line = new LinearLayout(activity);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.addView(settingsRow(title, sub, null), new LinearLayout.LayoutParams(0, -2, 1f));
        line.addView(new SettingsRadio(activity, GREEN, selected));
        line.setClickable(true);
        line.setContentDescription(title);
        setOn(line, selected);
        line.setOnClickListener(c);
        pressFx(line);
        return line;
    }

    private void addCanvasRow(LinearLayout p) {
        // Canvas (SpotiDuck 1.2.9, DisableCanvas): the real switch is AndBridge.setCanvasDisabled, which sets the engine
        // flag (AppSingleton.S) and persists the preference; its state is read from that same flag.
        final LinearLayout canvasRow = settingsRow("Canvas", canvasLabel(), null);
        final TextView canvas = (TextView) canvasRow.getChildAt(1);
        final SettingsToggle sw = styledSwitch(!canvasDisabled());
        sw.setContentDescription("Canvas");
        LinearLayout canvasLine = new LinearLayout(activity);
        canvasLine.setGravity(Gravity.CENTER_VERTICAL);
        canvasLine.addView(canvasRow, new LinearLayout.LayoutParams(0, -2, 1f));
        canvasLine.addView(sw);
        canvasLine.setClickable(true);
        canvasLine.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            boolean on = canvasDisabled();
            js("window.AndBridge&&window.AndBridge.setCanvasDisabled(" + (!on) + ")", null);
            main.postDelayed(new Runnable() { @Override public void run() { canvas.setText(canvasLabel()); sw.setChecked(!canvasDisabled(), true); } }, 600);
        } });
        p.addView(canvasLine);
    }

    private String versionName() {
        try { return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return "inconnue"; }
    }

    private void settingsHome(LinearLayout p) {
        p.addView(settingsSection("Au lancement"));
        p.addView(choiceRow("Onglet au lancement", new String[] { "Dernier utilisé", "Accueil", "Recherche", "Bibliothèque" }, new String[] { "last", TAB_HOME, TAB_SEARCH, TAB_LIBRARY }, "start_tab", "last", null));
        p.addView(settingsSection("Sections de l’accueil"));
        java.util.List<String> ord = orderKeys(homeKeys(), prefArray("home_order"));
        for (final String k : ord) {
            LinearLayout line = new LinearLayout(activity);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.addView(settingsRow(homeLabel(k), k.startsWith("s:") ? "Sélection Spotify" : "Basée sur votre activité", null), new LinearLayout.LayoutParams(0, -2, 1f));
            for (int d = -1; d <= 1; d += 2) {
                final int by = d;
                FrameLayout cell = new FrameLayout(activity);
                cell.addView(new SettingsGlyph(activity, d < 0 ? "up" : "down", SUBDUED), new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
                cell.setContentDescription((d < 0 ? "Monter " : "Descendre ") + homeLabel(k));
                cell.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); moveHome(k, by); } });
                line.addView(cell, new LinearLayout.LayoutParams(dp(48), dp(48)));
            }
            SettingsToggle sw = styledSwitch(!homeHidden(k));
            sw.setContentDescription("Afficher " + homeLabel(k));
            sw.setClickable(true);
            sw.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); toggleHome(k); } });
            line.addView(sw);
            p.addView(line);
        }
        p.addView(settingsRow("Rétablir l’ordre", "Toutes les sections visibles, dans l’ordre d’origine", new View.OnClickListener() { @Override public void onClick(View v) {
            settingsPrefs().edit().remove("home_order").remove("home_hidden").apply(); rerenderHome(); renderSettings(); toast("Accueil rétabli");
        } }));
        p.addView(note("Les sélections Spotify apparaissent ici après leur premier chargement. Les sections « récemment » et « Artistes écoutés » viennent de votre activité dans Melodix, enregistrée sur cet appareil."));
    }

    private void settingsLibrary(LinearLayout p) {
        p.addView(choiceRow("Tri par défaut", new String[] { "Récent", "Alphabétique", "Créateur" }, new String[] { "recent", "alpha", "creator" }, "lib_sort", "recent", new Runnable() {
            @Override public void run() { libSort = prefStr("lib_sort", "recent"); if (libraryPane.getVisibility() == View.VISIBLE) renderLibrary(); }
        }));
        p.addView(choiceRow("Affichage par défaut", new String[] { "Liste", "Grille" }, new String[] { "list", "grid" }, "lib_layout", "list", new Runnable() {
            @Override public void run() { libGrid = "grid".equals(prefStr("lib_layout", "list")); paintLayoutToggle(); if (libraryPane.getVisibility() == View.VISIBLE) renderLibrary(); }
        }));
    }

    static final String[] ACCENT_NAMES = { "Vert", "Bleu", "Rose", "Orange", "Violet" };
    static final String[] ACCENT_VALS = { "#1ed760", "#3d91f4", "#f573a0", "#ff9f43", "#a78bfa" };
    /** The name of an accent colour ("Vert" for an unknown one: the default). */
    static String accentName(String hex) {
        for (int i = 0; i < ACCENT_VALS.length; i++) if (ACCENT_VALS[i].equalsIgnoreCase(hex)) return ACCENT_NAMES[i];
        return ACCENT_NAMES[0];
    }

    private void settingsAppearance(LinearLayout p) {
        p.addView(settingsSection("Couleur d’accent"));
        final String[] names = ACCENT_NAMES, vals = ACCENT_VALS;
        final String cur = prefStr("accent", "#1ed760");
        LinearLayout sw = new LinearLayout(activity);
        sw.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < vals.length; i++) {
            final String v = vals[i];
            Swatch c = new Swatch(activity, Color.parseColor(v), v.equals(cur));
            c.setContentDescription(names[i] + (v.equals(cur) ? ", sélectionné" : ""));
            c.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
                buzz(x);
                settingsPrefs().edit().putString("accent", v).apply();
                try { GREEN = Color.parseColor(prefStr("accent", "#1ed760")); } catch (Exception e) { GREEN = 0xff1ed760; }
                rerenderHome(); toast("Couleur appliquée aux nouveaux écrans, partout au prochain lancement"); renderSettings();
            } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48)); // 36 dp circle in a 48 dp touch cell
            sw.addView(c, lp);
        }
        p.addView(sw);
        p.addView(settingsSection("Mouvement"));
        p.addView(switchRow("Animations", "Transitions d’écrans et apparition des listes ; désactivées, tout s’affiche d’un coup", "animations", true, new Runnable() { @Override public void run() {
            animations = pref("animations", true);
        } }));
    }

    private void settingsData(final LinearLayout p) {
        p.addView(settingsSection("Économiseur de données"));
        // Spotify 9.2.4 "Data saver mode": Automatic (follows Android's Data Saver) / Always on / Always off. Effect unchanged: covers at 60 %, reads 3 to 5 times rarer.
        final int sv = java.util.Arrays.asList(SAVER_MODES).indexOf(saverMode());
        p.addView(valueRow("Économiseur de données", "Pochettes à 60 % de leur taille, lectures de l’accueil et de la bibliothèque 3 à 5 fois moins fréquentes. Automatique : suit l’économiseur de données d’Android. Ne touche pas au flux audio du moteur.",
                SAVER_LABELS[Math.max(0, sv)], new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v);
            showChoiceSheet("Économiseur de données", SAVER_LABELS, Math.max(0, sv), new IntAction() { @Override public void run(int k) {
                settingsPrefs().edit().putString("data_saver_mode", SAVER_MODES[k]).remove("data_saver").apply();
                applySaver(); hideSheet(); renderSettings();
            } });
        } }));
        p.addView(settingsSection("Diagnostic"));
        p.addView(switchRow("Diagnostic temporaire", "Affiche ou masque la ligne Diagnostic de Paramètres (chargements, données et erreurs lus sur l’appareil, rien n’est envoyé)", "diagnostic", true, null));
        p.addView(settingsSection("Android"));
        p.addView(settingsRow("Économiseur de données d’Android", "Restrictions de données en arrière-plan de Melodix, dans Android", systemClick("datasaver")));
        p.addView(settingsRow("Batterie", "Optimisation de la batterie pour Melodix, dans Android", systemClick("battery")));
        p.addView(settingsRow("Stockage de l’appli", "Espace utilisé par Melodix, dans Android", systemClick("storage")));
        p.addView(settingsSection("Utilisation"));
        p.addView(settingsRow("Cache d’images", imgBytes < 0 ? "Calcul…" : formatBytes(imgBytes) + " sur cet appareil", null));
        int li = 1; for (int k = 0; k < CACHE_LIMITS_MB.length; k++) if (CACHE_LIMITS_MB[k] == cacheLimitMb()) li = k;
        final int curLimit = li;
        p.addView(valueRow("Limite du cache", "Taille maximale des pochettes gardées sur l’appareil ; les plus anciennes partent en premier", CACHE_LIMIT_LABELS[li], new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v);
            showChoiceSheet("Limite du cache", CACHE_LIMIT_LABELS, curLimit, new IntAction() { @Override public void run(int k) {
                settingsPrefs().edit().putString("cache_limit_mb", String.valueOf(CACHE_LIMITS_MB[k])).apply();
                hideSheet(); if (!io.isShutdown()) io.execute(new Runnable() { @Override public void run() { trimImageCache(); main.post(new Runnable() { @Override public void run() { refreshSizes(); renderSettings(); } }); } });
            } });
        } }));
        p.addView(settingsRow("Copies enregistrées", savedBytes < 0 ? "Calcul…" : savedBytes <= 2 ? "Aucune page gardée pour l’instant" /* an emptied store is the 2-byte \"{}\" */ : formatBytes(savedBytes) + " de pages (albums, playlists, artistes) gardées pour un affichage immédiat", null));
        p.addView(settingsRow("Historiques", recents.length() + " recherches, " + playedHistory().length() + " écoutes, " + viewedHistory().length() + " pages consultées", null));
        p.addView(settingsSection("Stockage"));
        p.addView(actionRow("Vider le cache d’images", "Les pochettes seront téléchargées à nouveau", false, new Runnable() { @Override public void run() {
            deleteTree(imageDir()); images.evictAll(); toast("Cache d’images vidé"); refreshSizes();
        } }));
        p.addView(actionRow("Vider les copies enregistrées", "Les pages seront relues sur Spotify à la prochaine ouverture", false, new Runnable() { @Override public void run() {
            clearSavedCopies(); toast("Copies enregistrées vidées"); refreshSizes();
        } }));
        p.addView(switchRow("Confirmer avant d’effacer", "Demande une confirmation avant d’effacer les historiques", "confirm_clear", true, null));
        p.addView(actionRow("Effacer l’historique de recherche", "Recherches récentes et leurs résultats enregistrés", false, new Runnable() { @Override public void run() {
            confirmClear("Effacer l’historique de recherche ?", "Les recherches récentes seront supprimées.", new Runnable() { @Override public void run() {
                recents = new JSONArray(); searchCache = new JSONObject(); persistSearch(); showSearchHome(); toast("Historique de recherche effacé"); renderSettings(); } });
        } }));
        p.addView(actionRow("Effacer les historiques d’écoute et de consultation", "Vide les sections de l’accueil", false, new Runnable() { @Override public void run() {
            confirmClear("Effacer les historiques ?", "Les sections d’écoute et de consultation de l’accueil seront vidées.", new Runnable() { @Override public void run() {
                saveCache("played", "[]"); saveCache("viewed", "[]"); rerenderHome(); toast("Historiques effacés"); renderSettings(); } });
        } }));
        TextView danger = settingsSection("Zone sensible");
        danger.setTextColor(0xffe8736b);
        p.addView(danger);
        p.addView(actionRow("Réinitialiser les réglages Melodix", "Rend leurs valeurs d’origine aux réglages de ces pages (le moteur n’est pas touché)", true, new Runnable() { @Override public void run() {
            String keepNav = prefStr("nav_state", ""); // the place the user is, not a setting: Réinitialiser must not lose it
            settingsPrefs().edit().clear().putString("nav_state", keepNav).apply();
            libSort = "recent"; libGrid = false; paintLayoutToggle(); libFilter = ""; animations = true; applySaver(); showUnplayable = true; GREEN = 0xff1ed760; applyKeepOn(false); rerenderHome(); toast("Réglages réinitialisés"); renderSettings();
        } }));
    }

    /** Read-only report of this session's real loads. Nothing is simulated: a screen never tried shows "jamais tenté". */
    private void settingsDiagnostic(LinearLayout p) {
        p.addView(note("Lecture seule : chaque ligne vient d’un chargement réel de cette session. Rien n’est simulé. Écran temporaire, désactivable dans Données et stockage."));
        final TextView caps = (TextView) note("Détection des fonctions du moteur…");
        p.addView(caps);
        js(CAPS_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject c = parse(v);
            if (c == null || !c.optBoolean("platform")) { caps.setText("Fonctions du moteur : l’interface interne de Spotify n’est pas encore chargée (ouvrez l’accueil connecté)."); return; }
            caps.setText("Fonctions détectées dans la page Spotify : bibliothèque (ajouter, retirer, état) " + (c.optBoolean("libAdd") && c.optBoolean("libRemove") && c.optBoolean("libContains") ? "disponible" : "indisponible")
                    + " · ajout à une playlist " + (c.optBoolean("plAdd") ? "disponible" : "indisponible")
                    + " · création de playlist " + (c.optBoolean("plCreate") ? "disponible" : "indisponible")
                    + " · file d’attente " + (c.optBoolean("queueAdd") ? "disponible" : "indisponible") + ".");
        } });
        p.addView(note("Commandes refusées par le moteur : " + (cmdFails.size() == 0 ? "aucune" : "\n" + cmdFails.text())));
        p.addView(note("Historique (stockage local) : " + recents.length() + " recherches, " + playedHistory().length() + " écoutes, " + viewedHistory().length() + " pages consultées."));
        // What the hidden SpotiDuck WebView really shows right now (read-only probe): tells a page that never loaded
        // from a page that loaded but yields no sections.
        final TextView eng = (TextView) note("Moteur (WebView caché) : lecture en cours…");
        p.addView(eng);
        js("(function(){try{var b=document.body;return JSON.stringify({u:location.href,s:document.readyState,t:document.title,n:b?b.children.length:-1,"
                + "x:((b&&b.innerText)||'').replace(/\\s+/g,' ').slice(0,160),m:!!(window.Melodix&&window.Melodix.Platform),d:document.querySelectorAll('[data-testid]').length});}"
                + "catch(e){return JSON.stringify({err:String(e)});}})()", new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject o = parse(v);
            if (o == null) { eng.setText("Moteur (WebView caché) : aucune réponse (WebView absent ou page non chargée)"); return; }
            if (o.has("err")) { eng.setText("Moteur (WebView caché) : erreur de lecture : " + o.optString("err")); return; }
            eng.setText("Moteur (WebView caché) : " + o.optString("u") + " · état " + o.optString("s") + " · titre « " + o.optString("t") + " » · "
                    + o.optInt("n") + " bloc(s), " + o.optInt("d") + " data-testid · interface Spotify (Platform) : " + (o.optBoolean("m") ? "oui" : "non")
                    + "\nTexte (début) : " + o.optString("x"));
        } });
        for (final String screen : DIAG_SCREENS) {
            TextView head = text(screen, 16, TEXT, true);
            head.setPadding(0, dp(18), 0, dp(4));
            p.addView(head);
            JSONObject r = diagRecords.get(screen);
            String body;
            if (r == null) body = "jamais tenté dans cette session";
            else {
                body = r.optString("state") + " · " + r.optInt("count") + " élément(s) · " + r.optString("source")
                        + (r.optLong("ms") >= 0 ? " · " + r.optLong("ms") + " ms" : "")
                        + (r.optString("error").isEmpty() ? "" : "\nErreur : " + r.optString("error"))
                        + (r.optString("reason").isEmpty() ? "" : "\nMotif : " + r.optString("reason"))
                        + "\nDernière tentative : " + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.FRANCE).format(new java.util.Date(r.optLong("at")))
                        + (diagDetails ? "\nTexte reçu (début) : " + r.optString("raw") : "");
            }
            p.addView(note(body));
            p.addView(outlinedButton("Relancer", "Relancer : " + screen, new Runnable() { @Override public void run() { diagRetry(screen); } }, false));
        }
        p.addView(settingsSection("Actions"));
        p.addView(outlinedButton("Copier le diagnostic", "Copier le diagnostic", new Runnable() { @Override public void run() { copyDiagnostic(); } }, true));
        p.addView(actionRow("Détails techniques", diagDetails ? "masquer le texte reçu" : "afficher le début du texte reçu", false,
                new Runnable() { @Override public void run() { diagDetails = !diagDetails; renderSettings(); } }));
    }

    /** The whole diagnostic as plain text, for pasting into a message. Same records as the page; nothing is invented. */
    private void copyDiagnostic() {
        StringBuilder sb = new StringBuilder("Diagnostic Melodix\n");
        sb.append("Historique : ").append(recents.length()).append(" recherches, ").append(playedHistory().length())
          .append(" écoutes, ").append(viewedHistory().length()).append(" pages consultées.\n");
        for (String screen : DIAG_SCREENS) {
            JSONObject r = diagRecords.get(screen);
            sb.append(screen).append(" : ");
            if (r == null) sb.append("jamais tenté dans cette session\n");
            else {
                sb.append(r.optString("state")).append(" · ").append(r.optInt("count")).append(" élément(s) · ").append(r.optString("source"));
                if (r.optLong("ms") >= 0) sb.append(" · ").append(r.optLong("ms")).append(" ms");
                if (!r.optString("error").isEmpty()) sb.append(" · Erreur : ").append(r.optString("error"));
                if (!r.optString("reason").isEmpty()) sb.append(" · Motif : ").append(r.optString("reason"));
                if (!r.optString("raw").isEmpty()) sb.append("\n   Réponse de la page : ").append(r.optString("raw"));
                sb.append("\n");
            }
        }
        sb.append("Commandes refusées par le moteur (5 dernières) : ").append(cmdFails.size() == 0 ? "aucune" : "\n" + cmdFails.text()).append("\n");
        sb.append("fav probe ").append(favProbeText.isEmpty() ? "(pas encore lu)" : favProbeText).append("\n");
        android.content.ClipboardManager cm = (android.content.ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(android.content.ClipData.newPlainText("Diagnostic Melodix", sb.toString()));
        toast("Diagnostic copié");
    }

    private void diagRetry(String screen) {
        if (pageBroken && (screen.equals("Accueil") || screen.equals("Bibliothèque"))) { reloadTries = 0; nextReloadAt = android.os.SystemClock.uptimeMillis() + reloadBackoffMs(0); reloadPage(); toast("Page Spotify rechargée"); return; }
        if (screen.equals("Accueil")) { navigate("/"); toast("Accueil relancé"); return; }
        if (screen.equals("Transitions")) { showSettings(false); transitionSelfTest(); return; }
        showSettings(false);
        if (screen.equals("Bibliothèque") || screen.equals("Titres likés")) { loadLibrary(true); return; }
        if (screen.equals("Recherche")) { if (lastQuery != null && !lastQuery.isEmpty()) runSearch(lastQuery); else { selectTab(TAB_SEARCH); showSearchHome(); } return; } // no query: read the categories again
        String href = screen.equals("File d’attente") ? "/queue" : diagHrefs.get(screen);
        if (href == null) toast("Aucune page ouverte à relancer");
        else openDetail(href);
    }

    /** Real screen-transition test, no Spotify needed: plays the REAL openDetail / handleBack on the REAL panes (root → page → another page
     *  → back → back to the root) and, on every frame, measures how much of the screen the panes cover (coverage()). A dip below 100 % is
     *  a moment where the background shows through: the blink. The page opened is a placeholder address of Spotify's own site; nothing is
     *  simulated, and the engine, the session and the audio are not touched (the hidden page is sent back to the home at the end). */
    private boolean transitionTestRunning;
    private void transitionSelfTest() {
        if (dead() || transitionTestRunning) return;
        if (!animations) { diag("Transitions", "vide", 0, "écrans natifs réels", "", "animations désactivées dans les réglages : rien à mesurer", ""); return; }
        transitionTestRunning = true;
        final JSONObject albumRec = diagRecords.get("Album"); final String albumHref = diagHrefs.get("Album");
        showSettings(false);
        selectTab(TAB_HOME);
        final long start = android.os.SystemClock.uptimeMillis();
        final float[] min = { 1f };
        final int[] frames = { 0 };
        final String[] phase = { "racine" }, worst = { "" };
        final android.view.Choreographer.FrameCallback cb = new android.view.Choreographer.FrameCallback() {
            @Override public void doFrame(long nanos) {
                View[] ps = { pageArea, searchPane, libraryPane };
                float[] a = new float[ps.length];
                for (int i = 0; i < ps.length; i++) a[i] = ps[i].getVisibility() == View.VISIBLE ? ps[i].getAlpha() : 0f;
                float c = coverage(a);
                frames[0]++;
                if (c < min[0]) { min[0] = c; worst[0] = phase[0]; }
                if (android.os.SystemClock.uptimeMillis() - start < 2700) android.view.Choreographer.getInstance().postFrameCallback(this);
            }
        };
        android.view.Choreographer.getInstance().postFrameCallback(cb);
        main.postDelayed(new Runnable() { @Override public void run() { phase[0] = "ouverture depuis la racine"; openDetail("/album/melodix-transition-test-1"); } }, 300);
        main.postDelayed(new Runnable() { @Override public void run() { phase[0] = "page vers page"; openDetail("/album/melodix-transition-test-2"); } }, 900);
        main.postDelayed(new Runnable() { @Override public void run() { phase[0] = "retour à la page précédente"; handleBack(); } }, 1400);
        main.postDelayed(new Runnable() { @Override public void run() { phase[0] = "retour à la racine"; handleBack(); } }, 1900);
        main.postDelayed(new Runnable() { @Override public void run() {
            transitionTestRunning = false;
            navigate("/"); // the hidden page goes back to the home it was on
            if (albumRec != null) diagRecords.put("Album", albumRec); else diagRecords.remove("Album");
            if (albumHref != null) diagHrefs.put("Album", albumHref); else diagHrefs.remove("Album");
            int pct = Math.round(min[0] * 100f);
            String verdict = pct >= 99 ? "aucun creux : l'écran reste entièrement recouvert à chaque image"
                    : "creux de recouvrement à " + pct + " % pendant « " + worst[0] + " » : le fond apparaît";
            android.util.Log.i("MelodixNativeUi", "transition-selftest frames=" + frames[0] + " min=" + pct + " phase=" + worst[0]);
            diag("Transitions", pct >= 99 ? "ok" : "erreur", frames[0], "écrans natifs réels (openDetail / handleBack)", pct >= 99 ? "" : verdict, verdict + " · " + frames[0] + " images mesurées", "");
            toast("Transitions : " + (pct >= 99 ? "aucun creux" : "creux à " + pct + " %"));
        } }, 2800);
    }

    private long imgBytes = -1, savedBytes = -1; // sizes on disk / in the saved copies, -1 = not computed yet (computed off the main thread)

    /** Reads the two sizes on the io pool, then redraws Réglages if it is open: never called from a render, so it cannot loop. */
    private void refreshSizes() {
        if (io.isShutdown()) return;
        io.execute(new Runnable() { @Override public void run() {
            final long a = dirSize(imageDir());
            String d = cacheStr("details");
            final long b = d == null ? 0 : utf8Len(d);
            main.post(new Runnable() { @Override public void run() {
                imgBytes = a; savedBytes = b;
                if (settingsScroll != null && settingsScroll.getVisibility() == View.VISIBLE && ("data".equals(settingsPage) || "root".equals(settingsPage))) renderSettings();
            } });
        } });
    }

    static long utf8Len(String s) { try { return s.getBytes("UTF-8").length; } catch (java.io.UnsupportedEncodingException e) { return s.length(); } }

    /** The system equalizer panel, only when a handler exists (Android 11+ package visibility may hide it: then the row is simply absent). */
    private Intent equalizerIntent() {
        return new Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
                .putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, activity.getPackageName())
                .putExtra(android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE, android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC);
    }
    // targetSdk 35: Android 11+ package visibility hides the equalizer panels from resolveActivity without a <queries> entry, and the manifest is the
    // engine's (not changed), so the row was never shown on a modern phone. There it is shown and the tap itself says when no panel answers.
    private boolean equalizerAvailable() {
        if (android.os.Build.VERSION.SDK_INT >= 30) return true;
        try { return equalizerIntent().resolveActivity(activity.getPackageManager()) != null; } catch (Exception e) { return false; }
    }
    private void openEqualizer() { try { activity.startActivity(equalizerIntent()); } catch (Exception e) { toast("Égaliseur indisponible sur cet appareil"); } }

    /** Accessibilité: the text follows Android's font size (every size is in sp), the animation and haptic prefs are the same ones as elsewhere. */
    private void settingsAccess(LinearLayout p) {
        p.addView(settingsSection("Texte"));
        int pct = Math.round(activity.getResources().getConfiguration().fontScale * 100);
        p.addView(settingsRow("Taille du texte", "Suit la taille de police d’Android : " + pct + " %. Se règle dans les réglages d’accessibilité d’Android", systemClick("accessibility")));
        p.addView(settingsSection("Mouvement"));
        final LinearLayout line = new LinearLayout(activity);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(dp(64));
        line.addView(settingsRow("Réduire les animations", "Transitions d’écrans et apparition des listes supprimées (le réglage Animations de Thème et accent, inversé)", null), new LinearLayout.LayoutParams(0, -2, 1f));
        final SettingsToggle sw = styledSwitch(!animations);
        sw.setContentDescription("Réduire les animations");
        line.addView(sw);
        line.setClickable(true);
        line.setContentDescription("Réduire les animations");
        line.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            boolean reduce = !animations; // the switch shows the opposite of the stored `animations`
            settingsPrefs().edit().putBoolean("animations", !reduce).apply();
            animations = !reduce;
            sw.setChecked(reduce, false);
            buzz(v);
        } });
        p.addView(line);
        p.addView(settingsSection("Retour"));
        p.addView(switchRow("Retour haptique", "Une vibration légère sur les boutons et les gestes", "haptics", true, null));
        p.addView(note("Contraste élevé : non proposé. Melodix ne peut pas le fournir pour l’écran caché de Spotify, et ses propres couleurs ne sont pas commutables."));
    }

    /** Colon-separated upper-case hex of a SHA-256 over `cert` (the signing certificate's fingerprint). */
    static String certSha256(byte[] cert) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(cert);
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < d.length; i++) { if (i > 0) b.append(':'); b.append(String.format("%02X", d[i] & 255)); }
            return b.toString();
        } catch (java.security.NoSuchAlgorithmException e) { return ""; }
    }

    @SuppressWarnings("deprecation")
    private String signingFingerprint() {
        try {
            android.content.pm.Signature[] sg = activity.getPackageManager().getPackageInfo(activity.getPackageName(), android.content.pm.PackageManager.GET_SIGNATURES).signatures;
            return sg == null || sg.length == 0 ? "" : certSha256(sg[0].toByteArray());
        } catch (Exception e) { return ""; }
    }

    private void settingsAbout(LinearLayout p) {
        p.addView(settingsSection("Application"));
        p.addView(settingsRow("Version", versionName(), null));
        p.addView(settingsRow("Application", activity.getPackageName(), null));
        String fp = signingFingerprint();
        if (!fp.isEmpty()) p.addView(settingsRow("Certificat de signature", "SHA-256 " + fp, null));
        p.addView(settingsRow("Moteur", "SpotiDuck 1.2.9, conservé tel quel (lecture, session, MediaSession)", null));
        p.addView(settingsSection("Juridique"));
        p.addView(settingsRow("Conditions d’utilisation", "Le contrat d’utilisation de Spotify, sur son site", linkClick("terms")));
        p.addView(settingsRow("Politique de confidentialité", "La politique de confidentialité de Spotify, sur son site", linkClick("privacy")));
        p.addView(settingsRow("Politique relative aux cookies", "La politique de cookies de Spotify, sur son site", linkClick("cookies")));
        p.addView(settingsSection("Assistance"));
        p.addView(settingsRow("Assistance", "Le centre d’aide de Spotify, sur son site", linkClick("support")));
    }

    /** A pill button: primary = filled accent with black text, otherwise an outlined pill. 48 dp tall; the text is `label`. */
    private View outlinedButton(String label, String description, final Runnable action, boolean primary) {
        TextView b = text(label, 14, primary ? 0xff000000 : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(24), 0, dp(24), 0);
        GradientDrawable g = round(primary ? GREEN : 0x00000000, 24);
        if (!primary) g.setStroke(dp(1), 0xff7c7c7c);
        b.setBackground(g);
        b.setContentDescription(description);
        b.setClickable(true);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { buzz(x); action.run(); } });
        pressFx(b);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(48));
        lp.topMargin = dp(8); lp.bottomMargin = dp(8);
        FrameLayout w = new FrameLayout(activity);
        w.addView(b, new FrameLayout.LayoutParams(-2, dp(48)));
        w.setLayoutParams(lp);
        return w;
    }

    private View note(String s) {
        TextView t = text(s, 13, SUBDUED, false);
        t.setTag("note"); // read by renderSettings: notes get no separator
        t.setSingleLine(false);
        t.setPadding(0, dp(20), 0, 0);
        return t;
    }

    /** In-app message bar above the mini-player and the tabs (the APK's snackbar values: #323232, 12/14 dp padding, 6 dp elevation), instead of a
     *  system toast drawn over everything at the bottom of the screen. The log line "toast …" is kept (the smoke test reads it). */
    private TextView snack; private View bottomBar; // the mini-player + tabs block, set when the layout is built
    private final Runnable hideSnack = new Runnable() { @Override public void run() { if (snack != null) snack.animate().alpha(0f).translationY(animations ? dp(10) : 0).setDuration(150).withEndAction(new Runnable() { @Override public void run() { if (snack != null) snack.setVisibility(View.GONE); } }).start(); } };
    /** A dialog's card grows from 92 % while it fades in. */
    private void popIn(View card) {
        if (!animations) return;
        card.setAlpha(0f); card.setScaleX(0.92f); card.setScaleY(0.92f);
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200).setStartDelay(30).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }
    private void toast(final String s) {
        android.util.Log.i("MelodixNativeUi", "toast " + s);
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { main.post(new Runnable() { @Override public void run() { toast(s); } }); return; }
        if (root == null || dead() || root.getVisibility() != View.VISIBLE) { android.widget.Toast.makeText(activity, s, android.widget.Toast.LENGTH_SHORT).show(); return; } // the web page is shown (login): the native layer cannot carry it
        if (snack == null) {
            snack = text("", 14, TEXT, false);
            snack.setSingleLine(false); snack.setMaxLines(3);
            snack.setPadding(dp(16), dp(14), dp(16), dp(14));
            snack.setBackground(round(0xff323232, 8));
            snack.setElevation(dp(6));
            snack.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            root.addView(snack, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) snack.getLayoutParams();
        lp.leftMargin = lp.rightMargin = dp(8);
        lp.bottomMargin = (bottomBar != null && bottomBar.getVisibility() == View.VISIBLE ? bottomBar.getHeight() : navInset) + dp(8);
        snack.setLayoutParams(lp);
        snack.setText(s);
        snack.bringToFront(); if (sheetLayer != null && sheetShown()) sheetLayer.bringToFront(); // never over an open menu
        snack.setVisibility(View.VISIBLE); snack.setAlpha(0f); snack.setTranslationY(animations ? dp(14) : 0); snack.animate().alpha(1f).translationY(0f).setDuration(animations ? 220 : 150).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        main.removeCallbacks(hideSnack); main.postDelayed(hideSnack, 2800);
    }

    private SettingsToggle styledSwitch(boolean checked) {
        SettingsToggle sw = new SettingsToggle(activity, GREEN, checked);
        sw.setClickable(false); // the whole row handles the tap
        setOn(sw, checked);
        return sw;
    }

    private View switchRow(String title, String sub, final String key, boolean def, final Runnable after) {
        final boolean[] on = { pref(key, def) };
        LinearLayout line = new LinearLayout(activity);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.addView(settingsRow(title, sub, null), new LinearLayout.LayoutParams(0, -2, 1f));
        line.setMinimumHeight(dp(64));
        final SettingsToggle sw = styledSwitch(on[0]);
        sw.setContentDescription(title);
        line.addView(sw);
        line.setClickable(true);
        line.setContentDescription(title);
        final boolean fallback = def;
        line.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            boolean now = !pref(key, fallback);
            settingsPrefs().edit().putBoolean(key, now).apply();
            sw.setChecked(now, animations);
            buzz(v);
            if (after != null) after.run();
        } });
        return line;
    }

    private View choiceRow(final String title, final String[] labels, final String[] values, final String key, final String def, final Runnable after) {
        final int selected = radioIndex(values, prefStr(key, def));
        return valueRow(title, "", labels[Math.max(0, selected)], new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v);
            openRadio(title, labels, selected, new IntAction() { @Override public void run(int i) {
                settingsPrefs().edit().putString(key, values[i]).apply();
                if (after != null) after.run();
                renderSettings();
            } });
        } });
    }

    /** Index of `cur` in `values`; 0 (the first, default choice) when it is not there. */
    static int radioIndex(String[] values, String cur) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(cur)) return i;
        return 0;
    }

    private View actionRow(String title, String sub, boolean destructive, final Runnable action) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        row.setMinimumHeight(dp(64));
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView tt = text(title, 16, destructive ? 0xffe8736b : TEXT, false);
        tt.setSingleLine(false); tt.setEllipsize(null); tt.setMaxLines(3); // a long label wraps instead of being cut with an ellipsis
        row.addView(tt);
        TextView v = text(sub, 13, SUBDUED, false);
        v.setSingleLine(false); v.setMaxLines(2); v.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(v);
        row.setClickable(true);
        row.setContentDescription(title);
        row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { buzz(x); action.run(); } });
        pressFx(row);
        return row;
    }

    interface IntAction { void run(int i); }

    /** A small choice menu (bottom sheet): one row per label, the current one marked. */
    /** The grey grab handle at the top of Spotify's bottom sheets (seen on the real track menu): 36 x 4 dp, centred. */
    private View sheetHandle() {
        View h = new View(activity);
        h.setBackground(round(0xff7f7f7f, 2));
        h.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(4));
        lp.gravity = Gravity.CENTER_HORIZONTAL; lp.topMargin = -dp(8); lp.bottomMargin = dp(12);
        h.setLayoutParams(lp);
        return h;
    }
    private void showChoiceSheet(String title, String[] labels, int selected, final IntAction action) {
        final long t0 = android.os.SystemClock.uptimeMillis();
        clearBox(sheetPanel);
        sheetPanel.addView(sheetHandle());
        sheetPanel.setPadding(dp(16), dp(16), dp(16), dp(8) + navInset);
        TextView h = text(title, 18, TEXT, true);
        h.setPadding(0, 0, 0, dp(8));
        sheetPanel.addView(h);
        // Long lists (every playlist of the library) scroll inside a sheet capped at 60% of the screen.
        final LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        android.widget.ScrollView sv = new android.widget.ScrollView(activity) { @Override protected void onMeasure(int w, int h) {
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec((int) (activity.getResources().getDisplayMetrics().heightPixels * 0.6f), View.MeasureSpec.AT_MOST)); } };
        sv.addView(rows);
        sheetPanel.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        for (int i = 0; i < labels.length; i++) {
            final int k = i;
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(52));
            row.addView(text(labels[i], 16, i == selected ? GREEN : TEXT, i == selected), new LinearLayout.LayoutParams(0, -2, 1f));
            if (i == selected) row.addView(text("✓", 18, GREEN, true));
            row.setContentDescription(labels[i]);
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); hideSheet(); action.run(k); } });
            pressFx(row);
            rows.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        presentSheet();
        panel("sheet", t0);
    }

    private void presentSheet() {
        sheetPanel.animate().cancel();
        sheetScrim.animate().cancel();
        sheetClosing = false; // a sheet reopened while the last one slides out is not hidden by that exit
        sheetLayer.setVisibility(View.VISIBLE);
        sheetScrim.setAlpha(0f);
        sheetScrim.animate().alpha(1f).setDuration(150).start();
        sheetPanel.setTranslationY(dp(400));
        sheetPanel.animate().translationY(0f).setDuration(Look.SHEET_MS).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        riseRows(sheetPanel, 1);
    }

    private java.io.File imageDir() { return new java.io.File(activity.getCacheDir(), "melodix-img"); }

    static long dirSize(java.io.File d) {
        long n = 0;
        java.io.File[] fs = d == null ? null : d.listFiles();
        for (int i = 0; fs != null && i < fs.length; i++) n += fs[i].isDirectory() ? dirSize(fs[i]) : fs[i].length();
        return n;
    }

    static void deleteTree(java.io.File d) {
        java.io.File[] fs = d == null ? null : d.listFiles();
        for (int i = 0; fs != null && i < fs.length; i++) { if (fs[i].isDirectory()) deleteTree(fs[i]); fs[i].delete(); }
    }

    /** A byte count for people: 0 o, 512 o, 1,5 Ko, 3,2 Mo (French decimal comma). */
    static String formatBytes(long b) {
        if (b < 1024) return b + " o";
        if (b < 1024 * 1024) return String.format(java.util.Locale.FRANCE, "%.1f Ko", b / 1024.0).replace(' ', ' ');
        return String.format(java.util.Locale.FRANCE, "%.1f Mo", b / (1024.0 * 1024.0)).replace(' ', ' ');
    }

    static final int SETTINGS_HEAD_SP = 13, SETTINGS_HEAD_TOP_DP = 24, SETTINGS_HEAD_BOTTOM_DP = 8, SETTINGS_HEAD_COLOR = (int) 0xb3ffffffL;

    private TextView settingsSection(String title) {
        TextView t = text(title, SETTINGS_HEAD_SP, SETTINGS_HEAD_COLOR, true); // Spotify style: small bold header, white at 70%
        t.setPadding(0, dp(SETTINGS_HEAD_TOP_DP), 0, dp(SETTINGS_HEAD_BOTTOM_DP));
        return t;
    }

    // Reads the engine's own canvas flag (AppSingleton.S, public static in SpotiDuck 1.2.9). A missing field is a failure, not a default.
    private static boolean canvasDisabled() {
        try {
            return Class.forName("com.melodix.music.AppSingleton").getField("S").getBoolean(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("AppSingleton.S not readable: the engine changed", e);
        }
    }

    private String canvasLabel() {
        return canvasDisabled() ? "D\u00e9sactiv\u00e9 (moteur SpotiDuck)" : "Activ\u00e9 (moteur SpotiDuck)";
    }

    private LinearLayout settingsRow(String label, String value, View.OnClickListener onClick) { return rowCore(label, value, "", onClick); }
    /** A row whose right side is the current value in grey, then a chevron. */
    private LinearLayout valueRow(String label, String sub, String right, View.OnClickListener onClick) { return rowCore(label, sub, right, onClick); }

    /** 64 dp row: title 16 sp (2 lines max), subtitle 13 sp grey (2 lines max); with a click it gets the value (if any) and Spotify's chevron on the right. */
    private LinearLayout rowCore(String label, String sub, String right, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        row.setMinimumHeight(dp(64));
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView lt = text(label, 16, TEXT, false);
        lt.setSingleLine(false); lt.setMaxLines(2); lt.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(lt);
        TextView v = text(sub, 13, SUBDUED, false);
        v.setSingleLine(false); v.setMaxLines(2); v.setEllipsize(TextUtils.TruncateAt.END);
        if (!sub.isEmpty()) row.addView(v); // an empty line left a gap under the title
        if (onClick == null) return row;
        LinearLayout line = new LinearLayout(activity);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.addView(row, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!right.isEmpty()) {
            TextView rv = text(right, 14, SUBDUED, false);
            rv.setMaxWidth(dp(160));
            rv.setPadding(dp(8), 0, dp(4), 0);
            line.addView(rv);
        }
        line.addView(new SettingsGlyph(activity, "chevron", SUBDUED), new LinearLayout.LayoutParams(dp(24), dp(24)));
        line.setMinimumHeight(dp(64));
        line.setClickable(true);
        line.setContentDescription(right.isEmpty() ? label : label + ", " + right);
        line.setOnClickListener(onClick);
        pressFx(line);
        return line;
    }

    // The full player slides up from the mini-player and back down, as in Spotify Android.
    /** Réglages > Lecture > Écran allumé: the screen stays on only while the full player is open (and the setting is on). */
    static boolean keepScreenOn(boolean pref, boolean fullShown) { return pref && fullShown; }
    private void applyKeepOn(boolean fullShown) {
        try { if (keepScreenOn(pref("keep_screen_on", false), fullShown)) activity.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else activity.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "keep-on not applied"); }
    }
    // ---------------------------------------------------------------- lyrics (web player's lyrics view, read like the other pages)
    static final String LYRICS_BTN_JS = "(function(){var b=document.querySelector('button[data-testid=\\\"lyrics-button\\\"]');if(!b)return 'absent';if(b.disabled||b.getAttribute('aria-disabled')==='true')return 'disabled';return /\\/lyrics/.test(location.pathname)||b.getAttribute('aria-pressed')==='true'||b.getAttribute('data-active')==='true'?'open':'ok';})()";
    static final String LYRICS_TOGGLE_JS = "(function(){var b=document.querySelector('button[data-testid=\\\"lyrics-button\\\"]');if(!b||b.disabled)return 'absent';b.click();return 'ok';})()";
    /** Lines of the lyrics view and the current one (aria-current / data-active, else the last line whose look differs from the following ones). */
    static final String LYRICS_JS = "(function(){try{var T=function(n){return (n.textContent||'').replace(/\\s+/g,' ').trim()};"
            + "var ls=Array.prototype.slice.call(document.querySelectorAll('[data-testid=\\\"fullscreen-lyric\\\"],[data-testid^=\\\"lyrics-line\\\"]')).filter(function(n){return T(n)});"
            + "if(!ls.length)return JSON.stringify({n:0});var cur=-1;for(var i=0;i<ls.length;i++)if(ls[i].getAttribute('aria-current')==='true'||ls[i].getAttribute('data-active')==='true')cur=i;"
            + "if(cur<0){var looks=ls.map(function(n){var c=getComputedStyle(n);return c.color+'|'+c.opacity});var f=looks[looks.length-1],k=looks.length-1;while(k>=0&&looks[k]===f)k--;cur=k;}"
            + "return JSON.stringify({n:ls.length,cur:cur,l:ls.map(T)});}catch(e){return JSON.stringify({n:0,e:1})}})()";
    private TextView lyricsHeadTitle, lyricsHeadArtist; private ToolIcon lyricsBtn; private FrameLayout lyricsPane; private LinearLayout lyricsBox; private ScrollView lyricsScroll; private TextView lyricsNote;
    private int lyricsColor = 0xff121212; // the cover colour, darkened, as Spotify paints its lyrics
    private boolean lyricsOpenedWeb; private int lyricsTok; private String lyricsSig = ""; private int lyricsCur = -2;
    private void probeLyrics() {
        js(LYRICS_BTN_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            boolean has = v != null && (v.contains("ok") || v.contains("open"));
            if (lyricsBtn != null) lyricsBtn.setVisibility(has ? View.VISIBLE : View.GONE);
        } });
    }
    private void openLyrics() {
        if (lyricsPane == null) {
            lyricsPane = new FrameLayout(activity);
            lyricsPane.setClickable(true);
            LinearLayout col = new LinearLayout(activity); col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout head = new LinearLayout(activity); head.setGravity(Gravity.CENTER_VERTICAL); head.setPadding(dp(8), dp(8) + topInsetPx(), dp(16), dp(8));
            ToolIcon close = new ToolIcon(activity, "chevron"); close.setContentDescription("Fermer les paroles");
            close.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { closeLyrics(); } });
            head.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
            TextView ht = text("Paroles", 16, TEXT, true); head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
            col.addView(head);
            lyricsScroll = new ScrollView(activity);
            lyricsScroll.setVerticalScrollBarEnabled(false); lyricsScroll.setVerticalFadingEdgeEnabled(true); lyricsScroll.setFadingEdgeLength(dp(56)); // the lines melt into the background at both ends
            lyricsBox = new LinearLayout(activity); lyricsBox.setOrientation(LinearLayout.VERTICAL); lyricsBox.setPadding(dp(24), dp(8), dp(24), dp(96));
            lyricsScroll.addView(lyricsBox);
            col.addView(lyricsScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
            lyricsPane.addView(col, new FrameLayout.LayoutParams(-1, -1));
            root.addView(lyricsPane, new FrameLayout.LayoutParams(-1, -1));
        }
        clearBox(lyricsBox); lyricsSig = ""; lyricsCur = -2;
        lyricsNote = text("", 16, SUBDUED, false); lyricsBox.addView(lyricsNote);
        { int dark = lyricsColor & 0xff000000 | (((lyricsColor >> 16 & 0xff) * 40 / 100) << 16) | (((lyricsColor >> 8 & 0xff) * 40 / 100) << 8) | ((lyricsColor & 0xff) * 40 / 100);
            lyricsPane.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[] { lyricsColor, dark })); } // the cover's colour fading to a deeper shade, like Spotify's lyrics
        if (lyricsHeadTitle != null) { lyricsHeadTitle.setText(fullTitle.getText()); lyricsHeadArtist.setText(fullArtist.getText()); }
        lyricsPane.animate().cancel(); lyricsPane.setVisibility(View.VISIBLE); lyricsPane.bringToFront();
        if (animations) { lyricsPane.setAlpha(0f); lyricsPane.setTranslationY(dp(28)); lyricsPane.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(new android.view.animation.DecelerateInterpolator()).start(); } else { lyricsPane.setAlpha(1f); lyricsPane.setTranslationY(0f); }
        final int tok = ++lyricsTok;
        js(LYRICS_BTN_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != lyricsTok) return;
            if (v != null && v.contains("ok")) { lyricsOpenedWeb = true; js(LYRICS_TOGGLE_JS, null); }
            pollLyrics(tok, 0);
        } });
    }
    private int topInsetPx() { try { return activity.getWindow().getDecorView().getRootWindowInsets().getSystemWindowInsetTop(); } catch (Exception e) { return dp(24); } }
    private void pollLyrics(final int tok, final int n) {
        if (dead() || tok != lyricsTok || lyricsPane == null || lyricsPane.getVisibility() != View.VISIBLE) return;
        js(LYRICS_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != lyricsTok) return;
            JSONObject o = parse(v); JSONArray l = o == null ? null : o.optJSONArray("l");
            if (l == null || l.length() == 0) {
                if (n >= 40 && lyricsNote != null) lyricsNote.setText("Paroles indisponibles pour ce titre (Spotify n\u2019en affiche pas ici).");
            } else renderLyrics(l, o.optInt("cur", -1));
            main.postDelayed(new Runnable() { @Override public void run() { pollLyrics(tok, n + 1); } }, 250);
        } });
    }
    private void renderLyrics(JSONArray l, int cur) {
        String sig = l.length() + ":" + l.optString(0) + ":" + l.optString(l.length() - 1);
        if (!sig.equals(lyricsSig)) {
            lyricsSig = sig; lyricsCur = -2; clearBox(lyricsBox); lyricsNote = null;
            for (int i = 0; i < l.length(); i++) {
                TextView t = text(l.optString(i), 28, 0x59ffffff, true); t.setSingleLine(false); t.setPadding(0, dp(10), 0, dp(10)); t.setLineSpacing(0, 1.08f);
                t.setPivotX(0f); t.setScaleX(0.94f); t.setScaleY(0.94f); // the line being sung grows to full size and turns white
                lyricsBox.addView(t);
            }
            if (animations) { lyricsBox.setAlpha(0f); lyricsBox.animate().alpha(1f).setDuration(320).start(); }
        }
        if (cur == lyricsCur) return;
        for (int i = 0; i < lyricsBox.getChildCount(); i++) { View c = lyricsBox.getChildAt(i); if (c instanceof TextView) paintLyricLine((TextView) c, i, cur); }
        lyricsCur = cur;
        if (cur >= 0 && cur < lyricsBox.getChildCount()) { final View c = lyricsBox.getChildAt(cur); lyricsScroll.post(new Runnable() { @Override public void run() { lyricsScroll.smoothScrollTo(0, Math.max(0, c.getTop() - lyricsScroll.getHeight() * 35 / 100)); } }); }
    }
    /** Current line white and full size, sung lines softer, coming lines dimmer; the change is animated. */
    private void paintLyricLine(final TextView t, int i, int cur) {
        int want = i == cur ? TEXT : i < cur ? 0x8cffffff : 0x59ffffff;
        float sc = i == cur ? 1f : 0.94f;
        if (!animations || lyricsPane == null || lyricsPane.getVisibility() != View.VISIBLE) { t.setTextColor(want); t.setScaleX(sc); t.setScaleY(sc); return; }
        int from = t.getCurrentTextColor();
        if (from != want) { android.animation.ValueAnimator va = android.animation.ValueAnimator.ofObject(new android.animation.ArgbEvaluator(), from, want); va.setDuration(260); va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() { @Override public void onAnimationUpdate(android.animation.ValueAnimator a) { t.setTextColor((Integer) a.getAnimatedValue()); } }); va.start(); }
        t.setPivotY(t.getHeight() / 2f);
        t.animate().scaleX(sc).scaleY(sc).setDuration(260).start();
    }
    private void closeLyrics() {
        lyricsTok++;
        if (lyricsPane != null) {
            final FrameLayout lp = lyricsPane; lp.animate().cancel();
            if (animations && lp.getVisibility() == View.VISIBLE) lp.animate().alpha(0f).translationY(dp(20)).setDuration(160).withEndAction(new Runnable() { @Override public void run() { lp.setVisibility(View.GONE); lp.setAlpha(1f); lp.setTranslationY(0f); } }).start();
            else lp.setVisibility(View.GONE);
        }
        if (lyricsOpenedWeb) { lyricsOpenedWeb = false; js(LYRICS_TOGGLE_JS, null); } // the web page goes back to what it showed
    }
    private void showFull(boolean show) {
        applyKeepOn(show);
        if (show) probeLyrics(); else closeLyrics();
        float h = root.getHeight() > 0 ? root.getHeight() : dp(800);
        fullPane.animate().cancel();
        fullClosing = false;
        if (show) {
            fullPane.setTranslationY(h);
            fullPane.setVisibility(View.VISIBLE);
            fullPane.post(new Runnable() { @Override public void run() { if (!seeking) paintProgress(lastPos, fullDur); } }); // bar and thumb right from the first frame
            fullPane.animate().translationY(0f).setDuration(250).start();
        } else if (fullPane.getVisibility() == View.VISIBLE) {
            fullClosing = true;
            fullPane.animate().translationY(h).setDuration(200).withEndAction(new Runnable() {
                @Override public void run() { fullPane.setVisibility(View.GONE); fullPane.setTranslationY(0f); fullClosing = false; }
            }).start();
        }
    }

    // Full-screen player: cover, title, artist, progress, play/pause, previous and next through SpotiDuck's own commands.
    private LinearLayout buildFullPane() {
        LinearLayout p = new LinearLayout(activity);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackground(playerBg(0xff252c2f, 0xff17191b, 0xff101113));
        p.setPadding(dp(PlayerMetrics.SIDE_DP), dp(PlayerMetrics.TOP_PAD_DP), dp(PlayerMetrics.SIDE_DP), dp(PlayerMetrics.TOP_PAD_DP));
        p.setClipToPadding(false); p.setClipChildren(false); // the 48 dp touch cells of the heart, controls and bottom icons reach past the 24 dp margin, their ink does not
        p.setClickable(true); // touches stay on the player, they do not reach the screen under it
        p.setOnTouchListener(new View.OnTouchListener() {
            private float x0, y0; private int axis; // 0 undecided, 1 vertical (close), 2 horizontal (skip, from the cover)
            private boolean onCover;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        x0 = e.getRawX(); y0 = e.getRawY(); axis = 0;
                        View bd = fullCoverBox == null ? null : (View) fullCoverBox.getParent();
                        onCover = bd != null && e.getY() >= bd.getTop() + fullCoverBox.getTop() && e.getY() <= bd.getTop() + fullCoverBox.getBottom()
                            && e.getX() >= bd.getLeft() + fullCoverBox.getLeft() && e.getX() <= bd.getLeft() + fullCoverBox.getRight();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                        if (axis == 0 && (Math.abs(dx) > dp(12) || Math.abs(dy) > dp(12))) axis = onCover && Math.abs(dx) > Math.abs(dy) * 1.3f ? 2 : 1;
                        if (axis == 1 && dy > 0) v.setTranslationY(dy);
                        if (axis == 2) { fullArt.setTranslationX(dx * 0.7f); fullArt.setAlpha(1f - Math.min(0.5f, Math.abs(dx) / (4f * dp(100)))); }
                        return true;
                    }
                    case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL: {
                        float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                        boolean up = e.getActionMasked() == MotionEvent.ACTION_UP;
                        if (axis == 1 && up && dy > dp(140)) showFull(false);
                        else v.animate().translationY(0f).setDuration(180).start();
                        if (axis == 2) {
                            fullArt.animate().translationX(0f).alpha(1f).setDuration(200).start();
                            if (up && Math.abs(dx) > dp(90)) {
                                buzz(v);
                                { showSkipGuess(dx < 0 ? 1 : -1); act(dx < 0 ? "window.actSkipForward&&window.actSkipForward()" : "window.actSkipBack&&window.actSkipBack()"); }
                            }
                        }
                        axis = 0;
                        return true;
                    }
                    default: return true;
                }
            }
        });
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ToolIcon down = new ToolIcon(activity, "chevron");
        down.setScale(0.5f); // 24 dp glyph in 48 dp
        down.setContentDescription("R\u00e9duire le lecteur");
        down.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showFull(false); } });
        header.addView(down, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView caption = text("LECTURE EN COURS", 11, TEXT, true);
        fullCaption = caption;
        caption.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (sleep.active()) { cancelSleep(); toast("Minuteur annul\u00e9"); } } });
        caption.setGravity(Gravity.CENTER);
        caption.setLetterSpacing(0.1f);
        header.addView(caption, new LinearLayout.LayoutParams(0, -2, 1f));
        // ⋯: the existing action sheet for the playing track (the album when the track link was not read). Also balances the chevron.
        ToolIcon more = new ToolIcon(activity, "dots");
        more.setContentDescription("Plus d\u2019options");
        more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            String h = !curTrackHref.isEmpty() ? curTrackHref : curAlbumHref, t = fullTitle.getText().toString();
            if (t.isEmpty() || h.isEmpty()) { toast("Aucun titre en cours"); return; }
            buzz(v); sleepRowPending = true; showSheet(t, fullArtist.getText().toString(), lastFullCover, h);
        } });
        pressFx(more);
        header.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
        p.addView(header, new LinearLayout.LayoutParams(-1, -2));
        fullArt = new ImageView(activity);
        fullArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        fullArt.setBackground(round(SURFACE, 8));
        clip(fullArt, 8);
        fullArt.setElevation(dp(16));
        fullArt.setContentDescription("Pochette");
        // body: portrait = cover (takes the flexible height) over the lower block; landscape = cover left, lower block right.
        final LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        final FrameLayout coverBox = new FrameLayout(activity);
        coverBox.setClipChildren(false);
        coverBox.setClipToPadding(false);
        // cover, title, bar and times all sit on the 24 dp margin (the parent padding)
        coverBox.addView(fullArt, new FrameLayout.LayoutParams(dp(200), dp(200), Gravity.CENTER));
        fullCoverBox = coverBox;
        // The square cover is the biggest square of its box (PlayerMetrics.coverSide); the box itself is weighted, so no dead band.
        coverBox.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View vv, int ll, int tt, int rr, int bb, int ol, int ot, int oR, int oB) { fitCover(coverBox); }
        });
        final LinearLayout.LayoutParams cbl = new LinearLayout.LayoutParams(-1, 0, 1f);
        cbl.topMargin = dp(PlayerMetrics.COVER_TOP_DP);
        body.addView(coverBox, cbl);
        final LinearLayout lower = new LinearLayout(activity);
        lower.setClipChildren(false); body.setClipChildren(false); // the seek bar, the controls row and the end cells overhang the 24 dp margins: their parents clipped them at the margin (the half-cut thumb at 0:00 on the user's phone, which p's own setClipToPadding(false) never fixed)
        lower.setOrientation(LinearLayout.VERTICAL);
        lower.setGravity(Gravity.BOTTOM);
        body.addView(lower, new LinearLayout.LayoutParams(-1, -2));
        p.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));
        LinearLayout titleRow = new LinearLayout(activity);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = new LinearLayout(activity);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        fullTitle = text("", 20, TEXT, true); // TitleSmall: encore_text_size_larger 20 sp
        marquee(fullTitle);
        titleCol.addView(fullTitle);
        fullArtist = text("", 16, (0xb3 << 24) | (TEXT & 0xffffff), false);
        marquee(fullArtist);
        LinearLayout.LayoutParams arl = new LinearLayout.LayoutParams(-1, -2);
        arl.topMargin = dp(4);
        titleCol.addView(fullArtist, arl);
        // As in Spotify: the title opens the album, the artist opens the artist page (only once the link was read).
        fullTitle.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            if (curAlbumHref.isEmpty()) return; buzz(v); showFull(false); openDetail(curAlbumHref); } });
        fullArtist.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            if (curArtistHref.isEmpty()) return; buzz(v); showFull(false); openDetail(curArtistHref); } });
        fullTitle.setClickable(false); fullArtist.setClickable(false);
        titleRow.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));
        fullHeart = new ToolIcon(activity, "heart");
        fullHeart.setScale(PlayerMetrics.GLYPH_DP / (float) PlayerMetrics.HEART_CELL_DP); // 24 dp glyph in its 48 dp target
        fullHeart.setHeartK(IconGeom.HEART_K);
        fullHeart.setContentDescription("J\u2019aime");
        fullHeart.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { toggleFav(v); } });
        titleRow.addView(fullHeart, new LinearLayout.LayoutParams(dp(PlayerMetrics.HEART_CELL_DP), dp(PlayerMetrics.HEART_CELL_DP)));
        final LinearLayout.LayoutParams trw = new LinearLayout.LayoutParams(-1, dp(PlayerMetrics.TITLE_DP));
        trw.topMargin = dp(24);
        trw.rightMargin = -dp((PlayerMetrics.HEART_CELL_DP - PlayerMetrics.GLYPH_DP) / 2); // the heart glyph, not its 48 dp cell, ends on the margin
        lower.addView(titleRow, trw);
        FrameLayout track = new FrameLayout(activity);
        track.setBackground(round(0x4dffffff, 1)); // remaining part: opacity_white_30, radius 1 dp (seekbar_progress.xml)
        clip(track, 1);
        fullProgress = new FillBar(activity);
        track.addView(fullProgress, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout hit = new FrameLayout(activity); // 48dp touch area (the touch target size) around the 4dp visible bar and its thumb
        FrameLayout.LayoutParams tkl = new FrameLayout.LayoutParams(-1, dp(3), Gravity.CENTER_VERTICAL); // seekbar_height 3 dp
        tkl.leftMargin = dp(PlayerMetrics.SEEK_PAD_DP); tkl.rightMargin = dp(PlayerMetrics.SEEK_PAD_DP); // room for the thumb, grown too, at both ends: it is never cut
        hit.addView(track, tkl);
        hit.setContentDescription("Progression");
        fullThumb = new Thumb(activity);
        hit.addView(fullThumb, new FrameLayout.LayoutParams(-1, dp(24), Gravity.CENTER_VERTICAL)); // 24 dp: the 1.5x thumb is 18 dp, with 3 dp to spare above and below (it filled the 18 dp view exactly: antialiased edges were cut); touches stay on "hit"
        // Seek: drag the thumb; on release SpotiDuck's own progress control (window.actSeek) moves to that point of the track.
        hit.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (fullDur <= 0 || v.getWidth() <= 0) { // duration lost mid-drag (track ended): release the drag, never seek to 0
                    if (seeking && (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL)) { seeking = false; growThumb(false); fullElapsed.setTextColor(0xffb3b3b3); }
                    return true;
                }
                double f = Math.max(0, Math.min(1, (e.getX() - dp(PlayerMetrics.SEEK_PAD_DP)) / Math.max(1, v.getWidth() - dp(2 * PlayerMetrics.SEEK_PAD_DP))));
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) { seeking = true; fullElapsed.setTextColor(TEXT); v.getParent().requestDisallowInterceptTouchEvent(true); growThumb(true); }
                if (seeking) paintProgress(f * fullDur, fullDur);
                if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { fullElapsed.setTextColor(0xffb3b3b3); growThumb(false); }
                if (a == MotionEvent.ACTION_UP) { seeking = false; seekTarget = f * fullDur; seekAt = android.os.SystemClock.uptimeMillis(); seekUntil = seekAt + 3000; realAt = seekAt; stalled = false; advanceAt = seekAt; seekTrack = miniTitleOnly; basePos = seekTarget; baseAt = seekAt; act("window.actSeek&&window.actSeek(" + (f * fullDur) + ")"); }
                if (a == MotionEvent.ACTION_CANCEL) { seeking = false; paintProgress(lastPos, fullDur); } // nothing was sought: the bar goes back to the real position
                return true;
            }
        });
        LinearLayout.LayoutParams trl = new LinearLayout.LayoutParams(-1, dp(48));
        trl.topMargin = dp(PlayerMetrics.SEEK_TOP_DP); // the view reaches 6 dp past each margin (room for the thumb): the track itself spans margin to margin
        trl.leftMargin = -dp(PlayerMetrics.SEEK_PAD_DP); trl.rightMargin = -dp(PlayerMetrics.SEEK_PAD_DP);
        lower.addView(hit, trl);
        LinearLayout times = new LinearLayout(activity);
        fullElapsed = text("0:00", 12, 0xffb3b3b3, false); // gray_70 (NowPlayingTimestamps)
        fullRemaining = text("-0:00", 12, 0xffb3b3b3, false);
        fullRemaining.setGravity(Gravity.END);
        times.addView(fullElapsed, new LinearLayout.LayoutParams(0, -2, 1f));
        times.addView(fullRemaining, new LinearLayout.LayoutParams(0, -2, 1f));
                lower.addView(times, new LinearLayout.LayoutParams(-1, dp(PlayerMetrics.TIMES_DP)));
        final ControlsRow controls = new ControlsRow(activity);
        fullShuffle = new ToolIcon(activity, "shuffle");
        fullShuffle.setScale(PlayerMetrics.SHUFFLE_SCALE); // 24 dp wide in its 48 dp cell: shuffle is drawn wider than tall
        fullShuffle.setContentDescription("Al\u00e9atoire");
        fullShuffle.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { toggleShuffle(v); } });
        NextIcon prev = new NextIcon(activity);
        prev.setRotation(180f);
        prev.setGlyph(PlayerMetrics.SKIP_GLYPH_DP / (float) PlayerMetrics.CELL_DP); // 32 dp glyph in its 48 dp cell
        prev.setContentDescription("Pr\u00e9c\u00e9dent");
        prev.setClickable(true);
        prev.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showSkipGuess(-1); act("window.actSkipBack&&window.actSkipBack()"); } });
        fullPlay = new PlayIcon(activity);
        fullPlay.setIconColor(0xff000000);
        fullPlay.setBackground(round(TEXT, PlayerMetrics.PLAY_DP / 2));
        fullPlay.setContentDescription("Lecture");
        fullPlay.setClickable(true);
        fullPlay.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { togglePlay(v); } });
        NextIcon next = new NextIcon(activity);
        next.setGlyph(PlayerMetrics.SKIP_GLYPH_DP / (float) PlayerMetrics.CELL_DP);
        next.setContentDescription("Suivant");
        next.setClickable(true);
        next.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showSkipGuess(1); act("window.actSkipForward&&window.actSkipForward()"); } });
        fullRepeat = new ToolIcon(activity, "repeat");
        fullRepeat.setScale(PlayerMetrics.REPEAT_SCALE); // 24 dp wide, like shuffle
        fullRepeat.setContentDescription("R\u00e9p\u00e9ter");
        fullRepeat.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { toggleRepeat(v); } });
        for (View c : new View[] { fullShuffle, prev, fullPlay, next, fullRepeat, fullHeart, miniHeart, miniPlay }) pressFx(c);
        View[] row = { fullShuffle, prev, fullPlay, next, fullRepeat };
        int[] side = { PlayerMetrics.CELL_DP, PlayerMetrics.CELL_DP, PlayerMetrics.PLAY_DP, PlayerMetrics.CELL_DP, PlayerMetrics.CELL_DP }; // the play button is the largest control
        for (int k = 0; k < row.length; k++) controls.addView(row[k], new ViewGroup.LayoutParams(dp(side[k]), dp(side[k]))); // ControlsRow centres each on PlayerMetrics.centerDp
        LinearLayout.LayoutParams ctl = new LinearLayout.LayoutParams(-1, dp(PlayerMetrics.ROW_DP));
        ctl.leftMargin = ctl.rightMargin = -dp(PlayerMetrics.ROW_OVERHANG_DP); // shuffle and repeat ink sit exactly on the margins
        lower.addView(controls, ctl);
        LinearLayout bottom = new LinearLayout(activity);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        ToolIcon share = new ToolIcon(activity, "g_share");
        share.setScale(0.5f);
        share.setContentDescription("Partager");
        share.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            String t = fullTitle.getText().toString(), a = fullArtist.getText().toString();
            if (t.isEmpty()) { toast("Aucun titre à partager"); return; }
            buzz(v);
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.isEmpty() ? t : t + " — " + a).putExtra(Intent.EXTRA_SUBJECT, t);
            activity.startActivity(Intent.createChooser(send, "Partager"));
        } });
        // The engine's own queue page (Spotify's /queue), read into the native list like any playlist page.
        ToolIcon queue = new ToolIcon(activity, "g_queue");
        queue.setScale(0.5f);
        queue.setContentDescription("File d\u2019attente");
        queue.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v); showFull(false); openDetail("/queue");
        } });
        ToolIcon timer = new ToolIcon(activity, "history"); // the sleep timer's sheet (also reachable from the ⋯ menu)
        timer.setScale(0.5f);
        timer.setContentDescription("Minuteur de veille");
        timer.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); showSleepSheet(); } });
        // Spotify's lyrics, read from the web player's own lyrics view; the button exists only while the page offers its lyrics button.
        lyricsBtn = new ToolIcon(activity, "lyrics"); lyricsBtn.setScale(0.5f); lyricsBtn.setContentDescription("Paroles"); // 0.5: the same 24 dp of ink as the other bottom icons
        lyricsBtn.setVisibility(View.GONE);
        lyricsBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); openLyrics(); } });
        pressFx(lyricsBtn);
        LinearLayout.LayoutParams lyp = new LinearLayout.LayoutParams(dp(48), dp(48));
        bottom.addView(lyricsBtn, lyp);
        pressFx(share); pressFx(queue); pressFx(timer);
        bottom.addView(timer, new LinearLayout.LayoutParams(dp(48), dp(48)));
        bottom.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f)); // spacer: lyrics + timer left, share + queue right
        bottom.addView(share, new LinearLayout.LayoutParams(dp(48), dp(48)));
        bottom.addView(queue, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout.LayoutParams btl = new LinearLayout.LayoutParams(-1, dp(PlayerMetrics.BOTTOM_DP));
        btl.leftMargin = btl.rightMargin = -dp(PlayerMetrics.ROW_OVERHANG_DP); // lyrics and sleep timer start on the left margin like shuffle // the queue glyph ends on the right margin, like the bar
        lower.addView(bottom, btl);
        // Landscape: two columns (cover left, controls right). Portrait: gaps and row height follow the screen height (PlayerMetrics).
        final int[] laid = { -1 };
        p.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View vv, int ll, int tt, int rr, int bb, int ol, int ot, int oR, int oB) {
                final boolean wide = rr - ll > bb - tt;
                final int hDp = Math.round((bb - tt) / activity.getResources().getDisplayMetrics().density);
                final int key = (wide ? 100000 : 0) + hDp;
                if (key == laid[0]) return;
                laid[0] = key;
                p.post(new Runnable() { @Override public void run() {
                    body.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
                    LinearLayout.LayoutParams c1 = (LinearLayout.LayoutParams) coverBox.getLayoutParams();
                    LinearLayout.LayoutParams l1 = (LinearLayout.LayoutParams) lower.getLayoutParams();
                    c1.width = wide ? 0 : -1; c1.height = wide ? -1 : 0; c1.weight = 1f;
                    l1.width = wide ? 0 : -1; l1.height = wide ? -1 : -2; l1.weight = wide ? 1f : 0f;
                    lower.setGravity(wide ? Gravity.CENTER_VERTICAL : Gravity.BOTTOM);
                    lower.setPadding(wide ? dp(16) : 0, 0, 0, 0);
                    trw.topMargin = dp(wide ? 8 : PlayerMetrics.gapDp(hDp));
                    int row = wide ? PlayerMetrics.ROW_LAND_DP : PlayerMetrics.rowDp(hDp);
                    ((LinearLayout.LayoutParams) controls.getLayoutParams()).height = dp(row);
                    p.requestLayout();
                } });
            }
        });
        final ToolIcon queueRef = queue;
        p.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View vv, int l, int t, int r, int b, int ol, int ot, int or, int ob) { edgeTouch(p, fullShuffle, fullRepeat, fullHeart, queueRef); }
        });
        return p;
    }

    /** The end cells (shuffle, repeat, heart, queue) overhang the content edge by ROW_OVERHANG_DP so that their glyphs sit on the margins, but touches
     *  outside their parent's bounds never reach them: only ~36 of their 48 dp answered (CI dumps). The player pane, which spans the screen,
     *  hands the outer strip back to them. */
    static final class EdgeTouch extends android.view.TouchDelegate {
        private final java.util.List<android.view.TouchDelegate> parts = new java.util.ArrayList<android.view.TouchDelegate>();
        EdgeTouch(View owner) { super(new android.graphics.Rect(), owner); }
        void add(android.graphics.Rect r, View v) { parts.add(new android.view.TouchDelegate(r, v)); }
        @Override public boolean onTouchEvent(MotionEvent e) { for (android.view.TouchDelegate d : parts) if (d.onTouchEvent(e)) return true; return false; }
    }
    private void edgeTouch(final ViewGroup pane, final View... cells) {
        pane.post(new Runnable() { @Override public void run() {
            EdgeTouch et = new EdgeTouch(pane);
            for (View c : cells) {
                if (c == null || c.getParent() == null || c.getWidth() == 0) continue;
                android.graphics.Rect r = new android.graphics.Rect(0, 0, c.getWidth(), c.getHeight());
                try { pane.offsetDescendantRectToMyCoords(c, r); } catch (Exception e) { continue; }
                r.inset(-dp(PlayerMetrics.ROW_OVERHANG_DP), 0);
                et.add(r, c);
            }
            pane.setTouchDelegate(et);
        } });
    }

    /** Dominant-colour gradient plus a soft dark scrim over the lower half, so the controls stay legible on any cover. */
    private static GradientDrawable[] playerLayers(int top, int mid, int bot) {
        return new GradientDrawable[] {
            new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { top, mid, bot }),
            new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0x00000000, 0x00000000, 0x66000000 }) };
    }
    private static android.graphics.drawable.Drawable playerBg(int top, int mid, int bot) { return new android.graphics.drawable.LayerDrawable(playerLayers(top, mid, bot)); }

    /** The cover is the biggest square of its weighted box. */
    private void fitCover(View coverBox) {
        int side = PlayerMetrics.coverSide(coverBox.getWidth() - coverBox.getPaddingLeft() - coverBox.getPaddingRight(), coverBox.getHeight(), 0);
        FrameLayout.LayoutParams al = (FrameLayout.LayoutParams) fullArt.getLayoutParams();
        if (side > 0 && (al.width != side || al.height != side)) { al.width = side; al.height = side; fullArt.setLayoutParams(al); }
    }

    /** Detail pages only: while on, the Spotify page is laid out (transparent, untouchable) under the native layer, so it renders
     *  its track rows. Audio, session and MediaSession are not touched: the WebView keeps running as before. */
    private void setWebPrerender(boolean on) {
        webPrerender = on;
        if (root == null || root.getVisibility() != View.VISIBLE) return; // only while the native layer is on screen
        View wv = webContainer();
        if (!(wv instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) wv;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c == root) continue;
            if (on) { c.setVisibility(View.VISIBLE); c.setAlpha(0f); c.setEnabled(false); }
            else { c.setAlpha(1f); c.setEnabled(true); c.setVisibility(View.GONE); }
        }
        if (on) root.bringToFront(); // the native layer stays on top, so the hidden page never takes a touch
    }

    /** Which native pane shows {pageArea (home root), libraryPane, searchPane}. An open page (album, playlist) lives in libraryPane whatever the tab:
     *  a late showWeb(false) (the engine reporting Spotify's "/" after a relaunch) used to hide it and reveal the home root while detailOpen stayed true. */
    /** The sticky bar of an open page stays whatever the tab (the page lives in libraryPane); it goes with the web layer or when a tab without a page is shown. */
    static boolean hideDetailBar(boolean web, String tab, boolean detailOpen) { return web || (!TAB_LIBRARY.equals(tab) && !detailOpen); }
    static boolean[] panes(boolean web, String tab, boolean detailOpen) {
        if (web) return new boolean[] { false, false, false };
        boolean lib = TAB_LIBRARY.equals(tab) || detailOpen;
        return new boolean[] { TAB_HOME.equals(tab) && !detailOpen, lib, TAB_SEARCH.equals(tab) && !detailOpen };
    }

    private void showWeb(boolean show) {
        if (show) webPrerender = false;
        // The native root lives INSIDE webViewContainer: hiding the container would hide the native layer too (0x0 layout).
        // So the container stays VISIBLE and only its web children (WebView, web navigation) are hidden.
        View wv = webContainer();
        if (wv instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) wv;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if (c == root) continue;
                if (!show && webPrerender) { c.setVisibility(View.VISIBLE); c.setAlpha(0f); c.setEnabled(false); }
                else { c.setAlpha(1f); c.setEnabled(true); c.setVisibility(show ? View.VISIBLE : View.GONE); }
            }
            wv.setVisibility(View.VISIBLE);
        }
        final boolean[] pv = panes(show, tab, detailOpen);
        pageArea.setVisibility(pv[0] ? View.VISIBLE : View.GONE);
        // SpotiDuck's own top-right button (btnSettings) sits outside the WebView container: hide it under the native layer.
        View bs = activity.findViewById(activity.getResources().getIdentifier("btnSettings", "id", activity.getPackageName()));
        if (bs != null) bs.setVisibility(show ? View.VISIBLE : View.GONE);
        if (libraryPane != null) libraryPane.setVisibility(pv[1] ? View.VISIBLE : View.GONE);
        if (detailBar != null && hideDetailBar(show, tab, detailOpen)) { detailBar.setVisibility(View.GONE); detailBarAlpha = 0f; }
        if (searchPane != null) {
            searchPane.setVisibility(pv[2] ? View.VISIBLE : View.GONE);
            searchPane.requestLayout(); // a pane that was GONE measures 0x0 until a layout pass runs
        }
        root.setVisibility(show ? View.GONE : View.VISIBLE);
        root.setBackgroundColor(BG);
        root.setClickable(!show);
    }

    /** SpotiDuck's webViewContainer (activity_main.xml): hides the WebView and all of its web navigation with it. */
    private View webContainer() {
        int id = activity.getResources().getIdentifier("webViewContainer", "id", activity.getPackageName());
        return id == 0 ? null : activity.findViewById(id);
    }

    private void navigate(String path) {
        js("(function(p){var a=document.querySelector('a[href=\"'+p+'\"]');if(a){a.click();return;}"
                + "if(location.pathname!==p){history.pushState(history.state,'',p);dispatchEvent(new PopStateEvent('popstate',{state:history.state}));}})("
                + JSONObject.quote(path) + ")", null);
    }

    // ---------------------------------------------------------------- data from Spotify's page and SpotiDuck
    /** Short visible error text of the hidden page: an error container, else a bare <main> with no track rows; '' on a normal page. */
    static final String PAGE_ERR_JS = "(function(){var e=document.querySelector('[data-testid*=\"error\"],[role=\"alert\"]');"
        + "if(!e){var m=document.querySelector('main');if(!m||m.querySelector('a[href*=\"/track/\"],a[href*=\"/episode/\"],[role=\"row\"]'))return '';e=m;}"
        + "return (e.innerText||'').trim().slice(0,300);})()";
    /** A js() string result (JSON-quoted) -> redacted text, at most 300 chars; null/empty/'null' -> "". */
    static String pageErrText(String v) {
        if (v == null || v.length() < 2 || v.charAt(0) != '"') return "";
        try { String t = String.valueOf(new org.json.JSONTokener(v).nextValue()); return redact(t.length() > 300 ? t.substring(0, 300) : t); } catch (Exception e) { return ""; }
    }
    /** Empty read of one item: Spotify's own wording says forbidden / unavailable for THIS item only; the account state is never touched. */
    private void readPageErr(final String href) {
        js(PAGE_ERR_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            int k = failKind(!offline, sess, pageBroken, false, pageErrText(v), wasIn);
            if (k != F_FORBIDDEN && k != F_UNAVAILABLE) return;
            diag(diagScreenOf(href), "erreur", 0, "page Spotify " + href.split("\\?")[0] + " (WebView)", "", failMessage(k), "");
            if (detailOpen && href.equals(detailHref) && (libraryRows.getChildCount() == 0 || !detailCache.containsKey(href))) detailNote(href, failMessage(k), true);
        } });
    }

    /** Label wording of the like button (FR+EN): "Retirer de / Remove from" = liked, "Ajouter / Add / Enregistrer / Save" = not liked. */
    static final String FAV_LIKED_RE = "^(retirer|remove|supprimer|unlike|ne plus aimer)";
    static final String FAV_NOT_RE = "^(ajouter|add|enregistrer|save|aimer|like)";
    private static final java.util.regex.Pattern FAV_LIKED = java.util.regex.Pattern.compile(FAV_LIKED_RE, java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
    private static final java.util.regex.Pattern FAV_NOT = java.util.regex.Pattern.compile(FAV_NOT_RE, java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
    /** true = liked, false = not liked, null = the label says nothing (same table as FAV_BTN_JS). */
    static Boolean favLabelState(String label) {
        String l = label == null ? "" : label.trim();
        if (FAV_LIKED.matcher(l).find()) return Boolean.TRUE;
        if (FAV_NOT.matcher(l).find()) return Boolean.FALSE;
        return null;
    }
    /** Finds the like/saved button of the now-playing bar: returns {el, liked, via}. Order: the engine's own selector, then
     *  candidates by data-testid / aria-label / aria-checked|pressed inside the widget (then the bar). The real Spotify selector
     *  is not verified: FAV_PROBE_JS reports what the page really holds. */
    static final String FAV_BTN_JS = "function(){var LK=new RegExp('" + FAV_LIKED_RE + "','i'),NT=new RegExp('" + FAV_NOT_RE + "','i');"
            + "function lb(b){return String(b.getAttribute('aria-label')||b.title||'').replace(/\\s+/g,' ').trim();}"
            + "function st(b){var a=['aria-checked','aria-pressed'],i,v;for(i=0;i<2;i++){v=b.getAttribute(a[i]);if(v==='true')return true;if(v==='false')return false;}var l=lb(b);return LK.test(l)?true:NT.test(l)?false:null;}"
            + "var w=document.querySelector('div[data-testid=\"now-playing-widget\"] > div:last-child > button');"
            + "if(w)return {el:w,liked:st(w)===true,via:'engine'};"
            + "var roots=[document.querySelector('[data-testid=\"now-playing-widget\"]'),document.querySelector('[data-testid=\"now-playing-bar\"]'),document.querySelector('aside[data-testid=\"now-playing-bar\"]')],first=null,r,k,bs,b,t,l,s;"
            + "for(r=0;r<roots.length;r++){if(!roots[r])continue;bs=roots[r].querySelectorAll('button,[role=\"button\"]');"
            + "for(k=0;k<bs.length;k++){b=bs[k];t=String(b.getAttribute('data-testid')||'');l=lb(b);"
            + "if(/control-button|shuffle|repeat|playpause|skip|volume|queue|lyrics|connect|fullscreen|mute|speed/i.test(t)||/queue|file d.attente/i.test(l))continue;"
            + "if(!(/add|remove|save|like|heart|library/i.test(t)||/(titres? lik|liked songs|your library|votre biblioth.que|enregistr|ajouter . |retirer de|add to|remove from|save to)/i.test(l)||b.hasAttribute('aria-checked')||b.hasAttribute('aria-pressed')))continue;"
            + "s=st(b);if(s!==null)return {el:b,liked:s===true,via:'scan'};if(!first)first=b;}"
            + "if(first)break;}"
            + "return first?{el:first,liked:false,via:'scan'}:{el:null,liked:false,via:''};}";
    /** The buttons the now-playing widget really holds (12 at most, strings cut to 40, URLs removed), for the Diagnostic. */
    static final String FAV_PROBE_JS = "(function(){var w=document.querySelector('[data-testid=\"now-playing-widget\"]');if(!w)return '[]';"
            + "function c(x){return x==null?'':String(x).replace(/https?:[^ ]*/g,'').slice(0,40);}"
            + "var bs=w.querySelectorAll('button,[role=\"button\"]'),o=[],i;for(i=0;i<bs.length&&o.length<12;i++){var b=bs[i];"
            + "o.push({testid:c(b.getAttribute('data-testid')),label:c(b.getAttribute('aria-label')),checked:c(b.getAttribute('aria-checked')),pressed:c(b.getAttribute('aria-pressed'))});}"
            + "return JSON.stringify(o);})()";
    private boolean favProbed;
    private String favProbeText = "";

    private static final String STATE_JS = "(function(){window.__melNativeUi=1;"
            + "var r=document.querySelector('div[data-testid=playback-progressbar] input[type=range]');"
            + "var sh=document.querySelector('button[data-testid=\"control-button-shuffle\"]'),rp=document.querySelector('button[data-testid=\"control-button-repeat\"]'),"
            + "FF=(" + FAV_BTN_JS + ")(),fv=FF.el;"
            + "var rc=rp?rp.getAttribute('aria-checked'):'false';"
            // Links of the playing track, from Spotify's now-playing widget on the real page only ('' / [] when absent).
            + "var np=location.host==='open.spotify.com'?document.querySelector('[data-testid=\"now-playing-widget\"]'):null;"
            + "function lk(k){var o=[];if(np)[].forEach.call(np.querySelectorAll('a[href*=\"/'+k+'/\"]'),function(a){var m=a.pathname.match(new RegExp('/'+k+'/[A-Za-z0-9]+'));if(m&&o.indexOf(m[0])<0)o.push(m[0]);});return o;}"
            + "var al=lk('album'),tk=lk('track');if(!tk.length&&np)[].forEach.call(np.querySelectorAll('a[href*=\"highlight=spotify:track:\"]'),function(a){var m=a.search.match(/spotify:track:([A-Za-z0-9]+)/);if(m&&!tk.length)tk.push('/track/'+m[1]);});"
            + "var bk=location.host==='open.spotify.com'&&!document.querySelector('[data-testid=\"now-playing-widget\"],[data-testid=\"user-widget-link\"],[data-testid=\"login-button\"]')&&/something went wrong|try reloading the page/i.test((document.body?document.body.innerText:'').slice(0,2000));"
            + "return JSON.stringify({broken:bk,host:location.host,path:location.pathname,track:typeof window.track==='string'?window.track:'',"
            + "artist:typeof window.artist==='string'?window.artist:'',cover:typeof window.cover==='string'?window.cover:'',"
            + "playing:window.playing===true,pos:r?+r.getAttribute('value')||0:0,dur:r?+r.getAttribute('max')||0:0,"
            + "shuffle:!!sh&&(sh.getAttribute('aria-checked')==='true'||sh.getAttribute('aria-checked')==='mixed'),shuffleRead:!!sh,repeatRead:!!rp,favRead:!!fv,posRead:!!r,repeat:rc==='mixed'?2:rc==='true'?1:0,fav:!!FF.liked,"
            + "albumHref:al[0]||'',artistHrefs:lk('artist'),trackHref:tk[0]||''});})()";

    /** One step of the home scroll: the largest scrollable block in <main> (else the page) moves down by most of a screen. */
    private static final String HOME_SCROLL_JS = "(function(){var sc=null;var all=document.querySelectorAll('main *');"
            + "for(var i=0;i<all.length;i++){var el=all[i];if(el.scrollHeight>el.clientHeight+40&&/(auto|scroll)/.test(getComputedStyle(el).overflowY)){if(!sc||el.scrollHeight>sc.scrollHeight)sc=el;}}"
            + "if(!sc)sc=document.scrollingElement||document.documentElement;var before=sc.scrollTop;sc.scrollTop=before+Math.max(200,Math.floor(sc.clientHeight*0.8));"
            + "return JSON.stringify({moved:sc.scrollTop>before,bottom:sc.scrollTop+sc.clientHeight>=sc.scrollHeight-4});})()";

    /** Spotify's home shelves. Each card goes to its innermost shelf container (a section, a component-shelf, a region,
     *  an aria-labelled block, or a block with exactly one heading) that holds links beyond that card; shelves are told
     *  apart by element, never by title, so untitled or same-titled shelves are all kept. One item per card (its first link).
     *  Every card present in the shelf is read (no cap), and the shelf's own "show all" link (more: /section/ or /genre/, or text
     *  "Tout afficher"/"Show all", outside the cards). No cap on the number of shelves. path: the scan merges only "/". */
    private static final String HOME_JS = "(function(){"
            + "function xt(e){var t=e.innerText,b=e.querySelector('[aria-label=\"Explicit\"],[aria-label=\"Explicite\"],[title=\"Explicit\"],[title=\"Explicite\"]');if(!b)return t;var x=(b.textContent||'').trim(),L=t.split('\\n');if(!x)return t;for(var i=1;i<L.length;i++){var y=L[i].trim();if(y.indexOf(x)===0&&y.length>x.length){L[i]=y.slice(x.length).trim();break;}}return L.join('\\n');}"
            + "var L='a[href*=\"/playlist/\"],a[href*=\"/album/\"],a[href*=\"/artist/\"],a[href*=\"/show/\"],a[href*=\"/episode/\"],a[href=\"/collection/tracks\"]';"
            + "var CS='section,[data-testid=\"component-shelf\"],[role=\"region\"],[aria-labelledby],[aria-label]';"
            + "var sh=[],box=new Map(),done=new Set();"
            + "var user=!!document.querySelector('[data-testid=\"user-widget-link\"],[data-testid=\"user-widget-avatar\"]');"
            + "var login=!!document.querySelector('[data-testid=\"login-button\"]');"
            + "function heads(el){return [].filter.call(el.querySelectorAll('h1,h2,h3,[role=\"heading\"]'),function(h){return !h.closest('[data-encore-id=\"card\"]');});}"
            + "function shelfOf(c){var n=c.querySelectorAll(L).length;for(var el=c.parentElement;el&&el.tagName!=='MAIN'&&el!==document.body;el=el.parentElement){"
            + "if(box.has(el))return el;if(el.querySelectorAll(L).length<=n)continue;if(el.matches(CS)||heads(el).length===1)return el;}return c.parentElement;}"
            + "function title(el){var hs=heads(el);for(var i=0;i<hs.length;i++){var p=hs[i].parentElement,own=true;for(;p&&p!==el;p=p.parentElement)if(p.matches(CS)){own=false;break;}"
            + "if(own&&hs[i].textContent.trim())return hs[i].textContent;}var lb=el.getAttribute('aria-labelledby'),le=lb&&document.getElementById(lb.split(' ')[0]);"
            + "return (le&&le.textContent)||el.getAttribute('aria-label')||'';}"
            + "function more(el){var m=[].filter.call(el.querySelectorAll('a[href]'),function(a){var h=a.getAttribute('href');return !a.closest('[data-encore-id=\"card\"]')&&(/^\\/(section|genre)\\//.test(h)||/^(tout afficher|show all)$/i.test((a.textContent||'').trim()));})[0];return m?m.getAttribute('href'):'';}"
            + "document.querySelectorAll(L.split(',').map(function(s){return 'main '+s;}).join(',')).forEach(function(a){"
            + "var href=a.getAttribute('href');if(!href)return;var card=a.closest('[data-encore-id=\"card\"]')||a.closest('[role=\"group\"]')||a.parentElement;"
            + "if(!card||done.has(card))return;var el=shelfOf(card),s=box.get(el);"
            + "if(!s){s={t:(title(el)||'').replace(/\\s+/g,' ').trim().slice(0,80)||'S\\u00e9lections Spotify',more:more(el),items:[],seen:{}};box.set(el,s);sh.push(s);}"
            + "if(s.seen[href])return;s.seen[href]=1;done.add(card);var img=card.querySelector('img');"
            + "var lines=xt(card).split('\\n').map(function(x){return x.trim();}).filter(Boolean);"
            + "var name=(a.textContent||a.getAttribute('aria-label')||'').replace(/\\s+/g,' ').trim()||lines[0]||'';"
            + "s.items.push({t:name,s:lines.filter(function(x){return x!==name;})[0]||'',i:img?(img.currentSrc||img.src||''):'',h:href,"
            + "round:/\\/artist\\//.test(href)});});"
            + "var lib=window.mediaLib,pls=lib&&Array.isArray(lib.playlists)?lib.playlists.filter(function(p){return p&&p.name&&p.id;}).slice(0,7):[];"
            + "return JSON.stringify({user:user,login:login,path:location.pathname,shelves:sh.map(function(s){return {t:s.t,more:s.more,items:s.items};}),quick:pls.map(function(p){var m=/^spotify:playlist:(\\w+)$/.exec(p.id);"
            + "return {t:p.name,i:p.image||'',h:m?'/playlist/'+m[1]:''};}).filter(function(p){return p.h;})});})()";

    /** A browse page (/genre/<id>, /section/<id>) is shelves of cards like the home: HOME_JS reads them, plus the page's h1 as name
     *  and every card as items (the detail poll waits for items and compares their links to reject the previous page). */
    private static final String BROWSE_JS = "(function(){var d=JSON.parse(" + HOME_JS + ");var h1=document.querySelector('main h1');"
            + "d.name=h1?h1.textContent.trim():'';d.items=[];d.shelves.forEach(function(s){d.items=d.items.concat(s.items);});return JSON.stringify(d);})()";

    /** One step of reading a whole browse page (a "Tout afficher" /section/ page is virtualised: cards leave the DOM as it scrolls):
     *  BROWSE_JS's cards are added to those kept since the page opened (keyed by link, page order), then the page scrolls on by
     *  HOME_SCROLL_JS. n: cards kept so far; moved/bottom: the scroll step. Reset when the path changes or openDetail clears __mbStarted. */
    private static final String BROWSE_SCROLL_JS = "(function(){var w=window,d=JSON.parse(" + BROWSE_JS + ");"
            + "if(w.__mbPath!==d.path||!w.__mbStarted){w.__mbPath=d.path;w.__mbStarted=1;w.__mbSh=[];w.__mbBy={};w.__mbSeen={};}"
            + "d.shelves.forEach(function(s){var k=s.t+'|'+(s.more||''),m=w.__mbBy[k];if(!m){m=w.__mbBy[k]={t:s.t,more:s.more,items:[]};w.__mbSh.push(m);}"
            + "s.items.forEach(function(x){if(!w.__mbSeen[x.h]){w.__mbSeen[x.h]=1;m.items.push(x);}});});"
            + "var c=JSON.parse(" + HOME_SCROLL_JS + ");d.shelves=w.__mbSh.filter(function(m){return m.items.length;});d.items=[];"
            + "d.shelves.forEach(function(s){d.items=d.items.concat(s.items);});d.n=d.items.length;d.moved=c.moved;d.bottom=c.bottom;return JSON.stringify(d);})()";

    /** "Parcourir tout" of Spotify's /search page: each card linking to /genre/ or /section/ (link, first text line, image,
     *  and the card's own background colour as [r,g,b], looked for inside the link, then up to the block shared with another card). */
    private static final String CATEGORIES_JS = "(function(){var S='a[href^=\"/genre/\"],a[href^=\"/section/\"]',seen={},out=[];"
            + "function bg(e){var m=/rgba?\\((\\d+), *(\\d+), *(\\d+)(?:, *([\\d.]+))?\\)/.exec(getComputedStyle(e).backgroundColor);return m&&m[4]!=='0'?[+m[1],+m[2],+m[3]]:null;}"
            + "document.querySelectorAll('main '+S.replace(',',',main ')).forEach(function(a){var h=(a.getAttribute('href')||'').split('?')[0];if(seen[h])return;"
            + "var t=((a.innerText||a.textContent||'').split('\\n').map(function(x){return x.trim();}).filter(Boolean)[0])||(a.getAttribute('aria-label')||'').trim();if(!t)return;seen[h]=1;"
            + "var c=bg(a),k=a.querySelectorAll('*');for(var i=0;!c&&i<k.length;i++)c=bg(k[i]);"
            + "for(var e=a.parentElement;!c&&e&&e.tagName!=='MAIN'&&e.querySelectorAll(S).length<2;e=e.parentElement)c=bg(e);"
            + "var img=a.querySelector('img')||(a.parentElement&&a.parentElement.querySelectorAll(S).length<2?a.parentElement.querySelector('img'):null);"
            + "out.push({h:h,t:t,i:img?(img.currentSrc||img.src||''):'',c:c});});"
            + "return JSON.stringify({path:location.pathname,cats:out});})()";

    // ---------------------------------------------------------------- Search (native input, results read from Spotify's page)
    private LinearLayout buildSearchPane() {
        LinearLayout p = new LinearLayout(activity);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackgroundColor(BG);
        p.setClipToPadding(false); // the filter chips run to the screen edge through negative margins: the pane clipped them at its padding ("Pla" cut at the margin)
        searchInput = new EditText(activity);
        searchInput.setSingleLine(true);
        searchInput.setHint("Que voulez-vous \u00e9couter ?");
        searchInput.setHintTextColor(0xff6a6a6a);
        searchInput.setTextColor(0xff121212);
        searchInput.setTextSize(16);
        searchInput.setPadding(dp(16), 0, dp(16), 0);
        searchInput.setBackground(round(0xffffffff, 4));
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
                String q = v.getText().toString().trim();
                InputMethodManager im = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0); // the results are not hidden behind the keyboard
                if (!q.isEmpty() && (!q.equals(lastQuery) || searchFailed)) runSearch(q);
                return true;
            }
        });
        p.addView(text("Rechercher", 24, TEXT, true), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout field = new LinearLayout(activity);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setBackground(round(0xffffffff, 4)); // pronoun_searchbar_radius 4 dp
        field.setPadding(dp(12), 0, dp(4), 0);
        NavIcon glass = new NavIcon(activity, TAB_SEARCH);
        glass.setColor(0xff121212);
        field.addView(glass, new LinearLayout.LayoutParams(dp(24), dp(24)));
        searchInput.setBackground(null);
        searchInput.setPadding(dp(10), 0, dp(4), 0);
        field.addView(searchInput, new LinearLayout.LayoutParams(0, -1, 1f));
        final TextView clear = text("\u2715", 18, 0xff121212, false);
        clear.setGravity(Gravity.CENTER);
        clear.setContentDescription("Effacer la recherche");
        clear.setVisibility(View.GONE);
        clear.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            searchInput.setText(""); // the text watcher shows the search home (history or hint)
        } });
        field.addView(clear, new LinearLayout.LayoutParams(dp(48), -1));
        searchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                clear.setVisibility(e.length() > 0 ? View.VISIBLE : View.GONE);
                main.removeCallbacks(typedSearch);
                if (e.toString().trim().isEmpty()) { lastQuery = ""; showSearchHome(); }
                else { showSuggestions(e.toString().trim()); if (e.toString().trim().length() >= 2) main.postDelayed(typedSearch, 450); }
            }
        });
        // Spotify shows "Annuler" beside the field while it is being typed in: it empties the field, closes the keyboard and returns to Parcourir tout.
        LinearLayout fieldRow = new LinearLayout(activity);
        fieldRow.setGravity(Gravity.CENTER_VERTICAL);
        fieldRow.addView(field, new LinearLayout.LayoutParams(0, -1, 1f));
        final TextView cancel = text("Annuler", 14, TEXT, true);
        cancel.setGravity(Gravity.CENTER); cancel.setPadding(dp(12), 0, 0, 0); cancel.setContentDescription("Annuler la recherche");
        cancel.setVisibility(View.GONE);
        cancel.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            searchInput.setText(""); searchInput.clearFocus(); root.requestFocus();
            InputMethodManager im = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        } });
        pressFx(cancel);
        fieldRow.addView(cancel, new LinearLayout.LayoutParams(-2, -1));
        searchInput.setOnFocusChangeListener(new View.OnFocusChangeListener() { @Override public void onFocusChange(View v, boolean has) { cancel.setVisibility(has ? View.VISIBLE : View.GONE); } });
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, dp(48));
        fl.topMargin = dp(8); fl.bottomMargin = dp(8); // browse_search_bar_container: spacer_8 above and below
        p.addView(fieldRow, fl);
        searchStatus = text("", 14, SUBDUED, false);
        searchStatus.setSingleLine(false);
        searchStatus.setPadding(0, dp(16), 0, 0);
        p.addView(searchStatus);
        // Spotify's own result filters: the tag is the link prefix filtered natively, the hint the segment of Spotify's type page.
        searchChips = new LinearLayout(activity);
        searchChips.setPadding(0, 0, 0, 0); // the chips are 48 dp tall now (pill 32 centred): 8 dp less below
        String[][] chips = { { "Tout", "", "" }, { "Titres", "/track/", "tracks" }, { "Artistes", "/artist/", "artists" },
                { "Albums", "/album/", "albums" }, { "Playlists", "/playlist/", "playlists" },
                { "Podcasts", "/show/", "" }, { "Profils", "/user/", "" }, { "\u00c9pisodes", "/episode/", "" }, { "Livres audio", "/audiobook/", "" } }; // the last four filter what the "Tout" page returned (no type page of theirs is read)
        for (final String[] c : chips) {
            TextView chip = text(c[0], 14, TEXT, false);
            chip.setTag(c[1]);
            chip.setContentDescription("Filtre " + c[0]);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(16), 0, dp(16), 0);
            chip.setClickable(true);
            chip.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { searchFilter(c[1], c[2]); } });
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, dp(CHIP_TAP));
            cl.rightMargin = dp(8);
            searchChips.addView(chip, cl);
        }
        android.widget.HorizontalScrollView chipScroll = new android.widget.HorizontalScrollView(activity);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(searchChips);
        searchChipBar = chipScroll;
        searchChipBar.setVisibility(View.GONE);
        // The row scrolls to the screen edge (as on Spotify) instead of being cut at the pane's margin: it spans the pane's side padding
        // with negative margins and gives it back as its own padding, so the first chip still lines up with the title.
        chipScroll.setClipToPadding(false);
        chipScroll.setPadding(dp(SIDE_PAD), 0, dp(SIDE_PAD), 0);
        LinearLayout.LayoutParams chipBarLp = new LinearLayout.LayoutParams(-1, -2);
        chipBarLp.leftMargin = -dp(SIDE_PAD); chipBarLp.rightMargin = -dp(SIDE_PAD);
        p.addView(chipScroll, chipBarLp);
        styleSearchChips();
        searchResults = new LinearLayout(activity);
        searchResults.setOrientation(LinearLayout.VERTICAL);
        searchResults.setPadding(0, dp(8), 0, listClearance());
        ScrollView sc = new ScrollView(activity); searchScroll = sc;
        sc.setVerticalScrollBarEnabled(false);
        sc.addView(searchResults, new ScrollView.LayoutParams(-1, -2));
        p.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1f));
        showSearchHome();
        return p;
    }

    private void logSearchLayout(final String when) {
        main.postDelayed(new Runnable() { @Override public void run() {
            android.util.Log.i("MelodixNativeUi", "search " + when + " root=" + root.getVisibility() + " " + root.getWidth() + "x" + root.getHeight()
                    + " pane=" + searchPane.getVisibility() + " " + searchPane.getWidth() + "x" + searchPane.getHeight()
                    + " input=" + searchInput.getVisibility() + " " + searchInput.getWidth() + "x" + searchInput.getHeight()
                    + " scroll=" + pageArea.getVisibility() + " tab=" + tab);
        } }, 800);
    }

    private final Runnable typedSearch = new Runnable() { @Override public void run() {
        String q = searchInput.getText().toString().trim();
        if (q.length() >= 2 && !q.equals(lastQuery)) runSearch(q);
    } };
    private String lastQuery = "";
    private JSONArray recents = new JSONArray();
    private JSONObject searchCache = new JSONObject();
    private boolean searchFromCache;
    private String searchCachedKey = "";
    private String searchStaleKey = "";
    private boolean searchStaleReady, searchFailed;
    private LinearLayout searchChips;
    private View searchChipBar;
    private String searchKind = "", searchPath = ""; // the active filter (link prefix) and the page path of the last read results
    private JSONArray searchRows = new JSONArray();
    private int searchKindToken;

    /** Cheap signature of a list of rows: count, first and last link, hash of every title. Equal signatures = nothing to redraw. */
    /** A list read by scrolling may replace the rows on screen only when it is not shorter than them, or when the read reached the real end of the page (the playlist really shrank). */
    static boolean mayRender(int readLen, int shownLen, boolean atRealEnd) { return readLen >= shownLen || atRealEnd; }
    /** The rows a read step may draw: the read itself, unless the saved copy is longer (a stalled re-read must never replace 51 saved rows by the 26 it reached). */
    static JSONArray rowsToShow(JSONArray read, JSONArray saved) {
        return read != null && (saved == null || read.length() >= saved.length()) ? read : saved;
    }
    /** The saved copy of the pages as JSON: the last `keep` entries, in order; every row of each page is kept (no row cap). */
    static String detailsJson(java.util.Collection<java.util.Map.Entry<String, JSONObject>> entries, int keep) {
        java.util.List<java.util.Map.Entry<String, JSONObject>> l = new java.util.ArrayList<java.util.Map.Entry<String, JSONObject>>(entries);
        JSONObject all = new JSONObject();
        for (int i = Math.max(0, l.size() - keep); i < l.size(); i++) {
            try { all.put(l.get(i).getKey(), l.get(i).getValue()); } catch (Exception ignored) { }
        }
        return all.toString();
    }
    /** The same text as detailsJson, assembled from the JSON text of each page ({href, json}, oldest first): only string concatenation, so it can run on a worker thread. */
    static String assembleDetails(java.util.List<String[]> pages) {
        StringBuilder b = new StringBuilder("{");
        for (int i = 0; i < pages.size(); i++) b.append(i > 0 ? "," : "").append(JSONObject.quote(pages.get(i)[0])).append(':').append(pages.get(i)[1]);
        return b.append('}').toString();
    }
    /** Writes of the saved copy, each stamped with a number taken on the main thread when its snapshot was made: a write older than the newest one already done is dropped (last snapshot wins, whatever thread runs it). */
    static final class SeqWriter {
        interface Sink { void put(String json); }
        private long last; // guarded by this
        synchronized boolean write(long seq, String json, Sink sink) { if (seq <= last) return false; last = seq; sink.put(json); return true; }
    }
    static String[] jsonNames(JSONObject o) {
        JSONArray n = o.names();
        String[] r = new String[n == null ? 0 : n.length()];
        for (int i = 0; i < r.length; i++) r[i] = n.optString(i);
        return r;
    }
    /** Fills `into` with every page that is a JSON object; returns how many entries were skipped (damaged), which never cost the others. */
    static int detailsParse(String json, java.util.Map<String, JSONObject> into) throws org.json.JSONException {
        String t = json == null ? "" : json.trim();
        if (t.isEmpty() || t.startsWith("[")) return 0; // an empty or legacy "[]" marker (older versions wrote it when clearing): no pages, nothing damaged
        JSONObject all = new JSONObject(json);
        java.util.Iterator<String> it = all.keys();
        int bad = 0;
        while (it.hasNext()) { String k = it.next(); JSONObject d = all.optJSONObject(k); if (d == null) bad++; else into.put(k, d); }
        return bad;
    }
    static final int ROWS_FIRST = 80, ROWS_CHUNK = 120; // 2000 rows built in one frame (~16000 views) froze the UI: the rest is added in later messages
    /** End (exclusive) of the first batch of rows built at once. */
    static int firstEnd(int n, boolean noChunk) { return noChunk ? n : Math.min(n, ROWS_FIRST); }
    /** End (exclusive) of the batch that starts at `from`. */
    static int chunkEnd(int from, int n) { return Math.min(n, from + ROWS_CHUNK); }
    /** Rows built when every batch has run: must equal n. */
    static int rowsBuilt(int n, boolean noChunk) {
        int built = firstEnd(n, noChunk);
        for (int at = built; at < n; at = chunkEnd(at, n)) built = chunkEnd(at, n);
        return built;
    }
    static String listSig(JSONArray a) {
        if (a == null) return "0";
        int n = a.length(), h = 17;
        for (int i = 0; i < n; i++) { JSONObject r = a.optJSONObject(i); if (r != null) h = h * 31 + (r.optString("t") + "|" + r.optString("s") + "|" + r.optString("h") + "|" + r.optString("i") + "|" + r.optBoolean("x") + "|" + r.optInt("u") + "|" + r.optLong("ms")).hashCode(); } // cover, explicit, unavailable and duration included: a later read that only adds covers is a real change
        JSONObject f = a.optJSONObject(0), l = a.optJSONObject(n - 1);
        return n + ":" + (f == null ? "" : f.optString("h")) + ":" + (l == null ? "" : l.optString("h")) + ":" + h;
    }
    /** Order-sensitive fingerprint of the first (or last) five titles with their links: lets a log line prove which titles a paint started or ended with. */
    static String titlesKey(JSONArray a, boolean end) {
        int n = a == null ? 0 : a.length(), from = end ? Math.max(0, n - 5) : 0, to = end ? n : Math.min(n, 5);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) { JSONObject r = a.optJSONObject(i); if (r != null) sb.append(r.optString("t")).append('|').append(r.optString("h")).append(';'); }
        return Integer.toHexString(sb.toString().hashCode());
    }
    private final java.util.Set<String> detailFull = new java.util.HashSet<String>(); // hrefs whose saved copy is a complete scroll read
    private String detailRenderedSig = ""; // listSig of the rows renderDetail last drew

    /** The first links of a page, as one string: two reads with the same key are the same page content. */
    /** What a read must differ from before it is accepted: the page shown before this one. When the page already IS this one
     *  (refresh button, rename, remove: navigate() to the same path does nothing), nothing is stale, or the refresh would wait for ever. */
    static String staleKey(JSONObject before, String href) {
        if (before != null && href != null && href.split("\\?")[0].equals(before.optString("path"))) return "\u0000same-page";
        return fingerprint(before);
    }
    private static String fingerprint(JSONObject o) {
        JSONArray a = o == null ? null : o.optJSONArray("items");
        StringBuilder b = new StringBuilder();
        for (int i = 0; a != null && i < a.length() && i < 6; i++) { JSONObject r = a.optJSONObject(i); if (r != null) b.append(r.optString("h").isEmpty() ? r.optString("t") : r.optString("h")).append('|'); } // linkless rows: their title
        return b.toString();
    }

    /** Rows of the replayed search, in the server's order; the first entity of its "top result" section is flagged top. The kinds of the sections come out in the order the server gave them. */
    static JSONArray rowsFromSearch(JSONArray secs, java.util.List<String> kindsOut) {
        JSONArray rows = new JSONArray(); java.util.HashSet<String> seen = new java.util.HashSet<String>(); boolean topDone = false;
        for (int i = 0; secs != null && i < secs.length(); i++) {
            JSONObject sec = secs.optJSONObject(i); JSONArray it = sec == null ? null : sec.optJSONArray("items");
            if (it == null) continue;
            boolean isTop = "top".equals(sec.optString("k"));
            for (int j = 0; j < it.length(); j++) {
                JSONObject e = it.optJSONObject(j);
                if (e == null || e.optString("id").isEmpty() || e.optString("t").isEmpty()) continue;
                String ty = e.optString("y"), h = "/" + ty + "/" + e.optString("id");
                if (isTop && !topDone) topDone = true; else if (seen.contains(h)) continue;
                boolean top = isTop && j == 0 && !seen.contains(h);
                if (seen.contains(h) && !top) continue;
                seen.add(h);
                try {
                    JSONObject r = new JSONObject().put("h", h).put("t", e.optString("t")).put("s", e.optString("s")).put("i", e.optString("i"));
                    if (e.optBoolean("x")) r.put("x", true);
                    if (top) r.put("top", true);
                    rows.put(r);
                    String kd = "/" + ty + "/"; if (kindsOut != null && !isTop && !kindsOut.contains(kd)) kindsOut.add(kd);
                } catch (Exception ignored) { }
            }
        }
        if (kindsOut != null) for (int i = 0; i < rows.length(); i++) { String kd = searchKindOf(rows.optJSONObject(i).optString("h")); if (!kindsOut.contains(kd)) kindsOut.add(kd); }
        return rows;
    }
    /** The server's section order first, then the fixed order for the rest. */
    static java.util.List<String> orderKinds(java.util.Collection<String> present, java.util.List<String> server) {
        java.util.List<String> r = new java.util.ArrayList<String>();
        if (server != null) for (String k : server) if (present.contains(k) && !r.contains(k)) r.add(k);
        for (String k : searchGroupOrder(present)) if (!r.contains(k)) r.add(k);
        return r;
    }
    private java.util.List<String> searchServerKinds; private String searchShownKey = ""; private boolean searchStripped;
    private final DirectPlay ds = new DirectPlay(), dsg = new DirectPlay(); private int suggTok; private String directSearchLast = "";
    private void diagSearchDirect() {
        js("(function(){var n=window.__mlNet;return JSON.stringify({r:n&&n.rshape||null,s:n&&n.sshape||null,o:n&&n.srch?Object.keys(n.srch):[]})})()", new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject o = parse(v); String sh = o == null ? "" : " · opérations vues " + o.optJSONArray("o") + " · requête " + o.optJSONObject("s") + " · réponse " + o.optJSONObject("r");
            if (sh.length() > 1800) sh = sh.substring(0, 1800);
            diag("Recherche directe", ds.off ? "erreur" : "ok", ds.confirmed, "requête de la page", "", directSearchLast + " · réussites " + ds.confirmed + " · échecs " + ds.fail + (ds.off ? " · EN PAUSE 3 min (page de recherche seule)" : "") + sh, "");
        } });
    }
    /** The search through the page's own request, no hidden page to drive: rows in the server's order, or the fallback (the page's search box, as before). */
    private void directSearch(final String q, final int tok, final String kind, final java.util.List<String> kinds, final ValueCallback<JSONArray> ok, final Runnable fail) {
        final DirectPlay c = kind.equals("sugg") ? dsg : ds; // a refused suggestion request must not pause the search
        if (!c.usable(System.currentTimeMillis())) { fail.run(); return; }
        pagePlay(NET_SEARCH_JS.replace("__K__", JSONObject.quote(kind)).replace("__Q__", JSONObject.quote(q)).replace("__L__", "0"), new OpDone() { @Override public void done(boolean good, JSONObject r) {
            JSONObject v = good && r != null ? r.optJSONObject("v") : null;
            if (tok != (kind.equals("sugg") ? suggTok : searchToken)) return;
            if (v == null) { c.fail(); directSearchLast = kind + " : échec " + (r == null ? "?" : r.optString("e")); }
            else if (v.optInt("absent") > 0) directSearchLast = kind + " : aucune requête de la page capturée (code " + v.optInt("absent") + ") : recherche par la page";
            else if (!v.optBoolean("ok")) { c.onStatus(v.optInt("st")); directSearchLast = kind + " : HTTP " + v.optInt("st"); }
            else {
                JSONArray rows = rowsFromSearch(v.optJSONArray("secs"), kinds);
                if (rows.length() == 0) directSearchLast = kind + " : réponse reçue (" + v.optString("op") + ") sans résultat reconnu";
                else { c.confirm(); directSearchLast = kind + " : " + rows.length() + " résultats (" + v.optString("op") + ", HTTP " + v.optInt("st") + (v.optInt("retried") == 1 ? ", avec le filtre de la page" : "") + ")"; diagSearchDirect(); ok.onReceiveValue(rows); return; }
            }
            diagSearchDirect(); fail.run();
        } });
    }
    private void runSearch(final String q) {
        js(NET_HOOK_JS, null); // before the page sends its search request
        homeScanTok++; lease.tryAcquire("search", PageLease.USER, now(), 60000);
        main.removeCallbacks(typedSearch);
        lastQuery = q;
        diagStart("Recherche");
        searchFailed = false;
        searchStaleReady = false;
        logSearchLayout("submit");
        final int tok = ++searchToken;
        ++searchKindToken; // a type page still being read belongs to the previous query
        searchKind = "";
        searchPath = "";
        searchChipBar.setVisibility(View.GONE);
        openedAt = android.os.SystemClock.uptimeMillis();
        JSONArray cached = searchCache.optJSONArray(q.toLowerCase());
        searchFromCache = cached != null && cached.length() > 0;
        searchCachedKey = searchFromCache ? cached.toString() : "";
        // Spotify's own search box: open /search, type the query with the page's input events, press Enter.
        // (Changing the URL alone did not re-render Spotify's results.)
        searchServerKinds = null; searchShownKey = ""; searchStripped = false;
        if (searchFromCache) { renderSearch(cached); searchStatus.setText(""); shown("search-cache"); } // the last results at once, refreshed below
        else { clearBox(searchResults); searchStatus.setText(""); skeleton(searchResults); }
        final Runnable viaPage = new Runnable() { @Override public void run() { searchViaPage(q, tok); } };
        final java.util.List<String> kinds = new java.util.ArrayList<String>();
        directSearch(q, tok, "search", kinds, new ValueCallback<JSONArray>() { @Override public void onReceiveValue(JSONArray rows) {
            searchServerKinds = kinds; searchPath = ""; saveSearch(q, rows); searchStatus.setText("");
            if (!searchFromCache || !rows.toString().equals(searchCachedKey)) { renderSearch(rows); shown("search"); }
            searchFromCache = false; searchRetried = ""; lease.release("search");
            diag("Recherche", "ok", rows.length(), "requête de la page Spotify (directe)", "", "résultats du serveur dans son ordre", "");
        } }, viaPage);
    }
    /** The page's own search box: open /search, type the query, read what the page rendered. */
    private void searchViaPage(final String q, final int tok) {
        navigate("/search");
        // What the page shows right now is not a result of this query: remember it, and reject it while Spotify's URL already changed
        // but its content did not. (JS calls run in order: this read happens before the navigation below.)
        js(SEARCH_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != searchToken) return;
            searchStaleKey = fingerprint(parse(v));
            searchStaleReady = true;
        } });
        fillSearch(tok, q, 0);
    }

    private void fillSearch(final int tok, final String q, final int n) {
        js(FILL_SEARCH_JS.replace("__Q__", JSONObject.quote(q)), new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                if (tok != searchToken) return;
                android.util.Log.i("MelodixNativeUi", "search fill=" + v + " n=" + n);
                if (v != null && v.contains("ok")) {
                    main.postDelayed(new Runnable() { @Override public void run() { pollSearch(tok, q, 0); } }, 300);
                } else if (n < 30) {
                    main.postDelayed(new Runnable() { @Override public void run() { fillSearch(tok, q, n + 1); } }, 200);
                } else { searchFailed = true; clearBox(searchResults); searchStatus.setText("Recherche Spotify indisponible (champ introuvable).");
                    diag("Recherche", "erreur", 0, "page Spotify /search (WebView)", "champ de recherche introuvable", "la page Spotify n\u2019a pas affich\u00e9 son champ", "");
                    searchResults.addView(errorBlock("Recherche", "")); }
            }
        });
    }

    // Writes the query into Spotify's real search input and fires the input/keyboard events its app listens to.
    private static final String FILL_SEARCH_JS = "(function(q){var i=document.querySelector('input[data-testid=search-input],input[type=search],input[placeholder*=Rechercher],input[placeholder*=Search]');"
            + "if(!i)return 'noinput';var s=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;s.call(i,q);"
            + "i.dispatchEvent(new Event('input',{bubbles:true}));i.dispatchEvent(new Event('change',{bubbles:true}));"
            + "i.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',keyCode:13,which:13,bubbles:true}));return 'ok';})(__Q__)";

    private void pollSearch(final int tok, final String q, final int n) {
        if (dead()) return; // activity gone: no more work
        js(SEARCH_JS, new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                if (tok != searchToken) return;
                JSONObject o = parse(v);
                android.util.Log.i("MelodixNativeUi", "search poll n=" + n + " path=" + (o == null ? "none" : o.optString("path"))
                        + " items=" + (o == null || o.optJSONArray("items") == null ? 0 : o.optJSONArray("items").length()));
                JSONArray a = o == null ? null : o.optJSONArray("items");
                boolean mine = false;
                try { mine = o != null && java.net.URLDecoder.decode(o.optString("path"), "UTF-8").toLowerCase().contains(q.toLowerCase()); }
                catch (Exception e) { mine = false; }
                if (!searchStaleReady) { main.postDelayed(new Runnable() { @Override public void run() { pollSearch(tok, q, n); } }, 100); return; }
                if (mine && searchKind.isEmpty() && !searchStripped && o.optString("path").matches("^/search/[^/]+/[^/]+/?$")) { // the page kept a type filter (Playlists only): "Tout" is the address without it
                    searchStripped = true; searchStaleKey = fingerprint(o);
                    navigate(o.optString("path").replaceFirst("/[^/]+/?$", ""));
                    main.postDelayed(new Runnable() { @Override public void run() { pollSearch(tok, q, n + 1); } }, 500); return;
                }
                if (mine && a != null && a.length() > 0 && !fingerprint(o).equals(searchStaleKey)) {
                    diag("Recherche", "ok", a.length(), "page Spotify /search (WebView)", "", "", o.toString());
                    String key = a.toString();
                    searchPath = o.optString("path");
                    saveSearch(q, a);
                    searchStatus.setText(""); // before the render: an active filter with no row of its kind says so
                    if ((!searchFromCache || !key.equals(searchCachedKey)) && !key.equals(searchShownKey)) { searchShownKey = key; renderSearch(a); shown("search"); }
                    searchFromCache = false;
                    searchRetried = "";
                    if (n < 20) main.postDelayed(new Runnable() { @Override public void run() { pollSearch(tok, q, n + 1); } }, 300); // the page keeps adding sections for a few seconds: what it adds is shown
                    return;
                }
                if (n < 80) main.postDelayed(new Runnable() { @Override public void run() { pollSearch(tok, q, n + 1); } }, 250);
                else if (!searchFromCache && !q.equals(searchRetried)) { // Spotify's page did not answer in 20 s: one more try, said so
                    searchRetried = q;
                    searchStatus.setText("");
                    android.util.Log.i("MelodixNativeUi", "search retry for " + q);
                    runSearch(q);
                }
                else if (!searchFromCache) { searchFailed = true;
                    clearBox(searchResults); // the skeleton rows must not pulse under the end message
                    diag("Recherche", "erreur", 0, "page Spotify /search (WebView)", "aucun résultat à l’attente maximale",
                            "la page de recherche n’a pas répondu : réseau ou session", o == null ? "" : o.toString()); searchStatus.setText(noResultText(q));
                    searchResults.addView(errorBlock("Recherche", "")); }
            }
        });
    }

    /** Empty/stalled result message: the query, then a suggestion line. */
    static String noResultText(String q) { return "Aucun r\u00e9sultat pour \u00ab " + q + " \u00bb\nV\u00e9rifiez l\u2019orthographe ou essayez d\u2019autres mots-cl\u00e9s."; }

    private static JSONArray parseArray(String v) {
        try {
            if (v == null || "null".equals(v)) return null;
            return new JSONArray(new JSONArray("[" + v + "]").getString(0));
        } catch (Exception e) { return null; }
    }

    /** The best result as a card: a large cover (round for an artist), the name big, its type in a pill and its line (artist, owner...). A tap plays a track and opens the rest. */
    private View topResultCard(final JSONObject r) {
        final String h = r.optString("h"), kind = kindLabelOf(h);
        LinearLayout card = new LinearLayout(activity);
        card.setGravity(Gravity.CENTER_VERTICAL); card.setPadding(dp(16), dp(16), dp(16), dp(16)); card.setClickable(true);
        card.setBackground(round(SURFACE, 8));
        ImageView art = new ImageView(activity); art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        boolean artist = h.startsWith("/artist/") || h.startsWith("/user/");
        art.setBackground(round(CHIP, artist ? 46 : 4)); clip(art, artist ? 46 : 4);
        loadTitled(art, r.optString("i"), 92, r.optString("t"));
        card.addView(art, new LinearLayout.LayoutParams(dp(92), dp(92)));
        LinearLayout col = new LinearLayout(activity); col.setOrientation(LinearLayout.VERTICAL); col.setPadding(dp(16), 0, 0, 0);
        TextView name = text(r.optString("t"), 22, TEXT, true); name.setSingleLine(false); name.setMaxLines(2); col.addView(name);
        String sub = stripGluedType(r.optString("s"));
        if (sub.matches("(?i)artist|artiste|song|titre|album|playlist|single|ep|podcast|episode|profile|audiobook|show")) sub = "";
        LinearLayout meta = new LinearLayout(activity); meta.setGravity(Gravity.CENTER_VERTICAL); meta.setPadding(0, dp(8), 0, 0);
        if (!kind.isEmpty()) { TextView pill = text(kind, 12, TEXT, true); pill.setPadding(dp(10), dp(3), dp(10), dp(3)); pill.setBackground(round(CHIP, 12)); meta.addView(pill); }
        if (!sub.isEmpty()) { TextView st = text(sub, 14, SUBDUED, false); st.setSingleLine(true); st.setEllipsize(android.text.TextUtils.TruncateAt.END); st.setPadding(kind.isEmpty() ? 0 : dp(8), 0, 0, 0); meta.addView(st, new LinearLayout.LayoutParams(0, -2, 1f)); }
        col.addView(meta);
        card.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        card.setContentDescription("Meilleur résultat : " + kind + " " + r.optString("t"));
        card.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); if (h.startsWith("/track/")) playTrack(h, false); else openNative(h); } });
        attachMenu(card, r.optString("t"), r.optString("s"), r.optString("i"), h);
        pressFx(card);
        return card;
    }
    private ScrollView searchScroll;
    private void renderSearch(JSONArray a) {
        searchRows = a;
        if (searchScroll != null) searchScroll.scrollTo(0, 0); // new results start at their top (the first heading was half under the chips)
        searchChipBar.setVisibility(View.VISIBLE);
        styleSearchChips();
        renderSearchGroups(a, searchKind);
    }

    /** The kind of a search row, as its link prefix; a row with no link is a track row of the page (SEARCH_JS reads only those). */
    static String searchKindOf(String h) {
        if (h.isEmpty()) return "/track/";
        String[] p = h.split("/");
        return p.length > 1 ? "/" + p[1] + "/" : h;
    }

    /** The results of one kind, or all of them grouped by kind in the order the page first shows each kind (Spotify's own order). */
    static final String[] SEARCH_ORDER = { "/track/", "/artist/", "/album/", "/playlist/", "/show/", "/episode/", "/user/", "/audiobook/", "/genre/" };
    /** The French name of a result type (Spotify's own types: Song, Artist, Album, Playlist, Podcast, Episode, Profile, Audiobook), from the real link. */
    /** The page's type word stuck to the next line ("PlaylistRed Franzen", "Titre\u00b7Artist"): removed when text follows it directly. */
    static String stripGluedType(String sub) {
        if (sub == null) return "";
        return sub.replaceFirst("^(Playlist|Artist|Artiste|Song|Titre|Album|Single|EP|Podcast|Episode|\u00c9pisode|Profile|Profil|Audiobook|Livre audio)(?=[\\p{Lu}\\d\u00c0-\u00dd\\W&&[^\\s]])", "");
    }
    static String kindLabelOf(String href) {
        return href == null ? "" : href.startsWith("/artist/") ? "Artiste" : href.startsWith("/album/") ? "Album" : href.startsWith("/playlist/") ? "Playlist" : href.startsWith("/track/") ? "Titre"
                : href.startsWith("/show/") ? "Podcast" : href.startsWith("/episode/") ? "\u00c9pisode" : href.startsWith("/user/") ? "Profil" : href.startsWith("/audiobook/") ? "Livre audio" : href.startsWith("/genre/") ? "Genre" : "";
    }
    /** The plural heading of a result group. */
    static String groupTitleOf(String kind) {
        return "/track/".equals(kind) ? "Titres" : "/artist/".equals(kind) ? "Artistes" : "/album/".equals(kind) ? "Albums" : "/playlist/".equals(kind) ? "Playlists" : "/show/".equals(kind) ? "Podcasts"
                : "/episode/".equals(kind) ? "\u00c9pisodes" : "/user/".equals(kind) ? "Profils" : "/audiobook/".equals(kind) ? "Livres audio" : "/genre/".equals(kind) ? "Genres" : "Autres";
    }
    /** Spotify's order of the "Tout" results (not the order the hidden page happens to render them in). */
    static java.util.List<String> searchGroupOrder(java.util.Collection<String> present) {
        java.util.List<String> r = new java.util.ArrayList<String>();
        for (String k : SEARCH_ORDER) if (present.contains(k)) r.add(k);
        for (String k : present) if (!r.contains(k)) r.add(k);
        return r;
    }
    /** The best result: the first artist if any, else the first title, else the first of whatever the page gave. */
    static String bestKind(java.util.Collection<String> present) {
        for (String k : new String[] { "/artist/", "/track/", "/album/", "/playlist/", "/show/" }) if (present.contains(k)) return k;
        return present.isEmpty() ? "" : present.iterator().next();
    }
    static String searchSegOf(String kind) { return "/track/".equals(kind) ? "tracks" : "/artist/".equals(kind) ? "artists" : "/album/".equals(kind) ? "albums" : "/playlist/".equals(kind) ? "playlists" : ""; }
    static final int SEARCH_PER_GROUP = 4;
    /** The results of one kind, or (Tout) a best result then each kind in Spotify's order with its first rows and "Tout afficher". */
    private void renderSearchGroups(JSONArray a, String kind) {
        clearBox(searchResults);
        java.util.LinkedHashMap<String, JSONArray> groups = new java.util.LinkedHashMap<String, JSONArray>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject r = a.optJSONObject(i);
            if (r == null) continue;
            String g = searchKindOf(r.optString("h"));
            if (!kind.isEmpty() && !g.equals(kind)) continue;
            if (!groups.containsKey(g)) groups.put(g, new JSONArray());
            groups.get(g).put(r);
        }
        if (groups.isEmpty()) { searchStatus.setText("Aucun résultat de ce type pour « " + lastQuery + " ». Essayez « Tout » ou un autre terme."); return; }
        searchStatus.setText("");
        if (!kind.isEmpty()) { // one kind: every row
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            renderRows(box, groups.get(kind), false); describeRows(box);
            searchResults.addView(box, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        String best = bestKind(groups.keySet());
        for (int i = 0; i < a.length(); i++) { // the server's own top result, when the search came through the page's request
            JSONObject r = a.optJSONObject(i);
            if (r == null || !r.optBoolean("top")) continue;
            String g = searchKindOf(r.optString("h"));
            if (groups.containsKey(g)) {
                best = g; JSONArray moved = new JSONArray(); moved.put(r);
                for (int j = 0; j < groups.get(g).length(); j++) if (groups.get(g).opt(j) != r) moved.put(groups.get(g).opt(j));
                groups.put(g, moved);
            }
            break;
        }
        JSONObject top = groups.get(best).optJSONObject(0);
        TextView bh = text("Meilleur résultat", SECTION_SP, TEXT, true);
        bh.setPadding(0, dp(12), 0, dp(4));
        searchResults.addView(bh);
        LinearLayout tb = new LinearLayout(activity);
        tb.setOrientation(LinearLayout.VERTICAL);
        tb.addView(topResultCard(top), new LinearLayout.LayoutParams(-1, -2));
        searchResults.addView(tb, new LinearLayout.LayoutParams(-1, -2));
        JSONArray rest = new JSONArray();
        for (int i = 1; i < groups.get(best).length(); i++) rest.put(groups.get(best).opt(i));
        groups.put(best, rest);
        for (final String k : orderKinds(groups.keySet(), searchServerKinds)) {
            JSONArray all = groups.get(k);
            if (all.length() == 0) continue;
            TextView h = text(groupTitleOf(k), SECTION_SP, TEXT, true);
            h.setPadding(0, dp(16), 0, dp(4));
            searchResults.addView(h);
            JSONArray few = new JSONArray();
            for (int i = 0; i < Math.min(all.length(), SEARCH_PER_GROUP); i++) few.put(all.opt(i));
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            renderRows(box, few, false); describeRows(box);
            searchResults.addView(box, new LinearLayout.LayoutParams(-1, -2));
            final String seg = searchSegOf(k);
            if (all.length() > SEARCH_PER_GROUP && !seg.isEmpty()) {
                TextView more = text("Tout afficher", 14, TEXT, true);
                more.setGravity(Gravity.CENTER_VERTICAL); more.setPadding(dp(16), 0, dp(16), 0);
                more.setBackground(pill(CHIP, CHIP_R)); more.setClickable(true); more.setContentDescription("Tout afficher : " + h.getText());
                more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); searchFilter(k, seg); } });
                pressFx(more);
                searchResults.addView(more, new LinearLayout.LayoutParams(-2, dp(CHIP_TAP)));
            }
        }
    }

    private void styleSearchChips() {
        for (int i = 0; i < searchChips.getChildCount(); i++) {
            TextView c = (TextView) searchChips.getChildAt(i);
            boolean on = searchKind.equals(c.getTag());
            styleChip(c, on);
        }
    }

    /** A filter chip: the rows already read are filtered at once; then the hidden page opens Spotify's own type page
     *  (/search/<q>/tracks…, which lists more than the "Tout" page) and its rows replace the filtered ones as they render. */
    private void searchFilter(final String kind, String seg) {
        searchKind = kind;
        styleSearchChips();
        renderSearchGroups(searchRows, kind);
        final int tok = ++searchKindToken;
        if (searchPath.isEmpty() || seg.isEmpty()) return; // results from the cache only, or a type with no page of its own: the rows already read are filtered
        final String target = kind.isEmpty() ? searchPath : searchPath + "/" + seg;
        navigate(target); // clicks Spotify's own chip link when the page has it
        if (!kind.isEmpty()) main.postDelayed(new Runnable() { @Override public void run() { pollSearchKind(tok, target, kind, 0, 0); } }, 300);
    }

    private void pollSearchKind(final int tok, final String target, final String kind, final int n, final int shownCount) {
        if (dead()) return; // activity gone: no more work
        js(SEARCH_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != searchKindToken) return;
            JSONObject o = parse(v);
            int count = shownCount;
            if (o != null && target.equals(o.optString("path"))) {
                JSONArray a = o.optJSONArray("items"), keep = new JSONArray();
                for (int i = 0; a != null && i < a.length(); i++) { JSONObject r = a.optJSONObject(i); if (r != null && kind.equals(searchKindOf(r.optString("h")))) keep.put(r); }
                // The URL changes before the content: keep reading for a while and repaint only when the page lists more.
                if (keep.length() > shownCount) { renderSearchGroups(keep, kind); count = keep.length(); }
            }
            final int c = count;
            if (n < 40) main.postDelayed(new Runnable() { @Override public void run() { pollSearchKind(tok, target, kind, n + 1, c); } }, 250);
        } });
    }

    /** The search page without a query: the user's own recent searches (each opens its cached results at once), or the hint. */
    /** Local suggestions the moment a key is typed (Spotify: suggestion rows and "View all results for ..."): the full search, then the recent searches that contain the text; no network. The results replace them. */
    static java.util.List<String> suggestionsFor(JSONArray recents, String q, int max) {
        java.util.List<String> r = new java.util.ArrayList<String>(); String lq = q.toLowerCase();
        for (int i = 0; recents != null && i < recents.length() && r.size() < max; i++) { String s = recents.optString(i); if (!s.isEmpty() && s.toLowerCase().contains(lq) && !s.equalsIgnoreCase(q) && !r.contains(s)) r.add(s); }
        return r;
    }
    private void showSuggestions(final String q) {
        if (q.equals(lastQuery) && searchResults.getChildCount() > 0) return; // the results of this very text are already on screen
        ++searchToken; ++searchKindToken; ++suggTok; lastSuggFor = q; // a search still running must not paint over the suggestions
        clearBox(searchResults); searchStatus.setText("");
        if (searchChipBar != null) searchChipBar.setVisibility(View.GONE);
        LinearLayout all = suggestionRow("Voir tous les r\u00e9sultats pour \u00ab " + q + " \u00bb", "s_search", true);
        all.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); runSearch(q); } });
        searchResults.addView(all, new LinearLayout.LayoutParams(-1, dp(56)));
        for (final String s : suggestionsFor(recents, q, 5)) {
            LinearLayout row = suggestionRow(s, "history", false);
            row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); searchInput.setText(s); searchInput.setSelection(s.length()); runSearch(s); } });
            searchResults.addView(row, new LinearLayout.LayoutParams(-1, dp(56)));
        }
        final int st = ++suggTok; // the page's own suggestion request, when it was seen: its entities come under the local rows
        main.postDelayed(new Runnable() { @Override public void run() {
            if (st != suggTok || dead()) return;
            directSearch(q, st, "sugg", null, new ValueCallback<JSONArray>() { @Override public void onReceiveValue(JSONArray rows) {
                if (st != suggTok || !searchInput.getText().toString().trim().equals(q) || searchResults.getChildCount() == 0 || !q.equals(lastSuggFor)) return;
                JSONArray few = new JSONArray();
                for (int i = 0; i < rows.length() && few.length() < 6; i++) few.put(rows.opt(i));
                LinearLayout box = new LinearLayout(activity); box.setOrientation(LinearLayout.VERTICAL);
                renderRows(box, few, true); describeRows(box);
                searchResults.addView(box, new LinearLayout.LayoutParams(-1, -2));
            } }, new Runnable() { @Override public void run() { } });
        } }, 150);
    }
    private String lastSuggFor = "";
    private LinearLayout suggestionRow(String label, String icon, boolean bold) {
        LinearLayout row = new LinearLayout(activity); row.setGravity(Gravity.CENTER_VERTICAL); row.setClickable(true); row.setContentDescription(label);
        if ("s_search".equals(icon)) { NavIcon g = new NavIcon(activity, TAB_SEARCH); g.setColor(TEXT); LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(24), dp(24)); gp.leftMargin = dp(12); gp.rightMargin = dp(12); row.addView(g, gp); }
        else { ToolIcon ic = new ToolIcon(activity, icon); ic.setClickable(false); ic.setScale(0.5f); row.addView(ic, new LinearLayout.LayoutParams(dp(48), dp(48))); }
        TextView t = text(label, 16, TEXT, bold); t.setSingleLine(true); t.setEllipsize(android.text.TextUtils.TruncateAt.END); t.setPadding(dp(8), 0, 0, 0);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f)); pressFx(row); return row;
    }
    private void showSearchHome() {
        clearBox(searchResults);
        ++searchToken; // a search still running must not paint over this page
        ++searchKindToken;
        if (searchChipBar != null) searchChipBar.setVisibility(View.GONE);
        if (recents.length() == 0) { searchStatus.setText(""); playedShelf(); categories(); return; } // the field's own hint says what to type
        searchStatus.setText("");
        TextView h = text("Recherches r\u00e9centes", SECTION_SP, TEXT, true);
        h.setPadding(0, dp(8), 0, dp(8));
        searchResults.addView(h);
        for (int i = 0; i < recents.length(); i++) {
            final String q = recents.optString(i);
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            ToolIcon ic = new ToolIcon(activity, "history");
            ic.setClickable(false);
            row.addView(ic, new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView t = text(q, 16, TEXT, false);
            t.setPadding(dp(8), 0, 0, 0);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            ToolIcon x = new ToolIcon(activity, "s_close");
            x.setContentDescription("Retirer " + q);
            x.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                JSONArray keep = new JSONArray();
                for (int j = 0; j < recents.length(); j++) if (!recents.optString(j).equalsIgnoreCase(q)) keep.put(recents.optString(j));
                recents = keep;
                persistSearch();
                showSearchHome();
            } });
            row.addView(x, new LinearLayout.LayoutParams(dp(48), dp(48)));
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                searchInput.setText(q);
                searchInput.setSelection(q.length());
                runSearch(q);
            } });
            pressFx(row);
            searchResults.addView(row, new LinearLayout.LayoutParams(-1, dp(48)));
        }
        JSONArray played = playedHistory();
        if (played.length() > 0) {
            TextView ph = text("\u00c9cout\u00e9s r\u00e9cemment", SECTION_SP, TEXT, true);
            ph.setPadding(0, dp(20), 0, dp(8));
            searchResults.addView(ph);
            for (int i = 0; i < played.length() && i < 6; i++) {
                final JSONObject it = played.optJSONObject(i);
                if (it == null) continue;
                LinearLayout row = new LinearLayout(activity);
                row.setGravity(Gravity.CENTER_VERTICAL);
                ImageView art = new ImageView(activity);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setBackground(round(SURFACE, 4));
                clip(art, 4);
                loadTitled(art, it.optString("i"), 40, it.optString("t"));
                row.addView(art, new LinearLayout.LayoutParams(dp(40), dp(40)));
                LinearLayout col = new LinearLayout(activity);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(12), 0, 0, 0);
                col.addView(text(it.optString("t"), 15, TEXT, false));
                col.addView(text(it.optString("s"), 13, SUBDUED, false));
                row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
                row.setClickable(true);
                row.setContentDescription("Rechercher " + it.optString("t"));
                row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                    buzz(v);
                    searchFor((it.optString("t") + " " + it.optString("s")).trim());
                } });
                pressFx(row);
                searchResults.addView(row, new LinearLayout.LayoutParams(-1, dp(56)));
            }
        }
        TextView clearAll = text("Effacer les recherches r\u00e9centes", 14, SUBDUED, true);
        clearAll.setGravity(Gravity.CENTER);
        clearAll.setPadding(0, dp(20), 0, dp(20));
        clearAll.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            confirmClear("Effacer les recherches r\u00e9centes ?", "Voulez-vous vraiment effacer vos recherches r\u00e9centes ?", new Runnable() { @Override public void run() { // Spotify: "Are you sure you want to clear your recent searches?"
                recents = new JSONArray();
                searchCache = new JSONObject();
                persistSearch();
                showSearchHome();
            } });
        } });
        searchResults.addView(clearAll, new LinearLayout.LayoutParams(-1, -2));
        playedShelf();
        categories();
    }

    // ---------------------------------------------------------------- Search home sections (pure choice, tile colour, read schedule)
    /** Which sections the search home shows, in order: recent searches, the local "played recently" shelf, then either the real
     *  "Parcourir tout" (categories read) or the honest "Raccourcis" (+ an error block once the read gave up, else a loading note). */
    static java.util.List<String> searchSections(boolean history, boolean recents, boolean categoriesRead, boolean error) {
        java.util.ArrayList<String> k = new java.util.ArrayList<String>();
        if (recents) k.add("recents");
        if (history) k.add("played");
        if (categoriesRead) k.add("browse");
        else { k.add("shortcuts"); k.add(error ? "error" : "loading"); }
        return k;
    }
    /** A deep colour from the title: the same title always gives the same colour, dark enough for white text (contrast >= 4.5). */
    static int tileColor(String title) {
        int h = (title == null ? "" : title.trim().toLowerCase()).hashCode();
        float hue = (h & 0x7fffffff) % 360, sat = 0.55f + ((h >>> 9) & 0x1f) / 100f, val = 0.34f + ((h >>> 17) & 0x0f) / 100f;
        float c = val * sat, x = c * (1 - Math.abs((hue / 60f) % 2 - 1)), m = val - c, r, g, b;
        int sector = (int) (hue / 60f);
        switch (sector) { case 0: r = c; g = x; b = 0; break; case 1: r = x; g = c; b = 0; break; case 2: r = 0; g = c; b = x; break;
            case 3: r = 0; g = x; b = c; break; case 4: r = x; g = 0; b = c; break; default: r = c; g = 0; b = x; }
        return 0xff000000 | (Math.round((r + m) * 255) << 16) | (Math.round((g + m) * 255) << 8) | Math.round((b + m) * 255);
    }
    /** WCAG contrast ratio of white on this colour. */
    static double contrastWithWhite(int rgb) {
        double[] ch = { (rgb >> 16 & 255) / 255.0, (rgb >> 8 & 255) / 255.0, (rgb & 255) / 255.0 };
        for (int i = 0; i < 3; i++) ch[i] = ch[i] <= 0.03928 ? ch[i] / 12.92 : Math.pow((ch[i] + 0.055) / 1.055, 2.4);
        return 1.05 / (0.2126 * ch[0] + 0.7152 * ch[1] + 0.0722 * ch[2] + 0.05);
    }
    /** Category card artwork: a CAT_ART dp square rotated CAT_ART_ROT degrees, CAT_ART_M dp from the bottom-right corner. */
    /** Grid gaps: browse_grid_horizontal_spacing 16 dp, browse_grid_vertical_spacing 8 dp (APK 9.2.4). */
    static final int CAT_H = 16, CAT_V = 8;
    static final int CAT_ART = 52, CAT_ART_M = 10; static final float CAT_ART_ROT = 25f;
    /** Half the side of the rotated square's bounding box, in dp: the artwork stays inside the card when it is <= CAT_ART_M + CAT_ART / 2. */
    static double catArtHalfExtent() { double a = Math.toRadians(CAT_ART_ROT); return CAT_ART * (Math.cos(a) + Math.sin(a)) / 2; }
    /** Delay before the next read of the categories: quick at first, then backing off; the whole wait is CATEGORIES_BUDGET_MS. */
    static long categoriesDelay(int attempt) { return attempt < 8 ? 250 : attempt < 16 ? 1000 : 2500; }
    static final long CATEGORIES_BUDGET_MS = 45000;
    static final String[] SHORTCUTS = { "Pop", "Hip-Hop", "Rock", "\u00c9lectro", "Rap fran\u00e7ais", "Chill", "Workout", "Podcasts", "Jazz", "Classique" };

    /** "\u00c9cout\u00e9s r\u00e9cemment": a shelf of what the user really played (local history, covers loaded), when there is some. */
    private void playedShelf() {
        final JSONArray h = playedHistory();
        if (h.length() == 0) return;
        TextView t = text("\u00c9cout\u00e9s r\u00e9cemment", SECTION_SP, TEXT, true);
        t.setPadding(0, dp(16), 0, dp(8));
        searchResults.addView(t);
        LinearLayout row = new LinearLayout(activity);
        for (int i = 0; i < h.length() && i < 12; i++) {
            final JSONObject e = h.optJSONObject(i);
            if (e == null || e.optString("t").isEmpty()) continue;
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            ImageView img = new ImageView(activity);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackground(round(SURFACE, 8));
            clip(img, 8);
            card.addView(img, new LinearLayout.LayoutParams(dp(120), dp(120)));
            if (e.optString("i").startsWith("https://")) load(img, e.optString("i"), 120);
            TextView tt = text(e.optString("t"), 14, TEXT, true); tt.setSingleLine(true); tt.setEllipsize(android.text.TextUtils.TruncateAt.END); tt.setPadding(0, dp(6), 0, 0);
            card.addView(tt);
            if (!e.optString("s").isEmpty()) { TextView st = text(e.optString("s"), 12, SUBDUED, false); st.setSingleLine(true); st.setEllipsize(android.text.TextUtils.TruncateAt.END); card.addView(st); }
            card.setContentDescription(e.optString("t") + (e.optString("s").isEmpty() ? "" : ", " + e.optString("s")));
            card.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                buzz(v);
                String href = PlayLog.openHref(e);
                if (!href.isEmpty()) openDetail(href); else searchFor((e.optString("t") + " " + e.optString("s")).trim());
            } });
            pressFx(card);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(120), -2);
            cp.rightMargin = dp(12);
            row.addView(card, cp);
        }
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(activity);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(row);
        searchResults.addView(hs, new LinearLayout.LayoutParams(-1, -2));
    }

    /** "Parcourir tout": the last categories read at once (else honest shortcuts); Spotify's /search page is read while the tab shows it. */
    private void categories() {
        JSONArray cached = null;
        try { cached = new JSONArray(cacheStr("browse")); } catch (Exception ignored) { }
        boolean read = cached != null && cached.length() > 0;
        TextView h = text(read ? "Parcourir tout" : "Raccourcis de recherche", SECTION_SP, TEXT, true);
        h.setPadding(0, dp(20), 0, dp(8));
        searchResults.addView(h);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        searchResults.addView(box, new LinearLayout.LayoutParams(-1, -2));
        if (read) renderCategories(box, cached); else shortcutTiles(box, "loading");
        if (TAB_SEARCH.equals(tab)) pollCategories(searchToken, h, box, read ? cached.toString() : "[]", 0, android.os.SystemClock.uptimeMillis());
    }

    /** Tiles that each run a real search for their term. They are not Spotify categories and are labelled as shortcuts. */
    private void shortcutTiles(LinearLayout box, String state) {
        clearBox(box);
        final int cols = tileColumns(box);
        LinearLayout line = null;
        for (int i = 0; i < SHORTCUTS.length; i++) {
            final String term = SHORTCUTS[i];
            if (i % cols == 0) { line = new LinearLayout(activity); LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(100)); lp.bottomMargin = dp(CAT_V); box.addView(line, lp); }
            FrameLayout tile = new FrameLayout(activity);
            tile.setBackground(round(tileColor(term), 8));
            clip(tile, 8);
            TextView t = text(term, 16, 0xffffffff, true);
            t.setPadding(dp(12), dp(10), dp(12), 0);
            tile.addView(t, new FrameLayout.LayoutParams(-1, -2));
            View deco = new View(activity); // Spotify's tiles carry a tilted picture at the bottom right: a plain tilted shape stands in (no picture is invented)
            deco.setBackground(round(0x26ffffff, 6)); deco.setRotation(CAT_ART_ROT);
            FrameLayout.LayoutParams dpm = new FrameLayout.LayoutParams(dp(CAT_ART), dp(CAT_ART), Gravity.BOTTOM | Gravity.RIGHT);
            dpm.rightMargin = dp(CAT_ART_M - 6); dpm.bottomMargin = dp(CAT_ART_M - 6);
            tile.addView(deco, 0, dpm);
            tile.setContentDescription("Rechercher " + term);
            tile.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                buzz(v);
                searchInput.setText(term);
                searchInput.setSelection(term.length());
                runSearch(term);
            } });
            pressFx(tile);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -1, 1f);
            if (i % cols != cols - 1) tp.rightMargin = dp(CAT_H);
            line.addView(tile, tp);
        }
        for (int pad = SHORTCUTS.length % cols; pad != 0 && pad < cols && line != null; pad++) line.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
        if ("error".equals(state)) box.addView(errorBlock("Recherche", "Cat\u00e9gories Spotify non lues : la page de recherche n\u2019a pas r\u00e9pondu."));
    }

    /** Reads the categories from Spotify's /search page. The hidden page's real path comes from the reader (never from lastPath, which
     *  lags a tick): when it is elsewhere it is sent to /search again. Bounded by CATEGORIES_BUDGET_MS, then an error with a retry. */
    private void pollCategories(final int tok, final TextView head, final LinearLayout box, final String shown, final int n, final long t0) {
        if (dead()) return; // activity gone: no more work
        if (n == 0) diagStart("Recherche");
        js(CATEGORIES_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != searchToken) return;
            JSONObject o = parse(v);
            String at = o == null ? "" : o.optString("path");
            JSONArray c = o != null && "/search".equals(at) ? o.optJSONArray("cats") : null;
            if (c != null && c.length() > 0) {
                diag("Recherche", "ok", c.length(), "page Spotify /search (WebView)", "", "cat\u00e9gories lues", "");
                head.setText("Parcourir tout");
                if (!c.toString().equals(shown)) { saveCache("browse", c.toString()); renderCategories(box, c); }
                return;
            }
            if (!"/search".equals(at) && n % 4 == 0) navigate("/search"); // the hidden page is on another page (or not loaded): bring it back
            long spent = android.os.SystemClock.uptimeMillis() - t0;
            if (spent < CATEGORIES_BUDGET_MS) { main.postDelayed(new Runnable() { @Override public void run() { pollCategories(tok, head, box, shown, n + 1, t0); } }, categoriesDelay(n)); return; }
            diag("Recherche", "erreur", 0, "page Spotify /search (WebView)", "cat\u00e9gories non lues apr\u00e8s " + (spent / 1000) + " s",
                    "la page cach\u00e9e \u00e9tait sur \u00ab " + (at.isEmpty() ? "page inconnue" : at) + " \u00bb", String.valueOf(v));
            if ("[]".equals(shown)) shortcutTiles(box, "error");
        } });
    }

    /** Category tiles in Spotify's colours: title on the card colour (dark grey when the page gave none), image when present. */
    private void renderCategories(LinearLayout box, JSONArray a) {
        clearBox(box);
        final int cols = tileColumns(box);
        LinearLayout line = null;
        int k = 0; // tiles actually drawn: a skipped entry must not leave a row-less column index
        for (int i = 0; i < a.length(); i++) {
            final JSONObject r = a.optJSONObject(i);
            if (r == null || r.optString("h").isEmpty()) continue; // a tile with no link cannot open anything
            if (k % cols == 0) {
                line = new LinearLayout(activity);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(100));
                lp.bottomMargin = dp(CAT_V);
                box.addView(line, lp);
            }
            JSONArray c = r.optJSONArray("c");
            FrameLayout tile = new FrameLayout(activity);
            tile.setBackground(round(c == null ? tileColor(r.optString("t")) : Color.rgb(c.optInt(0), c.optInt(1), c.optInt(2)), 8));
            clip(tile, 8);
            if (r.optString("i").startsWith("https://")) {
                ImageView art = new ImageView(activity);
                art.setScaleType(ImageView.ScaleType.FIT_CENTER); // the whole illustration, never cropped or squashed
                art.setRotation(CAT_ART_ROT);
                FrameLayout.LayoutParams ap = new FrameLayout.LayoutParams(dp(CAT_ART), dp(CAT_ART), Gravity.BOTTOM | Gravity.RIGHT);
                ap.rightMargin = dp(CAT_ART_M); ap.bottomMargin = dp(CAT_ART_M);
                tile.addView(art, ap);
                load(art, r.optString("i"), CAT_ART);
            }
            TextView t = text(r.optString("t"), 16, TEXT, true);
            t.setSingleLine(false);
            t.setMaxLines(2);
            t.setPadding(dp(12), dp(10), dp(48), 0);
            tile.addView(t, new FrameLayout.LayoutParams(-1, -2));
            tile.setContentDescription("Cat\u00e9gorie " + r.optString("t"));
            tile.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                buzz(v);
                rememberHint(r.optString("h"), r.optString("t"), "", "");
                openDetail(r.optString("h"));
            } });
            pressFx(tile);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -1, 1f);
            if (k % cols != cols - 1) tp.rightMargin = dp(CAT_H);
            line.addView(tile, tp);
            k++;
        }
        for (int pad = k % cols; pad != 0 && pad < cols && line != null; pad++) line.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
    }

    private void persistSearch() {
        saveCache("recent", recents.toString());
        saveCache("sres", searchCache.toString());
    }

    /** Remembers a search that really returned rows: its query joins the history, its rows are kept for an instant reopening. */
    private void saveSearch(String q, JSONArray rows) {
        recents = pushRecent(recents, q, 8);
        JSONObject keep = new JSONObject();
        try {
            for (int i = 0; i < recents.length(); i++) {
                String k = recents.optString(i).toLowerCase();
                JSONArray r = k.equals(q.toLowerCase()) ? rows : searchCache.optJSONArray(k);
                if (r != null) keep.put(k, r);
            }
        } catch (Exception ignored) { }
        searchCache = keep;
        persistSearch();
    }

    private void renderRows(LinearLayout box, JSONArray a) { renderRows(box, a, true, false); }

    private void renderRows(LinearLayout box, JSONArray a, boolean showKind) { renderRows(box, a, showKind, false); }

    /** numbered: the tracks of an album or playlist; a track without a cover shows its number, as in Spotify's album pages. */
    private int detailBuilt; // rows of the open detail's list built so far (the log line proves read == rendered)
    private boolean noChunk;
    private final java.util.WeakHashMap<View, Integer> rowsGen = new java.util.WeakHashMap<View, Integer>(); // removed boxes do not stay referenced

    private void renderRows(final LinearLayout box, final JSONArray a, final boolean showKind, final boolean numbered) {
        clearBox(box);
        JSONObject first = a.length() > 0 ? a.optJSONObject(0) : null;
        final boolean doStagger = !suppressStagger && Stagger.animate(staggerLast, System.identityHashCode(box),
                (box == libraryRows ? (detailOpen ? detailHref : "lib-root") : "") + "|" + (first == null ? "" : first.optString("t") + first.optString("h")));
        final List<String> heartUris = new ArrayList<String>();
        final List<ToolIcon> hearts = new ArrayList<ToolIcon>();
        final java.util.Map<Integer, String> disc = discAt; // the caller clears discAt right after this returns
        final Integer prev = rowsGen.get(box);
        final int gen = prev == null ? 1 : prev + 1;
        rowsGen.put(box, gen);
        final int first80 = firstEnd(a.length(), noChunk); // noChunk: a caller that customises every row right after this returns
        if (box == detailTrackBox) detailBuilt = 0;
        addRows(box, a, 0, Math.min(a.length(), first80), showKind, numbered, doStagger, heartUris, hearts, disc);
        if (a.length() > first80) scheduleRows(box, a, ROWS_FIRST, gen, showKind, numbered, heartUris, hearts, disc);
        else if (!hearts.isEmpty()) queryHearts(heartUris, hearts);
    }

    private void scheduleRows(final LinearLayout box, final JSONArray a, final int from, final int gen, final boolean showKind, final boolean numbered,
                              final List<String> heartUris, final List<ToolIcon> hearts, final java.util.Map<Integer, String> disc) {
        final View lastRow = box.getChildCount() > 0 ? box.getChildAt(box.getChildCount() - 1) : null; // renderDetail may add a banner after the rows: the batches go before it
        rowsPending++;
        main.post(new Runnable() { @Override public void run() {
            rowsPending--;
            Integer g = rowsGen.get(box);
            if (dead() || g == null || g != gen || lastRow == null || lastRow.getParent() != box || box.getWindowToken() == null) { if (rowsPending == 0) scrollWait = 0; return; } // replaced, cleared or gone
            int to = chunkEnd(from, a.length());
            int at = box.indexOfChild(lastRow) + 1;
            java.util.List<View> tail = new ArrayList<View>();
            while (box.getChildCount() > at) { tail.add(box.getChildAt(at)); box.removeViewAt(at); }
            addRows(box, a, from, to, showKind, numbered, false, heartUris, hearts, disc);
            for (View tv : tail) box.addView(tv);
            if (to >= a.length() && box == detailTrackBox) android.util.Log.i("MelodixNativeUi", "detail rendered built=" + detailBuilt + " items=" + a.length() + " final=1");
            describeRows(box);
            if (to < a.length()) scheduleRows(box, a, to, gen, showKind, numbered, heartUris, hearts, disc);
            else if (!hearts.isEmpty()) queryHearts(heartUris, hearts);
            rowsStep();
        } });
    }

    private static final int NOW_TAG = 0x7f0b0002;
    /** Paints the playing row green with its equaliser; touches only the rows whose state changes (called when the player's track changes). */
    private String nowShown = "", curTitle = "", optNow = "", optTitle = "", optArtist = "", optCover = ""; private long optUntil;
    /** The tapped row is on both players at once (4 s at most, until the engine reports that track); the sound follows when Spotify starts it. */
    private void showTapped(String title, String artist, String cover) { showTapped(title, artist, cover, 4000); }
    /** Skip forward / back inside the list being played (no shuffle, no repeat-one): the neighbouring row of the list shows at once, for 1.2 s at most, until the engine reports the real track. */
    private void showSkipGuess(int dir) {
        if (curShuffle || curRepeat == 2 || curTrackHref.isEmpty() || drawnItems == null || playCtxHref == null || !playCtxHref.equals(detailHref)) return;
        for (int i = 0; i < drawnItems.length(); i++) {
            JSONObject o = drawnItems.optJSONObject(i);
            if (o == null || !Hero.sameTrack(o.optString("h"), curTrackHref)) continue;
            for (int j = i + dir; j >= 0 && j < drawnItems.length(); j += dir) {
                JSONObject n = drawnItems.optJSONObject(j);
                if (n != null && n.optString("h").startsWith("/track/") && n.optInt("u", 0) != 1 && !n.optString("t").isEmpty()) { showTapped(n.optString("t"), n.optString("s"), n.optString("i"), 1200); return; }
            }
            return;
        }
    }
    private void showTapped(String title, String artist, String cover, long holdMs) {
        optTitle = title; optArtist = artist; optCover = cover == null ? "" : cover; optUntil = android.os.SystemClock.uptimeMillis() + holdMs;
        if (!curPlaying) { curPlaying = true; holdPlay = optUntil; paintPlaying(true); }
        js(STATE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject st = parse(v);
            if (st != null && "open.spotify.com".equals(st.optString("host"))) updateMini(st);
        } });
    }
    /** The playing row: the tapped one right away (until the player answers), else the player's track link, else (no link read) the same title. */
    private boolean isNowRow(String rowHref, String rowTitle) {
        if (!optNow.isEmpty()) return rowHref != null && rowHref.split("[?#]")[0].equals(optNow.split("[?#]")[0]);
        if (!curTrackHref.isEmpty()) return Hero.nowPlaying(rowHref, curTrackHref);
        return !curTitle.isEmpty() && curTitle.equals(rowTitle);
    }
    /** A tap on a row marks it green at once, so the user sees the tap was taken; the player's real answer replaces the guess (or it is dropped after 8 s). */
    private void markTapped(final String href) {
        optNow = href; nowShown = ""; refreshNowRows();
        main.postDelayed(new Runnable() { @Override public void run() { if (optNow.equals(href)) { optNow = ""; nowShown = ""; refreshNowRows(); } } }, 8000);
    }
    private void refreshNowRows() {
        LinearLayout box = detailTrackBox;
        String key = curTrackHref + "|" + optNow + "|" + curTitle;
        if (box == null || !detailOpen || key.equals(nowShown)) return;
        nowShown = key;
        for (int i = 0; i < box.getChildCount(); i++) {
            Object t = box.getChildAt(i).getTag(NOW_TAG);
            if (!(t instanceof Object[])) continue;
            Object[] h = (Object[]) t;
            TextView tt = (TextView) h[1];
            boolean on = isNowRow((String) h[0], String.valueOf(tt.getText()));
            int want = on ? GREEN : TEXT;
            if (tt.getCurrentTextColor() != want) tt.setTextColor(want);
            View eq = (View) h[2];
            if (eq != null && (eq.getVisibility() == View.VISIBLE) != on) eq.setVisibility(on ? View.VISIBLE : View.GONE);
        }
    }

    private void addRows(LinearLayout box, JSONArray a, int from, int to, boolean showKind, boolean numbered, boolean doStagger,
                         List<String> heartUris, List<ToolIcon> hearts, java.util.Map<Integer, String> discAt) {
        for (int i = from; i < to; i++) {
            JSONObject r = a.optJSONObject(i);
            if (r == null) continue;
            if (box == detailTrackBox) detailBuilt++;
            if (hidesRow(numbered, showUnplayable, r.optInt("u", 0))) continue; // "Afficher les titres indisponibles" off: counted (the header keeps the real total), not drawn
            final String href = r.optString("h");
            if (numbered && discAt != null && discAt.containsKey(i)) { TextView dh = text(discAt.get(i), 15, TEXT, true); dh.setPadding(0, dp(12), 0, dp(4)); box.addView(dh); }
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(ROW_VPAD), 0, dp(ROW_VPAD));
            row.setMinimumHeight(dp(64));
            ImageView img = new ImageView(activity);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            boolean noCover = r.optString("i").isEmpty();
            int side = rowCoverDp(numbered);
            if (noCover) img.setVisibility(View.GONE);
            else loadTitled(img, r.optString("i"), side, r.optString("t"));
            clip(img, coverRadiusDp(href.startsWith("/artist/"), side));
            if (numbered && noCover) {
                TextView num = text(String.valueOf(i + 1), 14, SUBDUED, false);
                num.setGravity(Gravity.CENTER);
                row.addView(num, new LinearLayout.LayoutParams(dp(28), dp(36)));
            } else if (noCover && !r.optString("t").isEmpty()) {
                // The page gave no cover for this item: its initial in a grey tile keeps the row aligned with the others.
                String t0 = r.optString("t");
                TextView tile = text(t0.substring(0, t0.offsetByCodePoints(0, 1)).toUpperCase(), 22, SUBDUED, true);
                tile.setGravity(Gravity.CENTER);
                tile.setBackground(round(CHIP, coverRadiusDp(href.startsWith("/artist/"), side)));
                row.addView(tile, new LinearLayout.LayoutParams(dp(side), dp(side)));
            } else row.addView(img, new LinearLayout.LayoutParams(dp(side), dp(side)));
            LinearLayout col = new LinearLayout(activity);
            col.setOrientation(LinearLayout.VERTICAL);
            final boolean nowRow = numbered && isNowRow(href, r.optString("t"));
            final TextView titleTv = text(r.optString("t"), 16, nowRow ? GREEN : TEXT, false);
            col.addView(titleTv);
            // The type comes from the real Spotify link (/artist/, /album/, /playlist/, /track/), not from the text.
            String kind = kindLabelOf(href);
            String sub = r.optString("s");
            // Spotify's own English type label ("Artist", "Song"…) would repeat the French kind.
            if (sub.matches("(?i)artist|song|album|playlist|single|ep|podcast|episode|profile|audiobook|show")) sub = "";
            sub = stripGluedType(sub);
            if (showKind) sub = subtitleWithKind(sub, kind);
            MiniGlyph eqView = null;
            if (numbered) { // album/playlist track: [equaliser] [E] artist, 13 sp, one ellipsized line
                boolean explicit = r.optBoolean("x"); // set by the reader when the page flags the row; absent = no tag
                if (!sub.isEmpty() || explicit || nowRow) {
                    LinearLayout subRow = new LinearLayout(activity);
                    subRow.setGravity(Gravity.CENTER_VERTICAL);
                    eqView = new MiniGlyph(activity, "eq", GREEN);
                    eqView.setVisibility(nowRow ? View.VISIBLE : View.GONE);
                    LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(dp(12), dp(12)); ep.rightMargin = dp(6);
                    subRow.addView(eqView, ep);
                    if (explicit) {
                        TextView ex = text("E", 10, 0xff000000, true);
                        ex.setGravity(Gravity.CENTER);
                        ex.setBackground(round(SUBDUED, 2));
                        ex.setContentDescription("Explicite");
                        LinearLayout.LayoutParams xp = new LinearLayout.LayoutParams(dp(16), dp(16)); xp.rightMargin = dp(6);
                        subRow.addView(ex, xp);
                    }
                    if (!sub.isEmpty()) subRow.addView(text(sub, 14, SUBDUED, false), new LinearLayout.LayoutParams(0, -2, 1f));
                    col.addView(subRow);
                }
            } else if (!sub.isEmpty()) col.addView(text(sub, 14, SUBDUED, false)); // an empty subtitle would still reserve a line and push the title above the cover's centre
            if (numbered) row.setTag(NOW_TAG, new Object[] { href, titleTv, eqView });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
            cp.leftMargin = dp(GUTTER);
            row.addView(col, cp);
            row.setClickable(true);
            final boolean playsHere = numbered && detailOpen;
            final String rowTitle = r.optString("t"), rowArtist = r.optString("s");
            final int rowIndex = r.optInt("r", 0); // aria-rowindex of a row read by TRACK_SCROLL_JS
            final boolean unavailable = r.optInt("u", 0) == 1; // local file / unavailable track: listed (the count matches Spotify's) but not playable here
            if (unavailable) row.setAlpha(0.45f);
            row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                if (unavailable) { toast("Titre indisponible ou fichier local : lecture impossible ici"); return; }
                if (playsHere) { // taps on the same row while it starts are one tap (each extra press of the row's play button would pause it again)
                    long nowMs = android.os.SystemClock.uptimeMillis();
                    if (href.equals(lastTapHref) && nowMs - lastTapAt < 700) return;
                    lastTapHref = href; lastTapAt = nowMs; buzz(v);
                }
                if (playsHere) { playCtxHref = detailHref; markTapped(href); showTapped(rowTitle, rowArtist, r.optString("i")); } // a row of this page starts it: the big button then shows Pause, the row turns green
                if (playsHere && rowIndex > 1 && !rowTitle.isEmpty()) {
                    final Runnable viaRow = new Runnable() { @Override public void run() { playRowAt(rowIndex, rowTitle, rowArtist, href, 0); } };
                    directSentHref = ""; // a new tap supersedes the previous send
                    final String listHref = detailHref; final boolean direct = directEligible(listHref, href, countHref(drawnItems, href));
                    if (direct) directPlay(href, listHref, viaRow); else viaRow.run(); // the click path is the fallback and the check
                    startTapWatch(href, rowIndex, rowTitle, rowArtist, listHref, direct);
                }
                else if (href.startsWith("/track/")) { playTrack(href, playsHere); if (playsHere) startTapWatch(href, 0, rowTitle, rowArtist, detailHref, false); }
                else if (href.isEmpty() && !rowTitle.isEmpty()) playRowByTitle(rowTitle, rowArtist);
                else openDetail(href);
            } });
            if (!unavailable) attachMenu(row, r.optString("t"), r.optString("s"), r.optString("i"), href);
            // Album and playlist tracks only (numbered): the text column has weight 1, so it ellipsizes before the button.
            ToolIcon dots = numbered && !unavailable ? dotsButton(r.optString("t"), r.optString("s"), r.optString("i"), href) : null;
            // A heart per track row (hidden until the engine has answered), before the dots.
            String hu = numbered ? trackUri(href) : null;
            if (hu != null) { ToolIcon hb = heartButton(hu); row.addView(hb, new LinearLayout.LayoutParams(dp(48), dp(48))); heartUris.add(hu); hearts.add(hb); }
            if (dots != null) row.addView(dots, new LinearLayout.LayoutParams(dp(48), dp(48)));
            pressFx(row);
            box.addView(row, new LinearLayout.LayoutParams(-1, -2));
            if (doStagger) stagger(row, i);
        }
    }

    // ---------------------------------------------------------------- Row hearts (liked state of the rows shown, only when the page exposes LibraryAPI)
    private final java.util.Map<String, Boolean> likedMap = new java.util.HashMap<String, Boolean>(); // uri -> liked, as Spotify last answered
    private final java.util.Map<String, List<ToolIcon>> heartViews = new java.util.HashMap<String, List<ToolIcon>>();
    private boolean heartBusy;
    private Boolean lastFavSeen;
    private int heartGen;

    /** "/track/ID?si=x" -> "spotify:track:ID"; null for any other link (no guess). */
    static String trackUri(String href) {
        if (href == null || !href.startsWith("/track/")) return null;
        String id = href.substring(7).split("[?#/]")[0];
        return id.isEmpty() ? null : "spotify:track:" + id;
    }
    /** The uris in order, without duplicates, split in lists of at most n. */
    static List<List<String>> chunk(List<String> uris, int n) {
        List<List<String>> out = new ArrayList<List<String>>();
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>(uris);
        List<String> cur = new ArrayList<String>();
        for (String u : seen) { if (cur.size() == n) { out.add(cur); cur = new ArrayList<String>(); } cur.add(u); }
        if (!cur.isEmpty()) out.add(cur);
        return out;
    }
    /** Records the engine's answer; an answer whose length differs from the question is ignored whole (never guess). */
    static boolean mergeLiked(java.util.Map<String, Boolean> m, List<String> uris, JSONArray ans) {
        if (ans == null || ans.length() != uris.size()) return false;
        for (int i = 0; i < uris.size(); i++) m.put(uris.get(i), ans.optBoolean(i));
        return true;
    }

    /** The page's own save heart (playlist/album): state from LibraryAPI.contains, toggled with LibraryAPI.add/remove like the rows' hearts.
     *  Removing asks first: for a playlist of the user's own it deletes it. Absent when the engine exposes no library API. */
    private ToolIcon pageSaveHeart(final String uri, final String title, final String page) {
        final ToolIcon h = new ToolIcon(activity, "heart");
        h.setTint(SUBDUED); h.setVisibility(View.GONE);
        h.setContentDescription("Enregistrer dans la biblioth\u00e8que");
        final Boolean[] saved = new Boolean[1];
        final Runnable paint = new Runnable() { @Override public void run() {
            if (saved[0] == null) return;
            h.setKind(saved[0] ? "heart_on" : "heart"); h.setTint(saved[0] ? GREEN : SUBDUED); h.setVisibility(View.VISIBLE);
            h.setContentDescription(saved[0] ? "Retirer de la biblioth\u00e8que" : "Enregistrer dans la biblioth\u00e8que");
        } };
        js(CAPS_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject caps = parse(v);
            if (caps == null || !(caps.optBoolean("libContains") && caps.optBoolean("libAdd") && caps.optBoolean("libRemove"))) return;
            engineOp("P.LibraryAPI.contains(" + JSONObject.quote(uri) + ")", new OpDone() { @Override public void done(boolean ok, JSONObject r) {
                JSONArray a = r == null ? null : r.optJSONArray("v");
                if (!ok || a == null || a.length() != 1 || !detailOpen || !page.equals(detailHref)) return;
                saved[0] = a.optBoolean(0); paint.run();
            } });
        } });
        h.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            if (saved[0] == null || heartBusy) return;
            buzz(v);
            final boolean was = saved[0];
            final Runnable go = new Runnable() { @Override public void run() {
                heartBusy = true;
                engineOp("P.LibraryAPI." + (was ? "remove" : "add") + "({uris:[" + JSONObject.quote(uri) + "]})", new OpDone() { @Override public void done(boolean ok, JSONObject r) {
                    heartBusy = false;
                    if (ok) { saved[0] = !was; paint.run(); libFetchedAt = 0; toast(was ? "Retir\u00e9 de la biblioth\u00e8que" : "Ajout\u00e9 \u00e0 la biblioth\u00e8que"); }
                    else toast("Spotify a refus\u00e9 : " + (r == null ? "" : r.optString("e")));
                } });
            } };
            if (was) confirm("Retirer de la biblioth\u00e8que", "\u00ab " + title + " \u00bb sera retir\u00e9 de votre biblioth\u00e8que Spotify.", "Retirer", go); else go.run();
        } });
        pressFx(h);
        return h;
    }

    private ToolIcon heartButton(final String uri) {
        final ToolIcon h = new ToolIcon(activity, "heart");
        h.setTint(SUBDUED);
        h.setVisibility(View.GONE);
        h.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            Boolean was = likedMap.get(uri);
            if (was == null || heartBusy) return;
            buzz(v);
            heartBusy = true;
            engineOp("P.LibraryAPI." + (was ? "remove" : "add") + "({uris:[" + JSONObject.quote(uri) + "]})", new OpDone() { @Override public void done(boolean ok, JSONObject r) {
                heartBusy = false;
                if (ok) { likedMap.put(uri, !was); paintHearts(uri); libFetchedAt = 0; dropLikedPage(); }
                else toast("Spotify a refus\u00e9 : " + (r == null ? "" : r.optString("e")));
            } });
        } });
        return h;
    }
    private void paintHearts(String uri) {
        List<ToolIcon> l = heartViews.get(uri);
        Boolean b = likedMap.get(uri);
        if (l == null || b == null) return;
        for (ToolIcon h : l) { h.setKind(b ? "heart_on" : "heart"); h.setTint(b ? GREEN : SUBDUED); h.setVisibility(View.VISIBLE);
            h.setContentDescription(b ? "Retirer des titres aim\u00e9s" : "J\u2019aime"); }
    }
    private void queryHearts(final List<String> uris, final List<ToolIcon> hs) { queryHearts(uris, hs, false); }
    /** append=true: rows added below the ones already shown; their hearts join the current set instead of replacing it. */
    private void queryHearts(final List<String> uris, final List<ToolIcon> hs, boolean append) {
        final int gen = append ? heartGen : ++heartGen;
        if (!append) heartViews.clear();
        for (int i = 0; i < uris.size(); i++) {
            List<ToolIcon> l = heartViews.get(uris.get(i));
            if (l == null) heartViews.put(uris.get(i), l = new ArrayList<ToolIcon>());
            l.add(hs.get(i));
        }
        js(CAPS_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject caps = parse(v);
            if (gen != heartGen || caps == null || !(caps.optBoolean("libContains") && caps.optBoolean("libAdd") && caps.optBoolean("libRemove"))) return; // no API: no hearts
            List<String> todo = new ArrayList<String>();
            for (String u : uris) if (likedMap.containsKey(u)) paintHearts(u); else todo.add(u);
            queryChunks(chunk(todo, 50), 0, gen);
        } });
    }
    private void queryChunks(final List<List<String>> chunks, final int i, final int gen) {
        if (i >= chunks.size() || gen != heartGen) return;
        final List<String> c = chunks.get(i);
        StringBuilder e = new StringBuilder("P.LibraryAPI.contains(");
        for (int k = 0; k < c.size(); k++) e.append(k > 0 ? "," : "").append(JSONObject.quote(c.get(k)));
        engineOp(e.append(")").toString(), new OpDone() { @Override public void done(boolean ok, JSONObject r) {
            if (ok && mergeLiked(likedMap, c, r.optJSONArray("v"))) for (String u : c) paintHearts(u);
            queryChunks(chunks, i + 1, gen);
        } });
    }

    // ---------------------------------------------------------------- Library (Spotify's own /collection page, read from the hidden WebView)
    private ToolIcon libLayoutToggle;
    /** The header button shows the other layout. It was set only when built and on its own tap, so after "Affichage par défaut" (or Réinitialiser)
     *  changed the layout it kept offering the wrong one (CI 49434582741 dumps: "Affichage en grille" with the grid setting chosen). */
    private void paintLayoutToggle() {
        if (libLayoutToggle == null) return;
        libLayoutToggle.setKind(libGrid ? "s_list" : "s_grid");
        libLayoutToggle.setContentDescription(libGrid ? "Affichage en liste" : "Affichage en grille");
    }
    private LinearLayout buildLibraryPane() {
        LinearLayout p = new LinearLayout(activity);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackgroundColor(BG);
        LinearLayout head = libraryHead = new LinearLayout(activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Biblioth\u00e8que", 22, TEXT, true);
        title.setPadding(0, dp(8), 0, dp(12));
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        final ToolIcon layoutToggle = libLayoutToggle = new ToolIcon(activity, libGrid ? "s_list" : "s_grid"); // libGrid is read from the prefs in build(), before the panes
        layoutToggle.setContentDescription(libGrid ? "Affichage en liste" : "Affichage en grille");
        layoutToggle.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            libGrid = !libGrid;
            settingsPrefs().edit().putString("lib_layout", libGrid ? "grid" : "list").apply();
            paintLayoutToggle();
            renderLibrary();
        } });
        head.addView(layoutToggle, new LinearLayout.LayoutParams(dp(48), dp(48)));
        ToolIcon refresh = new ToolIcon(activity, "s_refresh");
        refresh.setContentDescription("Actualiser");
        refresh.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            if (detailOpen && !detailHref.isEmpty()) openDetail(detailHref); else loadLibrary(true);
        } });
        head.addView(refresh, new LinearLayout.LayoutParams(dp(48), dp(48)));
        p.addView(head);
        detailBar = new LinearLayout(activity); // Spotify's collapsed top bar, an overlay on the root (added in the constructor of the panes): the list never resizes
        detailBar.setGravity(Gravity.CENTER_VERTICAL);
        detailBar.setBackgroundColor(0xff2a2a2a);
        detailBar.setVisibility(View.GONE);
        ToolIcon bb = new ToolIcon(activity, "s_back");
        bb.setContentDescription("Retour");
        bb.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { handleBack(); } });
        detailBar.addView(bb, new LinearLayout.LayoutParams(dp(48), dp(56)));
        detailBarTitle = text("", 16, TEXT, true);
        detailBarTitle.setSingleLine(true);
        detailBarTitle.setEllipsize(TextUtils.TruncateAt.END);
        detailBar.addView(detailBarTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        libraryChips = new LinearLayout(activity);
        libraryChips.setPadding(0, 0, 0, dp(12));
        String[][] chips = { { "Playlists", "/playlist/" }, { "Albums", "/album/" }, { "Artistes", "/artist/" } };
        for (final String[] c : chips) {
            TextView chip = text(c[0], 14, TEXT, false);
            chip.setTag(c[1]);
            chip.setContentDescription("Filtre " + c[0]);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(16), 0, dp(16), 0);
            chip.setClickable(true);
            chip.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                libFilter = toggleKind(libFilter, c[1]);
                settingsPrefs().edit().putString("lib_filter", libFilter).apply();
                renderLibrary();
            } });
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, dp(CHIP_TAP));
            cl.rightMargin = dp(8);
            libraryChips.addView(chip, cl);
        }
        p.addView(libraryChips);
        libraryTools = new LinearLayout(activity);
        libraryTools.setGravity(Gravity.CENTER_VERTICAL);
        libraryTools.setPadding(0, 0, 0, dp(12));
        final EditText find = new EditText(activity);
        find.setSingleLine(true);
        find.setHint("Rechercher dans votre bibliothèque");
        find.setContentDescription("Rechercher dans la bibliothèque");
        find.setHintTextColor(0xffa0a0a0);
        find.setTextColor(TEXT);
        find.setTextSize(14);
        find.setPadding(dp(12), 0, dp(12), 0);
        find.setBackground(round(CHIP, 6));
        find.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void afterTextChanged(android.text.Editable e) { libQuery = e.toString(); renderLibrary(); }
        });
        libraryTools.addView(find, new LinearLayout.LayoutParams(0, dp(48), 1f));
        sortChip = text("Tri : Récent", CHIP_SP, TEXT, false);
        sortChip.setGravity(Gravity.CENTER);
        sortChip.setPadding(dp(14), 0, dp(14), 0);
        sortChip.setBackground(pill(CHIP, CHIP_R));
        sortChip.setContentDescription("Trier la bibliothèque");
        sortChip.setClickable(true);
        sortChip.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            final String[] modes = { "recent", "alpha", "creator" };
            int cur = "alpha".equals(libSort) ? 1 : "creator".equals(libSort) ? 2 : 0;
            showChoiceSheet("Trier la bibliothèque", new String[] { "Récent", "Alphabétique", "Créateur" }, cur, new IntAction() { @Override public void run(int i) {
                libSort = modes[i];
                settingsPrefs().edit().putString("lib_sort", libSort).apply();
                renderLibrary();
            } });
        } });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, dp(CHIP_TAP));
        sl.leftMargin = dp(8);
        libraryTools.addView(sortChip, sl);
        newPlaylistChip = text("+ Playlist", CHIP_SP, TEXT, false);
        newPlaylistChip.setGravity(Gravity.CENTER);
        newPlaylistChip.setPadding(dp(14), 0, dp(14), 0);
        newPlaylistChip.setBackground(pill(CHIP, 16));
        newPlaylistChip.setContentDescription("Créer une playlist");
        newPlaylistChip.setVisibility(View.GONE); // shown only once the engine reports it can create playlists
        newPlaylistChip.setClickable(true);
        newPlaylistChip.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { createPlaylistDialog(); } });
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, dp(CHIP_TAP));
        nl.leftMargin = dp(8);
        libraryTools.addView(newPlaylistChip, nl);
        p.addView(libraryTools);
        styleChips();
        libraryStatus = text("", 14, SUBDUED, false);
        libraryStatus.setSingleLine(false);
        p.addView(libraryStatus);
        libraryRows = new LinearLayout(activity);
        libraryRows.setOrientation(LinearLayout.VERTICAL);
        libraryRows.setPadding(0, 0, 0, listClearance());
        ScrollView sc = new ScrollView(activity);
        sc.setVerticalScrollBarEnabled(false);
        sc.addView(libraryRows, new ScrollView.LayoutParams(-1, -2));
        libScroll = sc;
        sc.getViewTreeObserver().addOnScrollChangedListener(new android.view.ViewTreeObserver.OnScrollChangedListener() { @Override public void onScrollChanged() {
            float a = detailOpen && libraryPane.getVisibility() == View.VISIBLE ? Look.stickyAlpha(libScroll.getScrollY(), heroCoverDp(), activity.getResources().getDisplayMetrics().density) : 0f;
            if (a == detailBarAlpha) return; // stickyAlpha steps by 0.05: setAlpha only on a real change
            detailBarAlpha = a;
            boolean vis = a > 0f;
            if (vis != (detailBar.getVisibility() == View.VISIBLE)) detailBar.setVisibility(vis ? View.VISIBLE : View.GONE);
            if (vis) detailBar.setAlpha(a);
        } });
        libPull = new PullRefresh(activity, sc, GREEN, new Runnable() { @Override public void run() {
            if (detailOpen) libPull.done(); else loadLibrary(true); // a playlist or album page open in this pane is not the list
        } });
        p.addView(libPull, new LinearLayout.LayoutParams(-1, 0, 1f));
        return p;
    }

    /** Columns of the library grid for a screen width: about 170 dp per tile, from 2 (phone) to 5 (tablet). */
    /** Columns of the search tiles: from the width of the column they sit in (a tablet's content column is about 480 dp, not its 1000 dp screen), 2 to 4. */
    private int tileColumns(LinearLayout box) {
        float d = activity.getResources().getDisplayMetrics().density;
        int w = box.getWidth() > 0 ? box.getWidth() : searchResults.getWidth();
        int wdp = w > 0 ? Math.round(w / d) : Math.min((int) (activity.getResources().getDisplayMetrics().widthPixels / d), 480);
        return Math.max(2, Math.min(4, wdp / 170));
    }
    static int gridColumns(int widthDp) { return Math.max(2, Math.min(5, widthDp / 170)); }

    /** Grid tiles are built in batches (hundreds of tiles in one frame froze the list); a batch is whole lines. */
    static final int GRID_BATCH = 48;
    static int gridBatchEnd(int from, int n, int cols) { return Math.min(n, from + Math.max(1, GRID_BATCH / cols) * cols); }
    /** Side of a square tile: the width left after the side padding and the gutters, shared by the columns. */
    static int gridTileDp(int widthDp, int cols) { return (widthDp - 2 * SIDE_PAD - (cols - 1) * GUTTER) / cols; }
    /** The count line under the tools: nothing for an empty list (the empty message speaks then). */
    static String libraryCountLine(int n) { return n <= 0 ? "" : n + (n == 1 ? " \u00e9l\u00e9ment" : " \u00e9l\u00e9ments"); }

    private void renderGrid(final LinearLayout box, final JSONArray a) {
        clearBox(box);
        final int wdp = (int) (activity.getResources().getDisplayMetrics().widthPixels / activity.getResources().getDisplayMetrics().density);
        final int cols = gridColumns(wdp);
        final Integer prev = rowsGen.get(box);
        final int gen = prev == null ? 1 : prev + 1;
        rowsGen.put(box, gen);
        addGridTiles(box, a, 0, gridBatchEnd(0, a.length(), cols), cols, gridTileDp(wdp, cols));
        if (gridBatchEnd(0, a.length(), cols) < a.length()) scheduleGrid(box, a, gridBatchEnd(0, a.length(), cols), cols, gridTileDp(wdp, cols), gen);
    }

    private void scheduleGrid(final LinearLayout box, final JSONArray a, final int from, final int cols, final int tile, final int gen) {
        main.post(new Runnable() { @Override public void run() {
            Integer g = rowsGen.get(box);
            if (dead() || g == null || g != gen || box.getWindowToken() == null) return; // replaced, cleared or gone
            int to = gridBatchEnd(from, a.length(), cols);
            addGridTiles(box, a, from, to, cols, tile);
            if (to < a.length()) scheduleGrid(box, a, to, cols, tile, gen);
        } });
    }

    private void addGridTiles(LinearLayout box, JSONArray a, int from, int to, final int cols, final int tile) {
        LinearLayout line = null;
        for (int i = from; i < to; i++) {
            final JSONObject r = a.optJSONObject(i);
            if (r == null) continue;
            if (i % cols == 0) {
                line = new LinearLayout(activity);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.bottomMargin = dp(16);
                box.addView(line, lp);
            }
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            final boolean artist = r.optString("h").startsWith("/artist/");
            final ImageView art = new ImageView(activity);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setBackground(round(SURFACE, artist ? 200 : 4));
            clip(art, artist ? 200 : 4);
            final View pic = r.optString("i").startsWith("https://") ? art : initialTile(r.optString("t"), artist ? 200 : 4);
            card.addView(pic, new LinearLayout.LayoutParams(-1, dp(tile)));
            loadTitled(art, r.optString("i"), 180, r.optString("t"));
            TextView t = text(r.optString("t"), 14, TEXT, false);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
            tp.topMargin = dp(8);
            card.addView(t, tp);
            card.addView(text(r.optString("s"), 13, SUBDUED, false));
            card.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { openDetail(r.optString("h")); } });
            attachMenu(card, r.optString("t"), r.optString("s"), r.optString("i"), r.optString("h"));
            pressFx(card);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i % cols != cols - 1) cp.rightMargin = dp(GUTTER);
            line.addView(card, cp);
        }
        if (to >= a.length()) for (int pad = a.length() % cols; pad != 0 && pad < cols && line != null; pad++) line.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f)); // keeps the last row's tiles the width of the others
    }

    // A removed view that still runs an animation stays on screen until it ends: the pulsing skeleton rows never end,
    // so their animation is stopped before they are removed.
    /** Removed rows' pictures: a null tag makes a queued load skip its download (see load). */
    private static void untag(View v) {
        if (v instanceof ImageView) v.setTag(null);
        else if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) untag(g.getChildAt(i)); }
    }

    private static void clearBox(ViewGroup box) {
        for (int i = 0; i < box.getChildCount(); i++) { View c = box.getChildAt(i); c.clearAnimation(); untag(c); }
        box.removeAllViews();
    }

    // ---------------------------------------------------------------- context menu (long press on a card or a row)
    private FrameLayout sheetLayer;
    private LinearLayout sheetPanel;
    private View sheetScrim;
    private int navInset;

    private void buildSheet() {
        sheetLayer = new FrameLayout(activity);
        sheetLayer.setVisibility(View.GONE);
        sheetScrim = new View(activity);
        sheetScrim.setBackgroundColor(0x99000000);
        sheetScrim.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { hideSheet(); } });
        sheetScrim.setContentDescription("Fermer le menu"); // TalkBack found a clickable area with no name (CI dumps)
        sheetLayer.addView(sheetScrim, new FrameLayout.LayoutParams(-1, -1));
        sheetPanel = new LinearLayout(activity);
        sheetPanel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff242424); // the APK's bg_page_bottom_sheet_color
        float r = dp(SHEET_R);
        bg.setCornerRadii(new float[] { r, r, r, r, 0, 0, 0, 0 });
        sheetPanel.setBackground(bg);
        sheetPanel.setClickable(true);
        sheetPanel.setClipToPadding(false); // the grab handle sits 8 dp into the top padding: clipped (invisible on CI 49422290377 screenshots) without this
        final FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sheetLayer.addView(sheetPanel, sheetLp);
        sheetLayer.addOnLayoutChangeListener(new View.OnLayoutChangeListener() { // landscape / tablet: the sheet stays 640 dp wide, centred
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                int want = r > l ? Math.min(r - l, dp(640)) : -1;
                if (want > 0 && sheetLp.width != want) { sheetLp.width = want; sheetPanel.setLayoutParams(sheetLp); }
            }
        });
    }

    private boolean sheetShown() { return sheetLayer != null && sheetLayer.getVisibility() == View.VISIBLE; }

    private void hideSheet() {
        if (!sheetShown() || sheetClosing) return;
        sheetClosing = true;
        sheetPanel.animate().cancel();
        sheetScrim.animate().alpha(0f).setDuration(150).start();
        sheetPanel.animate().translationY(sheetPanel.getHeight()).setDuration(Look.SHEET_MS).withEndAction(new Runnable() {
            @Override public void run() { if (sheetClosing) sheetLayer.setVisibility(View.GONE); sheetClosing = false; }
        }).start();
    }

    /** Adds a menu row at its place in Spotify's order: rows arrive asynchronously, so each carries a rank and goes before the first higher-ranked row. */
    private void addRanked(View row, int rank) {
        int at = sheetPanel.getChildCount();
        for (int i = 0; i < sheetPanel.getChildCount(); i++) { Object g = sheetPanel.getChildAt(i).getTag(); if (g instanceof Integer && (Integer) g > rank) { at = i; break; } }
        row.setTag(rank);
        sheetPanel.addView(row, at);
    }
    private View sheetRow(String icon, final String label, final Runnable action) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(SHEET_ROW));
        ToolIcon ic = new ToolIcon(activity, "g_" + icon);
        ic.setScale(IconGeom.SHEET_SCALE); // 24 units = 24 dp in the 40 dp view, 2 dp stroke
        ic.setClickable(false);
        row.addView(ic, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView t = text(label, 16, TEXT, false);
        t.setPadding(dp(16), 0, 0, 0);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        row.setContentDescription(label);
        row.setClickable(true);
        row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v);
            action.run();
        } });
        pressFx(row);
        return row;
    }

    /** Long press on an item: its menu (open, play, copy the link, share). Only items with a real Spotify page get one. */
    private void attachMenu(View v, final String title, final String sub, final String cover, final String href) {
        rememberHint(href, title, sub, cover);
        if (shareLink(href).isEmpty()) return;
        v.setOnLongClickListener(new View.OnLongClickListener() { @Override public boolean onLongClick(View l) {
            buzz(l, android.view.HapticFeedbackConstants.LONG_PRESS);
            showSheet(title, sub, cover, href);
            return true;
        } });
    }

    /** Spotify's visible ⋯ button: the same sheet as the long press, for the same items (null when the item has none). */
    private ToolIcon dotsButton(final String title, final String sub, final String cover, final String href) {
        if (shareLink(href).isEmpty()) return null;
        ToolIcon d = new ToolIcon(activity, "dots");
        d.setTint(SUBDUED);
        d.setContentDescription("Plus d’options pour " + title);
        d.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v);
            showSheet(title, sub, cover, href);
        } });
        return d;
    }

    // ---------------------------------------------------------------- Library management, only through what the page really exposes
    // SpotiDuck's bridge captures Spotify's own web Platform (window.Melodix.Platform, the object that already drives shuffle and
    // repeat). Nothing is assumed about it: its functions are tested for presence first, an action is offered only when its
    // function exists, and the library state of an item is read from the engine (contains) before the toggle is shown.
    // Every call reports Spotify's own answer; a refusal or an error is shown as such, never as a success.
    private static final String CAPS_JS = "(function(){var P=window.Melodix&&window.Melodix.Platform;"
            + "function f(o,n){return !!o&&typeof o[n]==='function';}"
            + "function g(l){for(var i=0;i<l.length;i++){var p=l[i].split('.');if(f(P&&P[p[0]],p[1]))return l[i];}return '';}"
            + "return JSON.stringify({platform:!!P,libAdd:f(P&&P.LibraryAPI,'add'),libRemove:f(P&&P.LibraryAPI,'remove'),libContains:f(P&&P.LibraryAPI,'contains'),"
            + "plAdd:f(P&&P.PlaylistAPI,'add'),plCreate:f(P&&P.RootlistAPI,'createPlaylist'),queueAdd:f(P&&P.PlayerAPI,'addToQueue'),"
            + "queueGet:f(P&&P.PlayerAPI,'getQueue'),queueRemove:f(P&&P.PlayerAPI,'removeFromQueue'),queueReorder:f(P&&P.PlayerAPI,'reorderQueue'),"
            + "queueClear:f(P&&P.PlayerAPI,'clearQueue'),queueInsert:f(P&&P.PlayerAPI,'insertIntoQueue'),"
            // Playlist editing: the first candidate that exists, as Api.method (empty = absent). Argument shapes are not verifiable offline.
            + "plRemove:g(['PlaylistAPI.remove','PlaylistAPI.removeTracks']),plRename:g(['PlaylistAPI.rename','RootlistAPI.rename']),"
            + "plDesc:g(['PlaylistAPI.updateDescription','PlaylistAPI.setDescription']),plDelete:g(['RootlistAPI.removePlaylist','RootlistAPI.remove','LibraryAPI.remove'])});})()";

    /** Read-only probe, once per session: names (never values) of the function keys of Platform objects whose name or keys look playlist-related.
     *  Nothing is called. It tells the next iteration whether a playlist read function exists; no API reader is built on a guess. */
    // The probe also lists Connect, Jam (social sessions), lyrics and offline methods: what the engine really exposes, read on the phone (Diagnostic "Sonde API").
    private static final String PLAYLIST_API_PROBE_JS = "(function(){try{var P=window.Melodix&&window.Melodix.Platform;if(!P)return JSON.stringify({platform:false});"
            + "var re=/playlist|library|content|rootlist|metadata|connect|device|social|session|lyric|offline|download/i,out=[],seen=[];"
            + "function keys(o){var k=[],p=o,i=0;try{while(p&&p!==Object.prototype&&p!==Function.prototype&&i++<4){Object.getOwnPropertyNames(p).forEach(function(n){if(n!=='constructor'&&k.indexOf(n)<0)k.push(n);});p=Object.getPrototypeOf(p);}}catch(e){}return k;}"
            + "function walk(o,path,d){if(!o||(typeof o!=='object'&&typeof o!=='function')||seen.indexOf(o)>=0||out.length>=100)return;seen.push(o);var ks=keys(o);"
            + "if(d>0&&(re.test(path)||ks.some(function(k){return re.test(k);})))ks.forEach(function(k){var v;try{v=o[k];}catch(e){return;}if(typeof v==='function'&&out.length<100)out.push(path+'.'+k);});"
            + "if(d<2)ks.forEach(function(k){var v;try{v=o[k];}catch(e){return;}if(v&&typeof v==='object')walk(v,path+'.'+k,d+1);});}"
            + "walk(P,'P',0);return JSON.stringify({platform:true,n:out.length,fns:out});}catch(e){return JSON.stringify({err:String(e&&e.name)});}})()";
    private boolean apiProbed;

    private void probePlaylistApi() {
        if (apiProbed) return;
        apiProbed = true;
        try {
            js(PLAYLIST_API_PROBE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) { try {
                JSONObject o = parse(v);
                String line = o == null ? "réponse illisible" : o.toString();
                android.util.Log.i("MelodixNativeUi", "playlist-api probe " + redact(line));
                diag("Sonde API", o != null && o.optBoolean("platform") ? "ok" : "vide", o == null ? 0 : o.optInt("n"), "Platform (WebView), noms de fonctions seulement", "", line.length() > 3500 ? line.substring(0, 3500) : line, "");
            } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "playlist-api probe failed " + e.getClass().getSimpleName()); } } });
        } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "playlist-api probe not run " + e.getClass().getSimpleName()); }
    }

    private long detailReadT0;
    private TextView detailProgressTv;
    /** Muted line under the last row while the read is running and incomplete (real counts); empty otherwise. */
    static String progressNote(boolean reading, int n, int total) { return ""; } // no loading message is shown on a page: the list simply fills in

    /** One Diagnostic line per write (state en cours / ok / abandon): announced total, rows read, rows rendered, reader, elapsed ms since the read began, reason. */
    private void diagPlaylistRead(String href, String state, int total, int read, String reason) {
        if (href == null || !href.startsWith("/playlist/")) return;
        long ms = android.os.SystemClock.uptimeMillis() - detailReadT0;
        diag("Lecture playlist", state, read, "lecteur : défilement (scroll)", "", "annoncés " + total + " · lus " + read + " · affichés " + detailBuilt + " · lecteur scroll · à " + ms + " ms · état : " + reason, "");
        if (!"en cours".equals(state)) android.util.Log.i("MelodixNativeUi", "detail read summary announced=" + total + " read=" + read + " rendered=" + detailBuilt + " reader=scroll ms=" + ms + " state=" + reason);
    }

    /** engineOp's page side: runs the Platform expression (__E__) and leaves its answer or error in window.__melRes. */
    private static final String ENGINE_OP_JS = "(function(){window.__melRes=null;try{var P=window.Melodix.Platform;Promise.resolve(__E__).then(function(v){window.__melRes=JSON.stringify({ok:1,v:v===undefined?null:v});},"
            + "function(e){window.__melRes=JSON.stringify({ok:0,e:String(e&&e.message||e)});});}catch(e){window.__melRes=JSON.stringify({ok:0,e:String(e)});}return 'started';})()";

    interface OpDone { void done(boolean ok, JSONObject result); }
    private int opToken;

    /** Runs a Platform call in the page and waits (up to 8 s) for its promise: ok with the value, or the engine's own error. */
    /** Runs the submitted starters one at a time: window.__melRes is a single slot, so two overlapping ops would read each other's answer. */
    static final class OpQueue {
        private final java.util.ArrayDeque<Runnable> q = new java.util.ArrayDeque<Runnable>();
        private boolean busy;
        void submit(Runnable start) { q.add(start); pump(); }
        void finished() { busy = false; pump(); }
        private void pump() { if (busy || q.isEmpty()) return; busy = true; q.poll().run(); }
    }
    private final OpQueue opQueue = new OpQueue();

    private void engineOp(final String expr, final OpDone cb) {
        opQueue.submit(new Runnable() { @Override public void run() {
            engineOpNow(expr, new OpDone() { @Override public void done(boolean ok, JSONObject r) { try { cb.done(ok, r); } finally { opQueue.finished(); } } });
        } });
    }

    private void engineOpNow(final String expr, final OpDone cb) {
        final int tok = ++opToken;
        android.util.Log.i("MelodixNativeUi", "engineOp call " + expr);
        final OpDone raw = cb;
        final OpDone logged = new OpDone() { @Override public void done(boolean ok, JSONObject r) {
            android.util.Log.i("MelodixNativeUi", "engineOp result ok=" + ok + " " + (r == null ? "null" : r.toString()));
            raw.done(ok, r);
        } };
        js((expr.startsWith("/*page*/") ? ENGINE_OP_JS.replace("var P=window.Melodix.Platform;", "var P=null;") : ENGINE_OP_JS).replace("__E__", expr), null);
        pollOp(tok, 0, logged);
    }

    private void pollOp(final int tok, final int n, final OpDone cb) {
        if (dead()) return; // activity gone: no more work
        main.postDelayed(new Runnable() { @Override public void run() {
            js("window.__melRes", new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                JSONObject r = parse(v);
                if (r != null) { cb.done(r.optInt("ok") == 1, r); return; }
                if (n >= 32) { JSONObject t = new JSONObject(); try { t.put("e", "pas de réponse de Spotify"); } catch (Exception ignored) { } cb.done(false, t); return; }
                pollOp(tok, n + 1, cb);
            } });
        } }, 250);
    }

    /** Whether a history clear asks first: the `confirm_clear` pref (default on). */
    static boolean needsConfirm(boolean pref) { return pref; }
    private void confirmClear(String title, String message, Runnable action) {
        if (needsConfirm(pref("confirm_clear", true))) confirm(title, message, "Effacer", action); else action.run();
    }
    interface TextAction { void run(String s); }
    /** A playlist name, in the same dark card as confirm(): the field is a pill like the search fields; an empty name keeps the card open. */
    private void promptName(String title, String current, String okLabel, final TextAction action) {
        final android.app.Dialog d = new android.app.Dialog(activity);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(24), dp(16), dp(8));
        box.setBackground(round(0xff282828, 8));
        TextView t = text(title, 20, TEXT, true); box.addView(t);
        final EditText name = new EditText(activity);
        name.setSingleLine(true); name.setText(current); name.setSelection(current.length());
        name.setHint("Nom de la playlist"); name.setHintTextColor(0xffa0a0a0); name.setTextColor(TEXT); name.setTextSize(16);
        name.setPadding(dp(14), 0, dp(14), 0); name.setBackground(pill(CHIP, CHIP_R)); name.setContentDescription("Nom de la playlist");
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, dp(48)); np.topMargin = dp(16); np.bottomMargin = dp(16); np.rightMargin = dp(8);
        box.addView(name, np);
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView no = text("Annuler", 15, TEXT, true); no.setGravity(Gravity.CENTER); no.setPadding(dp(16), 0, dp(16), 0);
        no.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { d.dismiss(); } });
        TextView ok = text(okLabel, 15, GREEN, true); ok.setGravity(Gravity.CENTER); ok.setPadding(dp(16), 0, dp(16), 0);
        ok.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            String n = name.getText().toString().trim();
            if (n.isEmpty()) { toast("Donnez un nom à la playlist"); return; }
            d.dismiss(); action.run(n);
        } });
        pressFx(no); pressFx(ok);
        row.addView(no, new LinearLayout.LayoutParams(-2, dp(48)));
        row.addView(ok, new LinearLayout.LayoutParams(-2, dp(48)));
        box.addView(row, new LinearLayout.LayoutParams(-1, -2));
        d.setContentView(box);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            w.setLayout(Math.min(dp(400), (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.88f)), -2);
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        popIn(box); d.show(); name.requestFocus();
    }
    /** Confirmation in Melodix's own dark style (the system AlertDialog drew grey Holo boxes with teal uppercase buttons): #282828 card,
     *  8 dp corners, white title, grey message, "Annuler" and the destructive action as 48 dp text buttons. */
    private void confirm(String title, String message, String yes, final Runnable action) {
        final android.app.Dialog d = new android.app.Dialog(activity);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(24), dp(16), dp(8));
        box.setBackground(round(0xff282828, 8));
        TextView t = text(title, 20, TEXT, true); t.setSingleLine(false); t.setPadding(0, 0, dp(8), 0); box.addView(t);
        TextView m = text(message, 14, SUBDUED, false); m.setSingleLine(false); m.setPadding(0, dp(8), dp(8), dp(16)); box.addView(m);
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView no = text("Annuler", 15, TEXT, true); no.setGravity(Gravity.CENTER); no.setPadding(dp(16), 0, dp(16), 0);
        no.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { d.dismiss(); } });
        TextView ok = text(yes, 15, 0xffe8736b, true); ok.setGravity(Gravity.CENTER); ok.setPadding(dp(16), 0, dp(16), 0); // shortcut: every caller removes something; a non-destructive confirm needs a flag
        ok.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { d.dismiss(); action.run(); } });
        pressFx(no); pressFx(ok);
        row.addView(no, new LinearLayout.LayoutParams(-2, dp(48)));
        row.addView(ok, new LinearLayout.LayoutParams(-2, dp(48)));
        box.addView(row, new LinearLayout.LayoutParams(-1, -2));
        d.setContentView(box);
        android.view.Window w = d.getWindow();
        if (w != null) { w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0)); w.setLayout(Math.min(dp(400), (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.88f)), -2); }
        popIn(box); d.show();
    }

    /** An item with no https picture shows its initial on a grey tile, as the search rows do. */
    private TextView initialTile(String title, float radiusDp) {
        String t0 = title.trim();
        TextView tile = text(t0.isEmpty() ? "" : t0.substring(0, t0.offsetByCodePoints(0, 1)).toUpperCase(), 40, SUBDUED, true);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(round(CHIP, radiusDp));
        clip(tile, radiusDp);
        return tile;
    }

    /** 1 only when the open playlist page names an owner link equal to the signed-in user's own profile link; else nothing is offered. */
    private static final String OWNER_JS = "(function(){var o=document.querySelector('main [data-testid=\"playlist-page\"] a[href^=\"/user/\"],main a[href^=\"/user/\"]'),"
            + "u=document.querySelector('[data-testid=\"user-widget-link\"]');return (o&&u&&o.getAttribute('href').split('?')[0]===u.getAttribute('href').split('?')[0])?1:0;})()";

    /** Re-reads the open page from Spotify (no cached copy) so the screen shows its real state after an edit. */
    private void refreshDetail(String href) { detailCache.remove(href); openDetail(href); }

    /** Playlist editing rows: only on the open playlist page, only when the page names the user as its owner and the API exists. */
    private void addEditRows(final String title, final String href, final String kind, final JSONObject caps) {
        final String pl = detailHref == null ? "" : detailHref.split("\\?")[0];
        if (!detailOpen || !pl.startsWith("/playlist/") || signedOut()) return;
        final boolean header = "playlist".equals(kind) && href.split("\\?")[0].equals(pl);
        final boolean track = "titre".equals(kind);
        final String rm = caps.optString("plRemove"), rn = caps.optString("plRename"), del = caps.optString("plDelete");
        if (!(track && !rm.isEmpty()) && !(header && (!rn.isEmpty() || !del.isEmpty()))) return;
        js(OWNER_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (!"1".equals(v) || !sheetShown()) return;
            final String plUri = uriOf(pl), uri = uriOf(href);
            if (track && !rm.isEmpty()) addRanked(sheetRow("remove", "Supprimer de cette playlist", new Runnable() { @Override public void run() {
                hideSheet();
                confirm("Retirer de cette playlist", "« " + title + " » sera retiré de cette playlist.", "Retirer", new Runnable() { @Override public void run() {
                    toast("En cours…");
                    engineOp("P." + rm + "(" + JSONObject.quote(plUri) + ",[{uri:" + JSONObject.quote(uri) + "}])", new OpDone() { @Override public void done(boolean ok, JSONObject r) {
                        toast(ok ? "Retiré de la playlist" : "Spotify a refusé : " + r.optString("e"));
                        refreshDetail(pl);
                    } });
                } });
            } }), 20);
            if (header && !rn.isEmpty()) sheetPanel.addView(sheetRow("list", "Renommer la playlist", new Runnable() { @Override public void run() {
                hideSheet(); renamePlaylistDialog(rn, plUri, title, pl);
            } }));
            if (header && !del.isEmpty()) sheetPanel.addView(sheetRow("close", "Supprimer la playlist", new Runnable() { @Override public void run() {
                hideSheet();
                confirm("Supprimer la playlist", "« " + title + " » sera supprimée de votre bibliothèque Spotify.", "Supprimer", new Runnable() { @Override public void run() {
                    toast("Suppression…");
                    String arg = del.startsWith("LibraryAPI") ? "{uris:[" + JSONObject.quote(plUri) + "]}" : JSONObject.quote(plUri);
                    engineOp("P." + del + "(" + arg + ")", new OpDone() { @Override public void done(boolean ok, JSONObject r) {
                        if (!ok) { toast("Spotify a refusé : " + r.optString("e")); refreshDetail(pl); return; }
                        toast("Playlist supprimée"); libFetchedAt = 0; handleBack(); loadLibrary(true);
                    } });
                } });
            } }));
        } });
    }

    private void renamePlaylistDialog(final String api, final String plUri, String current, final String pl) {
        promptName("Renommer la playlist", current, "Renommer", new TextAction() { @Override public void run(final String n) {
                    toast("Renommage…");
                    engineOp("P." + api + "(" + JSONObject.quote(plUri) + "," + JSONObject.quote(n) + ")", new OpDone() { @Override public void done(boolean ok, JSONObject r) {
                        toast(ok ? "Playlist renommée" : "Spotify a refusé : " + r.optString("e"));
                        libFetchedAt = 0; refreshDetail(pl);
                    } });
                } });
    }

    /** Adds the management rows a given item really supports to its open menu. */
    private void addManageRows(final String title, final String href, final String kind) {
        final String uri = uriOf(href);
        if (uri.isEmpty()) return;
        js(CAPS_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            final JSONObject caps = parse(v);
            android.util.Log.i("MelodixNativeUi", "caps " + v);
            if (caps == null || !sheetShown()) return;
            if ("titre".equals(kind) && caps.optBoolean("queueAdd")) {
                addRanked(sheetRow("queue", "Ajouter à la file d'attente", new Runnable() { @Override public void run() {
                    hideSheet(); toast("Ajout à la file…");
                    engineOp("P.PlayerAPI.addToQueue([{uri:" + JSONObject.quote(uri) + "}])", new OpDone() { @Override public void done(boolean ok, JSONObject r) {
                        toast(ok ? "Ajouté à la file d\u2019attente" : "Spotify a refusé : " + r.optString("e"));
                    } });
                } }), 30);
                addRanked(sheetRow("queue", "Accéder à la file d'attente", new Runnable() { @Override public void run() { hideSheet(); openDetail("/queue"); } }), 40);
            }
            if ("titre".equals(kind) && caps.optBoolean("queueGet") && caps.optBoolean("queueInsert") && caps.optBoolean("queueAdd")) {
                addRanked(sheetRow("queue", "Lire ensuite", new Runnable() { @Override public void run() {
                    hideSheet(); toast("Ajout en tête de file…");
                    queueOp("next", uri, 0, "Sera lu ensuite");
                } }), 45);
            }
            if ("titre".equals(kind) && !signedOut()) addToPlaylistRow(title, sheetSubNow, sheetCoverNow, uri);
            if ("titre".equals(kind)) addTrackLinkRows(href);
            addEditRows(title, href, kind, caps);
            if (caps.optBoolean("libContains") && caps.optBoolean("libAdd") && caps.optBoolean("libRemove")) {
                engineOp("P.LibraryAPI.contains(" + JSONObject.quote(uri) + ")", new OpDone() { @Override public void done(boolean ok, JSONObject r) {
                    org.json.JSONArray a = r == null ? null : r.optJSONArray("v");
                    if (!ok || a == null || a.length() != 1 || !sheetShown()) return; // the engine did not answer: no toggle is shown
                    final boolean saved = a.optBoolean(0);
                    String what = "artiste".equals(kind) ? (saved ? "Ne plus suivre" : "Suivre")
                            : "titre".equals(kind) ? (saved ? "Retirer des titres aim\u00e9s" : "J\u2019aime")
                            : (saved ? "Retirer de la biblioth\u00e8que" : "Ajouter \u00e0 la biblioth\u00e8que");
                    addRanked(sheetRow("heart", what, new Runnable() { @Override public void run() {
                        hideSheet();
                        final Runnable go = new Runnable() { @Override public void run() {
                            toast("En cours…");
                            engineOp("P.LibraryAPI." + (saved ? "remove" : "add") + "({uris:[" + JSONObject.quote(uri) + "]})", new OpDone() { @Override public void done(boolean ok2, JSONObject r2) {
                                if (ok2) { toast(saved ? "Retiré" : "Ajouté"); libFetchedAt = 0; if ("titre".equals(kind)) { likedMap.put(uri, !saved); paintHearts(uri); dropLikedPage(); } if (libraryPane.getVisibility() == View.VISIBLE && !detailOpen) loadLibrary(true); }
                                else toast("Spotify a refusé : " + r2.optString("e"));
                            } });
                        } };
                        if (saved) confirm(what, "« " + title + " » sera retiré de votre bibliothèque Spotify.", "Retirer", go); else go.run();
                    } }), 70);
                } });
            }
        } });
    }

    /** The album and artist links of a track's row on the current Spotify page (none when the page has no such row). */
    private static final String TRACK_LINKS_JS = "(function(h){var a=document.querySelector('main a[href^=\"'+h+'\"]');if(!a)return JSON.stringify({});"
            + "var r=a.closest('[data-testid=tracklist-row]')||a.closest('[role=row]');if(!r)return JSON.stringify({});"
            + "function L(x){return {h:x.getAttribute('href').split('?')[0],t:(x.textContent||'').trim()};}"
            + "var al=r.querySelector('a[href^=\"/album/\"]'),ar=[].slice.call(r.querySelectorAll('a[href^=\"/artist/\"]')).map(L);"
            + "return JSON.stringify({album:al?L(al):null,artists:ar});})(__H__)";

    /** "Aller à l'album" / "Aller à l'artiste" for a track, only with the links its page row really has. */
    private void addTrackLinkRows(String href) {
        js(TRACK_LINKS_JS.replace("__H__", JSONObject.quote(href)), new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject r = parse(v);
            if (r == null || !sheetShown()) return;
            final JSONObject al = r.optJSONObject("album");
            if (al != null && !al.optString("h").isEmpty()) addRanked(sheetRow("album", "Accéder à l'album", new Runnable() { @Override public void run() {
                hideSheet(); openDetail(al.optString("h"));
            } }), 50);
            JSONArray ar = r.optJSONArray("artists");
            for (int i = 0; ar != null && i < Math.min(ar.length(), 3); i++) {
                final JSONObject a = ar.optJSONObject(i);
                if (a == null || a.optString("h").isEmpty()) continue;
                addRanked(sheetRow("user", "Accéder à l'artiste" + (ar.length() > 1 ? " : " + a.optString("t") : ""), new Runnable() { @Override public void run() {
                    hideSheet(); openDetail(a.optString("h"));
                } }), 60);
            }
        } });
    }

    /** "Ajouter à une playlist": the playlists of the user's library; Spotify says if one cannot take the track. */
    /** What the user is told after an add: the HTTP status of Spotify's answer, or why nothing was sent. */
    static String addResultText(String name, int st, boolean noToken) {
        if (noToken) return "Impossible d\u2019ajouter : ouvrez une page Spotify ou lancez un titre, puis r\u00e9essayez";
        if (st >= 200 && st < 300) return "Ajout\u00e9 \u00e0 " + name;
        if (st == 401) return "Session Spotify expir\u00e9e : lancez un titre, puis r\u00e9essayez";
        if (st == 403) return "Vous ne pouvez pas modifier \u00ab " + name + " \u00bb";
        if (st == 404) return "Playlist introuvable";
        if (st == 429) return "Trop de demandes : r\u00e9essayez dans un instant";
        return "Spotify a refus\u00e9 l\u2019ajout (HTTP " + st + ")";
    }
    static String playlistIdOf(String href) { String u = uriOf(href); return u.startsWith("spotify:playlist:") ? u.substring(17) : ""; }
    // ---------------------------------------------------------------- "Ajouter à la playlist": Spotify's panel (every playlist, Titres likés first, a circle per playlist)
    /** A circle at the right of a playlist: grey ring = the track is not in it, green disc with a check = it is; a faint ring while this is not known yet. */
    static final class AddDot extends View {
        int state; private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG); private final android.graphics.Path chk = new android.graphics.Path();
        AddDot(Context c) { super(c); }
        void set(int s) { boolean ch = s != state; state = s; invalidate(); if (ch && s == 1 && animations) { setScaleX(0.6f); setScaleY(0.6f); animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(new android.view.animation.OvershootInterpolator(2.5f)).start(); } }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float d = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f - 2f * d, cx = w / 2f, cy = h / 2f;
            if (state == 1) {
                p.setStyle(android.graphics.Paint.Style.FILL); p.setColor(GREEN); c.drawCircle(cx, cy, r, p);
                p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(2.2f * d); p.setColor(0xff000000); p.setStrokeCap(android.graphics.Paint.Cap.ROUND); p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                chk.reset(); chk.moveTo(cx - r * 0.42f, cy + r * 0.02f); chk.lineTo(cx - r * 0.1f, cy + r * 0.34f); chk.lineTo(cx + r * 0.46f, cy - r * 0.3f); c.drawPath(chk, p);
            } else {
                p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(2f * d); p.setColor(0xff8a8a8a); p.setAlpha(state == 0 ? 90 : 255); c.drawCircle(cx, cy, r, p);
            }
        }
    }
    private static final class AddItem { String href = "", name = "", sub = "", cover = ""; boolean liked, hidden, touched; int state; View row; AddDot dot; }
    private int memGen;
    /** What the sheet says after a change: success words depend on adding or removing. */
    static String memberResultText(String name, int st, boolean noToken, boolean added, boolean liked) {
        if (!noToken && st >= 200 && st < 300) return liked ? (added ? "Ajout\u00e9 aux titres lik\u00e9s" : "Retir\u00e9 des titres lik\u00e9s") : (added ? "Ajout\u00e9 \u00e0 " + name : "Retir\u00e9 de " + name);
        return addResultText(name, st, noToken);
    }
    /** Known from a saved copy of the list: 1 in it, 2 not in it (the copy is complete), 0 unknown. */
    static int cachedMembership(JSONObject saved, String trackHref) {
        if (saved == null) return 0;
        if (listHas(saved.optJSONArray("items"), trackHref, "")) return 1;
        return saved.optBoolean("complete") ? 2 : 0;
    }
    /** The saved liked-songs copy holds the song: by link, or (its rows come without track links) by title and first artist. */
    static boolean likedCopyHas(JSONObject saved, String trackHref, String title, String sub) {
        if (saved == null) return false;
        JSONArray a = saved.optJSONArray("items");
        if (listHas(a, trackHref, "")) return true;
        String art = sub == null ? "" : sub.split("\\s*[,\u00b7\u2022]\\s*")[0].trim().toLowerCase();
        for (int i = 0; a != null && title != null && !title.isEmpty() && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && title.equalsIgnoreCase(o.optString("t")) && (art.isEmpty() || o.optString("s").toLowerCase().contains(art))) return true;
        }
        return false;
    }
    private void showAddPanel(final String title, final String sub, final String cover, final String trackUri) {
        final long t0 = android.os.SystemClock.uptimeMillis();
        final String trackHref = "/track/" + trackUri.substring(trackUri.lastIndexOf(':') + 1);
        final int gen = ++memGen;
        clearBox(sheetPanel);
        sheetPanel.addView(sheetHandle());
        sheetPanel.setPadding(dp(16), dp(16), dp(16), dp(8) + navInset);
        TextView h = text("Ajouter \u00e0 la playlist", 18, TEXT, true);
        h.setPadding(0, 0, 0, dp(10));
        sheetPanel.addView(h);
        LinearLayout head = new LinearLayout(activity); head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView art = new ImageView(activity); art.setScaleType(ImageView.ScaleType.CENTER_CROP); art.setBackground(round(SURFACE, 4)); clip(art, 4); loadTitled(art, cover, 48, title);
        head.addView(art, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout hc = new LinearLayout(activity); hc.setOrientation(LinearLayout.VERTICAL); hc.setPadding(dp(12), 0, 0, 0);
        TextView ht = text(title, 16, TEXT, true); ht.setSingleLine(true); ht.setEllipsize(android.text.TextUtils.TruncateAt.END); hc.addView(ht);
        if (sub != null && !sub.isEmpty()) { TextView hs = text(sub, 14, SUBDUED, false); hs.setSingleLine(true); hc.addView(hs); }
        head.addView(hc, new LinearLayout.LayoutParams(0, -2, 1f));
        sheetPanel.addView(head, new LinearLayout.LayoutParams(-1, -2));
        final EditText find = new EditText(activity);
        find.setSingleLine(true); find.setHint("Rechercher une playlist"); find.setHintTextColor(SUBDUED); find.setTextColor(TEXT); find.setTextSize(15);
        find.setBackground(round(CHIP, 6)); find.setPadding(dp(14), 0, dp(14), 0);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, dp(44)); fp.topMargin = dp(14); fp.bottomMargin = dp(6);
        sheetPanel.addView(find, fp);
        final LinearLayout rows = new LinearLayout(activity); rows.setOrientation(LinearLayout.VERTICAL);
        android.widget.ScrollView sv = new android.widget.ScrollView(activity) { @Override protected void onMeasure(int w, int hh) {
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec((int) (activity.getResources().getDisplayMetrics().heightPixels * 0.55f), View.MeasureSpec.AT_MOST)); } };
        sv.addView(rows);
        sheetPanel.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        final java.util.List<AddItem> items = new java.util.ArrayList<AddItem>();
        AddItem lk = new AddItem(); lk.liked = true; lk.href = "/collection/tracks"; lk.name = "Titres lik\u00e9s"; lk.sub = "Playlist"; Boolean lkm = likedMap.get(trackUri); lk.state = lkm == null ? (likedCopyHas(detailCache.get("/collection/tracks"), trackHref, title, sub) ? 1 : 0) : (lkm ? 1 : 0); items.add(lk);
        JSONArray pls = filterLibraryItems(libItems, "/playlist/");
        for (int i = 0; i < pls.length(); i++) {
            JSONObject o = pls.optJSONObject(i); if (o == null || playlistIdOf(o.optString("h")).isEmpty()) continue;
            AddItem it = new AddItem(); it.href = o.optString("h"); it.name = o.optString("t"); it.sub = stripGluedType(o.optString("s")); it.cover = o.optString("i"); it.state = cachedMembership(detailCache.get(it.href), trackHref); items.add(it);
        }
        for (final AddItem it : items) {
            LinearLayout row = new LinearLayout(activity); row.setGravity(Gravity.CENTER_VERTICAL); row.setMinimumHeight(dp(64)); row.setClickable(true); row.setContentDescription("Ajouter \u00e0 " + it.name);
            if (it.liked) {
                TextView tile = text("\u2665", 22, 0xffffffff, true); tile.setGravity(Gravity.CENTER);
                tile.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { 0xff450af5, 0xffc4efd9 })); clip(tile, 4);
                row.addView(tile, new LinearLayout.LayoutParams(dp(48), dp(48)));
            } else {
                ImageView im = new ImageView(activity); im.setScaleType(ImageView.ScaleType.CENTER_CROP); im.setBackground(round(SURFACE, 4)); clip(im, 4); loadTitled(im, it.cover, 48, it.name);
                row.addView(im, new LinearLayout.LayoutParams(dp(48), dp(48)));
            }
            LinearLayout c = new LinearLayout(activity); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dp(12), 0, dp(8), 0);
            TextView nt = text(it.name, 16, TEXT, false); nt.setSingleLine(true); nt.setEllipsize(android.text.TextUtils.TruncateAt.END); c.addView(nt);
            if (!it.sub.isEmpty()) { TextView st = text(it.sub, 13, SUBDUED, false); st.setSingleLine(true); st.setEllipsize(android.text.TextUtils.TruncateAt.END); c.addView(st); }
            row.addView(c, new LinearLayout.LayoutParams(0, -2, 1f));
            it.dot = new AddDot(activity); it.dot.set(it.state);
            row.addView(it.dot, new LinearLayout.LayoutParams(dp(28), dp(28)));
            it.row = row;
            row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); toggleMember(it, trackUri); } });
            pressFx(row);
            rows.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        if (items.size() == 1 && (libItems == null)) { TextView nb = text("Ouvrez la biblioth\u00e8que une fois pour lister vos playlists", 14, SUBDUED, false); nb.setPadding(0, dp(12), 0, dp(12)); rows.addView(nb); }
        find.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable e) { String q = e.toString().trim().toLowerCase(); for (AddItem it : items) it.row.setVisibility(it.hidden || (!q.isEmpty() && !it.name.toLowerCase().contains(q)) ? View.GONE : View.VISIBLE); }
        });
        presentSheet();
        riseRows(rows, 0);
        panel("sheet", t0);
        // the state of the other playlists: asked to Spotify's Web API with the page's token, shown as each answer comes
        StringBuilder ids = new StringBuilder("[");
        for (AddItem it : items) if (!it.liked) { if (ids.length() > 1) ids.append(','); ids.append(JSONObject.quote(playlistIdOf(it.href))); }
        ids.append(']');
        String firstArtist = sub == null ? "" : sub.split("\\s*[,\u00b7\u2022]\\s*")[0].trim();
        try { js("window.__mlMemQ=" + new JSONObject().put("n", title).put("s", firstArtist).toString(), null); } catch (Exception e) { }
        js(NET_PLMEM_JS.replace("__I__", ids.toString()).replace("__T__", JSONObject.quote(trackUri)), null);
        pollMem(gen, items, System.currentTimeMillis());
    }
    private void pollMem(final int gen, final java.util.List<AddItem> items, final long t0) {
        main.postDelayed(new Runnable() { @Override public void run() {
            if (dead() || gen != memGen || !sheetShown()) return;
            js("JSON.stringify(window.__mlMem||null)", new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                if (gen != memGen) return;
                JSONObject m = parse(v);
                if (m == null) { if (System.currentTimeMillis() - t0 < 4000) pollMem(gen, items, t0); return; }
                if (m.optInt("absent") == 1) { directLast = "panneau d\u2019ajout : aucun jeton vu (l\u2019\u00e9tat des playlists reste inconnu)"; diagPlayCmd(); return; }
                String me = m.optString("me"); JSONObject res = m.optJSONObject("res");
                for (AddItem it : items) {
                    if (it.touched) continue;
                    if (it.liked) { if (m.has("likes")) { it.state = m.optBoolean("likes") ? 1 : 2; it.dot.set(it.state); } continue; }
                    JSONObject r = res == null ? null : res.optJSONObject(playlistIdOf(it.href));
                    if (r == null || (r.optString("e").isEmpty() && !r.optBoolean("done"))) continue;
                    if (!r.optString("e").isEmpty()) continue; // not readable (private to someone else, removed): left unknown
                    if (!me.isEmpty() && !r.optString("o").isEmpty() && !r.optString("o").equals(me) && !r.optBoolean("c")) { it.hidden = true; it.row.setVisibility(View.GONE); continue; } // not editable by the user: Spotify does not list it either
                    it.state = r.optBoolean("has") ? 1 : (r.optBoolean("partial") ? 0 : 2); it.dot.set(it.state);
                }
                if (!m.optBoolean("done") && System.currentTimeMillis() - t0 < 60000) pollMem(gen, items, t0);
                else { directLast = "panneau d\u2019ajout : " + (res == null ? 0 : res.length()) + " playlists lues"; diagPlayCmd(); }
            } });
        } }, 500);
    }
    private void toggleMember(final AddItem it, final String trackUri) {
        final boolean toAdd = it.state != 1; final int old = it.state;
        it.touched = true; it.state = toAdd ? 1 : 2; it.dot.set(it.state);
        final String expr = it.liked ? NET_LIKE_JS.replace("__T__", JSONObject.quote(trackUri)).replace("__O__", String.valueOf(toAdd))
                : (toAdd ? NET_ADD_JS : NET_RM_JS).replace("__P__", JSONObject.quote(playlistIdOf(it.href))).replace("__T__", JSONObject.quote(trackUri));
        pagePlay(expr, new OpDone() { @Override public void done(boolean ok, JSONObject r) {
            JSONObject v = ok && r != null ? r.optJSONObject("v") : null;
            int st = v == null ? 0 : v.optInt("st"); boolean noToken = v != null && v.optInt("absent") > 0;
            boolean success = v != null && !noToken && st >= 200 && st < 300;
            directLast = (toAdd ? "ajout" : "retrait") + " (" + (it.liked ? "titres lik\u00e9s" : "playlist") + ") : " + (v == null ? "\u00e9chec" : noToken ? "aucun jeton vu" : "HTTP " + st); diagPlayCmd();
            if (!success) { it.state = old; it.dot.set(old); toast(v == null ? "Spotify n\u2019a pas r\u00e9pondu : r\u00e9essayez" : addResultText(it.name, st, noToken)); return; }
            toast(memberResultText(it.name, st, false, toAdd, it.liked));
            if (it.liked) dropLikedPage(); else forgetList(it.href);
        } });
    }

    private void addToPlaylistRow(final String title, final String sub, final String cover, final String trackUri) {
        addRanked(sheetRow("add", "Ajouter \u00e0 la playlist", new Runnable() { @Override public void run() { showAddPanel(title, sub, cover, trackUri); } }), 10);
    }

    /** The saved copy of a list that just changed: the next opening reads it again. */
    private void forgetList(String href) { detailCache.remove(href); detailFull.remove(href); saveDetails(href); }
    private String sheetSubNow = "", sheetCoverNow = "";
    private void showSheet(final String title, String sub, String cover, final String href) {
        sheetSubNow = sub; sheetCoverNow = cover; // the add-to-playlist panel shows the same song header
        final long t0 = android.os.SystemClock.uptimeMillis();
        final String kind = kindOf(href);
        final String link = shareLink(href);
        clearBox(sheetPanel);
        sheetPanel.addView(sheetHandle());
        sheetPanel.setPadding(dp(16), dp(16), dp(16), dp(8) + navInset);
        LinearLayout head = new LinearLayout(activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView art = new ImageView(activity);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackground(round(SURFACE, 4));
        clip(art, "artiste".equals(kind) ? 24 : 4);
        loadTitled(art, cover, 48, title); // 48 dp cover as in the real track menu
        head.addView(art, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), 0, 0, 0);
        col.addView(text(title, 16, TEXT, true));
        String subline = (sub == null || sub.isEmpty()) ? kind : sub;
        if (!subline.isEmpty()) col.addView(text(subline, 14, SUBDUED, false));
        head.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        sheetPanel.addView(head, new LinearLayout.LayoutParams(-1, -2));
        View divider = new View(activity);
        divider.setBackgroundColor(0x33ffffff);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, dp(1));
        dl.topMargin = dp(12); dl.bottomMargin = dp(4);
        sheetPanel.addView(divider, dl);
        final boolean isTrack = "titre".equals(kind); // a track's menu follows the real app: Partager first, no "Ouvrir"/"Lire"
        if (!isTrack) sheetPanel.addView(sheetRow("open", "Ouvrir", new Runnable() { @Override public void run() {
            hideSheet();
            openDetail(href);
        } }));
        if ("album".equals(kind) || "playlist".equals(kind) || "artiste".equals(kind)) {
            sheetPanel.addView(sheetRow("play", "Lire", new Runnable() { @Override public void run() {
                hideSheet();
                if ("titre".equals(kind)) playTrack(href, false); else { playAfterRenderHref = href; openDetail(href); }
            } }));
        }
        addRanked(sheetRow("link", "Copier le lien", new Runnable() { @Override public void run() {
            hideSheet();
            android.content.ClipboardManager cm = (android.content.ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText(title, link));
            android.widget.Toast.makeText(activity, "Lien copi\u00e9", android.widget.Toast.LENGTH_SHORT).show();
        } }), 95);
        addRanked(sheetRow("share", "Partager", new Runnable() { @Override public void run() {
            hideSheet();
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link).putExtra(Intent.EXTRA_SUBJECT, title);
            activity.startActivity(Intent.createChooser(send, "Partager"));
        } }), isTrack ? 0 : 90);
        if (sleepRowPending) {
            sleepRowPending = false;
            sheetPanel.addView(sheetRow("history", sleep.active() ? "Minuteur de veille (" + sleep.label(android.os.SystemClock.elapsedRealtime()) + ")" : "Minuteur de veille", new Runnable() { @Override public void run() { showSleepSheet(); } }));
        }
        addManageRows(title, href, kind);
        sheetPanel.animate().cancel();
        sheetScrim.animate().cancel();
        sheetClosing = false; // a sheet reopened while the last one slides out is not hidden by that exit
        sheetLayer.setVisibility(View.VISIBLE);
        sheetScrim.setAlpha(0f);
        sheetScrim.animate().alpha(1f).setDuration(150).start();
        sheetPanel.setTranslationY(dp(400));
        sheetPanel.animate().translationY(0f).setDuration(Look.SHEET_MS).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        riseRows(sheetPanel, 1);
        panel("sheet", t0);
    }

    // ---------------------------------------------------------------- playing a track from a list
    private int playToken;
    private String playAfterRenderHref; // the page a "Lire" asked for before it was read: only that page plays when it renders
    /** Spotify's track list renders only the rows on screen. Each call keeps the rows on screen (by aria-rowindex), scrolls the list
     *  on by most of a screen, and says whether it reached the end. Nothing is invented: every row comes from the page. */
    static final String TRACK_SCROLL_JS = "(function(){var w=window;var EP=''/*P*/;function K(p){var m=/\\/(playlist|album|artist|show)\\/([A-Za-z0-9]+)/.exec(p);return m?m[1]+m[2]:p.replace(/^\\/intl-[A-Za-z-]+(?=\\/)/,'').replace(/\\/+$/,'')}if(EP&&K(location.pathname)!==K(EP))return null;function IN(r){var m=document.querySelector('main');return(!m||m.contains(r))&&!r.closest('nav,aside,[role=navigation],[data-testid=left-sidebar],#Desktop_LeftSidebar_Id')}function TR(){var a=[].slice.call(document.querySelectorAll('[data-testid=tracklist-row]'));var b=[].slice.call(document.querySelectorAll('[role=row][aria-rowindex]')).filter(function(r){return +r.getAttribute('aria-rowindex')>1&&!r.querySelector('[role=columnheader]')&&!/^(Disque|Disc|CD)\\s*\\d+$/i.test((r.innerText||'').trim())});var c=[].slice.call(document.querySelectorAll('[role=grid] [role=row],[role=treegrid] [role=row]')).filter(function(r){return !r.querySelector('[role=columnheader]')&&!/^(Disque|Disc|CD)\\s*\\d+$/i.test((r.innerText||'').trim())});var m=b.length>a.length?b:a;var best=c.length>m.length?c:m;w.__mlKind=best===c?'grid-row':best===b?'row+rowindex':'testid';return best.filter(IN);}"
            + "var rows=TR();"
            + "var sc=null;if(rows.length){var el=rows[0].parentElement;while(el&&el!==document.body){if(el.scrollHeight>el.clientHeight+20&&/(auto|scroll)/.test(getComputedStyle(el).overflowY)){sc=el;break;}el=el.parentElement;}}"
            + "if(!sc)sc=document.scrollingElement||document.documentElement;"
            + "if(w.__mlPath!==location.pathname||!w.__mlStarted){w.__mlPrevSig=w.__mlSig||'';w.__mlStale=0;w.__mlPath=location.pathname;w.__mlStarted=1;w.__mlOrder=[];w.__mlMap={};w.__mlObj={};w.__mlSteps=0;w.__mlResets=0;w.__mlStepF=0.8;w.__mlRewind=0;sc.scrollTop=0;}w.__mlSteps=(w.__mlSteps||0)+1;"
            + "rows=TR();"
            // a page just opened still shows the previous playlist's rows for a moment (the address changes first): rows that are the previous page's first rows are not this page's, for up to 30 steps (~12 s: the liked songs page is slow to swap)
            + "var SG=rows.slice(0,3).map(function(r){return (r.innerText||'').split('\\n')[0].trim()}).join('|');"
            + "if(w.__mlPrevSig&&SG===w.__mlPrevSig&&(w.__mlStale=(w.__mlStale||0)+1)<=30){w.__mlOrder=[];w.__mlMap={};w.__mlObj={};return null;}"
            + "if(SG!==w.__mlPrevSig)w.__mlPrevSig='';w.__mlSig=SG;"
            + "var alt0=document.scrollingElement||document.documentElement;for(var i=0;i<rows.length;i++){var ri=rows[i].getAttribute('aria-rowindex'),dg=0;var L=(rows[i].innerText||'').split('\\n').map(function(x){return x.trim()}).filter(function(x){if(!x||x==='E'||/^\\d+:\\d\\d$/.test(x))return false;if(/^\\d+$/.test(x)){if(ri&&dg++>0)return true;return false;}return true;});"
            + "if(!L.length)continue;var t=L[0],u=L[1]||'';var D=(rows[i].innerText||'').split('\\n').map(function(x){return x.trim()}).filter(function(x){return /^\\d+:\\d\\d$/.test(x)})[0]||'';var key=ri?'r'+ri:t+'|'+u+'|'+D;if(!ri){var rh=Math.max(20,rows[i].offsetHeight||56),py=rows[i].getBoundingClientRect().top+sc.scrollTop-(sc===alt0?0:sc.getBoundingClientRect().top);key+='@'+Math.round(py/rh);}"
            + "var sig=t+'|'+u;if(ri&&w.__mlMap[key]&&w.__mlMap[key]!==1&&w.__mlMap[key]!==sig&&(w.__mlResets||0)<3){w.__mlResets=(w.__mlResets||0)+1;w.__mlOrder=[];w.__mlMap={};w.__mlObj={};w.__mlRewind=1;break;}"
            + "if(!w.__mlMap[key]){var img=rows[i].querySelector('img'),lk=rows[i].querySelector('a[href^=\"/track/\"]');w.__mlMap[key]=ri?sig:1;w.__mlObj=w.__mlObj||{};w.__mlObj[key]=w.__mlOrder[w.__mlOrder.push({h:lk?lk.getAttribute('href').split('?')[0]:'',k:w.__mlOrder.length,r:ri?+ri:0,y:ri?0:Math.round(py),t:t,s:u,i:img?img.src:''})-1];}else{var o=w.__mlObj&&w.__mlObj[key];if(o){if(!o.i){var im2=rows[i].querySelector('img');if(im2&&im2.src)o.i=im2.src;}if(!o.h){var l2=rows[i].querySelector('a[href^=\"/track/\"]');if(l2)o.h=l2.getAttribute('href').split('?')[0];}}}}"
            + "var alt=document.scrollingElement||document.documentElement;function AB(e){return e.scrollTop+e.clientHeight>=e.scrollHeight-4}"
            + "var before=sc.scrollTop;if(w.__mlRewind){w.__mlRewind=0;sc.scrollTop=0;if(alt!==sc)alt.scrollTop=0;}else sc.scrollTop=before+Math.max(120,Math.floor(sc.clientHeight*(w.__mlStepF||0.8)));"
            + "var moved=sc.scrollTop!==before;if(!moved&&alt!==sc&&!AB(alt)){alt.scrollTop+=Math.max(120,Math.floor(alt.clientHeight*(w.__mlStepF||0.8)));moved=true;}"
            + "var bottom=AB(sc)&&(sc===alt||AB(alt));"
            // the announced count is read only inside the playlist header (the first h1's block, before any track row), never from the sidebar or a row
            + "var tot=0,h1=document.querySelector('main h1'),hr=h1;while(hr&&hr.parentElement&&hr.parentElement!==document.body&&!hr.parentElement.querySelector('[data-testid=tracklist-row],[role=row]')&&hr.parentElement.tagName!=='MAIN')hr=hr.parentElement;"
            + "if(hr){var hs=[].slice.call(hr.querySelectorAll('span,div,p,h2'));hs.push(hr);var bl=1e9;for(var j=0;j<hs.length;j++){var e=hs[j],tx=(e.textContent||'').replace(/\\s+/g,' ').trim();if(tx.length>120||tx.length>=bl||!IN(e))continue;"
            + "var m=/(?:^|[^\\d])(\\d[\\d\\s.,\\u202f\\u00a0]*)\\s*(titres?|songs?|morceaux|canciones|canci\\u00f3n|titel|lieder|tracks?|brani|nummers?)\\b/i.exec(tx);if(m){var v=parseInt(m[1].replace(/\\D/g,''),10)||0;if(v){tot=v;bl=tx.length;}}}}"
            // (the shortest text naming a count wins: the meta line such as 51 titres, 2 h 24 min, never a description that mentions 50 titres)
            + "if(!tot){var g=document.querySelector('[role=grid][aria-rowcount]');if(g)tot=Math.max(0,(parseInt(g.getAttribute('aria-rowcount'),10)||0)-1);}var anyH=w.__mlOrder.some(function(o){return o.h});w.__mlOrder.forEach(function(o){o.u=anyH&&!o.h?1:0});var allR=w.__mlOrder.length>0&&w.__mlOrder.every(function(o){return o.r>0});if(allR)w.__mlOrder.sort(function(a,b){return a.r-b.r});else if(w.__mlOrder.length&&w.__mlOrder.every(function(o){return !o.r}))w.__mlOrder.sort(function(a,b){return a.y-b.y||a.k-b.k});var rs=w.__mlOrder.map(function(o){return o.r}).filter(function(x){return x>0}),miss=[];if(rs.length&&rs.length===w.__mlOrder.length){var lo=Math.min.apply(null,rs),hi=Math.max.apply(null,rs),hs2={};rs.forEach(function(x){hs2[x]=1});for(var q=Math.min(2,lo);q<=hi&&miss.length<60;q++)if(!hs2[q])miss.push(q);}var lz=!!document.querySelector('main [data-testid*=sentinel],main [data-testid*=load-more],main [data-testid*=loading]');return JSON.stringify({n:w.__mlOrder.length,total:tot,bottom:bottom,moved:moved,items:w.__mlOrder.map(function(o){return{h:o.h,k:o.k,r:o.r,t:o.t,s:o.s,i:o.i,u:o.u}}),rowsOn:rows.length,miss:miss,rlo:rs.length?Math.min.apply(null,rs):0,rhi:rs.length?Math.max.apply(null,rs):0,steps:w.__mlSteps,resets:w.__mlResets||0,lz:lz,vis:document.visibilityState,kind:w.__mlKind||'',sc:(sc.tagName||'')+'.'+String(sc.className||'').slice(0,40),st:Math.round(sc.scrollTop),sh:sc.scrollHeight,ch:sc.clientHeight});})()";

    private static final String ROW_PLAY_JS = "(function(h){var a=document.querySelector('main a[href^=\"'+h+'\"]');if(!a)return 'norow';"
            + "var r=a.closest('[data-testid=tracklist-row]')||a.closest('[role=row]');if(!r)return 'norow';"
            + "r.dispatchEvent(new MouseEvent('dblclick',{bubbles:true,cancelable:true,view:window}));return 'ok';})(__H__)";
    private static final String TRACK_PAGE_PLAY_JS = "(function(h){if(location.pathname!==h)return 'wrongpage';"
            + "var b=document.querySelector('main [data-testid=play-button]')||document.querySelector('[data-testid=play-button]');if(b){if(/^(Pause|Mettre en pause)/i.test(b.getAttribute('aria-label')||''))return 'ok';b.click();return 'ok';}return 'no-play-button';})(__H__)";

    /** Tapping a track plays it through Spotify's own page (same engine as every play button); the list stays on screen. */
    /** Scrolls a playlist's track list and shows its rows as they appear, until the end of the list (or a bounded number of steps). */
    /** Set when a read ended with fewer titles than the page announces: renderDetail then says so instead of showing a silent partial list. */
    private String detailGap = "", detailGapHref = ""; private int detailTotalSeen;
    static String gapNote(int n, int total) { return total > 0 && n < total ? "Liste incompl\u00e8te : " + n + " titres lus sur " + total + " annonc\u00e9s par Spotify" : ""; }

    private int detailPass; // repair passes already run for the list being read

    /** Rows read but not complete: an aria-rowindex gap, or fewer titles than announced. At most 3 repair passes. */
    static boolean needsRepair(JSONObject c, int pass) {
        JSONArray miss = c.optJSONArray("miss");
        return pass < 3 && ((miss != null && miss.length() > 0) || (c.optInt("total", 0) > 0 && c.optInt("n", 0) < c.optInt("total", 0)));
    }
    /** Each repair pass rewinds to the top and scrolls in smaller steps, so a window skipped by a fast scroll is rendered. */
    static double repairStep(int pass) { return pass <= 0 ? 0.8 : pass == 1 ? 0.5 : pass == 2 ? 0.3 : pass == 3 ? 0.15 : 0.5; }
    static final int GIVE_UP_IDLE = 140; // steps (~400 ms) without a new title before an incomplete read is abandoned: ~56 s
    /** What a read does after a step: 0 keep going, 1 repair (rewind and scroll again: also a nudge for a slow lazy chunk), 2 over and complete, 3 over and abandoned.
     *  With an announced total not reached, the read keeps trying until GIVE_UP_IDLE steps passed since the LAST new title. */
    static int readStep(boolean bottom, int still, int idle, int n, int total, boolean miss, int pass) {
        boolean inc = total > 0 && n < total;
        if (inc && idle >= GIVE_UP_IDLE) return 3;
        boolean atEnd = bottom && still >= 3 && idle >= (total > 0 ? 6 : 60) && !inc;
        boolean stuck = (still >= 15 && total > 0 && !inc && idle >= 6) || (!inc && idle >= 120);
        boolean settledShort = bottom && still >= 3 && idle >= 10 && inc;
        if ((atEnd || stuck || settledShort) && ((miss && pass < 3) || inc)) return 1;
        return atEnd ? 2 : stuck ? 3 : 0;
    }
    /** One compact line for the Diagnostic record (copyable): announced total, rows read, row index range and gaps, steps, scroll, lazy marker, row kind. */
    static String trackReadReport(JSONObject c, int pass) {
        StringBuilder b = new StringBuilder();
        b.append("annoncés ").append(c.optInt("total", 0)).append(" · lus ").append(c.optInt("n", 0));
        JSONArray miss = c.optJSONArray("miss");
        b.append(" · rowindex ").append(c.optInt("rlo", 0)).append("-").append(c.optInt("rhi", 0)).append(" manquants ");
        if (miss == null || miss.length() == 0) b.append("aucun"); else { for (int i = 0; i < miss.length(); i++) b.append(i > 0 ? "," : "").append(miss.optInt(i)); }
        b.append(" · pas ").append(c.optInt("steps", 0)).append(" · passes de réparation ").append(pass).append(" · tris détectés ").append(c.optInt("resets", 0));
        b.append(" · défilement ").append(c.optInt("st")).append("/").append(c.optInt("sh")).append(" (affiché ").append(c.optInt("ch")).append(")");
        b.append(" · chargement paresseux ").append(c.optBoolean("lz") ? "oui" : "non").append(" · lignes ").append(c.optString("kind", "?")).append(" · conteneur ").append(c.optString("sc")).append(" · page ").append(c.optString("vis", "?")); // "hidden" would support the GONE-WebView stall hypothesis
        return b.toString();
    }

    static String scrollReader(String href) { return TRACK_SCROLL_JS.replace("''/*P*/", JSONObject.quote(noLocale(href == null ? "" : href).split("[?#]")[0])); }
    /** The page's own list when the scroll read cannot reach the end of Spotify's virtualised list: the engine's Platform.PlaylistAPI.getContents(uri,
     *  {offset, limit}) (the call Spotify's web player itself makes). The reply is reduced page-side to names, links, covers and durations; its shape
     *  is read defensively (a field may be named differently) and nothing is used unless it holds more rows than the scroll read found. */
    /** The page's own playlist request (url, headers with its token, body with its persisted query) is kept when the web player makes it (hook installed before a playlist opens);
     *  it is replayed with this playlist's uri, offset and limit 100. Nothing is guessed: no request seen, nothing replayed. Rows are read defensively from any track object in the reply. */
    static final String NET_HOOK_JS = "(function(){var w=window;if(w.__mlNet)return 'on';if(w.location&&w.location.host&&w.location.host!=='open.spotify.com')return 'skip';if(typeof w.fetch!=='function')return 'nofetch';var f=w.fetch;var NET={f:f,reqs:{}};Object.defineProperty(w,'__mlNet',{value:NET,enumerable:false,configurable:true});"
            + "function Sh(o,d){if(o===null)return 'null';if(Array.isArray(o))return '['+(o.length?Sh(o[0],d+1):'')+']';if(typeof o==='object'){if(d>6)return '{}';return '{'+Object.keys(o).map(function(k){return (/^[a-z_][a-z0-9_]{0,40}$/i.test(k)?k:'key')+':'+Sh(o[k],d+1)}).join(',')+'}';}"
            + "if(typeof o==='string'){var m=/^spotify:([a-z_]+)/.exec(o);if(m)return 'uri('+m[1]+')';if(/^context:\\/\\//.test(o))return 'ctxurl';return /^[a-z_.\\-]{1,24}$/.test(o)?JSON.stringify(o):'str';}if(typeof o==='number')return Math.abs(o)<100000?String(o):'num';return String(o);}"
            + "function Hs(g){var h={};if(g){if(Array.isArray(g))g.forEach(function(p){h[p[0]]=p[1]});else if(typeof g.forEach==='function')g.forEach(function(v,k){h[k]=v});else for(var q in g)h[q]=g[q];}return h;}"
            + "function Hd(h,k){for(var q in h)if(q.toLowerCase()===k)return h[q];return '';}"
            + "w.fetch=function(a,o){try{var url=typeof a==='string'?a:(a&&a.url)||'';var body=o&&typeof o.body==='string'?o.body:'';"
            + "var hs=o&&o.headers?Hs(o.headers):null;"
            + "if(hs&&/spotify\\.com/.test(url)){var au=Hd(hs,'authorization');if(au)NET.auth={a:au,c:Hd(hs,'client-token'),t:Date.now()};}"
            + "if(hs&&/\\/connect-state\\/v1\\/player\\/command\\/from\\//.test(url))NET.cmd={url:url,method:o.method||'POST',headers:hs,t:Date.now()};"
            + "var mo=body?/\"operationName\"\\s*:\\s*\"(search[A-Za-z]*)\"/.exec(body):null,gq=null;"
            + "if(!mo&&hs&&/pathfinder/.test(url)&&(!o.method||o.method==='GET')){var gm=/[?&]operationName=(search[A-Za-z]*)/.exec(url);if(gm){mo=gm;gq=1}}"
            + "if(mo&&hs){NET.srch=NET.srch||{};NET.srch[mo[1]]={url:url,method:gq?'GET':(o.method||'POST'),headers:hs,body:body,t:Date.now()};NET.sshape=NET.sshape||{};try{NET.sshape[mo[1]]=gq?'GET':Sh(JSON.parse(body),0)}catch(e){}}"
            + "if(body&&/\"endpoint\"\\s*:\\s*\"play\"/.test(body)&&/\"context\"/.test(body)){"
            + "NET.play={url:url,method:o.method||'POST',headers:hs||{},body:body,t:Date.now()};"
            + "try{var pj=JSON.parse(body).command||{};if(pj.options&&pj.options.license)NET.lic=pj.options.license;if(pj.play_origin&&pj.play_origin.feature_version)NET.fv=pj.play_origin.feature_version;}catch(e){}"
            + "try{var pu=new URL(url,location.href);NET.shape=pu.host+pu.pathname.replace(/[A-Za-z0-9_\\-]{16,}/g,'*')+' '+Sh(JSON.parse(body),0);}catch(e){NET.shape='illisible';}}"
            + "if(body&&/\"offset\"/.test(body)){var kind=/spotify:playlist:/.test(body)?'pl':(/\"operationName\":\"[^\"]*(Library|Collection|Liked|SavedTrack)/i.test(body)&&!/spotify:(album|artist|show)/.test(body)?'lk':'');"
            + "if(kind)NET.reqs[kind]={url:url,method:o.method||'POST',headers:hs||{},body:body};if(/^\\/collection/.test(location.pathname)){NET.byPath=NET.byPath||{};NET.byPath[location.pathname]={url:url,method:o.method||'POST',headers:hs||{},body:body,t:Date.now(),op:(/\"operationName\"\\s*:\\s*\"([^\"]+)\"/.exec(body)||[])[1]||''};}}}catch(e){}"
            + "return f.apply(this,arguments);};return 'on';})()";
    /** Replays the web player's own last play command (kept in the page only, never logged) with this context, this track and the current shuffle/repeat; reports the HTTP status only. */
    static final String NET_PLAY_JS = "(function(C,T,SH,RP){var N=window.__mlNet,r=N&&N.play;"
            + "if(!r&&N&&N.cmd&&Date.now()-N.cmd.t<6*3600000){r={url:N.cmd.url,method:N.cmd.method,headers:N.cmd.headers,t:N.cmd.t,synth:1,body:JSON.stringify({command:{context:{},play_origin:{feature_identifier:'playlist',feature_version:N.fv||'web-player',referrer_identifier:'your_library'},options:{license:N.lic||'on-demand',skip_to:{},player_options_override:{}},logging_params:{command_id:''},endpoint:'play'}})};}"
            + "if(!r)return Promise.resolve({absent:1});"
            + "if(Date.now()-(r.t||0)>6*3600000){N.play=null;return Promise.resolve({absent:5});}"
            + "var m=/\\/from\\/([^\\/]+)\\/to\\/([^\\/?]+)/.exec(r.url);if(m&&m[1]!==m[2])return Promise.resolve({absent:4});"
            + "var b;try{b=JSON.parse(r.body)}catch(e){return Promise.resolve({absent:2})}"
            + "var c=b&&b.command;if(!c||typeof c!=='object'||c.endpoint!=='play')return Promise.resolve({absent:3});"
            + "c.context={uri:C,url:'context://'+C,metadata:{}};"
            + "var ty=/^spotify:([a-z]+):/.exec(C);if(c.play_origin&&ty)c.play_origin.feature_identifier=/:collection$/.test(C)?'collection':ty[1];"
            + "var op=c.options=c.options||{};delete op.seek_to;delete op.initially_paused;op.skip_to={track_uri:T};"
            + "var po=op.player_options_override=op.player_options_override||{};po.shuffling_context=!!SH;po.repeating_context=RP===1;po.repeating_track=RP===2;"
            + "if(c.logging_params&&typeof c.logging_params==='object'&&('command_id' in c.logging_params)){var x='';for(var i=0;i<32;i++)x+='0123456789abcdef'[Math.floor(Math.random()*16)];c.logging_params.command_id=x;}"
            + "var h={},k;for(k in r.headers)h[k]=r.headers[k];"
            + "if(N.auth&&N.auth.t>=(r.t||0)){for(k in h){var lk=k.toLowerCase();if(lk==='authorization'||(lk==='client-token'&&N.auth.c))delete h[k];}h.authorization=N.auth.a;if(N.auth.c)h['client-token']=N.auth.c;}"
            + "return N.f.call(window,r.url,{method:r.method,headers:h,body:JSON.stringify(b),credentials:'include'}).then(function(y){if(y.status===401||y.status===403){N.play=null;N.cmd=null;}return {st:y.status,ok:y.ok,synth:r.synth?1:0}});})(__C__,__T__,__S__,__R__)";
    /** A player setting (shuffle / repeat) sent as the web player's own command endpoint ("set_shuffling_context" ...) on the URL and headers of its captured play command. The body shape is NOT observed on a device: it is tried only when the page has no shuffle/repeat button, and its HTTP status decides. */
    static final String NET_CMD_JS = "(function(E,V){var N=window.__mlNet,r=N&&(N.play||N.cmd);if(!r)return Promise.resolve({absent:1});if(Date.now()-(r.t||0)>6*3600000)return Promise.resolve({absent:5});"
            + "var m=/\\/from\\/([^\\/]+)\\/to\\/([^\\/?]+)/.exec(r.url);if(m&&m[1]!==m[2])return Promise.resolve({absent:4});"
            + "var x='';for(var i=0;i<32;i++)x+='0123456789abcdef'[Math.floor(Math.random()*16)];"
            + "var h={},k;for(k in r.headers)h[k]=r.headers[k];"
            + "if(N.auth&&N.auth.t>=(r.t||0)){for(k in h){var lk=k.toLowerCase();if(lk==='authorization'||(lk==='client-token'&&N.auth.c))delete h[k];}h.authorization=N.auth.a;if(N.auth.c)h['client-token']=N.auth.c;}"
            + "var b={command:{value:V,endpoint:E,logging_params:{command_id:x}}};"
            + "return N.f.call(window,r.url,{method:r.method,headers:h,body:JSON.stringify(b),credentials:'include'}).then(function(y){if(y.status===401||y.status===403){if(N.play)N.play=null;N.cmd=null;}return {st:y.status,ok:y.ok}});})(__E__,__V__)";
    /** Adds a track to one of the user's playlists with Spotify's public Web API (POST /v1/playlists/{id}/tracks) and the token the web page itself was seen to use. Nothing but the HTTP status comes back. */
    static final String NET_ADD_JS = "(function(P,T){var N=window.__mlNet;if(!N||!N.auth)return Promise.resolve({absent:1});"
            + "return N.f.call(window,'https://api.spotify.com/v1/playlists/'+encodeURIComponent(P)+'/tracks',{method:'POST',headers:{authorization:N.auth.a,'content-type':'application/json'},body:JSON.stringify({uris:[T]}),credentials:'omit'}).then(function(y){return {st:y.status,ok:y.ok}})})(__P__,__T__)";
    /** Removes a track from a playlist (DELETE /v1/playlists/{id}/tracks): every copy of it in that playlist. */
    static final String NET_RM_JS = "(function(P,T){var N=window.__mlNet;if(!N||!N.auth)return Promise.resolve({absent:1});"
            + "return N.f.call(window,'https://api.spotify.com/v1/playlists/'+encodeURIComponent(P)+'/tracks',{method:'DELETE',headers:{authorization:N.auth.a,'content-type':'application/json'},body:JSON.stringify({tracks:[{uri:T}]}),credentials:'omit'}).then(function(y){return {st:y.status,ok:y.ok}})})(__P__,__T__)";
    /** Saves / unsaves a track in the liked songs (PUT or DELETE /v1/me/tracks). */
    static final String NET_LIKE_JS = "(function(T,ON){var N=window.__mlNet;if(!N||!N.auth)return Promise.resolve({absent:1});"
            + "return N.f.call(window,'https://api.spotify.com/v1/me/tracks?ids='+encodeURIComponent(T.split(':')[2]),{method:ON?'PUT':'DELETE',headers:{authorization:N.auth.a},credentials:'omit'}).then(function(y){return {st:y.status,ok:y.ok}})})(__T__,__O__)";
    /** Starts reading, for each playlist id, who owns it and whether the track is in it (the first 1000 tracks), plus the liked state: results appear in window.__mlMem as they arrive. */
    static final String NET_PLMEM_JS = "(function(IDS,T){var N=window.__mlNet;var M=window.__mlMem={done:false,res:{}};var A=N&&N.auth,Q=N&&N.reqs&&N.reqs.pl;if(!A&&!Q){M.absent=1;M.done=true;return 'noauth';}"
            + "var h=A?{authorization:A.a}:null,tid=T.split(':')[2];"
            + "function J(u){return N.f.call(window,u,{headers:h,credentials:'omit'}).then(function(y){if(!y.ok)throw new Error('HTTP '+y.status);return y.json()})}"
            + "function has(o,d){if(!o||typeof o!=='object'||d>14)return false;if(o.uri===T)return true;if(Array.isArray(o)){for(var i=0;i<o.length;i++)if(has(o[i],d+1))return true;return false}for(var k in o)if(has(o[k],d+1))return true;return false}"
            + "var QQ=window.__mlMemQ||{},QN=String(QQ.n||'').toLowerCase(),QS=String(QQ.s||'').toLowerCase();"
            + "function hasL(o,d){if(!o||typeof o!=='object'||d>14)return false;if(o.uri===T)return true;if(typeof o.uri==='string'&&o.uri.indexOf('spotify:track:')===0&&typeof o.name==='string'&&QN&&o.name.toLowerCase()===QN){var ar=((o.artists&&o.artists.items)||o.artists||[]).map(function(a){return String(a&&(a.name||a.profile&&a.profile.name)||'').toLowerCase()}).join(' ');if(QS&&ar&&ar.indexOf(QS)>=0)return true}if(Array.isArray(o)){for(var i=0;i<o.length;i++)if(hasL(o[i],d+1))return true;return false}for(var k in o)if(hasL(o[k],d+1))return true;return false}"
            + "function cnt(o,d){if(!o||typeof o!=='object'||d>14)return 0;if(typeof o.uri==='string'&&o.uri.indexOf('spotify:track:')===0&&o.name)return 1;var n=0;if(Array.isArray(o)){for(var i=0;i<o.length;i++)n+=cnt(o[i],d+1);return n}for(var k in o)n+=cnt(o[k],d+1);return n}"
            + "var b=null;if(Q){try{b=JSON.parse(Q.body)}catch(e){Q=null}}"
            + "function viaPage(id,r){var off=0,k=0;function P(){var c=JSON.parse(JSON.stringify(b));c.variables=c.variables||{};c.variables.uri='spotify:playlist:'+id;c.variables.offset=off;c.variables.limit=100;"
            + "return N.f.call(window,Q.url,{method:Q.method,headers:Q.headers,body:JSON.stringify(c),credentials:'include'}).then(function(x){if(!x.ok)throw new Error('HTTP '+x.status);return x.json()}).then(function(j){if(has(j,0)){r.has=true;r.done=true;return}var n=cnt(j,0);if(!n){r.done=true;return}off+=n;if(++k>30){r.partial=true;r.done=true;return}return P()})}return P()}"
            + "function viaApi(id,r){return J('https://api.spotify.com/v1/playlists/'+encodeURIComponent(id)+'?fields=owner(id),collaborative,tracks(items(track(uri)),total,next)').then(function(p){r.o=p.owner&&p.owner.id;r.c=!!p.collaborative;var nx=null;"
            + "function scan(pg){if(has(pg&&pg.items,0))r.has=true;return pg&&pg.next}"
            + "nx=scan(p.tracks);var k=0;function more(){if(!nx||r.has){r.done=true;return}if(++k>9){r.partial=true;r.done=true;return}return J(nx).then(function(pg){nx=scan(pg);return more()})}return more()})}"
            + "function pl(id){var r={has:false};M.res[id]=r;var first=Q?viaPage:viaApi,second=Q&&A?viaApi:null;"
            + "return first(id,r).catch(function(e){if(!second)throw e;r.has=false;delete r.partial;return second(id,r)}).catch(function(e){r.e=String(e.message);r.done=true})}"
            + "function likedPage(){var R=(N.byPath&&N.byPath['/collection/tracks'])||(N.reqs&&N.reqs.lk);if(!R)return Promise.resolve();var bb;try{bb=JSON.parse(R.body)}catch(e){return Promise.resolve()}var off=0,k=0;"
            + "function P(){var c=JSON.parse(JSON.stringify(bb));c.variables=c.variables||{};c.variables.offset=off;c.variables.limit=100;"
            + "return N.f.call(window,R.url,{method:R.method,headers:R.headers,body:JSON.stringify(c),credentials:'include'}).then(function(x){if(!x.ok)throw new Error('HTTP '+x.status);return x.json()}).then(function(j){if(hasL(j,0)){M.likes=true;return}var n=cnt(j,0);if(!n){M.likes=false;return}off+=n;if(++k>100)return;return P()})}return P().catch(function(){})}"
            + "var a1=A?J('https://api.spotify.com/v1/me').then(function(m){M.me=m.id}).catch(function(e){M.meE=String(e.message)}):Promise.resolve();"
            + "var a2=(A?J('https://api.spotify.com/v1/me/tracks/contains?ids='+encodeURIComponent(tid)).then(function(a){M.likes=!!a[0]}).catch(function(){}):Promise.resolve()).then(function(){if(M.likes===undefined)return likedPage()});"
            + "var i=0;function worker(){if(i>=IDS.length)return Promise.resolve();return pl(IDS[i++]).then(worker)}"
            + "Promise.all([a1,a2]).then(function(){var w=[];for(var k=0;k<4;k++)w.push(worker());return Promise.all(w)}).then(function(){M.done=true},function(){M.done=true});return 'started'})(__I__,__T__)";
    /** The web page's own search request (persisted query, kept by the hook when its search box fired it) replayed with this text: the typed results of Spotify's server, in its own order, top result first. Also used for the suggestion operation when the page was seen to send one. Only HTTP status and the entities come back. */
    static final String NET_SEARCH_JS = "(function(K,Q,L){var N=window.__mlNet,S=N&&N.srch;if(!S)return Promise.resolve({absent:1});"
            + "var ops=Object.keys(S),op='',i;"
            + "if(K==='sugg')op=ops.filter(function(k){return /suggest|autocomplete|quick/i.test(k)})[0]||ops.filter(function(k){return /top|desktop/i.test(k)})[0]||ops[0]||'';"
            + "else op=S.searchDesktop?'searchDesktop':(ops.filter(function(k){return !/suggest|autocomplete|quick/i.test(k)&&/desktop|top|all|main/i.test(k)})[0]||ops.filter(function(k){return !/suggest|autocomplete|quick/i.test(k)})[0]||'');"
            + "var r=op&&S[op];if(!r)return Promise.resolve({absent:1});"
            + "if(Date.now()-r.t>6*3600000){delete S[op];return Promise.resolve({absent:5});}"
            + "var url=r.url,body=null,v,sugg=K==='sugg';"
            + "try{if(r.method==='GET'){var u=new URL(r.url,location.href);v=JSON.parse(u.searchParams.get('variables')||'{}');}else{body=JSON.parse(r.body);v=body.variables=body.variables||{};}}catch(e){return Promise.resolve({absent:2});}"
            + "var hit=false;['searchTerm','query','q','term'].forEach(function(k){if(k in v){v[k]=Q;hit=true}});if(!hit)v.searchTerm=Q;"
            + "if('offset' in v)v.offset=0;if(L&&'limit' in v)v.limit=L;"
            + "if(sugg&&!/suggest|autocomplete|quick/i.test(op)){if('isPrefix' in v)v.isPrefix=true;if('limit' in v)v.limit=8;if('numberOfTopResults' in v)v.numberOfTopResults=8;}"
            + "var h={},k;for(k in r.headers)h[k]=r.headers[k];"
            + "if(N.auth&&N.auth.t>=(r.t||0)){for(k in h){var lk=k.toLowerCase();if(lk==='authorization'||(lk==='client-token'&&N.auth.c))delete h[k];}h.authorization=N.auth.a;if(N.auth.c)h['client-token']=N.auth.c;}"
            + "var SEC={tracksV2:'track',tracks:'track',artists:'artist',albumsV2:'album',albums:'album',playlists:'playlist',podcasts:'show',shows:'show',episodes:'episode',users:'user',genres:'genre',audiobooks:'audiobook',topResultsV2:'top',topResults:'top',topResultsV1:'top'};"
            + "function un(o){var d=0;while(o&&typeof o==='object'&&!o.uri&&d++<4&&(o.data||o.item||o.itemV2))o=o.data||o.item||o.itemV2;return o}"
            + "function nm(o){return o?(o.name||(o.profile&&o.profile.name)||o.displayName||''):''}"
            + "function names(a){a=a&&(a.items||a);return Array.isArray(a)?a.map(function(x){x=un(x)||x;return nm(x)}).filter(Boolean).join(', '):''}"
            + "function U(o,d){if(!o||d>5)return '';if(typeof o==='string')return /^https?:/.test(o)?o:'';if(Array.isArray(o)){for(var i=0;i<o.length;i++){var u=U(o[i],d+1);if(u)return u}return ''}if(typeof o==='object'){if(typeof o.url==='string')return o.url;for(var q in o){var u2=U(o[q],d+1);if(u2)return u2}}return ''}"
            + "function im(o){var q=[o.coverArt,o.albumOfTrack&&o.albumOfTrack.coverArt,o.visuals&&o.visuals.avatarImage,o.images,o.image,o.avatar,o.avatarImage,o.icon,o.picture];for(var i=0;i<q.length;i++){var u=U(q[i],0);if(u)return u}return ''}"
            + "function en(o){o=un(o);if(!o||typeof o!=='object'||typeof o.uri!=='string')return null;var m=/^spotify:(track|artist|album|playlist|show|episode|user|audiobook|genre):([A-Za-z0-9_\\-.]+)/.exec(o.uri);if(!m)return null;var t=nm(o);if(!t)return null;var s='';"
            + "if(m[1]==='track'||m[1]==='album')s=names(o.artists);else if(m[1]==='playlist')s=nm(un(o.ownerV2)||o.ownerV2)||nm(o.owner);else if(m[1]==='show')s=nm(o.publisher);else if(m[1]==='episode')s=nm(un(o.podcastV2)||o.podcastV2)||nm(o.podcast);"
            + "return {y:m[1],id:m[2],t:t,s:s,i:im(o),x:!!(o.contentRating&&o.contentRating.label==='EXPLICIT')}}"
            + "function EX(j){var out=[];(function walk(o,key,d){if(!o||typeof o!=='object'||d>9)return;var sec=SEC[key];if(sec&&!Array.isArray(o)){var arr=[].concat(o.items||[],o.itemsV2||[],o.featured||[]);var it=arr.map(en).filter(Boolean);if(it.length){out.push({k:sec,items:it});return}}"
            + "if(Array.isArray(o)){for(var i=0;i<o.length;i++)walk(o[i],key,d+1);return}for(var q in o)walk(o[q],q,d+1)})(j,'',0);return out}"
            + "function Sh(o,d){if(o===null)return 'null';if(Array.isArray(o))return '['+(o.length&&d<8?Sh(o[0],d+1):'')+']';if(typeof o==='object'){if(d>8)return '{}';return '{'+Object.keys(o).slice(0,14).map(function(q){var t=(q==='__typename'&&typeof o[q]==='string')?JSON.stringify(o[q]):Sh(o[q],d+1);return (/^[a-z_][a-z0-9_]{0,40}$/i.test(q)?q:'key')+':'+t}).join(',')+'}';}return typeof o==='string'?'str':typeof o==='number'?'num':String(o)}"
            + "function send(vv){var u2=url,b2;if(r.method==='GET'){var uu=new URL(r.url,location.href);uu.searchParams.set('variables',JSON.stringify(vv));u2=uu.toString();}else{var c={};for(var q in body)c[q]=body[q];c.variables=vv;b2=JSON.stringify(c);}"
            + "return N.f.call(window,u2,{method:r.method,headers:h,body:b2,credentials:'include'}).then(function(y){if(y.status===401||y.status===403)delete S[op];if(!y.ok)return {st:y.status,ok:false};return y.json().then(function(j){return {st:y.status,ok:true,j:j}})})}"
            + "function fin(a){if(!a.ok)return {st:a.st,ok:false,op:op};var X=EX(a.j);N.rshape=N.rshape||{};N.rshape[K]=op+' '+Sh(a.j,0);return {st:a.st,ok:true,op:op,secs:X}}"
            + "var orig=JSON.parse(JSON.stringify(v)),first=JSON.parse(JSON.stringify(v));"
            + "if(!sugg&&Array.isArray(first.sectionFilters))first.sectionFilters=[]; /* the page's own request may come from a filtered view (Playlists only): \"Tout\" asks without the filter, then with the page's if that gives nothing */"
            + "var changed=JSON.stringify(first)!==JSON.stringify(orig);"
            + "return send(first).then(function(a){var f=fin(a);if(f.ok&&f.secs.length)return f;if(!changed)return f;return send(orig).then(function(b){var g=fin(b);g.retried=1;return g})});})(__K__,__Q__,__L__)";
    static final String NET_FILL_JS = "(function(U,T){var N=window.__mlNet,r=N&&(U?(N.reqs&&N.reqs.pl):((N.byPath&&N.byPath['/collection/tracks'])||(N.reqs&&N.reqs.lk)));if(!r)return Promise.resolve({absent:1});var b;try{b=JSON.parse(r.body)}catch(e){return Promise.resolve({absent:2})}"
            + "function W(o,g,d){if(!o||typeof o!=='object'||d>14)return;if(typeof o.uri==='string'&&o.uri.indexOf('spotify:track:')===0&&o.name){g.push(o);return;}"
            + "if(Array.isArray(o)){for(var i=0;i<o.length;i++)W(o[i],g,d+1);return;}for(var k in o)W(o[k],g,d+1);}"
            + "function R(t){var ar=((t.artists&&t.artists.items)||t.artists||[]).map(function(a){return a&&(a.name||a.profile&&a.profile.name)||''}).filter(Boolean);"
            + "var ab=t.albumOfTrack||t.album||{};var im=(ab.coverArt&&ab.coverArt.sources)||ab.images||[];var d=t.trackDuration||t.duration||{};"
            + "var ms=typeof d==='number'?d:(d.totalMilliseconds||d.milliseconds||t.duration_ms||0);"
            + "return {u:t.uri,t:t.name,s:ar.join(', '),i:im.length?(im[0].url||''):'',x:!!(t.contentRating&&t.contentRating.label==='EXPLICIT'||t.explicit||t.isExplicit),ms:ms,p:t.playability&&t.playability.playable===false?1:0};}"
            + "var all=[];"
            + "function P(off,k){var c=JSON.parse(JSON.stringify(b));c.variables=c.variables||{};if(U)c.variables.uri=U;c.variables.offset=off;c.variables.limit=100;"
            + "return N.f.call(window,r.url,{method:r.method,headers:r.headers,body:JSON.stringify(c),credentials:'include'}).then(function(x){if(!x.ok)throw new Error('HTTP '+x.status);return x.json()}).then(function(j){var g=[];W(j,g,0);"
            + "g.forEach(function(t){all.push(R(t))});if(g.length&&(!T||all.length<T)&&k<120)return P(off+g.length,k+1);});}"
            + "return P(0,0).then(function(){if(T&&all.length>T)all=all.slice(0,T);return {n:all.length,tl:T,items:all};});})(__U__,__T__)";
    private final java.util.HashSet<String> apiTried = new java.util.HashSet<String>(), apiDone = new java.util.HashSet<String>(); private boolean apiChecking;
    /** Rows (the page's own shape) from the reduced API reply; the row index is the page's aria-rowindex (first track = 2) so a tap plays it in context. */
    static JSONArray rowsFromApi(JSONArray items) {
        JSONArray out = new JSONArray();
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            String u = o.optString("u"), id = u.startsWith("spotify:track:") ? u.substring(14) : "";
            try {
                JSONObject r = new JSONObject().put("t", o.optString("t")).put("s", o.optString("s")).put("i", o.optString("i")).put("h", id.isEmpty() ? "" : "/track/" + id)
                        .put("r", out.length() + 2).put("k", out.length());
                if (o.optBoolean("x")) r.put("x", true);
                if (o.optLong("ms") > 0) r.put("ms", o.optLong("ms"));
                if (o.optInt("p") == 1) r.put("u", 1);
                out.put(r);
            } catch (Exception ignored) { }
        }
        return out;
    }
    /** Whether the API list may replace what the scroll read found: more rows, and the rows the scroll read are the first ones of it (same titles). */
    static boolean apiExtends(JSONArray read, JSONArray api) {
        if (api == null || read == null || api.length() <= read.length()) return false;
        for (int i = 0; i < Math.min(read.length(), 6); i++) {
            JSONObject a = read.optJSONObject(i), b = api.optJSONObject(i);
            if (a == null || b == null || !a.optString("t").equals(b.optString("t"))) return false;
        }
        return true;
    }
    private void apiRescue(final int tok, final String href, final JSONObject base, final int total, final JSONArray read, final Runnable after) {
        boolean liked = href.equals("/collection/tracks"); // the liked songs page: its own request, no playlist uri to substitute
        String uri = liked ? "" : uriOf(href);
        if (uri.isEmpty() && !liked) { after.run(); return; }
        engineOp("/*page*/" + NET_FILL_JS.replace("__U__", JSONObject.quote(uri)).replace("__T__", String.valueOf(total)), new OpDone() { @Override public void done(boolean ok, JSONObject r) {
            boolean used = false;
            try {
                if (tok != libToken || !detailOpen || !href.equals(detailHref)) return; // the page was left meanwhile
                JSONObject v = ok && r != null ? r.optJSONObject("v") : null;
                String why;
                if (v == null) why = "échec : " + (r == null ? "pas de réponse" : r.optString("e"));
                else if (v.optInt("absent") == 1) { why = "aucune requête de la page capturée (rien à rejouer)"; if (liked) js("JSON.stringify(Object.keys((window.__mlNet&&window.__mlNet.byPath)||{}).map(function(k){return k+':'+window.__mlNet.byPath[k].op}))", new ValueCallback<String>() { @Override public void onReceiveValue(String sv) { directLast = "titres likés : requêtes vues sur /collection " + sv; diagPlayCmd(); } }); }
                else if (v.optInt("absent") == 2) why = "requête de la page illisible";
                else {
                    JSONArray rows = rowsFromApi(v.optJSONArray("items"));
                    if (apiExtends(read, rows)) {
                        base.put("items", rows); base.put("complete", true); base.put("total", rows.length());
                        detailCache.put(href, base); detailFull.add(href); detailDirty.add(href);
                        detailGap = ""; apiDone.add(href); renderDetail(base, rows); saveDetails(href); used = true;
                        detailReading = false; setWebPrerender(false); lease.release("detail"); if (detailProgressTv != null) detailProgressTv.setVisibility(View.GONE); updateDetailMeta(base); // the read is over
                        diag(diagScreenOf(href), "ok", rows.length(), "page Spotify " + href.split("\\?")[0] + " (API)", "", "liste complète lue par l’API de Spotify : " + rows.length() + " titres (la lecture par défilement en avait " + read.length() + ")", "");
                        why = "utilisée : " + rows.length() + " titres";
                    } else why = "non utilisée : " + rows.length() + " titres reçus (" + v.optInt("n") + " lus, total annoncé " + v.optInt("tl") + "), " + read.length() + " déjà lus";
                }
                android.util.Log.i("MelodixNativeUi", "playlist API rescue " + why);
                diagPlaylistRead(href, used ? "ok" : "en cours", total, used ? v.optJSONArray("items").length() : read.length(), "requête de la page rejouée : " + why);
            } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "playlist API rescue " + e.getClass().getSimpleName()); }
            finally { if (!used && tok == libToken && detailOpen && href.equals(detailHref)) after.run(); }
        } });
    }

    private void collectTracks(final int tok, final String href, final int tries, final int lastN, final int still, final int idle) {
        if (dead()) return; // activity gone: no more work
        if (tries == 0) { js(NET_HOOK_JS, null); apiTried.remove(href); apiDone.remove(href); }
        if (tries > 0 && apiDone.contains(href)) return; // the whole list came from the page's own request: the scroll read has nothing left to do
        if (tries == 0) { detailReadT0 = android.os.SystemClock.uptimeMillis(); detailGap = ""; detailGapHref = href; detailPass = 0; }
        if (tok != libToken || !detailOpen) { android.util.Log.i("MelodixNativeUi", "detail read dropped(before) tries=" + tries + " tokStale=" + (tok != libToken) + " detailOpen=" + detailOpen + " href=" + href); diagPlaylistRead(href, "en cours", detailTotalSeen, Math.max(lastN, 0), "lecture interrompue : page quittée ou jeton périmé (before, essai " + tries + ")"); return; }
        lease.tryAcquire("detail", PageLease.USER, now(), 180000); // still reading: the lease stays
        if (now() < readerHoldUntil) { main.postDelayed(new Runnable() { @Override public void run() { collectTracks(tok, href, tries, lastN, still, idle); } }, 300); return; } // a row is being played: no scroll step meanwhile, not counted as idle
        // The expected path goes into the reader: while the hidden page is briefly elsewhere (a tapped row plays through its track page, then comes back),
        // the reader returns null (a retry) instead of resetting what it has gathered and scrolling back to the top.
        js(scrollReader(href), new ValueCallback<String>() { @Override public void onReceiveValue(String v) { try {
            if (tok != libToken || !detailOpen) { android.util.Log.i("MelodixNativeUi", "detail read dropped(after) tries=" + tries + " tokStale=" + (tok != libToken) + " detailOpen=" + detailOpen + " href=" + href); diagPlaylistRead(href, "en cours", detailTotalSeen, Math.max(lastN, 0), "lecture interrompue : page quittée ou jeton périmé (after, essai " + tries + ")"); return; }
            JSONObject c = parse(v);
            JSONObject base = detailCache.get(href);
            if (base != null) detailDirty.add(href); // this step may change the saved copy in place: its text is made again at the next save (also the pause/stop flush)
            if (c == null || base == null) {
                if (tries < 120) main.postDelayed(new Runnable() { @Override public void run() { collectTracks(tok, href, tries + 1, lastN, still, idle); } }, 400);
                else { detailReading = false; setWebPrerender(false); lease.release("detail"); diag(diagScreenOf(href), "erreur", lastN < 0 ? 0 : lastN, "page Spotify " + href.split("\\?")[0] + " (WebView)", "", "lecture par défilement abandonnée : détail introuvable après 120 essais", ""); diagPlaylistRead(href, "erreur", 0, lastN < 0 ? 0 : lastN, "abandon : détail introuvable"); readPageErr(href); } // was silent
                return;
            }
            JSONArray items = c.optJSONArray("items");
            int n = c.optInt("n", 0);
            JSONArray savedNow = base.optJSONArray("items");
            int savedLen = savedNow == null ? 0 : savedNow.length();
            // A reopened page shows its saved rows at once; the scroll read restarts from the top and must not redraw a shorter list over them (it showed 50, then 25, 34, 44, 50 again)
            boolean mayShow = items != null && mayRender(items.length(), savedLen, false);
            if (mayShow && n > 0 && n != lastN && !(detailHref + "#" + listSig(items)).equals(detailRenderedSig)) renderDetail(base, items); // the rows already drawn are not drawn again
            // What the user has seen is what the saved copy keeps: a reopened page starts from every row read so far (it used to start from the page's first partial read: 9 rows, then 25, 34, 44, 50)
            if (items != null && items.length() > savedLen) { try { base.put("items", items); } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "saved copy not extended: " + e.getClass().getSimpleName()); } }
            int nextStill = c.optBoolean("moved") ? 0 : still + 1;
            if (tries % 10 == 0) android.util.Log.i("MelodixNativeUi", "detail read step tries=" + tries + " n=" + n + " total=" + c.optInt("total", 0) + " still=" + nextStill + " bottom=" + c.optBoolean("bottom") + " moved=" + c.optBoolean("moved") + " href=" + href);
            int nextIdle = n == lastN ? idle + 1 : 0; // steps since the last new title
            int total = c.optInt("total", 0); // the count the playlist header announces, 0 when not shown
            // The announced total is the page's own number: kept with the saved copy (so a reopened page has it at once) and shown in the header; a changed total replaces the old one
            if (total > 0 && base.optInt("total", 0) != total) { try { base.put("total", total); } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "total not kept: " + e.getClass().getSimpleName()); } updateDetailMeta(base); }
            JSONArray ms = c.optJSONArray("miss");
            int act = readStep(c.optBoolean("bottom"), nextStill, nextIdle, n, total, ms != null && ms.length() > 0, detailPass);
            final boolean likedPage = href.equals("/collection/tracks");
            if ((total > n || (likedPage && total == 0)) && n > 0 && (href.startsWith("/playlist/") || likedPage) && items != null && !apiTried.contains(href) && !apiChecking) { // titles are missing: as soon as the page's own request is known, replay it (no waiting for the scroll)
                apiChecking = true; final JSONObject b2 = base; final JSONArray it2 = items; final int tot2 = total;
                js(likedPage ? "!!(window.__mlNet&&((window.__mlNet.byPath&&window.__mlNet.byPath['/collection/tracks'])||(window.__mlNet.reqs&&window.__mlNet.reqs.lk)))" : "!!(window.__mlNet&&window.__mlNet.reqs&&window.__mlNet.reqs.pl)", new ValueCallback<String>() { @Override public void onReceiveValue(String cv) {
                    apiChecking = false;
                    if (cv != null && cv.contains("true") && tok == libToken && detailOpen && apiTried.add(href)) apiRescue(tok, href, b2, tot2, it2, new Runnable() { @Override public void run() { } });
                } });
            }
            final boolean atEnd = act == 2, stuck = act == 3;
            if (act == 1) {
                detailPass++;
                js("window.__mlRewind=1;window.__mlStepF=" + repairStep(detailPass), null);
                diag(diagScreenOf(href), "en cours", n, "page Spotify " + href.split("\\?")[0] + " (WebView)", "", "réparation " + detailPass + " : " + trackReadReport(c, detailPass - 1), "");
                main.postDelayed(new Runnable() { @Override public void run() { collectTracks(tok, href, tries + 1, n, 0, nextIdle); } }, 400); // idle goes on: the give-up counts since the last NEW title
                return;
            }
            if (!atEnd && total > n && n > 0 && nextIdle >= 10 && href.startsWith("/playlist/") && items != null && apiTried.add(href)) { // ~4 s without a new title while titles are missing: replay the page's own request (the scroll reader keeps going if that gives nothing)
                final int nn = n, ns = nextStill, ni = nextIdle;
                apiRescue(tok, href, base, total, items, new Runnable() { @Override public void run() { collectTracks(tok, href, tries + 1, nn, ns, ni); } });
                return;
            }
            if (atEnd || stuck) { // the read is over: what the header says becomes final
                try { base.put("complete", atEnd); if (total > 0) base.put("total", total); } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "read state not kept: " + e.getClass().getSimpleName()); }
                detailReading = false;
                if (detailOpen && href.equals(detailHref)) setWebPrerender(false); // the whole list is read: the page's layout is no longer needed
                lease.release("detail"); // the read is over (complete or abandoned): the hidden page is free again
                updateDetailMeta(base);
                saveDetails(href);
            }
            if ((atEnd || stuck) && items != null && n > 0 && n >= base.optJSONArray("items").length() && gapNote(n, total).isEmpty()) {
                try { JSONObject full = new JSONObject(base, jsonNames(base)); full.put("items", items); detailCache.put(href, full); detailFull.add(href); saveDetails(href); } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "full list not cached: " + e.getClass().getSimpleName()); }
            } // a complete read is saved whole: the next visit shows every title at once, with no partial-then-full redraw
            if (atEnd && items != null && n > 0 && !mayShow && mayRender(items.length(), savedLen, true)) { // the read reached the real end and it is shorter than the saved copy: the playlist shrank, show the truth
                renderDetail(base, items);
                try { base.put("items", items); } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "saved copy not corrected: " + e.getClass().getSimpleName()); }
            }
            if (atEnd || stuck) { if (detailProgressTv != null) detailProgressTv.setVisibility(View.GONE); }
            if (atEnd || stuck) diagPlaylistRead(href, "ok", total, n, atEnd ? "fin de liste atteinte" : "plus de nouveaux titres (bloqué)");
            if (atEnd || stuck) android.util.Log.i("MelodixNativeUi", "detail read end atEnd=" + atEnd + " stuck=" + stuck + " n=" + n + " total=" + total + " idle=" + nextIdle + " still=" + nextStill + " href=" + href);
            if (atEnd || stuck) {
                JSONArray keptRows = base.optJSONArray("items");
                String gap = gapNote(Math.max(n, keptRows == null ? 0 : keptRows.length()), total); // the saved copy on screen counts, not only this read
                if (!gap.equals(detailGap)) { detailGap = gap; detailGapHref = href; if (items != null && n > 0) renderDetail(base, rowsToShow(items, base.optJSONArray("items"))); }
                diag(diagScreenOf(href), "ok", n, "page Spotify " + href.split("\\?")[0] + " (WebView)", "",
                        (atEnd ? "liste lue jusqu’au bout : " + n + " titres (toute la liste parcourue)" + (total > 0 ? ", total annoncé par Spotify : " + total : ", aucun total annoncé")
                              : "lecture arrêtée (" + n + " titres lus" + (total > 0 ? " sur " + total + " annoncés" : "") + ") : la page ne charge plus de nouveaux titres")
                        + " · " + trackReadReport(c, detailPass) + " · lignes à l’écran " + c.optInt("rowsOn"), "");
                return;
            }
            detailTotalSeen = total; diagPlaylistRead(href, "en cours", total, n, "lecture en cours, dernier pas " + tries); if (detailProgressTv != null) detailProgressTv.setText(progressNote(true, n, total));
            diag(diagScreenOf(href), "en cours", n, "page Spotify " + href.split("\\?")[0] + " (WebView)", "", "lecture par défilement : " + n + " titres lus, défilement en cours", "");
            main.postDelayed(new Runnable() { @Override public void run() { collectTracks(tok, href, tries + 1, n, nextStill, nextIdle); } }, 400);
        } catch (Throwable t) { // an error inside a read step must not leave the page "reading" or the hidden page held; it is reported, not hidden
            detailReading = false; setWebPrerender(false); lease.release("detail"); android.util.Log.w("MelodixNativeUi", "detail read failed tries=" + tries + " " + t.getClass().getSimpleName());
            throw new RuntimeException(t); // the js() wrapper reports it through internalError
        } } });
    }

    /** Plays the list row with this aria-rowindex and title. A virtualised list keeps only the rows near the screen: when the row is
     *  not rendered, the list is scrolled towards it (row height from a rendered row) and 'seek' is returned so the call is repeated. */
    static final String ROW_AT_JS = "(function(ri,t,d){function IN(r){var m=document.querySelector('main');return(!m||m.contains(r))&&!r.closest('nav,aside,[role=navigation],[data-testid=left-sidebar],#Desktop_LeftSidebar_Id')}function TR(){return [].slice.call(document.querySelectorAll('[role=row][aria-rowindex],[data-testid=tracklist-row][aria-rowindex]')).filter(IN);}"
            + "function LN(r){return (r.innerText||'').split('\\n').map(function(x){return x.trim()}).filter(function(x){return x&&x!=='E'&&!/^\\d+$/.test(x)&&!/^\\d+:\\d\\d$/.test(x)});}"
            + "var rows=TR();for(var i=0;i<rows.length;i++)if(+rows[i].getAttribute('aria-rowindex')===ri){if(LN(rows[i])[0]!==t)return 'mismatch:'+LN(rows[i])[0];var R=rows[i],inner=R.querySelector('[data-testid=tracklist-row]')||R,pb=[].slice.call(R.querySelectorAll('button[aria-label]')).filter(function(b){return /^(Lire|Play|Reproducir|Abspielen)\\b/i.test(b.getAttribute('aria-label')||'')})[0];"
            + "if(pb&&!d){pb.click();return 'ok:btn';}var tg=R.querySelector('a[href^=\"/track/\"]');tg=(tg&&tg.parentElement)||inner;function M(ty,e){e.dispatchEvent(new MouseEvent(ty,{bubbles:true,cancelable:true,view:window,detail:ty==='dblclick'?2:1}))}"
            + "M('mousedown',tg);M('mouseup',tg);M('click',tg);M('mousedown',tg);M('mouseup',tg);M('click',tg);M('dblclick',tg);return 'ok:dbl';}"
            + "var ref=rows.filter(function(r){return +r.getAttribute('aria-rowindex')>1})[0];if(!ref)return 'norow';"
            + "var sc=ref.parentElement;while(sc&&sc!==document.body){if(sc.scrollHeight>sc.clientHeight+20&&/(auto|scroll)/.test(getComputedStyle(sc).overflowY))break;sc=sc.parentElement;}"
            + "if(!sc||sc===document.body)sc=document.scrollingElement||document.documentElement;"
            + "var b=sc.scrollTop;sc.scrollTop=b+(ri-(+ref.getAttribute('aria-rowindex')))*Math.max(1,ref.getBoundingClientRect().height);return sc.scrollTop!==b?'seek':'norow';})(__R__,__T__,__D__)";

    /** A row read with its aria-rowindex: played in place, scrolling the list to it; else the link or the title, as before. */
    private long readerHoldUntil;
    /** A tap on a row scrolls the same hidden list to that row (ROW_AT_JS): the read, scrolling it elsewhere every 400 ms, took it back before the double click
     *  landed, so the row was not found and nothing played. The read waits for the tap to be done, then goes on (rows read are kept). */
    private void holdReader(long ms) { readerHoldUntil = android.os.SystemClock.uptimeMillis() + ms; }
    /** Stage 0 presses the row's own play button, stage 1 (if that track is not playing 1.2 s later) clicks the row like a mouse, stage 2 plays it from its own page. */
    private void playRowAt(final int ri, final String title, final String artist, final String href, final int n) { playRowAt(ri, title, artist, href, n, 0); }
    private void playRowAt(final int ri, final String title, final String artist, final String href, final int n, final int stage) {
        holdReader(7000);
        js(ROW_AT_JS.replace("__R__", String.valueOf(ri)).replace("__T__", JSONObject.quote(title)).replace("__D__", stage > 0 ? "1" : "0"), new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            tapDiag(href, "ligne " + ri + " étape " + stage + " : " + (v == null ? "?" : v.replace("\"", "")));
            if (v != null && v.contains("\"ok")) return;
            if (v != null && (v.contains("\"norow\"") || v.contains("\"mismatch")) && n < 22) { // the hidden page may be elsewhere (the queue, a track page) when the list comes from the saved copy: bring it to the list, then look again for up to 13 s
                if (n == 0 && v.contains("\"norow\"") && detailHref != null && !detailHref.isEmpty()) { holdReader(15000); navigate(detailHref); tapDiag(href, "la page cachée n’affiche pas la liste : retour sur " + detailHref.split("\\?")[0]); }
                main.postDelayed(new Runnable() { @Override public void run() { playRowAt(ri, title, artist, href, n + 1, stage); } }, 600); return;
            } // the row is not mounted yet / the list shifted: look again before leaving the playlist
            if (v != null && v.contains("\"seek\"") && n < 14) { main.postDelayed(new Runnable() { @Override public void run() { playRowAt(ri, title, artist, href, n + 1, stage); } }, 250); return; }
            if (href.startsWith("/track/")) { tapDiag(href, "ligne introuvable dans la page après " + n + " essais : aucun lancement (le titre n’est pas relancé hors de la liste)"); toast("Impossible de lancer ce titre, réessayez"); } else playRowByTitle(title, artist);
        } });
    }

    /** A double click on a hidden-page row is not proof of playback: 3 s later, if that track is not the one playing, play it from its own page (the same path as a search result). */
    private int tapToken; private String tapLog = "", lastTapHref = ""; private long lastTapAt;
    /** Diagnostic "Lecture d'un titre": the last steps of the last tap, to tell where a tap that plays nothing is lost. */
    private void tapDiag(String href, String step) {
        tapLog = (tapLog.contains(href) ? tapLog + " · " : href + " : ") + step;
        if (tapLog.length() > 700) tapLog = tapLog.substring(tapLog.length() - 700);
        diag("Lecture d’un titre", "ok", 1, "touche d’un titre", "", tapLog, "");
    }
    /** Watches a row tap for up to 15 s. The first play after opening a page can start the playlist's FIRST track 2-3 s late (the page is still becoming the active device):
     *  when another track starts, the row is pressed again (the device is then ready); when nothing starts for 3 s the next method is used (mouse sequence, then the track's own page). */
    // ---- direct play: the page's own play command, replayed with another track (no row to click). The old click path stays as the fallback and as the check.
    /** Counters of the direct path, JVM-tested. Stale credentials (401/403) are not a verdict on the request's shape; other refusals, errors and sends that never start count. */
    static final class DirectPlay {
        int confirmed, fail; boolean off; long offAt;
        void onStatus(int st) { if (st == 401 || st == 403) return; if (st < 200 || st >= 300) fail(); }
        void fail() { fail++; if (directBreaker(fail, confirmed) && !off) { off = true; offAt = System.currentTimeMillis(); } }
        void confirm() { confirmed++; }
        /** Off for 3 minutes after three misses, then tried again (the cause may have been a page not ready, not the request). */
        boolean usable(long now) { if (off && now - offAt >= 180000) { off = false; fail = 0; } return !off; }
    }
    private final DirectPlay dp = new DirectPlay();
    private String directLast = "", directSentHref = "";
    /** A track of a playlist or album page that appears once in it (a duplicate could be a different row: the row click, which knows the row, plays it). */
    static boolean directEligible(String listHref, String trackHref, int copies) {
        return listHref != null && trackHref != null && copies <= 1 && (listHref.startsWith("/playlist/") || listHref.startsWith("/album/") || listHref.equals("/collection/tracks")) && trackHref.startsWith("/track/");
    }
    static int countHref(JSONArray a, String href) {
        int n = 0;
        for (int i = 0; a != null && i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && Hero.sameTrack(o.optString("h"), href)) n++; }
        return n;
    }
    /** The track listed right after this one (its link), "" when it is the last one or unknown. */
    static String nextOf(JSONArray a, String href) {
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || !Hero.sameTrack(o.optString("h"), href)) continue;
            for (int j = i + 1; j < a.length(); j++) { JSONObject n = a.optJSONObject(j); if (n != null && n.optString("h").startsWith("/track/") && n.optInt("u", 0) != 1) return n.optString("h").split("[?#]")[0]; }
            return "";
        }
        return "";
    }
    private String expectFrom = "", expectNext = "";
    /** Real evidence for "the next track is the playlist's next one": after a confirmed start, when the player moves on by itself, what it moved to is compared with the list. */
    private void checkNext(String prev) {
        if (expectFrom.isEmpty() || curTrackHref.isEmpty() || !Hero.sameTrack(prev, expectFrom) || Hero.sameTrack(curTrackHref, expectFrom)) return;
        boolean ok = !expectNext.isEmpty() && Hero.sameTrack(curTrackHref, expectNext);
        tapDiag(expectFrom, "suite : attendue " + (expectNext.isEmpty() ? "?" : expectNext) + ", obtenue " + curTrackHref.split("[?#]")[0] + " → " + (ok ? "OK, c’est la suite de la liste" : "DIFFÉRENT de la suite de la liste"));
        expectFrom = ""; expectNext = "";
    }
    /** Three misses with no confirmed start switch the direct path off for the session: the private request may have changed. */
    static boolean directBreaker(int fails, int confirmed) { return fails >= 3 && confirmed == 0; }
    /** The player's own link when it gives one (a same-named track elsewhere is not the tapped one), else the title. */
    static boolean tapMatches(String href, String curHref, String title, String curTitle) {
        if (curHref != null && !curHref.isEmpty()) return Hero.nowPlaying(href, curHref);
        return title != null && !title.isEmpty() && title.equals(curTitle);
    }
    /** Audio is running when the track matches, the player says playing and the position moved (>= 400 ms); with no readable position, after 3 s of matching. */
    static boolean audioStarted(boolean matches, boolean playing, double pos0, double pos1, long matchedMs) {
        if (!matches || !playing) return false;
        if (pos0 < 0 || pos1 < 0) return matchedMs >= 3000;
        return pos1 - pos0 >= 400;
    }
    private void diagPlayCmd() {
        js("(window.__mlNet&&window.__mlNet.shape)||''", new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            String sh = v == null ? "" : v;
            try { sh = String.valueOf(new org.json.JSONTokener(sh).nextValue()); } catch (Exception ignored) { }
            diag("Commande de lecture", dp.off ? "erreur" : "ok", dp.confirmed, "lecteur web", "", (sh.isEmpty() || "null".equals(sh) ? "aucune commande de lecture capturée" : "forme : " + sh) + " · départs confirmés " + dp.confirmed + " · échecs " + dp.fail + (dp.off ? " · EN PAUSE 3 min (clic sur la ligne seul)" : "") + (directLast.isEmpty() ? "" : " · " + directLast), "");
        } });
    }
    /** Runs a page-side promise at once, outside the engine-op queue (a queued read of the queue or the library could hold a tap for seconds), with its own result slot, polled every 120 ms. */
    private void pagePlay(String expr, final OpDone cb) {
        js("(function(){window.__mlPlayRes=null;try{Promise.resolve(" + expr + ").then(function(v){window.__mlPlayRes=JSON.stringify({ok:1,v:v===undefined?null:v})},function(e){window.__mlPlayRes=JSON.stringify({ok:0,e:String(e&&e.message||e)})})}catch(e){window.__mlPlayRes=JSON.stringify({ok:0,e:String(e)})}return 'started'})()", null);
        pollPagePlay(0, cb);
    }
    private void pollPagePlay(final int n, final OpDone cb) {
        main.postDelayed(new Runnable() { @Override public void run() {
            if (dead()) return;
            js("window.__mlPlayRes", new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                JSONObject r = parse(v);
                if (r != null) { cb.done(r.optInt("ok") == 1, r); return; }
                if (n >= 50) { JSONObject t = new JSONObject(); try { t.put("e", "pas de réponse en 6 s"); } catch (Exception ignored) { } cb.done(false, t); return; }
                pollPagePlay(n + 1, cb);
            } });
        } }, 120);
    }
    private void directPlay(final String href, final String listHref, final Runnable fallback) {
        if (listHref != null && listHref.equals("/collection/tracks")) { // the liked songs context is "spotify:user:<id>:collection": the id is the one of the profile link of the page
            js("(function(){var a=document.querySelector('[data-testid=\"user-widget-link\"]');var h=a&&a.getAttribute('href')||'';var m=/\\/user\\/([^\\/?#]+)/.exec(h);return m?m[1]:''})()", new ValueCallback<String>() { @Override public void onReceiveValue(String uv) {
                String id = "";
                try { id = String.valueOf(new org.json.JSONTokener(uv == null ? "\"\"" : uv).nextValue()); } catch (Exception ignored) { }
                if (id.isEmpty() || "null".equals(id) || !id.matches("[A-Za-z0-9_.\\-%]+")) { directLast = "titres likés : identifiant du profil introuvable sur la page : clic sur la ligne"; diagPlayCmd(); fallback.run(); return; }
                directPlayCtx("spotify:user:" + id + ":collection", href, fallback);
            } });
            return;
        }
        directPlayCtx(uriOf(listHref), href, fallback);
    }
    private void directPlayCtx(final String ctx, final String href, final Runnable fallback) {
        final String tr = uriOf(href);
        if (!dp.usable(System.currentTimeMillis()) || ctx.isEmpty() || tr.isEmpty()) { fallback.run(); return; }
        final long sentAt = android.os.SystemClock.uptimeMillis();
        directSentHref = href; // pending counts as sent: the watch must not click the row on top of a command still travelling
        pagePlay(NET_PLAY_JS.replace("__C__", JSONObject.quote(ctx)).replace("__T__", JSONObject.quote(tr)).replace("__S__", String.valueOf(curShuffle)).replace("__R__", String.valueOf(curRepeat)), new OpDone() { @Override public void done(boolean ok, JSONObject r) {
            JSONObject v = ok && r != null ? r.optJSONObject("v") : null;
            boolean sent = false;
            if (v == null) { dp.fail(); directLast = "échec : " + (r == null ? "?" : r.optString("e")); }
            else if (v.optInt("absent") > 0) directLast = "pas de commande utilisable (code " + v.optInt("absent") + ") : ancienne méthode";
            else if (v.optBoolean("ok")) { sent = true; directLast = "dernier envoi : HTTP " + v.optInt("st") + " en " + (android.os.SystemClock.uptimeMillis() - sentAt) + " ms"; }
            else { dp.onStatus(v.optInt("st")); directLast = v.optInt("st") == 401 || v.optInt("st") == 403 ? "commande périmée (HTTP " + v.optInt("st") + ") : reprise au prochain départ du lecteur web" : "refusée : HTTP " + v.optInt("st"); }
            if (!sent && directSentHref.equals(href)) directSentHref = "";
            diagPlayCmd();
            if (!sent) fallback.run();
        } });
    }
    private int watchId; private long watchAct; private int watchStage;
    private void startTapWatch(final String href, final int ri, final String title, final String artist, final String listHref, final boolean direct) {
        if (!href.startsWith("/track/")) return;
        final int id = ++watchId; final long t0 = android.os.SystemClock.uptimeMillis(); watchAct = t0; watchStage = 0;
        final String prev = curTitle; final boolean[] again = { false }; final long[] since = { 0 }; final double[] p0 = { -1 }; final long[] first = { 0 };
        main.postDelayed(new Runnable() { @Override public void run() {
            if (dead() || id != watchId) return;
            long now = android.os.SystemClock.uptimeMillis();
            final boolean sent = directSentHref.equals(href), matches = tapMatches(href, curTrackHref, title, curTitle);
            if (matches && curPlaying) { if (since[0] == 0) { since[0] = now; p0[0] = rawPos; } } else since[0] = 0;
            if (since[0] != 0 && first[0] == 0) first[0] = since[0] - t0;
            if (audioStarted(matches, curPlaying, p0[0], rawPos, since[0] == 0 ? 0 : now - since[0])) {
                tapDiag(href, "joue après " + (now - t0) + " ms (titre en cours lu après " + first[0] + " ms), position en avance" + (sent ? " (commande directe)" : " (clic sur la ligne)"));
                if (!curShuffle && curRepeat != 2 && listHref != null) { expectFrom = href; expectNext = nextOf(drawnItems, href); } else { expectFrom = ""; expectNext = ""; }
                if (sent) { dp.confirm(); directSentHref = ""; diagPlayCmd(); }
                return;
            }
            if (now - t0 > 15000) { tapDiag(href, "abandon : ne joue toujours pas après 15 s (lecteur : " + (curTitle.isEmpty() ? "?" : curTitle) + ")"); if (sent) { dp.fail(); directSentHref = ""; diagPlayCmd(); } return; }
            boolean other = curPlaying && !curTitle.isEmpty() && !curTitle.equals(prev) && !matches;
            long grace = sent ? 5000 : 3000;
            if (other && !again[0] && now - watchAct >= 1200) {
                again[0] = true; watchAct = now;
                tapDiag(href, "un autre titre démarre (" + curTitle + ") : " + (direct && dp.usable(System.currentTimeMillis()) ? "commande renvoyée" : "la ligne est pressée de nouveau"));
                Runnable viaRow = new Runnable() { @Override public void run() { if (ri > 1) playRowAt(ri, title, artist, href, 0, 0); else playTrack(href, false); } };
                if (direct && dp.usable(System.currentTimeMillis())) directPlay(href, listHref, viaRow); else viaRow.run();
            } else if (!other && now - watchAct >= grace && watchStage < 1 && ri > 1) { // one more try on the row, in the playlist context; never the track page (its context is the album: wrong next tracks)
                watchStage++; watchAct = now;
                if (sent) { dp.fail(); directSentHref = ""; directLast = "envoyée mais rien ne joue après " + (grace / 1000) + " s"; diagPlayCmd(); }
                tapDiag(href, "rien ne démarre après " + (grace / 1000) + " s : un seul nouvel essai sur la ligne (clics souris)");
                playRowAt(ri, title, artist, href, 0, 1);
            } else if (other && sent && now - watchAct >= 5000) { // Spotify accepted the command and started ANOTHER track: logged, never repeated (repeating zaps through songs)
                directSentHref = ""; directLast = "acceptée (HTTP 200) mais Spotify a lancé « " + curTitle + " » au lieu du titre touché";
                tapDiag(href, "un autre titre joue (" + curTitle + ") : aucune nouvelle commande envoyée"); diagPlayCmd(); return;
            }
            main.postDelayed(this, 300);
        } }, 400);
    }
    private void playRowByTitle(final String title, final String artist) {
        holdReader(5000);
        js("(function(t,u){var rows=(function(){function IN(r){var m=document.querySelector('main');return(!m||m.contains(r))&&!r.closest('nav,aside,[role=navigation],[data-testid=left-sidebar],#Desktop_LeftSidebar_Id')}var a=[].slice.call(document.querySelectorAll('[data-testid=tracklist-row]'));"
            + "var b=[].slice.call(document.querySelectorAll('[role=row][aria-rowindex]')).filter(function(r){return +r.getAttribute('aria-rowindex')>1&&!r.querySelector('[role=columnheader]')&&!/^(Disque|Disc|CD)\\s*\\d+$/i.test((r.innerText||'').trim())});return (b.length>a.length?b:a).filter(IN);})();"
            + "for(var i=0;i<rows.length;i++){var L=(rows[i].innerText||'').split('\\n').map(function(x){return x.trim()}).filter(function(x){return x&&x!=='E'&&!/^\\d+$/.test(x)&&!/^\\d+:\\d\\d$/.test(x)});"
            + "if(L[0]===t&&(L[1]||'')===u){rows[i].dispatchEvent(new MouseEvent('dblclick',{bubbles:true,cancelable:true,view:window}));return 'ok';}}"
            + "return 'norow';})(" + JSONObject.quote(title) + "," + JSONObject.quote(artist) + ")", new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (v == null || !v.contains("\"ok\"")) toast("Titre introuvable sur la page : faites défiler la playlist puis réessayez");
        } });
    }

    private void playTrack(final String href, boolean inDetail) {
        holdReader(5000);
        final int tok = ++playToken;
        final String h = href.split("\\?")[0];
        if (inDetail) {
            js(ROW_PLAY_JS.replace("__H__", JSONObject.quote(h)), new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                if (tok != playToken) return;
                if (v == null || !v.contains("\"ok\"")) { if (detailHref != null && (detailHref.startsWith("/playlist/") || detailHref.startsWith("/album/") || detailHref.equals("/collection/tracks"))) toast("Titre lancé hors de la liste : la suite peut différer"); navigate(h); clickPlay(tok, h, 0); }
            } });
        } else { navigate(h); clickPlay(tok, h, 0); }
    }

    private void clickPlay(final int tok, final String h, final int n) {
        js(TRACK_PAGE_PLAY_JS.replace("__H__", JSONObject.quote(h)), new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != playToken) return;
            if (v != null && v.contains("\"ok\"")) {
                // The hidden page is now the track's: bring back the page the open list was read from.
                if (detailOpen && detailHref != null && !detailHref.isEmpty()) main.postDelayed(new Runnable() { @Override public void run() { if (tok == playToken) navigate(detailHref); } }, 900);
                return;
            }
            if (n < 40) main.postDelayed(new Runnable() { @Override public void run() { clickPlay(tok, h, n + 1); } }, 250);
        } });
    }

    private void skeleton(LinearLayout box) {
        clearBox(box);
        for (int i = 0; i < 7; i++) {
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));
            View art = new View(activity);
            art.setBackground(round(CHIP, 4));
            row.addView(art, new LinearLayout.LayoutParams(dp(56), dp(56)));
            LinearLayout col = new LinearLayout(activity);
            col.setOrientation(LinearLayout.VERTICAL);
            View l1 = new View(activity), l2 = new View(activity);
            l1.setBackground(round(CHIP, 4));
            l2.setBackground(round(SKELETON, 4));
            col.addView(l1, new LinearLayout.LayoutParams(dp(180 - i * 9), dp(12)));
            LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(dp(110), dp(10));
            p2.topMargin = dp(8);
            col.addView(l2, p2);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.leftMargin = dp(12);
            row.addView(col, cp);
            android.view.animation.AlphaAnimation pulse = new android.view.animation.AlphaAnimation(1f, 0.4f);
            pulse.setDuration(Look.SHIMMER_MS / 2); // one way of the loop: a full fade out and back takes the APK's shimmer period
            pulse.setRepeatMode(android.view.animation.Animation.REVERSE);
            pulse.setRepeatCount(android.view.animation.Animation.INFINITE);
            row.startAnimation(pulse);
            box.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    /** What the native cache file held, each key read on its own: one damaged value costs only itself. */
    static final class Restored {
        JSONArray library, recent; JSONObject sres; final java.util.LinkedHashMap<String, JSONObject> details = new java.util.LinkedHashMap<String, JSONObject>();
        int bad; // keys present but unreadable (left untouched in the file until that data is next saved)
        String badKeys = ""; // their names only (never their content): which entry a restore could not read
    }
    static Restored restore(java.util.Map<String, ?> c) {
        Restored r = new Restored();
        Object o;
        if ((o = c.get("library")) instanceof String) try { r.library = new JSONArray((String) o); } catch (Exception e) { r.bad++; r.badKeys += "library "; }
        if ((o = c.get("recent")) instanceof String) try { r.recent = new JSONArray((String) o); } catch (Exception e) { r.bad++; r.badKeys += "recent "; }
        if ((o = c.get("sres")) instanceof String) try { r.sres = new JSONObject((String) o); } catch (Exception e) { r.bad++; r.badKeys += "sres "; }
        if ((o = c.get("details")) instanceof String) try { int skipped = detailsParse((String) o, r.details); r.bad += skipped; if (skipped > 0) r.badKeys += "details(" + skipped + " page(s)) "; } catch (Exception e) { r.bad++; r.badKeys += "details(parse) "; }
        return r;
    }
    /** Version of the formats of the two native pref files. Bump it with a step in migrate(); formats only gain optional fields so far (v0 = files written before the stamp existed). */
    static final int SCHEMA = 1;
    /** Schema to stamp after reading `from`: never lowers a newer one (a downgrade keeps the newer data as is), never deletes. v0 -> v1 needs no conversion: every reader uses opt*() defaults. */
    static int migrate(int from) { return Math.max(from, SCHEMA); }

    private void restoreCache() {
        try {
            int from = uiCache().getInt("schema", 0);
            if (from < SCHEMA) uiCache().edit().putInt("schema", migrate(from)).apply();
        } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "schema stamp skipped: " + e.getClass().getSimpleName()); }
        Restored r;
        try { r = restore(uiCache().getAll()); } catch (Exception e) { android.util.Log.w("MelodixNativeUi", "cache unreadable, ignored: " + e.getClass().getSimpleName()); return; }
        if (r.library != null) libItems = r.library;
        if (r.recent != null) recents = r.recent;
        if (r.sres != null) searchCache = r.sres;
        detailCache.putAll(r.details);
        // counts only, no content: the smoke reads this line after an update to prove the previous version's data was read back
        android.util.Log.i("MelodixNativeUi", "cache restored details=" + r.details.size() + " library=" + (r.library == null ? 0 : r.library.length()) + " recent=" + (r.recent == null ? 0 : r.recent.length())
                + " home=" + (cacheStr("home") == null ? 0 : 1) + " played=" + history("played").length() + " viewed=" + history("viewed").length() + " unreadable=" + r.bad + (r.bad > 0 ? " keys=[" + r.badKeys.trim() + "]" : ""));
    }

    private boolean saveDetailsQueued;
    // Saved copy: the JSON text of each page is made on the main thread only for a page that is new or marked dirty (cost of that one page); the other pages keep their last text.
    // The texts are immutable Strings: the worker thread only concatenates them (assembleDetails) and writes, so nothing mutable is shared across threads.
    private final java.util.HashMap<String, Object[]> detailText = new java.util.HashMap<String, Object[]>(); // href -> {JSONObject serialised, String json}; main thread only
    private final java.util.HashSet<String> detailDirty = new java.util.HashSet<String>(); // pages changed since their text was made; main thread only
    private long saveSeq; // main thread only
    private final SeqWriter detailWriter = new SeqWriter();
    private final SeqWriter.Sink detailSink = new SeqWriter.Sink() { @Override public void put(String json) { saveCache("details", json); } };
    private java.util.concurrent.ExecutorService saveExec; // one thread: writes run in the order they were queued
    private final Runnable saveDetailsRun = new Runnable() { @Override public void run() { saveDetailsQueued = false; saveDetailsNow(false); } };
    /** Coalesced: several page reads within 2 s save once. The page `href` changed (its text is made again); the others are kept as they are. */
    private void saveDetails(String href) {
        detailDirty.add(href);
        if (saveDetailsQueued) return;
        saveDetailsQueued = true;
        main.postDelayed(saveDetailsRun, 2000);
    }
    /** Pause/stop: a pending save is done now (a killed process must not lose the last read). */
    private void flushDetails() {
        if (!saveDetailsQueued && detailDirty.isEmpty()) return;
        main.removeCallbacks(saveDetailsRun); saveDetailsQueued = false;
        saveDetailsNow(true);
    }
    /** The saved pages that are no longer in the memory cache, as many as still fit under the cap once the cached ones are counted. */
    static java.util.List<String> savedExtras(java.util.Set<String> cached, java.util.Set<String> textKeys, int cap) {
        java.util.List<String> r = new java.util.ArrayList<String>();
        for (String k : textKeys) { if (cached.size() + r.size() >= cap) break; if (!cached.contains(k)) r.add(k); }
        return r;
    }
    private void saveDetailsNow(boolean now) {
        // The cache is in access order: the last entries are the most recent pages. Keep those 30 (a copy of the entries, so reading them does not change the order).
        java.util.List<java.util.Map.Entry<String, JSONObject>> l = new java.util.ArrayList<java.util.Map.Entry<String, JSONObject>>(detailCache.entrySet());
        final java.util.List<String[]> pages = new java.util.ArrayList<String[]>();
        java.util.HashSet<String> live = new java.util.HashSet<String>();
        for (int i = Math.max(0, l.size() - 30); i < l.size(); i++) {
            String href = l.get(i).getKey(); JSONObject o = l.get(i).getValue();
            Object[] c = detailText.get(href);
            if (c == null || c[0] != o || detailDirty.contains(href)) { String t = o.toString(); if (t == null) continue; c = new Object[] { o, t }; detailText.put(href, c); }
            live.add(href); pages.add(new String[] { href, (String) c[1] });
        }
        // Pages the memory trim dropped from detailCache stay saved: their serialised text is still here. Without this, the first save after a trim rewrote the
        // file with only the pages read since, and every other saved copy was lost.
        for (String extra : savedExtras(live, detailText.keySet(), 30)) { Object[] c = detailText.get(extra); if (c != null) { live.add(extra); pages.add(new String[] { extra, (String) c[1] }); } }
        detailText.keySet().retainAll(live); detailDirty.clear();
        final long seq = ++saveSeq;
        if (now) { detailWriter.write(seq, assembleDetails(pages), detailSink); return; }
        if (saveExec == null) saveExec = java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
            @Override public Thread newThread(Runnable r) { Thread t = new Thread(r, "melodix-save"); t.setDaemon(true); return t; } });
        saveExec.execute(new Runnable() { @Override public void run() { try { detailWriter.write(seq, assembleDetails(pages), detailSink); } catch (Throwable t) { android.util.Log.w("MelodixNativeUi", "saved copy not written: " + t.getClass().getSimpleName()); } } });
    }

    private void styleChips() {
        for (int i = 0; i < libraryChips.getChildCount(); i++) {
            TextView c = (TextView) libraryChips.getChildAt(i);
            boolean on = startsWithAny((String) c.getTag(), libFilter);
            styleChip(c, on);
        }
    }

    /** The library rows whose Spotify link starts with the prefix ("/album/"...); every row for an empty prefix. */
    static boolean startsWithAny(String h, String prefixes) {
        for (String p : prefixes.split(",")) if (!p.isEmpty() && h.startsWith(p)) return true;
        return false;
    }

    /** The kinds filter with one kind switched on or off (several can be on together, e.g. "/playlist/,/album/"). */
    static String toggleKind(String filter, String kind) {
        StringBuilder b = new StringBuilder();
        boolean had = false;
        for (String p : filter.split(",")) {
            if (p.isEmpty()) continue;
            if (p.equals(kind)) { had = true; continue; }
            if (b.length() > 0) b.append(',');
            b.append(p);
        }
        if (!had) { if (b.length() > 0) b.append(','); b.append(kind); }
        return b.toString();
    }

    static JSONArray filterLibraryItems(JSONArray items, String prefix) {
        JSONArray out = new JSONArray();
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject r = items.optJSONObject(i);
            if (r != null && (prefix.isEmpty() || startsWithAny(r.optString("h"), prefix))) out.put(r);
        }
        return out;
    }

    private static String norm(String x) {
        return java.text.Normalizer.normalize(x == null ? "" : x, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT).trim();
    }

    /** Library rows whose title or creator contains the query (accents and case ignored); all of them for an empty query. */
    static JSONArray searchLibraryItems(JSONArray items, String q) {
        String n = norm(q);
        if (n.isEmpty()) return items;
        JSONArray out = new JSONArray();
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject r = items.optJSONObject(i);
            if (r != null && (norm(r.optString("t")).contains(n) || norm(r.optString("s")).contains(n))) out.put(r);
        }
        return out;
    }

    /** The picture of an artist page: the page's own og:image when its description shows it belongs to this page, else the card's picture. */
    static String artistImage(JSONObject o, JSONObject hint) {
        String name = o.optString("name"), desc = o.optString("desc"), og = o.optString("ogimg");
        if (!og.isEmpty() && !name.isEmpty() && norm(desc).contains(norm(name))) return og;
        String img = o.optString("provisional").equals("true") ? o.optString("image") : "";
        if (!img.isEmpty()) return img;
        return hint == null ? "" : hint.optString("image");
    }

    /** The subtitle with the item's kind added, unless the subtitle already says it ("Playlist · Alice" + Playlist stays as it is). */
    static String subtitleWithKind(String sub, String kind) {
        if (kind == null || kind.isEmpty()) return sub;
        if (sub == null || sub.isEmpty()) return kind;
        for (String part : sub.split("\u00b7")) if (norm(part).equals(norm(kind))) return sub;
        return sub + " \u00b7 " + kind;
    }

    /** The creator in a library subtitle such as "Playlist · Alice" or "Album · Bob": what follows the last "·" (the whole text when none). */
    static String creatorOf(String sub) {
        if (sub == null) return "";
        int i = sub.lastIndexOf('\u00b7');
        return (i < 0 ? sub : sub.substring(i + 1)).trim();
    }

    /** "recent" keeps Spotify's own order; "alpha" sorts by title; "creator" by the subtitle (creator, artist) then title. */
    static JSONArray sortLibraryItems(JSONArray items, final String mode) {
        if (items == null || "recent".equals(mode) || items.length() < 2) return items;
        java.util.ArrayList<JSONObject> l = new java.util.ArrayList<JSONObject>();
        for (int i = 0; i < items.length(); i++) { JSONObject r = items.optJSONObject(i); if (r != null) l.add(r); }
        java.util.Collections.sort(l, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                int c = "creator".equals(mode) ? norm(creatorOf(a.optString("s"))).compareTo(norm(creatorOf(b.optString("s")))) : 0;
                return c != 0 ? c : norm(a.optString("t")).compareTo(norm(b.optString("t")));
            }
        });
        JSONArray out = new JSONArray();
        for (JSONObject r : l) out.put(r);
        return out;
    }

    /** True when Spotify's home shows its login button and no signed-in widget (the account is not connected). */
    private boolean signedOut() { return sess == 2; }

    private boolean wasIn;       // the user widget was seen in this run (a later login button = expiry, not a first sign-in)
    private int outStreak;       // consecutive reads showing the login button while connected
    private int sess;            // sessionState of the last real read of Spotify's page
    private boolean pageBroken;  // Spotify's own "Something went wrong" page is showing in the hidden WebView
    private int reloadTries;
    private long nextReloadAt;

    private static final String DEAD_MSG = "La page Spotify ne r\u00e9pond plus. Appuyez sur R\u00e9essayer pour la recharger.";
    private static final String BROKEN_MSG = "Spotify n\u2019a pas charg\u00e9 sa page (\u00ab Something went wrong \u00bb). Appuyez sur R\u00e9essayer pour recharger.";

    /** Called each tick with the page's own verdict: shows the honest message once, reloads with a back-off (3 tries), then waits for Réessayer. */
    private String brokenMsg = BROKEN_MSG;
    private long nullSince, regainAt;
    private long healthyAt;
    static boolean healedLongEnough(long healthyAt, long now) { return healthyAt != 0 && now - healthyAt >= 60000; }
    private void pageHealth(boolean broken) {
        if (!broken) {
            long t = android.os.SystemClock.uptimeMillis();
            // The page just recovered: sess was zeroed when it broke, so the old test (sess != 0) kept the counter forever and, after three episodes in a long
            // session, automatic reloads stopped for good. The counter now restarts after the page has stayed healthy for a minute (a page that flaps keeps its count).
            if (pageBroken) { pageBroken = false; healthyAt = t; if (sess != 0) reloadTries = 0; }
            else if (reloadTries > 0 && healedLongEnough(healthyAt, t)) reloadTries = 0;
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (!pageBroken) {
            pageBroken = true; sess = 0; nextReloadAt = now + reloadBackoffMs(reloadTries);
            diag("Accueil", "erreur", 0, "page Spotify", "", brokenMsg, "");
            diag("Biblioth\u00e8que", "erreur", 0, "page Spotify", "", brokenMsg, "");
            refreshAccount();
            if (homeContent != null && TAB_HOME.equals(tab)) { clearBox(homeContent); homeContent.addView(homeHeader()); homeNoticeShown = false; homeSkelFrom = -1; stallNotice(); } // the header stays: the notice is not the whole screen
            else if (libraryRows != null && libItems == null && TAB_LIBRARY.equals(tab)) { clearBox(libraryRows); libraryRows.addView(errorBlock("Biblioth\u00e8que", brokenMsg)); }
            return;
        }
        long wait = reloadBackoffMs(reloadTries);
        if (wait >= 0 && now >= nextReloadAt) { reloadTries++; nextReloadAt = now + reloadBackoffMs(reloadTries); reloadPage(); }
    }

    private void reloadPage() { holdPlay = holdShuffle = holdRepeat = holdFav = 0; seekUntil = 0; WebView w = web(); if (w != null) w.reload(); } // a press made before the reload cannot hold a state after it

    private void probeCreate() {
        if (newPlaylistChip == null || android.os.SystemClock.uptimeMillis() - capsProbedAt < 30000) return;
        capsProbedAt = android.os.SystemClock.uptimeMillis();
        js(CAPS_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject c = parse(v);
            newPlaylistChip.setVisibility(c != null && c.optBoolean("plCreate") && !signedOut() ? View.VISIBLE : View.GONE);
            if (createTab != null) createTab.setVisibility(newPlaylistChip.getVisibility());
        } });
    }

    private void createPlaylistDialog() {
        promptName("Nouvelle playlist", "", "Créer", new TextAction() { @Override public void run(final String n) {
                    toast("Création…");
                    engineOp("P.RootlistAPI.createPlaylist(" + JSONObject.quote(n) + ")", new OpDone() { @Override public void done(boolean ok, JSONObject r) {
                        if (ok) { toast("Playlist « " + n + " » créée"); loadLibrary(true); }
                        else toast("Spotify a refusé : " + r.optString("e"));
                    } });
                } });
    }

    /** The explicit French message of a library list that ends empty (nothing when rows are shown): a search, a kind filter, or an empty library. */
    static String libraryEmptyMsg(int shown, String query, String filter) {
        if (shown > 0) return "";
        if (query != null && !query.trim().isEmpty()) return "Aucun r\u00e9sultat pour \u00ab " + query.trim() + " \u00bb dans votre biblioth\u00e8que.\nEssayez avec une autre orthographe ou un autre mot-cl\u00e9.";
        if (filter != null && !filter.isEmpty()) return "Aucun \u00e9l\u00e9ment de ce type dans votre biblioth\u00e8que.";
        return "Votre biblioth\u00e8que est vide.\nGardez vos favoris pour les \u00e9couter quand vous voulez.";
    }

    private void renderLibrary() {
        diag("Titres likés", libItems != null && !signedOut() ? "ok" : "vide", libItems != null && !signedOut() ? 1 : 0, "entrée locale ajoutée à la bibliothèque lue", "",
                signedOut() ? "compte non connecté : entrée absente (volontaire)" : libItems == null ? "bibliothèque non encore lue" : "", "");
        probeCreate();
        styleChips();
        if (sortChip != null) sortChip.setText("Tri : " + ("alpha".equals(libSort) ? "A-Z" : "creator".equals(libSort) ? "Créateur" : "Récent")); // also while nothing is loaded
        if (libItems == null) return;
        JSONArray shown = sortLibraryItems(searchLibraryItems(filterLibraryItems(libItems, libFilter), libQuery), libSort);
        if (sortChip != null) sortChip.setText("Tri : " + ("alpha".equals(libSort) ? "A-Z" : "creator".equals(libSort) ? "Créateur" : "Récent"));
        if (libFilter.isEmpty() && libQuery.trim().isEmpty() && libItems.length() > 0 && !signedOut() && "recent".equals(libSort)) {
            // Favourites first: Spotify's own "Liked Songs" page, read like any playlist page.
            try {
                JSONArray withLiked = new JSONArray().put(new JSONObject().put("t", "Titres likés").put("s", "Playlist · vos favoris").put("h", "/collection/tracks").put("i", ""));
                for (int i = 0; i < shown.length(); i++) if (!"/collection/tracks".equals(shown.optJSONObject(i).optString("h"))) withLiked.put(shown.optJSONObject(i));
                shown = withLiked;
            } catch (Exception ignored) { }
        }
        if (libGrid) renderGrid(libraryRows, shown); else { renderRows(libraryRows, shown); describeRows(libraryRows); }
        shown("library");
        libraryStatus.setText(shown.length() > 0 ? libraryCountLine(shown.length()) : libraryEmptyMsg(0, libQuery, libFilter));
    }

    private long libFetchedAt, homeReadAt;

    private void loadLibrary() { loadLibrary(false); }

    /** force=false: a list read less than 45 s ago is only shown again, no new navigation of Spotify's page. */
    private void loadLibrary(boolean force) {
        android.util.Log.i("MelodixNativeUi", "loadLibrary resets detailOpen");
        homeScanTok++; lease.tryAcquire("lib", PageLease.USER, now(), 300000);
        detailOpen = false; detailReading = false; setWebPrerender(false);
        playAfterRenderHref = null; // a pending play does not follow the user to the library
        final int tok = ++libToken;
        clearBox(libraryRows);
        libraryChips.setVisibility(View.VISIBLE);
        if (libraryTools != null) libraryTools.setVisibility(View.VISIBLE);
        libraryHead.setVisibility(View.VISIBLE);
        detailBar.setVisibility(View.GONE); detailBarAlpha = 0f;
        rest(libraryPane);
        libraryPane.setBackgroundColor(BG);
        libraryStatus.setText("");
        openedAt = android.os.SystemClock.uptimeMillis();
        if (libItems != null) renderLibrary();
        else if (signedOut()) {
            libraryStatus.setText("Connectez-vous \u00e0 Spotify pour voir votre biblioth\u00e8que.");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = dp(8); // the pane already pads its sides: the button lines up with the text above it
            libraryRows.addView(loginButton(), lp);
        }
        else skeleton(libraryRows);
        boolean fresh = !force && libItems != null && android.os.SystemClock.uptimeMillis() - libFetchedAt < Look.refreshMs(45000, dataSaver);
        if (!fresh) { diagStart("Bibliothèque"); navigate("/collection"); pollLibrary(tok); }
    }

    private int libReadSeq, libReadingTok = -1; // one id per library read; the token of the read still running, -1 when none

    private void pollLibrary(final int tok) {
        libReadingTok = tok;
        pollLibrary(tok, ++libReadSeq, android.os.SystemClock.uptimeMillis(), -1, 0, 0);
    }

    /** Spotify's library list is virtualised: scrolls it step by step (LIBRARY_JS keeps every item seen) and shows the items as they
     *  come, until the real end (the bottom, and no new item for several steps). No count cap: only a time limit as a safety net. */
    private void pollLibrary(final int tok, final int rid, final long t0, final int lastN, final int still, final int idle) {
        if (dead()) return; // activity gone: no more work
        js(LIBRARY_JS.replace("__ID__", String.valueOf(rid)), new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                if (tok != libToken) return;
                final long spent = android.os.SystemClock.uptimeMillis() - t0;
                JSONObject o = parse(v);
                JSONArray a = o == null ? null : o.optJSONArray("items");
                final int n = a == null ? 0 : a.length();
                final boolean found = a != null && (n > 0 || o.optBoolean("lib"));
                if (!found) {
                    if (spent < 16000) { main.postDelayed(new Runnable() { @Override public void run() { pollLibrary(tok, rid, t0, lastN, still, idle); } }, 250); return; }
                    if (libReadingTok == tok) { libReadingTok = -1; if (!TAB_LIBRARY.equals(tab)) lease.release("lib"); }
                    libPull.done();
                    diag("Bibliothèque", "erreur", 0, "page Spotify /collection (WebView)",
                            "aucune ligne lue après 16 s", signedOut() ? "compte non connecté : pas de bibliothèque" : "page non chargée ou structure changée", String.valueOf(v));
                    if (libItems == null && !signedOut()) { clearBox(libraryRows); libraryRows.addView(errorBlock("Bibliothèque", "Votre biblioth\u00e8que n\u2019a pas pu \u00eatre lue (page non charg\u00e9e, vide ou structure chang\u00e9e).")); }
                    return;
                }
                final int nextStill = o.optBoolean("moved") ? 0 : still + 1;
                final int nextIdle = n == lastN ? idle + 1 : 0; // steps since the last new item
                int total = o.optInt("total", 0); // the list's aria-rowcount, 0 when absent: it only shortens the wait at the end
                boolean atEnd = o.optBoolean("bottom") && nextStill >= 3 && nextIdle >= (total > 0 && n >= total ? 6 : 25);
                boolean timeUp = spent > 300000; // safety net only: 5 min
                boolean done = atEnd || timeUp;
                // a refresh does not shrink the list on screen while it is read: partial reads show only when they add items
                boolean keep = libItems != null && !acceptLibraryRead(n, libItems.length(), atEnd); // a time-limited short read never shrinks the list
                if (!keep && (n != lastN && (libItems == null || n > libItems.length() || done) || done && libItems != null && !a.toString().equals(libItems.toString()))) {
                    libItems = a; renderLibrary();
                }
                if (!done) {
                    diag("Bibliothèque", "en cours", n, "page Spotify /collection (WebView)", "", "lecture par défilement : " + n + " éléments lus", "");
                    main.postDelayed(new Runnable() { @Override public void run() { pollLibrary(tok, rid, t0, n, nextStill, nextIdle); } }, 400);
                    return;
                }
                if (libReadingTok == tok) { libReadingTok = -1; if (!TAB_LIBRARY.equals(tab)) lease.release("lib"); }
                libPull.done();
                libFetchedAt = android.os.SystemClock.uptimeMillis();
                if (libItems != null) saveCache("library", libItems.toString());
                if (total > 0 && n < total - 3) toast("Biblioth\u00e8que incompl\u00e8te : " + n + " \u00e9l\u00e9ments lus sur " + total + " annonc\u00e9s"); // a few rows are folders/headers, so a small gap is normal
                diag("Bibliothèque", "ok", n, "page Spotify /collection (WebView)", "", atEnd
                        ? "bibliothèque lue jusqu’au bout : " + n + " éléments" + (total > 0 ? ", total de la liste : " + total : "")
                        : "lecture arrêtée après 5 min : " + n + " éléments lus", "");
            }
        });
    }

    // Playlist / album detail, native: Spotify's own page is loaded in the hidden WebView and its real tracks are read.
    static final int BACK_SHEET = 0, BACK_FULL = 1, BACK_SETTINGS = 2, BACK_DETAIL = 3, BACK_HOME = 4, BACK_EXIT = 5;
    /** Which layer a Back press closes. A layer already sliding out (closing) is gone: a second quick Back goes to the layer under it. */
    static int backLayer(boolean sheet, boolean sheetClosing, boolean full, boolean fullClosing, boolean settings, boolean detail, boolean home) {
        if (sheet && !sheetClosing) return BACK_SHEET;
        if (full && !fullClosing) return BACK_FULL;
        if (settings) return BACK_SETTINGS;
        if (detail) return BACK_DETAIL;
        return home ? BACK_EXIT : BACK_HOME;
    }
    private boolean sheetClosing, fullClosing; // exit animation running: still VISIBLE, already closed for Back

    private boolean handleBack() {
        if (lyricsPane != null && lyricsPane.getVisibility() == View.VISIBLE) { closeLyrics(); return true; }
        android.util.Log.i("MelodixNativeUi", "handleBack detailOpen=" + detailOpen);
        int layer = backLayer(sheetShown(), sheetClosing, fullPane.getVisibility() == View.VISIBLE, fullClosing, settingsScroll.getVisibility() == View.VISIBLE, detailOpen, TAB_HOME.equals(tab));
        if (layer == BACK_SHEET) { hideSheet(); return true; }
        if (layer == BACK_FULL) { showFull(false); return true; }
        if (layer == BACK_SETTINGS) { settingsBack(); return true; }
        if (detailOpen) {
            saveScroll(); // the page being left keeps its scroll for a later Back to it
            String prev = backStack.pop(tab);
            if (prev != null) { scrollRestoreKey = prev; openDetail(prev); return true; } // one level up, swapped in place (no fade), from detailCache when read
            if (detailReading) diagPlaylistRead(detailHref, "en cours", detailTotalSeen, 0, "page quittée par l’utilisateur pendant la lecture"); detailOpen = false; detailReading = false; // leaving a page mid-read abandons that read: its state must not stay "reading"
            lease.release("detail"); setWebPrerender(false); hideSticky(); // a read left mid-way must not keep the hidden page laid out
            saveNav(); // the page was closed: a relaunch must not reopen it
            playAfterRenderHref = null; // a play asked before the page was read does not follow the user to another screen
            // The root is put back opaque UNDER the page and the page peels away over it: never both semi-transparent at once.
            if (TAB_SEARCH.equals(tab)) { // back to the results the user came from
                rest(searchPane);
                searchPane.setVisibility(View.VISIBLE);
                exit(libraryPane, new Runnable() { @Override public void run() { libraryPane.setVisibility(View.GONE); rest(libraryPane); } });
            } else if (TAB_HOME.equals(tab)) { // back to the home page the user came from
                rest(pageArea);
                pageArea.setVisibility(View.VISIBLE);
                exit(libraryPane, new Runnable() { @Override public void run() { libraryPane.setVisibility(View.GONE); rest(libraryPane); } });
            } else { suppressStagger = true; loadLibrary(); restoreScroll("lib-root"); } // the list is the same pane: content swapped in place, scroll found again
            return true;
        }
        if (!TAB_HOME.equals(tab)) { selectTab(TAB_HOME); return true; }
        return false;
    }

    /** A second tap on the page already shown (or opening) within 700 ms is a double tap: it must not reload, restack or re-animate. */
    static boolean isDoubleOpen(boolean detailOpen, boolean restore, String href, String shown, long now, long openedAt) {
        return detailOpen && !restore && href != null && href.equals(shown) && now - openedAt < 700;
    }

    /** Whether a saved copy opens with the very same three titles as the copy of another page: an older build could save the previous playlist's rows under the new address. */
    static boolean sameOpening(JSONArray a, JSONArray b) {
        if (a == null || b == null || a.length() < 3 || b.length() < 3) return false;
        for (int i = 0; i < 3; i++) { JSONObject x = a.optJSONObject(i), y = b.optJSONObject(i); if (x == null || y == null || x.optString("t").isEmpty() || !x.optString("t").equals(y.optString("t"))) return false; }
        return true;
    }
    private boolean polluted(String href, JSONObject c) {
        JSONArray mine = c.optJSONArray("items");
        for (java.util.Map.Entry<String, JSONObject> e : detailCache.entrySet()) if (!e.getKey().equals(href) && e.getValue() != null && sameOpening(mine, e.getValue().optJSONArray("items"))) return true;
        return false;
    }
    private void openDetail(final String href) {
        if (href != null && (href.startsWith("/user/") || href.startsWith("/audiobook/"))) { toast(href.startsWith("/user/") ? "Les profils ne sont pas encore pris en charge dans Melodix" : "Les livres audio ne sont pas encore pris en charge dans Melodix"); return; }
        if (isDoubleOpen(detailOpen, tabRestore, href, detailHref, android.os.SystemClock.uptimeMillis(), openedAt)) return;
        homeScanTok++; lease.tryAcquire("detail", PageLease.USER, now(), 180000); // a page read takes the hidden page: the home scan stops
        js(NET_HOOK_JS, null); // before the page's first request for this playlist's titles
        detailReading = readsWholeList(href);
        root.requestFocus(); // the Android back key reaches the native layer only while it holds the focus
        // A search leaves the soft keyboard open: close it, so the first Back goes to the detail instead of the keyboard.
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
        final boolean wasDetail = detailOpen || tabRestore; // a page is already shown: its content is swapped in place, the pane is not faded again
        final boolean restoreScroll = href.equals(scrollRestoreKey);
        scrollRestoreKey = null;
        suppressStagger = wasDetail || restoreScroll; // a page opened from a root fades its rows in once; a swap or a Back does not
        saveScroll();
        backStack.open(tab, href, !detailOpen);
        if (!href.equals(playAfterRenderHref)) playAfterRenderHref = null; // another page: a pending play does not follow it
        hideSticky(); // a new page starts at its top: no bar until it is scrolled
        detailOpen = true;
        detailHref = href; // BEFORE saveNav: it saved the previous page (or none in a fresh process), so a relaunch restored the wrong page
        saveNav();
        android.util.Log.i("MelodixNativeUi", "openDetail set true href=" + href);
        String dscreen = diagScreenOf(href);
        if (!dscreen.isEmpty()) { diagStart(dscreen); diagHrefs.put(dscreen, href); diag(dscreen, "en cours", 0, "page Spotify " + href.split("\\?")[0] + " (WebView)", "", "chargement en cours : 0 s", ""); }
        setWebPrerender(true);
        js("window.__mlStarted=0;window.__mbStarted=0;window.__msPath=''", null);
        // The detail is shown in the library pane; from the search or the home, it slides over them.
        libraryPane.setBackgroundColor(BG);
        libraryPane.setVisibility(View.VISIBLE);
        if (Transition.open(wasDetail) == Transition.COVER) {
            // The root stays visible under the sliding page and is hidden only once covered: no dark gap in between.
            coverIn(libraryPane, dp(40), new Runnable() { @Override public void run() {
                if (detailOpen) { pageArea.setVisibility(View.GONE); searchPane.setVisibility(View.GONE); }
            } });
        } else {
            rest(libraryPane);
            pageArea.setVisibility(View.GONE);
            searchPane.setVisibility(View.GONE);
        }
        if (libraryTools != null) libraryTools.setVisibility(View.GONE);
        libraryChips.setVisibility(View.GONE); // the filters and the list's title belong to the list, not to an album or playlist page
        libraryHead.setVisibility(View.GONE);
        final int tok = ++libToken;
        clearBox(libraryRows);
        libraryStatus.setText("");
        openedAt = android.os.SystemClock.uptimeMillis();
        waitNoteShown = false;
        if (isQueue(href)) { queueNav = 0; queueBtn = false; queueExpanded = false; queueAnimated = false; renderQueue(queueFallbackObj()); js("window.__mq=null", null); navigate(href); readQueueLater(tok, openedAt, -1, 0, 0); return; } // the queue has its own reader
        JSONObject cached = detailCache.get(href);
        if (cached != null && polluted(href, cached)) { detailCache.remove(href); detailFull.remove(href); cached = null; android.util.Log.i("MelodixNativeUi", "saved copy of " + href + " dropped: same first titles as another page (read while the page still showed the previous list)"); }
        JSONObject hint = hints.get(href);
        if (cached != null) { renderDetail(cached, cached.optJSONArray("items")); if (restoreScroll) restoreScroll(href); }
        else if (hint != null) { // the page's own header at once (from the card), its tracks follow
            renderDetail(hint, new JSONArray());
            android.util.Log.i("MelodixNativeUi", "detail provisional ms=" + (android.os.SystemClock.uptimeMillis() - openedAt) + " href=" + href);
        }
        else skeleton(libraryRows);
        // The page shown before this one is not this detail: remember its content, and reject it while the URL already changed
        // but the content did not (JS calls run in order: this read happens before the navigation).
        detailStaleReady = false;
        js(detailJs(href), new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != libToken) return;
            detailStaleKey = staleKey(parse(v), href);
            detailStaleReady = true;
        } });
        navigate(href);
        main.postDelayed(new Runnable() { @Override public void run() { detailPollT0 = android.os.SystemClock.uptimeMillis(); pollDetail(tok, href, 0); } }, 300);
    }

    /** Pages whose whole track list is read by scrolling (TRACK_SCROLL_JS): playlists, albums, the queue, Liked Songs, and any
     *  linkless list except an artist's (its popular tracks are a fixed short list read by ARTIST_JS). */
    static boolean fullTrackRead(String href, JSONArray a) {
        String h = href.split("\\?")[0];
        if (h.startsWith("/artist/")) return false;
        return h.startsWith("/playlist/") || h.startsWith("/album/") || h.startsWith("/queue") || h.equals("/collection/tracks")
                || (a.optJSONObject(0) != null && a.optJSONObject(0).optString("h").isEmpty());
    }

    /** Polls of a detail page: 250 ms each, so 720 is about 3 minutes of waiting for Spotify's own answer. */
    static final int DETAIL_TRIES = 720;
    /** The wait for a page is bounded by wall-clock time (a slow js() round trip or a stale-read phase must not shorten or stretch it). */
    static final long DETAIL_BUDGET_MS = DETAIL_TRIES * 250L;
    static boolean pollExpired(long t0, long now) { return now - t0 >= DETAIL_BUDGET_MS; }
    private long detailPollT0;

    /** A Spotify browse page (a "Parcourir tout" category): shelves of playlists and albums, read by BROWSE_JS. */
    static boolean isBrowse(String href) { return href != null && (href.startsWith("/genre/") || href.startsWith("/section/")); }

    /** Reads a /show/ page (header + episodes, accumulated while it scrolls one step per call) or an /episode/ page (one item). */
    private static final String SHOW_JS = "(function(){var w=window,P=location.pathname,M=document.querySelector('main')||document.body;"
            + "function T(e){return (e&&e.textContent||'').replace(/\\s+/g,' ').trim()}"
            + "var isE=/^\\/episode\\//.test(P),isS=/^\\/show\\//.test(P);"
            + "var h1=M.querySelector('h1'),name=T(h1);"
            + "if(!(isE||isS)||!name)return JSON.stringify({path:P,items:[]});"
            + "var DUR=/^\\d+\\s*(h|hr|min|m|sec|s)\\b|^\\d+:\\d\\d(:\\d\\d)?$/i,DAT=/(jan|f[ée]v|feb|mar|avr|apr|mai|may|juin|jun|juil|jul|ao[uû]|aug|sep|oct|nov|d[ée]c|\\d{4}|hier|yesterday)/i;"
            + "function D(e){var s={},n=0;[].forEach.call(e.querySelectorAll('a[href^=\"/episode/\"]'),function(x){var k=x.getAttribute('href').split('?')[0];if(!s[k]){s[k]=1;n++}});return n}"
            + "function IMG(){var im=[].filter.call(M.querySelectorAll('img'),function(i){return i.src&&!i.closest('[role=row],[data-testid=tracklist-row],[data-testid=episode-row]')});return im.length?im[0].src:''}"
            + "function LONG(skip){var best='';[].forEach.call(M.querySelectorAll('[data-testid*=description],p,span,div'),function(e){if(e.children.length>3||(skip&&e.closest(skip)))return;var t=T(e);if(t.length>best.length&&t.length>60&&t.length<4000&&!e.contains(h1)&&!D(e))best=t});return best}"
            + "if(isE){var sa=M.querySelector('a[href^=\"/show/\"]'),dt='',du='';[].forEach.call(M.querySelectorAll('span,div,p'),function(e){if(e.children.length)return;var t=T(e);if(t.length>24||!t)return;if(!du&&DUR.test(t))du=t;else if(!dt&&/\\d/.test(t)&&DAT.test(t))dt=t});"
            + "return JSON.stringify({path:P,name:name,show:T(sa),showH:sa?sa.getAttribute('href').split('?')[0]:'',date:dt,dur:du,desc:LONG(),image:IMG(),items:[{h:P,t:name}]})}"
            + "function ER(){var seen={},out=[];[].forEach.call(M.querySelectorAll('a[href^=\"/episode/\"]'),function(a){var h=a.getAttribute('href').split('?')[0];if(seen[h])return;seen[h]=1;var p=a.closest('[data-testid=tracklist-row],[role=row],[data-testid=episode-row]');if(!p){p=a;while(p.parentElement&&p.parentElement!==M&&D(p.parentElement)<=1)p=p.parentElement}out.push({a:a,h:h,r:p})});return out}"
            + "var E=ER(),sc=null;if(E.length){var el=E[0].r.parentElement;while(el&&el!==document.body){if(el.scrollHeight>el.clientHeight+20&&/(auto|scroll)/.test(getComputedStyle(el).overflowY)){sc=el;break}el=el.parentElement}}"
            + "if(!sc)sc=document.scrollingElement||document.documentElement;"
            + "if(w.__msPath!==P){w.__msPath=P;w.__msOrder=[];w.__msMap={};sc.scrollTop=0}"
            + "E.forEach(function(x){if(w.__msMap[x.h])return;var A=(x.r.innerText||'').split('\\n').map(function(s){return s.trim()}).filter(Boolean),t=T(x.a)||A[0]||'',du='',dt='',ds='',pr='';"
            + "A.forEach(function(s){if(s===t)return;if(!du&&DUR.test(s))du=s;else if(!pr&&/(left|restant|termin|played|lu\\b)/i.test(s)&&s.length<30)pr=s;else if(!dt&&s.length<=24&&/\\d/.test(s)&&DAT.test(s))dt=s;else if(s.length>ds.length)ds=s});"
            + "var pb=x.r.querySelector('[role=progressbar]');if(pb&&!pr)pr=Math.round(100*(+pb.getAttribute('aria-valuenow')||0)/(+pb.getAttribute('aria-valuemax')||100))+'%';"
            + "var im=x.r.querySelector('img'),ri=(x.r.closest('[aria-rowindex]')||x.r).getAttribute('aria-rowindex');"
            + "w.__msMap[x.h]=1;w.__msOrder.push({h:x.h,t:t,d:dt,l:du,x:ds.slice(0,200),p:pr,i:im?im.src:'',r:ri?+ri:0})});"
            + "var before=sc.scrollTop;sc.scrollTop=before+Math.max(200,Math.floor(sc.clientHeight*0.8));var moved=sc.scrollTop>before,bottom=sc.scrollTop+sc.clientHeight>=sc.scrollHeight-4;"
            + "var tot=0;[].forEach.call(M.querySelectorAll('span,div,p'),function(e){if(tot||e.children.length)return;var m=/^(\\d[\\d\\s.,]*)\\s*(episodes?|épisodes?)\\b/i.exec(T(e));if(m)tot=parseInt(m[1].replace(/\\D/g,''),10)||0});"
            + "var fb=[].filter.call(M.querySelectorAll('button'),function(b){return /^(follow|following|suivre|suivi|abonn)/i.test(T(b))&&!b.closest('[role=row],[data-testid=tracklist-row],[data-testid=episode-row]')})[0],pu=M.querySelector('[data-testid=creator-link],a[href^=\"/publisher/\"]')||(h1&&h1.nextElementSibling);"
            + "return JSON.stringify({path:P,name:name,pub:T(pu).slice(0,80),desc:LONG(),image:IMG(),follow:fb?T(fb):'',total:tot,items:w.__msOrder,n:w.__msOrder.length,bottom:bottom,moved:moved})})()";

    /** A podcast page: a show (its episode list) or a single episode, read by SHOW_JS. */
    static boolean isShow(String href) { return href != null && (href.startsWith("/show/") || href.startsWith("/episode/")); }

    /** Safety limit of the whole-page read of a show; the read normally stops at the list's end or at the declared episode count. */
    static final long SHOW_READ_MS = 10 * 60 * 1000;

    /** Reads every episode of a show: each call keeps the new rows (by link) and scrolls one step; stops at the declared count,
     *  or at the bottom once nothing new came for 10 steps, or after SHOW_READ_MS. */
    private void collectShow(final int tok, final String href, final int lastN, final int still, final int idle, final long t0) {
        if (dead()) return;
        if (tok != libToken || !detailOpen) return;
        js(SHOW_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != libToken || !detailOpen) return;
            JSONObject c = parse(v);
            if (c != null && !href.split("\\?")[0].equals(c.optString("path"))) c = null;
            final int n = c == null ? lastN : Math.max(lastN, c.optInt("n"));
            if (c != null && c.optInt("n") > lastN) { detailCache.put(href, c); renderShow(c); }
            final int nextStill = c != null && c.optBoolean("moved") ? 0 : still + 1;
            final int nextIdle = n > lastN ? 0 : idle + 1;
            boolean all = c != null && c.optInt("total") > 0 && n >= c.optInt("total");
            boolean atEnd = c != null && c.optBoolean("bottom") && nextStill >= 3 && nextIdle >= 10;
            if (all || atEnd || android.os.SystemClock.uptimeMillis() - t0 > SHOW_READ_MS) { if (c != null && c.optInt("total") > n) toast("Liste incompl\u00e8te : " + n + " \u00e9pisodes lus sur " + c.optInt("total") + " annonc\u00e9s"); saveDetails(href); return; }
            main.postDelayed(new Runnable() { @Override public void run() { collectShow(tok, href, n, nextStill, nextIdle, t0); } }, 400);
        } });
    }

    /** The reader of a detail page: browse shelves, an artist's sections, or a playlist/album/liked-songs track list. */
    static String detailJs(String href) { return isShow(href) ? SHOW_JS : isBrowse(href) ? BROWSE_JS : href != null && href.startsWith("/artist/") ? ARTIST_JS : DETAIL_JS; }

    private boolean artistBusy;
    /** Clicks a control of the artist page, then re-reads the page until what it reports differs from {@code before} (6 reads, 600 ms apart).
     *  The view changes only from that read; unchanged (refused, signed out) is told with {@code refused}. */
    private void artistAct(final String href, String kind, String label, final boolean follow, final String before, final String refused) {
        if (artistBusy) return;
        artistBusy = true;
        final int tok = libToken;
        js(ARTIST_CLICK_JS + "(" + JSONObject.quote(kind) + "," + JSONObject.quote(label) + ")", new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                if (v == null || !v.contains("ok")) { artistBusy = false; toast(refused); return; }
                artistReread(tok, href, follow, before, refused, 0);
            }
        });
    }
    private void artistReread(final int tok, final String href, final boolean follow, final String before, final String refused, final int n) {
        main.postDelayed(new Runnable() { @Override public void run() {
            if (dead() || tok != libToken) { artistBusy = false; return; }
            js(ARTIST_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                JSONObject o = parse(v);
                JSONArray a = o == null ? null : o.optJSONArray("items");
                boolean ok = a != null && a.length() > 0 && href.split("\\?")[0].equals(o.optString("path"));
                if (ok && !artistKey(o, follow).equals(before)) {
                    artistBusy = false;
                    detailCache.put(href, o); saveDetails(href);
                    renderDetail(o, a);
                } else if (n < 5) artistReread(tok, href, follow, before, refused, n + 1);
                else { artistBusy = false; toast(refused); }
            } });
        } }, 600);
    }
    /** What the page reports for the clicked control: its follow state, or its chips and discography shelves. */
    private static String artistKey(JSONObject o, boolean follow) { return follow ? String.valueOf(o.opt("follow")) : o.optString("shelves") + o.optString("chips"); }

    private void pollDetail(final int tok, final String href, final int n) {
        if (dead()) return; // activity gone: no more work
        js(detailJs(href), new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                if (tok != libToken) return;
                final boolean expired = pollExpired(detailPollT0, android.os.SystemClock.uptimeMillis());
                JSONObject o = parse(v);
                JSONArray a = o == null ? null : o.optJSONArray("items");
                if (o != null && !href.split("\\?")[0].equals(o.optString("path"))) a = null; // still the previous page
                if (!detailStaleReady) {
                    if (!expired) { main.postDelayed(new Runnable() { @Override public void run() { pollDetail(tok, href, n + 1); } }, 100); return; }
                    detailStaleReady = true; // the reference read never answered: go on without the stale check, and let the budget decide
                }
                if (a != null && fingerprint(o).equals(detailStaleKey)) a = null; // the URL changed, the content did not yet
                if (a != null && a.length() > 0) {
                    diag(diagScreenOf(href), "ok", a.length(), "page Spotify " + href.split("\\?")[0] + " (WebView)", "", "", String.valueOf(v));
                    JSONObject saved = detailCache.get(href);
                    JSONArray savedItems = saved == null ? null : saved.optJSONArray("items");
                    if (savedItems != null && savedItems.length() > a.length()) {
                        // the saved copy holds more rows than this first read of the page: the read never replaces it (nothing drawn yet: the saved rows are drawn, not the shorter read);
                        // the scroll read corrects it if the playlist really changed
                        if (libraryRows.getChildCount() == 0) renderDetail(saved, savedItems);
                    } else {
                    JSONObject before = detailCache.put(href, o);
                    if (before == null || !before.toString().equals(o.toString())) saveDetails(href);
                    // Shown from the cache already and unchanged: no second render (no flicker).
                    if (before == null || !before.toString().equals(o.toString()) || libraryRows.getChildCount() == 0) renderDetail(o, a);
                    }
                    if (href.startsWith("/playlist/")) probePlaylistApi();
                    if (fullTrackRead(href, a))
                        main.postDelayed(new Runnable() { @Override public void run() { collectTracks(tok, href, 0, -1, 0, 0); } }, 500);
                    if (href.startsWith("/show/")) { final int got0 = a.length(); final long t0 = android.os.SystemClock.uptimeMillis(); main.postDelayed(new Runnable() { @Override public void run() { collectShow(tok, href, got0, 0, 0, t0); } }, 400); }
                    if (isBrowse(href)) { final int got = a.length(); final long t0 = android.os.SystemClock.uptimeMillis(); main.postDelayed(new Runnable() { @Override public void run() { collectBrowse(tok, href, got, 0, 0, t0); } }, 400); }
                    // Hypothesis kept to the read (no phone proof yet): a GONE WebView is a hidden page for Chromium (no animation frames), and
                    // Spotify's virtualised list may stop rendering the next rows; the real phone read of "Flex and chill" stalled at 26 of 51 with
                    // the scroller already at its bottom. So the page stays laid out (visible, alpha 0, no touch) until the whole list is read.
                    if (!detailReading) setWebPrerender(false);
                    if (href.equals(playAfterRenderHref)) {
                        playAfterRenderHref = null; playCtxHref = href;
                        js("(function(){var b=document.querySelector('[data-testid=play-button]');if(b){b.click();return 'ok';}return 'no-play-button';})()", null);
                    }
                    // An artist page still opening "Voir plus" or its sections: read it again for about 10 s.
                    if (href.startsWith("/artist/") && o.optBoolean("pending") && n < 40) main.postDelayed(new Runnable() { @Override public void run() { pollDetail(tok, href, n + 1); } }, 250);
                    return;
                }
                // Spotify can take minutes to render a playlist on a slow network: keep reading (rows show as soon as they exist),
                // and say how long it has been waiting, instead of giving up after about 16 s.
                if (n % 8 == 0 && (a == null || a.length() == 0) && detailOpen) { /* no loading message: the page shows its skeleton, then its rows */ }
                if (n % 4 == 0 && (a == null || a.length() == 0) && !diagScreenOf(href).isEmpty())
                    diag(diagScreenOf(href), "en cours", 0, "page Spotify " + href.split("\\?")[0] + " (WebView)", "", "chargement en cours : " + (n / 4) + " s", String.valueOf(v));
                if (expired && (a == null || a.length() == 0)) diag(diagScreenOf(href), "erreur", 0, "page Spotify " + href.split("\\?")[0] + " (WebView)",
                        "aucun titre lu après " + (DETAIL_BUDGET_MS / 1000) + " s", signedOut() ? "compte non connecté : Spotify ne livre les titres de cette page qu’après connexion (bouton Se connecter)" : "la page n'a pas livré de titres : réseau, session ou page différente", String.valueOf(v));
                if (expired && (a == null || a.length() == 0)) { setWebPrerender(false); readPageErr(href); }
                // About 15 s with no rows: say what is happening; the read goes on for minutes (DETAIL_TRIES) and replaces this when rows arrive.
                if (!waitNoteShown && android.os.SystemClock.uptimeMillis() - openedAt >= 15000 && (a == null || a.length() == 0) && detailOpen && (libraryRows.getChildCount() == 0 || !detailCache.containsKey(href))) {
                    waitNoteShown = true;
                    detailNote(href, "Contenu non lu depuis Spotify pour l\u2019instant : lecture en cours." + (signedOut() ? " Connectez-vous pour voir les titres." : ""), false);
                }
                if (!expired) main.postDelayed(new Runnable() { @Override public void run() { pollDetail(tok, href, n + 1); } }, 250);
                else if (libraryRows.getChildCount() == 0 || !detailCache.containsKey(href)) {
                    libraryStatus.setText(signedOut() ? "Connectez-vous à Spotify pour voir les titres de cette page." : "Contenu non lu depuis Spotify (d\u00e9lai d\u00e9pass\u00e9).");
                    // no placeholder rows pulsing for ever: a clear state and a way to try again
                    if (detailOpen) detailNote(href, signedOut() ? "Connectez-vous à Spotify pour voir les titres de cette page." : "Contenu non lu depuis Spotify (d\u00e9lai d\u00e9pass\u00e9).", true);
                }
            }
        });
    }

    /** Safety limit of the whole-page read of a browse page; the read normally stops at the page's real end (collectBrowse). */
    static final long BROWSE_READ_MS = 10 * 60 * 1000;

    /** Reads a whole browse page (every card of a "Tout afficher" section) by scrolling it step by step like a playlist:
     *  each step's cards are kept by link (BROWSE_SCROLL_JS) and shown as they arrive. Stops at the bottom once no new card came
     *  for 10 steps (~4 s) while the page no longer moves, or after BROWSE_READ_MS. */
    private void collectBrowse(final int tok, final String href, final int lastN, final int still, final int idle, final long t0) {
        if (dead()) return; // activity gone: no more work
        if (tok != libToken || !detailOpen) return;
        js(BROWSE_SCROLL_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != libToken || !detailOpen) return;
            JSONObject c = parse(v);
            if (c != null && !href.split("\\?")[0].equals(c.optString("path"))) c = null; // not this page (yet): no step counted as data
            final int n = c == null ? lastN : Math.max(lastN, c.optInt("n"));
            if (c != null && c.optInt("n") > lastN) { detailCache.put(href, c); renderBrowse(c); }
            final int nextStill = c != null && c.optBoolean("moved") ? 0 : still + 1;
            final int nextIdle = n > lastN ? 0 : idle + 1;
            boolean atEnd = c != null && c.optBoolean("bottom") && nextStill >= 3 && nextIdle >= 10;
            if (atEnd || android.os.SystemClock.uptimeMillis() - t0 > BROWSE_READ_MS) {
                saveDetails(href);
                android.util.Log.i("MelodixNativeUi", "browse read " + (atEnd ? "end" : "time limit") + " cards=" + n + " href=" + href);
                return;
            }
            main.postDelayed(new Runnable() { @Override public void run() { collectBrowse(tok, href, n, nextStill, nextIdle, t0); } }, 400);
        } });
    }

    /** A shelf title, with Spotify's "Tout afficher" at its right when the page gave the shelf's own browse link (opened natively). */
    private View shelfHead(final String title, final String more) {
        LinearLayout head = new LinearLayout(activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(text(title, SECTION_SP, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1f));
        if (isBrowse(more)) {
            TextView all = text("Tout afficher", 13, SUBDUED, true);
            all.setPadding(dp(12), dp(8), 0, dp(8));
            all.setContentDescription("Tout afficher : " + title);
            all.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { rememberHint(more, title, "", ""); openDetail(more); } });
            head.addView(all);
        }
        return head;
    }

    /** Shows a state in the open detail page: in its track box when the page has one, else in the list itself (no stale box). */
    private void detailNote(final String href, String msg, boolean retry) {
        LinearLayout box = detailTrackBox;
        if (box == null || box.getParent() != libraryRows) {
            clearBox(libraryRows);
            box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            libraryRows.addView(box, new LinearLayout.LayoutParams(-1, -2));
            detailTrackBox = box;
        }
        clearBox(box);
        box.addView(empty(msg));
        if (!retry) return;
        TextView again = text("R\u00e9essayer", 14, 0xff000000, true);
        again.setGravity(Gravity.CENTER);
        again.setBackground(round(TEXT, 20));
        again.setPadding(dp(24), dp(10), dp(24), dp(10));
        again.setContentDescription("R\u00e9essayer la lecture de la page");
        again.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { openDetail(href); } });
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
        rl.topMargin = dp(16);
        box.addView(again, rl);
    }

    /** A category page's shelves, each as a grid of its cards (a tap opens the playlist, album or artist detail). */
    private void renderBrowse(JSONObject o) {
        clearBox(libraryRows);
        libraryPane.setBackgroundColor(BG); // no gradient left by the previous detail's cover
        ToolIcon back = new ToolIcon(activity, "s_back");
        back.setContentDescription("Retour");
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { handleBack(); } });
        libraryRows.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        JSONObject hint = hints.get(detailHref);
        String name = o.optString("name").isEmpty() && hint != null ? hint.optString("name") : o.optString("name");
        TextView nt = text(name, 28, TEXT, true);
        nt.setSingleLine(false);
        nt.setPadding(0, dp(8), 0, dp(4));
        libraryRows.addView(nt);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        libraryRows.addView(box, new LinearLayout.LayoutParams(-1, -2));
        detailTrackBox = box; // where detailNote writes the waiting and timeout states
        JSONArray sh = o.optJSONArray("shelves");
        if (o.optBoolean("provisional") || sh == null) { skeleton(box); return; }
        for (int i = 0; i < sh.length(); i++) {
            JSONObject s = sh.optJSONObject(i);
            JSONArray items = s == null ? null : s.optJSONArray("items");
            if (items == null || items.length() == 0) continue;
            View st = shelfHead(s.optString("t"), s.optString("more"));
            st.setPadding(0, dp(20), 0, dp(10));
            box.addView(st);
            LinearLayout grid = new LinearLayout(activity);
            grid.setOrientation(LinearLayout.VERTICAL);
            box.addView(grid, new LinearLayout.LayoutParams(-1, -2));
            renderGrid(grid, items);
        }
        if (box.getChildCount() == 0) box.addView(empty("Aucune playlist ni album lisible sur cette page pour le moment."));
        shown("browse");
    }

    /** A podcast page: a show (header, then every episode read so far) or one episode (cover, show, date, description, Play).
     *  Episodes play through the page's own row / play button (playTrack); the page structure is assumed, not seen on the real site. */
    private void renderShow(final JSONObject o) {
        clearBox(libraryRows);
        libraryPane.setBackgroundColor(BG);
        ToolIcon back = new ToolIcon(activity, "s_back");
        back.setContentDescription("Retour");
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { handleBack(); } });
        libraryRows.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        final boolean episode = detailHref != null && detailHref.startsWith("/episode/");
        JSONObject hint = hints.get(detailHref);
        String name = o.optString("name").isEmpty() && hint != null ? hint.optString("name") : o.optString("name");
        String img = o.optString("image");
        if (!img.isEmpty()) {
            ImageView hero = new ImageView(activity);
            hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
            clip(hero, 8);
            loadTitled(hero, img, 200, name);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(200), dp(200));
            hp.gravity = Gravity.CENTER_HORIZONTAL; hp.topMargin = dp(8); hp.bottomMargin = dp(12);
            libraryRows.addView(hero, hp);
        }
        TextView nt = text(name, 26, TEXT, true);
        nt.setSingleLine(false);
        nt.setPadding(0, dp(8), 0, dp(4));
        libraryRows.addView(nt);
        String sub = episode ? o.optString("show") : o.optString("pub");
        if (!sub.isEmpty()) {
            final String showH = o.optString("showH");
            TextView st = text(sub, 14, episode && !showH.isEmpty() ? TEXT : SUBDUED, episode);
            if (episode && !showH.isEmpty()) { st.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { rememberHint(showH, o.optString("show"), "", ""); openDetail(showH); } }); st.setContentDescription("Ouvrir le podcast " + sub); }
            libraryRows.addView(st);
        }
        String meta = episode ? (o.optString("date") + (o.optString("date").isEmpty() || o.optString("dur").isEmpty() ? "" : " \u00b7 ") + o.optString("dur")) : o.optString("follow");
        if (!meta.isEmpty()) { TextView mt = text(meta, 13, SUBDUED, false); mt.setPadding(0, dp(2), 0, 0); libraryRows.addView(mt); }
        if (!o.optString("desc").isEmpty()) { TextView dt = text(o.optString("desc"), 13, SUBDUED, false); dt.setPadding(0, dp(10), 0, dp(4)); libraryRows.addView(dt); }
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        libraryRows.addView(box, new LinearLayout.LayoutParams(-1, -2));
        detailTrackBox = box; // where detailNote writes the waiting and timeout states
        JSONArray a = o.optJSONArray("items");
        if (o.optBoolean("provisional") || a == null) { skeleton(box); return; }
        if (episode) {
            TextView play = text("\u25b6  Lecture", 15, 0xff000000, true);
            play.setGravity(Gravity.CENTER);
            play.setBackground(round(TEXT, 22));
            play.setPadding(dp(28), dp(12), dp(28), dp(12));
            play.setContentDescription("Lire l\u2019\u00e9pisode");
            final String eh = detailHref;
            play.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { playTrack(eh, false); } });
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
            pl.topMargin = dp(16);
            box.addView(play, pl);
            shown("episode");
            return;
        }
        if (o.optInt("total") > a.length()) { TextView cnt = text(a.length() + " / " + o.optInt("total") + " \u00e9pisodes lus\u2026", 12, SUBDUED, false); cnt.setPadding(0, dp(8), 0, dp(4)); box.addView(cnt); }
        for (int i = 0; i < a.length(); i++) {
            final JSONObject r = a.optJSONObject(i);
            if (r == null) continue;
            LinearLayout row = new LinearLayout(activity);
            row.setPadding(0, dp(10), 0, dp(10));
            LinearLayout col = new LinearLayout(activity);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t = text(r.optString("t"), 15, TEXT, true);
            t.setSingleLine(false); t.setMaxLines(2);
            col.addView(t);
            String m = r.optString("d") + (r.optString("d").isEmpty() || r.optString("l").isEmpty() ? "" : " \u00b7 ") + r.optString("l");
            if (!r.optString("p").isEmpty()) m += (m.isEmpty() ? "" : " \u00b7 ") + r.optString("p");
            if (!m.isEmpty()) col.addView(text(m, 12, SUBDUED, false));
            if (!r.optString("x").isEmpty()) { TextView d = text(r.optString("x"), 12, SUBDUED, false); d.setMaxLines(2); col.addView(d); }
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView more = text("\u22ef", 22, SUBDUED, true);
            more.setPadding(dp(12), 0, 0, 0);
            more.setContentDescription("Plus d\u2019options : " + r.optString("t"));
            more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { showSheet(r.optString("t"), o.optString("name"), r.optString("i"), r.optString("h")); } });
            row.addView(more);
            row.setContentDescription(r.optString("t") + ", " + m);
            row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { playTrack(r.optString("h"), true); } });
            box.addView(row);
        }
        if (a.length() == 0) box.addView(empty("Aucun \u00e9pisode lisible sur cette page pour le moment."));
        shown("show");
    }

    // ---------------------------------------------------------------- Queue (Spotify's own /queue page)
    static boolean isQueue(String href) { return href != null && href.startsWith("/queue"); }

    /** Reads Spotify's /queue page: each section (its heading: "En cours de lecture", "Ensuite dans la file d'attente", "Ensuite de : …")
     *  with its rows, accumulated while the page is scrolled step by step (the lists may render only the rows on screen).
     *  Nothing is read until a queue heading is on the page (the previous page's rows are not taken for the queue).
     *  Each row keeps the scroll position it was seen at (y), so a tap can bring it back on screen before playing it. */
    private static final String QUEUE_JS = "(function(){var w=window,P=location.pathname;if(P.indexOf('/queue')!==0)return JSON.stringify({path:P,n:0,sections:[]});"
            + "var M=document.querySelector('main')||document.body,S='[data-testid=tracklist-row],[role=row]',HS='h1,h2,h3,h4,[role=heading]',RX=/en cours|now playing|ensuite|next|suivant|à suivre|file d.attente|queue/i;"
            // rows are read only once a known heading shows (the previous page's rows must never be read as the queue); what the page showed is reported (headings, row count) so a queue that stays empty can be explained
            + "var HT=[].slice.call(M.querySelectorAll(HS)).map(function(h){return (h.textContent||'').trim().slice(0,28)}).filter(Boolean).slice(0,6),RC=M.querySelectorAll(S).length;"
            + "if(!w.__mqT0||w.__mqP!==P){w.__mqT0=Date.now();w.__mqP=P}"
            + "if(!HT.some(function(t){return RX.test(t)})&&!(RC&&Date.now()-w.__mqT0>8000))return JSON.stringify({path:P,n:0,sections:[],wait:1,hs:HT,rc:RC});"
            + "function RW(){return [].slice.call(M.querySelectorAll(S)).filter(function(r){return !(r.parentElement&&r.parentElement.closest(S))&&!r.querySelector('[role=columnheader]')})}"
            // the heading of a list: the nearest heading before it, remembered on the list element (it can leave the DOM when scrolled away)
            + "function HD(e){if(e.__mqT)return e.__mqT;var g=e;while(g&&g!==M){var p=g.previousElementSibling;while(p){var h=p.matches(HS)?p:null;if(!h){var q=p.querySelectorAll(HS);h=q.length?q[q.length-1]:null}"
            + "if(h){var t=(h.textContent||'').trim();if(t){e.__mqT=t;return t}}p=p.previousElementSibling}g=g.parentElement}return ''}"
            + "var rows=RW(),sc=null;if(rows.length){var el=rows[0].parentElement;while(el&&el!==document.body){if(el.scrollHeight>el.clientHeight+20&&/(auto|scroll)/.test(getComputedStyle(el).overflowY)){sc=el;break}el=el.parentElement}}"
            + "if(!sc)sc=document.scrollingElement||document.documentElement;w.__mqSc=sc;"
            // a new read starts at the top; the rows on screen are read at the next call, once the list has rendered there
            + "if(!w.__mq||w.__mq.p!==P){w.__mq={p:P,secs:[],by:{}};sc.scrollTop=0;return JSON.stringify({path:P,n:0,sections:[],moved:true})}"
            + "var Q=w.__mq;for(var i=0;i<rows.length;i++){var r=rows[i],tx=r.innerText||'';var A=tx.split('\\n').map(function(x){return x.trim()});"
            + "var L=A.filter(function(x){return x&&x!=='E'&&!/^\\d+$/.test(x)&&!/^\\d+:\\d\\d$/.test(x)});if(!L.length)continue;var D=A.filter(function(x){return /^\\d+:\\d\\d$/.test(x)})[0]||'';"
            + "var g=r.closest('[role=grid],[role=list],[role=table]');var st=HD(g||r)||(g&&g.getAttribute('aria-label'))||'';"
            + "var sec=Q.by[st];if(!sec){sec=Q.by[st]={t:st,np:/en cours|now playing/i.test(st),items:[],keys:{}};Q.secs.push(sec)}"
            + "var re=r.closest('[aria-rowindex]'),ri=re?+re.getAttribute('aria-rowindex'):0;var key=ri?'r'+ri:L[0]+'|'+(L[1]||'')+'|'+D;if(sec.keys[key])continue;sec.keys[key]=1;"
            + "var a=r.querySelector('a[href*=\"/track/\"]'),img=r.querySelector('img');"
            + "sec.items.push({t:L[0],s:L[1]||'',i:img?img.src:'',h:a?a.getAttribute('href').replace(/^https?:\\/\\/[^\\/]+/,''):'',ri:ri,y:Math.round(sc.scrollTop)})}"
            + "var before=sc.scrollTop;sc.scrollTop=before+Math.max(200,Math.floor(sc.clientHeight*0.8));var moved=sc.scrollTop>before,bottom=sc.scrollTop+sc.clientHeight>=sc.scrollHeight-4;"
            + "var n=0,out=Q.secs.map(function(s){var it=s.items.slice();if(it.every(function(x){return x.ri}))it.sort(function(a,b){return a.ri-b.ri});n+=it.length;return {t:s.t,np:s.np,items:it}});"
            + "return JSON.stringify({path:P,n:n,sections:out,bottom:bottom,moved:moved,hs:HT,rc:RC})})()";

    /** 400 ms between steps (the page renders its rows after a scroll); a read stops at the bottom or after 3 minutes (safety only). */
    static final long QUEUE_READ_MS = 180000;

    /** The queue panel when the page gives no rows: the playing track, then the rest of the list being played (no shuffle, no repeat-one). Honest title: it does not include tracks added to the queue. Null when no track is playing. */
    static JSONObject queueFallback(JSONArray list, String curHref, String curTitle, String curArtist, String curCover, boolean listOrderKnown) {
        if (curTitle == null || curTitle.isEmpty()) return null;
        try {
            JSONArray now = new JSONArray().put(new JSONObject().put("t", curTitle).put("s", curArtist == null ? "" : curArtist).put("i", curCover == null ? "" : curCover).put("h", curHref == null ? "" : curHref).put("ri", 0));
            JSONArray secs = new JSONArray().put(new JSONObject().put("t", "En cours de lecture").put("np", true).put("items", now));
            int at = -1;
            for (int i = 0; listOrderKnown && list != null && i < list.length() && at < 0; i++) {
                JSONObject o = list.optJSONObject(i);
                if (o != null && (Hero.sameTrack(o.optString("h"), curHref) || (curHref == null || curHref.isEmpty()) && curTitle.equals(o.optString("t")))) at = i;
            }
            if (at >= 0) {
                JSONArray next = new JSONArray();
                for (int j = at + 1; j < list.length() && next.length() < 100; j++) {
                    JSONObject o = list.optJSONObject(j);
                    if (o != null && o.optString("h").startsWith("/track/") && o.optInt("u", 0) != 1 && !o.optString("t").isEmpty()) next.put(new JSONObject().put("t", o.optString("t")).put("s", o.optString("s")).put("i", o.optString("i")).put("h", o.optString("h")).put("ri", 0));
                }
                if (next.length() > 0) secs.put(new JSONObject().put("t", "Ensuite dans la liste en cours").put("np", false).put("items", next));
            }
            int n = 0; for (int k = 0; k < secs.length(); k++) n += secs.getJSONObject(k).getJSONArray("items").length();
            return new JSONObject().put("path", "/queue").put("n", n).put("sections", secs).put("fallback", true);
        } catch (Exception e) { return null; }
    }
    /** The page's queue without a "now playing" section is not trusted for the rest of the list: the playing track, the user's own queue section(s) from the page, then the rest of the played list. */
    static JSONObject mergeQueue(JSONObject page, JSONObject fb, boolean useFallback) {
        if (page == null || fb == null || !useFallback) return page;
        JSONArray ps = page.optJSONArray("sections"), fs = fb.optJSONArray("sections");
        if (ps == null || fs == null || fs.length() == 0) return page;
        for (int i = 0; i < ps.length(); i++) if (ps.optJSONObject(i) != null && ps.optJSONObject(i).optBoolean("np")) return page;
        try {
            JSONArray out = new JSONArray().put(fs.get(0));
            for (int i = 0; i < ps.length(); i++) { JSONObject x = ps.optJSONObject(i); if (x != null && isUserQueueSection(x.optString("t")) && x.optJSONArray("items") != null && x.optJSONArray("items").length() > 0) out.put(x); }
            for (int i = 1; i < fs.length(); i++) out.put(fs.get(i));
            int n = 0; for (int k = 0; k < out.length(); k++) n += out.getJSONObject(k).getJSONArray("items").length();
            return new JSONObject().put("path", page.optString("path", "/queue")).put("n", n).put("sections", out).put("merged", true);
        } catch (Exception e) { return page; }
    }
    private boolean queueAnimated;
    /** The queue appears row by row (fade + slide, 35 ms apart, the first 14 rows), once per opening. */
    private void staggerQueue(LinearLayout box) {
        if (!animations || queueAnimated) return;
        queueAnimated = true; int idx = 0;
        for (int i = 0; i < box.getChildCount(); i++) {
            View c = box.getChildAt(i);
            java.util.List<View> vs = new java.util.ArrayList<View>();
            if (c instanceof LinearLayout && ((LinearLayout) c).getOrientation() == LinearLayout.VERTICAL && ((LinearLayout) c).getChildCount() > 1) for (int k = 0; k < ((LinearLayout) c).getChildCount(); k++) vs.add(((LinearLayout) c).getChildAt(k)); else vs.add(c);
            for (View v : vs) {
                v.setAlpha(0f); v.setTranslationY(dp(14));
                v.animate().alpha(1f).translationY(0f).setDuration(260).setStartDelay(Math.min(idx++, 14) * 35L).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            }
        }
    }
    private int queueNav; private boolean queueBtn;
    static boolean listHas(JSONArray list, String href, String title) {
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o != null && (Hero.sameTrack(o.optString("h"), href) || ((href == null || href.isEmpty()) && title != null && !title.isEmpty() && title.equals(o.optString("t"))))) return true;
        }
        return false;
    }
    private JSONObject queueFallbackObj() {
        JSONObject c = playCtxHref == null ? null : detailCache.get(playCtxHref);
        JSONArray list = c == null ? null : c.optJSONArray("items");
        if (!listHas(list, curTrackHref, curTitle)) { // after a restart the played list is not remembered: a saved page that holds the playing track is the best real guess
            list = null;
            for (java.util.Map.Entry<String, JSONObject> e : detailCache.entrySet()) {
                String k = e.getKey();
                if (!(k.startsWith("/playlist/") || k.startsWith("/album/") || k.equals("/collection/tracks")) || e.getValue() == null) continue;
                JSONArray it = e.getValue().optJSONArray("items");
                if (listHas(it, curTrackHref, curTitle)) { list = it; break; }
            }
        }
        return queueFallback(list, curTrackHref, curTitle, curArtist, curCover, !curShuffle && curRepeat != 2);
    }
    private void readQueueLater(final int tok, final long t0, final int lastN, final int still, final int idle) {
        main.postDelayed(new Runnable() { @Override public void run() { readQueue(tok, t0, lastN, still, idle); } }, 150);
    }

    private void readQueue(final int tok, final long t0, final int lastN, final int still, final int idle) {
        if (dead()) return; // activity gone: no more work
        if (tok != libToken || !detailOpen || !isQueue(detailHref)) return;
        js(QUEUE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != libToken || !detailOpen || !isQueue(detailHref)) return;
            JSONObject o = parse(v);
            long el = android.os.SystemClock.uptimeMillis() - t0;
            int n = o != null && isQueue(o.optString("path")) ? o.optInt("n") : 0;
            int shownN = lastN;
            if (n > 0 && n != lastN) { renderQueue(mergeQueue(o, queueFallbackObj(), !curShuffle && curRepeat != 2)); setWebPrerender(false); shownN = n; }
            else if (n == 0 && lastN < 0 && el >= 7000 && queueFallbackObj() != null) { renderQueue(queueFallbackObj()); shownN = 0; diag("File d’attente", "ok", 0, "page Spotify /queue (WebView)", "", "la page n’a donné aucune ligne après 7 s : affichage du titre en cours et de la suite de la liste jouée" + (o == null ? "" : " · page " + o.optString("path") + " · titres de section vus " + o.optJSONArray("hs") + " · lignes " + o.optInt("rc")), ""); }
            else if (n == 0 && lastN < 0 && el >= 10000 && o != null && isQueue(o.optString("path"))) { renderQueue(o); shownN = 0; } // 10 s on the queue page without a row: it is empty (rows still replace this if they come)
            else if (n == 0 && lastN < 0 && o != null && o.optInt("wait") == 1 && el >= 2500 && !queueBtn) { queueBtn = true; js("(function(){var b=document.querySelector('button[data-testid=control-button-queue],button[aria-label*=\"ile d\u2019attente\" i],button[aria-label*=\"ile d\'attente\" i],button[aria-label*=Queue i]');if(b){b.click();return 'clicked'}return 'nobutton'})()", new ValueCallback<String>() { @Override public void onReceiveValue(String bv) { directLast = "file : bouton du lecteur " + bv; diagPlayCmd(); } }); } // the address is /queue but the page still shows another page: its own queue button
            else if (n == 0 && lastN < 0 && o != null && !isQueue(o.optString("path")) && queueNav < 3 && el >= 6000L * (queueNav + 1)) { queueNav++; navigate(detailHref); } // the hidden page is not on the queue: go there again (3 times)
            else if (n == 0 && lastN < 0 && el >= 25000) { renderQueue(new JSONObject()); shownN = 0; } // never a skeleton for ever: the honest empty state
            int nextStill = o != null && o.optBoolean("moved") ? 0 : still + 1;
            int nextIdle = n == lastN ? idle + 1 : 0;
            boolean done = n > 0 && o.optBoolean("bottom") && nextStill >= 3 && nextIdle >= 5;
            if (done || el >= QUEUE_READ_MS) {
                libraryStatus.setText("");
                setWebPrerender(false);
                diag("File d’attente", n > 0 ? "ok" : "vide", n, "page Spotify /queue (WebView)", "", done ? "file lue jusqu’au bout : " + n + " titres" : "lecture arrêtée après " + (el / 1000) + " s : " + n + " titres", "");
                return;
            }
            diag("File d’attente", "en cours", n, "page Spotify /queue (WebView)", "", "lecture par défilement : " + n + " titres lus" + (n > 0 ? " · sections " + queueSummary(o) : "") + (o == null ? " · pas de réponse de la page" : " · page " + o.optString("path") + " · titres de section vus " + o.optJSONArray("hs") + " · lignes " + o.optInt("rc") + (o.optInt("wait") == 1 ? " · en attente d’un titre de section" : "")), "");
            readQueueLater(tok, t0, shownN, nextStill, nextIdle);
        } });
    }

    /** The engine's track changed: an open queue screen is read again from the top (the shown list stays until the new one is read). */
    private void refreshQueue() {
        if (!detailOpen || !isQueue(detailHref) || libraryPane.getVisibility() != View.VISIBLE) return;
        final int tok = ++libToken;
        js("window.__mq=null", null);
        readQueueLater(tok, android.os.SystemClock.uptimeMillis(), -1, 0, 0);
    }

    /** Queue edits through Spotify's PlayerAPI (U: track uri, N: which of its copies in the user's queue, A: the action).
     *  The queued item ({uri,uid}) and its neighbour are taken from getQueue() at the moment of the call, never from the screen.
     *  shortcut: assumes getQueue().queued holds the user-added items as {contextTrack:{uri,uid}} or {uri,uid}; check on a real engine. */
    private static final String QUEUE_OP_JS = "(function(U,N,A){var PA=P.PlayerAPI;return Promise.resolve(PA.getQueue()).then(function(q){"
            + "var L=(q&&q.queued||[]).map(function(x){var c=x&&x.contextTrack||x||{};return {uri:c.uri,uid:c.uid}});"
            + "if(A==='next')return L.length?PA.insertIntoQueue([{uri:U}],{before:L[0]}):PA.addToQueue([{uri:U}]);"
            + "var i=-1;for(var k=0,n=N;k<L.length;k++)if(L[k].uri===U&&n--===0){i=k;break}if(i<0)throw new Error('titre absent de la file');"
            + "if(A==='remove')return PA.removeFromQueue([L[i]]);"
            + "if(A==='up'){if(i<1)throw new Error('déjà en tête');return PA.reorderQueue([L[i]],{before:L[i-1]})}"
            + "if(i>=L.length-1)throw new Error('déjà en dernier');return PA.reorderQueue([L[i]],{after:L[i+1]})})})(__U__,__N__,__A__)";

    /** Runs one queue edit, shows Spotify's answer (a refusal as a refusal), then reads the queue again for its real state. */
    private void queueOp(String action, String uri, int occ, final String okText) {
        engineOp(QUEUE_OP_JS.replace("__U__", JSONObject.quote(uri)).replace("__N__", String.valueOf(occ)).replace("__A__", JSONObject.quote(action)), new OpDone() { @Override public void done(boolean ok, JSONObject r) {
            toast(ok ? okText : "Spotify a refusé : " + r.optString("e"));
            refreshQueue();
        } });
    }

    /** The section of the tracks the user added ("Ensuite dans la file d'attente"), not "Ensuite de : …" nor the current track. */
    static boolean isUserQueueSection(String t) { return t != null && t.matches("(?is).*(file d.attente|in queue).*"); }

    /** A user-queued row's menu: the usual sheet plus the queue edits the engine really has (k: position, n: rows in the section). */
    private void showQueueSheet(final JSONObject r, final int occ, final int k, final int n) {
        showSheet(r.optString("t"), r.optString("s"), r.optString("i"), r.optString("h"));
        final String uri = uriOf(r.optString("h"));
        js(CAPS_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject caps = parse(v);
            if (caps == null || !sheetShown() || !caps.optBoolean("queueGet")) return;
            if (caps.optBoolean("queueRemove")) sheetPanel.addView(sheetRow("close", "Retirer de la file d\u2019attente", new Runnable() { @Override public void run() {
                hideSheet(); queueOp("remove", uri, occ, "Retiré de la file d\u2019attente");
            } }));
            if (caps.optBoolean("queueReorder") && k > 0) {
                LinearLayout up = (LinearLayout) sheetRow("chevron", "Monter", new Runnable() { @Override public void run() {
                    hideSheet(); queueOp("up", uri, occ, "Monté");
                } });
                up.getChildAt(0).setRotation(180); // the chevron is drawn pointing down
                sheetPanel.addView(up);
            }
            if (caps.optBoolean("queueReorder") && k < n - 1) sheetPanel.addView(sheetRow("chevron", "Descendre", new Runnable() { @Override public void run() {
                hideSheet(); queueOp("down", uri, occ, "Descendu");
            } }));
        } });
    }

    /** The queue as Spotify shows it: each section under its heading, the current track in green; o == null while loading. */
    private boolean queueExpanded; private JSONObject lastQueueObj;
    /** "En cours" and the tracks added by the user are always shown whole; the rest of the played list ("Ensuite de ...") shows its first 20 rows until asked for all (Spotify's queue lists the whole remaining list, which looked like the queue jumping to the entire playlist). */
    static final int QUEUE_LIST_CAP = 20;
    static String queueSummary(JSONObject o) {
        StringBuilder b = new StringBuilder(); JSONArray ss = o == null ? null : o.optJSONArray("sections");
        for (int i = 0; ss != null && i < ss.length(); i++) { JSONObject x = ss.optJSONObject(i); if (x == null) continue; JSONArray it = x.optJSONArray("items"); b.append(i > 0 ? " | " : "").append(x.optString("t")).append(": ").append(it == null ? 0 : it.length()); }
        return b.toString();
    }
    private void renderQueue(JSONObject o) {
        lastQueueObj = o;
        clearBox(libraryRows);
        libraryStatus.setText("");
        libraryPane.setBackgroundColor(BG);
        ToolIcon back = new ToolIcon(activity, "s_back");
        back.setContentDescription("Retour");
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { handleBack(); } });
        libraryRows.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView nt = text("File d’attente", 28, TEXT, true);
        nt.setPadding(0, dp(8), 0, dp(4));
        libraryRows.addView(nt);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        libraryRows.addView(box, new LinearLayout.LayoutParams(-1, -2));
        detailTrackBox = box;
        JSONArray secs = o == null ? null : o.optJSONArray("sections");
        if (secs == null) { skeleton(box); return; }
        for (int i = 0; i < secs.length(); i++) {
            JSONObject s = secs.optJSONObject(i);
            final JSONArray allItems = s == null ? null : s.optJSONArray("items");
            if (allItems == null || allItems.length() == 0) continue;
            final boolean userQ = !s.optBoolean("np") && isUserQueueSection(s.optString("t"));
            final boolean capped = !s.optBoolean("np") && !userQ && !queueExpanded && allItems.length() > QUEUE_LIST_CAP + 5;
            final JSONArray items = capped ? new JSONArray() : allItems;
            if (capped) for (int c = 0; c < QUEUE_LIST_CAP; c++) items.put(allItems.opt(c));
            LinearLayout sh = new LinearLayout(activity);
            sh.setGravity(Gravity.CENTER_VERTICAL);
            sh.setPadding(0, dp(20), 0, dp(6));
            sh.addView(text(s.optString("t"), 20, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1f));
            box.addView(sh, new LinearLayout.LayoutParams(-1, -2));
            if (userQ) addClearQueueButton(sh);
            LinearLayout list = new LinearLayout(activity);
            list.setOrientation(LinearLayout.VERTICAL);
            box.addView(list, new LinearLayout.LayoutParams(-1, -2));
            try { noChunk = true; renderRows(list, items, false, true); } finally { noChunk = false; } // the loop below styles each row: all of them must exist now
            describeRows(list);
            if (capped) {
                TextView more = text("Afficher les " + (allItems.length() - QUEUE_LIST_CAP) + " titres suivants", 14, TEXT, true);
                more.setPadding(0, dp(14), 0, dp(14)); more.setContentDescription("Afficher tous les titres suivants de la liste");
                more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); queueExpanded = true; renderQueue(lastQueueObj); } });
                box.addView(more);
            }
            for (int k = 0; k < list.getChildCount() && k < items.length(); k++) {
                final JSONObject r = items.optJSONObject(k);
                LinearLayout row = (LinearLayout) list.getChildAt(k);
                if (s.optBoolean("np")) ((TextView) ((LinearLayout) row.getChildAt(1)).getChildAt(0)).setTextColor(GREEN);
                if (userQ && r.optString("h").startsWith("/track/") && row.getChildAt(row.getChildCount() - 1) instanceof ToolIcon) {
                    int occ = 0;
                    for (int j = 0; j < k; j++) if (items.optJSONObject(j) != null && r.optString("h").equals(items.optJSONObject(j).optString("h"))) occ++;
                    final int fo = occ, fk = k, fn = items.length();
                    View.OnClickListener menu = new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); showQueueSheet(r, fo, fk, fn); } };
                    row.getChildAt(row.getChildCount() - 1).setOnClickListener(menu);
                    row.setOnLongClickListener(new View.OnLongClickListener() { @Override public boolean onLongClick(View v) { buzz(v, android.view.HapticFeedbackConstants.LONG_PRESS); showQueueSheet(r, fo, fk, fn); return true; } });
                }
                row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                    buzz(v);
                    // bring the row back on the page's screen first: a long list keeps only the rows near the viewport
                    js("(function(){var s=window.__mqSc;if(s)s.scrollTop=" + r.optInt("y") + "})()", null);
                    main.postDelayed(new Runnable() { @Override public void run() {
                        if (r.optString("h").startsWith("/track/")) playTrack(r.optString("h"), true);
                        else playRowByTitle(r.optString("t"), r.optString("s"));
                    } }, 400);
                } });
            }
        }
        if (box.getChildCount() == 0) { // APK queue_empty_state_title / _description (French)
            LinearLayout e = new LinearLayout(activity);
            e.setOrientation(LinearLayout.VERTICAL); e.setGravity(Gravity.CENTER_HORIZONTAL); e.setPadding(dp(32), dp(48), dp(32), dp(16));
            TextView et = text("Ajoutez à votre file d’attente", 20, TEXT, true); et.setGravity(Gravity.CENTER); et.setSingleLine(false);
            TextView ed = text("Appuyez sur « Ajouter à la file d’attente » dans le menu d’un titre pour l’afficher ici", 14, SUBDUED, false); ed.setGravity(Gravity.CENTER); ed.setSingleLine(false);
            e.addView(et); e.addView(ed);
            box.addView(e);
        }
        staggerQueue(box);
        shown("queue");
    }

    /** "Effacer la file" in the user's queue heading, only when the engine has clearQueue; asks first, then reads the queue again. */
    private void addClearQueueButton(final LinearLayout head) {
        js(CAPS_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject caps = parse(v);
            if (caps == null || !caps.optBoolean("queueClear") || head.getParent() == null) return;
            TextView b = text("Effacer la file", 14, SUBDUED, true);
            b.setPadding(dp(12), dp(10), 0, dp(10));
            b.setContentDescription("Effacer la file d\u2019attente");
            b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
                buzz(x);
                confirm("Effacer la file", "Les titres ajoutés à la file d\u2019attente seront retirés.", "Effacer", new Runnable() { @Override public void run() {
                    engineOp("P.PlayerAPI.clearQueue()", new OpDone() { @Override public void done(boolean ok, JSONObject r) {
                        toast(ok ? "File d\u2019attente effacée" : "Spotify a refusé : " + r.optString("e"));
                        refreshQueue();
                    } });
                } });
            } });
            pressFx(b);
            head.addView(b);
        } });
    }

    private String detailStaleKey = "";
    private boolean detailStaleReady;
    private long openedAt;
    private boolean waitNoteShown; // the "lecture en cours" note after 15 s, once per opened page
    private long attachAt;
    /** "full" or "mini" when the app was started by the layout check (intent extra melodix_layout_check), else empty. */
    private String layoutCheck = "";
    private boolean homeStallTest; // test-only: see attach
    private boolean homeLoaded, homeNoticeShown; // the home has sections; the stalled notice is already in
    private int homeRender; // counts home renders: a reminder from an earlier render does nothing
    private boolean webPrerender;  // while a detail page loads: the Spotify page stays laid out, hidden under the native layer
    private boolean homeLiveLogged;

    /** Logs the time from t0 to the next frame drawn after a panel was opened (what the user perceives of the opening itself). */
    private void panel(final String name, final long t0) {
        final android.view.ViewTreeObserver vto = root.getViewTreeObserver();
        vto.addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (vto.isAlive()) vto.removeOnPreDrawListener(this);
                android.util.Log.i("MelodixNativeUi", "panel " + name + " ms=" + (android.os.SystemClock.uptimeMillis() - t0));
                return true;
            }
        });
    }
    // ---------------------------------------------------------------- Diagnostic (temporary, read-only): what each screen really received, from where, how long, and why it may be empty.
    static final String[] DIAG_SCREENS = { "Accueil", "Recherche", "Bibliothèque", "Titres likés", "Playlist", "Album", "Artiste", "File d’attente", "Transitions", "Interne", "Lecture playlist", "Lecture d’un titre", "Commande de lecture", "Recherche directe", "Sonde API" };
    private final java.util.HashMap<String, JSONObject> diagRecords = new java.util.HashMap<String, JSONObject>();
    private final java.util.HashMap<String, Long> diagStarts = new java.util.HashMap<String, Long>();
    private final java.util.HashMap<String, String> diagHrefs = new java.util.HashMap<String, String>();
    private boolean diagDetails;

    private void diagStart(String screen) { diagStarts.put(screen, android.os.SystemClock.uptimeMillis()); }

    /** One record per screen, overwritten by each attempt: state ok / vide / erreur, count, source, duration, error, reason, raw excerpt. */
    private void diag(String screen, String state, int count, String source, String error, String reason, String raw) {
        if (screen == null || screen.isEmpty()) return;
        Long t0 = diagStarts.get(screen);
        try {
            diagRecords.put(screen, new JSONObject().put("state", state).put("count", count).put("source", source)
                    .put("ms", t0 == null ? -1L : android.os.SystemClock.uptimeMillis() - t0).put("error", redact(error)).put("reason", redact(reason))
                    .put("raw", redact(raw.length() > 4000 ? raw.substring(0, 4000) : raw)).put("at", System.currentTimeMillis()));
        } catch (Exception ignored) { }
    }

    /** The diagnostic screen a page belongs to, from its Spotify link; empty when the link is not one of the watched pages. */
    static String diagScreenOf(String href) {
        String h = href == null ? "" : href.split("\\?")[0];
        return h.startsWith("/playlist/") ? "Playlist" : h.startsWith("/album/") ? "Album" : h.startsWith("/artist/") ? "Artiste"
                : h.startsWith("/queue") ? "File d’attente" : "";
    }

    private void shown(String what) { android.util.Log.i("MelodixNativeUi", "shown " + what + " ms=" + (android.os.SystemClock.uptimeMillis() - openedAt)); }

    /** What a card already tells about the page it opens (title, subtitle, cover): shown at once while the page itself is read. */
    private final java.util.HashMap<String, JSONObject> hints = new java.util.HashMap<String, JSONObject>();
    private LinearLayout detailTrackBox;
    private void rememberHint(String href, String title, String sub, String cover) {
        if (href == null || !href.matches("/(album|artist|playlist|genre|section)/.*") || title == null || title.isEmpty() || hints.size() > 400) return;
        try { hints.put(href, new JSONObject().put("name", title).put("sub", sub == null ? "" : sub).put("image", cover == null ? "" : cover).put("provisional", true)); } catch (Exception ignored) { }
    }

    /** Pages read so far, newest used last; at most 30 are kept (memory and the saved copy stay bounded). */
    private final java.util.LinkedHashMap<String, JSONObject> detailCache = new java.util.LinkedHashMap<String, JSONObject>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, JSONObject> eldest) { return size() > 30; }
    };

    /** Inner sort of a playlist/album: 0 page order, 1 title A-Z, 2 artist A-Z. Stable (equal keys keep page order); the input is not changed. */
    static final String[] SORT_NAMES = { "Ordre de la liste", "Titre A-Z", "Artiste A-Z" };
    static JSONArray sortTracks(JSONArray a, int mode) {
        if (a == null || mode <= 0 || mode >= SORT_NAMES.length) return a == null ? new JSONArray() : a;
        final java.text.Collator col = java.text.Collator.getInstance(java.util.Locale.FRENCH);
        col.setStrength(java.text.Collator.PRIMARY);
        final String key = mode == 1 ? "t" : "s";
        java.util.List<Object[]> l = new java.util.ArrayList<Object[]>();
        for (int i = 0; i < a.length(); i++) { JSONObject r = a.optJSONObject(i); if (r != null) l.add(new Object[] { r, i }); }
        final int m = mode;
        java.util.Collections.sort(l, new java.util.Comparator<Object[]>() { @Override public int compare(Object[] x, Object[] y) {
            JSONObject p = (JSONObject) x[0], q = (JSONObject) y[0];
            int c = col.compare(p.optString(key), q.optString(key));
            if (c == 0 && m == 2) c = col.compare(p.optString("t"), q.optString("t")); // same artist: by title
            return c != 0 ? c : (Integer) x[1] - (Integer) y[1];
        } });
        JSONArray out = new JSONArray();
        for (Object[] e : l) out.put(e[0]);
        return out;
    }

    /** Position (index in tracks) -> disc heading: the first track whose aria-rowindex "r" reaches the disc's first row index. */
    static java.util.Map<Integer, String> discPositions(JSONArray tracks, JSONArray discs) {
        java.util.Map<Integer, String> m = new java.util.HashMap<Integer, String>();
        if (tracks == null || discs == null) return m;
        for (int d = 0; d < discs.length(); d++) {
            JSONObject dj = discs.optJSONObject(d);
            if (dj == null || dj.optInt("r") <= 0) continue;
            for (int i = 0; i < tracks.length(); i++) {
                JSONObject t = tracks.optJSONObject(i);
                if (t != null && t.optInt("r") >= dj.optInt("r")) { if (!m.containsKey(i)) m.put(i, dj.optString("t")); break; }
            }
        }
        return m;
    }

    private int detailSort; private String detailSortFor = ""; // sort chosen in the open page, reset when another page opens
    private java.util.Map<Integer, String> discAt; // set only while renderRows draws an album in page order

    /** Draws the open page's tracks as sorted and searched; disc headings only in page order with no search. */
    private void renderTrackView(LinearLayout box, JSONObject o, JSONArray all, String q) {
        JSONArray hit = sortTracks(q == null || q.trim().isEmpty() ? all : searchLibraryItems(all, q), detailSort);
        if (detailSort == 0 && (q == null || q.trim().isEmpty()) && detailHref != null && detailHref.startsWith("/album/")) discAt = discPositions(all, o.optJSONArray("dc"));
        try { renderRows(box, hit, false, true); } finally { discAt = null; }
        describeRows(box);
        if (hit.length() == 0 && q != null && !q.trim().isEmpty()) box.addView(empty("Aucun titre ne correspond \u00e0 \u00ab " + q.trim() + " \u00bb."));
    }

    static String detailKindLabel(String hk) {
        hk = hk == null ? "" : hk;
        return hk.startsWith("/album/") ? "Album" : hk.startsWith("/playlist/") ? "Playlist" : hk.startsWith("/artist/") ? "Artiste" : hk.startsWith("/queue") ? "File d\u2019attente" : hk.equals("/collection/tracks") ? "Titres lik\u00e9s" : "";
    }
    /** Pages whose whole list is read by scrolling (the header count waits for that read: "chargement\u2026" until the announced total or the end is known). */
    static boolean readsWholeList(String href) {
        String h = href == null ? "" : href.split("\\?")[0];
        return h.startsWith("/playlist/") || h.startsWith("/album/") || h.startsWith("/queue") || h.equals("/collection/tracks");
    }
    private boolean detailReading; // a scroll read of the open page is running
    private TextView detailMetaView; private JSONArray detailMetaItems;
    private String detailMetaText(JSONObject o, JSONArray a, boolean provisional, boolean artistPage) {
        String hk = detailHref == null ? "" : detailHref, kind = detailKindLabel(hk);
        if (provisional) return kind;
        String cl = Hero.countLabel(o.optInt("total", 0), a.length(), o.optBoolean("complete"), detailReading, artistPage);
        String text = Hero.metaWith(kind, o.optString("owner", ""), cl, Hero.totalMs(a));
        if (artistPage && o.has("follow")) text += o.optBoolean("follow") ? " \u2022 Abonn\u00e9" : " \u2022 Non suivi"; // only when the page shows its follow button
        return text;
    }
    /** The announced total or the end of the read arrived: only the header text changes, the rows are not redrawn. */
    private void updateDetailMeta(JSONObject base) {
        if (detailMetaView == null || detailMetaItems == null || detailHref == null) return;
        String t = detailMetaText(base, detailMetaItems, false, detailHref.startsWith("/artist/"));
        if (!t.contentEquals(detailMetaView.getText())) {
            detailMetaView.setText(t);
            android.util.Log.i("MelodixNativeUi", "detail header tot=" + base.optInt("total", 0) + " cmp=" + (base.optBoolean("complete") ? 1 : 0) + " rows=" + detailMetaItems.length() + " hdr=" + t.replace(' ', '_') + " href=" + detailHref);
        }
    }
    private JSONArray drawnItems; private String drawnFor;
    /** True when b starts with the n first rows of a (same title, artist, link, cover). */
    static boolean extendsRows(JSONArray a, JSONArray b, int n) {
        if (a == null || b == null || a.length() < n || b.length() <= n) return false;
        for (int i = 0; i < n; i++) {
            JSONObject x = a.optJSONObject(i), y = b.optJSONObject(i);
            if (x == null || y == null) return false;
            for (String f : new String[] { "t", "s", "h", "i", "u" }) if (!x.optString(f).equals(y.optString(f))) return false;
        }
        return true;
    }
    /** While a long list is read, each new batch used to redraw the whole page (header and every row): O(n²) views for a 2500-row list, and the
     *  list jumped. When the new rows only extend the ones on screen (same page, no search, original order, no pending batch, not an album with
     *  disc headings), only the new rows are added and the header text is updated. Anything else takes the full render. */
    private boolean appendRows(JSONObject o, JSONArray a) {
        LinearLayout box = detailTrackBox;
        if (box == null || box.getParent() == null || drawnItems == null || detailHref == null || !detailHref.equals(drawnFor)) return false;
        if (detailSort != 0 || !detailQ.isEmpty() || rowsPending != 0 || detailHref.startsWith("/album/") || o.optBoolean("provisional")) return false;
        int n = drawnItems.length();
        if (n < 8 || !extendsRows(drawnItems, a, n)) return false; // under 8 rows the header has no search/sort yet: a full render adds them
        List<String> hu = new ArrayList<String>(); List<ToolIcon> hs = new ArrayList<ToolIcon>();
        addRows(box, a, n, a.length(), false, true, false, hu, hs, null);
        if (!hs.isEmpty()) queryHearts(hu, hs, true);
        drawnItems = a; detailRenderedSig = detailHref + "#" + listSig(a); detailMetaItems = a;
        updateDetailMeta(o);
        if (detailProgressTv != null) { String pn = progressNote(detailReading, a.length(), detailTotalSeen); detailProgressTv.setText(pn); detailProgressTv.setVisibility(pn.isEmpty() ? View.GONE : View.VISIBLE); }
        android.util.Log.i("MelodixNativeUi", "detail rows appended " + n + " -> " + a.length());
        return true;
    }
    private String detailQ = "", detailQFor = ""; private boolean detailQOpen; // in-page search of the open page, kept across its re-renders
    /** Gives link-less rows the track link of the same song (same title and artist line) from other lists; a title that is ambiguous across artists is left alone. Returns how many rows got one. */
    static int enrichLinks(JSONArray rows, java.util.Collection<JSONArray> sources) {
        java.util.HashMap<String, String> byTitleArtist = new java.util.HashMap<String, String>(), byTitle = new java.util.HashMap<String, String>();
        java.util.HashSet<String> ambiguous = new java.util.HashSet<String>();
        for (JSONArray src : sources) for (int i = 0; src != null && i < src.length(); i++) {
            JSONObject o = src.optJSONObject(i); if (o == null || !o.optString("h").startsWith("/track/") || o.optString("t").isEmpty()) continue;
            String h = o.optString("h").split("[?#]")[0], t = o.optString("t").toLowerCase(), k = t + "|" + o.optString("s").toLowerCase();
            byTitleArtist.put(k, h);
            String prev = byTitle.get(t); if (prev != null && !prev.equals(h)) ambiguous.add(t); byTitle.put(t, h);
        }
        int n = 0;
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i); if (r == null || r.optString("h").startsWith("/track/") || r.optString("t").isEmpty()) continue;
            String t = r.optString("t").toLowerCase(), h = byTitleArtist.get(t + "|" + r.optString("s").toLowerCase());
            if (h == null && !ambiguous.contains(t)) h = byTitle.get(t);
            if (h != null) { try { r.put("h", h); n++; } catch (Exception ignored) { } }
        }
        return n;
    }
    private void renderDetail(final JSONObject o, JSONArray a) {
        if (isShow(detailHref)) { renderShow(o); return; }
        if (isBrowse(detailHref)) { renderBrowse(o); return; }
        if (isQueue(detailHref)) { renderQueue(o); return; }
        if ("/collection/tracks".equals(detailHref) && a != null) { // liked rows come without track links: the links the app already holds for the same songs give them their heart, menu and play
            java.util.List<JSONArray> src = new java.util.ArrayList<JSONArray>();
            for (java.util.Map.Entry<String, JSONObject> e : detailCache.entrySet()) if (e.getValue() != null && !e.getKey().equals("/collection/tracks") && (e.getKey().startsWith("/playlist/") || e.getKey().startsWith("/album/"))) src.add(e.getValue().optJSONArray("items"));
            int n = enrichLinks(a, src); if (n > 0) android.util.Log.i("MelodixNativeUi", "liked rows: " + n + " track links taken from saved pages");
        }
        if ("/collection/tracks".equals(detailHref)) { // the liked songs have their own name and cover: never the title/picture of the page the hidden WebView showed a moment before
            try { o.put("name", "Titres lik\u00e9s"); o.put("image", ""); } catch (Exception ignored) { }
        }
        if (appendRows(o, a)) return;
        detailRenderedSig = detailHref + "#" + listSig(a);
        if (detailHref != null && !detailHref.equals(detailSortFor)) { detailSortFor = detailHref; detailSort = 0; }
        int withCover = 0;
        for (int k = 0; k < a.length(); k++) { JSONObject r = a.optJSONObject(k); if (r != null && !r.optString("i").isEmpty()) withCover++; }
        android.util.Log.i("MelodixNativeUi", "detail covers rows=" + a.length() + " withCover=" + withCover + " href=" + detailHref + " sig=" + Integer.toHexString(listSig(a).hashCode()) + " head=" + titlesKey(a, false) + " tail=" + titlesKey(a, true)
                + " tot=" + o.optInt("total", 0) + " cmp=" + (o.optBoolean("complete") ? 1 : 0));
        {
            {
                {
                    clearBox(libraryRows);
                    libraryPane.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { detailHref != null && detailHref.equals(detailTopHref) ? detailTopColor : Look.headerTop(0), BG, BG })); // neutral until the cover's colour is known (kept when the same page re-renders)
                    if (detailHref != null && detailHref.startsWith("/artist/")) {
                        // Same left edge as the rows below: libraryRows already has the page margin, so the heading adds no horizontal inset.
                        TextView popular = text("Titres populaires", 20, TEXT, true);
                        popular.setPadding(0, dp(12), 0, dp(4));
                        LinearLayout popRow = new LinearLayout(activity);
                        popRow.setPadding(0, 0, 0, 0);
                        popRow.addView(popular, new LinearLayout.LayoutParams(-1, -2));
                        libraryRows.addView(popRow);
                    }
                    final LinearLayout trackBox = new LinearLayout(activity);
                    trackBox.setOrientation(LinearLayout.VERTICAL);
                    libraryRows.addView(trackBox, new LinearLayout.LayoutParams(-1, -2));
                    final JSONArray allTracks = a;
                    final boolean provisional = o.optBoolean("provisional");
                    detailTrackBox = trackBox;
                    renderTrackView(trackBox, o, a, "");
                    drawnItems = a; drawnFor = detailHref; // what an append may extend (see appendRows)
                    android.util.Log.i("MelodixNativeUi", "detail rendered built=" + detailBuilt + " items=" + a.length() + " final=" + (detailBuilt >= a.length() ? 1 : 0));
                    detailProgressTv = null;
                    if (!provisional && detailReading) { String pn = progressNote(true, a.length(), detailTotalSeen); if (!pn.isEmpty()) { detailProgressTv = text(pn, 12, SUBDUED, false); detailProgressTv.setPadding(dp(12), dp(8), 0, dp(8)); trackBox.addView(detailProgressTv); } }
                    if (provisional) skeleton(trackBox);
                    else if (!detailGap.isEmpty() && detailHref != null && detailHref.equals(detailGapHref)) { // subtle banner with a reload that re-runs the read
                        LinearLayout gb = new LinearLayout(activity);
                        gb.setGravity(Gravity.CENTER_VERTICAL);
                        gb.setPadding(dp(12), 0, dp(4), 0);
                        gb.setBackground(round(SURFACE, 8));
                        TextView gp = text(detailGap, 12, SUBDUED, false);
                        gp.setSingleLine(false); gp.setMaxLines(2);
                        gb.addView(gp, new LinearLayout.LayoutParams(0, -2, 1f));
                        final String gapHref = detailHref;
                        TextView rl = text("Recharger", 13, GREEN, true);
                        rl.setGravity(Gravity.CENTER);
                        rl.setPadding(dp(12), 0, dp(12), 0);
                        rl.setContentDescription("Recharger la liste");
                        rl.setClickable(true);
                        rl.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); refreshDetail(gapHref); } });
                        pressFx(rl);
                        gb.addView(rl, new LinearLayout.LayoutParams(-2, dp(CHIP_TAP)));
                        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2);
                        gl.topMargin = dp(8); gl.bottomMargin = dp(8);
                        trackBox.addView(gb, gl);
                    }
                    else if (a.length() == 0) trackBox.addView(empty("Aucun titre lisible sur cette page pour le moment."));
                    shown("detail");
                    final boolean albumPage = detailHref != null && detailHref.startsWith("/album/");
                    if (albumPage && !provisional) { // release date and copyright, only what the page gave
                        StringBuilder fine = new StringBuilder(o.optString("rel"));
                        JSONArray cps = o.optJSONArray("cp");
                        for (int k = 0; cps != null && k < cps.length(); k++) fine.append(fine.length() > 0 ? "\n" : "").append(cps.optString(k));
                        if (fine.length() > 0) { TextView ft = text(fine.toString(), 12, SUBDUED, false); ft.setPadding(0, dp(12), 0, 0); libraryRows.addView(ft); }
                    }
                    JSONArray albums = o.optJSONArray("albums");
                    String moreBy = "Discographie";
                    if (albumPage && albums != null) { // the page's "more by" shelf, without the album itself
                        JSONArray ar0 = o.optJSONArray("ar");
                        JSONArray others = new JSONArray();
                        for (int k = 0; k < albums.length(); k++) { JSONObject al = albums.optJSONObject(k); if (al != null && !al.optString("h").equals(detailHref)) others.put(al); }
                        albums = others;
                        if (ar0 != null && ar0.length() > 0) moreBy = "Plus de " + ar0.optJSONObject(0).optString("t");
                    }
                    if (albums != null && albums.length() > 0) {
                        TextView disco = text(moreBy, 20, TEXT, true);
                        disco.setPadding(0, dp(20), 0, dp(8)); // same left edge as the album rows below
                        libraryRows.addView(disco);
                        LinearLayout albumBox = new LinearLayout(activity);
                        albumBox.setOrientation(LinearLayout.VERTICAL);
                        renderRows(albumBox, albums); describeRows(albumBox);
                        libraryRows.addView(albumBox, new LinearLayout.LayoutParams(-1, -2));
                    }
                    // An artist's own sections (discography, appears on, fans also like…), as Spotify titles them: cards that open the album or artist.
                    JSONArray shelves = o.optJSONArray("shelves");
                    for (int si = 0; shelves != null && si < shelves.length(); si++) if (shelves.optJSONObject(si) != null) libraryRows.addView(shelf(shelves.optJSONObject(si)));
                    // Spotify-style header: back, large centred cover, title, track count and the round green play button.
                    LinearLayout header = new LinearLayout(activity);
                    header.setOrientation(LinearLayout.VERTICAL);
                    ToolIcon back = new ToolIcon(activity, "s_back");
                    back.setContentDescription("Retour");
                    back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { handleBack(); } });
                    back.setBackground(round(0x66000000, 24)); // Spotify draws its top buttons on a dark translucent disc
                    final LinearLayout topRow = new LinearLayout(activity); // back on the left, the page menu on the right, both over the cover's sides
                    topRow.setGravity(Gravity.CENTER_VERTICAL);
                    topRow.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
                    topRow.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
                    LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(-1, dp(48));
                    backLp.bottomMargin = -dp(48); // the cover (>= 24 % of the width from each edge) sits beside the arrow: no 48 dp row of its own
                    header.addView(topRow, backLp);
                    final boolean artistPage = detailHref != null && detailHref.startsWith("/artist/");
                    String head = artistPage ? artistImage(o, hints.get(detailHref)) : o.optString("image", ""); // never an album cover as an artist's picture
                    android.util.Log.i("MelodixNativeUi", "detail hero href=" + detailHref + " image=" + head);
                    if (artistPage && head.isEmpty() && !o.optString("name", "").isEmpty()) { // no picture on the page: the initial on a round tile, like the search rows
                        TextView tile = text(o.optString("name").substring(0, 1).toUpperCase(), 72, TEXT, true);
                        tile.setGravity(Gravity.CENTER);
                        tile.setBackground(round(SURFACE, 200));
                        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(Hero.AVATAR), dp(Hero.AVATAR));
                        tp.gravity = Gravity.CENTER_HORIZONTAL; tp.topMargin = dp(8); tp.bottomMargin = 0;
                        header.addView(tile, tp);
                    }
                    if (head.isEmpty() && "/collection/tracks".equals(detailHref)) { // Spotify's liked songs cover: the blue-to-mint gradient with a white heart
                        TextView tile = text("\u2665", 96, 0xffffffff, true);
                        tile.setGravity(Gravity.CENTER);
                        tile.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { 0xff450af5, 0xffc4efd9 }));
                        clip(tile, 4); tile.setElevation(dp(24)); header.setClipChildren(false);
                        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(heroCoverDp()), dp(heroCoverDp()));
                        tp.gravity = Gravity.CENTER_HORIZONTAL; tp.topMargin = dp(8);
                        header.addView(tile, tp);
                    }
                    if (!head.isEmpty()) {
                        ImageView hero = new ImageView(activity);
                        final int heroDp = artistPage ? Hero.AVATAR : heroCoverDp();
                        hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        hero.setElevation(dp(24)); // the outline below gives the shadow its shape
                        header.setClipChildren(false);
                        hero.setBackground(round(SURFACE, artistPage ? 100 : 4));
                        if (artistPage) clip(hero, Hero.AVATAR); else clip(hero, 4); // a round picture for artists, a 4 dp corner for covers
                        load(hero, head, 320, new ValueCallback<Bitmap>() {
                            @Override public void onReceiveValue(final Bitmap b) {
                                if (!detailOpen || io.isShutdown()) return;
                                final String page = detailHref;
                                io.execute(new Runnable() { @Override public void run() {
                                    int c = Bitmap.createScaledBitmap(b, 1, 1, true).getPixel(0, 0); // average colour of the cover
                                    final int dark = Look.headerTop(c);
                                    main.post(new Runnable() { @Override public void run() {
                                        if (dead() || !detailOpen || !page.equals(detailHref)) return;
                                        detailTopColor = dark; detailTopHref = page;
                                        detailBar.setBackgroundColor(dark);
                                        libraryPane.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { dark, tone(dark, 0.16f), BG }));
                                    } });
                                } });
                            }
                        }, false, o.optString("name"));
                        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(heroDp), dp(heroDp));
                        hp.gravity = Gravity.CENTER_HORIZONTAL; hp.topMargin = dp(4); hp.bottomMargin = 0;
                        header.addView(hero, hp);
                    }
                    String name = o.optString("name", "");
                    if (!name.isEmpty() && !provisional && detailHref != null && detailHref.matches("/(album|artist|playlist)/.*")) {
                        try { record("viewed", new JSONObject().put("t", name).put("s", detailHref.startsWith("/album/") ? "Album" : detailHref.startsWith("/artist/") ? "Artiste" : "Playlist")
                                .put("i", head).put("h", detailHref).put("round", detailHref.startsWith("/artist/"))); } catch (Exception ignored) { }
                    }
                    if (!name.isEmpty()) {
                        TextView nt = text(name, 26, TEXT, true);
                        detailBarTitle.setText(name);
                        nt.setSingleLine(false);
                        nt.setMaxLines(2);
                        nt.setPadding(0, dp(16), 0, 0);
                        header.addView(nt);
                    }
                    JSONArray artistLinks = detailHref != null && detailHref.startsWith("/album/") ? o.optJSONArray("ar") : null;
                    if (artistLinks != null && artistLinks.length() > 0) {
                        LinearLayout arRow = new LinearLayout(activity);
                        arRow.setPadding(0, dp(6), 0, 0);
                        for (int k = 0; k < artistLinks.length(); k++) {
                            final String ah = artistLinks.optJSONObject(k).optString("h");
                            TextView at = text(artistLinks.optJSONObject(k).optString("t") + (k < artistLinks.length() - 1 ? " \u00b7 " : ""), 14, TEXT, false);
                            at.setClickable(true); at.setMinHeight(dp(40)); at.setGravity(Gravity.CENTER_VERTICAL); // a 16 dp line was the whole touch target
                            at.setContentDescription(artistLinks.optJSONObject(k).optString("t"));
                            at.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { openDetail(ah); } });
                            arRow.addView(at);
                        }
                        header.addView(arRow);
                    }
                    // Spotify's own one-line description of the page (artist listeners, album artist and year, playlist owner).
                    String desc = provisional ? o.optString("sub", "").trim() : o.optString("desc", "").trim();
                    // Only when it names this very page: the meta tag of a page left behind must never describe the new one.
                    if (!desc.isEmpty() && !name.isEmpty() && norm(desc).contains(norm(name))) {
                        TextView dt = text(desc, 14, SUBDUED, false);
                        dt.setSingleLine(false);
                        dt.setMaxLines(3);
                        dt.setEllipsize(TextUtils.TruncateAt.END);
                        dt.setPadding(0, dp(6), 0, 0);
                        header.addView(dt);
                    }
                    String ownerName = o.optString("ownerName", "").trim();
                    if (!ownerName.isEmpty() && !provisional) { // playlist owner as the page names it; the round avatar only when the page showed one
                        LinearLayout orow = new LinearLayout(activity);
                        orow.setGravity(Gravity.CENTER_VERTICAL);
                        orow.setPadding(0, dp(6), 0, 0);
                        String oimg = o.optString("ownerImg", "");
                        if (oimg.startsWith("https://")) {
                            ImageView oa = new ImageView(activity);
                            oa.setScaleType(ImageView.ScaleType.CENTER_CROP);
                            clip(oa, 12);
                            load(oa, oimg, 24);
                            LinearLayout.LayoutParams oap = new LinearLayout.LayoutParams(dp(24), dp(24)); oap.rightMargin = dp(8);
                            orow.addView(oa, oap);
                        }
                        TextView on = text(ownerName, 14, TEXT, true);
                        on.setSingleLine(true); on.setEllipsize(TextUtils.TruncateAt.END);
                        orow.addView(on, new LinearLayout.LayoutParams(0, -2, 1f));
                        header.addView(orow);
                    }
                    LinearLayout bar = new LinearLayout(activity);
                    bar.setGravity(Gravity.CENTER_VERTICAL);
                    String hk = detailHref == null ? "" : detailHref;
                    String countText = detailMetaText(o, a, provisional, artistPage);
                    TextView metaT = text(countText, 14, SUBDUED, false);
                    detailMetaView = metaT; detailMetaItems = a;
                    metaT.setPadding(0, dp(4), 0, 0);
                    header.addView(metaT);
                    android.util.Log.i("MelodixNativeUi", "detail header tot=" + o.optInt("total", 0) + " cmp=" + (o.optBoolean("complete") ? 1 : 0) + " rows=" + a.length() + " hdr=" + countText.replace(' ', '_') + " href=" + detailHref); // the text just built, logged after it exists
                    final String pageLink = shareLink(hk);
                    final String pageName = name;
                    java.util.List<String> acts = Hero.actions(hk, provisional, !pageLink.isEmpty());
                    boolean firstIcon = true;
                    final String saveUri = !provisional && (hk.startsWith("/playlist/") || hk.startsWith("/album/")) ? uriOf(hk) : "";
                    if (!saveUri.isEmpty()) { // Spotify's heart of a playlist or album page: save it to the library (hidden until the engine says whether it is saved)
                        ToolIcon sv = pageSaveHeart(saveUri, name, hk);
                        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(dp(Hero.TARGET), dp(Hero.TARGET));
                        vp.leftMargin = dp(-10); // the heart ink is wider than 24 dp: -12 would put it on the clipped edge, like the playlist magnifier was
                        bar.addView(sv, vp); firstIcon = false;
                    }
                    if (acts.contains("share")) { // the ⋯ sheet keeps "Partager" and "Copier le lien" as well
                        ToolIcon sh = new ToolIcon(activity, "g_share");
                        sh.setScale(0.55f); // 22 dp wide ink in the 48 dp cell
                        sh.setContentDescription("Partager");
                        sh.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                            buzz(v);
                            activity.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, pageLink).putExtra(Intent.EXTRA_SUBJECT, pageName), "Partager"));
                        } });
                        pressFx(sh);
                        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(Hero.TARGET), dp(Hero.TARGET));
                        sp.leftMargin = dp(-12); // the glyph, not its touch target, sits on the page margin
                        bar.addView(sh, sp); firstIcon = false;
                    }
                    ToolIcon pageDots = acts.contains("dots") ? dotsButton(name, detailKindLabel(hk), head, hk) : null;
                    if (pageDots != null) { // top right, on a dark disc, as in Spotify
                        pageDots.setBackground(round(0x66000000, 24));
                        topRow.addView(pageDots, new LinearLayout.LayoutParams(dp(48), dp(48)));
                    }
                    bar.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
                    if (acts.contains("shuffle")) { // the player's own shuffle toggle (same engine call as the full player)
                        final ToolIcon shuf = new ToolIcon(activity, "shuffle");
                        shuf.setScale(PlayerMetrics.SHUFFLE_SCALE);
                        shuf.setTint(curShuffle ? GREEN : SUBDUED);
                        setOn(shuf, curShuffle);
                        shuf.setContentDescription("Al\u00e9atoire");
                        shuf.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                            toggleShuffle(v);
                            shuf.setTint(curShuffle ? GREEN : SUBDUED); setOn(shuf, curShuffle);
                        } });
                        pressFx(shuf);
                        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(dp(Hero.TARGET), dp(Hero.TARGET));
                        shp.rightMargin = dp(8);
                        bar.addView(shuf, shp);
                    }
                    // Play the open playlist or album with Spotify's own play button in the hidden page (real playback, same engine).
                    PlayIcon play = new PlayIcon(activity);
                    play.setIconColor(0xff000000);
                    play.setBackground(round(GREEN, 24));
                    heroPlay = play; play.setPlaying(Hero.ctxPlaying(playCtxHref, detailHref, curPlaying));
                    play.setContentDescription(Hero.ctxPlaying(playCtxHref, detailHref, curPlaying) ? "Pause" : "Lire");
                    play.setClickable(true);
                    play.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
                        buzz(x);
                        if (provisional) { playAfterRenderHref = detailHref; toast("Lecture d\u00e8s que la page est lue"); return; }
                        if (Hero.ctxPlaying(playCtxHref, detailHref, curPlaying)) { togglePlay(x); return; } // this page is playing: the big button pauses it, as on Spotify
                        playCtxHref = detailHref;
                        js("(function(){var b=document.querySelector('[data-testid=play-button]');if(b){b.click();return 'ok';}return 'no-play-button';})()", null);
                    } });
                    pressFx(play);
                    bar.addView(play, new LinearLayout.LayoutParams(dp(Hero.PLAY), dp(Hero.PLAY)));
                    LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
                    bl.topMargin = dp(12); bl.bottomMargin = dp(12);
                    header.addView(bar, bl);
                    if (artistPage && !provisional) {
                        final String href0 = detailHref;
                        LinearLayout ar = new LinearLayout(activity);
                        ar.setPadding(0, dp(8), 0, 0);
                        if (o.has("follow")) {
                            final boolean fol = o.optBoolean("follow");
                            TextView fb = text(fol ? "Abonn\u00e9" : "Suivre", 13, fol ? TEXT : 0xff000000, true);
                            fb.setGravity(Gravity.CENTER);
                            fb.setPadding(dp(16), 0, dp(16), 0);
                            fb.setBackground(pill(fol ? CHIP : GREEN, 16));
                            fb.setContentDescription(fol ? "Abonn\u00e9" : "Suivre");
                            fb.setClickable(true);
                            final String before = artistKey(o, true);
                            fb.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                                buzz(v);
                                artistAct(href0, "f", "", true, before, "Connexion Spotify requise");
                            } });
                            pressFx(fb);
                            LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-2, dp(CHIP_TAP));
                            fl.rightMargin = dp(8);
                            ar.addView(fb, fl);
                        }
                        JSONArray chips = o.optJSONArray("chips");
                        for (int ci = 0; chips != null && ci < chips.length(); ci++) {
                            final String cl = chips.optJSONObject(ci).optString("t");
                            boolean on = chips.optJSONObject(ci).optBoolean("on");
                            TextView cv = text(cl, 13, on ? 0xff000000 : TEXT, false);
                            cv.setGravity(Gravity.CENTER);
                            cv.setPadding(dp(14), 0, dp(14), 0);
                            cv.setBackground(pill(on ? GREEN : CHIP, 16));
                            cv.setContentDescription(cl);
                            cv.setClickable(true);
                            final String before = artistKey(o, false);
                            cv.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                                buzz(v);
                                artistAct(href0, "c", cl, false, before, "Cette liste n\u2019a pas chang\u00e9");
                            } });
                            pressFx(cv);
                            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, dp(CHIP_TAP));
                            cp.rightMargin = dp(8);
                            ar.addView(cv, cp);
                        }
                        if (ar.getChildCount() > 0) {
                            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(activity);
                            hs.setHorizontalScrollBarEnabled(false);
                            hs.addView(ar);
                            header.addView(hs, new LinearLayout.LayoutParams(-1, -2));
                        }
                    }
                    // Search and sort inside this page's tracks (already loaded: nothing is fetched). Playlists, albums and Liked Songs only:
                    // an artist's popular tracks are a short fixed list, and Spotify shows no search there.
                    if (Hero.searchSort(a.length(), artistPage)) {
                        final String[] curQ = { "" };
                        final LinearLayout innerRow = new LinearLayout(activity);
                        innerRow.setGravity(Gravity.CENTER_VERTICAL);
                        final MiniGlyph mag = new MiniGlyph(activity, "search", SUBDUED);
                        final EditText inner = new EditText(activity);
                        final View gap = new View(activity);
                        inner.setSingleLine(true);
                        inner.setVisibility(View.GONE);
                        inner.setHint("Rechercher dans cette page");
                        inner.setContentDescription("Rechercher dans cette page");
                        inner.setHintTextColor(0xffa0a0a0);
                        inner.setTextColor(TEXT);
                        inner.setTextSize(14);
                        inner.setPadding(dp(12), 0, dp(12), 0);
                        inner.setBackground(pill(CHIP, CHIP_R));
                        final TextView countTv = text("", 12, SUBDUED, false);
                        countTv.setVisibility(View.GONE);
                        inner.addTextChangedListener(new android.text.TextWatcher() {
                            @Override public void beforeTextChanged(CharSequence c, int x, int y, int z) { }
                            @Override public void onTextChanged(CharSequence c, int x, int y, int z) { }
                            @Override public void afterTextChanged(android.text.Editable e) {
                                curQ[0] = e.toString(); detailQ = curQ[0]; detailQFor = String.valueOf(detailHref);
                                renderTrackView(trackBox, o, allTracks, curQ[0]);
                                boolean hasQ = !curQ[0].trim().isEmpty();
                                countTv.setText(Hero.filterCount(hasQ ? searchLibraryItems(allTracks, curQ[0]).length() : 0, allTracks.length(), hasQ, o.optBoolean("complete") && !detailReading));
                                countTv.setVisibility(hasQ ? View.VISIBLE : View.GONE);
                            }
                        });
                        mag.setClickable(true);
                        mag.setContentDescription("Rechercher dans cette page");
                        mag.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                            boolean open = inner.getVisibility() != View.VISIBLE; detailQOpen = open; detailQFor = String.valueOf(detailHref);
                            inner.setVisibility(open ? View.VISIBLE : View.GONE);
                            gap.setVisibility(open ? View.GONE : View.VISIBLE);
                            mag.setTint(open ? GREEN : SUBDUED);
                            if (open) { inner.requestFocus(); android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE); if (im != null) im.showSoftInput(inner, 0); }
                            else if (!curQ[0].isEmpty()) inner.setText(""); // closing the field clears the filter (afterTextChanged redraws)
                        } });
                        pressFx(mag);
                        // The page is drawn again each time the read brings more rows: the field, its text and its focus were rebuilt empty, so a search typed
                        // while a long playlist was still loading vanished. They are put back for the same page.
                        if (Hero.keepQuery(detailQFor, detailHref, detailQOpen, detailQ)) {
                            inner.setVisibility(View.VISIBLE); gap.setVisibility(View.GONE); mag.setTint(GREEN);
                            if (!detailQ.isEmpty()) { inner.setText(detailQ); inner.setSelection(detailQ.length()); }
                            if (detailQOpen) inner.requestFocus();
                        }
                        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(dp(Hero.TARGET), dp(Hero.TARGET));
                        mp.leftMargin = dp(-6); // -12 put the magnifier's ink past the list's edge, where it was clipped (user's screenshot)
                        innerRow.addView(mag, mp);
                        innerRow.addView(inner, new LinearLayout.LayoutParams(0, dp(40), 1f));
                        innerRow.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));
                        // "Ordre" as a small text button with a chevron; it cycles the sort as before.
                        LinearLayout sortBtn = new LinearLayout(activity);
                        sortBtn.setGravity(Gravity.CENTER_VERTICAL);
                        sortBtn.setPadding(dp(8), 0, dp(4), 0);
                        final TextView sortChip = text(Hero.sortLabel(detailSort), 13, TEXT, false);
                        sortBtn.addView(sortChip, new LinearLayout.LayoutParams(-2, -2));
                        sortBtn.addView(new MiniGlyph(activity, "down", TEXT), new LinearLayout.LayoutParams(dp(16), dp(16)));
                        sortBtn.setContentDescription("Trier : " + SORT_NAMES[detailSort]);
                        sortBtn.setClickable(true);
                        final LinearLayout sortRef = sortBtn;
                        sortBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                            buzz(v);
                            android.widget.PopupMenu pm = new android.widget.PopupMenu(activity, v);
                            for (int k = 0; k < SORT_NAMES.length; k++) pm.getMenu().add(0, k, k, SORT_NAMES[k]).setCheckable(true).setChecked(k == detailSort);
                            pm.getMenu().setGroupCheckable(0, true, true);
                            pm.setOnMenuItemClickListener(new android.widget.PopupMenu.OnMenuItemClickListener() { @Override public boolean onMenuItemClick(android.view.MenuItem it) {
                                detailSort = it.getItemId(); // only keys the rows can support: title and artist (rows carry no duration, album or date)
                                sortChip.setText(Hero.sortLabel(detailSort));
                                sortRef.setContentDescription("Trier : " + SORT_NAMES[detailSort]);
                                renderTrackView(trackBox, o, allTracks, curQ[0]);
                                return true;
                            } });
                            pm.show();
                        } });
                        pressFx(sortBtn);
                        innerRow.addView(sortBtn, new LinearLayout.LayoutParams(-2, dp(CHIP_TAP)));
                        View sep = new View(activity); // thin rule between the action row and the sort row
                        sep.setBackgroundColor(0x1fffffff);
                        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, 1);
                        sl.topMargin = dp(4);
                        header.addView(sep, sl);
                        header.addView(innerRow, new LinearLayout.LayoutParams(-1, -2));
                        header.addView(countTv, new LinearLayout.LayoutParams(-1, -2));
                    }
                    libraryRows.addView(header, 0);
                    root.requestFocus(); // rows added after the tap take no focus: the Android back key needs the root to hold it
                    libraryStatus.setText("");
                }
            }
        }
    }

    // Tracks of the open playlist or album, read from Spotify's own page (title, subtitle, link).
    private static final String DETAIL_JS = "(function(){"
            + "function IN(r){var m=document.querySelector('main');return(!m||m.contains(r))&&!r.closest('nav,aside,[role=navigation],[data-testid=left-sidebar],#Desktop_LeftSidebar_Id')}function TRR(){var a=[].slice.call(document.querySelectorAll('[data-testid=tracklist-row]'));var b=[].slice.call(document.querySelectorAll('[role=row][aria-rowindex]')).filter(function(r){return +r.getAttribute('aria-rowindex')>1&&!r.querySelector('[role=columnheader]')});return (b.length>a.length?b:a).filter(IN);}"
            + "function xt(e){var t=e.innerText,b=e.querySelector('[aria-label=\"Explicit\"],[aria-label=\"Explicite\"],[title=\"Explicit\"],[title=\"Explicite\"]');if(!b)return t;var x=(b.textContent||'').trim(),L=t.split('\\n');if(!x)return t;for(var i=1;i<L.length;i++){var y=L[i].trim();if(y.indexOf(x)===0&&y.length>x.length){L[i]=y.slice(x.length).trim();break;}}return L.join('\\n');}"
            + "function RI(e){var x=e&&e.closest&&e.closest('[aria-rowindex]');return x?+x.getAttribute('aria-rowindex')||0:0;}"
            + "var seen=[],out=[],trs=TRR(),anyLink=false;function ONE(row,a){var lines=xt(row).split('\\n').map(function(x){return x.trim()}).filter(function(x){return x&&x!=='E';});var img=row.querySelector('img');"
            + "var item={h:a?(a.getAttribute('href')||'').split('?')[0]:'',t:lines[0]||(a?a.textContent.trim():''),s:lines[1]||'',i:img?img.src:'',r:RI(row)};return item;}"
            // a track listed twice is two rows: dedupe by row element, never by href
            + "document.querySelectorAll('main a[href^=\"/track/\"]').forEach(function(a){var row=a.closest('[data-testid=tracklist-row]')||a.closest('[role=row]')||a.parentElement;if(seen.indexOf(row)>=0)return;seen.push(row);anyLink=true;out.push(ONE(row,a));});"
            // rows with no /track/ link (local files, unavailable tracks): kept in page order, flagged u when the page otherwise has links
            + "if(!out.length)trs.forEach(function(row,ix){var it=ONE(row,null);var L=xt(row).split('\\n').map(function(x){return x.trim()}).filter(function(x){return x&&x!=='E'&&!/^\\d+$/.test(x)&&!/^\\d+:\\d\\d$/.test(x)});it.t=L[0]||'';it.s=L[1]||'';it.k=ix;out.push(it);});"
            + "else if(trs.length>out.length){var have=out.map(function(o){return o.r+'|'+o.t});var all=[];trs.forEach(function(row){var a=row.querySelector('a[href^=\"/track/\"]');var it=ONE(row,a);if(!a){var L=xt(row).split('\\n').map(function(x){return x.trim()}).filter(function(x){return x&&x!=='E'&&!/^\\d+$/.test(x)&&!/^\\d+:\\d\\d$/.test(x)});it.t=L[0]||'';it.s=L[1]||'';it.u=1;}all.push(it);});if(all.length>=out.length)out=all;}"
            + "var al=[],as={};document.querySelectorAll('main a[href^=\"/album/\"]').forEach(function(a){"
            + "var h=(a.getAttribute('href')||'').split('?')[0];if(as[h]||al.length>=60)return;as[h]=1;"
            + "var card=a.closest('[data-encore-id=card]')||a.closest('[role=row]')||a.parentElement;"
            + "var lines=card?xt(card).split('\\n').map(function(x){return x.trim()}).filter(Boolean):[];"
            + "var img=card&&card.querySelector('img');al.push({h:h,t:lines[0]||a.textContent.trim(),s:lines[1]||'',i:img?img.src:''});});"
            + "var h1=document.querySelector('main h1');var hi=null,cdn=/scdn\\.co\\/image\\/|mosaic\\.scdn\\.co/;"
            + "document.querySelectorAll('main img[src^=\"https://\"]').forEach(function(im){var u=im.currentSrc||im.src||'';if(!hi&&cdn.test(u))hi=im;});"
            + "var md=document.querySelector('meta[property=\"og:description\"]'),oi=document.querySelector('meta[property=\"og:image\"]');"
            // Album page only, real page text: release date, copyright lines, artist links, disc headings (with the first row index of each disc).
            + "var ex={};if(/^\\/album\\//.test(location.pathname)){var r0=TRR()[0],LF=[].slice.call(document.querySelectorAll('main span,main p,main div,main a')).filter(function(e){return !e.children.length&&!e.closest('[data-testid=tracklist-row]')&&(e.textContent||'').trim();});"
            + "function TX(e){return e.textContent.trim().replace(/\\s+/g,' ');}"
            + "var cp=[],rel='',dc=[],ar=[],asn={};LF.forEach(function(e){var t=TX(e);"
            + "if(/^(\\u00a9|\\u2117|\\(c\\)|\\(p\\))/i.test(t)){if(cp.indexOf(t)<0)cp.push(t);}"
            + "else if(!rel&&(/^\\d{1,2}\\s+\\S+\\s+\\d{4}$/.test(t)||/^[A-Za-z]+\\s+\\d{1,2},\\s+\\d{4}$/.test(t)))rel=t;"
            + "else if(/^(Disque|Disc|CD)\\s*\\d+$/i.test(t)){var nx=TRR().filter(function(rw){return e.compareDocumentPosition(rw)&4;})[0],ri=RI(nx);if(ri)dc.push({t:t,r:ri});}"
            + "else if(e.tagName==='A'&&/^\\/artist\\//.test(e.getAttribute('href')||'')&&(!r0||(r0.compareDocumentPosition(e)&2))&&!e.closest('[data-encore-id=card]')){var ah=e.getAttribute('href').split('?')[0];if(!asn[ah]&&ar.length<8){asn[ah]=1;ar.push({h:ah,t:t});}}});"
            + "ex={rel:rel,cp:cp.slice(0,4),ar:ar,dc:dc};}"
            + "var cnt={mainTrack:document.querySelectorAll('main a[href^=\"/track/\"]').length,testidRow:document.querySelectorAll('[data-testid=tracklist-row]').length,roleRow:document.querySelectorAll('[role=row]').length,allTrack:document.querySelectorAll('a[href^=\"/track/\"]').length};"
            // Playlist owner: the first /user/ link's text and, only when the page really shows one, its avatar image (same link href).
            + "var on='',oa='',oh0='';if(/^\\/playlist\\//.test(location.pathname))document.querySelectorAll('main a[href^=\"/user/\"]').forEach(function(a){var h=(a.getAttribute('href')||'').split('?')[0],t=a.textContent.trim(),im=a.querySelector('img'),u=im?(im.currentSrc||im.src||''):'';if(!oh0)oh0=h;if(h!==oh0)return;if(!on&&t)on=t;if(!oa&&/^https:/.test(u))oa=u;});"
            + "return JSON.stringify({cnt:cnt,path:location.pathname,desc:md?(md.getAttribute('content')||''):'',ogimg:oi?(oi.getAttribute('content')||''):'',name:h1?h1.textContent.trim():'',image:hi?(hi.currentSrc||hi.src):'',items:out,albums:al,rel:ex.rel||'',cp:ex.cp||[],ar:ex.ar||[],dc:ex.dc||[],ownerName:on,ownerImg:oa});})()";

    // An artist page, read from Spotify's own page: the popular tracks (once "Voir plus" is opened: Spotify shows 5, then 10), every
    // titled section of cards (discography, appears on, fans also like…) and the follow state when the page shows its button.
    // Popular rows keep their /track/ link when they have one; a linkless row keeps the title/subtitle lines playRowByTitle matches.
    // pending: "Voir plus" was just clicked (at most 3 times per page) or no section is rendered yet, so the page is read again.
    static final String ARTIST_JS = "(function(){var w=window;function T(x){return x.trim()}function H(a){return (a.getAttribute('href')||'').split('?')[0]}"
            + "function IN(r){var m=document.querySelector('main');return(!m||m.contains(r))&&!r.closest('nav,aside,[role=navigation],[data-testid=left-sidebar],#Desktop_LeftSidebar_Id')}function TRR(){var a=[].slice.call(document.querySelectorAll('[data-testid=tracklist-row]'));var b=[].slice.call(document.querySelectorAll('[role=row][aria-rowindex]')).filter(function(r){return +r.getAttribute('aria-rowindex')>1&&!r.querySelector('[role=columnheader]')});return (b.length>a.length?b:a).filter(IN);}"
            + "function LN(e){return (e.innerText||'').split('\\n').map(T).filter(function(x){return x&&x!=='E'&&!/^\\d+$/.test(x)&&!/^\\d+:\\d\\d$/.test(x)});}"
            + "var rows=TRR(),out=[],seen={};rows.forEach(function(r){var L=LN(r);if(!L.length)return;var a=r.querySelector('a[href^=\"/track/\"]'),h=a?H(a):'',k=h||('row|'+L[0]+'|'+(L[1]||''));if(seen[k])return;seen[k]=1;"
            + "var img=r.querySelector('img');out.push({h:h,t:L[0],s:L[1]||'',i:img?img.src:''});});"
            + "var p=location.pathname;if(w.__mlArtP!==p){w.__mlArtP=p;w.__mlArtN=0;}var more=null,pending=false;"
            + "if(rows.length){var box=rows[0].closest('section')||document.querySelector('main')||document.body;[].slice.call(box.querySelectorAll('button,[role=button]')).forEach(function(b){if(!more&&/^(voir plus|afficher plus|see more|show more)$/i.test(T(b.textContent||'')))more=b;});}"
            + "if(more&&w.__mlArtN<3&&/^\\/artist\\//.test(p)){w.__mlArtN++;more.click();pending=true;}"
            + "var CL=/^\\/(album|artist|playlist|show)\\//,sh=[];[].slice.call(document.querySelectorAll('main section')).forEach(function(s){var hd=s.querySelector('h2');if(!hd||hd.closest('section')!==s)return;var t=T(hd.textContent||''),it=[],hs={},done=[];"
            + "[].slice.call(s.querySelectorAll('a[href]')).forEach(function(a){if(a.closest('section')!==s||a.closest('[data-testid=tracklist-row],[role=row]'))return;var h=H(a);if(!CL.test(h)||hs[h])return;"
            + "var c=a.closest('[data-encore-id=card]')||a.parentElement;if(done.indexOf(c)>=0)return;done.push(c);hs[h]=1;var L=(c.innerText||'').split('\\n').map(T).filter(Boolean),img=c.querySelector('img');"
            + "it.push({h:h,t:L[0]||T(a.textContent||''),s:L[1]||'',i:img?img.src:'',round:/^\\/artist\\//.test(h)});});if(t&&it.length)sh.push({t:t,items:it});});"
            + "if(!sh.length)pending=true;"
            + "var fo=null;[].slice.call(document.querySelectorAll('main button')).forEach(function(b){var x=T(b.textContent||'');if(fo!==null)return;if(/^(suivre|follow)$/i.test(x))fo=false;else if(/^(abonn\\u00e9.{0,4}|following)$/i.test(x))fo=true;});"
            + "var ch=[];[].slice.call(document.querySelectorAll('main button,main [role=button],main [role=checkbox],main [role=radio]')).forEach(function(b){var x=T(b.textContent||'');if(/^(albums?|singles?\\s+(et|and)\\s+eps?|singles?|compilations?)$/i.test(x)&&!ch.some(function(c){return c.t===x}))ch.push({t:x,on:b.getAttribute('aria-pressed')==='true'||b.getAttribute('aria-checked')==='true'||b.getAttribute('aria-selected')==='true'});});"
            + "var h1=document.querySelector('main h1'),hi=null,cdn=/scdn\\.co\\/image\\//;document.querySelectorAll('main img[src^=\"https://\"]').forEach(function(im){var u=im.currentSrc||im.src||'';if(!hi&&cdn.test(u))hi=im;});"
            + "var md=document.querySelector('meta[property=\"og:description\"]'),oi=document.querySelector('meta[property=\"og:image\"]');"
            + "var o={path:p,desc:md?(md.getAttribute('content')||''):'',ogimg:oi?(oi.getAttribute('content')||''):'',name:h1?T(h1.textContent||''):'',image:hi?(hi.currentSrc||hi.src):'',items:out,shelves:sh,pending:pending};"
            + "if(ch.length)o.chips=ch;if(fo!==null)o.follow=fo;return JSON.stringify(o);})()";

    /** Clicks the artist page's own follow button (kind f) or a discography chip (kind c, by its label), as the engine's own controls are. */
    private static final String ARTIST_CLICK_JS = "(function(k,l){var b=null;[].slice.call(document.querySelectorAll('main button,main [role=button],main [role=checkbox],main [role=radio]')).forEach(function(x){var t=(x.textContent||'').trim();if(!b&&(k==='f'?/^(suivre|follow|abonn\\u00e9.{0,4}|following)$/i.test(t):t===l))b=x;});if(!b)return 'no';b.click();return 'ok';})";

    // Playlists, albums and artists listed on Spotify's library page (link, title, subtitle, cover); nothing invented.
    // Signed in, Spotify lists the library in "Your Library" rows (aria-labelledby="listrow-title-spotify:playlist:ID"),
    // outside <main>: read those first, then the page's own links (signed out, the collection page).
    // Both lists are virtualised (only rows near the screen exist): each call keeps what it sees in window.__mlLibM (by link,
    // ordered by aria-rowindex), scrolls each list on by most of a screen and says whether it reached the bottom. No count cap.
    // __ID__: one id per read; a new id goes back to the top with an empty map and returns no items (the rows render after the scroll).
    private static final String LIBRARY_JS =
            "(function(id){"
            + "function xt(e){var t=e.innerText,b=e.querySelector('[aria-label=\"Explicit\"],[aria-label=\"Explicite\"],[title=\"Explicit\"],[title=\"Explicite\"]');if(!b)return t;var x=(b.textContent||'').trim(),L=t.split('\\n');if(!x)return t;for(var i=1;i<L.length;i++){var y=L[i].trim();if(y.indexOf(x)===0&&y.length>x.length){L[i]=y.slice(x.length).trim();break;}}return L.join('\\n');}"
            + "var w=window,col=/^\\/collection/.test(location.pathname);"
            + "function SC(el){while(el&&el!==document.body){if(el.scrollHeight>el.clientHeight+20&&/(auto|scroll)/.test(getComputedStyle(el).overflowY))return el;el=el.parentElement;}return null;}"
            + "function LR(){return [].slice.call(document.querySelectorAll('[aria-labelledby*=\"listrow-title-spotify:\"]'));}"
            + "function ML(){return col?[].slice.call(document.querySelectorAll('main a[href]')).filter(function(a){return /^\\/(playlist|album|artist)\\//.test((a.getAttribute('href')||'').split('?')[0]);}):[];}"
            + "function SS(){var s=[],r=LR(),m=ML(),a=r.length&&SC(r[0].parentElement),b=m.length&&(SC(m[0].parentElement)||document.scrollingElement||document.documentElement);if(a)s.push(a);if(b&&s.indexOf(b)<0)s.push(b);return s;}"
            + "if(w.__mlLibId!==id){w.__mlLibId=id;w.__mlLibM={};w.__mlLibK={};w.__mlLibN=0;SS().forEach(function(s){s.scrollTop=0;});return JSON.stringify({path:location.pathname,reset:1});}"
            + "var M=w.__mlLibM,K=w.__mlLibK;"
            + "function RI(e){var x=e.closest('[aria-rowindex]');return x?+x.getAttribute('aria-rowindex')||0:0;}"
            + "function add(o,g,e){var img=e&&e.querySelector('img');o.i=img?img.src:'';if(M[o.h]){if(!M[o.h].i)M[o.h].i=o.i;return;}o.g=g;o.r=RI(e);o.k=w.__mlLibN++;M[o.h]=o;}"
            + "LR().forEach(function(r){var m=/listrow-title-(spotify:(playlist|album|artist|show|collection):([\\w:]+))/.exec(r.getAttribute('aria-labelledby')||'');if(!m)return;"
            + "var h=m[2]==='collection'?'/collection/tracks':'/'+m[2]+'/'+m[3];"
            + "var te=document.getElementById('listrow-title-'+m[1]),se=document.getElementById('listrow-subtitle-'+m[1]);var t=te?te.textContent.trim():'';if(!t)return;"
            + "add({h:h,t:t,s:se?xt(se).replace(/\\s+/g,' ').trim():''},0,r);});"
            + "ML().forEach(function(a){var h=(a.getAttribute('href')||'').split('?')[0];if(M[h])return;"
            + "var card=a.closest('[data-encore-id=card]')||a.closest('[role=row]')||a.parentElement;"
            + "var lines=card?xt(card).split('\\n').map(function(x){return x.trim()}).filter(Boolean):[];"
            + "var t=lines[0]||a.textContent.trim();if(card&&card.__mlSeen)return;if(card)card.__mlSeen=1;add({h:h,t:t,s:lines[1]||''},1,card);});"
            + "var moved=false,bottom=true;SS().forEach(function(s){var b=s.scrollTop;s.scrollTop=b+Math.max(200,Math.floor(s.clientHeight*0.8));if(s.scrollTop>b)moved=true;if(s.scrollTop+s.clientHeight<s.scrollHeight-4)bottom=false;});"
            + "var r0=LR()[0],gr=r0&&r0.closest('[aria-rowcount]'),tot=gr?parseInt(gr.getAttribute('aria-rowcount'),10)||0:0;"
            + "var out=Object.keys(M).map(function(h){return M[h];}).sort(function(a,b){return a.g-b.g||(a.r&&b.r?a.r-b.r:0)||a.k-b.k;}).map(function(o){return {h:o.h,t:o.t,s:o.s,i:o.i};});"
            + "return JSON.stringify({path:location.pathname,lib:col&&!!document.querySelector('main'),items:out,n:out.length,total:tot,bottom:bottom,moved:moved});})(__ID__)";

    // Spotify's own search page: every result in page order (top result, track rows, artist/album/playlist/show cards), read only.
    // Track rows are read as rows: with no /track/ link (Spotify's current markup) the row keeps h:'' and its title/artist lines,
    // filtered as playRowByTitle() matches them, so a tap plays the page's own row (not the artist link inside it).
    // Deduped by link (a linkless row by title|artist, the only thing playRowByTitle can tell apart). No cap: the page itself
    // renders a bounded set (one /search/<q> page or one type page), and the old 30 cut the albums and playlists shelves.
    private static final String SEARCH_JS = "(function(){"
            + "function xt(e){var t=e.innerText,b=e.querySelector('[aria-label=\"Explicit\"],[aria-label=\"Explicite\"],[title=\"Explicit\"],[title=\"Explicite\"]');if(!b)return t;var x=(b.textContent||'').trim(),L=t.split('\\n');if(!x)return t;for(var i=1;i<L.length;i++){var y=L[i].trim();if(y.indexOf(x)===0&&y.length>x.length){L[i]=y.slice(x.length).trim();break;}}return L.join('\\n');}"
            + "function T(x){return x.trim()}function H(a){return (a.getAttribute('href')||'').split('?')[0]}var D=/^\\d+:\\d\\d$/;"
            + "var RS='[data-testid=tracklist-row],[role=row][aria-rowindex]',CS='[data-encore-id=card],[data-testid=top-result-card]',TY=/^\\/(track|album|artist|playlist|show|episode|user|audiobook)\\//;"
            + "var seen={},done=new Set(),out=[];"
            + "function card(a,c){var h=H(a);if(done.has(c))return;done.add(c);if(seen[h])return;seen[h]=1;"
            + "var L=xt(c).split('\\n').map(T).filter(Boolean),img=c.querySelector('img'),t=L[0]||a.textContent.trim(),k=t+'|'+(L[1]||'');if(seen[k])return;seen[k]=1;"
            + "out.push({h:h,t:t,s:L[1]||'',i:img?img.src:''});}"
            + "document.querySelectorAll('main a[href],main [data-testid=tracklist-row],main [role=row][aria-rowindex]').forEach(function(e){"
            + "if(e.tagName==='A'){if(!TY.test(H(e)))return;var r=e.closest(RS);if(r&&done.has(r))return;card(e,e.closest(CS)||r||e.parentElement);return;}"
            + "var up=e.parentElement&&e.parentElement.closest(RS);if(up&&done.has(up)){done.add(e);return;}"
            + "if(e.querySelector('[role=columnheader]'))return;"
            + "var raw=(e.innerText||'').split('\\n').map(T).filter(Boolean),L=raw.filter(function(x){return x!=='E'&&!/^\\d+$/.test(x)&&!D.test(x)});if(!L[0])return;"
            + "var tl=e.querySelector('a[href^=\"/track/\"]');"
            + "if(!tl&&!e.matches('[data-testid=tracklist-row]')&&!e.querySelector('[data-testid=tracklist-row]')&&!raw.some(function(x){return D.test(x)}))return;" // not a track row: its links are read as cards
            + "done.add(e);var h=tl?H(tl):'',k=h||('row|'+L[0]+'|'+(L[1]||''));if(seen[k])return;seen[k]=1;"
            + "var img=e.querySelector('img');out.push({h:h,t:L[0],s:L[1]||'',i:img?img.src:''});});"
            + "return JSON.stringify({path:location.pathname,items:out});})()";

    private static final java.util.regex.Pattern ACT_NAME = java.util.regex.Pattern.compile("window\\.(act\\w+)");

    /** The DOM target SpotiDuck's own command uses (same selectors, no positional fallback). When it is absent the command
     *  would do nothing, so act() returns "noop" instead of a false "ok". */
    private static final java.util.Map<String, String> ACT_TARGET = new java.util.HashMap<String, String>();
    static {
        ACT_TARGET.put("actPlayPause", "document.querySelector('button[data-testid=\"control-button-playpause\"]')||window.pBtn");
        ACT_TARGET.put("actShuffle", "window.Melodix&&window.Melodix.Platform&&window.Melodix.Platform.PlayerAPI||document.querySelector('button[data-testid=\"control-button-shuffle\"]')||document.querySelector('button[data-testid*=\"shuffle\"]')||document.querySelector('button[aria-label*=\"shuffle\" i]')");
        ACT_TARGET.put("actRepeat", "window.Melodix&&window.Melodix.Platform&&window.Melodix.Platform.PlayerAPI||document.querySelector('button[data-testid=control-button-repeat]')");
        ACT_TARGET.put("actAddToFav", "document.querySelector('div[data-testid=now-playing-widget]>div:last-child>button')");
        ACT_TARGET.put("actSeek", "document.querySelector('div[data-testid=playback-progressbar] input[type=range]')");
    }

    /** An engine command, then a fresh read of the player a moment later: the shown state follows at once, not at the next second.
     *  The engine's function must exist: when it does not, the command did not run and the optimistic display is put back to what
     *  the engine reports (no silent failure). The command text itself is unchanged. */
    /** Shuffle without a page button: the command goes out as the web player sends its own; the display is undone when it is refused. */
    private boolean connectSetting(final String name, final String endpoint, final boolean value) {
        pagePlay(NET_CMD_JS.replace("__E__", JSONObject.quote(endpoint)).replace("__V__", String.valueOf(value)), new OpDone() { @Override public void done(boolean ok, JSONObject r) {
            JSONObject v = ok && r != null ? r.optJSONObject("v") : null;
            boolean sent = v != null && v.optInt("absent") == 0 && v.optBoolean("ok");
            directLast = (v == null ? "réglage " + endpoint + " : échec" : v.optInt("absent") > 0 ? "réglage " + endpoint + " : aucune commande de lecture capturée (code " + v.optInt("absent") + ")" : "réglage " + endpoint + " : HTTP " + v.optInt("st"));
            diagPlayCmd();
            if (sent) { android.util.Log.i("MelodixNativeUi", "setting " + endpoint + " sent " + value); return; }
            if (name.equals("actShuffle")) { holdShuffle = 0; curShuffle = !value; paintShuffle(curShuffle); }
            toast(v != null && v.optInt("absent") > 0 ? "Lancez d’abord un titre pour changer le mode aléatoire" : "Le mode aléatoire n’a pas été pris en compte par Spotify");
        } });
        return true;
    }
    private void act(final String call) {
        java.util.regex.Matcher m = ACT_NAME.matcher(call);
        final String name = m.find() ? m.group(1) : "";
        if ((name.equals("actSkipForward") || name.equals("actSkipBack")) && !tap(name)) return;
        String target = ACT_TARGET.get(name);
        String guard = target == null ? "" : "if(!(" + target + "))return \"noop\";";
        // like button: the engine's selector gone, the button found by FAV_BTN_JS is clicked directly (the real Spotify control)
        if (name.equals("actAddToFav")) guard = "if(!(" + target + ")){var f=(" + FAV_BTN_JS + ")();if(!f.el)return \"noop\";f.el.click();return \"ok\";}";
        js("(function(){" + (name.equals("actAddToFav") ? "" : "if(typeof window." + name + "!==\"function\")return \"missing\";") + guard + (name.equals("actAddToFav") ? "if(typeof window.actAddToFav!==\"function\")return \"missing\";" : "") + call + ";return \"ok\";})()", new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                if (v != null && v.contains("\"ok\"")) return;  // "noop" and "missing" both mean: not run
                if (name.equals("actShuffle") && connectSetting(name, "set_shuffling_context", curShuffle)) return; // no shuffle button on this page layout: the player command instead
                // only the failed command's optimistic display is dropped: another command's pending hold stays
                if (name.equals("actPlayPause")) holdPlay = 0; else if (name.equals("actAddToFav")) holdFav = 0;
                else if (name.equals("actShuffle")) holdShuffle = 0; else if (name.equals("actRepeat")) holdRepeat = 0;
                cmdFails.add(name, String.valueOf(v).replace("\"", ""), System.currentTimeMillis());
                long tn = android.os.SystemClock.uptimeMillis();
                if (toastDue(tn, lastFailToast, 4000)) { lastFailToast = tn; toast("Commande non exécutée par Spotify" + (name.isEmpty() ? "" : " (" + name + ")")); }
                js(STATE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String sv) {
                    JSONObject st = parse(sv);
                    if (st != null && "open.spotify.com".equals(st.optString("host"))) updateMini(st);
                } });
            }
        });
        main.postDelayed(new Runnable() { @Override public void run() {
            js(STATE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                JSONObject st = parse(v);
                if (st != null && "open.spotify.com".equals(st.optString("host"))) updateMini(st);
            } });
        } }, 150);
        main.postDelayed(new Runnable() { @Override public void run() {
            js(STATE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                JSONObject st = parse(v);
                if (st != null && "open.spotify.com".equals(st.optString("host"))) updateMini(st);
            } });
        } }, 450);
        main.postDelayed(new Runnable() { @Override public void run() { // after the hold: the engine's state is what stays on screen
            js(STATE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
                JSONObject st = parse(v);
                if (st != null && "open.spotify.com".equals(st.optString("host"))) updateMini(st);
            } });
        } }, 1700);
    }

    // ---------------------------------------------------------------- sleep timer
    private final SleepTimer sleep = new SleepTimer();
    private boolean sleepRowPending; // set by the full player's ⋯ only: showSheet adds the timer row once
    private final Runnable sleepRun = new Runnable() { @Override public void run() {
        if (!sleep.delayDue(android.os.SystemClock.elapsedRealtime())) return;
        sleep.cancel(); paintSleep();
        js(STATE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            JSONObject st = parse(v);
            if (st != null && SleepTimer.shouldPause(st.optBoolean("playing", false))) act("window.actPlayPause&&window.actPlayPause(false)");
        } });
    } };
    private void startSleep(int minutes) {
        main.removeCallbacks(sleepRun);
        if (minutes > 0) { sleep.start(android.os.SystemClock.elapsedRealtime(), minutes); main.postDelayed(sleepRun, minutes * 60000L); }
        else sleep.startEndOfTrack(fullTitle.getText().toString());
        paintSleep(); hideSheet();
        toast("Minuteur : " + sleep.label(android.os.SystemClock.elapsedRealtime()));
    }
    private void cancelSleep() { main.removeCallbacks(sleepRun); sleep.cancel(); paintSleep(); }
    private void paintSleep() {
        if (fullCaption == null) return;
        fullCaption.setText(sleep.active() ? "MINUTEUR \u00b7 " + sleep.label(android.os.SystemClock.elapsedRealtime()).toUpperCase() + " (toucher pour annuler)" : "LECTURE EN COURS");
    }
    private void showSleepSheet() {
        clearBox(sheetPanel);
        sheetPanel.addView(sheetHandle());
        sheetPanel.setPadding(dp(16), dp(16), dp(16), dp(8) + navInset);
        sheetPanel.addView(text("Minuteur de veille", 16, TEXT, true));
        int[] mins = {5, 10, 15, 30, 45, 60};
        for (final int m : mins) sheetPanel.addView(sheetRow("history", m + " minutes", new Runnable() { @Override public void run() { startSleep(m); } }));
        sheetPanel.addView(sheetRow("history", "Fin du titre", new Runnable() { @Override public void run() { startSleep(0); } }));
        if (sleep.active()) sheetPanel.addView(sheetRow("close", "Annuler le minuteur", new Runnable() { @Override public void run() { cancelSleep(); hideSheet(); } }));
        sheetPanel.animate().cancel(); sheetScrim.animate().cancel();
        sheetClosing = false; // a sheet reopened while the last one slides out is not hidden by that exit
        sheetLayer.setVisibility(View.VISIBLE);
        sheetScrim.setAlpha(0f); sheetScrim.animate().alpha(1f).setDuration(150).start();
        sheetPanel.setTranslationY(dp(400));
        sheetPanel.animate().translationY(0f).setDuration(Look.SHEET_MS).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        riseRows(sheetPanel, 1);
    }

    // ---------------------------------------------------------------- connectivity
    private TextView netBanner;
    private boolean offline;
    private android.net.ConnectivityManager.NetworkCallback netCb;
    private void watchNetwork() {
        try {
            final android.net.ConnectivityManager cm = (android.net.ConnectivityManager) activity.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null || android.os.Build.VERSION.SDK_INT < 24) return;
            netCb = new android.net.ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(android.net.Network n) { main.post(new Runnable() { @Override public void run() { setOffline(false); } }); }
                @Override public void onLost(android.net.Network n) { main.post(new Runnable() { @Override public void run() { setOffline(true); } }); }
            };
            cm.registerDefaultNetworkCallback(netCb);
            // The callback only reports changes: started without any network, onLost never comes and the app believed it was online
            // (no offline banner, and a "dead page" message instead of the offline one). The state at start is read once here.
            if (cm.getActiveNetwork() == null) main.post(new Runnable() { @Override public void run() { setOffline(true); } });
        } catch (Exception e) { netCb = null; android.util.Log.w("MelodixNativeUi", "network watch: " + e.getClass().getSimpleName()); }
    }
    private void setOffline(boolean off) {
        if (activity.isFinishing() || activity.isDestroyed() || off == offline || netBanner == null) return;
        offline = off;
        netBanner.setVisibility(off ? View.VISIBLE : View.GONE);
        if (off) return;
        long nowR = android.os.SystemClock.uptimeMillis();
        if (!reReadAllowed(regainAt, nowR)) return; // a flapping connection re-reads a screen once per 10 s
        regainAt = nowR;
        // back online: the screen shown reads once more (the same paths as "Relancer"; the list stays until the new read replaces it)
        if (detailOpen && !detailHref.isEmpty()) openDetail(detailHref);
        else if (libraryPane != null && libraryPane.getVisibility() == View.VISIBLE && TAB_LIBRARY.equals(tab)) loadLibrary(true);
    }
    private boolean cleaned;
    private android.view.ViewTreeObserver.OnGlobalLayoutListener btnGl, imeGl; // removed with the activity
    private View btnView;
    private void cleanup() {
        if (cleaned) return; // idempotent: tick() reaches it more than once
        cleaned = true;
        main.removeCallbacksAndMessages(null); sleep.cancel();
        try { if (lifeCb != null) activity.getApplication().unregisterActivityLifecycleCallbacks(lifeCb); if (memCb != null) activity.unregisterComponentCallbacks(memCb); } catch (Exception e) { /* already gone */ }
        lifeCb = null; memCb = null;
        try { if (btnGl != null && btnView != null) btnView.getViewTreeObserver().removeOnGlobalLayoutListener(btnGl); } catch (Exception e) { /* observer gone */ }
        try { if (imeGl != null && root != null) root.getViewTreeObserver().removeOnGlobalLayoutListener(imeGl); } catch (Exception e) { /* observer gone */ }
        try { if (origWindowCb != null) activity.getWindow().setCallback(origWindowCb); } catch (Exception e) { /* window already gone */ }
        io.shutdownNow();
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) activity.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && netCb != null) cm.unregisterNetworkCallback(netCb);
        } catch (Exception e) { /* already gone */ }
        netCb = null;
    }

    /** A read outstanding for less than 5 s blocks the next one; older is presumed lost (page navigated away) and re-asked. */
    static boolean busyFree(long since, long now) { return since == 0 || now - since > 5000; }
    private long stateBusy, homeBusy; // a read still outstanding (slow page): no second one is queued behind it
    private final Runnable tickRun = new Runnable() { @Override public void run() {
        try { tick(); } catch (Throwable t) { internalError("tick", t); }
        if (!cleaned) main.postDelayed(this, tickDelay(stopped, basePlaying, sleep.active()));
    } };
    private int hookTick;
    private void tick() {
        // The activity is gone (finished or destroyed): the polling loop ends here instead of running on a dead WebView.
        if (activity.isFinishing() || activity.isDestroyed()) { cleanup(); return; }
        final boolean bg = stopped; // background: only the state read stays (playing, sleep timer); no home or library reads
        if (!bg && libraryPane != null && libraryPane.getVisibility() == View.VISIBLE && TAB_LIBRARY.equals(tab) && !detailOpen && libItems != null
                && !signedOut() && libReadingTok != libToken && android.os.SystemClock.uptimeMillis() - libFetchedAt > Look.refreshMs(60000, dataSaver)) {
            libFetchedAt = android.os.SystemClock.uptimeMillis();
            pollLibrary(libToken);
        }
        if (++hookTick % 20 == 1) js(NET_HOOK_JS, null); // idempotent: the page's own requests (search, play, lists) are only seen when the hook was there before they were sent
        if (busyFree(stateBusy, android.os.SystemClock.uptimeMillis())) { stateBusy = android.os.SystemClock.uptimeMillis(); js(STATE_JS, new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                stateBusy = 0;
                JSONObject s = parse(v);
                long nowT = android.os.SystemClock.uptimeMillis();
                if (s != null && !favProbed && "open.spotify.com".equals(s.optString("host")) && !s.optString("track").isEmpty()) {
                    favProbed = true;
                    js(FAV_PROBE_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String pv) {
                        favProbeText = String.valueOf(pv).replace("\\\"", "'"); // strings only, bounded by the probe itself
                        android.util.Log.i("MelodixNativeUi", "fav probe " + favProbeText);
                    } });
                }
                if (s == null) { // no answer from the page: a dead page or render process shows after 10 s online, never while offline
                    if (nullSince == 0) nullSince = nowT;
                    if (deadPage(nullSince, nowT, !offline, root != null && root.isShown())) { brokenMsg = DEAD_MSG; pageHealth(true); }
                    if (nowT - nullSince >= 10000) updateMini(new JSONObject()); // no engine answer for 10 s: the player is not shown as playing on a dead page
                } else nullSince = 0;
                if (s != null) {
                    if (pageBroken && DEAD_MSG.equals(brokenMsg)) brokenMsg = BROKEN_MSG;
                    // Off open.spotify.com (login, accounts, challenges) the official page alone: the WebView shows,
                    // the native layer hides. On open.spotify.com, showWeb decides; tick never toggles it back.
                    String host = s.optString("host");
                    pageHealth(s.optBoolean("broken"));
                    if (!"open.spotify.com".equals(host)) {
                        if (loginRequested) {
                            showWeb(true);
                        } else {
                            // Restarted on the login domain without a login asked: the native home stays, and the hidden
                            // WebView loads Spotify home once, where a saved session signs in by itself.
                            showWeb(false);
                            WebView wv = web();
                            if (wv != null && !homeRequested) { homeRequested = true; wv.loadUrl("https://open.spotify.com/"); }
                        }
                    } else {
                        homeRequested = false;
                        loginRequested = false;
                    }
                    updateMini(s);
                    String path = s.optString("path", "");
                    // Back to Spotify's home (Android back, a link): the native Home comes back.
                    if (!path.equals(lastPath)) {
                        lastPath = path;
                        if ("/".equals(path) && TAB_HOME.equals(tab)) showWeb(false);
                    }
                }
            }
        }); }
        // SpotiDuck's own top button (the waves logo, btnSettings) sits above the native home: hide it while the native layer shows.
        if (!bg && root != null && root.getVisibility() == View.VISIBLE) {
            View bs = activity.findViewById(activity.getResources().getIdentifier("btnSettings", "id", activity.getPackageName()));
            if (bs != null) bs.setVisibility(View.GONE);
        }
        if (!bg && pageArea != null && pageArea.getVisibility() == View.VISIBLE && busyFree(homeBusy, android.os.SystemClock.uptimeMillis())
                && android.os.SystemClock.uptimeMillis() - homeReadAt >= Look.homeReadGapMs(dataSaver)) {
            homeBusy = android.os.SystemClock.uptimeMillis(); homeReadAt = homeBusy;
            js(HOME_JS, new ValueCallback<String>() {
                @Override public void onReceiveValue(String v) {
                    homeBusy = 0;
                    JSONObject d = parse(v);
                    if (d == null || !"/".equals(d.optString("path", "/"))) return; // another Spotify page: not the home
                    int ns = pageBroken ? 0 : sessionState(d.optBoolean("user"), d.optBoolean("login"));
                    outStreak = (sess != 2 && ns == 2) ? outStreak + 1 : 0;
                    if (ns != 0 && ns != sess && confirmOut(sess, ns, outStreak)) {
                        if (ns == 1) wasIn = true;
                        if (ns == 2 || accountChanged(sess, ns)) dropAccountData(); // not connected (from unknown too) or another account state: nothing read for the previous one is kept
                        sess = ns; refreshAccount();
                    }
                    boolean live = d.optJSONArray("shelves") != null && d.optJSONArray("shelves").length() > 0;
                    // A live read is merged into the sections already read (it only sees the part of the page on screen).
                    if (live && v.equals(lastHomeRaw)) return; // same read as the last second: no merge, re-serialise and quote of the whole home
                    lastHomeRaw = live ? v : null;
                    String m = live ? mergeHome(d) : v;
                    if (m == null || m.equals(lastHome)) return;
                    if (live) {
                        saveCache("home", m);
                        if (!homeLiveLogged) { homeLiveLogged = true; android.util.Log.i("MelodixNativeUi", "panel home-live ms=" + (android.os.SystemClock.uptimeMillis() - attachAt)); }
                    }
                    // A read without sections does not replace the home already shown while a cache exists.
                    if (live || cacheStr("home") == null) { lastHome = m; renderHome(parse(m)); }
                    if (live && !homeScanStarted) { homeScanStarted = true; homeScanTok++; scanHome(homeScanTok, 0, 0); }
                }
            });
        }
    }

    /** Everything read from Spotify for an account (home, library, liked marks, saved playlist/album pages) leaves memory and disk. */
    /** Empties the saved playlist/album pages in memory and on disk. "{}" is the format restore() reads (it wrote "[]", which detailsParse could not parse: every later start logged
     *  unreadable=1); the write goes through the ordered writer, so a snapshot queued earlier cannot bring the old pages back after a sign-out. */
    private void clearSavedCopies() {
        detailCache.clear(); detailText.clear(); detailFull.clear(); detailDirty.clear();
        main.removeCallbacks(saveDetailsRun); saveDetailsQueued = false;
        detailWriter.write(++saveSeq, "{}", detailSink);
    }
    private void dropAccountData() {
        lastHome = ""; lastHomeRaw = null; homeSeen.clear(); libItems = null; libFetchedAt = 0; likedMap.clear();
        clearSavedCopies();
        saveCache("home", null); saveCache("library", null);
    }

    private boolean homeScanStarted;
    private int homeScanTok; private long homeRenderAt; private boolean homePending;
    /** The home is drawn at once the first time, then at most every 2.5 s while its scan goes on. */
    static boolean homeRenderDue(boolean loaded, long lastAt, long now) { return !loaded || lastAt == 0 || now - lastAt >= 2500 || now < lastAt; }

    private final java.util.LinkedHashMap<String, JSONObject> homeSeen = new java.util.LinkedHashMap<String, JSONObject>();
    private boolean homeSeenUser;

    /** Adds a home read to the sections already read and returns the whole home (as evaluateJavascript would quote it).
     *  A section is known by its title and first link, not its title alone: two shelves with one title are both kept;
     *  a section read again keeps its place and takes the longer read. Signing in or out starts over. */
    private String mergeHome(JSONObject d) {
        if (d.optBoolean("user") != homeSeenUser) { homeSeen.clear(); homeSeenUser = d.optBoolean("user"); }
        JSONArray sh = d.optJSONArray("shelves");
        for (int i = 0; sh != null && i < sh.length(); i++) {
            JSONObject o = sh.optJSONObject(i); if (o == null) continue;
            JSONArray it = o.optJSONArray("items");
            JSONObject first = it == null ? null : it.optJSONObject(0);
            String key = o.optString("t") + "\n" + (first == null ? "" : first.optString("h"));
            JSONObject kept = homeSeen.get(key);
            if (kept == null || (it != null && kept.optJSONArray("items") != null && it.length() > kept.optJSONArray("items").length())) { homeSeen.put(key, o); if (homeSeen.size() > 120) homeSeen.remove(homeSeen.keySet().iterator().next()); }
        }
        try {
            JSONArray all = new JSONArray();
            for (JSONObject o : homeSeen.values()) all.put(o);
            return JSONObject.quote(new JSONObject(d.toString()).put("shelves", all).toString());
        } catch (Exception e) { return null; }
    }

    /** Reads the whole home by scrolling it, like a playlist: each step's read is merged by mergeHome. */
    private void scanHome(final int tok, final int tries, final int still) {
        if (dead()) return; // activity gone: no more work
        if (tok != homeScanTok) return;
        // The hidden page is shared: the scan scrolls it only while it is on the home and nobody else (a page read, a search, the library) holds it.
        if (!"/".equals(lastPath) || !lease.tryAcquire("home", PageLease.BACKGROUND, now(), 6000)) { homeScanStarted = false; return; }
        js(HOME_SCROLL_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String v) {
            if (tok != homeScanTok) return;
            final JSONObject c = parse(v);
            final int nextStill = c != null && c.optBoolean("moved") ? 0 : still + 1;
            main.postDelayed(new Runnable() { @Override public void run() {
                if (tok != homeScanTok) return;
                js(HOME_JS, new ValueCallback<String>() { @Override public void onReceiveValue(String rv) {
                    if (tok != homeScanTok) return;
                    JSONObject d = parse(rv);
                    if (d != null && "/".equals(d.optString("path", "/")) && d.optJSONArray("shelves") != null && d.optJSONArray("shelves").length() > 0) {
                        homePull.done(); // the new read has arrived: the pull indicator ends now, not when the whole scan does (53 s on a real phone)
                        String m = mergeHome(d);
                        if (m != null && !m.equals(lastHome)) {
                            lastHome = m; long nowT = android.os.SystemClock.uptimeMillis();
                            if (homeRenderDue(homeLoaded, homeRenderAt, nowT)) { homeRenderAt = nowT; homePending = false; saveCache("home", m); renderHome(parse(m)); } // the whole home was rebuilt at every step (60 times in 100 s): now first at once, then every 2.5 s
                            else homePending = true;
                        }
                    }
                    int n = homeSeen.size();
                    boolean atEnd = c != null && c.optBoolean("bottom") && nextStill >= 3;
                    boolean stuck = nextStill >= 15 || tries >= 60;
                    if (atEnd || stuck) {
                        homePull.done();
                        if (homePending && !lastHome.isEmpty()) { homePending = false; homeRenderAt = android.os.SystemClock.uptimeMillis(); saveCache("home", lastHome); renderHome(parse(lastHome)); } // the last sections read
                        diag("Accueil", "ok", n, "page Spotify / (WebView, lecture par défilement)", "",
                                atEnd ? "lecture jusqu’en bas de page : " + n + " sections" : "lecture arrêtée avant la fin (" + n + " sections) : la page ne défile plus", "");
                        return;
                    }
                    scanHome(tok, tries + 1, nextStill);
                } });
            } }, 250);
        } });
    }

    private static JSONObject parse(String v) {
        try {
            if (v == null || "null".equals(v)) return null;
            return new JSONObject(new JSONArray("[" + v + "]").getString(0)); // evaluateJavascript returns a JSON string literal
        } catch (Exception e) { return null; }
    }

    // ---------------------------------------------------------------- Home
    /** Grey placeholder shelves, pulsing, while the real home is not read yet (no cache): no fake content, only the shapes. */
    /** How many trailing views a stalled home removes: everything from the first placeholder on; 0 when none was drawn (from < 0) or it is already gone. */
    static int skeletonRemoveCount(int from, int childCount) { return from >= 0 && from < childCount ? childCount - from : 0; }
    private int homeSkelFrom = -1; // index of the first placeholder view: a stalled home replaces them with its notice (it used to land below them, off screen)
    private void homeSkeleton(boolean withTiles) {
        homeSkelFrom = homeContent.getChildCount();
        LinearLayout tiles = new LinearLayout(activity); // quick-tile placeholders: same 2 columns x 56 dp as the real grid
        tiles.setOrientation(LinearLayout.VERTICAL);
        tiles.setPadding(dp(16), 0, dp(16), dp(8));
        for (int r = 0; r < 2; r++) {
            LinearLayout line = new LinearLayout(activity);
            for (int c = 0; c < 2; c++) {
                View t = new View(activity);
                t.setBackground(round(CHIP, 4));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -1, 1f);
                if (c == 0) tp.rightMargin = dp(8);
                line.addView(t, tp);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(56));
            lp.bottomMargin = dp(8);
            tiles.addView(line, lp);
        }
        if (animations) { android.view.animation.AlphaAnimation tp = new android.view.animation.AlphaAnimation(1f, 0.4f); tp.setDuration(Look.SHIMMER_MS / 2); tp.setRepeatMode(android.view.animation.Animation.REVERSE); tp.setRepeatCount(android.view.animation.Animation.INFINITE); tiles.startAnimation(tp); }
        if (withTiles) homeContent.addView(tiles); // real tiles already on screen: no second, placeholder grid under them
        for (int k = 0; k < 2; k++) {
            LinearLayout shelf = new LinearLayout(activity);
            shelf.setOrientation(LinearLayout.VERTICAL);
            View title = new View(activity);
            title.setBackground(round(CHIP, 4));
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(dp(150), dp(20));
            tl.leftMargin = dp(16); tl.topMargin = dp(24); tl.bottomMargin = dp(12);
            shelf.addView(title, tl);
            LinearLayout row = new LinearLayout(activity);
            row.setPadding(dp(16), 0, 0, 0);
            for (int i = 0; i < 3; i++) {
                LinearLayout card = new LinearLayout(activity);
                card.setOrientation(LinearLayout.VERTICAL);
                View art = new View(activity);
                art.setBackground(round(CHIP, 6));
                card.addView(art, new LinearLayout.LayoutParams(dp(150), dp(150)));
                View l1 = new View(activity);
                l1.setBackground(round(CHIP, 4));
                LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(dp(110), dp(12));
                p1.topMargin = dp(10);
                card.addView(l1, p1);
                View l2 = new View(activity);
                l2.setBackground(round(SKELETON, 4));
                LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(dp(80), dp(10));
                p2.topMargin = dp(8);
                card.addView(l2, p2);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
                cp.rightMargin = dp(12);
                row.addView(card, cp);
            }
            shelf.addView(row);
            android.view.animation.AlphaAnimation pulse = new android.view.animation.AlphaAnimation(1f, 0.4f);
            pulse.setDuration(Look.SHIMMER_MS / 2); // one way of the loop: a full fade out and back takes the APK's shimmer period
            pulse.setRepeatMode(android.view.animation.Animation.REVERSE);
            pulse.setRepeatCount(android.view.animation.Animation.INFINITE);
            shelf.startAnimation(pulse);
            homeContent.addView(shelf);
        }
    }

    /** No section after 25 s (no live answer, or no section read): say so and offer a retry, the same path as the diagnostic's. */
    private void stallNotice() {
        if (homeNoticeShown) return;
        homeNoticeShown = true;
        int rm = skeletonRemoveCount(homeSkelFrom, homeContent.getChildCount());
        if (rm > 0) homeContent.removeViews(homeSkelFrom, rm); // a stalled home no longer pretends to load
        homeSkelFrom = -1;
        homeContent.addView(errorBlock("Accueil", "Le contenu Spotify de l\u2019accueil n\u2019est toujours pas charg\u00e9. V\u00e9rifiez la connexion."));
    }

    /** What an empty or failed read shows, on every screen: the real reason from the diagnostic record when there is one, else the fallback,
     *  and a Réessayer button on diagRetry (the diagnostic's own retry path). */
    /** 0 unknown, 1 connected, 2 not connected: from the page's own widgets only (never from a cache). */
    static int sessionState(boolean user, boolean login) { return user ? 1 : login ? 2 : 0; }
    // Why a screen has nothing to show. Only what the native layer can really tell apart: connectivity (NetworkCallback), the page's own
    // login/user widgets, Spotify's error page, and a few literal words of the page. 401 vs 403 vs 404 are NOT told apart by the web page.
    static final int F_LOADING = 0, F_OFFLINE = 1, F_SESSION_EXPIRED = 2, F_FORBIDDEN = 3, F_UNAVAILABLE = 4, F_UNKNOWN = 5, F_SIGNED_OUT = 6;
    /** session = sessionState(); loadedBefore = the page showed the user widget earlier in this run. pageText = short text of the page ("" if none).
     *  Order matters: no network explains everything; the login button decides the account; the page text (UNVERIFIED wording) names one item only. */
    static int failKind(boolean online, int session, boolean pageBroken, boolean widgetMissing, String pageText, boolean loadedBefore) {
        if (!online) return F_OFFLINE;
        if (session == 2) return loadedBefore ? F_SESSION_EXPIRED : F_SIGNED_OUT;
        String t = pageText == null ? "" : pageText.toLowerCase(java.util.Locale.ROOT);
        if (t.contains("forbidden") || t.contains("access denied") || t.contains("403") || t.contains("acc\u00e8s refus\u00e9") || t.contains("acces refuse") || t.contains("interdit")) return F_FORBIDDEN;
        if (t.contains("page not found") || t.contains("not available in your country") || t.contains("introuvable") || t.contains("n'est pas disponible") || t.contains("n\u2019est pas disponible") || t.contains("couldn't find") || t.contains("couldn\u2019t find") || t.contains("404")) return F_UNAVAILABLE;
        if (pageBroken) return F_UNKNOWN; // "Something went wrong": 401, 403, 404 and 5xx look the same
        if (session == 0 || widgetMissing) return F_LOADING;
        return F_UNKNOWN;
    }
    /** The sentence for a kind, or null when the screen keeps its own wording (loading, unknown). Never says "non connecté" except F_SIGNED_OUT. */
    static String failMessage(int kind) {
        switch (kind) {
            case F_OFFLINE: return "Pas de connexion. Votre compte et vos donn\u00e9es sont inchang\u00e9s : r\u00e9essayez quand le r\u00e9seau revient.";
            case F_SESSION_EXPIRED: return "Votre session Spotify a expir\u00e9. Touchez \u00ab Se connecter \u00bb pour la renouveler.";
            case F_SIGNED_OUT: return "Compte non connect\u00e9 : touchez \u00ab Se connecter \u00bb.";
            case F_FORBIDDEN: return "Spotify refuse l\u2019acc\u00e8s \u00e0 ce contenu (droits insuffisants ou contenu restreint). Le reste de votre compte n\u2019est pas touch\u00e9.";
            case F_UNAVAILABLE: return "Ce contenu n\u2019est pas disponible sur Spotify. Le reste de votre compte n\u2019est pas touch\u00e9.";
            default: return null;
        }
    }
    /** The account is shown as signed out (from connected or from unknown) only after two reads in a row: one read during a page transition proves nothing, and the move drops saved data. */
    static boolean confirmOut(int cur, int ns, int streak) { return !(ns == 2 && cur != 2 && streak < 2); } // into "not connected" from connected OR unknown: it also drops saved data, so one read is not enough
    /** Spotify's own error page text (the Web Player without its Platform interface). */
    static boolean pageBroken(String text) { String t = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT); return t.contains("something went wrong") || t.contains("try reloading the page"); }
    /** Wait before the next automatic reload of a broken page: 5 s, 10 s, 20 s, then -1 (stop; only Réessayer goes on). */
    static long reloadBackoffMs(int tries) { return tries < 0 || tries >= 3 ? -1 : 5000L << tries; }
    /** The account changed (connected <-> not connected, both read from the page): what was read for the other account must go. */
    static boolean accountChanged(int before, int now) { return before != 0 && now != 0 && before != now; }

    /** Spotify page without any answer for 10 s while the phone is online and the app visible: dead page or render process. */
    static boolean deadPage(long nullSince, long now, boolean online, boolean visible) { return nullSince > 0 && online && visible && now - nullSince >= 10000; }
    /** At most one automatic re-read of a screen every 10 s (network regain, flapping connection). */
    static boolean reReadAllowed(long last, long now) { return last == 0 || now - last >= 10000; }
    /** The page to go back to after the preferences bridge: never /preferences itself, never anything but a site path. */
    static String backPath(String raw) {
        String b = raw == null ? "" : raw.replace("\"", "");
        return !b.startsWith("/") || b.startsWith("//") || b.startsWith("/preferences") ? "/" : b;
    }
    /** A library read replaces the list held only when it is not shorter, or it reached the real end of the list (a time-limited partial read never shrinks it). */
    static boolean acceptLibraryRead(int n, int held, boolean atEnd) { return n > 0 && (n >= held || atEnd); }
    /** Hides what must never reach a log, the diagnostic or the clipboard: e-mails, query strings, bearer tokens, cookies, long token-like runs. */
    static String redact(String t) {
        if (t == null) return "";
        t = t.replaceAll("(?i)\\b(bearer|basic)\\s+[^\\s\"',;&}]+", "$1 [masqué]"); // "Authorization: Bearer|Basic <credential>": the credential is the word after the scheme
        t = t.replaceAll("\\beyJ[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]{4,}\\.[A-Za-z0-9_\\-]*", "[jeton masqué]"); // a whole JWT: its payload names the user
        t = t.replaceAll("(?i)(bearer|authorization|cookie|sp_dc|sp_key|access_?token|refresh_?token|id_?token|password|passwd|client_?secret|secret|api_?key|csrf[-_]?token)([\"'=: ]+)[^\\s\"',;&}]+", "$1$2[masqué]");
        t = t.replaceAll("(?i)\\b(code|state)(=)[A-Za-z0-9_\\-.~]{12,}", "$1$2[masqué]"); // an OAuth code/state outside a URL query (a short 'code=404' is kept)
        t = t.replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "[e-mail masqué]");
        t = t.replaceAll("(https?://[^\\s\"'?#]+)[?#][^\\s\"']*", "$1");
        return t.replaceAll("[A-Za-z0-9_\\-]{40,}", "[masqué]");
    }

    static String failText(String reason, String fallback) { return reason == null || reason.trim().isEmpty() ? fallback : reason.trim(); }

    private View errorBlock(final String screen, String fallback) {
        JSONObject r = diagRecords.get(screen);
        boolean bad = r != null && !"ok".equals(r.optString("state"));
        LinearLayout b = new LinearLayout(activity);
        b.setOrientation(LinearLayout.VERTICAL);
        int fk = failKind(!offline, sess, pageBroken, false, "", wasIn);
        String fm = failMessage(fk);
        b.addView(empty(fm != null ? fm : failText(bad ? r.optString("reason") : "", fallback)));
        if (fk == F_SESSION_EXPIRED || fk == F_SIGNED_OUT) { LinearLayout.LayoutParams lq = new LinearLayout.LayoutParams(-2, -2); lq.leftMargin = dp(16); lq.topMargin = dp(8); b.addView(loginButton(), lq); }
        TextView again = text("R\u00e9essayer", 15, TEXT, true);
        again.setGravity(Gravity.CENTER);
        again.setBackground(round(SURFACE, 24));
        again.setPadding(dp(28), 0, dp(28), 0);
        again.setContentDescription("R\u00e9essayer le chargement : " + screen);
        again.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { buzz(v); diagRetry(screen); } });
        pressFx(again);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, dp(48));
        rp.leftMargin = dp(16); rp.topMargin = dp(8);
        b.addView(again, rp);
        return b;
    }

    /** Shows the stalled notice once the home has had 25 s since attach without sections (checked again then, not only at render). */
    private void stallLater() {
        final int token = ++homeRender;
        long left = 25000 - (android.os.SystemClock.uptimeMillis() - attachAt);
        main.postDelayed(new Runnable() { @Override public void run() { if (token == homeRender && !homeLoaded) stallNotice(); } }, Math.max(0, left) + 100);
    }

    /** The home header (greeting and settings gear): drawn by every home state, including the Spotify error page. */
    private View homeHeader() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        LinearLayout head = new LinearLayout(activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), dp(8), dp(4), dp(12));
        TextView greet = text(h >= 5 && h < 12 ? "Bonjour" : h >= 12 && h < 18 ? "Bon après-midi" : "Bonsoir", 24, TEXT, true);
        head.addView(greet, new LinearLayout.LayoutParams(0, -2, 1f));
        // SpotiDuck's native settings (the WebView gear is under this layer): same activity, opened directly.
        ToolIcon gear = new ToolIcon(activity, "s_gear");
        gear.setContentDescription("Paramètres");
        gear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showSettings(true);
            }
        });
        head.addView(gear, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return head;
    }

    private void renderHome(JSONObject d) {
        clearBox(homeContent);
        homeLoaded = false;
        homeNoticeShown = false;
        homeContent.addView(homeHeader());
        if (d == null) {
            homeSkeleton(true);
            // No answer yet and no cache: after 25 s, say so and offer a retry. renderHome(null) runs only once at start,
            // so this checks again later, when the home is still empty.
            stallLater();
            main.postDelayed(new Runnable() { @Override public void run() { if (lastHome.isEmpty()) renderHome(null); } }, 26000);
            return;
        }
        if (!d.optBoolean("user") && d.optBoolean("login")) {
            View b = loginButton();
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.leftMargin = dp(16); bp.topMargin = dp(12); bp.bottomMargin = dp(8);
            homeContent.addView(b, bp);
        }
        JSONArray shelves = homeStallTest ? null : d.optJSONArray("shelves"); // test-only stalled state
        JSONArray quick = d.optJSONArray("quick");
        JSONObject sq = homeStallTest ? null : Look.splitQuick(shelves);
        if (sq != null) { quick = sq.optJSONArray("quick"); shelves = sq.optJSONArray("rest"); } // Spotify's own grid (liked songs, artists, albums, playlists as it shows them) instead of the library playlists only
        if (homeFilter.isEmpty()) quick = Look.quickItems(quick, playedHistory(), viewedHistory(), 8); // fills the grid with real recents when Spotify gave few
        if (quick != null && quick.length() > 0) homeContent.addView(quickGrid(quick));
        boolean homeOk = shelves != null && shelves.length() > 0;
        diag("Accueil", homeOk ? "ok" : "vide", shelves == null ? 0 : shelves.length(), "page Spotify / (WebView)", "",
                homeOk ? "" : "aucune section lue : page encore en chargement ou compte non connecté", "");
        if (shelves == null || shelves.length() == 0) {
            homeSkeleton(quick == null || quick.length() == 0);
            stallLater();
            return;
        }
        homeLoaded = true;
        homeContent.addView(homeChips(), 1);
        homeSkelFrom = -1; // no placeholder can outlive the real home
        java.util.LinkedHashMap<String, View> parts = new java.util.LinkedHashMap<String, View>();
        if (homeFilter.isEmpty()) {
            JSONArray pl = playedHistory();
            if (pl.length() > 0 && PlayLog.resumable(pl.optJSONObject(0)) && !homeHidden("resume")) parts.put("resume", resumeCard(pl.optJSONObject(0)));
            if (pl.length() > 1 && !homeHidden("recent")) parts.put("recent", historyShelf("Écoutés récemment", pl, 1));
            if (viewedHistory().length() > 0 && !homeHidden("viewed")) parts.put("viewed", historyShelf("Consultés récemment", viewedHistory(), 0));
            JSONArray pa = playedArtists();
            if (pa.length() > 1 && !homeHidden("artists")) parts.put("artists", historyShelf("Artistes écoutés", pa, 0));
        }
        int shown = 0;
        java.util.List<String> keys = shelfKeys(shelves);
        for (int i = 0; i < shelves.length(); i++) {
            JSONObject s = filterShelf(shelves.optJSONObject(i));
            if (s != null && !homeHidden(keys.get(i))) { parts.put(keys.get(i), shelf(s)); shown++; }
        }
        java.util.ArrayList<String> avail = new java.util.ArrayList<String>(parts.keySet());
        java.util.List<String> ord = orderKeys(avail, prefArray("home_order"));
        int at = 2;
        for (String k : ord) { homeContent.addView(parts.get(k)); }
        if (parts.isEmpty()) homeContent.addView(empty("Rien à afficher : toutes les sections de l’accueil sont masquées ou vides."));
        else if (shown == 0 && !homeFilter.isEmpty()) homeContent.addView(empty("Rien de ce type sur l’accueil Spotify pour le moment."));
    }

    /** "Reprendre la lecture": the last song actually played here (title, artist, cover as the engine reported them). */
    private View resumeCard(final JSONObject it) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(round(SURFACE, 8));
        row.setPadding(0, 0, dp(12), 0);
        ImageView art = new ImageView(activity);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        clip(art, 8);
        loadTitled(art, it.optString("i"), 64, it.optString("t"));
        row.addView(art, new LinearLayout.LayoutParams(dp(64), dp(64)));
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), 0, dp(8), 0);
        col.addView(text("Reprendre la lecture", 12, GREEN, true));
        col.addView(text(it.optString("t"), 15, TEXT, true));
        col.addView(text(it.optString("s"), 13, SUBDUED, false));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        row.setContentDescription("Reprendre la lecture " + it.optString("t"));
        row.setClickable(true);
        row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            buzz(v);
            String th = it.optString("th"), cx = it.optString("cx").isEmpty() ? it.optString("al") : it.optString("cx");
            if (!cx.isEmpty()) { playAfterRenderHref = th.isEmpty() ? null : th; openDetail(cx); } // the saved page plays the track once it is read
            else playTrack(th, false);
        } });
        pressFx(row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(64));
        lp.leftMargin = dp(16); lp.rightMargin = dp(16); lp.topMargin = dp(8);
        FrameLayout w = new FrameLayout(activity);
        w.addView(row, new FrameLayout.LayoutParams(-1, dp(64)));
        w.setLayoutParams(lp);
        return w;
    }

    /** A shelf built from a saved history (songs played or pages viewed); played entries open their real album/artist/track page, never a search. */
    private View historyShelf(String title, JSONArray hist, int from) {
        JSONArray items = new JSONArray();
        for (int i = from; i < hist.length() && items.length() < 12; i++) {
            JSONObject o = hist.optJSONObject(i);
            if (o == null) continue;
            try {
                String h = o.optString("h").isEmpty() ? PlayLog.openHref(o) : o.optString("h");
                items.put(h.isEmpty() ? o : new JSONObject(o.toString()).put("h", h));
            } catch (Exception e) { items.put(o); }
        }
        try {
            return shelf(new JSONObject().put("t", title).put("items", items));
        } catch (Exception e) { return new View(activity); }
    }

    /** "Se connecter": opens Spotify's own login page in the WebView, exactly as the home's button always did. */
    private View loginButton() {
        TextView b = text("Se connecter", 15, 0xff000000, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(round(TEXT, 24));
        b.setPadding(dp(28), dp(14), dp(28), dp(14));
        b.setContentDescription("Se connecter à Spotify");
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                loginRequested = true;
                showWeb(true); // the official Spotify login page, in the WebView
                js("(function(){var b=document.querySelector('[data-testid=\"login-button\"]');if(b)b.click();})()", null);
            }
        });
        return b;
    }

    private View homeChips() {
        HorizontalScrollView hs = new HorizontalScrollView(activity);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(activity);
        row.setPadding(dp(16), 0, dp(8), dp(4)); // APK: chips 32dp high (library_chip_min_height), 8dp apart; each view is a 48 dp touch target around its pill
        String[][] chips = { { "Tout", "" }, { "Musique", "music" }, { "Podcasts", "podcast" } };
        for (final String[] c : chips) {
            boolean on = homeFilter.equals(c[1]);
            TextView chip = text(c[0], CHIP_SP, TEXT, false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(16), 0, dp(16), 0); // APK chip_button_horizontal_padding
            styleChip(chip, on);
            chip.setContentDescription("Filtre accueil " + c[0]);
            chip.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                homeFilter = c[1];
                renderHome(parse(lastHome.isEmpty() ? cacheStr("home") : lastHome));
            } });
            // pill() already draws a CHIP_H (32 dp) pill centred in a CHIP_TAP (48 dp) view: the view must be 48 dp. At 32 dp (and with a second inset)
            // the visible pill shrank to about 16 dp: the "too small" chips of the user's screenshot.
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, dp(CHIP_TAP));
            cl.rightMargin = dp(8);
            row.addView(chip, cl);
        }
        hs.addView(row);
        return hs;
    }

    private JSONObject filterShelf(JSONObject s) { return filterShelf(s, homeFilter); }

    /** The shelf restricted to the chosen kind (podcasts: /show/ and /episode/ links; music: everything else); null if empty. */
    static JSONObject filterShelf(JSONObject s, String homeFilter) {
        if (s == null || homeFilter.isEmpty()) return s;
        JSONArray items = s.optJSONArray("items"), kept = new JSONArray();
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            boolean pod = it.optString("h").matches("/(show|episode)/.*");
            if (pod == "podcast".equals(homeFilter)) kept.put(it);
        }
        if (kept.length() == 0) return null;
        try { return new JSONObject(s.toString()).put("items", kept); } catch (Exception e) { return null; }
    }

    private TextView empty(String s) {
        TextView t = text(s, 14, SUBDUED, false);
        t.setSingleLine(false);
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        return t;
    }

    /** Two-column shortcut grid of the user's playlists (SpotiDuck window.mediaLib), Spotify Home style. */
    private View quickGrid(JSONArray q) {
        LinearLayout grid = new LinearLayout(activity);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(16), 0, dp(16), dp(8));
        LinearLayout line = null;
        for (int i = 0; i < q.length(); i++) {
            final JSONObject p = q.optJSONObject(i);
            if (i % 2 == 0) {
                line = new LinearLayout(activity);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(56));
                lp.bottomMargin = dp(8);
                grid.addView(line, lp);
            }
            LinearLayout tile = new LinearLayout(activity);
            tile.setGravity(Gravity.CENTER_VERTICAL);
            tile.setBackground(round(CHIP, 4));
            clip(tile, 4);
            ImageView art = new ImageView(activity);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setBackgroundColor(SURFACE);
            tile.addView(art, new LinearLayout.LayoutParams(dp(56), dp(56)));
            TextView t = text(p.optString("t"), 14, TEXT, true);
            t.setSingleLine(false);
            t.setMaxLines(2);
            t.setPadding(dp(8), 0, dp(8), 0);
            tile.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            loadTitled(art, p.optString("i"), 56, p.optString("t"));
            tile.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { openNative(p.optString("h")); } });
            tile.setContentDescription("Ouvrir " + (p.optString("h").startsWith("/album/") ? "l\u2019album " : p.optString("h").startsWith("/artist/") ? "l\u2019artiste " : "la playlist ") + p.optString("t"));
            attachMenu(tile, p.optString("t"), p.optString("h").startsWith("/album/") ? "Album" : p.optString("h").startsWith("/artist/") ? "Artiste" : "Playlist", p.optString("i"), p.optString("h"));
            pressFx(tile);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -1, 1f);
            if (i % 2 == 0) tp.rightMargin = dp(8);
            line.addView(tile, tp);
        }
        if (q.length() % 2 == 1 && line != null) line.addView(new View(activity), new LinearLayout.LayoutParams(0, -1, 1f));
        return grid;
    }

    /** A Spotify shelf: section title and a horizontal row of cards (artwork, title, subtitle). */
    private View shelf(JSONObject s) {
        final int cw = Look.card((int) (activity.getResources().getDisplayMetrics().widthPixels / activity.getResources().getDisplayMetrics().density));
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        View title = shelfHead(s.optString("t"), s.optString("more"));
        title.setPadding(dp(SIDE_PAD), dp(24), dp(SIDE_PAD), dp(12));
        box.addView(title);
        HorizontalScrollView hs = new HorizontalScrollView(activity);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(activity);
        row.setPadding(dp(SIDE_PAD), 0, dp(4), 0);
        JSONArray items = s.optJSONArray("items");
        final String shelfKey = s.optString("t"), shelfSig = String.valueOf(items);
        for (int i = 0; items != null && i < items.length(); i++) {
            final JSONObject it = items.optJSONObject(i);
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            boolean round = it.optBoolean("round");
            ImageView art = new ImageView(activity);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setBackground(round(SURFACE, coverRadiusDp(round, cw)));
            clip(art, coverRadiusDp(round, cw));
            card.addView(it.optString("i").startsWith("https://") ? art : initialTile(it.optString("t"), coverRadiusDp(round, cw)), new LinearLayout.LayoutParams(dp(cw), dp(cw)));
            TextView t = text(it.optString("t"), 14, TEXT, true);
            t.setSingleLine(false); t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(cw), -2);
            tp.topMargin = dp(8);
            card.addView(t, tp);
            String sub = it.optString("s");
            if (!sub.isEmpty()) {
                TextView st = text(sub, 14, SUBDUED, false);
                st.setSingleLine(false);
                st.setMaxLines(2);
                st.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(cw), -2);
                sp.topMargin = dp(4);
                card.addView(st, sp);
            }
            loadTitled(art, it.optString("i"), cw, it.optString("t"));
            card.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                if (it.optString("h").isEmpty()) searchFor((it.optString("t") + " " + it.optString("s")).trim()); else openNative(it.optString("h"));
            } });
            String hk = it.optString("h");
            card.setContentDescription("Ouvrir " + (hk.startsWith("/album/") ? "album" : hk.startsWith("/playlist/") ? "playlist" : hk.startsWith("/artist/") ? "artiste"
                    : hk.startsWith("/track/") ? "titre" : "contenu") + " " + it.optString("t"));
            attachMenu(card, it.optString("t"), it.optString("s"), it.optString("i"), hk);
            pressFx(card);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.rightMargin = dp(16);
            row.addView(card, cp);
        }
        boolean fade = Look.shouldAnimate(shelfSigs.get(shelfKey), shelfSig, animations);
        shelfSigs.put(shelfKey, shelfSig);
        if (fade) { row.setAlpha(0f); row.animate().alpha(1f).setDuration(220).start(); }
        hs.addView(row);
        box.addView(hs);
        return box;
    }

    /** Pages not migrated yet: Spotify's page through its own link, shown under the native bars. */
    // Albums, playlists and artists open in the native detail; a track page has no native detail yet, so it stays on Spotify's page.
    private void openNative(String href) {
        if (href == null || href.isEmpty()) return;
        if (href.startsWith("/track/")) { playTrack(href, false); return; }
        openDetail(href);
    }

    private void open(String href) {
        if (href == null || href.isEmpty()) return;
        navigate(href);
        showWeb(true);
    }

    // ---------------------------------------------------------------- images
    private void load(ImageView view, String url, int sizeDp) { load(view, url, sizeDp, null); }

    /** Spotify 9.2.4 "Cache limit": the image disk cache had no bound and grew with every cover ever shown. */
    static final int[] CACHE_LIMITS_MB = { 100, 250, 500, 1000 }; static final String[] CACHE_LIMIT_LABELS = { "100 Mo", "250 Mo", "500 Mo", "1 Go" };
    private int imgWrites;
    private int cacheLimitMb() { try { return Integer.parseInt(prefStr("cache_limit_mb", "250")); } catch (Exception e) { return 250; } }
    /** Indices of the files to delete, oldest first, until the total is back under 90 % of the limit (nothing when under the limit). */
    static java.util.List<Integer> evictOrder(final long[] size, final long[] mtime, long limit) {
        long total = 0; for (long z : size) total += z;
        java.util.List<Integer> out = new java.util.ArrayList<Integer>();
        if (total <= limit) return out;
        Integer[] idx = new Integer[size.length]; for (int i = 0; i < idx.length; i++) idx[i] = i;
        java.util.Arrays.sort(idx, new java.util.Comparator<Integer>() { @Override public int compare(Integer a, Integer b) { return Long.compare(mtime[a], mtime[b]); } });
        for (Integer i : idx) { if (total <= limit * 9 / 10) break; out.add(i); total -= size[i]; }
        return out;
    }
    /** Runs on a background thread. */
    private void trimImageCache() {
        java.io.File[] fs = imageDir().listFiles();
        if (fs == null || fs.length == 0) return;
        long[] sz = new long[fs.length], mt = new long[fs.length];
        for (int i = 0; i < fs.length; i++) { sz[i] = fs[i].length(); mt[i] = fs[i].lastModified(); }
        java.util.List<Integer> del = evictOrder(sz, mt, cacheLimitMb() * 1024L * 1024L);
        int n = 0; for (Integer i : del) if (fs[i].delete()) n++;
        if (n > 0) android.util.Log.i("MelodixNativeUi", "image cache trimmed: " + n + " files");
    }
    private java.io.File imageFile(String url) {
        java.io.File dir = new java.io.File(activity.getCacheDir(), "melodix-img");
        if (!dir.isDirectory()) dir.mkdirs();
        return new java.io.File(dir, Integer.toHexString(url.hashCode()) + "-" + url.length() + ".jpg");
    }

    /** Spotify album covers carry their size in the address (ab67616d + 00004851 = 64 px, 00001e02 = 300 px, 0000b273 = 640 px):
     *  a larger copy of the same cover is asked for when the view needs more pixels than the page's own thumbnail has. */
    static String sharperCover(String url, int wantPx) {
        if (url == null) return "";
        String stem = "/image/ab67616d0000";
        int i = url.indexOf(stem);
        if (i < 0 || url.length() < i + stem.length() + 4) return url;
        int at = i + stem.length();
        String code = url.substring(at, at + 4);
        int have = "4851".equals(code) ? 64 : "1e02".equals(code) ? 300 : "b273".equals(code) ? 640 : -1;
        if (have < 0 || wantPx <= have) return url;
        String better = wantPx > 300 || have == 300 ? "b273" : "1e02";
        if (have >= (wantPx > 300 ? 640 : 300)) return url;
        return url.substring(0, at) + better + url.substring(at + 4);
    }

    private void load(final ImageView view, final String url, final int sizeDp, final ValueCallback<Bitmap> done) { load(view, url, sizeDp, done, false); }

    /** keep=true: the previous picture stays until the new one is ready, then fades to it (the player's cover on a track change). */
    private void load(final ImageView view, final String url, final int sizeDp, final ValueCallback<Bitmap> done, final boolean keep) { load(view, url, sizeDp, done, keep, null); }

    /** A picture slot with a title: when the download fails, the title's initial is drawn in the same slot (see initialBitmap). */
    private void loadTitled(final ImageView view, final String url, final int sizeDp, final String label) { load(view, url, sizeDp, null, false, label); }

    private void load(final ImageView view, final String url, final int sizeDp, final ValueCallback<Bitmap> done, final boolean keep, final String label) {
        if (!keep) view.setImageDrawable(null);
        view.setTag(url);
        if (url == null || !url.startsWith("https://")) return;
        final int px = Look.imageSize(dp(sizeDp), dataSaver);
        final String src = sharperCover(url, px);
        final String key = src + "@" + px;
        Bitmap cached = images.get(key);
        if (cached != null) { view.setImageBitmap(cached); if (done != null) done.onReceiveValue(cached); return; }
        if (io.isShutdown()) return; // after cleanup: no new download
        io.execute(new Runnable() {
            @Override public void run() {
                if (!url.equals(view.getTag())) return; // row removed or reused while queued: no download
                java.io.File f = imageFile(key);
                Bitmap b = f.isFile() ? BitmapFactory.decodeFile(f.getPath()) : null; // disk cache: off the UI thread
                final boolean fromDisk = b != null;
                if (fromDisk) f.setLastModified(System.currentTimeMillis()); // a cover still in use is the last to go when the cache is trimmed
                if (b == null) b = fetch(src, px);
                if (b == null && !src.equals(url)) b = fetch(url, px); // the larger copy does not exist: the page's own picture
                final Bitmap fb = b;
                if (fb != null) {
                    images.put(key, fb);
                    if (!fromDisk)
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(imageFile(key))) { fb.compress(Bitmap.CompressFormat.JPEG, 90, out); if (++imgWrites % 40 == 0) trimImageCache(); }
                    catch (Exception e) { /* not cached on disk: downloaded again next time */ }
                }
                main.post(new Runnable() {
                    @Override public void run() {
                        if (fb != null && url.equals(view.getTag())) {
                            view.setImageBitmap(fb);
                            if (keep) { view.setAlpha(0.35f); view.animate().alpha(1f).setDuration(220).start(); }
                            if (done != null) done.onReceiveValue(fb);
                        } else if (fb == null && label != null && !initialOf(label).isEmpty() && url.equals(view.getTag())) {
                            view.setImageBitmap(initialBitmap(label, px)); // a new bitmap per failure: nothing shared is recycled; the tag check drops it if the view was reused
                        }
                    }
                });
            }
        });
    }

    /** The initial of a title, in upper case; '' when there is no letter. */
    static String initialOf(String title) {
        String t = title == null ? "" : title.trim();
        return t.isEmpty() ? "" : t.substring(0, t.offsetByCodePoints(0, 1)).toUpperCase();
    }

    /** A square px x px grey tile with the initial centred: the view's own clip gives it the square or round shape. */
    private Bitmap initialBitmap(String label, int px) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(CHIP);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(SUBDUED);
        p.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(px * 0.42f);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(initialOf(label), px / 2f, px / 2f - (fm.ascent + fm.descent) / 2f, p);
        return b;
    }

    /** Largest power-of-two subsampling that still leaves both sides at least px (the decoded picture is then scaled to px). */
    static int sampleSize(int w, int h, int px) {
        int s = 1;
        while (px > 0 && w / (s * 2) >= px && h / (s * 2) >= px) s *= 2;
        return s;
    }

    private static Bitmap fetch(String address, int px) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            if (c.getResponseCode() != 200) return null;
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            InputStream in = c.getInputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); if (bos.size() > 12 << 20) { in.close(); return null; } } // not a cover
            in.close();
            byte[] data = bos.toByteArray();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true; // bounds first: a 3000 px cover is never decoded whole to be scaled down
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (o.outWidth <= 0) return null;
            o.inJustDecodeBounds = false; o.inSampleSize = sampleSize(o.outWidth, o.outHeight, px);
            Bitmap full = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (full == null) return null;
            Bitmap sc = Bitmap.createScaledBitmap(full, px, px, true);
            if (sc != full) full.recycle(); // private to this thread: not cached anywhere
            return sc;
        } catch (Exception e) { return null; } // image unavailable: the placeholder colour stays
    }

    /** Pure sizing of the full player (dp unless named px). Targets Spotify Android's now-playing: 24 dp cover margins, 64 dp play
     *  circle, 32 dp skip glyphs in 48 dp cells, 24 dp shuffle/repeat, 80 dp control row. */
    /** A bar filled to a fraction of its width, drawn in onDraw. invalidate() raises no accessibility event, whereas View.setScaleX/setTranslationX/setLayoutParams
     *  each raise one: at 10 updates a second that kept uiautomator from ever seeing an idle window (measured: 48 content-changed events in 5 s from a plain View). */
    // ---- Settings widgets (drawn views, no android Switch, no text glyphs). Separate from ToolIcon on purpose.
    static int lerpColor(int a, int b, float f) {
        f = Math.max(0f, Math.min(1f, f));
        int r = 0;
        for (int sh = 24; sh >= 0; sh -= 8) r |= ((int) (((a >>> sh) & 255) + (((b >>> sh) & 255) - ((a >>> sh) & 255)) * f) & 255) << sh;
        return r;
    }
    /** Moves list[i] by `by` places (clamped out of range = no move); returns whether the list changed. */
    static <T> boolean moveItem(java.util.List<T> l, int i, int by) {
        int j = i + by;
        if (i < 0 || i >= l.size() || j < 0 || j >= l.size() || by == 0) return false;
        T x = l.remove(i); l.add(j, x);
        return true;
    }

    /** 48 x 28 dp pill (inside a 48 dp touch cell): ON = accent track with black knob, OFF = dark grey track with light grey knob. */
    static final class SettingsToggle extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int onColor; private final float d;
        private boolean on; private float f; private android.animation.ValueAnimator anim;
        SettingsToggle(Context c, int onColor, boolean checked) {
            super(c); this.onColor = onColor; d = c.getResources().getDisplayMetrics().density; on = checked; f = checked ? 1f : 0f;
            setClickable(true); setFocusable(true);
            setSelected(checked);
        }
        boolean isChecked() { return on; }
        void setChecked(boolean v, boolean animate) {
            if (v == on) return;
            on = v; setSelected(v); // selected state is what accessibility reads (setOn delegate)
            if (anim != null) anim.cancel();
            if (!animate) { f = v ? 1f : 0f; invalidate(); return; }
            anim = android.animation.ValueAnimator.ofFloat(f, v ? 1f : 0f);
            anim.setDuration(160);
            anim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() { @Override public void onAnimationUpdate(android.animation.ValueAnimator a) { f = (Float) a.getAnimatedValue(); invalidate(); } });
            anim.start();
        }
        @Override protected void onMeasure(int w, int h) { setMeasuredDimension((int) (48 * d), (int) (48 * d)); }
        @Override protected void onDraw(android.graphics.Canvas cv) {
            float tw = 48 * d, th = 28 * d, l = (getWidth() - tw) / 2f, t = (getHeight() - th) / 2f;
            p.setColor(lerpColor(0xff535353, onColor, f));
            cv.drawRoundRect(l, t, l + tw, t + th, th / 2f, th / 2f, p);
            float r = 10 * d, cx = l + th / 2f + (tw - th) * f;
            p.setColor(lerpColor(0xffb3b3b3, 0xff000000, f));
            cv.drawCircle(cx, t + th / 2f, r, p);
        }
        @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); if (anim != null) anim.cancel(); }
    }

    /** Radio button drawn in a 48 dp cell: a 20 dp ring; selected = accent ring + accent dot, otherwise a grey ring. */
    static final class SettingsRadio extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int on; private final boolean sel; private final float d;
        SettingsRadio(Context c, int on, boolean sel) { super(c); this.on = on; this.sel = sel; d = c.getResources().getDisplayMetrics().density; setSelected(sel); }
        @Override protected void onMeasure(int w, int h) { setMeasuredDimension((int) (48 * d), (int) (48 * d)); }
        @Override protected void onDraw(android.graphics.Canvas cv) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(2f * d); p.setColor(sel ? on : 0xffb3b3b3);
            cv.drawCircle(cx, cy, 10 * d - d, p);
            if (!sel) return;
            p.setStyle(android.graphics.Paint.Style.FILL);
            cv.drawCircle(cx, cy, 5 * d, p);
        }
    }

    /** Stroked glyphs of the settings pages: up, down, right (chevron), check, close. Tinted, never a text character. */
    static final class SettingsGlyph extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final String kind; private final float d;
        SettingsGlyph(Context c, String kind, int tint) {
            super(c); this.kind = kind; d = c.getResources().getDisplayMetrics().density;
            p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeCap(android.graphics.Paint.Cap.ROUND); p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            p.setStrokeWidth(2f * d); p.setColor(tint);
        }
        void setTint(int c) { p.setColor(c); invalidate(); }
        @Override protected void onDraw(android.graphics.Canvas cv) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, u = Math.min(getWidth(), getHeight()) / 24f;
            path.reset();
            float[][] shapes = IconGeom.ROW_ICONS.get(kind);
            if (shapes != null) {
                float ox = cx - 12 * u, oy = cy - 12 * u;
                for (float[] sh : shapes) {
                    if (sh[0] == 2) { cv.drawCircle(ox + sh[1] * u, oy + sh[2] * u, sh[3] * u, p); continue; }
                    path.reset();
                    for (int i = 1; i + 1 < sh.length; i += 2) { if (i == 1) path.moveTo(ox + sh[i] * u, oy + sh[i + 1] * u); else path.lineTo(ox + sh[i] * u, oy + sh[i + 1] * u); }
                    if (sh[0] == 1) path.close();
                    cv.drawPath(path, p);
                }
                return;
            }
            if ("up".equals(kind)) { path.moveTo(cx - 6 * u, cy + 3 * u); path.lineTo(cx, cy - 3 * u); path.lineTo(cx + 6 * u, cy + 3 * u); }
            else if ("down".equals(kind)) { path.moveTo(cx - 6 * u, cy - 3 * u); path.lineTo(cx, cy + 3 * u); path.lineTo(cx + 6 * u, cy - 3 * u); }
            else if ("check".equals(kind)) { path.moveTo(cx - 6 * u, cy); path.lineTo(cx - 2 * u, cy + 4 * u); path.lineTo(cx + 6 * u, cy - 4 * u); }
            else if ("close".equals(kind)) { path.moveTo(cx - 5 * u, cy - 5 * u); path.lineTo(cx + 5 * u, cy + 5 * u); path.moveTo(cx + 5 * u, cy - 5 * u); path.lineTo(cx - 5 * u, cy + 5 * u); }
            else { path.moveTo(cx - 3 * u, cy - 6 * u); path.lineTo(cx + 3 * u, cy); path.lineTo(cx - 3 * u, cy + 6 * u); } // right chevron
            cv.drawPath(path, p);
        }
    }

    /** Round accent swatch (36 dp): the selected one has a white ring and a check drawn as a Path. */
    static final class Swatch extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path chk = new android.graphics.Path();
        private final int color; private final boolean sel; private final float d;
        Swatch(Context c, int color, boolean sel) { super(c); this.color = color; this.sel = sel; d = c.getResources().getDisplayMetrics().density; setClickable(true); setSelected(sel); }
        @Override protected void onDraw(android.graphics.Canvas cv) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = 18 * d;
            p.setStyle(android.graphics.Paint.Style.FILL); p.setColor(color);
            cv.drawCircle(cx, cy, sel ? r - 4 * d : r, p);
            if (!sel) return;
            p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(2f * d); p.setColor(0xffffffff);
            cv.drawCircle(cx, cy, r - d, p);
            p.setColor(0xff000000); p.setStrokeCap(android.graphics.Paint.Cap.ROUND); p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            chk.reset(); chk.moveTo(cx - 5 * d, cy); chk.lineTo(cx - 1.5f * d, cy + 3.5f * d); chk.lineTo(cx + 5 * d, cy - 3.5f * d);
            cv.drawPath(chk, p);
        }
    }

    /** The five player controls, centred on PlayerMetrics.centerDp (even spacing, flush with the margins) at their own size, vertically centred. */
    static final class ControlsRow extends ViewGroup {
        ControlsRow(Context c) { super(c); setClipChildren(false); }
        @Override protected void onMeasure(int wm, int hm) {
            for (int i = 0; i < getChildCount(); i++) { ViewGroup.LayoutParams lp = getChildAt(i).getLayoutParams(); getChildAt(i).measure(MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY)); }
            setMeasuredDimension(resolveSize(0, wm), resolveSize(getLayoutParams().height, hm));
        }
        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            float d = getResources().getDisplayMetrics().density, w = (r - l) / d;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i); int cx = Math.round(PlayerMetrics.centerDp(i, w) * d), cy = (b - t) / 2;
                v.layout(cx - v.getMeasuredWidth() / 2, cy - v.getMeasuredHeight() / 2, cx + v.getMeasuredWidth() - v.getMeasuredWidth() / 2, cy + v.getMeasuredHeight() - v.getMeasuredHeight() / 2);
            }
        }
    }

    static final class FillBar extends View {
        private final Paint p = new Paint(); private float f = -1f;
        FillBar(Context c) { super(c); p.setColor(TEXT); }
        void setFraction(float x) { x = Math.max(0f, Math.min(1f, x)); if (x != f) { f = x; invalidate(); } }
        @Override protected void onDraw(Canvas c) { if (f > 0f) c.drawRect(0, 0, getWidth() * f, getHeight(), p); }
    }

    /** The seek bar's thumb (12 dp circle, 1.5x while touched), drawn at the fraction of the track: its centre runs from 9 dp in to 9 dp short of the right edge (the bar overhangs each margin by 9 dp, so the 1.5x thumb is never cut). */
    static final class Thumb extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); private float f; float grow = 1f; private final float six, nine;
        Thumb(Context c) { super(c); p.setColor(TEXT); float d = c.getResources().getDisplayMetrics().density; six = 6f * d; nine = 9f * d; p.setShadowLayer(2f * d, 0, d * 0.5f, 0x55000000); setLayerType(LAYER_TYPE_SOFTWARE, null); } // soft shadow: the white disc stays readable over the white played bar
        void setFraction(float x) { x = Math.max(0f, Math.min(1f, x)); if (x != f) { f = x; invalidate(); } }
        void setGrow(float k) { grow = k; invalidate(); }
        @Override protected void onDraw(Canvas c) { c.drawCircle(nine + (getWidth() - 2 * nine) * f, getHeight() / 2f, six * grow, p); }
    }

    static final class PlayerMetrics {
        static final int CELL_DP = 48, PLAY_DP = 72, SKIP_GLYPH_DP = 32, SIDE_GLYPH_DP = 24, ROW_DP = 88, ROW_LAND_DP = 72;
        static final int MARGIN_DP = 24, THUMB_R_DP = 6, SEEK_PAD_DP = 9, /* the grown thumb (1.5 x 6 dp): the bar overhangs each margin by this much so it is never cut */ GLYPH_DP = 24, HEART_CELL_DP = 48, ROW_OVERHANG_DP = (CELL_DP - GLYPH_DP) / 2;
        static final int SIDE_DP = MARGIN_DP, TOP_PAD_DP = 8, HEADER_DP = 48, COVER_TOP_DP = 8, TITLE_DP = 56, SEEK_TOP_DP = 8, SEEK_DP = 48, TIMES_DP = 16, BOTTOM_DP = 48;
        /** Gap above the title and height of the controls row, from the screen height in dp: small screens give height to the cover. */
        static int gapDp(int hDp) { return hDp >= 720 ? 24 : hDp >= 600 ? 16 : 8; }
        static int rowDp(int hDp) { return hDp >= 720 ? ROW_DP : hDp >= 600 ? 80 : PLAY_DP; }
        /** Everything in portrait but the cover: pads, header, cover top margin, gap, title, seek, times, controls, bottom row. */
        static int fixedPortraitDp(int hDp) { return 2 * TOP_PAD_DP + HEADER_DP + COVER_TOP_DP + gapDp(hDp) + TITLE_DP + SEEK_TOP_DP + SEEK_DP + TIMES_DP + rowDp(hDp) + BOTTOM_DP; }
        /** Centre (dp from the left of a ControlsRow wDp wide) of control k = shuffle, previous, play, next, repeat: even spacing, the two end glyphs (24 dp ink in a 48 dp cell) flush with the row's margins. */
        static float centerDp(int k, float rowDp) { return CELL_DP / 2f + k * (rowDp - CELL_DP) / 4f; }
        /** The row's width in a screen wDp wide (ControlsRow overhangs each margin by ROW_OVERHANG_DP so that the end glyphs, not their cells, sit on the margins). */
        static float rowWidthDp(float contentDp) { return contentDp + 2 * ROW_OVERHANG_DP; }
        /** Right end of the title text: it stops before the heart's cell, so a long title is ellipsised/scrolled and never drawn under the heart. */
        static float titleRightDp(float contentDp) { return contentDp + (HEART_CELL_DP - GLYPH_DP) / 2f - HEART_CELL_DP; }
        static int coverPortraitDp(int wDp, int hDp) { return Math.max(0, Math.min(wDp - 2 * SIDE_DP, hDp - fixedPortraitDp(hDp))); }
        /** Landscape: lower block height (centred in the right column) and the cover, left column of half the width. */
        static int lowerLandDp() { return 8 + TITLE_DP + SEEK_TOP_DP + SEEK_DP + TIMES_DP + ROW_LAND_DP + BOTTOM_DP; }
        static int coverLandDp(int wDp, int hDp) { return Math.max(0, Math.min((wDp - 2 * SIDE_DP) / 2, hDp - 2 * TOP_PAD_DP - HEADER_DP - COVER_TOP_DP)); }
        // Real glyph widths (stroke included, IconGeom) in units of ToolIcon's s (= half the side * scale): both draw SIDE_GLYPH_DP wide.
        static final float SHUFFLE_SCALE = IconGeom.scaleForInk("shuffle", SIDE_GLYPH_DP, CELL_DP), REPEAT_SCALE = IconGeom.scaleForInk("repeat", SIDE_GLYPH_DP, CELL_DP);
        /** Square cover side in px: the width between the margins, or the free height minus a gap, whichever is smaller; never negative. */
        static int coverSide(int widthPx, int freeHeightPx, int gapPx) { return Math.max(0, Math.min(widthPx, freeHeightPx - gapPx)); }
    }

    // ---------------------------------------------------------------- icons (original drawings, no icon font)
    /** One line weight for every stroked icon, as a share of its side (tabs, tools, settings gear): 0.085. */
    static final float ICON_STROKE = 0.085f;


    /** Pure glyph geometry in units of ToolIcon's s (half the side * scale), centred on the cell; extents include the stroke. */
    static final class IconGeom {
        /** Spotify's own shuffle and repeat, copied from a real screenshot of its player. Centre lines in dp at 24 dp of ink (2 dp stroke), y down, from the glyph centre; s units = dp / 24 (scale ~1). */
        static final float CH_DX = 4.5f, CH_DY = 3.5f, SH_X = 11f, SH_ROW = 6.4f, SH_START = 7.9f, SH_CLEAR = 4.3f;
        static final float REP_X = 11f, REP_T = -9.65f, REP_B = 7.25f, REP_R = 4f, REP_GAPX = 6.25f, REP_TIP = -1.4f, REP_TAIL = -6f, ONE_X = 1.1f, ONE_TOP = -10.65f, ONE_BOT = -1f;
        static final float[][] SHUFFLE = shuffleStrokes(), REPEAT = repeatStrokes(false), REPEAT_ONE = repeatStrokes(true);
        private static void pt(java.util.List<float[]> l, float x, float y) { l.add(new float[] { x, y }); }
        private static void arc(java.util.List<float[]> l, float cx, float cy, float r, float a0, float sw) { // Android angles: degrees clockwise from +x
            for (int i = 0; i <= 12; i++) { double a = Math.toRadians(a0 + sw * i / 12.0); pt(l, (float) (cx + r * Math.cos(a)), (float) (cy + r * Math.sin(a))); }
        }
        private static float[] flat(java.util.List<float[]> l) { float[] o = new float[l.size() * 2]; for (int i = 0; i < l.size(); i++) { o[2 * i] = l.get(i)[0]; o[2 * i + 1] = l.get(i)[1]; } return o; }
        private static float[] chevron(float tipX, float tipY, float dx) { return new float[] { tipX + dx, tipY - CH_DY, tipX, tipY, tipX + dx, tipY + CH_DY }; }
        private static float segDist(float px, float py, float ax, float ay, float bx, float by) {
            float vx = bx - ax, vy = by - ay, t = Math.max(0f, Math.min(1f, ((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy)));
            return (float) Math.hypot(px - (ax + t * vx), py - (ay + t * vy));
        }
        /** Shuffle: {B (rises, unbroken), A1 and A2 (falls, cut where it passes under B), chevron on B, chevron on A}. */
        static float[][] shuffleStrokes() {
            java.util.List<float[]> b = new java.util.ArrayList<float[]>(), a1 = new java.util.ArrayList<float[]>(), a2 = new java.util.ArrayList<float[]>(), a = new java.util.ArrayList<float[]>();
            pt(b, -SH_X, SH_START); pt(a, -SH_X, -SH_START);
            for (int i = 0; i <= 80; i++) { // one S curve from the left run to the right run: (-8.5, start) .. (3.5, row)
                float t = i / 80f, u = 1 - t, x = u * u * u * -8.5f + 3 * u * u * t * -6.2f + 3 * u * t * t * 1.2f + t * t * t * 3.5f;
                float y = (u * u * u + 3 * u * u * t) * SH_START + (3 * u * t * t + t * t * t) * -SH_ROW;
                pt(b, x, y); pt(a, x, -y);
            }
            pt(b, SH_X, -SH_ROW); pt(a, SH_X, SH_ROW);
            int state = 0; // 0 before the break, 1 inside it, 2 after it
            for (float[] q : a) {
                float d = 1e9f; for (int i = 0; i + 1 < b.size(); i++) d = Math.min(d, segDist(q[0], q[1], b.get(i)[0], b.get(i)[1], b.get(i + 1)[0], b.get(i + 1)[1]));
                if (state == 0 && d < SH_CLEAR) state = 1; else if (state == 1 && d >= SH_CLEAR) state = 2;
                if (state == 0) a1.add(q); else if (state == 2) a2.add(q);
            }
            return new float[][] { flat(b), flat(a1), flat(a2), chevron(SH_X, -SH_ROW, -CH_DX), chevron(SH_X, SH_ROW, -CH_DX) };
        }
        /** Repeat: rounded loop, one chevron at the bottom pointing left. Repeat-one: loop {S1, S2, chevron} cut at the top for the "1" {stem, flag}; plain repeat: {closed loop, chevron}. */
        static float[][] repeatStrokes(boolean one) {
            java.util.List<float[]> s1 = new java.util.ArrayList<float[]>(), s2 = new java.util.ArrayList<float[]>();
            pt(s2, REP_TAIL, REP_B); pt(s2, -REP_X + REP_R, REP_B); arc(s2, -REP_X + REP_R, REP_B - REP_R, REP_R, 90, 90); pt(s2, -REP_X, REP_T + REP_R); arc(s2, -REP_X + REP_R, REP_T + REP_R, REP_R, 180, 90); pt(s2, -REP_GAPX, REP_T);
            pt(s1, REP_GAPX, REP_T); pt(s1, REP_X - REP_R, REP_T); arc(s1, REP_X - REP_R, REP_T + REP_R, REP_R, 270, 90); pt(s1, REP_X, REP_B - REP_R); arc(s1, REP_X - REP_R, REP_B - REP_R, REP_R, 0, 90); pt(s1, REP_TIP, REP_B);
            float[] ch = chevron(REP_TIP, REP_B, CH_DX + 1f);
            if (!one) { java.util.List<float[]> all = new java.util.ArrayList<float[]>(s2); all.addAll(s1); return new float[][] { flat(all), ch }; }
            return new float[][] { flat(s1), flat(s2), ch, { ONE_X, ONE_TOP, ONE_X, ONE_BOT }, { ONE_X, ONE_TOP, ONE_X - 3.4f, ONE_TOP + 2f } };
        }
        static float[][] strokes(String k) { return "shuffle".equals(k) ? SHUFFLE : "repeat_one".equals(k) ? REPEAT_ONE : REPEAT; }
        /** Centre-line bounds {l, t, r, b} in dp of the strokes of a kind; from `from` on, only the strokes at or after that index. */
        static float[] bounds(float[][] st, int from) {
            float[] r = { 1e9f, 1e9f, -1e9f, -1e9f };
            for (int j = from; j < st.length; j++) for (int i = 0; i < st[j].length; i += 2) { r[0] = Math.min(r[0], st[j][i]); r[2] = Math.max(r[2], st[j][i]); r[1] = Math.min(r[1], st[j][i + 1]); r[3] = Math.max(r[3], st[j][i + 1]); }
            return r;
        }
        // Heart in units of s: tip at the bottom, a curve up to each side's widest point (vertical tangent), then a circular lobe (centre +-HEART_LX, radius HEART_LR) over the top to the cusp on the axis.
        static final float HEART_TIP = 0.78f, HEART_EX = 0.80f, HEART_EY = -0.20f, HEART_C1X = 0.30f, HEART_C1Y = 0.40f, HEART_C2X = 0.80f, HEART_C2Y = 0.15f, HEART_LX = 0.38f, HEART_LR = 0.42f, HEART_LY = -0.20f, HEART_SHIFT = 0.08f;
        static final float DOT_Y = 0.86f, DOT_R = 0.075f;
        // Skip next/previous: ink is SKIP_W x SKIP_H of the glyph box (0.75 x 0.75 of 32 dp = 24 dp), triangle + 2 dp gap + 2.8 dp round bar.
        static final int SKIP_BOX_DP = 32;
        static final float SKIP_H = 0.75f, SKIP_TRI_W = 0.60f, SKIP_GAP = 0.0625f, SKIP_BAR = 0.0875f, SKIP_W = SKIP_TRI_W + SKIP_GAP + SKIP_BAR, SKIP_CORNER = 0.05f;
        // Play / pause in units of s (half the side; the 64 dp disc has s = 32 dp): triangle 25 x 22 dp shifted right 2 dp, pause bars 5 x 22 dp, gap 6 dp.
        static final float PLAY_H = 0.78f, PLAY_W = 0.69f, PLAY_SHIFT = 0.0625f, PLAY_CORNER = 0.06f, PAUSE_BAR = 5f / 32f, PAUSE_H = 22f / 32f, PAUSE_GAP = 6f / 32f;
        static final float REFRESH_R = 9f, REFRESH_HEAD = 3.6f, REFRESH_START = 25f, REFRESH_SWEEP = 310f; // arc gap on the right, head at its clockwise end
        /** Arrowhead of the refresh glyph, grid units from the circle centre: {tipX, tipY, arm1X, arm1Y, arm2X, arm2Y}. */
        static float[] refreshHead() {
            double th = Math.toRadians(REFRESH_START + REFRESH_SWEEP), px = REFRESH_R * Math.cos(th), py = REFRESH_R * Math.sin(th), tx = -Math.sin(th), ty = Math.cos(th), a = Math.toRadians(40);
            double[] r = new double[4]; // the tangent turned back by +-40 degrees
            r[0] = -(tx * Math.cos(a) - ty * Math.sin(a)); r[1] = -(tx * Math.sin(a) + ty * Math.cos(a));
            r[2] = -(tx * Math.cos(-a) - ty * Math.sin(-a)); r[3] = -(tx * Math.sin(-a) + ty * Math.cos(-a));
            return new float[] { (float) px, (float) py, (float) (px + REFRESH_HEAD * r[0]), (float) (py + REFRESH_HEAD * r[1]), (float) (px + REFRESH_HEAD * r[2]), (float) (py + REFRESH_HEAD * r[3]) };
        }
        /** {offsetX, offsetY, halfW, halfH} of the refresh ink in grid units, stroke excluded: the glyph is drawn shifted by the offset to be centred. */
        static float[] refreshGeom() {
            float[] h = refreshHead();
            double lo = REFRESH_START, hi = REFRESH_START + REFRESH_SWEEP, minX = 1e9, maxX = -1e9, minY = 1e9, maxY = -1e9;
            double[] angles = { lo, hi, 90, 180, 270, 360, 450 };
            for (double ang : angles) {
                if (ang < lo || ang > hi) continue;
                double x = REFRESH_R * Math.cos(Math.toRadians(ang)), y = REFRESH_R * Math.sin(Math.toRadians(ang));
                minX = Math.min(minX, x); maxX = Math.max(maxX, x); minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            }
            for (int i = 0; i < 6; i += 2) { minX = Math.min(minX, h[i]); maxX = Math.max(maxX, h[i]); minY = Math.min(minY, h[i + 1]); maxY = Math.max(maxY, h[i + 1]); }
            return new float[] { (float) (-(minX + maxX) / 2), (float) (-(minY + maxY) / 2), (float) ((maxX - minX) / 2), (float) ((maxY - minY) / 2) };
        }
        static final float HEADER_SCALE = 0.6f; // header/toolbar glyphs: 24-unit grid = 24 dp in the 48 dp cell
        static final java.util.List<String> HEADER = java.util.Arrays.asList("s_grid", "s_list", "s_refresh", "s_gear", "s_close", "s_back");
        static final float SHEET_SCALE = 0.6f, SETTINGS_SCALE = 0.875f; // sheet: 40 dp view; settings: 32 dp view
        static final java.util.List<String> GRID24 = java.util.Arrays.asList("g_open", "g_play", "g_link", "g_share", "g_queue", "g_add", "g_remove", "g_album");
        static boolean isGrid24(String kind) { return GRID24.contains(kind); }
        /** Kinds the sheets draw: the old drawings at their old size (/ SHEET_SCALE) with the new stroke, or the GRID24 ones. */
        static final java.util.List<String> SHEET = java.util.Arrays.asList("g_open", "g_play", "g_link", "g_share", "g_queue", "g_add", "g_remove", "g_album", "g_list", "g_history", "g_close", "g_chevron", "g_user", "g_heart");
        static final java.util.List<String> SETTINGS = java.util.Arrays.asList("s_tune", "s_home", "s_library", "s_palette", "s_player", "s_storage", "s_info", "s_pulse");
        static final java.util.List<String> PLAIN = java.util.Arrays.asList("heart", "heart_on", "user", "chevron", "close", "grid", "list", "dots", "back", "history", "refresh");
        private static float[] ink(float l, float t, float r, float b, float k) { return new float[] { l * k - ICON_STROKE, t * k - ICON_STROKE, r * k + ICON_STROKE, b * k + ICON_STROKE }; }
        /** Settings cog, in 24-grid units around the centre: 8 teeth (the first straight up), tooth tip 9, root 6.7, centre hole 2.7. */
        static final int GEAR_TEETH = 8; static final float GEAR_OUT = 9f, GEAR_ROOT = 6.7f, GEAR_HOLE = 2.7f;
        static float[] gearOutline() {
            float[] r = new float[GEAR_TEETH * 8];
            double[] da = { -13, -9, 9, 13 }; float[] rad = { GEAR_ROOT, GEAR_OUT, GEAR_OUT, GEAR_ROOT };
            for (int i = 0; i < GEAR_TEETH; i++) for (int j = 0; j < 4; j++) {
                double a = Math.toRadians(-90 + i * 360.0 / GEAR_TEETH + da[j]);
                r[i * 8 + j * 2] = (float) Math.cos(a) * rad[j]; r[i * 8 + j * 2 + 1] = (float) Math.sin(a) * rad[j];
            }
            return r;
        }

        /** Row icons of the settings root on a 24 grid (3..21 of ink): each shape = {tag, coords...}; tag 0 open polyline, 1 closed polyline, 2 circle (cx, cy, r). */
        static final java.util.Map<String, float[][]> ROW_ICONS = new java.util.LinkedHashMap<String, float[][]>();
        static {
            ROW_ICONS.put("user", new float[][] { { 2, 12, 8, 3.5f }, { 0, 5, 20, 5.5f, 17, 9, 15, 15, 15, 18.5f, 17, 19, 20 } });
            ROW_ICONS.put("lock", new float[][] { { 1, 6, 11, 18, 11, 18, 20, 6, 20 }, { 0, 8.5f, 11, 8.5f, 8, 9.5f, 5.5f, 12, 4.5f, 14.5f, 5.5f, 15.5f, 8, 15.5f, 11 } });
            ROW_ICONS.put("premium", new float[][] { { 1, 12, 4, 20, 12, 12, 20, 4, 12 } });
            ROW_ICONS.put("shield", new float[][] { { 1, 12, 3.5f, 19, 6.5f, 19, 12, 16.5f, 17, 12, 20.5f, 7.5f, 17, 5, 12, 5, 6.5f } });
            ROW_ICONS.put("content", new float[][] { { 0, 4, 7, 7, 7 }, { 0, 11, 7, 20, 7 }, { 2, 9, 7, 2 }, { 0, 4, 12, 13, 12 }, { 0, 17, 12, 20, 12 }, { 2, 15, 12, 2 }, { 0, 4, 17, 6, 17 }, { 0, 10, 17, 20, 17 }, { 2, 8, 17, 2 } });
            ROW_ICONS.put("language", new float[][] { { 2, 12, 12, 8 }, { 0, 4, 12, 20, 12 }, { 1, 12, 4, 15, 8, 16, 12, 15, 16, 12, 20, 9, 16, 8, 12, 9, 8 } });
            ROW_ICONS.put("theme", new float[][] { { 2, 12, 12, 8 }, { 2, 9, 10, 1 }, { 2, 14, 9, 1 }, { 2, 15, 14, 1 } });
            ROW_ICONS.put("home", new float[][] { { 1, 4, 11, 12, 4, 20, 11, 20, 20, 14.5f, 20, 14.5f, 14, 9.5f, 14, 9.5f, 20, 4, 20 } });
            ROW_ICONS.put("library", new float[][] { { 0, 5, 5, 5, 19 }, { 0, 10, 5, 10, 19 }, { 0, 14, 6, 19, 18 } });
            ROW_ICONS.put("play", new float[][] { { 1, 8, 5, 19, 12, 8, 19 } });
            ROW_ICONS.put("quality", new float[][] { { 0, 6, 14, 6, 19 }, { 0, 10, 9, 10, 19 }, { 0, 14, 5, 14, 19 }, { 0, 18, 11, 18, 19 } });
            ROW_ICONS.put("speaker", new float[][] { { 1, 4, 9.5f, 8, 9.5f, 13, 5, 13, 19, 8, 14.5f, 4, 14.5f }, { 0, 16, 9, 17.5f, 12, 16, 15 }, { 0, 18.5f, 6.5f, 21, 12, 18.5f, 17.5f } });
            ROW_ICONS.put("bell", new float[][] { { 0, 6, 17, 6, 11, 7.5f, 7, 12, 5, 16.5f, 7, 18, 11, 18, 17 }, { 0, 4.5f, 17, 19.5f, 17 }, { 0, 10, 20, 14, 20 } });
            ROW_ICONS.put("storage", new float[][] { { 1, 4, 5, 20, 5, 20, 10, 4, 10 }, { 1, 4, 14, 20, 14, 20, 19, 4, 19 } });
            ROW_ICONS.put("info", new float[][] { { 2, 12, 12, 8 }, { 0, 12, 11, 12, 16.5f }, { 0, 12, 8, 12, 8.1f } });
            ROW_ICONS.put("pulse", new float[][] { { 0, 3.5f, 12, 8, 12, 10, 6, 14, 18, 16, 12, 20.5f, 12 } });
        }

        private static float[] u24(float l, float t, float r, float b) { float k = 1f / 12f, h = ICON_STROKE; return new float[] { l * k - h, t * k - h, r * k + h, b * k + h }; }
        /** Bounding box {left, top, right, bottom} of the ink relative to the centre, in s units, stroke included. */
        static float[] box(String kind) {
            String k = kind != null && kind.startsWith("g_") && !isGrid24(kind) ? kind.substring(2) : kind;
            float z = kind != null && kind.startsWith("g_") && !isGrid24(kind) ? 1f / SHEET_SCALE : 1f;
            if ("shuffle".equals(k) || k.startsWith("repeat")) { float[] r = bounds(strokes("repeat".equals(k) ? "repeat_one" : k), 0); return ink(r[0] / 24f, r[1] / 24f, r[2] / 24f, r[3] / 24f, 1f); }
            if ("g_open".equals(k)) return u24(-9, -9, 9, 9);
            if ("g_add".equals(k) || "g_remove".equals(k) || "g_album".equals(k)) return u24(-10, -10, 10, 10); // circled glyphs of the real track menu
            if ("g_play".equals(k)) return u24(-7.5f, -9, 7.5f, 9);
            if ("g_link".equals(k)) return u24(-10, -5, 10, 5);
            if ("g_share".equals(k)) return new float[] { -11f / 12f, -10.6f / 12f, 11f / 12f, 10.6f / 12f };
            if ("g_queue".equals(k)) return new float[] { -9f / 12f - ICON_STROKE, -8f / 12f - ICON_STROKE, 10f / 12f, 9f / 12f };
            if ("heart".equals(k) || "heart_on".equals(k)) return ink(-HEART_EX, (HEART_LY - HEART_LR) - HEART_SHIFT, HEART_EX, HEART_TIP - HEART_SHIFT, z);
            if ("user".equals(k)) return ink(-0.705f, -0.645f, 0.705f, 0.645f, z);
            if ("chevron".equals(k)) return ink(-0.55f, -0.28f, 0.55f, 0.28f, z); // drawn -0.25..0.3: 0.025 s off, well under 1 px
            if ("close".equals(k)) return ink(-0.45f, -0.45f, 0.45f, 0.45f, z);
            if ("grid".equals(k)) return ink(-0.5f, -0.5f, 0.5f, 0.5f, z);
            if ("list".equals(k)) return ink(-0.6f, -0.45f, 0.6f, 0.45f, z);
            if ("dots".equals(k)) return ink(0f, -0.36f, 0f, 0.36f, z);
            if ("back".equals(k)) return ink(-0.55f, -0.45f, 0.55f, 0.45f, z);
            if ("history".equals(k)) return ink(-0.6f, -0.6f, 0.6f, 0.6f, z);
            if ("refresh".equals(k)) return ink(-0.525f, -0.525f, 0.525f, 0.525f, z);
            if ("s_grid".equals(k)) return u24(-9, -9, 9, 9);
            if ("s_list".equals(k)) return u24(-9, -6, 9, 6);
            if ("s_refresh".equals(k)) return u24(-refreshGeom()[2], -refreshGeom()[3], refreshGeom()[2], refreshGeom()[3]);
            if ("s_gear".equals(k)) return u24(-9, -9, 9, 9);
            if ("s_close".equals(k)) return u24(-7, -7, 7, 7);
            if ("s_back".equals(k)) return u24(-9, -6.5f, 9, 6.5f);
            if ("s_tune".equals(k)) return u24(-8.5f, -7.9f, 8.5f, 7.9f);
            if ("s_home".equals(k)) return u24(-8.5f, -8f, 8.5f, 8f);
            if ("s_library".equals(k)) return u24(-9f, -7.5f, 9f, 7.5f);
            if ("s_palette".equals(k)) return u24(-9f, -8f, 9f, 8f);
            if ("s_player".equals(k)) return u24(-9.5f, -8f, 9.5f, 8f);
            if ("s_storage".equals(k)) return u24(-7.5f, -8f, 7.5f, 8f);
            if ("s_info".equals(k)) return u24(-8.5f, -8.5f, 8.5f, 8.5f);
            return u24(-9, -7, 9, 7); // s_pulse
        }
        /** The view the glyph is drawn in, as {cell dp, scale}: settings tile glyphs, sheet rows, selected player toggles, and 48 dp tools at 1. */
        static float[] context(String kind) {
            if (HEADER.contains(kind)) return new float[] { 48f, HEADER_SCALE };
            if (SETTINGS.contains(kind)) return new float[] { 32f, SETTINGS_SCALE };
            if (SHEET.contains(kind)) return new float[] { 40f, SHEET_SCALE };
            if ("shuffle".equals(kind)) return new float[] { 48f, PlayerMetrics.SHUFFLE_SCALE };
            if (kind.startsWith("repeat")) return new float[] { 48f, PlayerMetrics.REPEAT_SCALE };
            return new float[] { 48f, 1f };
        }
        static float halfW(String kind) { float[] b = box(kind); return Math.max(-b[0], b[2]); }
        static float halfH(String kind) { float[] b = box(kind); return Math.max(-b[1], b[3]); }
        /** Shuffle/repeat share one stroke (2 dp in the 48 dp cell) and one "on" dot (6 dp wide like Spotify's, centre 18.8 dp below the cell centre), whatever their scale. */
        static final float TOGGLE_STROKE_CELL = 2f / 48f, DOT_CY_CELL = 18.8f / 48f, DOT_R_CELL = 3f / 48f, HEART_K = 1.15f;
        static boolean isToggle(String kind) { return kind != null && (kind.startsWith("shuffle") || kind.startsWith("repeat")); }
        /** The dot's bottom edge in s units for a glyph drawn at this scale in its 48 dp cell. */
        static float dotBottom(float scale) { return 2f * (DOT_CY_CELL + DOT_R_CELL) / scale; }
        /** Scale at which the centre line plus the fixed 2 dp stroke is DP wide in the cell. */
        static float scaleForInk(String kind, float dp, float cellDp) { return (dp - TOGGLE_STROKE_CELL * cellDp) / (cellDp * (halfW(kind) - ICON_STROKE)); }
        /** Scale at which a glyph of this kind is DP wide in the cell. */
        static float scaleForWidth(String kind, float dp, float cellDp) { return dp / (cellDp * halfW(kind)); }
    }

    /** Small stroke glyphs for the playlist page, drawn once in onDraw (no per-frame work): search, down chevron, equaliser. */
    static final class MiniGlyph extends View {
        private final String kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        MiniGlyph(Context c, String kind, int color) {
            super(c); this.kind = kind;
            p.setColor(color); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        }
        void setTint(int color) { p.setColor(color); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), m = Math.min(w, h), u = m / 24f, cx = w / 2f, cy = h / 2f;
            if ("eq".equals(kind)) { // three bars of different heights, bottom aligned
                p.setStyle(Paint.Style.FILL);
                float[] hs = { 0.55f, 1f, 0.75f };
                for (int i = 0; i < 3; i++) c.drawRoundRect(new RectF(cx - 0.5f * m + i * 0.37f * m, cy + 0.5f * m - hs[i] * m, cx - 0.5f * m + i * 0.37f * m + 0.26f * m, cy + 0.5f * m), 0.08f * m, 0.08f * m, p);
                return;
            }
            p.setStyle(Paint.Style.STROKE);
            if ("search".equals(kind)) { // 24 dp of ink in a 48 dp cell
                p.setStrokeWidth(1.2f * u);
                c.drawCircle(cx - 1.8f * u, cy - 1.8f * u, 4.2f * u, p);
                c.drawLine(cx + 1.3f * u, cy + 1.3f * u, cx + 5.5f * u, cy + 5.5f * u, p);
            } else { // down chevron
                p.setStrokeWidth(2f * u);
                Path l = new Path(); l.moveTo(cx - 6f * u, cy - 3f * u); l.lineTo(cx, cy + 3f * u); l.lineTo(cx + 6f * u, cy - 3f * u);
                c.drawPath(l, p);
            }
        }
    }

    static final class ToolIcon extends View {
        String kind;
        void setKind(String k) { kind = k; invalidate(); }
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float scale = 1f;
        void setScale(float f) { scale = f; invalidate(); }
        private float heartK = 1f;
        void setHeartK(float k) { heartK = k; invalidate(); }
                void setTint(int color) { p.setColor(color); invalidate(); }
        ToolIcon(Context c, String kind) {
            super(c); this.kind = kind;
            if (IconGeom.HEADER.contains(kind)) scale = IconGeom.HEADER_SCALE; // 24 dp of ink in the 48 dp cell
            p.setColor(TEXT); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            setClickable(true);
        }
        @Override protected void onDraw(Canvas c) {
            paintGlyph(c);
            if (isSelected() && kind != null && (kind.startsWith("shuffle") || kind.startsWith("repeat"))) { // Spotify's "on" dot under the glyph
                float w = getWidth(), h = getHeight(), m = Math.min(w, h);
                Paint.Style st = p.getStyle(); p.setStyle(Paint.Style.FILL);
                c.drawCircle(w / 2f, h / 2f + m * IconGeom.DOT_CY_CELL, m * IconGeom.DOT_R_CELL, p); // same size and height for shuffle and repeat
                p.setStyle(st);
            }
        }
        private void paintGlyph(Canvas c) {
            String kind = this.kind;
            float w = getWidth(), h = getHeight(), s = Math.min(w, h) * 0.5f * scale, cx = w / 2f, cy = h / 2f;
            p.setStrokeWidth(IconGeom.isToggle(kind) ? Math.min(w, h) * IconGeom.TOGGLE_STROKE_CELL : s * ICON_STROKE * 2f); // s is half the side: the same 0.085 of the side as the tabs; shuffle/repeat keep 2 dp
            if (kind != null && kind.startsWith("g_") && !IconGeom.isGrid24(kind)) { kind = kind.substring(2); s /= IconGeom.SHEET_SCALE; } // old drawing at its old size, new stroke
            if ("shuffle".equals(kind) || "repeat".equals(kind) || "repeat_one".equals(kind)) { // Spotify's drawings: polylines in dp at 24 dp of ink (IconGeom), s = 24 dp at scale 1
                for (float[] st : IconGeom.strokes(kind)) {
                    Path q = new Path();
                    for (int n = 0; n < st.length; n += 2) { float x = cx + st[n] / 24f * s, y = cy + st[n + 1] / 24f * s; if (n == 0) q.moveTo(x, y); else q.lineTo(x, y); }
                    c.drawPath(q, p);
                }
            } else if ("lyrics".equals(kind)) { // own drawing: a speech bubble with its tail at the lower left, two sung lines inside
                float u = s / 12f;
                Path b = new Path();
                b.addRoundRect(new RectF(cx - 9f * u, cy - 8f * u, cx + 9f * u, cy + 5f * u), 3.5f * u, 3.5f * u, Path.Direction.CW);
                c.drawPath(b, p);
                Path tail = new Path(); tail.moveTo(cx - 5f * u, cy + 5f * u); tail.lineTo(cx - 5f * u, cy + 9f * u); tail.lineTo(cx - 1f * u, cy + 5f * u);
                c.drawPath(tail, p);
                c.drawLine(cx - 5f * u, cy - 3f * u, cx + 5f * u, cy - 3f * u, p);
                c.drawLine(cx - 5f * u, cy + 0.5f * u, cx + 1.5f * u, cy + 0.5f * u, p);
            } else if (kind != null && kind.startsWith("g_")) { // 24-unit grid sheet glyphs, symmetric about the centre, <= 22 units wide
                float u = s / 12f;
                if ("g_open".equals(kind)) {
                    c.drawLine(cx - 9f * u, cy + 9f * u, cx + 9f * u, cy - 9f * u, p);
                    c.drawLine(cx + 9f * u, cy - 9f * u, cx + 9f * u, cy, p); c.drawLine(cx + 9f * u, cy - 9f * u, cx, cy - 9f * u, p);
                } else if ("g_play".equals(kind)) {
                    Path t = new Path();
                    t.moveTo(cx - 7.5f * u, cy - 9f * u); t.lineTo(cx + 7.5f * u, cy); t.lineTo(cx - 7.5f * u, cy + 9f * u); t.close();
                    c.drawPath(t, p);
                } else if ("g_link".equals(kind)) {
                    c.drawRoundRect(new RectF(cx - 10f * u, cy - 5f * u, cx + 2f * u, cy + 5f * u), 5f * u, 5f * u, p);
                    c.drawRoundRect(new RectF(cx - 2f * u, cy - 5f * u, cx + 10f * u, cy + 5f * u), 5f * u, 5f * u, p);
                } else if ("g_share".equals(kind)) {
                    c.drawLine(cx - 8.4f * u, cy, cx + 8.4f * u, cy - 8f * u, p);
                    c.drawLine(cx - 8.4f * u, cy, cx + 8.4f * u, cy + 8f * u, p);
                    Paint.Style o = p.getStyle(); p.setStyle(Paint.Style.FILL);
                    c.drawCircle(cx - 8.4f * u, cy, 2.6f * u, p); c.drawCircle(cx + 8.4f * u, cy - 8f * u, 2.6f * u, p); c.drawCircle(cx + 8.4f * u, cy + 8f * u, 2.6f * u, p);
                    p.setStyle(o);
                } else if ("g_add".equals(kind) || "g_remove".equals(kind)) { // the real menu's circled plus / minus (Ajouter à la playlist, Supprimer de cette playlist)
                    c.drawCircle(cx, cy, 10f * u, p);
                    c.drawLine(cx - 5f * u, cy, cx + 5f * u, cy, p);
                    if ("g_add".equals(kind)) c.drawLine(cx, cy - 5f * u, cx, cy + 5f * u, p);
                } else if ("g_album".equals(kind)) { // a disc: Accéder à l'album
                    c.drawCircle(cx, cy, 10f * u, p); c.drawCircle(cx, cy, 2.5f * u, p);
                } else { // g_queue: two long lines, a shorter third and a play triangle
                    c.drawLine(cx - 9f * u, cy - 8f * u, cx + 9f * u, cy - 8f * u, p);
                    c.drawLine(cx - 9f * u, cy - 1f * u, cx + 9f * u, cy - 1f * u, p);
                    c.drawLine(cx - 9f * u, cy + 6f * u, cx, cy + 6f * u, p);
                    Path tri = new Path();
                    tri.moveTo(cx + 3.5f * u, cy + 3f * u); tri.lineTo(cx + 10f * u, cy + 6f * u); tri.lineTo(cx + 3.5f * u, cy + 9f * u); tri.close();
                    Paint.Style o = p.getStyle(); p.setStyle(Paint.Style.FILL); c.drawPath(tri, p); p.setStyle(o);
                }
            } else if (kind != null && kind.startsWith("s_")) { // settings set: 24-grid, content within 3..21, same stroke, round caps and joins
                float u = s / 12f;
                if ("s_grid".equals(kind)) {
                    for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) {
                        float x0 = cx + (i == 0 ? -9f : 1.5f) * u, y0 = cy + (j == 0 ? -9f : 1.5f) * u;
                        c.drawRoundRect(new RectF(x0, y0, x0 + 7.5f * u, y0 + 7.5f * u), 1.8f * u, 1.8f * u, p);
                    }
                } else if ("s_list".equals(kind)) {
                    for (int i = -1; i <= 1; i++) c.drawLine(cx - 9f * u, cy + i * 6f * u, cx + 9f * u, cy + i * 6f * u, p);
                } else if ("s_refresh".equals(kind)) {
                    float[] g = IconGeom.refreshGeom(), hd = IconGeom.refreshHead(); float ox = cx + g[0] * u, oy = cy + g[1] * u, R = IconGeom.REFRESH_R * u;
                    c.drawArc(new RectF(ox - R, oy - R, ox + R, oy + R), IconGeom.REFRESH_START, IconGeom.REFRESH_SWEEP, false, p);
                    c.drawLine(ox + hd[0] * u, oy + hd[1] * u, ox + hd[2] * u, oy + hd[3] * u, p);
                    c.drawLine(ox + hd[0] * u, oy + hd[1] * u, ox + hd[4] * u, oy + hd[5] * u, p);
                } else if ("s_gear".equals(kind)) { // 8-tooth cog outline (IconGeom.gearOutline) with a centre hole, one stroke
                    float[] g = IconGeom.gearOutline(); Path gp = new Path();
                    for (int i = 0; i < g.length; i += 2) { if (i == 0) gp.moveTo(cx + g[i] * u, cy + g[i + 1] * u); else gp.lineTo(cx + g[i] * u, cy + g[i + 1] * u); }
                    gp.close(); c.drawPath(gp, p);
                    c.drawCircle(cx, cy, IconGeom.GEAR_HOLE * u, p);
                } else if ("s_close".equals(kind)) {
                    c.drawLine(cx - 7f * u, cy - 7f * u, cx + 7f * u, cy + 7f * u, p); c.drawLine(cx - 7f * u, cy + 7f * u, cx + 7f * u, cy - 7f * u, p);
                } else if ("s_back".equals(kind)) {
                    c.drawLine(cx - 9f * u, cy, cx + 9f * u, cy, p);
                    c.drawLine(cx - 9f * u, cy, cx - 2.5f * u, cy - 6.5f * u, p); c.drawLine(cx - 9f * u, cy, cx - 2.5f * u, cy + 6.5f * u, p);
                } else if ("s_tune".equals(kind)) { // three sliders: the track stops at each knob, so no fill colour is needed
                    float[] ys = { 6.5f, 12f, 17.5f }, ks = { 15f, 8f, 13f };
                    for (int i = 0; i < 3; i++) {
                        float y = cy + (ys[i] - 12f) * u, k = cx + (ks[i] - 12f) * u;
                        c.drawLine(cx - 8.5f * u, y, k - 2.4f * u, y, p);
                        c.drawLine(k + 2.4f * u, y, cx + 8.5f * u, y, p);
                        c.drawCircle(k, y, 2.4f * u, p);
                    }
                } else if ("s_home".equals(kind)) {
                    Path hs = new Path();
                    hs.moveTo(cx - 8.5f * u, cy - 0.5f * u); hs.lineTo(cx, cy - 8f * u); hs.lineTo(cx + 8.5f * u, cy - 0.5f * u);
                    hs.moveTo(cx - 6f * u, cy - 2.5f * u); hs.lineTo(cx - 6f * u, cy + 8f * u); hs.lineTo(cx + 6f * u, cy + 8f * u); hs.lineTo(cx + 6f * u, cy - 2.5f * u);
                    c.drawPath(hs, p);
                    c.drawLine(cx, cy + 8f * u, cx, cy + 3f * u, p);
                } else if ("s_library".equals(kind)) { // two upright books and a leaning one
                    c.drawRoundRect(new RectF(cx - 9f * u, cy - 7.5f * u, cx - 4f * u, cy + 7.5f * u), u, u, p);
                    c.drawRoundRect(new RectF(cx - 2f * u, cy - 7.5f * u, cx + 3f * u, cy + 7.5f * u), u, u, p);
                    c.drawLine(cx + 6f * u, cy - 6.2f * u, cx + 9f * u, cy + 6.8f * u, p);
                } else if ("s_palette".equals(kind)) { // brush-dipped palette: blob outline and three paint dots
                    android.graphics.RectF ov = new android.graphics.RectF(cx - 9f * u, cy - 8f * u, cx + 9f * u, cy + 8f * u);
                    c.drawOval(ov, p);
                    Paint.Style o = p.getStyle(); p.setStyle(Paint.Style.FILL);
                    c.drawCircle(cx - 4f * u, cy - 1.5f * u, 1.3f * u, p); c.drawCircle(cx - 0.5f * u, cy - 4.5f * u, 1.3f * u, p); c.drawCircle(cx + 4f * u, cy - 1.5f * u, 1.3f * u, p);
                    p.setStyle(o);
                    c.drawCircle(cx + 1.5f * u, cy + 4.5f * u, 2f * u, p);
                } else if ("s_player".equals(kind)) { // headphones
                    android.graphics.RectF arc = new android.graphics.RectF(cx - 8f * u, cy - 8f * u, cx + 8f * u, cy + 8f * u);
                    c.drawArc(arc, 180, 180, false, p);
                    c.drawLine(cx - 8f * u, cy, cx - 8f * u, cy + 2f * u, p); c.drawLine(cx + 8f * u, cy, cx + 8f * u, cy + 2f * u, p);
                    c.drawRoundRect(new RectF(cx - 9.5f * u, cy + 1f * u, cx - 5.5f * u, cy + 8f * u), 1.6f * u, 1.6f * u, p);
                    c.drawRoundRect(new RectF(cx + 5.5f * u, cy + 1f * u, cx + 9.5f * u, cy + 8f * u), 1.6f * u, 1.6f * u, p);
                } else if ("s_storage".equals(kind)) { // database cylinder
                    c.drawOval(new RectF(cx - 7.5f * u, cy - 8f * u, cx + 7.5f * u, cy - 2f * u), p);
                    c.drawArc(new RectF(cx - 7.5f * u, cy - 3f * u, cx + 7.5f * u, cy + 3f * u), 0, 180, false, p);
                    c.drawArc(new RectF(cx - 7.5f * u, cy + 2f * u, cx + 7.5f * u, cy + 8f * u), 0, 180, false, p);
                    c.drawLine(cx - 7.5f * u, cy - 5f * u, cx - 7.5f * u, cy + 5f * u, p); c.drawLine(cx + 7.5f * u, cy - 5f * u, cx + 7.5f * u, cy + 5f * u, p);
                } else if ("s_info".equals(kind)) {
                    c.drawCircle(cx, cy, 8.5f * u, p);
                    c.drawLine(cx, cy + 5f * u, cx, cy - 0.5f * u, p);
                    Paint.Style o = p.getStyle(); p.setStyle(Paint.Style.FILL); c.drawCircle(cx, cy - 4.2f * u, 1.2f * u, p); p.setStyle(o);
                } else { // s_pulse: heartbeat line
                    Path l = new Path();
                    l.moveTo(cx - 9f * u, cy); l.lineTo(cx - 4.5f * u, cy); l.lineTo(cx - 2.5f * u, cy - 7f * u); l.lineTo(cx + 1f * u, cy + 7f * u);
                    l.lineTo(cx + 3f * u, cy); l.lineTo(cx + 9f * u, cy);
                    c.drawPath(l, p);
                }
            } else if ("heart".equals(kind) || "heart_on".equals(kind)) {
                Path hp = new Path();
                s *= heartK; // the full player's heart: same 2 dp stroke, 15% more ink to match share/queue
                cy -= s * 0.09f; // the drawn heart sits low: centre its ink
                cy -= s * IconGeom.HEART_SHIFT; // = the old 0.09 shift: centre the ink
                float ex = s * IconGeom.HEART_EX, ey = cy + s * IconGeom.HEART_EY, lx = s * IconGeom.HEART_LX, lr = s * IconGeom.HEART_LR;
                float sweep = 180f - (float) Math.toDegrees(Math.acos(IconGeom.HEART_LX / IconGeom.HEART_LR)), ly = cy + s * IconGeom.HEART_LY;
                hp.moveTo(cx, cy + s * IconGeom.HEART_TIP);
                hp.cubicTo(cx - s * IconGeom.HEART_C1X, cy + s * IconGeom.HEART_C1Y, cx - s * IconGeom.HEART_C2X, cy + s * IconGeom.HEART_C2Y, cx - ex, ey);
                hp.arcTo(new RectF(cx - lx - lr, ly - lr, cx - lx + lr, ly + lr), 180f, sweep); // left lobe, clockwise over the top to the cusp
                hp.arcTo(new RectF(cx + lx - lr, ly - lr, cx + lx + lr, ly + lr), 360f - sweep, sweep); // right lobe from the cusp to its widest point
                hp.cubicTo(cx + s * IconGeom.HEART_C2X, cy + s * IconGeom.HEART_C2Y, cx + s * IconGeom.HEART_C1X, cy + s * IconGeom.HEART_C1Y, cx, cy + s * IconGeom.HEART_TIP);
                hp.close();
                if ("heart_on".equals(kind)) p.setStyle(Paint.Style.FILL_AND_STROKE);
                c.drawPath(hp, p);
                p.setStyle(Paint.Style.STROKE);
            } else if ("chevron".equals(kind)) {
                c.drawLine(cx - s * 0.55f, cy - s * 0.25f, cx, cy + s * 0.3f, p);
                c.drawLine(cx, cy + s * 0.3f, cx + s * 0.55f, cy - s * 0.25f, p);
            } else if ("history".equals(kind)) {
                c.drawCircle(cx, cy, s * 0.6f, p);
                c.drawLine(cx, cy, cx, cy - s * 0.35f, p);
                c.drawLine(cx, cy, cx + s * 0.28f, cy + s * 0.18f, p);
            } else if ("close".equals(kind)) {
                c.drawLine(cx - s * 0.45f, cy - s * 0.45f, cx + s * 0.45f, cy + s * 0.45f, p);
                c.drawLine(cx - s * 0.45f, cy + s * 0.45f, cx + s * 0.45f, cy - s * 0.45f, p);
            } else if ("user".equals(kind)) {
                cy += s * 0.085f; // centre the ink vertically
                c.drawCircle(cx, cy - s * 0.35f, s * 0.38f, p);
                android.graphics.RectF arc = new android.graphics.RectF(cx - s * 0.75f, cy + s * 0.15f, cx + s * 0.75f, cy + s * 1.4f);
                c.drawArc(arc, 200, 140, false, p);
            } else if ("grid".equals(kind)) {
                float g = s * 0.42f, gap = s * 0.16f;
                for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) {
                    float x0 = cx - g - gap / 2 + i * (g + gap), y0 = cy - g - gap / 2 + j * (g + gap);
                    c.drawRoundRect(new RectF(x0, y0, x0 + g, y0 + g), s * 0.06f, s * 0.06f, p);
                }
            } else if ("list".equals(kind)) {
                for (int i = -1; i <= 1; i++) c.drawLine(cx - s * 0.6f, cy + i * s * 0.45f, cx + s * 0.6f, cy + i * s * 0.45f, p);
            } else if ("dots".equals(kind)) { // ⋮: three filled dots stacked, as Spotify Android draws its menu button (about 20 dp tall in a 48 dp view)
                Paint.Style old = p.getStyle(); p.setStyle(Paint.Style.FILL);
                for (int i = -1; i <= 1; i++) c.drawCircle(cx, cy + i * s * 0.36f, s * 0.085f, p);
                p.setStyle(old);
            } else if ("back".equals(kind)) {
                c.drawLine(cx - s * 0.55f, cy, cx + s * 0.55f, cy, p);
                c.drawLine(cx - s * 0.55f, cy, cx - s * 0.1f, cy - s * 0.45f, p);
                c.drawLine(cx - s * 0.55f, cy, cx - s * 0.1f, cy + s * 0.45f, p);
            } else { // refresh: open circle with an arrow head
                cx -= s * 0.025f; cy += s * 0.025f; // the head sticks out right and up: centre the ink
                android.graphics.RectF r = new android.graphics.RectF(cx - s * 0.5f, cy - s * 0.5f, cx + s * 0.5f, cy + s * 0.5f);
                c.drawArc(r, -60, 300, false, p);
                float ax = cx + s * 0.25f, ay = cy - s * 0.43f;
                c.drawLine(ax, ay, ax + s * 0.3f, ay - s * 0.12f, p);
                c.drawLine(ax, ay, ax + s * 0.12f, ay + s * 0.28f, p);
            }
        }
    }

    static final class NavIcon extends View {
        private final String kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean active;
        private int color;
        NavIcon(Context c, String kind) { super(c); this.kind = kind; }
        void setColor(int c) { color = c; active = true; invalidate(); }
        void setActive(boolean a) { active = a; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()), ox = (getWidth() - s) / 2f, oy = (getHeight() - s) / 2f;
            c.save(); c.translate(ox, oy);
            p.setColor(color != 0 ? color : active ? TEXT : NAV_INACTIVE);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setPathEffect(new android.graphics.CornerPathEffect(s * 0.08f));
            if (TAB_HOME.equals(kind)) {
                // house with a door; filled when the tab is active
                Path house = new Path();
                house.moveTo(s * 0.5f, s * 0.1f); house.lineTo(s * 0.9f, s * 0.44f); house.lineTo(s * 0.9f, s * 0.9f);
                house.lineTo(s * 0.1f, s * 0.9f); house.lineTo(s * 0.1f, s * 0.44f); house.close();
                p.setStrokeWidth(s * ICON_STROKE);
                p.setStyle(active ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
                c.drawPath(house, p);
                p.setPathEffect(null);
                p.setStyle(Paint.Style.FILL);
                p.setColor(active ? BG : p.getColor());
                if (active) c.drawRoundRect(new RectF(s * 0.4f, s * 0.6f, s * 0.6f, s * 0.92f), s * 0.04f, s * 0.04f, p);
                else { p.setStyle(Paint.Style.STROKE); c.drawLine(s * 0.5f, s * 0.66f, s * 0.5f, s * 0.88f, p); }
            } else if (TAB_SEARCH.equals(kind)) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(s * ICON_STROKE); // the active state is the colour and the filled shape, not a heavier line
                c.drawCircle(s * 0.44f, s * 0.44f, s * 0.3f, p);
                c.drawLine(s * 0.66f, s * 0.66f, s * 0.9f, s * 0.9f, p);
            } else if (TAB_CREATE.equals(kind)) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(s * ICON_STROKE);
                c.drawLine(s * 0.5f, s * 0.1f, s * 0.5f, s * 0.9f, p);
                c.drawLine(s * 0.1f, s * 0.5f, s * 0.9f, s * 0.5f, p);
            } else {
                // library: two standing books and one leaning, on a shelf line
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(s * ICON_STROKE);
                c.drawLine(s * 0.16f, s * 0.14f, s * 0.16f, s * 0.86f, p);
                c.drawLine(s * 0.38f, s * 0.14f, s * 0.38f, s * 0.86f, p);
                c.drawLine(s * 0.6f, s * 0.18f, s * 0.86f, s * 0.84f, p);
            }
            c.restore();
        }
    }

    static final class NextIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float glyph = IconGeom.SKIP_BOX_DP / (float) PlayerMetrics.CELL_DP; // share of the view the glyph box spans
        void setGlyph(float g) { glyph = g; invalidate(); }
        NextIcon(Context c) { super(c); p.setColor(TEXT); p.setStyle(Paint.Style.FILL); }
        @Override protected void onDraw(Canvas c) {
            float S = Math.min(getWidth(), getHeight()) * glyph, x = (getWidth() - S * IconGeom.SKIP_W) / 2f, y = (getHeight() - S * IconGeom.SKIP_H) / 2f;
            p.setPathEffect(new android.graphics.CornerPathEffect(S * IconGeom.SKIP_CORNER)); // rounded triangle corners
            Path t = new Path();
            t.moveTo(x, y); t.lineTo(x + S * IconGeom.SKIP_TRI_W, y + S * IconGeom.SKIP_H / 2f); t.lineTo(x, y + S * IconGeom.SKIP_H); t.close();
            c.drawPath(t, p);
            p.setPathEffect(null);
            float bx = x + S * (IconGeom.SKIP_TRI_W + IconGeom.SKIP_GAP), bw = S * IconGeom.SKIP_BAR;
            c.drawRoundRect(new RectF(bx, y, bx + bw, y + S * IconGeom.SKIP_H), bw / 2f, bw / 2f, p); // round-ended bar
        }
    }

    static final class PlayIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean playing;
        private float k = 1f; // glyph size factor: the bare mini button draws a 64 dp-disc glyph in its 48 dp view
        PlayIcon(Context c) { super(c); p.setColor(TEXT); }
        void setIconColor(int color) { p.setColor(color); invalidate(); }
        void setGlyphFactor(float f) { k = f; invalidate(); }
        void setPlaying(boolean b) { if (b != playing) { playing = b; invalidate(); } }
        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()) * 0.5f * k, cx = getWidth() / 2f, cy = getHeight() / 2f;
            if (playing) {
                float bw = s * IconGeom.PAUSE_BAR, bh = s * IconGeom.PAUSE_H, g = s * IconGeom.PAUSE_GAP;
                c.drawRoundRect(new RectF(cx - g / 2f - bw, cy - bh / 2f, cx - g / 2f, cy + bh / 2f), bw / 2f, bw / 2f, p);
                c.drawRoundRect(new RectF(cx + g / 2f, cy - bh / 2f, cx + g / 2f + bw, cy + bh / 2f), bw / 2f, bw / 2f, p);
            } else { // rounded triangle, its box shifted right so it looks centred in the disc
                float x0 = cx - s * IconGeom.PLAY_W / 2f + s * IconGeom.PLAY_SHIFT, hh = s * IconGeom.PLAY_H / 2f;
                p.setPathEffect(new android.graphics.CornerPathEffect(s * IconGeom.PLAY_CORNER));
                Path t = new Path();
                t.moveTo(x0, cy - hh); t.lineTo(x0 + s * IconGeom.PLAY_W, cy); t.lineTo(x0, cy + hh); t.close();
                c.drawPath(t, p);
                p.setPathEffect(null);
            }
        }
    }
}
