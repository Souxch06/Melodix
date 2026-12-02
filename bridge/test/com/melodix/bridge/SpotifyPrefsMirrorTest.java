package com.melodix.bridge;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;

/**
 * Pure-JVM checks of SpotifyPrefsMirror (it needs org.json: run with the Android jar on the class path).
 * With "--emit DIR MIRROR_JS" it also writes the composed scripts, so that a script can replay them on a simulated page.
 */
public class SpotifyPrefsMirrorTest {
    static int checks = 0;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            System.out.println("FAIL: " + what);
            System.exit(1);
        }
        System.out.println("ok: " + what);
    }

    static void write(File dir, String name, String text) throws Exception {
        FileOutputStream out = new FileOutputStream(new File(dir, name));
        out.write(text.getBytes(Charset.forName("UTF-8")));
        out.close();
    }

    public static void main(String[] args) throws Exception {
        // "--apply-script MIRROR_JS KEY": prints only the script the page would run for that key (an invalid key is refused)
        if (args.length == 3 && "--apply-script".equals(args[0])) {
            String mirror = new String(Files.readAllBytes(new File(args[1]).toPath()), Charset.forName("UTF-8"));
            System.out.print(SpotifyPrefsMirror.applyScript(mirror, args[2]));
            return;
        }
        // keys
        check(SpotifyPrefsMirror.isKey("pref_a_abcde"), "a key of the mirror's form is accepted");
        check(SpotifyPrefsMirror.isKey("pref_ba_zyxwv"), "a position of two letters is accepted");
        for (String bad : new String[]{null, "", "logout", "pref_a", "pref_a_abcd", "pref_a_abcdef", "pref_1_abcde",
                "pref_a_abcd1", "spotify:settings:pref_a_abcde", "pref_a_abcde;alert(1)", "pref_a_abcde\n", " pref_a_abcde"}) {
            check(!SpotifyPrefsMirror.isKey(bad), "refused key: " + bad);
        }

        // unwrap and outcome: evaluateJavascript returns the JSON of the value
        check("ok".equals(SpotifyPrefsMirror.unwrap("\"ok\"")), "a quoted string is unwrapped");
        check(SpotifyPrefsMirror.unwrap("null") == null, "null is no answer");
        check(SpotifyPrefsMirror.unwrap(null) == null, "no value is no answer");
        check(SpotifyPrefsMirror.unwrap("42") == null, "a number is no answer");
        check("ok".equals(SpotifyPrefsMirror.outcome("\"ok\"")), "outcome ok");
        check("refused".equals(SpotifyPrefsMirror.outcome("\"refused\"")), "outcome refused");
        check("missing".equals(SpotifyPrefsMirror.outcome("\"missing\"")), "outcome missing");
        check("error".equals(SpotifyPrefsMirror.outcome("\"surprise\"")), "an unknown word is an error");
        check("error".equals(SpotifyPrefsMirror.outcome(null)), "no answer is an error");

        // parse: the answer is a JSON string that itself holds JSON
        String payload = "{\"page\":true,\"rows\":["
                + "{\"section\":\"Spotify \\u00b7 Lecture\",\"title\":\"Lecture automatique\",\"subtitle\":\"s\",\"key\":\"pref_a_abcde\",\"kind\":\"toggle\",\"value\":\"ON\",\"locked\":false},"
                + "{\"section\":\"Spotify \\u00b7 Qualit\\u00e9\",\"title\":\"Qualit\\u00e9\",\"subtitle\":\"Un appui passe \\u00e0 : Basse\",\"key\":\"pref_b_fghij\",\"kind\":\"choice\",\"value\":\"Haute\",\"locked\":true},"
                + "{\"section\":\"x\",\"title\":\"cl\\u00e9 inconnue\",\"subtitle\":\"\",\"key\":\"logout\",\"kind\":\"toggle\",\"value\":\"ON\",\"locked\":false}]}";
        SpotifyPrefsMirror.Snapshot s = SpotifyPrefsMirror.parse(org.json.JSONObject.quote(payload));
        check(s.error == null && s.onPage, "a well-formed answer is read");
        check(s.rows.size() == 2, "a row whose key has another form is dropped (" + s.rows.size() + " kept)");
        SpotifyPrefsMirror.Row a = s.rows.get(0);
        check(a.isSwitch() && a.isOn() && !a.locked && "Lecture automatique".equals(a.title), "a switch row");
        SpotifyPrefsMirror.Row b = s.rows.get(1);
        check(!b.isSwitch() && b.locked && "Haute".equals(b.value) && b.subtitle.contains("Basse"), "a locked choice row, accents kept");
        check(!SpotifyPrefsMirror.parse(org.json.JSONObject.quote("{\"page\":false,\"rows\":[]}")).onPage, "not on the page");
        check(SpotifyPrefsMirror.parse(org.json.JSONObject.quote("{\"error\":\"missing\"}")).error != null, "an error answer");
        check(SpotifyPrefsMirror.parse(null).error != null, "no answer gives an error snapshot, not an exception");
        check(SpotifyPrefsMirror.parse("\"not json\"").error != null, "an unreadable answer gives an error snapshot");
        check(SpotifyPrefsMirror.parse("{\"page\":true}").error != null, "an answer that is not a string gives an error snapshot");

        // scripts
        String js = "/* mirror */ (function(){window.__sfSpotifyPrefs={};})();";
        String rows = SpotifyPrefsMirror.rowsScript(js);
        check(rows.startsWith("(function(){") && rows.endsWith("})()") && rows.contains(js), "the reading script embeds the mirror");
        String apply = SpotifyPrefsMirror.applyScript(js, "pref_a_abcde");
        check(apply.contains("m.apply(\"pref_a_abcde\")"), "the key reaches the script as a quoted string");
        boolean refused = false;
        try {
            SpotifyPrefsMirror.applyScript(js, "x');alert(1);('");
        } catch (IllegalArgumentException e) {
            refused = true;
        }
        check(refused, "a key of another form never reaches the script");
        // JSONObject.quote writes / as \/, which is still the same JavaScript string
        check(SpotifyPrefsMirror.openScript().replace("\\/", "/").contains("\"https://open.spotify.com/preferences\""),
                "the open script targets the preferences page only");
        check(!SpotifyPrefsMirror.openScript().contains("localStorage") && !SpotifyPrefsMirror.openScript().contains("fetch"),
                "the open script holds no storage or request");

        if (args.length == 3 && "--emit".equals(args[0])) {
            File dir = new File(args[1]);
            String mirror = new String(Files.readAllBytes(new File(args[2]).toPath()), Charset.forName("UTF-8"));
            write(dir, "rows.js", SpotifyPrefsMirror.rowsScript(mirror));
            write(dir, "open.js", SpotifyPrefsMirror.openScript());
            System.out.println("emitted scripts in " + dir);
        }
        System.out.println("spotify prefs mirror tests: all passed (" + checks + " checks)");
    }
}
