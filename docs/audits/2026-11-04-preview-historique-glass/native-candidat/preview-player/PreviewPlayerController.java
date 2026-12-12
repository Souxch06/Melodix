package com.melodix.music;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.Bitmap;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.MotionEvent;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.webkit.WebView;
import android.webkit.ValueCallback;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.lang.ref.WeakReference;
import java.util.Locale;

/** Preview-only display controller. No network access and no persistent data. */
public final class PreviewPlayerController implements Choreographer.FrameCallback, Runnable, SeekBar.OnSeekBarChangeListener, View.OnTouchListener {
    private static final int MINI = 0x7f09024d, FULL = 0x7f09023d;
    private static final int ELAPSED = 0x7f09024a, DURATION = 0x7f09024b;
    private static final int MINI_BUTTON = 0x7f090238, FULL_BUTTON = 0x7f09023e;
    private static final int PAUSE_ICON = 0x7f080121, PLAY_ICON = 0x7f080122;
    private static final long CORRECTION_MS = 4000;
    private static final long RECONCILE_MS = 8000;
    // Observation time is a transport-age heuristic, not a Spotify timestamp.
    private static final long MAX_OBSERVATION_AGE_MS = 3000, MAX_DEVIATION_MS = 5000;
    private final WeakReference<Activity> activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean valid, moving, frameScheduled, haveReal, realPlaying, shownPlaying, pending;
    private boolean pendingTarget;
    private long lastConfirmedStateAt = -1, foregroundSince = -1;
    private WeakReference<WebView> seekWeb = new WeakReference<WebView>(null);
    private boolean dragging, seekPending;
    private long seekTarget, seekAt, seekSerial, seekFallbackAt, seekFallbackPosition;
    // Last eight gestures, in memory only. Times use Android's monotonic clock.
    // The baseline is a UI observation, not audio and not a Spotify ack.
    private final long[] seekDiagSeq = new long[8], seekDiagRelease = new long[8], seekDiagSubmit = new long[8],
        seekDiagCallback = new long[8], seekDiagDifferent = new long[8], seekDiagConfirm = new long[8],
        seekDiagAge = new long[8], seekDiagBaseline = new long[8];
    private final String[] seekDiagResult = new String[8], seekDiagOutcome = new String[8];
    private int seekDiagIndex = -1, seekDiagCount;
    private long seekDiagSequence, independentObservationAt = -1, independentObservation = -1;
    private void seekDiagFinish(String outcome) {
        if (seekDiagIndex >= 0 && seekDiagRelease[seekDiagIndex] >= 0 && seekDiagConfirm[seekDiagIndex] < 0)
            seekDiagOutcome[seekDiagIndex] = outcome;
    }
    public void attachSeek(WebView web) {
        seekWeb = new WeakReference<WebView>(web);
        Activity a = activity.get(); View v = a == null ? null : a.findViewById(FULL);
        if (v instanceof SeekBar) {
            ((SeekBar) v).setOnSeekBarChangeListener(this);
            v.setOnTouchListener(this);
        }
    }
    @Override public boolean onTouch(View v, MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL && dragging) { dragging = false; renderProgress(); }
        return false; // SeekBar retains native tap, drag and out-of-bounds release handling.
    }
    private void cancelSeek() {
        if (seekPending) seekDiagFinish("annulé (identité changée ou invalide)");
        dragging = false; seekPending = false; seekSerial++;
    }
    @Override public void onStartTrackingTouch(SeekBar bar) {
        if (!restored && valid && tupleIdentity && duration > 0) {
            long t = now(); long shown = (long) positionUnderlying(t);
            if (seekPending) {
                seekDiagFinish("remplacé par un nouveau geste");
                seekPending = false; seekSerial++;
                base = Math.max(0, Math.min(duration, seekFallbackPosition + (playbackState.equals("playing") ? Math.max(0, t - seekFallbackAt) : 0)));
                anchor = t; correction = 0;
            }
            dragging = true; seekTarget = shown;
        }
    }
    @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
        if (!fromUser || !dragging || !valid) return;
        seekTarget = Math.max(0, Math.min(duration, Math.round(duration * Math.max(0, Math.min(1000, progress)) / 1000.0)));
        renderProgress();
    }
    @Override public void onStopTrackingTouch(SeekBar bar) {
        if (!dragging) { renderProgress(); return; }
        dragging = false;
        if (!valid || !tupleIdentity) { renderProgress(); return; }
        long t = now();
        seekDiagIndex = (seekDiagIndex + 1) % seekDiagSeq.length;
        if (seekDiagCount < seekDiagSeq.length) seekDiagCount++;
        final int diag = seekDiagIndex; final long diagId = ++seekDiagSequence;
        seekDiagSeq[diag] = diagId; seekDiagRelease[diag] = t;
        seekDiagSubmit[diag] = seekDiagCallback[diag] = seekDiagDifferent[diag] = seekDiagConfirm[diag] = -1;
        seekDiagAge[diag] = independentObservationAt < 0 ? -1 : Math.max(0, t - independentObservationAt);
        seekDiagBaseline[diag] = independentObservation;
        seekDiagResult[diag] = "en attente"; seekDiagOutcome[diag] = "en attente";
        seekFallbackPosition = (long) positionUnderlying(t); seekFallbackAt = t;
        seekAt = t; seekPending = true; final long id = ++seekSerial;
        base = seekTarget; anchor = t; correction = 0;
        moving = playbackState.equals("playing");
        renderProgress(); scheduleFrame();
        WebView w = seekWeb.get();
        if (w != null) {
            String js = "window.__sfPreviewSeek&&window.__sfPreviewSeek(" + seekTarget + "," +
                JSONObject.quote(identityTitle) + "," + JSONObject.quote(identityArtist) + "," + duration + "," + JSONObject.quote(track) + ");";
            seekDiagSubmit[diag] = now();
            w.evaluateJavascript(js, new ValueCallback<String>() {
                public void onReceiveValue(String result) {
                    if (seekDiagSeq[diag] != diagId) return;
                    seekDiagCallback[diag] = now();
                    seekDiagResult[diag] = "true".equals(result) ? "action invoquée" :
                        ("false".equals(result) ? "action refusée" : "résultat indisponible");
                }
            });
        } else seekDiagResult[diag] = "WebView indisponible";
        handler.postDelayed(new Runnable() { public void run() {
            if (!seekPending || id != seekSerial) return;
            long at = now(); seekPending = false;
            seekDiagFinish("non confirmée après 5 s");
            base = Math.max(0, Math.min(duration, seekFallbackPosition + (playbackState.equals("playing") ? Math.max(0, at - seekFallbackAt) : 0)));
            anchor = at; correction = 0; moving = playbackState.equals("playing") && tupleIdentity;
            renderProgress(); scheduleFrame();
            Activity a = activity.get(); if (a != null) Toast.makeText(a, "Réessayer", Toast.LENGTH_SHORT).show();
        }}, 5000);
    }
    private long serial, anchor, duration;
    private long cachedElapsed = -1, cachedDuration = -1, cachedRemaining = -1;
    private String elapsedText = "—", durationText = "—", remainingText = "Temps restant : —";
    private double base, correction;
    private String track = "";
    private String progressSource = "none";
    // Private, process-local metadata used solely to avoid retaining a clock
    // when the legacy player feed reports a different visible title.
    private boolean tupleIdentity, traceScheduled;
    private String identityTitle = "", identityArtist = "", playbackState = "unknown";
    // User report (1022324): the legacy feed lists every artist ("A, B"), the tuple only "A"; show the full list.
    private String fullArtist = "";
    private long identityDuration = -1, measurementAt = -1, measurementPosition = -1;
    private final String[] trace = new String[120];
    private int traceCount, traceIndex;
    private long traceStart = -1;
    private final String[] returnEvents = new String[20], returnSeconds = new String[10];
    private int returnEventIndex, returnEventCount, returnSecondCount;
    private long absenceAt = -1, absenceDuration = -1, returnAt = -1;
    private boolean interrupted, resyncing;
    // Static: an activity recreated while in the background still gets the last reading.
    private static long bgPos = -1, bgAt = -1; private static boolean bgPlaying; private static String bgJson;
    private double frozenPosition;
    private long divergentSince = -1, divergentLastAt = -1;
    private int divergentCount, divergentSign;
    private String divergentSource = "none";
    // In-process only: rotation can recreate the Activity, process death cannot.
    private static boolean savedValid, savedMoving, savedIdentity, savedInterrupted;
    private static double savedBase, savedCorrection, savedFrozenPosition;
    private static long savedAnchor, savedDuration, savedMeasurementAt, savedMeasurementPosition, savedAbsenceAt = -1;
    private static String savedTitle = "", savedArtist = "", savedTrack = "", savedState = "unknown";
    private void recordReturn(String message) {
        double shown = position(now());
        returnEvents[returnEventIndex] = "t=" + now() + " ms " + message +
            " ; affiché=" + (Double.isNaN(shown) ? "-:--" : clock((long) shown)) + " ; état natif=" + playbackState;
        returnEventIndex = (returnEventIndex + 1) % returnEvents.length;
        if (returnEventCount < returnEvents.length) returnEventCount++;
    }
    // Cosmetic only: animate the clipped fill, never the position or track.
    private boolean foreground, glowSampleValid;
    private final ObjectAnimator[] glow = new ObjectAnimator[2];
    private final Drawable[] glowFill = new Drawable[2];
    // Diagnostic measurements contain only monotonic time differences.
    private long tapAt = -1, commandAt = -1, stateAt = -1, optimisticAt = -1, uiAt = -1;
    private final long[] intervals = new long[60];
    private int intervalCount, intervalIndex;
    private int operation; // 1 play/pause, 2 previous, 3 next
    private String trackBefore = "";
    // Durations only; process-local, no Spotify identifiers in the report.
    private static long firstCreateAt = -1, processStartAt = -1, firstHomeFrameMs = -1, processHomeFrameMs = -1;
    // Only a small allowlist; no token, title, playlist ID or URL is retained.
    private String loadStage = "—", stageAtRows = "—";
    private boolean staleWaitingObserved, likedCollection;
    public void loadState(String state) {
        if (state == null || !state.matches("(waiting-bridge|waiting-token|pending|failed|no-data|data|timeout|unavailable):(token|no-token|unknown)")) return;
        if (rowsAt >= 0) {
            if (state.startsWith("waiting-bridge")) staleWaitingObserved = true;
            loadStage = "data:unknown"; return;
        }
        loadStage = state;
    }
    private boolean measureHomeFrame, measurePlaylistFrame;
    private long playlistStart = -1, playlistFrameMs = -1, previousPlaylistFrameMs = -1;
    private long bridgeAt = -1, navigationAt = -1, pageReadyAt = -1, receivedAt = -1, rowsAt = -1, frameAt = -1;
    private String likedObservation = "non observée";
    public void phase(String event) {
        if (playlistStart < 0 || event == null) return;
        long t = now();
        if (event.equals("rows-received") && receivedAt < 0) receivedAt = t;
        else if (event.equals("liked-route-other")) likedObservation = "page différente";
        else if (event.equals("liked-dom-empty")) likedObservation = "page likés vue, aucune ligne DOM observée";
        else if (event.equals("liked-dom-rows")) likedObservation = "page likés vue, lignes DOM présentes";
        else if (event.equals("bridge-ready") && bridgeAt < 0) bridgeAt = t;
        else if (event.equals("navigation") && navigationAt < 0) navigationAt = t;
        else if (event.startsWith("page-ready|") && navigationAt >= 0 && pageReadyAt < 0 &&
                 playlistKey(event.substring("page-ready|".length())).equals(pendingPlaylist)) pageReadyAt = t;
    }
    private String pendingPlaylist = "";
    private int firstTracks = -1, shownTracks = -1;
    public void activityCreated() {
        try { Activity ca = activity.get(); if (ca != null) crashCatcher(ca); } catch (Throwable e) { }
        if (firstCreateAt >= 0) return;
        firstCreateAt = now();
        // Public API starting in Android 12. On older versions, explicitly
        // report unavailable instead of using hidden APIs or guessing.
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            try {
                long start = android.os.Process.getStartElapsedRealtime();
                if (start >= 0 && start <= firstCreateAt) processStartAt = start;
            } catch (LinkageError ignored) { } catch (RuntimeException ignored) { }
        }
    }
    /** Reflection: GlassScreenStyler is added by a later patch; absent, nothing happens. */
    private void callStyler(String name) {
        Activity a = activity.get(); if (a == null) return;
        try { Class.forName("com.melodix.music.GlassScreenStyler").getMethod(name, Activity.class).invoke(null, a); }
        catch (Throwable ignored) { }
    }
    private boolean cacheLoading, restored, liveObserved, lastCachedHadArtwork;
    // User report (2026-11-26): after a relaunch the track came back ~12 s before where it was closed. Spotify's
    // page resumes from the point its server last stored; the saved record holds where the app really stopped.
    private long resumeTarget; // 0: nothing to resume
    // Armed when the first live reading is accepted: the restored point (not moving) if it is the same track.
    private void armResume(String title, String artist) {
        if (restored) resumeTarget = title.equals(identityTitle) && artist.startsWith(identityArtist) ? Math.round(positionUnderlying(now())) : 0;
    }
    // Once per launch, first live reading of the restored track only, paused only (never moves a playing track).
    // Same arguments as saveLastTrack, which it follows.
    private void resumeWhereLeft(JSONObject o, String title, String artist, String state, long pos, long dur) {
        long target = resumeTarget, gap = target - pos;
        resumeTarget = 0;
        if (target <= 0 || !state.equals("paused") || target > dur || gap < 2000 || gap > 60000 ||
            !valid || !tupleIdentity || dragging || seekPending) return;
        // The same path as a released drag of the bar: Spotify's own seek, confirmed or rolled back after 5 s.
        seekTarget = target; dragging = true; onStopTrackingTouch(null);
    }
    private long cacheStart = -1, cacheReadMs = -1, lastCacheWrite = -1;
    private String lastCachedIdentity = "", lastCachedState = "";
    private String cacheOutcome = "non chargé";
    private String pendingLiveKey = ""; private long pendingLiveAt;
    // Invoked once, immediately after the real native layout has been inflated.
    public void layoutReady() {
        final Activity a = activity.get(); if (a == null) return;
        cacheLoading = true; cacheStart = now();
        // User report (1022327): the track appeared late at launch. Start its read first, then draw Home.
        PreviewLastTrackStore.load(a, new PreviewLastTrackStore.Callback() {
            public void loaded(PreviewLastTrackStore.Record r, Bitmap image, String status) {
                cacheLoading = false; cacheOutcome = "lecture : " + status;
                Activity current = activity.get();
                if (current == null || current.isFinishing() || liveObserved || r == null) {
                    if (liveObserved) cacheOutcome += " ; remplacé par observation Spotify";
                    else if (current == null || current.isFinishing()) cacheOutcome += " ; activité indisponible";
                    cacheReadMs = Math.max(0, now() - cacheStart); return;
                }
                restored = true; valid = tupleIdentity = true; moving = interrupted = false;
                haveReal = realPlaying = shownPlaying = false; playbackState = "unknown";
                identityTitle = r.title; identityArtist = r.artist; identityDuration = duration = r.duration;
                base = r.position; anchor = now(); correction = 0; track = "";
                measurementAt = measurementPosition = -1; lastConfirmedStateAt = -1;
                text(current, 0x7f090236, r.title); text(current, 0x7f09023b, r.title);
                // User report (1022328): the "last known" label flickered off at launch; show the track as is.
                String label = r.artist;
                text(current, 0x7f090237, label); text(current, 0x7f09023c, label);
                if (image != null) {
                    View mini = current.findViewById(0x7f090244), full = current.findViewById(0x7f090245);
                    if (mini instanceof ImageView) ((ImageView) mini).setImageBitmap(image);
                    if (full instanceof ImageView) ((ImageView) full).setImageBitmap(image);
                } else try { restoreCover(current, r.title + "\n" + r.artist); } catch (Throwable e) { }
                haveReal = true; renderProgress(); renderButtons(); syncGlow();
                // The splash is a higher-elevation sibling of nativeRoot. Do
                // not call showNativeUi(), which marks the session ready and
                // starts WebView work. Never make a hidden login root visible.
                View root = current.findViewById(0x7f09022f), splash = current.findViewById(0x7f0901c6);
                if (root != null && root.getVisibility() == View.VISIBLE && splash != null) {
                    splash.setVisibility(View.GONE);
                    cacheOutcome += " ; vues appliquées ; écran de chargement masqué";
                } else cacheOutcome += " ; vues appliquées ; interface non visible ou indisponible";
                cacheReadMs = Math.max(0, now() - cacheStart);
            }
        });
        // Home from the local copy at once (user request after 1022320); live Spotify data replaces it.
        callStyler("restoreHome");
    }
    // Player cover (user report 1022332): keep the image shown, cached one included, until the new one loads.
    public static void cover(ImageView v, String url, int size) {
        if (v == null || url == null || url.isEmpty()) return;
        if (v.getDrawable() == null || url.contains("/liked-songs/") || !url.startsWith("https://")) { NativeImageLoader.load(v, url, size); return; }
        try { com.squareup.picasso.Picasso.get().load(url).noPlaceholder().resize(size, size).centerCrop().into(v); }
        catch (RuntimeException e) { NativeImageLoader.load(v, url, size); }
    }
    // User report (1022354): crash at launch with no system details. Keep the last crash's stack
    // (exception class names and code frames only, never messages: they may carry page data) and
    // copy it to the clipboard on the next launch so the user can paste it.
    private static boolean crashHooked;
    static void crashCatcher(Activity a) {
        final android.content.SharedPreferences p = a.getSharedPreferences("preview_crash", Context.MODE_PRIVATE);
        String last = p.getString("t", null);
        if (last != null) {
            p.edit().remove("t").commit();
            ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Melodix crash", last));
            Toast.makeText(a, "Erreur du dernier crash copiée : colle-la à Claude", Toast.LENGTH_LONG).show();
        }
        if (crashHooked) return;
        crashHooked = true;
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() { public void uncaughtException(Thread t, Throwable e) {
            try { p.edit().putString("t", crashTrace(e)).commit(); } catch (Throwable ignored) { }
            if (prev != null) prev.uncaughtException(t, e);
        }});
    }
    static String crashTrace(Throwable e) {
        StringBuilder b = new StringBuilder("Melodix crash");
        for (int d = 0; e != null && d < 5; e = e.getCause(), d++) {
            b.append(d == 0 ? "\n" : "\nCause : ").append(e.getClass().getName());
            StackTraceElement[] f = e.getStackTrace();
            for (int i = 0; i < f.length && i < 25; i++) b.append("\n  at ").append(f[i].getClassName()).append('.').append(f[i].getMethodName()).append(':').append(f[i].getLineNumber());
        }
        return b.toString();
    }
    // Incomplete, legacy and unknown snapshots must not erase a restored record.
    public boolean acceptPlayerPayload(String json) {
        if (!cacheLoading && !restored) return true;
        if (!foreground) return false;
        try {
            JSONObject o = new JSONObject(json);
            String title = o.optString("track", ""), artist = o.optString("artist", ""), state = o.optString("previewPlaybackState", "unknown");
            long pos = o.optLong("previewPositionMs", -1), dur = o.optLong("previewDurationMs", -1);
            long age = System.currentTimeMillis() - o.optLong("previewObservedAtMs", -1);
            if (!o.optBoolean("previewProgressValid", false) || !realMetadata(title) || !realMetadata(artist) ||
                dur <= 0 || pos < 0 || pos > dur || age < 0 || age >= MAX_OBSERVATION_AGE_MS ||
                (!state.equals("playing") && !state.equals("paused"))) return false;
            // User report (1022328): at launch Spotify's page first shows a stale title, then the real one.
            // A title other than the restored one must hold 1.5 s before it replaces it.
            armResume(title, artist);
            if (restored && !(title.equals(identityTitle) && artist.startsWith(identityArtist))) {
                String key = title + "\n" + artist;
                if (!key.equals(pendingLiveKey)) { pendingLiveKey = key; pendingLiveAt = now(); return false; }
                if (now() - pendingLiveAt < 1500) return false;
            }
            liveObserved = true;
            if (restored) {
                restored = false; valid = tupleIdentity = false; lastShownAt = -1;
                Activity a = activity.get(); View panel = a == null ? null : a.findViewById(0x7f09023a);
                View header = panel == null ? null : panel.findViewWithTag("previewPlayerDragHandle");
                if (header instanceof TextView) ((TextView) header).setText("LECTURE EN COURS");
            }
            return true;
        } catch (Exception ignored) { return false; }
    }
    private void saveLastTrack(JSONObject o, String title, String artist, String state, long pos, long dur) { saveLastTrack(o, title, artist, state, pos, dur, false); }
    // background: a fresh reading while the app is hidden (user report 1022319: launch showed the
    // track from before the app went to the background, then the right one a frame later).
    private void saveLastTrack(JSONObject o, String title, String artist, String state, long pos, long dur, boolean background) {
        Activity a = activity.get(); try { if (a != null) rememberCover(a, title + "\n" + artist, o.optString("cover", "")); } catch (Throwable e) { }
        // User report (1022352): crash at launch; the cover fetch must never take the app down.
        try { if (a != null && o.optString("cover", "").isEmpty()) fetchCover(a, title + "\n" + artist, o.optString("previewTrackUri", "")); } catch (Throwable e) { coverAsked = ""; }
        if (a == null || (!foreground && !background) || pending || seekPending || restored) return;
        long wall = o.optLong("previewObservedAtMs", -1), t = now();
        String identity = title + "\n" + artist + "\n" + dur;
        PreviewLastTrackStore.Record r = new PreviewLastTrackStore.Record();
        r.title = title; r.artist = artist; r.state = state; r.position = pos; r.duration = dur; r.observed = wall;
        if (!PreviewLastTrackStore.valid(r, System.currentTimeMillis())) return;
        Bitmap bitmap = null; View view = a.findViewById(0x7f090244);
        // In the background the cover on screen may still be the previous track's: save no artwork then.
        if (!background && !o.optString("cover", "").isEmpty() && view instanceof ImageView) {
            Drawable d = ((ImageView) view).getDrawable();
            if (d instanceof BitmapDrawable) bitmap = ((BitmapDrawable) d).getBitmap();
        }
        boolean sameIdentity = identity.equals(lastCachedIdentity);
        if (sameIdentity && state.equals(lastCachedState) && lastCacheWrite >= 0 && t - lastCacheWrite < 5000 &&
            (bitmap == null || lastCachedHadArtwork)) return;
        lastCachedHadArtwork = bitmap != null || (sameIdentity && lastCachedHadArtwork);
        lastCachedIdentity = identity; lastCachedState = state; lastCacheWrite = t;
        PreviewLastTrackStore.save(a, r, bitmap);
    }
    // User report (1022348): no cover at launch when the track changed in the background (no artwork saved then)
    // and the paused page sends none. Keep the cover address per track; it comes from Spotify's payload, not the screen.
    private static final String COVER_STORE = "preview_cover";
    void rememberCover(Activity a, String key, String url) {
        if (!url.startsWith("https://")) return;
        android.content.SharedPreferences p = a.getSharedPreferences(COVER_STORE, Context.MODE_PRIVATE);
        if (!url.equals(p.getString("u", null)) || !key.equals(p.getString("k", null))) p.edit().putString("k", key).putString("u", url).apply();
    }
    void restoreCover(Activity a, String key) { try { restoreCoverNow(a, key); } catch (Throwable e) { } }
    private void restoreCoverNow(Activity a, String key) {
        android.content.SharedPreferences p = a.getSharedPreferences(COVER_STORE, Context.MODE_PRIVATE);
        String u = p.getString("u", null); if (u == null || !key.equals(p.getString("k", null))) return;
        View mini = a.findViewById(0x7f090244), full = a.findViewById(0x7f090245);
        if (mini instanceof ImageView) cover((ImageView) mini, u, 192);
        if (full instanceof ImageView) cover((ImageView) full, u, 720);
    }
    // User report (1022349): the hidden page often has no cover image in the player bar (lazy image, never shown).
    // Ask Spotify's public oEmbed for the track's cover (track id only, no account data), once per track.
    private String coverAsked = "";
    void fetchCover(final Activity a, final String key, String uri) {
        if (key.equals(coverAsked)) return;
        coverAsked = key;
        if (key.equals(a.getSharedPreferences(COVER_STORE, Context.MODE_PRIVATE).getString("k", null))) { restoreCover(a, key); return; }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^spotify:track:([A-Za-z0-9]{22})$").matcher(uri == null ? "" : uri);
        if (m.find()) { oembed(a, key, "track/" + m.group(1)); return; }
        // User diagnostic (1022350: track_links=0, href_album=1): no track id in the bar; its album link gives the same cover.
        WebView w = seekWeb.get(); if (w == null) { coverAsked = ""; return; }
        try {
            w.evaluateJavascript("(function(){try{var a=document.querySelector('[data-testid=\"now-playing-widget\"] a[href*=\"/album/\"],[data-testid=\"now-playing-widget-v2\"] a[href*=\"/album/\"],[data-testid=\"now-playing-bar\"] a[href*=\"/album/\"]');var m=a&&String(a.getAttribute('href')).match(/\\/album\\/([A-Za-z0-9]{22})/);return m?m[1]:''}catch(e){return ''}})()",
                new ValueCallback<String>() { public void onReceiveValue(String v) { try {
                    String id = v == null ? "" : v.replace("\"", "");
                    if (id.matches("[A-Za-z0-9]{22}") && key.equals(coverAsked)) oembed(a, key, "album/" + id); else if (key.equals(coverAsked)) coverAsked = "";
                } catch (Throwable e) { coverAsked = ""; } }});
        } catch (Throwable e) { coverAsked = ""; }
    }
    private void oembed(final Activity a, final String key, final String path) {
        try { new Thread(new Runnable() { public void run() { try {
            final String url = oembedCover(path);
            if (url == null) return;
            handler.post(new Runnable() { public void run() { try {
                if (!key.equals(coverAsked) || a.isFinishing()) return;
                rememberCover(a, key, url); restoreCover(a, key);
            } catch (Throwable e) { } }});
        } catch (Throwable e) { } }}).start(); } catch (Throwable e) { }
    }
    static String oembedCover(String path) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL("https://open.spotify.com/oembed?url=https%3A%2F%2Fopen.spotify.com%2F" + path.replace("/", "%2F")).openConnection();
            c.setConnectTimeout(5000); c.setReadTimeout(5000);
            if (c.getResponseCode() != 200) return null;
            java.io.InputStream in = c.getInputStream(); byte[] buf = new byte[65536]; int n = 0, k;
            while (n < buf.length && (k = in.read(buf, n, buf.length - n)) > 0) n += k;
            return coverFromOembed(new String(buf, 0, n, "UTF-8"));
        } catch (Throwable e) { return null; } finally { try { if (c != null) c.disconnect(); } catch (Throwable e) { } }
    }
    static String coverFromOembed(String body) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"thumbnail_url\"\\s*:\\s*\"(https://[^\"\\\\]+)\"").matcher(body);
        if (!m.find()) return null;
        String u = m.group(1), host = u.substring(8).split("/", 2)[0].toLowerCase();
        return host.endsWith(".scdn.co") || host.endsWith(".spotifycdn.com") ? u : null;
    }
    public void clearLastTrack() {
        Activity a = activity.get(); if (a != null) { PreviewLastTrackStore.clear(a); a.getSharedPreferences(COVER_STORE, Context.MODE_PRIVATE).edit().remove("k").remove("u").apply(); }
        callStyler("forgetHome");
        restored = cacheLoading = false; liveObserved = true;
        savedValid = savedIdentity = false; valid = tupleIdentity = false; moving = false;
        haveReal = false; playbackState = "unknown";
    }
    public void playlistOpened(String uri) {
        if (playlistFrameMs >= 0) previousPlaylistFrameMs = playlistFrameMs;
        playlistStart = -1; playlistFrameMs = -1; pendingPlaylist = ""; measurePlaylistFrame = false; loadStage = "—";
        bridgeAt = navigationAt = pageReadyAt = receivedAt = rowsAt = frameAt = -1; firstTracks = shownTracks = -1; stageAtRows = "—"; likedObservation = "non observée"; staleWaitingObserved = false;
        // User report (1022377): reopening was as slow as the first open; the id can be a link, not spotify:playlist:<id>.
        String k = playlistKey(uri);
        likedCollection = "spotify:collection:tracks".equals(k);
        if (!k.isEmpty()) { pendingPlaylist = k; playlistStart = now(); }
    }
    // User-approved on-device copy of opened playlists: only the rows already shown
    // natively (no token, cookie or account field), app-private, 30 playlists max.
    private static final String PLAYLIST_STORE = "melodix_playlists";
    static String playlistKey(String uri) {
        if (uri != null && (uri.equals("spotify:collection:tracks") || uri.contains("/collection/tracks"))) return "spotify:collection:tracks";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:spotify:playlist:|/playlist/)([A-Za-z0-9]+)").matcher(uri == null ? "" : uri);
        return m.find() ? "spotify:playlist:" + m.group(1) : "";
    }
    public static String cachedRows(Context c, String uri, String fallback) {
        try {
            String k = playlistKey(uri); if (c == null || k.isEmpty()) return fallback;
            String s = c.getSharedPreferences(PLAYLIST_STORE, Context.MODE_PRIVATE).getString(k, null);
            if (s == null) return fallback;
            JSONArray a = new JSONArray(s); if (a.length() == 0) return fallback;
            JSONObject info = new JSONObject();
            info.put("title", "Copie enregistrée"); info.put("subtitle", "Actualisation des titres en cours…"); info.put("settingValue", "Info");
            a.put(info); return a.toString();
        } catch (Exception e) { return fallback; }
    }
    static JSONArray storableRows(JSONArray data) {
        JSONArray keep = new JSONArray();
        for (int i = 0; i < data.length(); i++) {
            JSONObject row = data.optJSONObject(i); if (row == null) continue;
            String uri = row.optString("uri", row.optString("id", ""));
            if (uri.isEmpty() && row.optString("title", "").matches("Copie enregistrée|Aperçu préchargé")) return new JSONArray();
            if (uri.matches("(?i)^spotify:(track|episode):[a-z0-9]+$") && keep.length() < 300) keep.put(row);
        }
        return keep;
    }
    // User reports (1022336-1022342: 48 then 26, or an empty list): right after opening a playlist, a shorter
    // reply that is the start of the shown list, or one with no track, never replaces the rows already kept.
    // shortcut: limited to 2 min after opening, so tracks removed elsewhere show on the next visit.
    public String keepRows(String screen, String context, String rows) {
        if ("home".equals(screen)) return keepHome(rows);
        return keepDetail(screen, context, rows);
    }
    private String keepDetail(String screen, String context, String rows) {
        try {
            Activity a = activity.get(); String k = playlistKey(context);
            if (a == null || !"detail".equals(screen) || k.isEmpty() || !k.equals(pendingPlaylist) || playlistStart < 0 || now() - playlistStart > 120000) return rows;
            String s = a.getSharedPreferences(PLAYLIST_STORE, Context.MODE_PRIVATE).getString(k, null);
            if (s == null) return rows;
            JSONArray kept = new JSONArray(s), in = storableRows(new JSONArray(rows));
            if (in.length() >= kept.length()) return rows;
            for (int i = 0; i < in.length(); i++) {
                JSONObject x = in.optJSONObject(i), y = kept.optJSONObject(i);
                if (x == null || y == null || !x.optString("uri", x.optString("id", "")).equals(y.optString("uri", y.optString("id", "")))) return rows;
            }
            return kept.toString();
        } catch (Exception e) { return rows; }
    }
    // User video (1022347): at launch a partial Home (shelves missing) showed for ~1 s, then the full one.
    // shortcut: only 15 s after the first Home; later a Home with fewer shelves is shown as is.
    private String bridgeState = "non relevé (rouvrir le diagnostic)";
    private String homeRows; private long homeAt = -1;
    String keepHome(String rows) {
        long t = now(); if (homeAt < 0) homeAt = t;
        try { if (homeRows != null && t - homeAt < 15000 && shelves(rows) < shelves(homeRows)) return homeRows; } catch (Exception e) {}
        homeRows = rows; return rows;
    }
    static int shelves(String rows) throws Exception {
        JSONArray a = new JSONArray(rows); java.util.Set<String> s = new java.util.HashSet<String>();
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && o.has("section")) s.add(o.optString("section", "")); }
        return s.size();
    }
    private void storeRows(String context, JSONArray data) {
        Activity a = activity.get(); String k = playlistKey(context);
        if (a == null || k.isEmpty()) return;
        JSONArray keep = storableRows(data); if (keep.length() == 0) return;
        try {
            android.content.SharedPreferences p = a.getSharedPreferences(PLAYLIST_STORE, Context.MODE_PRIVATE);
            android.content.SharedPreferences.Editor e = p.edit().putString(k, keep.toString()).putLong(k + "#t", System.currentTimeMillis());
            java.util.List<String> keys = new java.util.ArrayList<String>();
            for (String key : p.getAll().keySet()) if (!key.endsWith("#t") && !key.equals(k)) keys.add(key);
            while (keys.size() >= 30) {
                String old = keys.get(0);
                for (String key : keys) if (p.getLong(key + "#t", 0) < p.getLong(old + "#t", 0)) old = key;
                keys.remove(old); e.remove(old).remove(old + "#t");
            }
            e.apply();
        } catch (RuntimeException ignored) { }
    }
    // User request (1022379): show which playlist row is playing (Spotify green), restored when it changes.
    // shortcut: matched by exact title text, so two rows with the same title both light up; fine until rows carry ids.
    static final int PLAYING_COLOR = 0xff1ed760;
    private final java.util.List<WeakReference<TextView>> lit = new java.util.ArrayList<WeakReference<TextView>>();
    private final java.util.List<Integer> litColors = new java.util.ArrayList<Integer>();
    private String litTitle = null; private boolean onDetail;
    void highlightPlaying(boolean force) {
        String t = onDetail ? identityTitle : "";
        if (!force && t.equals(litTitle)) return;
        litTitle = t;
        for (int i = 0; i < lit.size(); i++) { TextView v = lit.get(i).get(); if (v != null && v.getCurrentTextColor() == PLAYING_COLOR) v.setTextColor(litColors.get(i)); }
        lit.clear(); litColors.clear();
        Activity a = activity.get(); if (a == null || t.isEmpty()) return;
        View root = a.findViewById(0x7f09022f); if (root != null) light(root, t);
    }
    private void light(View v, String t) {
        int id = v.getId();
        if (id == 0x7f09023a || id == 0x7f090236 || id == 0x7f09023b) return; // player panel and player titles
        if (v instanceof TextView) {
            TextView tv = (TextView) v;
            if (t.equals(String.valueOf(tv.getText())) && tv.getCurrentTextColor() != PLAYING_COLOR) { lit.add(new WeakReference<TextView>(tv)); litColors.add(tv.getCurrentTextColor()); tv.setTextColor(PLAYING_COLOR); }
        } else if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) light(g.getChildAt(i), t);
        }
    }
    public void rowsPainted(String screen, String context, String rows) {
        if ("detail".equals(screen)) try { JSONArray ra = new JSONArray(rows); for (int i = 0; i < ra.length(); i++) { JSONObject o = ra.optJSONObject(i);
            if (o != null && o.optString("uri", o.optString("id", "")).startsWith("spotify:track:")) { StringBuilder b = new StringBuilder(); java.util.Iterator<String> it = o.keys();
                while (it.hasNext()) b.append(b.length() == 0 ? "" : ",").append(it.next()); rowKeys = b.toString(); break; } } } catch (Exception ignored) { }
        live = new WeakReference<PreviewPlayerController>(this);
        if ("detail".equals(screen)) detailKey = playlistKey(context);
        try { if (storableRows(new JSONArray(rows)).length() > 0) shownRows = rows; } catch (Exception ignored) { }
        onDetail = "detail".equals(screen); try { highlightPlaying(true); } catch (RuntimeException ignored) { }
        // User screenshot (1022390): no ⋮ appeared; the painted rows may not carry the tracks, so fall back to the
        // playlist's kept copy (same fields: title, subtitle, uri, image).
        String menuRows = rows;
        try { if (storableRows(new JSONArray(rows)).length() == 0) { Activity ma = activity.get(); String kept = ma == null ? null : ma.getSharedPreferences(PLAYLIST_STORE, Context.MODE_PRIVATE).getString(playlistKey(context), null); if (kept != null) menuRows = kept; } } catch (Exception ignored) { }
        final String rowsForMenu = menuRows;
        // User report (1022393): the header jumped; it is rebuilt on each redraw and the buttons/⋮ came one frame
        // later (posted). Add them in the same pass so the frame never shows the header without them.
        if (onDetail && !playlistKey(context).isEmpty()) { Activity pa = activity.get(); if (pa != null) try { PreviewPlayerControllerPlayAll.add(pa, rowsForMenu); } catch (RuntimeException ignored) { } }
        else if (onDetail && context != null && (context.contains(":artist:") || context.contains("/artist/"))) { Activity pa = activity.get(); if (pa != null) try { PreviewPlayerControllerPlayAll.addFollow(pa); } catch (RuntimeException ignored) { } }
        if ("home".equals(screen) && firstCreateAt >= 0 && firstHomeFrameMs < 0) measureHomeFrame = true;
        if ("detail".equals(screen) && context != null) { try { storeRows(context, new JSONArray(rows)); } catch (Exception ignored) { } }
        if ("detail".equals(screen) && playlistStart >= 0 && pendingPlaylist.equals(playlistKey(context))) {
            try {
                JSONArray data = new JSONArray(rows);
                int tracks = storableRows(data).length(); if (tracks > 0) { shownTracks = tracks; if (firstTracks < 0) firstTracks = tracks; }
                for (int i = 0; i < data.length(); i++) {
                    JSONObject row = data.optJSONObject(i);
                    if (row != null && row.optString("uri", row.optString("id", "")).matches("(?i)^spotify:track:[a-z0-9]+$")) {
                        if (rowsAt < 0) { rowsAt = now(); stageAtRows = loadStage; }
                        loadStage = "data:unknown";
                        measurePlaylistFrame = true; break;
                    }
                }
            } catch (Exception ignored) { }
        }
        scheduleFrame();
    }

    public PreviewPlayerController(Activity a) {
        activity = new WeakReference<Activity>(a);
        if (savedValid && savedIdentity) {
            valid = savedValid; moving = savedMoving; tupleIdentity = savedIdentity;
            base = savedBase; correction = savedCorrection; anchor = savedAnchor; duration = savedDuration;
            measurementAt = savedMeasurementAt; measurementPosition = savedMeasurementPosition;
            identityTitle = savedTitle; identityArtist = savedArtist; identityDuration = savedDuration;
            track = savedTrack; playbackState = savedState; absenceAt = savedAbsenceAt;
            interrupted = savedInterrupted; frozenPosition = savedFrozenPosition;
            if (interrupted) { haveReal = true; realPlaying = shownPlaying = false; }
        }
    }
    private void saveInProcess() {
        savedValid = valid; savedMoving = moving; savedIdentity = tupleIdentity;
        savedInterrupted = interrupted; savedFrozenPosition = frozenPosition;
        savedBase = base; savedCorrection = correction; savedAnchor = anchor; savedDuration = duration;
        savedMeasurementAt = measurementAt; savedMeasurementPosition = measurementPosition;
        savedTitle = identityTitle; savedArtist = identityArtist; savedTrack = track; savedState = playbackState; savedAbsenceAt = absenceAt;
    }
    private long now() { return SystemClock.elapsedRealtime(); }
    private double position(long t) {
        return dragging && valid ? seekTarget : positionUnderlying(t);
    }
    private double positionUnderlying(long t) {
        if (!valid) return Double.NaN;
        if (interrupted && !resyncing) return frozenPosition;
        long elapsed = Math.max(0, t - anchor);
        long motion = moving ? elapsed : 0;
        // A large negative correction must not make the visible clock run
        // backwards while playing. Spread it over a sufficiently long period.
        double window = Math.max((double) CORRECTION_MS, correction > 0 ? correction * 4.0 : -correction * 1.25);
        double adjust = correction * Math.min(1.0, (double) elapsed / window);
        return Math.max(0, Math.min(duration, base + motion + adjust));
    }
    private static String clock(long ms) {
        long seconds = Math.max(0, ms / 1000), s = seconds % 60, m = (seconds / 60) % 60, h = seconds / 3600;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) : String.format(Locale.ROOT, "%d:%02d", m, s);
    }
    private static void setIfDifferent(Activity a, int id, String value) {
        View v = a.findViewById(id);
        if (v instanceof TextView && !((TextView) v).getText().toString().equals(value)) ((TextView) v).setText(value);
    }
    private static void keepText(Activity a, int id, String value) {
        View v = a.findViewById(id);
        if (v instanceof TextView && realMetadata(value) && ((TextView) v).getText().toString().trim().isEmpty()) ((TextView) v).setText(value);
    }
    private void text(Activity a, int id, String value) {
        View v = a.findViewById(id);
        if (v instanceof TextView && !value.contentEquals(((TextView) v).getText())) ((TextView) v).setText(value);
    }
    // Display only: a short gap in observations (e.g. right after a pause) keeps
    // the last shown time and bar for the same track instead of blanking them.
    static final long HOLD_DISPLAY_MS = 6000;
    private long lastShownAt = -1; // reset whenever the track identity changes
    static boolean sameArtists(String a, String b) {
        if (a.equals(b)) return true;
        String x = a.trim(), y = b.trim();
        return (y.startsWith(x) && y.substring(x.length()).trim().startsWith(",")) ||
               (x.startsWith(y) && x.substring(y.length()).trim().startsWith(","));
    }
    private void renderProgress() {
        Activity a = activity.get(); if (a == null) return;
        // User report (1022298): a like briefly blanks the page's artist, and the legacy
        // callback copied that blank into the player. Keep the known identity visible.
        if (tupleIdentity) { keepText(a, 0x7f090236, identityTitle); keepText(a, 0x7f09023b, identityTitle); keepText(a, 0x7f090237, identityArtist); keepText(a, 0x7f09023c, identityArtist);
            if (fullArtist.length() > identityArtist.length() && sameArtists(identityArtist, fullArtist)) { setIfDifferent(a, 0x7f090237, fullArtist); setIfDifferent(a, 0x7f09023c, fullArtist); } }
        double pos = position(now());
        if (Double.isNaN(pos) && lastShownAt >= 0 && now() - lastShownAt < HOLD_DISPLAY_MS) return;
        if (Double.isNaN(pos)) {
            text(a, ELAPSED, "-:--"); text(a, DURATION, "-:--");
            setProgress(a, MINI, 0); setProgress(a, FULL, 0);
            View root = a.findViewById(0x7f09023a);
            View remaining = root == null ? null : root.findViewWithTag("nativePlayerRemaining");
            if (remaining instanceof TextView && !"Temps restant : —".contentEquals(((TextView) remaining).getText()))
                ((TextView) remaining).setText("Temps restant : —");
            return;
        }
        lastShownAt = now();
        long value = (long) Math.floor(pos), left = Math.max(0, duration - value);
        if (cachedElapsed != value / 1000) { cachedElapsed = value / 1000; elapsedText = clock(value); }
        if (cachedDuration != duration / 1000) { cachedDuration = duration / 1000; durationText = clock(duration); }
        if (cachedRemaining != left / 1000) { cachedRemaining = left / 1000; remainingText = "Temps restant : " + clock(left); }
        int progress = (int) Math.max(0, Math.min(1000, Math.round(pos * 1000.0 / duration)));
        setProgress(a, MINI, progress); setProgress(a, FULL, progress);
        text(a, ELAPSED, elapsedText); text(a, DURATION, durationText);
        View root = a.findViewById(0x7f09023a);
        View remaining = root == null ? null : root.findViewWithTag("nativePlayerRemaining");
        if (remaining instanceof TextView && !remainingText.contentEquals(((TextView) remaining).getText()))
            ((TextView) remaining).setText(remainingText);
    }
    private void setProgress(Activity a, int id, int p) {
        View v = a.findViewById(id);
        if (v instanceof ProgressBar) {
            ProgressBar bar = (ProgressBar) v;
            if (bar.getMax() != 1000) bar.setMax(1000);
            if (bar.getProgress() != p) bar.setProgress(p);
        }
    }
    public void activityStarted() { recordReturn("onStart"); }
    public void activityPaused() { freezeForBackground("onPause"); }
    private void freezeForBackground(String event) {
        long t = now();
        String before = playbackState;
        double current = positionUnderlying(t);
        if (!Double.isNaN(current)) { frozenPosition = current; base = current; anchor = t; correction = 0; }
        // Keep the position where the sound stopped: background observations are not saved, so the last
        // saved position could be old and the next launch would show (and resume from) that old point.
        try {
            Activity fa = activity.get();
            if (!Double.isNaN(current) && fa != null && identityTitle != null && identityArtist != null && identityDuration > 0) {
                PreviewLastTrackStore.Record fr = new PreviewLastTrackStore.Record();
                fr.title = identityTitle; fr.artist = identityArtist; fr.state = "paused";
                fr.duration = identityDuration; fr.position = Math.max(0, Math.min(identityDuration, Math.round(current)));
                fr.observed = System.currentTimeMillis();
                if (PreviewLastTrackStore.valid(fr, System.currentTimeMillis())) PreviewLastTrackStore.save(fa, fr, null);
            }
        } catch (RuntimeException ignored) { }
        absenceAt = t; interrupted = true; resyncing = false; moving = false; foreground = false;
        playbackState = "interrupted"; realPlaying = false; shownPlaying = false; pending = false; serial++;
        resetDivergence();
        recordReturn(event + " ; avant=" + before + " ; après=interrupted ; figée=" +
            (Double.isNaN(current) ? "-:--" : clock((long)current)) + " ; signal audio natif=non lu (incertain)");
        renderProgress(); renderButtons(); syncGlow();
    }
    private void resetDivergence() { divergentSince = divergentLastAt = -1; divergentCount = divergentSign = 0; divergentSource = "none"; }
    public void activityResumed() {
        long t = now();
        absenceDuration = absenceAt < 0 ? -1 : Math.max(0, t - absenceAt);
        returnAt = t; returnSecondCount = 0;
        boolean fresh = bgAt >= 0 && t - bgAt < 2500;
        // Replay that reading first: a track changed in the background is shown before the first frame.
        if (fresh && bgJson != null) { String j = bgJson; bgJson = null; foreground = true; snapshot(j); }
        // Seen playing in the background less than 2.5 s ago: show it playing at once.
        if (interrupted && bgPlaying && fresh && tupleIdentity) {
            interrupted = false; resyncing = false; resetDivergence();
            base = frozenPosition = bgPos + (t - bgAt); anchor = t; correction = 0;
            playbackState = "playing"; realPlaying = shownPlaying = true; moving = true; haveReal = true;
            valid = true; duration = identityDuration;
            recordReturn("retour : lecture observée en arrière-plan il y a " + (t - bgAt) + " ms ; affichée à l'instant");
        }
        bgAt = -1; bgJson = null;
        foreground = true; foregroundSince = now(); renderProgress(); renderButtons(); syncGlow(); scheduleFrame(); scheduleTrace();
        recordReturn("onResume ; absence=" + (absenceDuration < 0 ? "inconnue" : absenceDuration + " ms"));
    }
    private void scheduleTrace() {
        if (foreground && !traceScheduled) { traceScheduled = true; handler.postDelayed(this, 1000); }
    }
    @Override public void run() {
        traceScheduled = false;
        if (!foreground || activity.get() == null) return;
        long t = now();
        if (traceStart < 0) traceStart = t;
        String age = measurementAt < 0 ? "—" : Long.toString(Math.max(0, t - measurementAt)) + " ms";
        trace[traceIndex] = "+" + ((t - traceStart) / 1000) + " s : identité=" +
            (tupleIdentity ? "oui" : "non") + ", état=" + playbackState +
            ", mesure=" + age + ", " + progressStopReason();
        if (returnAt >= 0 && returnSecondCount < returnSeconds.length && t - returnAt >= (returnSecondCount + 1) * 1000L) {
            double shown = position(t);
            returnSeconds[returnSecondCount++] = "t=" + t + " ms ; retour +" + (t-returnAt) + " ms ; affiché=" +
                (Double.isNaN(shown) ? "-:--" : clock((long)shown)) + " ; état=" + playbackState;
        }
        traceIndex = (traceIndex + 1) % trace.length;
        if (traceCount < trace.length) traceCount++;
        scheduleTrace();
    }
    public void activityStopped() {
        if (!interrupted) freezeForBackground("onStop (sans onPause observé)");
        recordReturn("onStop ; position figée ; signal audio natif=non lu (incertain)");
        saveInProcess(); dragging = false; foreground = false; stopGlow(0); stopGlow(1);
    }
    private void stopGlow(int index) {
        if (glow[index] != null) { glow[index].cancel(); glow[index] = null; }
        if (glowFill[index] != null) { glowFill[index].setAlpha(255); glowFill[index] = null; }
    }
    private void syncGlow() {
        Activity a = activity.get();
        boolean enabled = android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
        double current = position(now());
        boolean show = a != null && foreground && enabled && valid && glowSampleValid &&
            haveReal && realPlaying && shownPlaying && moving && !Double.isNaN(current) && current > 0 && current < duration;
        int[] ids = {MINI, FULL};
        for (int i = 0; i < ids.length; i++) {
            View view = a == null ? null : a.findViewById(ids[i]);
            Drawable fill = null;
            if (show && view instanceof ProgressBar && view.isShown()) {
                Drawable root = ((ProgressBar) view).getProgressDrawable();
                if (root instanceof LayerDrawable) {
                    root.mutate();
                    fill = ((LayerDrawable) root).findDrawableByLayerId(android.R.id.progress);
                }
            }
            if (fill == null) { stopGlow(i); continue; }
            if (fill == glowFill[i] && glow[i] != null && glow[i].isStarted()) continue;
            stopGlow(i);
            glowFill[i] = fill;
            ObjectAnimator pulse = ObjectAnimator.ofInt(fill, "alpha", 150, 255);
            pulse.setDuration(1600);
            pulse.setRepeatMode(ValueAnimator.REVERSE);
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            glow[i] = pulse;
            pulse.start();
        }
    }
    // Waiting for Spotify to start (seconds after a return): the button pulses until the
    // page confirms, so the icon switch lands with the sound, not with the tap.
    private final Runnable pulse = new Runnable() {
        private boolean dim;
        public void run() {
            Activity a = activity.get(); if (a == null) return;
            dim = pending && !dim;
            float alpha = dim ? 0.5f : 1f;
            View mini = a.findViewById(MINI_BUTTON), full = a.findViewById(FULL_BUTTON);
            if (mini != null) mini.setAlpha(alpha);
            if (full != null) full.setAlpha(alpha);
            if (pending) handler.postDelayed(this, 420);
        }
    };
    // User request (1022402, free account): Spotify plays a tapped track alone. Melodix plays the playlist order
    // (PreviewPlayerControllerQueue) with repeat off/playlist/track and shuffle, like the Spotify app.
    private String detailKey = "", advancedFor = "", queueTrack = "", shownRows, queueAlias = "";
    private long queueCommandAt = -100000, queueLastPos = -1, queueLastDur = -1, queueLastAt = -100000;
    // true when Melodix started it itself (podcast episode): the caller must not navigate the page to it.
    public boolean queueStart(String uri) {
        if (!PreviewPlayerControllerQueue.playable(uri)) return false;
        try {
            Activity a = activity.get();
            String rows = a != null && onDetail && !detailKey.isEmpty() ? a.getSharedPreferences(PLAYLIST_STORE, Context.MODE_PRIVATE).getString(detailKey, null) : null;
            // Albums, Liked Songs, search results...: the list on screen is the context (user request 1022404).
            if (rows == null || !PreviewPlayerControllerQueue.start(new JSONArray(rows), uri))
                if (shownRows == null || !PreviewPlayerControllerQueue.start(new JSONArray(shownRows), uri)) PreviewPlayerControllerQueue.clear();
        } catch (Exception e) { PreviewPlayerControllerQueue.clear(); }
        queueCommandAt = now(); advancedFor = ""; queueLastPos = -1; queueAlias = "";
        // User request (1022409): the page only plays tracks directly; an episode tap navigated the hidden page
        // instead of playing it. Play it like a track.
        if (uri.startsWith("spotify:episode:")) return queuePlay(uri);
        showQueued(uri);
        return false;
    }
    // User report (1022403): zap/play felt slow. Spotify needs ~1-2 s to load and report the track; show the
    // queued row's title, artist and cover at once. Spotify's next reading replaces it.
    private void showQueued(String uri) {
        try {
            JSONObject r = PreviewPlayerControllerQueue.row(uri); Activity a = activity.get();
            if (r == null || a == null) return;
            JSONObject p = new JSONObject();
            p.put("track", PreviewPlayerControllerPlayAll.title(r)); p.put("artist", PreviewPlayerControllerPlayAll.artist(r));
            p.put("cover", r.optString("image", "")); p.put("playing", true);
            a.getClass().getMethod("updateNativePlayer", String.class).invoke(a, p.toString());
        } catch (Throwable ignored) { }
    }
    // Next/previous buttons: true when Melodix played the next/previous playlist track itself.
    public boolean queueSkip(boolean forward) {
        if (PreviewPlayerControllerQueue.isEmpty()) return false;
        String u;
        if (forward) u = PreviewPlayerControllerQueue.step(true, true);
        else {
            // Spotify: "previous" restarts the track after 3 s, else goes back one.
            double p = positionUnderlying(now());
            u = !Double.isNaN(p) && p > 3000 ? null : PreviewPlayerControllerQueue.step(false, PreviewPlayerMode.repeatMode == 1);
            if (u == null) u = PreviewPlayerControllerQueue.current();
        }
        return queuePlay(u);
    }
    private boolean queuePlay(String u) {
        WebView w = seekWeb.get();
        if (w == null || !PreviewPlayerControllerQueue.playable(u)) return false;
        queueCommandAt = now(); advancedFor = ""; queueLastPos = -1; queueAlias = "";
        try { w.evaluateJavascript("(function(u){if(/^spotify:episode:/.test(u)&&typeof window.playFromUri==='function'){window.playFromUri(u);return}if(typeof window.__sfNativeOpenUri==='function')window.__sfNativeOpenUri(u)})('" + u + "')", null); }
        catch (RuntimeException e) { return false; }
        showQueued(u);
        return true;
    }
    // shortcut: the next track starts in the last 0.4 s, or right after Spotify ends/moves on (readings are ~1 s apart);
    // upgrade with a page "ended" event.
    // Sleep timer (user request 1022405): minutes > 0 pauses later, -1 at the end of the track, 0 cancels.
    static long sleepAt = -1; static boolean sleepEnd;
    private static final android.os.Handler sleepHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final Runnable sleepRun = new Runnable() { public void run() {
        sleepAt = -1; PreviewPlayerController c = live == null ? null : live.get(); Activity a = c == null ? null : c.activity.get();
        if (a != null && playingNow) togglePlayback(a); } };
    static void sleep(Activity a, long minutes) {
        sleepHandler.removeCallbacks(sleepRun); sleepAt = -1; sleepEnd = minutes < 0;
        if (minutes > 0) { sleepAt = SystemClock.elapsedRealtime() + minutes * 60000; sleepHandler.postDelayed(sleepRun, minutes * 60000); }
    }
    void queueTick(String uri, long pos, long dur) {
        if (sleepEnd && dur > 0 && pos >= dur - 1500) {
            sleepEnd = false; Activity a = activity.get(); if (a != null && playingNow) togglePlayback(a);
            advancedFor = uri; return;
        }
        if (PreviewPlayerControllerQueue.isEmpty() || uri.isEmpty()) return;
        long t = now(); String cur = PreviewPlayerControllerQueue.current();
        if (t - queueCommandAt < 4000) return; // our command is not reflected yet
        if (uri.equals(queueAlias)) uri = cur;
        if (!uri.equals(cur)) {
            if (PreviewPlayerControllerQueue.moveTo(uri)) { advancedFor = ""; queueLastPos = -1; return; }
            // Spotify may report the track we just started under another (relinked) id: adopt it as the current one.
            if (t - queueCommandAt < 15000) { queueAlias = uri; return; }
            // Spotify moved on by itself just after our track ended (a missed end reading): continue the playlist.
            boolean endedJustNow = queueLastDur > 0 && queueLastPos >= queueLastDur - 8000 && t - queueLastAt < 12000;
            String n = !endedJustNow ? null : PreviewPlayerMode.repeatMode == 2 ? cur : PreviewPlayerControllerQueue.step(true, PreviewPlayerMode.repeatMode == 1);
            // User report (1022418): after leaving and coming back, a zap played a random track - the queue had been
            // dropped on an unknown/relinked track id or a stale background reading. Keep it: only a new tap on a
            // track (queueStart) replaces the playlist order, like Spotify keeps its context.
            if (n != null) queuePlay(n);
            return;
        }
        if (dur <= 0 || pos < 0) return;
        queueLastPos = pos; queueLastDur = dur; queueLastAt = t;
        if (pos < dur - 5000) advancedFor = "";
        if (pos >= dur - 400 && !advancedFor.equals(uri)) {
            advancedFor = uri;
            String n = PreviewPlayerMode.repeatMode == 2 ? uri : PreviewPlayerControllerQueue.step(true, PreviewPlayerMode.repeatMode == 1);
            if (n != null) queuePlay(n);
        }
    }
    // User report (1022401): starting a playlist did not flip the play icons. Shared with the playlist header.
    static WeakReference<PreviewPlayerController> live;
    static boolean playingNow;
    static boolean headerPlaying() { PreviewPlayerController c = live == null ? null : live.get(); return c != null && playingNow && !c.lit.isEmpty(); }
    static void togglePlayback(Activity a) { View m = a.findViewById(MINI_BUTTON); if (m != null) m.performClick(); }
    static void expect() { PreviewPlayerController c = live == null ? null : live.get(); if (c != null) c.expectPlaying(); }
    // A playlist start shows "playing" at once; Spotify's next reading confirms it, else it reverts silently.
    void expectPlaying() {
        if (!haveReal || !foreground || pending) return;
        pendingTarget = true; pending = true; final long id = ++serial;
        renderButtons(); syncGlow(); handler.removeCallbacks(pulse); handler.post(pulse);
        handler.postDelayed(new Runnable() { public void run() {
            if (pending && serial == id) { pending = false; shownPlaying = realPlaying; renderButtons(); syncGlow(); } } }, RECONCILE_MS);
    }
    private void renderButtons() {
        Activity a = activity.get(); if (a == null || !haveReal) return;
        // User request (1022283): the icon flips at the tap; it pulses until Spotify confirms
        // and reverts if no confirmation arrives (RECONCILE_MS).
        int icon = pending ? (pendingTarget ? PAUSE_ICON : PLAY_ICON) :
            shownPlaying && realPlaying && !interrupted && !playbackState.equals("unknown") ? PAUSE_ICON : PLAY_ICON;
        String description = pending ? (pendingTarget ? "Lecture demandée, en attente" : "Pause demandée, en attente") :
            (interrupted || playbackState.equals("unknown") ? "État de lecture inconnu" :
             (icon == PAUSE_ICON ? "Mettre en pause" : "Lire"));
        View mini = a.findViewById(MINI_BUTTON), full = a.findViewById(FULL_BUTTON);
        if (mini instanceof ImageView) { ((ImageView) mini).setImageResource(icon); mini.setContentDescription(description); }
        if (full instanceof ImageView) { ((ImageView) full).setImageResource(icon); full.setContentDescription(description); }
        boolean was = playingNow; playingNow = icon == PAUSE_ICON;
        if (was != playingNow) { View root = a.findViewById(0x7f09022f); View row = root == null ? null : root.findViewWithTag(PreviewPlayerControllerPlayAll.TAG);
            if (row instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) row).getChildCount(); i++) ((android.view.ViewGroup) row).getChildAt(i).invalidate(); }
    }
    private boolean correctionInProgress(long t) {
        double window = Math.max((double) CORRECTION_MS, correction > 0 ? correction * 4.0 : -correction * 1.25);
        return correction != 0 && t - anchor < window;
    }
    private void scheduleFrame() {
        if (((valid && (moving || correctionInProgress(now()))) || measureHomeFrame || measurePlaylistFrame) && !frameScheduled) { frameScheduled = true; Choreographer.getInstance().postFrameCallback(this); }
    }
    @Override public void doFrame(long frameTimeNanos) {
        frameScheduled = false;
        if (activity.get() == null) return;
        long t = now();
        if (measureHomeFrame && firstHomeFrameMs < 0 && firstCreateAt >= 0) {
            firstHomeFrameMs = Math.max(0, t - firstCreateAt);
            if (processStartAt >= 0 && processStartAt <= t) processHomeFrameMs = t - processStartAt;
        }
        if (measurePlaylistFrame && playlistStart >= 0) {
            playlistFrameMs = Math.max(0, t - playlistStart); if (frameAt < 0) frameAt = t;
        }
        measureHomeFrame = measurePlaylistFrame = false;
        if (!valid) return;
        renderProgress();
        if ((moving && position(now()) < duration) || correctionInProgress(now())) scheduleFrame();
    }
    private static boolean realMetadata(String s) {
        return s != null && !s.trim().isEmpty() && !s.equalsIgnoreCase("No Track") &&
            !s.equalsIgnoreCase("No Artist") && !s.equalsIgnoreCase("Aucun titre") &&
            !s.equalsIgnoreCase("Lecture arrêtée") && !s.equalsIgnoreCase("Aucune lecture en cours");
    }
    // User diagnostic (1022374): the bridge that runs is the downloaded original one; it marks itself with
    // __spotiduck_bridge_applied and provides fetchMediaItems, never the __sfMelodixBridge* flags the playlist code
    // waits for. Once it is really applied, translate its own signal (the "bridge complete" rule stays).
    // User report (1022384): playback started by itself at launch; the started flag ends the shell's pause hold, so only completed is set.
    private long bridgeMarkAt = -1;
    private int bridgeMarks;
    static final String BRIDGE_MARK = "(function(w){if(w.__spotiduck_bridge_applied===true&&typeof w.fetchMediaItems==='function'&&w.__sfMelodixBridgeCompleted!==true){w.__sfMelodixBridgeCompleted=true;return 1}return 0})(window)";
    private void markBridge() {
        WebView w = seekWeb.get(); long t = now();
        if (w == null || (bridgeMarkAt >= 0 && t - bridgeMarkAt < 250)) return;
        bridgeMarkAt = t;
        try { w.evaluateJavascript(BRIDGE_MARK, new ValueCallback<String>() { public void onReceiveValue(String v) { if ("1".equals(v)) bridgeMarks++; } }); } catch (Throwable e) { }
    }
    // Spotify's page clock can restart at 0 after the app returns (same track, still playing).
    // shortcut: a manual drag back to the start is held until the page passes the old position, upgrade: detect user drags.
    private String guardPageClockReset(String json) {
        try {
            JSONObject o = new JSONObject(json);
            String kt = o.optString("track", ""), ka = o.optString("artist", "");
            // The notification's missing artist, same title only (PreviewNotificationArtist).
            if (PreviewNotificationArtist.glass(kt, ka)) PreviewNotificationRefresh.run();
            if (seekPending || !"playing".equals(o.optString("previewPlaybackState", "")) || !o.optString("track", "").equals(identityTitle)) return json;
            long pos = o.optLong("previewPositionMs", -1), dur = o.optLong("previewDurationMs", -1);
            if (pos < 0) return json;
            double prev = positionUnderlying(now());
            if (!(prev > 10000 && prev < dur - 3000 && pos < prev - 5000)) return json;
            return o.put("previewProgressValid", false).toString();
        } catch (Exception e) { return json; }
    }
    public void snapshot(String json) {
        json = guardPageClockReset(json);
        markBridge();
        try {
            JSONObject o = new JSONObject(json);
            long t = now();
            if (!o.has("previewProgressValid")) {
                if (!foreground) { recordReturn("callback legacy ignoré en arrière-plan"); return; }
                // Legacy callbacks can overwrite native views and report a
                // misleading false state. They may invalidate an identity,
                // but cannot assert pause over the explicit tri-state feed.
                String title = o.optString("track", ""), artist = o.optString("artist", "");
                // The legacy callback lists every artist ("A, B") where the tuple keeps
                // the first one ("A"): that is the same track, not a change.
                if (tupleIdentity && realMetadata(title) && realMetadata(artist) && (!identityTitle.equals(title) || !sameArtists(identityArtist, artist))) {
                    cancelSeek(); valid = false; moving = false; tupleIdentity = false; glowSampleValid = false;
                    measurementAt = measurementPosition = -1; lastShownAt = -1; fullArtist = "";
                } else if (tupleIdentity && identityTitle.equals(title) && sameArtists(identityArtist, artist)) fullArtist = artist;
                renderProgress(); renderButtons(); syncGlow();
                return;
            }
            String title = o.optString("track", ""), artist = o.optString("artist", "");
            String uri = o.optString("previewTrackUri", "");
            long pos = o.optLong("previewPositionMs", -1), dur = o.optLong("previewDurationMs", -1);
            String state = o.optString("previewPlaybackState", o.optBoolean("playing", false) ? "playing" : "paused");
            if (!state.equals("playing") && !state.equals("paused")) state = "unknown";
            // Diagnostic only: never infer the page state from a missing field.
            String pageState = o.optString("previewPlaybackState", "unknown");
            if (!pageState.equals("playing") && !pageState.equals("paused")) pageState = "unknown";
            boolean real = state.equals("playing");
            try { queueTick(uri, pos, dur); } catch (RuntimeException ignored) { }
            boolean snapshotValid = o.optBoolean("previewProgressValid", false) && dur > 0 && pos >= 0 && pos <= dur;
            boolean identified = realMetadata(title) && realMetadata(artist) && dur > 0;
            // "A" and "A, B" are the same track: one feed may list only the first artist (1022325).
            boolean changed = identified && (!tupleIdentity || !identityTitle.equals(title) ||
                !sameArtists(identityArtist, artist) || identityDuration != dur);
            if (skipUntil > t) {
                // Until the new track shows up, the old one must not pull the bar back.
                if (changed) { skipUntil = -1; handler.removeCallbacks(undim); dimTrack(1f); pos = Math.min(pos, t - tapAt); /* new track cannot be past the skip tap */ }
                else if (identified) return;
            }
            double previous = positionUnderlying(t);
            boolean backward = !changed && snapshotValid && measurementPosition >= 0 && pos < measurementPosition - 2000;
            boolean changedMeasure = snapshotValid && (changed || backward || measurementPosition < 0 || pos != measurementPosition);
            boolean freezePendingPause = pending && !pendingTarget && real && valid && !changed;
            boolean wasMoving = moving;
            progressSource = o.optString("previewProgressSource", "none");
            if (!progressSource.equals("range") && !progressSource.equals("media") && !progressSource.equals("clock")) progressSource = "none";
            // A transport-age bound is a heuristic: it cannot establish when
            // Spotify last refreshed the DOM/media value itself.
            long observedWall = o.optLong("previewObservedAtMs", -1);
            long age = observedWall < 0 ? -1 : System.currentTimeMillis() - observedWall;
            if (!foreground) {
                // Remember the last fresh background reading of the same track (user report 1022317:
                // the button stayed on Play ~2 s after coming back while the sound kept going).
                // Also keep it when the track changed meanwhile (user report 1022318: the old title showed for a frame).
                if (snapshotValid && identified && age >= 0 && age < MAX_OBSERVATION_AGE_MS) {
                    bgPos = pos; bgAt = t; bgPlaying = real; bgJson = json;
                    saveLastTrack(o, title, artist, state, pos, dur, true);
                } else { bgAt = -1; bgJson = null; }
                recordReturn("mesure=" + pos + " ms ; âge observation=" + (age < 0 ? "inconnu" : age + " ms") +
                    " ; source=" + progressSource + " ; état page=" + pageState + " ; rejetée : arrière-plan ; signal audio natif=non lu");
                return;
            }
            double difference = Double.isNaN(previous) ? Double.NaN : pos - previous;
            boolean resumeReady = interrupted && returnAt >= 0 && t - returnAt >= 1000 &&
                snapshotValid && age >= 0 && age < MAX_OBSERVATION_AGE_MS && identified && !state.equals("unknown");
            // Same confirmed item near its end followed by a fresh near-zero
            // clock is an observed wrap, not a five-second divergence. This
            // changes display reconciliation only; it never issues a seek.
            boolean loopWrap = snapshotValid && age >= 0 && age < MAX_OBSERVATION_AGE_MS &&
                !interrupted && !seekPending && identified && !changed && valid && real &&
                dur >= 10000 && !Double.isNaN(previous) && previous >= dur - 3000 && pos <= 3000;
            long deviationLimit = progressSource.equals("range") ? 8000 : MAX_DEVIATION_MS;
            String rejection = !snapshotValid ? "invalide" : age < 0 ? "âge inconnu" :
                age >= MAX_OBSERVATION_AGE_MS ? "observation ancienne" :
                !identified ? "identité incomplète" :
                (interrupted && !resumeReady) ? "attente retour 1 s" :
                (!loopWrap && !resumeReady && !changed && valid && !seekPending && !Double.isNaN(previous) &&
                 Math.abs(pos - previous) >= deviationLimit) ? "écart >= seuil" : "";
            // Ten seconds of repeated, fresh, same-source discrepancies on
            // the same side: reconcile visually, never assume background audio.
            if (rejection.equals("écart >= seuil")) {
                int sign = difference > 0 ? 1 : -1;
                if (divergentSince < 0 || t - divergentLastAt > 5000 || sign != divergentSign || !progressSource.equals(divergentSource)) {
                    divergentSince = t; divergentCount = 0; divergentSign = sign; divergentSource = progressSource;
                }
                divergentLastAt = t; divergentCount++;
                if (!resyncing && divergentCount >= 3 && t - divergentSince >= 10000) {
                    base = previous; anchor = t; correction = pos - previous;
                    if (interrupted) moving = false;
                    resyncing = true;
                    recordReturn("resynchronisation douce ; écart répété=" + (long)difference + " ms");
                    scheduleFrame();
                }
            } else { resetDivergence(); }
            snapshotValid = rejection.isEmpty();
            backward = false;
            changedMeasure = snapshotValid && (changed || measurementPosition < 0 || pos != measurementPosition);
            glowSampleValid = snapshotValid;
            recordReturn("mesure=" + pos + " ms ; âge observation=" + (age < 0 ? "inconnu" : age + " ms") +
                " ; source=" + progressSource + " ; état page=" + pageState + " ; écart=" + (Double.isNaN(difference) ? "inconnu" : ((long)difference) + " ms") +
                " ; " + (snapshotValid ? "acceptée" : "rejetée : " + rejection));
            if (changed) {
                cancelSeek(); independentObservationAt = independentObservation = -1;
                valid = false; moving = false; previous = Double.NaN; resyncing = false;
                resetDivergence(); measurementAt = measurementPosition = -1;
                // Same title and artist (only the reported duration moved): keep the display hold.
                if (!identityTitle.equals(title) || !sameArtists(identityArtist, artist)) { lastShownAt = -1; fullArtist = ""; }
            }
            if (identified && artist.length() > fullArtist.length() && sameArtists(identityArtist, artist)) fullArtist = artist;
            if (identified) { identityTitle = title; identityArtist = artist; identityDuration = dur; tupleIdentity = true; }
            try { highlightPlaying(false); } catch (RuntimeException ignored) { }
            if (!uri.isEmpty() || changed) track = uri;
            // Do not use previewPositionMs: actSeek itself writes its range property.
            // These are received UI samples, which may already be stale in Spotify.
            long observed = o.optLong("previewConfirmPositionMs", -1);
            if (identified && observed >= 0 && observed <= dur) {
                if (seekPending && !changed && seekDiagIndex >= 0 && seekDiagBaseline[seekDiagIndex] >= 0 &&
                    seekDiagDifferent[seekDiagIndex] < 0 && observed != seekDiagBaseline[seekDiagIndex])
                    seekDiagDifferent[seekDiagIndex] = t;
                independentObservation = observed; independentObservationAt = t;
            }
            if (snapshotValid && resyncing && !interrupted) resyncing = false;
            if (resumeReady && snapshotValid) {
                interrupted = false; resyncing = false;
                recordReturn("retour confirmé par observation cohérente ; son non vérifié");
            }
            boolean seekConfirmed = false;
            if (seekPending && !changed) {
                long confirm = observed;
                long elapsed = real ? Math.max(0, t - seekAt) : 0;
                long expected = Math.min(dur, seekTarget + elapsed);
                if (confirm >= 0 && confirm <= dur) {
                    seekFallbackPosition = confirm; seekFallbackAt = t;
                }
                if (confirm < 0 || Math.abs(confirm - expected) > 2500) {
                    if (moving && !real) { base = positionUnderlying(t); anchor = t; correction = 0; }
                    moving = real && !interrupted; haveReal = true;
                    if (!interrupted && (snapshotValid || state.equals("unknown"))) playbackState = state;
                    if (!interrupted && snapshotValid && !state.equals("unknown")) {
                        lastConfirmedStateAt = t; realPlaying = real; if (!pending) shownPlaying = real;
                    }
                    renderProgress(); renderButtons(); syncGlow(); scheduleFrame(); return;
                }
                // A clock separate from the written range has reached the
                // target. Smoothly reconcile from the optimistic display.
                if (seekDiagIndex >= 0) { seekDiagConfirm[seekDiagIndex] = t; seekDiagOutcome[seekDiagIndex] = "position UI proche de la cible"; }
                seekPending = false; seekSerial++; seekConfirmed = true; pos = confirm;
                snapshotValid = rejection.isEmpty(); backward = false; changedMeasure = snapshotValid;
                measurementPosition = measurementAt = -1;
            }
            if (snapshotValid) {
                duration = dur;
                if (!valid || changed || backward || loopWrap || Double.isNaN(previous)) {
                    base = pos; anchor = t; correction = 0;
                    if (loopWrap) recordReturn("retour début observé ; lecture non commandée");
                } else if (resumeReady && !seekPending) {
                    // Small discrepancies reconcile at <=1.25x; larger ones
                    // jump. Neither is evidence that background audio played.
                    // A page clock frozen in the background reads late on return: never pull the bar back while playing.
                    if (real && pos < previous) { base = previous; anchor = t; correction = 0; recordReturn("retour : mesure en retard ignorée"); } else {
                    boolean jump = !real || Math.abs(pos - previous) >= 3000;
                    base = jump ? pos : previous; anchor = t; correction = jump ? 0 : pos - previous;
                    recordReturn(jump ? "retour : saut" : "retour : correction <=1,25x"); }
                } else if (seekConfirmed && !real) {
                    base = Math.max(0, Math.min(dur, previous)); anchor = t; correction = pos - previous;
                } else if (changedMeasure && !real && !freezePendingPause) {
                    base = Math.max(0, Math.min(dur, previous)); anchor = t; correction = 0;
                } else if (changedMeasure && !freezePendingPause) {
                    base = Math.max(0, Math.min(dur, previous)); anchor = t; correction = pos - previous;
                } else if ((wasMoving && (!real || freezePendingPause)) || (!wasMoving && real)) {
                    base = Math.max(0, Math.min(dur, previous)); anchor = t; correction = 0;
                }
                if (changedMeasure) {
                    if (measurementAt >= 0 && measurementPosition >= 0 && real) {
                        intervals[intervalIndex] = t - measurementAt;
                        intervalIndex = (intervalIndex + 1) % intervals.length;
                        if (intervalCount < intervals.length) intervalCount++;
                    }
                    measurementAt = t; measurementPosition = pos;
                }
                valid = true;
                if (interrupted && !resyncing) frozenPosition = base;
                moving = identified && real && !freezePendingPause && !interrupted;
            } else if (valid && !changed && !Double.isNaN(previous)) {
                if ((!real || freezePendingPause) && !resyncing) { base = previous; anchor = t; correction = 0; }
                moving = real && !freezePendingPause && !interrupted;
            } else { valid = false; moving = false; }
            if (!interrupted && (snapshotValid || state.equals("unknown"))) playbackState = state;
            haveReal = true;
            if (!interrupted && snapshotValid && !state.equals("unknown")) {
                lastConfirmedStateAt = t;
                realPlaying = real;
                if (pending && real == pendingTarget) { pending = false; serial++; }
                if (!pending) shownPlaying = real;
            }
            if (snapshotValid && identified && !interrupted && !state.equals("unknown")) {
                saveLastTrack(o, title, artist, state, pos, dur); resumeWhereLeft(o, title, artist, state, pos, dur);
            }
            renderProgress(); renderButtons(); syncGlow(); scheduleFrame();
            recordReturn("après mesure");
            if (tapAt >= 0 && commandAt >= 0 && stateAt < 0 &&
                ((operation == 1 && !state.equals("unknown") && real == pendingTarget) ||
                 (operation != 1 && !uri.isEmpty() && !uri.equals(trackBefore)))) {
                stateAt = t; uiAt = now();
            }
        } catch (Exception ignored) {
            double current = positionUnderlying(now());
            if (valid && !Double.isNaN(current)) { base = current; anchor = now(); correction = 0; moving = false; }
            glowSampleValid = false; recordReturn("mesure rejetée : format invalide"); renderProgress(); syncGlow();
        }
    }
    public int tapPlayPause() {
        // User-approved (1022280): taps right after returning to the app (state still
        // interrupted/unknown/stale for ~5 s) were dropped silently, so play needed several
        // taps. The page command decides from Spotify's own live state, so let it through
        // while in the foreground; still one command at a time.
        // A remembered last track with no live observation yet stays read-only.
        // 1022293: a stuck/slow page (no track, no live update) dropped every tap silently.
        // shortcut: the remembered track stays read-only only for the first 5 s in the
        // foreground; after that the tap is sent and Spotify's page decides (user-approved).
        // A pending command already pulses the buttons until Spotify confirms (or RECONCILE_MS): no extra feedback.
        if (!foreground || pending) return -1;
        if (!haveReal || (lastConfirmedStateAt < 0 && (foregroundSince < 0 || now() - foregroundSince < 5000))) { refusedTap(); return -1; }
        begin(1);
        long t = now();
        if (valid && shownPlaying) { base = position(t); anchor = t; moving = false; correction = 0; renderProgress(); }
        // Unknown/interrupted states show the play icon: a tap there means play.
        pendingTarget = interrupted || playbackState.equals("unknown") ? true : !shownPlaying; pending = true;
        final long id = ++serial;
        renderButtons(); syncGlow(); optimisticAt = now();
        handler.removeCallbacks(pulse); handler.post(pulse);
        handler.postDelayed(new Runnable() { public void run() {
            if (pending && serial == id) {
                pending = false; shownPlaying = realPlaying; renderButtons(); syncGlow();
                Activity a = activity.get();
                if (a != null) Toast.makeText(a, "Commande non confirmée", Toast.LENGTH_SHORT).show();
            }
        }}, RECONCILE_MS);
        return pendingTarget ? 1 : 0;
    }
    // No confirmed Spotify state yet, so the tap is not sent. Answer it visibly: the buttons dim, then pulse (nothing
    // pending) restores them after 250 ms, and one toast per 3 s. The shown and requested playback state are unchanged.
    private long refusedToastNext;
    private void refusedTap() {
        Activity a = activity.get(); if (a == null) return;
        View mini = a.findViewById(MINI_BUTTON), full = a.findViewById(FULL_BUTTON);
        if (mini != null) mini.setAlpha(0.5f);
        if (full != null) full.setAlpha(0.5f);
        handler.removeCallbacks(pulse); handler.postDelayed(pulse, 250);
        long t = now();
        if (t < refusedToastNext) return;
        refusedToastNext = t + 3000;
        Toast.makeText(a, "Lecture pas encore synchronisée avec Spotify", Toast.LENGTH_SHORT).show();
    }
    public void begin(int kind) {
        tapAt = now(); commandAt = stateAt = optimisticAt = uiAt = -1;
        operation = kind; trackBefore = track;
        // User request (1022298): the skip must feel instant. Display only: the bar jumps to
        // 0:00 and the current track fades until Spotify reports the new one (4 s at most).
        if ((kind == 2 || kind == 3) && haveReal && foreground) {
            skipUntil = tapAt + SKIP_HOLD_MS; base = 0; anchor = tapAt; correction = 0; moving = false;
            renderProgress(); dimTrack(0.45f); optimisticAt = now();
            handler.removeCallbacks(undim); handler.postDelayed(undim, SKIP_HOLD_MS);
        }
    }
    static final long SKIP_HOLD_MS = 4000;
    private long skipUntil = -1;
    private static final int[] TRACK_VIEWS = {0x7f090236, 0x7f09023b, 0x7f090237, 0x7f09023c, 0x7f090244, 0x7f090245};
    private void dimTrack(float alpha) {
        Activity a = activity.get(); if (a == null) return;
        for (int id : TRACK_VIEWS) { View v = a.findViewById(id); if (v != null) v.setAlpha(alpha); }
    }
    private final Runnable undim = new Runnable() { public void run() { skipUntil = -1; dimTrack(1f); renderProgress(); } };
    public void command() { if (tapAt >= 0 && commandAt < 0) commandAt = now(); }
    public void attachAbout(View view) {
        view.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) { showDiagnostics(); return true; }
        });
    }
    private String delta(long value) { return value < 0 || tapAt < 0 ? "—" : Long.toString(value - tapAt) + " ms"; }
    private String progressStopReason() {
        if (interrupted) return "lecture interrompue au départ ; audio non vérifié";
        if (!haveReal) return "état du lecteur indisponible";
        if (pending && !pendingTarget) return "pause demandée";
        if (playbackState.equals("unknown")) return "état indéterminé, aucun signal audio fiable";
        if (playbackState.equals("paused")) return "lecture en pause";
        if (!tupleIdentity) return "identité titre/artiste/durée absente";
        if (!valid) return "position ou durée indisponible";
        if (!moving) return "mouvement arrêté";
        if (position(now()) >= duration) return "fin du titre";
        return "animation active";
    }
    private String phaseDuration(long from, long to) {
        return from < 0 || to < from ? "—" : Long.toString(to - from) + " ms";
    }
    private String dominantPhase() {
        // Missing branches are not zero duration and cannot be compared.
        if (playlistStart < 0 || bridgeAt < 0 || receivedAt < 0 || rowsAt < 0 || frameAt < 0 ||
            bridgeAt > receivedAt || (navigationAt >= 0 && (pageReadyAt < 0 || pageReadyAt > receivedAt))) return "indéterminée (phases manquantes ou non séquentielles)";
        long[] spans = {bridgeAt - playlistStart, navigationAt >= 0 ? pageReadyAt - navigationAt : -1,
            receivedAt - (pageReadyAt >= 0 ? pageReadyAt : bridgeAt), rowsAt - receivedAt, frameAt - rowsAt};
        String[] labels = {"attente pont", "navigation → page prête", "page/pont → lignes reçues", "réception → rendu natif", "rendu → frame"};
        long max = -1; String result = "indéterminée";
        for (int i=0; i<spans.length; i++) if (spans[i] >= 0 && spans[i] > max) { max=spans[i]; result=labels[i]; }
        return result + " (phases observées uniquement)";
    }
    private String report() {
        StringBuilder out = new StringBuilder("Diagnostic Preview (mesures locales)\n");
        out.append(tapAt < 0 ? "Appui : —\nCommande reçue du pont : " : "Appui : 0 ms\nCommande reçue du pont : ").append(delta(commandAt));
        out.append("\nInterface optimiste : ").append(delta(optimisticAt));
        out.append("\nÉtat du lecteur observé : ").append(delta(stateAt));
        out.append("\nInterface confirmée : ").append(delta(uiAt));
        out.append("\nCache local : ").append(cacheOutcome).append(" ; écriture : ").append(PreviewLastTrackStore.writeStatus());
        out.append("\nCache local : lecture et application éventuelle des vues, sans mesure de frame : ").append(cacheReadMs < 0 ? "—" : cacheReadMs + " ms");
        out.append("\nDémarrage : processus → prochaine frame accueil avec données (Android 12+) : ")
            .append(processHomeFrameMs < 0 ? "—" : Long.toString(processHomeFrameMs) + " ms");
        out.append("\nDémarrage : activité → prochaine frame accueil avec données : ")
            .append(firstHomeFrameMs < 0 ? "—" : Long.toString(firstHomeFrameMs) + " ms");
        out.append("\nPlaylist : appui → prochaine frame avec titres : ")
            .append(playlistFrameMs < 0 ? "—" : Long.toString(playlistFrameMs) + " ms");
        out.append("\nPlaylist : mesure précédente appui → frame avec titres : ")
            .append(previousPlaylistFrameMs < 0 ? "—" : Long.toString(previousPlaylistFrameMs) + " ms")
            .append(" (peut concerner une autre playlist ; comparaison indicative)");
        out.append("\nChargement playlist (état local, sans identifiant) : ").append(loadStage);
        // User report (1022347): Spotify playlist stays empty with waiting-bridge; show the page state (route type only, no id).
        try {
            WebView w = seekWeb.get(); String u = w == null ? null : w.getUrl();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^https://open\\.spotify\\.com/([a-z-]*)").matcher(u == null ? "" : u);
            out.append("\nPage Spotify (type de route seulement) : ").append(w == null ? "WebView absente" : "chargement " + w.getProgress() + " % ; route=" + (m.find() ? (m.group(1).isEmpty() ? "accueil" : m.group(1)) : u == null ? "aucune" : "hors Spotify"));
        } catch (Exception e) { out.append("\nPage Spotify : non lisible"); }
        // User report (1022349): playlist rows and cover both missing while the page is at 100 %. Show the bridge
        // state from the shell's own flags (no account data); the value is refreshed for the next opening.
        out.append("\nPont (démarré ; terminé ; mode ; erreur ; CSP ; octets ; étape ; requête interceptée ; octets servis ; service worker actif ; pont entré ; âge de la page ; pont d'origine appliqué ; lecteur de playlist, relevé à l'ouverture) : ").append(bridgeState).append(" ; signaux traduits : ").append(bridgeMarks);
        try {
            WebView w = seekWeb.get();
            if (w != null) w.evaluateJavascript("(function(){try{var w=window;var r=[w.__sfMelodixBridgeStarted===true,w.__sfMelodixBridgeCompleted===true,String(w.__sfBridgeExecMode||'-'),String(w.__sfBridgeLastError||'-'),w.__sfBridgeCspViolation?1:0,w.__sfBridgeBytes|0,String(w.__sfBridgeLoadStage||'-').slice(0,40),w.__sfBridgeIntercepted===true,w.__sfBridgeServedBytes|0,!!(navigator.serviceWorker&&navigator.serviceWorker.controller),w.__sfBridgeEntered===true,Math.round(performance.now()/1000)+' s',w.__spotiduck_bridge_applied===true,typeof w.fetchMediaItems].join(' ; ');return r}catch(e){return 'erreur'}})()",
                new android.webkit.ValueCallback<String>() { public void onReceiveValue(String v) { bridgeState = v == null ? "—" : v.length() > 260 ? v.substring(0, 260) : v; bridgeSeq++; } });
        } catch (Exception e) { bridgeState = "non lisible"; }
        // User choice (1022370, option B): find the completion signal the downloaded bridge really sets.
        // Names only: flags it assigns to true (file) and __sf flags true now (page). No values, no account data.
        out.append("\nPont téléchargé (taille ; drapeaux posés à true) : ").append(hotfixFlags());
        out.append("\nDrapeaux __sf vrais dans la page (relevé à l'ouverture) : ").append(pageFlags);
        // User request (1022385): what a track row and the running bridge offer for the "..." menu (names only).
        out.append("\nChamps d'une ligne de titre (noms seulement) : ").append(rowKeys);
        out.append("\nFonctions du pont utiles au menu (noms seulement) : ").append(menuFns);
        try {
            WebView w = seekWeb.get();
            if (w != null) w.evaluateJavascript("(function(){try{return Object.keys(window).filter(function(k){return typeof window[k]==='function'&&/queue|album|artist|share|playlist|context|menu|add|remove/i.test(k)}).sort().join(',').slice(0,900)}catch(e){return 'erreur'}})()",
                new android.webkit.ValueCallback<String>() { public void onReceiveValue(String v) { menuFns = v == null ? "—" : v; } });
        } catch (Exception e) { menuFns = "non lisible"; }
        try {
            WebView w = seekWeb.get();
            if (w != null) w.evaluateJavascript("(function(){try{return Object.keys(window).filter(function(k){return /^__sf/.test(k)&&window[k]===true}).sort().join(',').slice(0,900)}catch(e){return 'erreur'}})()",
                new android.webkit.ValueCallback<String>() { public void onReceiveValue(String v) { pageFlags = v == null ? "—" : v; } });
        } catch (Exception e) { pageFlags = "non lisible"; }
        out.append("\nSource position : ").append(progressSource);
        out.append(" ; identité de titre présente : ").append(tupleIdentity ? "oui" : "non");
        out.append("\nAnimation barre : ").append(progressStopReason());
        out.append("\nIdentité titre/artiste/durée : ").append(tupleIdentity ? "oui" : "non");
        out.append(" ; état : ").append(playbackState);
        out.append(" ; âge de la mesure : ").append(measurementAt < 0 ? "—" : Long.toString(Math.max(0, now() - measurementAt)) + " ms");
        out.append("\nPlaylist — attente pont : ").append(phaseDuration(playlistStart, bridgeAt));
        out.append(" ; appui → navigation : ").append(phaseDuration(playlistStart, navigationAt));
        out.append(" ; titres affichés : première liste=").append(firstTracks < 0 ? "—" : Integer.toString(firstTracks)).append(", dernière=").append(shownTracks < 0 ? "—" : Integer.toString(shownTracks));
        out.append(" ; navigation → page prête : ").append(phaseDuration(navigationAt, pageReadyAt));
        out.append(" ; page prête/pont → lignes reçues : ").append(phaseDuration(pageReadyAt >= 0 ? pageReadyAt : bridgeAt, receivedAt));
        out.append(" ; réception → rendu natif : ").append(phaseDuration(receivedAt, rowsAt));
        out.append(" ; rendu → frame préparée : ").append(phaseDuration(rowsAt, frameAt));
        if (likedCollection) out.append("\nLikés : ").append(likedObservation)
            .append(" ; rendu natif : ").append(rowsAt < 0 ? "non observé" : "lignes visibles");
        out.append("\nPhase dominante : ").append(dominantPhase());
        out.append(" ; waiting-bridge avec lignes : ").append(rowsAt < 0 ? "indéterminé" : ((stageAtRows.startsWith("waiting-bridge") || staleWaitingObserved) ? "oui (corrigé à la réception)" : "non"));
        out.append("\nSeek — 8 derniers gestes (durées depuis le relâchement) :");
        if (seekDiagCount == 0) out.append(" aucun");
        for (int i = 0; i < seekDiagCount; i++) {
            int n = (seekDiagIndex - seekDiagCount + 1 + i + seekDiagSeq.length) % seekDiagSeq.length;
            out.append("\n#").append(seekDiagSeq[n]).append(" relâchement : 0 ms ; envoi WebView : ")
                .append(phaseDuration(seekDiagRelease[n], seekDiagSubmit[n]));
            out.append(" ; fin JS : ").append(phaseDuration(seekDiagRelease[n], seekDiagCallback[n]))
                .append(" (").append(seekDiagResult[n]).append(")");
            out.append(" ; première position UI différente : ").append(phaseDuration(seekDiagRelease[n], seekDiagDifferent[n]));
            out.append(" ; position UI confirmée : ").append(phaseDuration(seekDiagRelease[n], seekDiagConfirm[n]))
                .append(" (").append(seekDiagOutcome[n]).append(")");
            out.append(" ; âge dernière observation reçue au relâchement : ")
                .append(seekDiagAge[n] < 0 ? "—" : Long.toString(seekDiagAge[n]) + " ms");
        }
        out.append("\nSeek : observation UI périodique (~1 s), potentiellement déjà périmée ; un changement peut être la progression normale. Fin JS ≠ accusé Spotify ; position UI ≠ son. Délai Spotify/audio non isolable ici.");
        out.append("\nIntervalles position : ");
        if (intervalCount == 0) out.append("—");
        for (int i = 0; i < intervalCount; i++) {
            if (i > 0) out.append(", ");
            int index = (intervalIndex - intervalCount + i + intervals.length) % intervals.length;
            out.append(intervals[index]).append(" ms");
        }
        out.append("\nRetour — absence : ").append(absenceDuration < 0 ? "inconnue" : absenceDuration + " ms");
        out.append("\nÂge depuis observation JS, pas fraîcheur garantie côté Spotify.");
        out.append("\nRetour — 20 derniers événements (horloge monotone Android) :");
        for (int i = 0; i < returnEventCount; i++) {
            int index = (returnEventIndex - returnEventCount + i + returnEvents.length) % returnEvents.length;
            out.append("\n").append(returnEvents[index]);
        }
        out.append("\nRetour — relevés pendant 10 secondes :");
        for (int i = 0; i < returnSecondCount; i++) out.append("\n").append(returnSeconds[i]);
        out.append("\nHistorique (120 dernières secondes au premier plan) :");
        for (int i = 0; i < traceCount; i++) {
            int index = (traceIndex - traceCount + i + trace.length) % trace.length;
            out.append("\n").append(trace[index]);
        }
        out.append("\nMesures de préparation de frame, pas présentation écran. Démarrage hors lanceur ; premier son non mesuré. La réception du pont n'est pas un accusé Spotify.");
        out.append(PreviewPlayerMode.diagnosticReport());
        out.append(PreviewPlayerVolume.diagnosticReport());
        out.append(PreviewPlayerTiles.diagnosticReport());
        return out.toString();
    }
    // User report (1022359): the bridge line needed three openings (probe, retry, result). Probe now, read the
    // retry result 3 s later, then show; the report text itself is unchanged.
    public void showDiagnostics() {
        final Activity a = activity.get(); if (a == null) return;
        // Read-only: send the page probe, then show once its own answer is in (5 s at most), so the
        // bridge line describes the page now, not the previous opening.
        final int seq = bridgeSeq; report();
        final long until = now() + 5000;
        handler.postDelayed(new Runnable() { public void run() {
            if (bridgeSeq == seq && now() < until) { handler.postDelayed(this, 150); return; }
            showDiagnosticsNow();
        }}, 150);
    }
    private int bridgeSeq;
    private String pageFlags = "non relevé", menuFns = "non relevé", rowKeys = "aucune ligne vue";
    private String hotfixFlags() {
        try {
            Activity a = activity.get(); if (a == null) return "—";
            java.io.File f = new java.io.File(a.getFilesDir(), "hotfixes/spotify_bridge.js");
            if (!f.exists()) return "absent";
            String js = new String(readAll(new java.io.FileInputStream(f)), "UTF-8");
            // Code shape only (downloaded script text, no account data): start, end and how much looks like JS.
            String head = js.substring(0, Math.min(80, js.length())).replaceAll("\\s+", " ");
            String tail = js.substring(Math.max(0, js.length() - 40)).replaceAll("\\s+", " ");
            int fn = js.split("function", -1).length - 1, win = js.split("window\\.", -1).length - 1;
            return f.length() + " o ; " + flagsSetTrue(js) + " ; début=[" + head + "] ; fin=[" + tail + "] ; function=" + fn + " ; window.=" + win;
        } catch (Throwable e) { return "non lisible (" + e.getClass().getSimpleName() + ")"; }
    }
    static byte[] readAll(java.io.InputStream in) throws java.io.IOException {
        try { java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream(); byte[] b = new byte[16384]; int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n); return buf.toByteArray(); } finally { in.close(); }
    }
    static String flagsSetTrue(String js) {
        java.util.TreeSet<String> names = new java.util.TreeSet<String>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("window\\.(__sf[A-Za-z0-9_]*)\\s*=\\s*(?:!0|true)\\b").matcher(js);
        while (m.find() && names.size() < 60) names.add(m.group(1));
        StringBuilder b = new StringBuilder(); for (String n : names) b.append(b.length() == 0 ? "" : ",").append(n);
        return names.isEmpty() ? "aucun" : b.toString();
    }
    private void showDiagnosticsNow() {
        final Activity a = activity.get(); if (a == null || a.isFinishing()) return;
        final String report = report();
        new AlertDialog.Builder(a).setTitle("Diagnostic Preview").setMessage(report)
            .setPositiveButton("Copier", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int which) {
                    Object service = a.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (service instanceof ClipboardManager) ((ClipboardManager) service).setPrimaryClip(ClipData.newPlainText("Diagnostic Preview", report));
                }
            }).setNegativeButton("Fermer", null).show();
    }
}
