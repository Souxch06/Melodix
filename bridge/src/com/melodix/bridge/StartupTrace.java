package com.melodix.bridge;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.ApplicationExitInfo;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.provider.MediaStore;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * Persistent start-up diagnostics. It replaces the behaviour that the inherited NativeCrashGuard was meant to have (every
 * condition of that class is inverted, so it never installed, stored or read anything).
 *
 * What it keeps, in files.dir/startup-trace (private to the app):
 *   run.log          the CURRENT run: a header, one line per start-up step reached, recorded exceptions, "end ready".
 *                    Every line is appended and fsync'ed, so a kill right after a step does not lose it.
 *   run.prev.log     the run before, kept for forensics.
 *   report.txt       the last report worth showing (plain text); report.prev.txt the one before it. A report is written
 *                    once per abnormal run, never replaced by an empty one, and shown until the user closes it.
 *   state.txt        the newest system exit record already analysed.
 *
 * What it detects at the next start: an uncaught Java exception (written by the handler before the process dies), a run
 * that never reached "ready", and, on Android 11+, the reason the system gave for the death of earlier processes
 * (ApplicationExitInfo: Java crash, native crash with its tombstone text, ANR, killed...). The last one is the only way for
 * the app to learn about a native crash or a process kill.
 *
 * Limits, stated plainly: nothing here runs before the first provider's onCreate (class loading and the Application
 * constructor come earlier); an uncaught-exception handler is not called for a native crash or a kill, and the log then
 * stops at the last step written; a device older than Android 11 has no exit records; the toast shown at start is the only
 * thing visible if the process dies right after. Every public method swallows its own failures: a diagnostic must not be the
 * reason the app does not start. It never swallows the app's exceptions: record() only stores them and the handler always
 * hands the original exception to the previous handler.
 */
public final class StartupTrace {
    static final String DIR = "startup-trace";
    static final String RUN = "run.log";
    static final String RUN_PREV = "run.prev.log";
    static final String REPORT = "report.txt";
    static final String REPORT_PREV = "report.prev.txt";
    static final String STATE = "state.txt";
    static final String UNSEEN = "state=unseen";
    static final String SEEN = "state=seen";

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int MAX_FRAMES = 30;
    private static final int MAX_LINE = 400;
    private static final int MAX_RUN_LINES = 400;
    private static final int MAX_REPORT = 6000;
    private static final int MAX_NOTES = 20;
    private static final long MAX_LOG_BYTES = 128 * 1024;

    // ---- seams for tests ---------------------------------------------------------------------------------------------

    /** One record of the system's list of earlier process deaths (ApplicationExitInfo). */
    static final class Exit {
        final long timestamp;
        final int pid;
        final int reason;
        final String description;
        final int status;
        final String trace;

        Exit(long timestamp, int pid, int reason, String description, int status, String trace) {
            this.timestamp = timestamp;
            this.pid = pid;
            this.reason = reason;
            this.description = description == null ? "" : description;
            this.status = status;
            this.trace = trace == null ? "" : trace;
        }
    }

    interface ExitSource {
        List<Exit> recent(Context context);
    }

    static ExitSource exitSource = new PlatformExitSource();

    // ---- state -------------------------------------------------------------------------------------------------------

    private static final ReentrantLock LOCK = new ReentrantLock();
    private static volatile boolean installed;
    private static volatile boolean ready;
    private static volatile File dir;
    private static volatile Context appContext;
    private static volatile Thread.UncaughtExceptionHandler previousHandler;
    private static final Set<String> stepsDone = new HashSet<String>();
    private static String lastStep = "";
    private static int recorded;
    private static String announcement;
    private static volatile boolean surfaced;
    private static volatile boolean ioProblemShown;
    /** Why the diagnostic itself could not work, shown to the user instead of being swallowed. */
    private static volatile String failure;

    static final String CHANNEL = "melodix_diagnostic";
    static final int NOTIFICATION_ID = 7314;
    static final String POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS";
    private static final String TAG = "MelodixTrace";

    private StartupTrace() { }

    // ---- public API --------------------------------------------------------------------------------------------------

    /**
     * Earliest entry point (a ContentProvider's onCreate): starts the run, installs the handler, analyses the last run and
     * SHOWS the result at once. The result is shown here, not later in Application.onCreate or in an activity, because the
     * providers that run after this one (Firebase, AndroidX Startup...) and the first lines of Application.onCreate can
     * themselves be what fails: a report that waits for them is never seen.
     */
    public static void early(Context context) {
        try {
            begin(context, "provider-init");
            surface(context);
        } catch (Throwable t) {
            fail(context, t);
        }
    }

    /** Application.onCreate (through NativeCrashGuard.install): the same, once; shows the result if nothing did yet. */
    public static void install(Context context) {
        try {
            begin(context, "application-start");
            surface(context);
        } catch (Throwable t) {
            fail(context, t);
        }
    }

    /** Persists that a start-up step was reached. Each step is written once per run; nothing is written after "ready". */
    public static void stage(String step) {
        try {
            if (step == null || dir == null || ready) return;
            String name = clean(step, 80);
            LOCK.lock();
            try {
                if (ready || !stepsDone.add(name)) return;
                lastStep = name;
                if (!append(new File(dir, RUN), "s " + sinceProcessStart() + " " + name)) ioProblem();
                if ("ready".equals(name)) {
                    append(new File(dir, RUN), "end ready");
                    ready = true;
                }
            } finally {
                LOCK.unlock();
            }
        } catch (Throwable ignored) {
            // see early()
        }
    }

    /** Stores an exception that the app caught and chose to report (it is shown at the next start, like a crash). */
    public static void record(Throwable error) {
        try {
            if (error == null || dir == null) return;
            LOCK.lock();
            try {
                if (recorded >= MAX_NOTES) return;
                recorded++;
                StringBuilder b = new StringBuilder();
                b.append("r ").append(System.currentTimeMillis()).append(' ').append(describe(error)).append('\n');
                appendFrames(b, error, "rf ", 12);
                append(new File(dir, RUN), b.toString().trim());
            } finally {
                LOCK.unlock();
            }
        } catch (Throwable ignored) {
            // see early()
        }
    }

    /** Stores a free-text note as a recorded problem (the inherited write(String) entry point). */
    public static void write(String text) {
        try {
            if (text == null || dir == null) return;
            LOCK.lock();
            try {
                if (recorded >= MAX_NOTES) return;
                recorded++;
                append(new File(dir, RUN), "r " + System.currentTimeMillis() + " " + clean(redact(text), MAX_LINE));
            } finally {
                LOCK.unlock();
            }
        } catch (Throwable ignored) {
            // see early()
        }
    }

    /** The first 1200 characters of a stack trace, with secrets removed (never null). */
    public static String excerpt(Throwable error) {
        try {
            if (error == null) return "";
            String s = redact(stackText(error, MAX_FRAMES));
            return s.length() > 1200 ? s.substring(0, 1200) : s;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Shows the pending report (if any) in a dialog and copies it to the clipboard. It does NOT stop the start: it returns
     * false, because a blank screen behind the dialog is what a crash already looks like to the user. The report stays
     * "unseen" until the user closes the dialog, so a crash right after still leaves it for the next start.
     */
    public static boolean showLastReport(final Activity activity) {
        try {
            final File root = dir;
            if (activity == null || root == null) return false;
            final String text = pendingReport(root);
            if (text == null) return false;
            copy(activity, text);
            AlertDialog.Builder b = new AlertDialog.Builder(activity);
            b.setTitle("Dernier plantage Melodix");
            b.setMessage(text);
            b.setPositiveButton("Fermer", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) { markSeen(root); }
            });
            b.setNeutralButton("Copier", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) { copy(activity, text); markSeen(root); }
            });
            b.setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override public void onCancel(DialogInterface d) { markSeen(root); }
            });
            b.show();
        } catch (Throwable ignored) {
            // see early()
        }
        return false;
    }

    /** The small "diag" toast of the inherited design, so that a screenshot shows which build and stage. */
    public static void showLaunchMarker(Activity activity) {
        try {
            if (activity != null) Toast.makeText(activity, "Melodix diag-6 : demarrage", Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
            // see early()
        }
    }

    /** The text of the pending (unseen) report, or null. */
    public static String lastReport() {
        try {
            File root = dir;
            return root == null ? null : pendingReport(root);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** The last step written by this run (empty before the first). */
    public static String lastStage() { return lastStep; }

    // ---- named steps for the call sites in the app's smali (no register is needed to call these) -------------------------

    public static void andBridgeInit() { stage("andbridge-init"); }
    public static void firebaseInit() { stage("firebase-init"); }
    public static void cookieManagerInit() { stage("cookiemanager-init"); }
    public static void activityCreateStart() { stage("activity-create-start"); }
    public static void activityCreated() { stage("activity-created"); }
    public static void contentViewStart() { stage("setcontentview-start"); }
    public static void layoutReady() { stage("layout-ready"); }
    public static void viewsReady() { stage("views-ready"); }
    public static void webViewCreated() { stage("webview-created"); }
    public static void pageStarted() { stage("page-started"); }
    public static void shellInject() { stage("shell-inject"); }
    public static void pageFinished() { stage("page-finished"); }
    public static void signatureStart() { stage("signature-start"); }
    public static void signatureDone() { stage("signature-done"); }
    public static void appInitDone() { stage("app-init-done"); }
    public static void firebaseSectionDone() { stage("firebase-section-done"); }
    public static void prefsStart() { stage("prefs-start"); }
    public static void activityInitStart() { stage("activity-init-start"); }
    public static void activityInitSuperDone() { stage("activity-init-super-done"); }
    public static void settingsInitStart() { stage("settings-init-start"); }
    public static void settingsCreateStart() { stage("settings-create-start"); }

    // ---- start of a run ----------------------------------------------------------------------------------------------

    private static void begin(Context context, String firstStep) throws IOException {
        if (context == null) return;
        if (installed) {
            stage(firstStep);
            return;
        }
        LOCK.lock();
        try {
            if (installed) {
                stage(firstStep);
                return;
            }
            Context app = context.getApplicationContext() == null ? context : context.getApplicationContext();
            appContext = app;
            File root = new File(app.getFilesDir(), DIR);
            if (!root.isDirectory() && !root.mkdirs()) {
                failure = "dossier du journal impossible à créer : " + root.getPath();
                return;
            }
            dir = root;
            installed = true;
            ready = false;
            surfaced = false;
            ioProblemShown = false;
            stepsDone.clear();
            recorded = 0;
            lastStep = "";
            if (!selfCheck(root)) failure = "écriture ou relecture impossible dans " + root.getPath();
            announcement = analysePreviousRun(app, root);
            startRun(app, root);
            installHandler();
            stage(firstStep);
            stage("handler-installed");
        } finally {
            LOCK.unlock();
        }
    }

    private static void startRun(Context app, File root) {
        File run = new File(root, RUN);
        File prev = new File(root, RUN_PREV);
        if (run.exists()) {
            if (prev.exists() && !prev.delete()) { /* replaced by the rename below or by the copy fallback */ }
            if (!run.renameTo(prev)) copyFile(run, prev);
        }
        String id = System.currentTimeMillis() + "-" + Process.myPid();
        String header = "run id=" + id + " pid=" + Process.myPid() + " start=" + System.currentTimeMillis()
                + " sdk=" + Build.VERSION.SDK_INT + " app=" + versionOf(app) + " device=" + clean(Build.MANUFACTURER + " " + Build.MODEL, 60);
        replace(run, header);
    }

    private static void installHandler() {
        Thread.UncaughtExceptionHandler current = Thread.getDefaultUncaughtExceptionHandler();
        if (current instanceof Handler) return;
        previousHandler = current;
        Thread.setDefaultUncaughtExceptionHandler(new Handler(current));
    }

    /** Records the fatal exception durably, then hands it to whoever was installed before. */
    static final class Handler implements Thread.UncaughtExceptionHandler {
        private final Thread.UncaughtExceptionHandler delegate;

        Handler(Thread.UncaughtExceptionHandler delegate) { this.delegate = delegate; }

        @Override public void uncaughtException(Thread thread, Throwable error) {
            boolean locked = false;
            try {
                locked = LOCK.tryLock(1, TimeUnit.SECONDS);
                File root = dir;
                if (root != null && error != null) {
                    StringBuilder b = new StringBuilder();
                    b.append("x ").append(System.currentTimeMillis()).append(" thread=")
                            .append(clean(thread == null ? "?" : thread.getName(), 60)).append(" step=").append(lastStep)
                            .append(" | ").append(describe(error)).append('\n');
                    appendFrames(b, error, "f ", MAX_FRAMES);
                    Throwable cause = error.getCause();
                    for (int depth = 0; cause != null && cause != error && depth < 3; depth++) {
                        b.append("c ").append(describe(cause)).append('\n');
                        appendFrames(b, cause, "cf ", 8);
                        cause = cause.getCause();
                    }
                    append(new File(root, RUN), b.toString().trim());
                }
            } catch (Throwable ignored) {
                // the crash path must not change because logging failed
            } finally {
                if (locked) LOCK.unlock();
            }
            if (delegate != null) {
                delegate.uncaughtException(thread, error);
            } else {
                Process.killProcess(Process.myPid());
            }
        }
    }

    // ---- analysis of the previous run --------------------------------------------------------------------------------

    /** What a previous run's file says. */
    static final class Run {
        String id = "";
        int pid = -1;
        long start;
        String app = "?";
        String device = "?";
        int sdk;
        final List<String> steps = new ArrayList<String>();
        boolean ready;
        boolean fatal;
        String fatalLine = "";
        String fatalMeta = "";
        final List<String> frames = new ArrayList<String>();
        final List<String> causes = new ArrayList<String>();
        final List<String> notes = new ArrayList<String>();
    }

    static Run parse(File file) {
        if (file == null || !file.isFile() || file.length() == 0) return null;
        String text = readText(file, MAX_LOG_BYTES);
        if (text == null) return null;
        Run run = null;
        int lines = 0;
        for (String line : text.split("\n")) {
            if (++lines > MAX_RUN_LINES) break;
            if (line.startsWith("run ")) {
                run = new Run();
                run.id = field(line, "id=");
                run.pid = parseInt(field(line, "pid="), -1);
                run.start = parseLong(field(line, "start="), 0);
                run.sdk = parseInt(field(line, "sdk="), 0);
                run.app = field(line, "app=");
                int at = line.indexOf(" device=");
                run.device = at < 0 ? "?" : line.substring(at + 8);
            } else if (run == null) {
                continue;
            } else if (line.startsWith("s ")) {
                String[] p = line.split(" ", 3);
                if (p.length == 3) run.steps.add(p[2] + " (+" + p[1] + " ms)");
            } else if (line.equals("end ready")) {
                run.ready = true;
            } else if (line.startsWith("x ")) {
                run.fatal = true;
                int bar = line.indexOf(" | ");
                run.fatalLine = bar < 0 ? line.substring(2) : line.substring(bar + 3);
                String meta = bar < 0 ? "" : line.substring(2, bar);
                int space = meta.indexOf(' ');
                run.fatalMeta = space < 0 ? meta : meta.substring(space + 1);   // without the epoch
            } else if (line.startsWith("f ") && run.frames.size() < MAX_FRAMES) {
                run.frames.add(line.substring(2));
            } else if (line.startsWith("c ") && run.causes.size() < 3) {
                run.causes.add(line.substring(2));
            } else if (line.startsWith("r ") && run.notes.size() < MAX_NOTES) {
                run.notes.add(line.substring(2));
            }
        }
        return run;
    }

    /** Writes report.txt when the previous run, or the system's exit records, show something worth reporting. */
    private static String analysePreviousRun(Context app, File root) {
        Run run = parse(new File(root, RUN));
        List<Exit> exits = new ArrayList<Exit>();
        try {
            List<Exit> all = exitSource.recent(app);
            if (all != null) exits.addAll(all);
        } catch (RuntimeException ignored) {
            // no exit records on this device
        }
        long seenUpTo = parseLong(stateValue(root, "exitTs"), 0);
        long newest = seenUpTo;
        for (Exit e : exits) newest = Math.max(newest, e.timestamp);

        Exit mine = null;
        if (run != null) {
            for (Exit e : exits) if (e.pid == run.pid && e.timestamp >= run.start - 5000) { mine = e; break; }
        }
        List<Exit> orphans = new ArrayList<Exit>();
        for (Exit e : exits) {
            if (e.timestamp <= seenUpTo || e == mine || !isCrashLike(e.reason)) continue;
            if (run != null && e.pid == run.pid) continue;
            if (orphans.size() < 3) orphans.add(e);
        }

        String report = null;
        if (run != null && worthReporting(run, mine)) report = buildRunReport(run, mine);
        if (!orphans.isEmpty()) report = (report == null ? "" : report + "\n\n") + buildOrphanReport(orphans, run == null);
        if (newest > seenUpTo) writeState(root, "exitTs=" + newest);
        if (report == null || report.trim().length() == 0) return null;
        if (report.length() > MAX_REPORT) report = report.substring(0, MAX_REPORT) + "\n[...]";
        storeReport(root, report, run == null ? "" : run.id);
        return "Melodix a plante : " + firstLine(report);
    }

    static boolean worthReporting(Run run, Exit exit) {
        boolean crashReason = exit != null && isCrashLike(exit.reason);
        if (run.fatal || !run.notes.isEmpty() || crashReason) return true;
        if (run.ready) return false;
        if (exit != null && isBenign(exit.reason)) return false;
        return true;
    }

    static boolean isCrashLike(int reason) {
        return reason == 4 /* CRASH */ || reason == 5 /* CRASH_NATIVE */ || reason == 6 /* ANR */ || reason == 7 /* INITIALIZATION_FAILURE */;
    }

    static boolean isBenign(int reason) {
        return reason == 1 /* EXIT_SELF */ || reason == 8 /* PERMISSION_CHANGE */ || reason == 10 /* USER_REQUESTED */ || reason == 11 /* USER_STOPPED */;
    }

    static String reasonName(int reason) {
        switch (reason) {
            case 1: return "EXIT_SELF";
            case 2: return "SIGNALED";
            case 3: return "LOW_MEMORY";
            case 4: return "CRASH";
            case 5: return "CRASH_NATIVE";
            case 6: return "ANR";
            case 7: return "INITIALIZATION_FAILURE";
            case 8: return "PERMISSION_CHANGE";
            case 9: return "EXCESSIVE_RESOURCE_USAGE";
            case 10: return "USER_REQUESTED";
            case 11: return "USER_STOPPED";
            case 12: return "DEPENDENCY_DIED";
            case 13: return "OTHER";
            default: return "UNKNOWN(" + reason + ")";
        }
    }

    private static String buildRunReport(Run run, Exit exit) {
        StringBuilder b = new StringBuilder();
        b.append("Melodix : démarrage interrompu\n");
        b.append("Lancement : ").append(date(run.start)).append(" (processus ").append(run.pid).append(")\n");
        b.append("Version ").append(run.app).append(", Android API ").append(run.sdk).append(", ").append(run.device).append('\n');
        String last = run.steps.isEmpty() ? "aucune (arrêt avant la première étape)" : run.steps.get(run.steps.size() - 1);
        b.append("Dernière étape atteinte : ").append(last).append('\n');
        if (!run.steps.isEmpty()) {
            b.append("Étapes : ");
            for (int i = 0; i < run.steps.size(); i++) b.append(i == 0 ? "" : " > ").append(run.steps.get(i).replaceAll(" \\(\\+.*", ""));
            b.append('\n');
        }
        if (run.fatal) {
            b.append("Cause : exception Java non interceptée\n");
            b.append("Exception : ").append(run.fatalLine).append('\n');
            if (run.fatalMeta.length() > 0) b.append("Contexte : ").append(run.fatalMeta).append('\n');
            if (!run.frames.isEmpty()) b.append("Lieu : ").append(run.frames.get(0)).append('\n');
            for (int i = 0; i < run.frames.size(); i++) b.append("  ").append(run.frames.get(i)).append('\n');
            for (String c : run.causes) b.append("Cause racine : ").append(c).append('\n');
        } else if (exit != null && isCrashLike(exit.reason)) {
            b.append("Cause : arrêt signalé par Android sans exception Java enregistrée\n");
        } else {
            b.append("Cause : aucune exception Java enregistrée (arrêt natif, processus tué par Android, ou fermeture pendant le démarrage)\n");
        }
        for (String n : run.notes) b.append("Problème enregistré : ").append(n).append('\n');
        if (exit != null) appendExit(b, exit);
        return b.toString().trim();
    }

    private static String buildOrphanReport(List<Exit> exits, boolean noRunFile) {
        StringBuilder b = new StringBuilder();
        b.append(noRunFile ? "Melodix : arrêt précédent sans journal de démarrage\n"
                : "Melodix : arrêts précédents sans journal de démarrage\n");
        b.append("Le journal n'existait pas : le processus est mort avant la première étape de cette version, ou avant son installation.\n");
        for (Exit e : exits) {
            b.append("--\n");
            appendExit(b, e);
        }
        return b.toString().trim();
    }

    private static void appendExit(StringBuilder b, Exit e) {
        b.append("Android : ").append(reasonName(e.reason)).append(" (code ").append(e.reason).append("), processus ").append(e.pid)
                .append(", ").append(date(e.timestamp)).append(", statut ").append(e.status).append('\n');
        if (e.description.length() > 0) b.append("Description Android : ").append(clean(redact(e.description), 300)).append('\n');
        if (e.trace.length() > 0) b.append("Trace Android : ").append(clean(redact(e.trace), 1500)).append('\n');
    }

    // ---- report storage ----------------------------------------------------------------------------------------------

    /** report.txt keeps the newest report; the previous one moves to report.prev.txt; a report of the same run is replaced. */
    static void storeReport(File root, String text, String runId) {
        File current = new File(root, REPORT);
        String body = UNSEEN + "\nrun=" + runId + "\n" + text;
        if (current.isFile()) {
            String old = readText(current, MAX_LOG_BYTES);
            boolean sameRun = old != null && runId.length() > 0 && old.contains("\nrun=" + runId + "\n");
            if (!sameRun && old != null && old.trim().length() > 0) replace(new File(root, REPORT_PREV), old);
        }
        replace(current, body);
    }

    static String pendingReport(File root) {
        File f = new File(root, REPORT);
        if (!f.isFile()) return null;
        String all = readText(f, MAX_LOG_BYTES);
        if (all == null || !all.startsWith(UNSEEN)) return null;
        int at = all.indexOf('\n', all.indexOf('\n') + 1);
        String text = at < 0 ? "" : all.substring(at + 1).trim();
        return text.length() == 0 ? null : text;
    }

    static void markSeen(File root) {
        try {
            File f = new File(root, REPORT);
            String all = readText(f, MAX_LOG_BYTES);
            if (all != null && all.startsWith(UNSEEN)) replace(f, SEEN + all.substring(UNSEEN.length()));
            cancelNotification();
        } catch (RuntimeException ignored) {
            // the report simply stays unseen
        }
    }

    private static String stateValue(File root, String key) {
        String s = readText(new File(root, STATE), 4096);
        if (s == null) return "";
        for (String line : s.split("\n")) if (line.startsWith(key + "=")) return line.substring(key.length() + 1).trim();
        return "";
    }

    private static void writeState(File root, String line) { replace(new File(root, STATE), line); }

    // ---- text helpers ------------------------------------------------------------------------------------------------

    private static final Pattern SECRET_PAIR = Pattern.compile("(?i)(authorization|bearer|cookie|set-cookie|token|sp_dc|sp_key|password|passwd|secret|api[_-]?key|access[_-]?token|refresh[_-]?token)(\\s*[=:]\\s*|\\s+)[^\\s,;\"')]+");
    private static final Pattern LONG_TOKEN = Pattern.compile("[A-Za-z0-9_\\-+/=]{32,}");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");
    private static final Pattern QUERY = Pattern.compile("\\?[^\\s)\"']{3,}");

    /** Removes what must not leave the phone in a report: credentials, long tokens, e-mail addresses, URL queries. */
    static String redact(String text) {
        if (text == null) return "";
        String s = SECRET_PAIR.matcher(text).replaceAll("$1=***");
        s = EMAIL.matcher(s).replaceAll("***@***");
        s = QUERY.matcher(s).replaceAll("?...");
        s = LONG_TOKEN.matcher(s).replaceAll("***");
        return s;
    }

    private static String describe(Throwable t) {
        String message = t.getMessage();
        return t.getClass().getName() + (message == null ? "" : ": " + clean(redact(message), 300));
    }

    private static void appendFrames(StringBuilder b, Throwable t, String prefix, int max) {
        StackTraceElement[] frames = t.getStackTrace();
        for (int i = 0; frames != null && i < frames.length && i < max; i++) b.append(prefix).append(frames[i]).append('\n');
    }

    private static String stackText(Throwable t, int max) {
        StringBuilder b = new StringBuilder(describe(t)).append('\n');
        appendFrames(b, t, "  at ", max);
        return b.toString();
    }

    private static String clean(String s, int max) {
        if (s == null) return "";
        String one = s.replace('\n', ' ').replace('\r', ' ').trim();
        return one.length() > max ? one.substring(0, max) : one;
    }

    /** The toast is the only thing seen if the process dies right after the start: the step, then the exception or Android's reason. */
    private static String firstLine(String report) {
        StringBuilder b = new StringBuilder();
        for (String line : report.split("\n")) {
            if (line.startsWith("Dernière étape") || line.startsWith("Exception :") || line.startsWith("Android :")) {
                if (b.length() > 0) b.append(" | ");
                b.append(clean(line, 160));
                if (b.length() > 230) break;
            }
        }
        return b.length() == 0 ? clean(report, 200) : clean(b.toString(), 240);
    }

    private static String field(String line, String key) {
        int at = line.indexOf(key);
        if (at < 0) return "";
        int end = line.indexOf(' ', at + key.length());
        return line.substring(at + key.length(), end < 0 ? line.length() : end);
    }

    private static int parseInt(String s, int fallback) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    private static long parseLong(String s, long fallback) {
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    private static String date(long millis) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(millis));
    }

    private static String versionOf(Context app) {
        try {
            PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? String.valueOf(info.getLongVersionCode()) : String.valueOf(info.versionCode);
        } catch (Exception e) {
            return "?";
        }
    }

    private static long sinceProcessStart() {
        long start = Build.VERSION.SDK_INT >= 24 ? Process.getStartElapsedRealtime() : 0;
        return Math.max(0, SystemClock.elapsedRealtime() - start);
    }

    private static void copy(Context context, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Melodix crash", text));
        } catch (RuntimeException ignored) {
            // the dialog still shows the text
        }
    }

    // ---- files -------------------------------------------------------------------------------------------------------

    /** Appends one or more lines and forces them to disk before returning. False (and the reason kept) when it could not. */
    static boolean append(File file, String lines) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(file, true);
            out.write((lines + "\n").getBytes(UTF8));
            out.getFD().sync();
            return true;
        } catch (IOException e) {
            ioFailure = e.getClass().getSimpleName() + ": " + clean(e.getMessage(), 120);
            return false;
        } finally {
            close(out);
        }
    }

    /** Replaces a file atomically: write a temporary file, force it to disk, rename it over the target. */
    static boolean replace(File file, String text) {
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp, false);
            out.write((text.endsWith("\n") ? text : text + "\n").getBytes(UTF8));
            out.getFD().sync();
            out.close();
            out = null;
            if (!tmp.renameTo(file)) {
                if (file.exists() && !file.delete()) return false;
                if (!tmp.renameTo(file)) copyFile(tmp, file);
            }
            return true;
        } catch (IOException e) {
            ioFailure = e.getClass().getSimpleName() + ": " + clean(e.getMessage(), 120);
            return false;
        } finally {
            close(out);
        }
    }

    private static volatile String ioFailure;

    /** Writes a small file and reads it back: the one way to know, at the start, that the trace can really be kept. */
    private static boolean selfCheck(File root) {
        File canary = new File(root, "selfcheck.txt");
        String value = "ok " + System.currentTimeMillis();
        if (!replace(canary, value)) return false;
        String back = readText(canary, 256);
        return back != null && back.trim().equals(value);
    }

    // ---- what the user sees ------------------------------------------------------------------------------------------

    /**
     * Once per process, as early as possible: a toast (the system keeps it on screen even if this process dies right
     * after), a notification with the full report (it stays in the shade, readable without the app), and the diagnostic's
     * own failure if it had one. With nothing to report it still shows a short proof that the trace is running: the absence
     * of that proof at launch means the process died before any Melodix code.
     */
    private static void surface(Context context) {
        if (surfaced || context == null) return;
        surfaced = true;
        Context app = appContext != null ? appContext : context;
        String problem = failure;
        String text = announcement;
        announcement = null;
        File root = dir;
        String pending = root == null ? null : pendingReport(root);
        if (problem != null) {
            toast(app, "Melodix diag : suivi impossible : " + problem, Toast.LENGTH_LONG);
            Log.e(TAG, "trace unavailable: " + problem);
        } else if (text != null) {
            toast(app, text, Toast.LENGTH_LONG);
        } else if (pending != null) {
            toast(app, "Melodix : un rapport de plantage est en attente (notification)", Toast.LENGTH_LONG);
        } else {
            toast(app, "Melodix diag-7 : suivi actif", Toast.LENGTH_SHORT);
        }
        if (pending != null) notifyReport(app, pending);
    }

    /** The diagnostic's own failure: logged, shown, never hidden. The app's own exceptions are never touched here. */
    private static void fail(Context context, Throwable error) {
        try {
            failure = describe(error);
            Log.e(TAG, "trace failed", error);
            surfaced = true;
            toast(context, "Melodix diag : le suivi a échoué : " + failure, Toast.LENGTH_LONG);
        } catch (RuntimeException ignored) {
            // nothing is left to show it with
        }
    }

    private static void ioProblem() {
        if (ioProblemShown) return;
        ioProblemShown = true;
        Context app = appContext;
        String why = ioFailure;
        if (app != null) toast(app, "Melodix diag : écriture du suivi impossible : " + why, Toast.LENGTH_LONG);
    }

    /** A text toast on the main thread; the system, not this process, keeps showing it. */
    private static void toast(final Context context, final String text, final int length) {
        if (context == null) return;
        Runnable show = new Runnable() {
            @Override public void run() {
                try {
                    Toast.makeText(context, text, length).show();
                } catch (RuntimeException e) {
                    Log.w(TAG, "toast refused: " + e);
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) show.run();
        else new android.os.Handler(Looper.getMainLooper()).post(show);   // not Handler: the nested class of that name is ours
    }

    /** The whole report as Téléchargements/melodix-diagnostic.txt: open it in the Files app, copy or share it. */
    private static void saveDownload(Context app, String report) {
        if (Build.VERSION.SDK_INT < 29) return;   // shortcut: older Android needs storage permission, upgrade if needed
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, "melodix-diagnostic.txt");
            values.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
            values.put(MediaStore.Downloads.RELATIVE_PATH, "Download/");
            Uri uri = app.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return;
            java.io.OutputStream out = app.getContentResolver().openOutputStream(uri);
            if (out == null) return;
            try {
                out.write(report.getBytes(UTF8));
            } finally {
                out.close();
            }
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "download copy failed", e);
        }
    }

    /** The full report in the notification shade: readable even when no screen of the app can open. */
    private static void notifyReport(Context app, String report) {
        saveDownload(app, report);
        try {
            if (Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Diagnostic Melodix", NotificationManager.IMPORTANCE_HIGH));
                builder = new Notification.Builder(app, CHANNEL);
            } else {
                builder = new Notification.Builder(app);
            }
            String shown = report.length() > 3000 ? report.substring(0, 3000) + "..." : report;
            builder.setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("Melodix : dernier plantage")
                    .setContentText(firstLine(report))
                    .setStyle(new Notification.BigTextStyle().bigText(shown))
                    .setAutoCancel(true);
            nm.notify(NOTIFICATION_ID, builder.build());
        } catch (RuntimeException e) {
            failure = describe(e);
            Log.e(TAG, "notification failed", e);
            toast(app, "Melodix diag : notification impossible : " + failure, Toast.LENGTH_LONG);
        }
    }

    private static void cancelNotification() {
        try {
            Context app = appContext;
            if (app == null) return;
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFICATION_ID);
        } catch (RuntimeException ignored) {
            // the notification simply stays
        }
    }

    private static void copyFile(File from, File to) {
        String text = readText(from, MAX_LOG_BYTES);
        if (text != null) {
            FileOutputStream out = null;
            try {
                out = new FileOutputStream(to, false);
                out.write(text.getBytes(UTF8));
                out.getFD().sync();
            } catch (IOException ignored) {
                // best effort
            } finally {
                close(out);
            }
        }
    }

    static String readText(File file, long maxBytes) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) > 0 && buffer.size() < maxBytes) buffer.write(chunk, 0, n);
            return new String(buffer.toByteArray(), UTF8);
        } catch (IOException e) {
            return null;
        } finally {
            close(in);
        }
    }

    private static void close(java.io.Closeable c) {
        if (c != null) {
            try { c.close(); } catch (IOException ignored) { /* nothing to do */ }
        }
    }

    // ---- the platform's own exit records -----------------------------------------------------------------------------

    /** ApplicationExitInfo (Android 11+): why earlier processes of this app ended, newest first. */
    static final class PlatformExitSource implements ExitSource {
        @Override public List<Exit> recent(Context context) {
            List<Exit> out = new ArrayList<Exit>();
            if (Build.VERSION.SDK_INT < 30 || context == null) return out;
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return out;
            List<ApplicationExitInfo> infos = am.getHistoricalProcessExitReasons(context.getPackageName(), 0, 16);
            if (infos == null) return out;
            int traced = 0;   // a tombstone read costs I/O: only the three newest native crashes or ANRs
            for (ApplicationExitInfo i : infos) {
                String trace = "";
                if ((i.getReason() == 5 || i.getReason() == 6) && traced < 3) {
                    traced++;
                    trace = printableStrings(i);
                }
                out.add(new Exit(i.getTimestamp(), i.getPid(), i.getReason(), i.getDescription(), i.getStatus(), trace));
            }
            return out;
        }

        /** A native crash's tombstone is binary; its readable strings (signal, abort message, frames) are still useful. */
        private static String printableStrings(ApplicationExitInfo info) {
            InputStream in = null;
            try {
                in = info.getTraceInputStream();
                if (in == null) return "";
                byte[] data = new byte[65536];
                int len = 0, n;
                while (len < data.length && (n = in.read(data, len, data.length - len)) > 0) len += n;
                StringBuilder b = new StringBuilder();
                StringBuilder run = new StringBuilder();
                for (int k = 0; k <= len && b.length() < 1500; k++) {
                    int c = k < len ? data[k] & 0xff : 0;
                    if (c >= 32 && c < 127) {
                        run.append((char) c);
                    } else {
                        if (run.length() >= 6) b.append(run).append(" | ");
                        run.setLength(0);
                    }
                }
                return b.toString();
            } catch (IOException e) {
                return "";
            } finally {
                close(in);
            }
        }
    }

    // ---- for tests ---------------------------------------------------------------------------------------------------

    /** A fresh process: forgets everything held in memory (the files stay, as they would after a real death). */
    static void resetProcessStateForTest() {
        Thread.UncaughtExceptionHandler h = Thread.getDefaultUncaughtExceptionHandler();
        if (h instanceof Handler) Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        installed = false;
        ready = false;
        dir = null;
        appContext = null;
        previousHandler = null;
        lastStep = "";
        recorded = 0;
        announcement = null;
        surfaced = false;
        ioProblemShown = false;
        failure = null;
        ioFailure = null;
        stepsDone.clear();
    }

    static File directoryForTest() { return dir; }

    static String failureForTest() { return failure; }
}
