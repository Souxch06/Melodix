import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.net.URL;
import java.net.URLClassLoader;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * MOCK. Regression test for MelodixNativeUi.pollSearch(): a search that finds nothing must end with no skeleton left
 * and the "Aucun resultat" message. The real method body is read from MelodixNativeUi.java and run in a harness with a
 * virtual clock (postDelayed queue) and a fake WebView answer that never contains the query. Nothing touches Spotify.
 *
 * Expected today: FAIL on "no skeleton left" (the 7 skeleton rows stay under the message), PASS on the others.
 * Usage: java PollSearchEmptyTest [MelodixNativeUi.java] [workdir]    (exit 0 = all PASS, 1 = a FAIL)
 */
public class PollSearchEmptyTest {

    static final String DEFAULT_SOURCE =
            "/home/user/Melodix/melodix-sd129/native/src/com/melodix/nativeui/MelodixNativeUi.java";
    static final String SIGNATURE = "private void pollSearch(final int tok, final String q, final int n)";

    // Stubs of the Android / org.json types the method uses. Compiled next to the harness, never shipped.
    static final String STUB_JSON_OBJECT =
            "package org.json;\n"
            + "public class JSONObject {\n"
            + "    private final java.util.Map<String, Object> m = new java.util.HashMap<String, Object>();\n"
            + "    public JSONObject put(String k, Object v) { m.put(k, v); return this; }\n"
            + "    public String optString(String k) { Object v = m.get(k); return v == null ? \"\" : v.toString(); }\n"
            + "    public JSONArray optJSONArray(String k) { Object v = m.get(k); return v instanceof JSONArray ? (JSONArray) v : null; }\n"
            + "    public String toString() { return \"{\" + m + \"}\"; }\n"
            + "}\n";
    static final String STUB_JSON_ARRAY =
            "package org.json;\n"
            + "public class JSONArray {\n"
            + "    public int length() { return 0; }\n"
            + "    public String toString() { return \"[]\"; }\n"
            + "}\n";
    static final String STUB_LOG =
            "package android.util;\n"
            + "public final class Log { public static int i(String t, String m) { return 0; } }\n";
    static final String STUB_VALUE_CALLBACK =
            "package android.webkit;\n"
            + "public interface ValueCallback<T> { void onReceiveValue(T value); }\n";

    static final String HARNESS =
            "import java.util.*;\n"
            + "import org.json.JSONArray;\n"
            + "import org.json.JSONObject;\n"
            + "import android.webkit.ValueCallback;\n"
            + "public class Harness {\n"
            + "    static final String SEARCH_JS = \"stub\";\n"
            // The page answers every poll with a result list that never matches the query (no item, path /search).
            + "    static final class Box { int children; }\n"
            + "    static void clearBox(Box b) { b.children = 0; }\n"
            + "    static void skeleton(Box b) { clearBox(b); b.children = 7; }\n"
            + "    static String fingerprint(JSONObject o) { return \"\"; }\n"
            + "    static JSONObject parse(String v) { return new JSONObject().put(\"path\", \"/search\").put(\"items\", new JSONArray()); }\n"
            + "    static final class Status { String text = \"\"; void setText(String t) { text = t; } }\n"
            + "    static final class Task implements Comparable<Task> {\n"
            + "        final long at; final long seq; final Runnable r;\n"
            + "        Task(long at, long seq, Runnable r) { this.at = at; this.seq = seq; this.r = r; }\n"
            + "        public int compareTo(Task o) { return at != o.at ? Long.compare(at, o.at) : Long.compare(seq, o.seq); }\n"
            + "    }\n"
            + "    final PriorityQueue<Task> queue = new PriorityQueue<Task>();\n"
            + "    long now = 0, seq = 0;\n"
            + "    int polls = 0, retries = 0, searchToken = 0;\n"
            + "    boolean searchStaleReady = true, searchFromCache = false, searchFailed = false;\n"
            + "    String searchRetried = \"\", searchStaleKey = \"\", searchCachedKey = \"\";\n"
            + "    final Box searchResults = new Box();\n"
            + "    final Status searchStatus = new Status();\n"
            + "    final Poster main = new Poster();\n"
            + "    class Poster { void postDelayed(Runnable r, long d) { queue.add(new Task(now + d, seq++, r)); } }\n"
            + "    void js(String code, ValueCallback<String> cb) { polls++; cb.onReceiveValue(\"{}\"); }\n"
            + "    void saveSearch(String q, JSONArray a) { }\n"
            + "    void renderSearch(JSONArray a) { }\n"
            + "    void shown(String what) { }\n"
            + "    void diag(String screen, String state, int count, String source, String error, String reason, String raw) { }\n"
            // Stand-in for the real runSearch(): new token, skeleton, poll again. Counted as the retry.
            + "    void runSearch(String q) { retries++; searchToken++; searchFromCache = false; skeleton(searchResults);\n"
            + "        searchStatus.setText(\"Recherche\"); pollSearch(searchToken, q, 0); }\n"
            + "    void pollSearch(final int tok, final String q, final int n) {\n"
            + "@BODY@"
            + "    }\n"
            + "    public void start(String q) { searchToken++; searchFromCache = false; skeleton(searchResults);\n"
            + "        searchStatus.setText(\"Recherche\"); pollSearch(searchToken, q, 0); }\n"
            + "    public void drain() { while (!queue.isEmpty()) { Task t = queue.poll(); now = t.at; t.r.run(); } }\n"
            + "    public int skeletonLeft() { return searchResults.children; }\n"
            + "    public String status() { return searchStatus.text; }\n"
            + "    public int polls() { return polls; }\n"
            + "    public int retries() { return retries; }\n"
            + "    public long elapsedMs() { return now; }\n"
            + "}\n";

    /** Returns the text between the braces of the method whose signature is given (string/char/comment aware). */
    static String extractBody(String src, String signature) {
        int s = src.indexOf(signature);
        if (s < 0) throw new IllegalStateException("signature not found: " + signature);
        int open = src.indexOf('{', s + signature.length());
        int depth = 0;
        int i = open;
        while (i < src.length()) {
            char c = src.charAt(i);
            if (c == '/' && i + 1 < src.length() && src.charAt(i + 1) == '/') { i = src.indexOf('\n', i); continue; }
            if (c == '/' && i + 1 < src.length() && src.charAt(i + 1) == '*') { i = src.indexOf("*/", i) + 2; continue; }
            if (c == '"' || c == '\'') {
                i++;
                while (src.charAt(i) != c) { if (src.charAt(i) == '\\') i++; i++; }
                i++;
                continue;
            }
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return src.substring(open + 1, i);
            }
            i++;
        }
        throw new IllegalStateException("unbalanced braces after: " + signature);
    }

    static Class<?> compile(String body, Path dir) throws Exception {
        Path out = dir.resolve("out");
        Files.createDirectories(out);
        Path src = dir.resolve("src");
        String[][] files = {
            {"org/json/JSONObject.java", STUB_JSON_OBJECT},
            {"org/json/JSONArray.java", STUB_JSON_ARRAY},
            {"android/util/Log.java", STUB_LOG},
            {"android/webkit/ValueCallback.java", STUB_VALUE_CALLBACK},
            {"Harness.java", HARNESS.replace("@BODY@", body)},
        };
        java.util.List<String> args = new java.util.ArrayList<String>(java.util.Arrays.asList("-d", out.toString(), "-encoding", "UTF-8"));
        for (String[] f : files) {
            Path p = src.resolve(f[0]);
            Files.createDirectories(p.getParent());
            Files.write(p, f[1].getBytes(StandardCharsets.UTF_8));
            args.add(p.toString());
        }
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler();
        if (jc == null) throw new IllegalStateException("no system Java compiler (run with a JDK)");
        int rc = jc.run(null, null, null, args.toArray(new String[0]));
        if (rc != 0) throw new IllegalStateException("harness does not compile (rc=" + rc + ")");
        URLClassLoader cl = new URLClassLoader(new URL[] {out.toUri().toURL()}, PollSearchEmptyTest.class.getClassLoader());
        return cl.loadClass("Harness");
    }

    static int failures = 0;

    static void check(String name, boolean ok, String detail) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name + ": " + detail); }
    }

    public static void main(String[] args) throws Exception {
        String source = args.length > 0 ? args[0] : DEFAULT_SOURCE;
        String workdir = args.length > 1 ? args[1] : null;
        String src = new String(Files.readAllBytes(Paths.get(source)), StandardCharsets.UTF_8);
        String body = extractBody(src, SIGNATURE);
        System.out.println("source: " + source);
        System.out.println("extracted pollSearch body: " + body.trim().split("\n").length + " lines");

        Path dir = workdir == null ? Files.createTempDirectory("pollsearch-test") : Paths.get(workdir);
        Files.createDirectories(dir);
        Class<?> cls = compile(body, dir);
        Object h = cls.getDeclaredConstructor().newInstance();
        String q = "zzqxv";
        cls.getMethod("start", String.class).invoke(h, q);
        cls.getMethod("drain").invoke(h);

        int skeleton = (Integer) cls.getMethod("skeletonLeft").invoke(h);
        String status = (String) cls.getMethod("status").invoke(h);
        int polls = (Integer) cls.getMethod("polls").invoke(h);
        int retries = (Integer) cls.getMethod("retries").invoke(h);
        long ms = (Long) cls.getMethod("elapsedMs").invoke(h);
        System.out.println("after the wait: skeleton rows=" + skeleton + " polls=" + polls + " retries=" + retries
                + " virtual_ms=" + ms + " status=\"" + status + "\"");

        check("no skeleton left under the end message", skeleton == 0, "skeleton rows still shown: " + skeleton);
        check("end message says no result", status.contains("Aucun résultat"), "status=\"" + status + "\"");
        check("thresholds unchanged: one retry, 2 x 81 polls", retries == 1 && polls == 162,
                "retries=" + retries + " polls=" + polls);

        System.out.println(failures == 0 ? "ALL PASS" : failures + " FAIL");
        System.exit(failures == 0 ? 0 : 1);
    }
}
