import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import javax.tools.ToolProvider;
import org.json.JSONArray;

/**
 * P1-3: an empty but valid read of Spotify's library page must empty the list (and show the empty-state message),
 * while an invalid read must never overwrite a non-empty cache.
 *
 * The real ValueCallback body of pollLibrary() is read from MelodixNativeUi.java and injected into a harness.
 * Adapted, textually and only: android.os.SystemClock.uptimeMillis() -> Harness.now(); parse() is a stand-in on org.json;
 * diag/saveCache/renderLibrary/postDelayed are recording stubs (renderLibrary's own status text is not executed).
 *
 * Usage: LibraryEmptyStateTest <MelodixNativeUi.java> <android-all.jar> <outDir>
 * Exit 0 = all PASS, 1 = at least one FAIL.
 */
public class LibraryEmptyStateTest {

    static final String HARNESS = String.join("\n",
            "import java.util.*;",
            "import org.json.*;",
            "public class LibHarness {",
            "  static int libToken = 1, tok = 1, n = 0, renders = 0, scheduled = 0;",
            "  static JSONArray libItems; static String cacheLibrary; static long libFetchedAt; static String lastStatus = \"\";",
            "  static long now() { return 1000L; }",
            "  static final class TV { void setText(String s) { lastStatus = s; } }",
            "  static final TV libraryStatus = new TV();",
            "  static final class H { void postDelayed(Runnable r, long d) { scheduled++; } }",
            "  static final H main = new H();",
            "  static void pollLibrary(int t, int k) { }",
            "  static boolean signedOut() { return false; }",
            "  static void diag(String a, String b, int c, String d, String e, String f, String g) { }",
            "  static void saveCache(String k, String v) { if (\"library\".equals(k)) cacheLibrary = v; }",
            "  static void renderLibrary() { renders++; }",
            "  static JSONObject parse(String v) { try { return new JSONObject(v); } catch (Exception e) { return null; } }",
            "  static void onReceive(String v) {",
            "@BODY@",
            "  }",
            "  public static String run(String json, String start) throws Exception {",
            "    libItems = start == null ? null : new JSONArray(start); cacheLibrary = start;",
            "    renders = 0; scheduled = 0; libToken = 1; tok = 1; n = 0; libFetchedAt = 0; lastStatus = \"\";",
            "    onReceive(json);",
            "    return \"items=\" + (libItems == null ? \"null\" : libItems.toString()) + \" cache=\" + cacheLibrary",
            "        + \" renders=\" + renders + \" retry=\" + scheduled;",
            "  }",
            "}");

    static int failures;

    static void check(boolean ok, String what, String got) {
        if (!ok) failures++;
        System.out.println((ok ? "PASS: " : "FAIL: ") + what + (ok ? "" : "  [obtenu: " + got + "]"));
    }

    /** Body of the first "public void onReceiveValue(String v) {...}" after pollLibrary(. */
    static String extractBody(String src) {
        int m = src.indexOf("private void pollLibrary(");
        if (m < 0) throw new IllegalStateException("pollLibrary not found");
        int s = src.indexOf("public void onReceiveValue(String v) {", m);
        if (s < 0) throw new IllegalStateException("onReceiveValue not found");
        int open = src.indexOf('{', s);
        int depth = 0;
        for (int i = open; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return src.substring(open + 1, i);
        }
        throw new IllegalStateException("unbalanced braces");
    }

    public static void main(String[] args) throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(args[0])), StandardCharsets.UTF_8);
        String body = extractBody(src).replace("android.os.SystemClock.uptimeMillis()", "now()");
        Path out = Paths.get(args[2]);
        Path srcDir = out.resolve("src");
        Files.createDirectories(srcDir);
        Path file = srcDir.resolve("LibHarness.java");
        Files.write(file, HARNESS.replace("@BODY@", body).getBytes(StandardCharsets.UTF_8));
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, null, "--release", "8", "-Xlint:-options",
                "-cp", args[1], "-d", out.toString(), file.toString());
        if (rc != 0) { System.out.println("FAIL: harness does not compile"); System.exit(1); }
        URLClassLoader cl = new URLClassLoader(new URL[] { out.toUri().toURL(), new File(args[1]).toURI().toURL() },
                LibraryEmptyStateTest.class.getClassLoader());
        Method run = cl.loadClass("LibHarness").getMethod("run", String.class, String.class);

        String one = "[{\"h\":\"/album/1\",\"t\":\"Retiré\",\"s\":\"\",\"i\":\"\"}]";
        String oneJson = new JSONArray(one).toString();
        String emptyValid = "{\"path\":\"/collection\",\"lib\":true,\"items\":[]}";
        String emptyInvalid = "{\"path\":\"/home\",\"lib\":false,\"items\":[]}";
        String fullValid = "{\"path\":\"/collection\",\"lib\":true,\"items\":" + one + "}";

        String r1 = (String) run.invoke(null, emptyValid, one);
        check(r1.startsWith("items=[] ") && r1.contains("cache=[]") && r1.contains("renders=1"),
                "dernier titre retiré : lecture valide vide vide la liste et le cache", r1);
        String r2 = (String) run.invoke(null, emptyValid, null);
        check(r2.startsWith("items=[] ") && r2.contains("renders=1"),
                "première lecture valide vide affiche l'état vide (pas d'attente)", r2);
        String r3 = (String) run.invoke(null, emptyInvalid, one);
        check(r3.startsWith("items=" + oneJson + " ") && r3.contains("cache=" + one) && r3.contains("renders=0") && r3.contains("retry=1"),
                "lecture invalide vide ne touche ni la liste ni le cache, et réessaie", r3);
        String r4 = (String) run.invoke(null, fullValid, "[]");
        check(r4.contains("renders=1") && r4.contains("\"Retiré\""),
                "lecture valide non vide remplace la liste", r4);

        System.out.println(failures == 0 ? "RESULT: all PASS" : "RESULT: " + failures + " FAIL");
        System.exit(failures == 0 ? 0 : 1);
    }
}
