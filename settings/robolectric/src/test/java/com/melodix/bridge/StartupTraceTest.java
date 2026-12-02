package com.melodix.bridge;

import android.app.AlertDialog;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.ProviderInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * JVM tests (Robolectric) of the start-up trace. "A new process" is simulated by forgetting everything held in memory while
 * keeping the files, which is what a kill leaves behind. They show that the files survive and are read back; they do not
 * show that a phone survives a real kill, and nothing here is a launch of the app on Android.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 30, 33, 34})
public class StartupTraceTest {
    private Context app;
    private File root;
    private Thread.UncaughtExceptionHandler originalHandler;
    private StartupTrace.ExitSource originalSource;
    private final List<StartupTrace.Exit> exits = new ArrayList<StartupTrace.Exit>();

    @Before public void setUp() {
        app = RuntimeEnvironment.getApplication();
        root = new File(app.getFilesDir(), StartupTrace.DIR);
        originalHandler = Thread.getDefaultUncaughtExceptionHandler();
        originalSource = StartupTrace.exitSource;
        StartupTrace.resetProcessStateForTest();
        StartupTrace.exitSource = new StartupTrace.ExitSource() {
            @Override public List<StartupTrace.Exit> recent(Context c) { return new ArrayList<StartupTrace.Exit>(exits); }
        };
    }

    @After public void tearDown() {
        StartupTrace.resetProcessStateForTest();
        Thread.setDefaultUncaughtExceptionHandler(originalHandler);
        StartupTrace.exitSource = originalSource;
    }

    private void newProcess() {
        StartupTrace.resetProcessStateForTest();
    }

    private String run() { return StartupTrace.readText(new File(root, StartupTrace.RUN), 1 << 20); }

    private String report() { return StartupTrace.readText(new File(root, StartupTrace.REPORT), 1 << 20); }

    private int myPid() { return android.os.Process.myPid(); }

    private StartupTrace.Exit exit(int reason, String description, String trace, long at) {
        return new StartupTrace.Exit(at, myPid(), reason, description, 0, trace);
    }

    // ---- the files ---------------------------------------------------------------------------------------------------

    @Test public void stepsAreOnDiskAtOnceAndInOrder() {
        StartupTrace.early(app);
        StartupTrace.install(app);
        StartupTrace.stage("andbridge-init");
        StartupTrace.stage("andbridge-init");   // written once per run
        StartupTrace.stage("firebase-init");
        String text = run();   // read straight from the file: nothing was "closed" or flushed by the test
        assertTrue(text.startsWith("run id="));
        int a = text.indexOf(" provider-init"), c = text.indexOf(" handler-installed");
        int d = text.indexOf(" andbridge-init"), e = text.indexOf(" firebase-init");
        assertTrue("order " + text, a > 0 && a < c && d > c && e > d);
        assertEquals("a repeated step is not written twice", text.indexOf(" andbridge-init"), text.lastIndexOf(" andbridge-init"));
        assertEquals("StartupTrace.lastStage", "firebase-init", StartupTrace.lastStage());
    }

    @Test public void nothingIsWrittenAfterReady() {
        StartupTrace.install(app);
        StartupTrace.stage("ready");
        long size = new File(root, StartupTrace.RUN).length();
        StartupTrace.stage("page-finished");
        StartupTrace.stage("anything");
        assertEquals(size, new File(root, StartupTrace.RUN).length());
        assertTrue(run().contains("end ready"));
    }

    // ---- an abrupt kill, then the next start ------------------------------------------------------------------------------

    @Test public void aKillLeavesTheLastStepAndTheNextStartReportsIt() {
        StartupTrace.install(app);
        StartupTrace.stage("andbridge-init");
        StartupTrace.stage("firebase-init");
        newProcess();   // the process dies here: files stay, memory is gone
        StartupTrace.install(app);
        String text = StartupTrace.lastReport();
        assertNotNull("a report is waiting", text);
        assertTrue(text, text.contains("Dernière étape atteinte : firebase-init"));
        assertTrue(text, text.contains("aucune exception Java enregistrée"));
        String toast = ShadowToast.getTextOfLatestToast();
        assertTrue("the toast of the start announces it: " + toast, toast != null && toast.startsWith("Melodix a plante : Dernière étape atteinte : firebase-init"));
        assertTrue("the dead run is kept for forensics", StartupTrace.readText(new File(root, StartupTrace.RUN_PREV), 1 << 20).contains("firebase-init"));
        assertFalse("the new run starts clean", run().contains("firebase-init"));
    }

    @Test public void theLastStepIsFoundWhicheverStepTheProcessDiedOn() {
        String[] steps = {"andbridge-init", "nativehooks-init", "nativehooks-ready", "firebase-init", "cookiemanager-init",
                "activity-create-start", "activity-created", "signature-ok", "setcontentview-start", "layout-ready", "content-view",
                "views-ready", "webview-created", "page-started", "shell-inject", "page-finished"};
        for (String last : steps) {
            wipe();
            newProcess();
            StartupTrace.install(app);
            for (String s : steps) {
                StartupTrace.stage(s);
                if (s.equals(last)) break;
            }
            newProcess();
            StartupTrace.install(app);
            String text = StartupTrace.lastReport();
            assertNotNull(last, text);
            assertTrue(last + " in: " + text, text.contains("Dernière étape atteinte : " + last + " ("));
        }
    }

    @Test public void aRunThatReachedReadyProducesNoReport() {
        StartupTrace.install(app);
        StartupTrace.stage("ready");
        newProcess();
        StartupTrace.install(app);
        assertNull(StartupTrace.lastReport());
    }

    @Test public void closingTheAppBeforeReadyIsNotACrashWhenAndroidSaysSo() {
        StartupTrace.install(app);
        StartupTrace.stage("page-started");
        newProcess();
        exits.add(exit(10 /* USER_REQUESTED */, "user request after killing", "", System.currentTimeMillis()));
        StartupTrace.install(app);
        assertNull(StartupTrace.lastReport());
    }

    // ---- an uncaught exception ---------------------------------------------------------------------------------------------

    @Test public void theHandlerWritesTheExceptionThenHandsItOver() {
        final List<Throwable> seen = new ArrayList<Throwable>();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) { seen.add(e); }
        });
        StartupTrace.install(app);
        StartupTrace.stage("setcontentview-start");
        Thread.UncaughtExceptionHandler handler = Thread.getDefaultUncaughtExceptionHandler();
        assertTrue(handler instanceof StartupTrace.Handler);
        IllegalStateException boom = new IllegalStateException("layout broke", new NullPointerException("root cause"));
        handler.uncaughtException(Thread.currentThread(), boom);
        assertEquals("the original handler still gets the original exception", 1, seen.size());
        assertSame(boom, seen.get(0));
        String text = run();
        assertTrue(text, text.contains("x ") && text.contains("java.lang.IllegalStateException: layout broke") && text.contains("step=setcontentview-start"));
        newProcess();
        StartupTrace.install(app);
        String report = StartupTrace.lastReport();
        assertNotNull(report);
        assertTrue(report, report.contains("exception Java non interceptée"));
        assertTrue(report, report.contains("java.lang.IllegalStateException: layout broke"));
        assertTrue(report, report.contains("Cause racine : java.lang.NullPointerException: root cause"));
        assertTrue("the class and method of the failing frame", report.contains("Lieu : " + getClass().getName() + ".theHandlerWritesTheExceptionThenHandsItOver"));
    }

    @Test public void theHandlerIsInstalledOnceAndAHandlerInstalledLaterStillReachesIt() {
        final List<String> order = new ArrayList<String>();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) { order.add("system"); }
        });
        StartupTrace.early(app);
        StartupTrace.install(app);   // second call: no second wrapper
        final Thread.UncaughtExceptionHandler ours = Thread.getDefaultUncaughtExceptionHandler();
        assertTrue(ours instanceof StartupTrace.Handler);
        // like PreviewPlayerController.crashCatcher, installed later, wrapping whoever is there
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) { order.add("crashCatcher"); ours.uncaughtException(t, e); }
        });
        Thread.getDefaultUncaughtExceptionHandler().uncaughtException(Thread.currentThread(), new RuntimeException("late"));
        assertEquals(Arrays.asList("crashCatcher", "system"), order);
        assertTrue(run().contains("java.lang.RuntimeException: late"));
    }

    @Test public void aFailingLogDoesNotChangeTheCrashPath() {
        final List<Throwable> seen = new ArrayList<Throwable>();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) { seen.add(e); }
        });
        StartupTrace.install(app);
        deleteDirectory();   // the directory disappears under the handler
        Thread.getDefaultUncaughtExceptionHandler().uncaughtException(Thread.currentThread(), new RuntimeException("still delivered"));
        assertEquals(1, seen.size());
    }

    @Test public void theToastNamesTheStepAndTheExceptionBecauseItIsAllThatIsSeenIfTheProcessDiesAgain() {
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) { /* the system would kill the process here */ }
        });
        StartupTrace.install(app);
        StartupTrace.stage("webview-created");
        Thread.getDefaultUncaughtExceptionHandler().uncaughtException(Thread.currentThread(), new IllegalStateException("bad webview"));
        newProcess();
        StartupTrace.install(app);
        String toast = ShadowToast.getTextOfLatestToast();
        assertTrue(toast, toast.startsWith("Melodix a plante : Dernière étape atteinte : webview-created"));
        assertTrue(toast, toast.contains("Exception : java.lang.IllegalStateException: bad webview"));
        assertTrue("short enough to read", toast.length() < 330);
    }

    // ---- reports: kept, not duplicated, not lost --------------------------------------------------------------------------

    @Test public void theReportStaysUntilTheUserClosesItAndIsNeverShownAgainAfterwards() {
        StartupTrace.install(app);
        StartupTrace.stage("firebase-init");
        newProcess();
        StartupTrace.install(app);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        assertFalse("the start is not blocked by the dialog", StartupTrace.showLastReport(activity));
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        ClipboardManager cm = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
        assertTrue("copied for the user", cm.getPrimaryClip().getItemAt(0).getText().toString().contains("firebase-init"));
        newProcess();   // the app dies again before the user closed the dialog
        StartupTrace.install(app);
        assertNotNull("still pending: it was never closed", StartupTrace.lastReport());
        Activity second = Robolectric.buildActivity(Activity.class).setup().get();
        StartupTrace.showLastReport(second);
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        org.robolectric.shadows.ShadowLooper.idleMainLooper();   // the dialog delivers its button click through the main looper
        assertNull("closed: no longer pending", StartupTrace.lastReport());
        assertTrue("but kept on disk", report().startsWith(StartupTrace.SEEN) && report().contains("démarrage interrompu"));
        StartupTrace.stage("ready");   // this run starts normally
        newProcess();
        StartupTrace.install(app);
        assertNull("a closed report is not shown again", StartupTrace.lastReport());
    }

    @Test public void thePreviousReportIsKeptWhenANewOneIsWritten() {
        StartupTrace.install(app);
        StartupTrace.stage("firebase-init");
        newProcess();
        StartupTrace.install(app);          // report 1 (about run A), run B starts
        StartupTrace.stage("webview-created");
        newProcess();
        StartupTrace.install(app);          // report 2 (about run B), report 1 moves aside
        assertTrue(report().contains("webview-created"));
        String prev = StartupTrace.readText(new File(root, StartupTrace.REPORT_PREV), 1 << 20);
        assertNotNull(prev);
        assertTrue(prev, prev.contains("firebase-init"));
    }

    @Test public void aMissingEmptyOrCorruptRunFileNeverReplacesAGoodReport() {
        StartupTrace.install(app);
        StartupTrace.stage("firebase-init");
        newProcess();
        StartupTrace.install(app);
        String good = report();
        assertTrue(good.contains("firebase-init"));
        String[] bad = {"MISSING", "EMPTY", "\u0000\u0000\u0000", "not a run file\nsomething\n", "s 5 firebase-init\n"};   // the last has no header
        for (String content : bad) {
            newProcess();
            File run = new File(root, StartupTrace.RUN);
            if (content.equals("MISSING")) run.delete();
            else if (content.equals("EMPTY")) truncate(run);
            else StartupTrace.replace(run, content);
            StartupTrace.install(app);
            assertEquals("report kept for run file [" + content.replace("\u0000", "NUL") + "]", good, report());
        }
    }

    @Test public void aTruncatedLastLineIsTolerated() {
        StartupTrace.install(app);
        StartupTrace.stage("firebase-init");
        StartupTrace.append(new File(root, StartupTrace.RUN), "s 99 cookiema");   // the kill cut the next line
        newProcess();
        StartupTrace.install(app);
        String text = StartupTrace.lastReport();
        assertNotNull(text);
        assertTrue(text, text.contains("cookiema") || text.contains("firebase-init"));
    }

    @Test public void exceptionsTheAppRecordedAreReportedEvenForARunThatReachedReady() {
        StartupTrace.install(app);
        StartupTrace.record(new IllegalArgumentException("native shell failed"));
        StartupTrace.write("a free note");
        StartupTrace.stage("ready");
        newProcess();
        StartupTrace.install(app);
        String text = StartupTrace.lastReport();
        assertNotNull(text);
        assertTrue(text, text.contains("java.lang.IllegalArgumentException: native shell failed") && text.contains("a free note"));
    }

    // ---- what Android itself knows -----------------------------------------------------------------------------------------

    @Test public void aNativeCrashReportedByAndroidIsAttachedToTheRunThatDied() {
        StartupTrace.install(app);
        StartupTrace.stage("webview-created");
        newProcess();
        exits.add(exit(5 /* CRASH_NATIVE */, "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)", "libwebviewchromium.so | abort message", System.currentTimeMillis()));
        StartupTrace.install(app);
        String text = StartupTrace.lastReport();
        assertNotNull(text);
        assertTrue(text, text.contains("Android : CRASH_NATIVE"));
        assertTrue(text, text.contains("signal 11 (SIGSEGV)"));
        assertTrue(text, text.contains("libwebviewchromium.so"));
        assertTrue(text, text.contains("Dernière étape atteinte : webview-created"));
    }

    @Test public void aProcessThatDiedBeforeAnyJournalIsReportedFromAndroidsRecordsAndOnlyOnce() {
        exits.add(new StartupTrace.Exit(System.currentTimeMillis() - 1000, 424242, 4 /* CRASH */, "crash", 2, ""));
        StartupTrace.install(app);
        StartupTrace.stage("ready");   // this process starts normally
        String text = StartupTrace.lastReport();
        assertNotNull(text);
        assertTrue(text, text.contains("sans journal de démarrage") && text.contains("CRASH") && text.contains("processus 424242"));
        String once = report();
        newProcess();
        StartupTrace.install(app);     // the same exit record is still listed by Android, but already analysed
        StartupTrace.stage("ready");
        newProcess();
        StartupTrace.install(app);
        assertEquals("the same exit record is not turned into a new report", once, report());
        assertEquals("exactly one section about that process", 1, report().split("processus 424242", -1).length - 1);
        assertFalse("nothing was pushed aside as a duplicate", new File(root, StartupTrace.REPORT_PREV).exists());
    }

    @Test public void benignExitsAndMemoryKillsOfAHealthyRunAreNotReported() {
        for (int reason : new int[] {1, 3, 8, 10, 11, 12, 13}) {
            wipe();
            newProcess();
            exits.clear();
            StartupTrace.install(app);
            StartupTrace.stage("ready");
            newProcess();
            exits.add(exit(reason, "x", "", System.currentTimeMillis()));
            StartupTrace.install(app);
            assertNull("reason " + reason, StartupTrace.lastReport());
        }
    }

    // ---- secrets ---------------------------------------------------------------------------------------------------------

    @Test public void credentialsAndAddressesNeverReachAReport() {
        String secret = "sp_dc=AQCsecretsecretsecretsecretsecretsecret12345";
        StartupTrace.install(app);
        Thread.UncaughtExceptionHandler h = Thread.getDefaultUncaughtExceptionHandler();
        try {
            h.uncaughtException(Thread.currentThread(), new IllegalStateException("login failed for user@example.com with Authorization: Bearer abcdefghijklmnopqrstuvwxyz0123456789ABCDEF, cookie " + secret
                    + " at https://api.example.com/path?token=zzz999&x=1"));
        } catch (RuntimeException ignored) {
            // the previous handler of the test runner may rethrow
        }
        newProcess();
        StartupTrace.install(app);
        String text = StartupTrace.lastReport();
        assertNotNull(text);
        for (String forbidden : new String[] {"user@example.com", "abcdefghijklmnopqrstuvwxyz0123456789ABCDEF", "AQCsecret", "zzz999", "token=zzz"}) {
            assertFalse("report must not contain " + forbidden + ": " + text, text.contains(forbidden));
        }
        assertTrue("the class and a useful part of the message remain", text.contains("java.lang.IllegalStateException: login failed"));
        assertFalse(StartupTrace.excerpt(new RuntimeException("Bearer abcdefghijklmnopqrstuvwxyz0123456789ABCDEF")).contains("abcdefghijklmnopqr"));
    }

    // ---- never a reason for the app not to start -----------------------------------------------------------------------

    @Test public void anUnusableStorageNeverBreaksTheStart() throws Exception {
        File blocker = new File(app.getFilesDir(), StartupTrace.DIR);
        blocker.getParentFile().mkdirs();
        assertTrue(blocker.createNewFile());   // a FILE where the directory should be
        StartupTrace.early(app);
        StartupTrace.install(app);
        StartupTrace.stage("x");
        StartupTrace.record(new RuntimeException("r"));
        StartupTrace.write("w");
        assertNull(StartupTrace.lastReport());
        assertFalse(StartupTrace.showLastReport(Robolectric.buildActivity(Activity.class).setup().get()));
    }

    @Test public void everyEntryPointToleratesNull() {
        StartupTrace.early(null);
        StartupTrace.install(null);
        StartupTrace.stage(null);
        StartupTrace.record(null);
        StartupTrace.write(null);
        assertEquals("", StartupTrace.excerpt(null));
        assertFalse(StartupTrace.showLastReport(null));
        StartupTrace.showLaunchMarker(null);
        StartupTrace.andBridgeInit();   // before any install: nothing to write to, nothing thrown
    }

    @Test public void theNamedStepsWriteTheirOwnNames() {
        StartupTrace.install(app);
        StartupTrace.andBridgeInit(); StartupTrace.firebaseInit(); StartupTrace.cookieManagerInit(); StartupTrace.activityCreateStart();
        StartupTrace.activityCreated(); StartupTrace.contentViewStart(); StartupTrace.layoutReady(); StartupTrace.viewsReady();
        StartupTrace.webViewCreated(); StartupTrace.pageStarted(); StartupTrace.shellInject(); StartupTrace.pageFinished();
        String text = run();
        for (String name : new String[] {"andbridge-init", "firebase-init", "cookiemanager-init", "activity-create-start", "activity-created",
                "setcontentview-start", "layout-ready", "views-ready", "webview-created", "page-started", "shell-inject", "page-finished"}) {
            assertTrue(name + " in " + text, text.contains(" " + name));
        }
    }

    // ---- the early provider and NativeHooks -----------------------------------------------------------------------------

    @Test public void theProviderStartsTheTraceBeforeApplicationOnCreate() {
        ProviderInfo info = new ProviderInfo();
        info.authority = "test.startuptrace";
        StartupTraceProvider provider = Robolectric.buildContentProvider(StartupTraceProvider.class).create(info).get();
        assertNotNull(provider);
        StartupTrace.install(app);   // what Application.onCreate does afterwards
        String text = run();
        assertTrue(text, text.indexOf(" provider-init") > 0 && text.indexOf(" provider-init") < text.indexOf(" handler-installed"));
        assertFalse("application-start is a no-op step once the provider began the run", text.contains(" application-start") && text.indexOf(" application-start") < text.indexOf(" provider-init"));
    }

    @Test public void nativeHooksWritesItsTwoStepsInOrder() throws Exception {
        java.lang.reflect.Field f = NativeHooks.class.getDeclaredField("router");
        f.setAccessible(true);
        f.set(null, null);
        StartupTrace.install(app);
        NativeHooks.init(app);
        String text = run();
        assertTrue(text, text.indexOf(" nativehooks-init") > 0 && text.indexOf(" nativehooks-init") < text.indexOf(" nativehooks-ready"));
    }

    @Test public void theSystemRecordsCanBeReadOnEveryApiLevelWithoutFailing() {
        List<StartupTrace.Exit> list = new StartupTrace.PlatformExitSource().recent(app);
        assertNotNull(list);
    }

    // ---- what the user can see, and when (the reason 1022514 showed nothing) -------------------------------------------------

    private Notification postedNotification() {
        NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        return org.robolectric.Shadows.shadowOf(nm).getNotification(StartupTrace.NOTIFICATION_ID);
    }

    private void allowNotifications(boolean allowed) {
        org.robolectric.shadows.ShadowApplication shadow = org.robolectric.Shadows.shadowOf((android.app.Application) app);
        if (allowed) shadow.grantPermissions(StartupTrace.POST_NOTIFICATIONS);
        else shadow.denyPermissions(StartupTrace.POST_NOTIFICATIONS);
    }

    /** A first process that dies on an exception after a few steps, then returns the file state a second process starts from. */
    private void aProcessThatCrashedAfter(String step) {
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) { /* the system would kill the process here */ }
        });
        StartupTrace.early(app);
        StartupTrace.stage(step);
        Thread.getDefaultUncaughtExceptionHandler().uncaughtException(Thread.currentThread(), new IllegalStateException("provider exploded"));
        newProcess();
    }

    @Test public void theFirstProviderShowsTheLastCrashWithoutAnythingElseRunning() {
        allowNotifications(true);
        aProcessThatCrashedAfter("provider-init");
        // the second process gets as far as the first provider only: no Application.onCreate, no activity
        StartupTrace.early(app);
        String toast = ShadowToast.getTextOfLatestToast();
        assertTrue("visible at once: " + toast, toast != null && toast.startsWith("Melodix a plante :") && toast.contains("provider exploded"));
        Notification n = postedNotification();
        assertNotNull("and kept in the notification shade", n);
        String text = String.valueOf(n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        assertTrue(text, text.contains("Exception : java.lang.IllegalStateException: provider exploded") && text.contains("Dernière étape atteinte"));
        assertEquals("Melodix : dernier plantage", String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TITLE)));
    }

    @Test public void withNothingToReportTheStartStillShowsAProofThatTheTraceRuns() {
        StartupTrace.early(app);
        assertEquals("Melodix diag-7 : suivi actif", ShadowToast.getTextOfLatestToast());
        assertNull("and no notification", postedNotification());
        int toasts = ShadowToast.shownToastCount();
        StartupTrace.install(app);   // Application.onCreate: nothing is shown a second time
        assertEquals(toasts, ShadowToast.shownToastCount());
    }

    @Test public void aStartWithOnlyApplicationOnCreateStillShowsTheReport() {
        aProcessThatCrashedAfter("firebase-init");
        StartupTrace.install(app);   // no provider ran first (e.g. a build without it)
        assertTrue(ShadowToast.getTextOfLatestToast(), ShadowToast.getTextOfLatestToast().startsWith("Melodix a plante :"));
    }

    @Test public void theNotificationNeedsThePermissionOnAndroid13AndThenTheToastIsTheFallback() {
        allowNotifications(false);
        aProcessThatCrashedAfter("firebase-init");
        StartupTrace.early(app);
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("Melodix a plante :"));
        if (android.os.Build.VERSION.SDK_INT >= 33) assertNull("no permission, no notification", postedNotification());
        else assertNotNull("before Android 13 no permission is needed", postedNotification());
    }

    @Test public void closingTheReportAlsoRemovesTheNotification() {
        allowNotifications(true);
        aProcessThatCrashedAfter("firebase-init");
        StartupTrace.early(app);
        assertNotNull(postedNotification());
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        StartupTrace.showLastReport(activity);
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertNull(postedNotification());
        assertNull(StartupTrace.lastReport());
    }

    @Test public void aReportWaitingFromAnEarlierStartIsAnnouncedAgainUntilItIsClosed() {
        allowNotifications(true);
        aProcessThatCrashedAfter("firebase-init");
        StartupTrace.early(app);
        StartupTrace.stage("ready");
        newProcess();
        StartupTrace.early(app);   // the user never opened the dialog
        assertEquals("Melodix : un rapport de plantage est en attente (notification)", ShadowToast.getTextOfLatestToast());
        assertNotNull(postedNotification());
    }

    // ---- the diagnostic's own failures are shown, never swallowed -----------------------------------------------------------

    @Test public void aLogDirectoryThatCannotBeCreatedIsShown() throws Exception {
        File blocker = new File(app.getFilesDir(), StartupTrace.DIR);
        blocker.getParentFile().mkdirs();
        assertTrue(blocker.createNewFile());   // a FILE where the directory should be
        StartupTrace.early(app);
        String toast = ShadowToast.getTextOfLatestToast();
        assertTrue(toast, toast.startsWith("Melodix diag : suivi impossible : dossier du journal impossible à créer"));
        assertNotNull(StartupTrace.failureForTest());
    }

    @Test public void aStorageThatCannotBeWrittenAndReadBackIsDetectedAtTheStart() {
        File canary = new File(root, "selfcheck.txt");
        assertTrue(canary.mkdirs());                       // the canary path is a non-empty directory: no write can replace it
        try { assertTrue(new File(canary, "x").createNewFile()); } catch (java.io.IOException e) { throw new AssertionError(e); }
        StartupTrace.early(app);
        String toast = ShadowToast.getTextOfLatestToast();
        assertTrue(toast, toast.startsWith("Melodix diag : suivi impossible : écriture ou relecture impossible"));
    }

    @Test public void aWriteThatFailsDuringTheRunIsShownOnceNotForEveryStep() {
        StartupTrace.early(app);
        File run = new File(root, StartupTrace.RUN);
        assertTrue(run.delete());
        assertTrue(run.mkdirs());                          // the log can no longer be appended to
        StartupTrace.stage("a-step");
        String toast = ShadowToast.getTextOfLatestToast();
        assertTrue(toast, toast.startsWith("Melodix diag : écriture du suivi impossible"));
        int toasts = ShadowToast.shownToastCount();
        StartupTrace.stage("another-step");
        assertEquals("once, not once per step", toasts, ShadowToast.shownToastCount());
    }

    @Test public void anExceptionInsideTheDiagnosticIsShownAndDoesNotEscape() {
        exits.add(null);   // a record that the platform never produces: the analysis fails
        StartupTrace.early(app);
        String toast = ShadowToast.getTextOfLatestToast();
        assertTrue(toast, toast.startsWith("Melodix diag : le suivi a échoué : java.lang.NullPointerException"));
    }

    // ---- order, and no effect on a normal start ---------------------------------------------------------------------------

    @Test public void theProviderRunsBeforeApplicationAndTheActivity() {
        StartupTrace.early(app);          // provider onCreate
        StartupTrace.install(app);        // Application.onCreate
        StartupTrace.activityCreateStart();   // MainActivity.onCreate
        String text = run();
        int provider = text.indexOf(" provider-init"), handler = text.indexOf(" handler-installed");
        int application = text.indexOf(" application-start"), activity = text.indexOf(" activity-create-start");
        assertTrue(text, provider > 0 && provider < handler && handler < application && application < activity);
    }

    @Test public void aNormalStartChangesNothingForTheApp() {
        Thread.UncaughtExceptionHandler system = new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) { }
        };
        Thread.setDefaultUncaughtExceptionHandler(system);
        allowNotifications(true);
        StartupTrace.early(app);
        StartupTrace.install(app);
        StartupTrace.stage("ready");
        assertNull("no notification when there is nothing to report", postedNotification());
        File[] files = root.listFiles();
        java.util.List<String> names = new ArrayList<String>();
        for (File f : files) names.add(f.getName());
        java.util.Collections.sort(names);
        assertEquals("only the trace's own files, nothing elsewhere", Arrays.asList("run.log", "selfcheck.txt"), names);
        assertTrue(Thread.getDefaultUncaughtExceptionHandler() instanceof StartupTrace.Handler);
        // an exception still reaches the previous handler untouched
        final List<Throwable> got = new ArrayList<Throwable>();
        Thread.setDefaultUncaughtExceptionHandler(new StartupTrace.Handler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) { got.add(e); }
        }));
        RuntimeException boom = new RuntimeException("app bug");
        Thread.getDefaultUncaughtExceptionHandler().uncaughtException(Thread.currentThread(), boom);
        assertSame(boom, got.get(0));
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------------

    /** Empties the trace directory (a test sandbox, not the project). */
    private void wipe() {
        File[] files = root.listFiles();
        if (files != null) for (File f : files) f.delete();
    }

    private void deleteDirectory() {
        wipe();
        root.delete();
    }

    /** An existing file of zero bytes, as a kill during the very first write could leave. */
    private static void truncate(File file) {
        try {
            new java.io.FileOutputStream(file, false).close();
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }
}
