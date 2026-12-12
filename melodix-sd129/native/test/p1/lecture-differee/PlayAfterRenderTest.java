package com.melodix.nativeui;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * P1-5: "Lire" on a playlist/album queues a play for the page being read. The queued play must only fire
 * for the page it was asked for; leaving it (tab change, another page opened, Back) must cancel it.
 *
 * The UI class needs Android views, so this test mirrors the state statements of MelodixNativeUi.java.
 * Each mirrored statement is first checked to exist verbatim in the source file given as argument
 * (BASELINE = HEAD, PATCHED = after patches/p1/lecture-differee.diff), so drift makes the test fail.
 *
 * Usage: PlayAfterRenderTest <path/to/MelodixNativeUi.java> <BASELINE|PATCHED>
 * Exit 0 = the scenario behaves as specified; exit 1 = the bug (or a source mismatch) reproduces.
 */
public final class PlayAfterRenderTest {
    enum Variant { BASELINE, PATCHED }

    // Statements of the real file that the model relies on, per variant.
    static final String[][] REQUIRED = {
        { "playAfterRender = true; openDetail(href);",                       "playAfterRenderHref = href; openDetail(href);" },
        { "if (playAfterRender) {",                                          "if (href.equals(playAfterRenderHref)) {" },
        { "playAfterRender = true; toast(",                                  "playAfterRenderHref = detailHref; toast(" },
        { "playAfterRender = false; // a play asked before the page",       "playAfterRenderHref = null; // a play asked before the page" },
        { "detailOpen = false; // a tab change leaves any open detail",     "playAfterRenderHref = null;" },
    };

    // ---- model of the state the real code keeps ----
    final Variant v;
    boolean playAfterRender;          // BASELINE
    String playAfterRenderHref;       // PATCHED
    String detailHref = "";
    boolean detailOpen;
    final StringBuilder clicks = new StringBuilder(); // pages whose Spotify play button was clicked

    PlayAfterRenderTest(Variant v) { this.v = v; }

    // onClick of the "Lire" row of the context sheet (non-track kinds)
    void sheetLire(String href) {
        if (v == Variant.BASELINE) { playAfterRender = true; openDetail(href); }
        else { playAfterRenderHref = href; openDetail(href); }
    }

    // openDetail(href) (only the lines that matter here)
    void openDetail(String href) {
        if (v == Variant.PATCHED && !href.equals(playAfterRenderHref)) playAfterRenderHref = null;
        detailOpen = true;
        detailHref = href;
    }

    // play button of the provisional header, page not read yet
    void provisionalPlayTapped() {
        if (v == Variant.BASELINE) playAfterRender = true;
        else playAfterRenderHref = detailHref;
    }

    // selectTab(t)
    void selectTab() {
        detailOpen = false;
        if (v == Variant.PATCHED) playAfterRenderHref = null;
    }

    // handleBack() when a detail is open
    void back() {
        if (detailOpen) {
            detailOpen = false;
            if (v == Variant.BASELINE) playAfterRender = false; else playAfterRenderHref = null;
        }
    }

    // pollDetail(tok, href, n) when the rows of href are read
    void rowsRead(String href) {
        if (v == Variant.BASELINE) {
            if (playAfterRender) { playAfterRender = false; clicks.append(href).append(';'); }
        } else {
            if (href.equals(playAfterRenderHref)) { playAfterRenderHref = null; clicks.append(href).append(';'); }
        }
    }

    static boolean check(String name, boolean ok, StringBuilder log) {
        log.append(ok ? "PASS " : "FAIL ").append(name).append('\n');
        return ok;
    }

    public static void main(String[] args) throws Exception {
        Variant v = Variant.valueOf(args[1]);
        String src = new String(Files.readAllBytes(Paths.get(args[0])), StandardCharsets.UTF_8);
        StringBuilder log = new StringBuilder();
        boolean ok = true;
        for (String[] r : REQUIRED) {
            String stmt = v == Variant.BASELINE ? r[0] : r[1];
            ok &= check("source contains: " + stmt, src.contains(stmt), log);
        }
        if (!ok) { System.out.print(log); System.out.println("SOURCE MISMATCH: model out of date"); System.exit(2); }

        String A = "/playlist/A", B = "/album/B";

        // Scenario 1 (the bug): playlist A, tap Lire before the page is read, open another page (B) before A renders.
        PlayAfterRenderTest s1 = new PlayAfterRenderTest(v);
        s1.sheetLire(A);           // Lire on the sheet of A
        s1.selectTab();            // tap Rechercher
        s1.openDetail(B);          // open album B from the results
        s1.rowsRead(B);            // B renders
        ok &= check("S1 Lire pending on A is cancelled when B is opened: no click on B", !s1.clicks.toString().contains(B), log);
        s1.rowsRead(A);            // late answer of A (should not play anything now)
        ok &= check("S1 no click at all after leaving A", s1.clicks.length() == 0, log);

        // Scenario 2: Lire tapped on the provisional header of A, then Back: A must not auto-play when reopened later.
        PlayAfterRenderTest s2 = new PlayAfterRenderTest(v);
        s2.openDetail(A);
        s2.provisionalPlayTapped();
        s2.back();
        s2.openDetail(A);          // the user comes back to A later by hand
        s2.rowsRead(A);
        ok &= check("S2 Back cancels a pending play: reopening A does not start it", s2.clicks.length() == 0, log);

        // Scenario 3 (control): Lire then wait on the same page: it must play once.
        PlayAfterRenderTest s3 = new PlayAfterRenderTest(v);
        s3.sheetLire(A);
        s3.rowsRead(A);
        ok &= check("S3 Lire on A plays A once when A renders", s3.clicks.toString().equals(A + ";"), log);

        System.out.print(log);
        System.out.println(ok ? "RESULT " + v + ": OK" : "RESULT " + v + ": FAIL (bug reproduced)");
        System.exit(ok ? 0 : 1);
    }
}
