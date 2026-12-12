import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Regression test P1-1 (accueil): the onReceiveValue body of tick() in MelodixNativeUi.java is extracted from the
 * real source file (not copied), compiled against small stubs (JSON, cache, render), and run on scenarios.
 *
 * Usage: java AccueilTickTest.java <path/to/MelodixNativeUi.java> <work dir>
 * Exit 0 when every scenario holds, 1 otherwise.
 */
public class AccueilTickTest {

    public static void main(String[] args) throws Exception {
        Path src = Paths.get(args.length > 0 ? args[0] : "src/com/melodix/nativeui/MelodixNativeUi.java");
        Path work = Paths.get(args.length > 1 ? args[1] : "/tmp/claude-0/x/p1a/run");
        String body = extractTickBody(Files.readString(src));
        // Only the Android platform calls are swapped for stubs; the logic of the body is the file's own text.
        body = body.replace("android.util.Log.i(", "Harness.log(")
                   .replace("android.os.SystemClock.uptimeMillis()", "Harness.now()");

        Path gen = work.resolve("gen");
        Path classes = work.resolve("classes");
        Files.createDirectories(gen);
        Files.createDirectories(classes);
        Path harness = gen.resolve("Harness.java");
        Files.writeString(harness, HARNESS_TEMPLATE.replace("/*BODY*/", body));

        JavaCompiler jc = ToolProvider.getSystemJavaCompiler();
        int rc = jc.run(null, null, null, "-nowarn", "-d", classes.toString(), harness.toString());
        if (rc != 0) throw new IllegalStateException("compilation du harnais echouee");

        URLClassLoader cl = new URLClassLoader(new URL[] { classes.toUri().toURL() }, null);
        Class<?> h = cl.loadClass("Harness");
        Method reset = h.getDeclaredMethod("reset", String.class, String.class);
        Method run = h.getDeclaredMethod("run", String.class);
        Method renders = h.getDeclaredMethod("renders");
        Method cacheHome = h.getDeclaredMethod("cacheHome");

        int fail = 0;

        // A: un accueil est affiche depuis le cache ; un releve sans sections ne doit rien remplacer.
        reset.invoke(null, "{\"shelves\":2}", "");
        run.invoke(null, "{\"shelves\":0}");
        List<?> r = (List<?>) renders.invoke(null);
        boolean a = !r.contains("shelves=0") && "{\"shelves\":2}".equals(cacheHome.invoke(null));
        fail += report("A cache non vide + releve vide : accueil conserve", a, r);

        // B: un releve avec sections remplace l'accueil et met le cache a jour.
        reset.invoke(null, "{\"shelves\":2}", "");
        run.invoke(null, "{\"shelves\":3}");
        r = (List<?>) renders.invoke(null);
        boolean b = r.equals(List.of("shelves=3")) && "{\"shelves\":3}".equals(cacheHome.invoke(null));
        fail += report("B cache non vide + releve avec sections : accueil mis a jour", b, r);

        // C: pas de cache (premier lancement) : le comportement actuel reste (squelettes via renderHome vide).
        reset.invoke(null, null, "");
        run.invoke(null, "{\"shelves\":0}");
        r = (List<?>) renders.invoke(null);
        boolean c = r.equals(List.of("shelves=0"));
        fail += report("C pas de cache + releve vide : rendu inchange", c, r);

        // D: pas de cache + releve avec sections : rendu et cache ecrit.
        reset.invoke(null, null, "");
        run.invoke(null, "{\"shelves\":3}");
        r = (List<?>) renders.invoke(null);
        boolean d = r.equals(List.of("shelves=3")) && "{\"shelves\":3}".equals(cacheHome.invoke(null));
        fail += report("D pas de cache + releve avec sections : rendu et cache", d, r);

        System.out.println(fail == 0 ? "RESULTAT: tous les scenarios passent" : "RESULTAT: " + fail + " scenario(s) en echec");
        System.exit(fail == 0 ? 0 : 1);
    }

    private static int report(String name, boolean ok, List<?> renders) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + "   rendus=" + renders);
        return ok ? 0 : 1;
    }

    /** Body of onReceiveValue(String v) inside the js(HOME_JS, ...) callback of tick(), read from the real file. */
    static String extractTickBody(String text) {
        int tick = text.indexOf("private void tick()");
        if (tick < 0) throw new IllegalStateException("tick() introuvable");
        int call = text.indexOf("js(HOME_JS, new ValueCallback<String>() {", tick);
        if (call < 0) throw new IllegalStateException("callback HOME_JS introuvable dans tick()");
        String sig = "public void onReceiveValue(String v) {";
        int on = text.indexOf(sig, call);
        if (on < 0) throw new IllegalStateException("onReceiveValue introuvable");
        int open = on + sig.length() - 1;
        return text.substring(open + 1, matchBrace(text, open));
    }

    static int matchBrace(String t, int open) {
        int depth = 0;
        for (int i = open; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '"' || c == '\'') { i = skipLiteral(t, i); continue; }
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return i;
        }
        throw new IllegalStateException("accolade fermante introuvable");
    }

    static int skipLiteral(String t, int i) {
        char q = t.charAt(i);
        for (int j = i + 1; j < t.length(); j++) {
            char c = t.charAt(j);
            if (c == '\\') { j++; continue; }
            if (c == q) return j;
        }
        throw new IllegalStateException("litteral non ferme");
    }

    static final String HARNESS_TEMPLATE = String.join("\n",
        "import java.util.*;",
        "public class Harness {",
        "    static String lastHome = \"\";",
        "    static boolean homeLiveLogged;",
        "    static long attachAt;",
        "    static final Map<String, String> cache = new HashMap<>();",
        "    static final List<String> renders = new ArrayList<>();",
        "    static final class Prefs { String getString(String k, String def) { String v = cache.get(k); return v == null ? def : v; } }",
        "    static Prefs uiCache() { return new Prefs(); }",
        "    static void saveCache(String k, String v) { cache.put(k, v); }",
        "    static long now() { return 0L; }",
        "    static void log(String a, String b) { }",
        "    static JSONObject parse(String v) {",
        "        if (v == null || \"null\".equals(v)) return null;",
        "        java.util.regex.Matcher m = java.util.regex.Pattern.compile(\"\\\"shelves\\\":(\\\\d+)\").matcher(v);",
        "        return new JSONObject(m.find() ? Integer.parseInt(m.group(1)) : -1);",
        "    }",
        "    static void renderHome(JSONObject d) { renders.add(d == null ? \"null\" : \"shelves=\" + d.count); }",
        "    static final class JSONObject {",
        "        final int count;",
        "        JSONObject(int n) { count = n; }",
        "        JSONArray optJSONArray(String k) { return count < 0 ? null : new JSONArray(count); }",
        "    }",
        "    static final class JSONArray { final int n; JSONArray(int n) { this.n = n; } int length() { return n; } }",
        "    public static void reset(String cacheHome, String last) {",
        "        cache.clear(); if (cacheHome != null) cache.put(\"home\", cacheHome);",
        "        renders.clear(); lastHome = last;",
        "    }",
        "    public static void run(String v) { onReceiveValue(v); }",
        "    public static List<String> renders() { return renders; }",
        "    public static String cacheHome() { return cache.get(\"home\"); }",
        "    /* The real body, extracted from MelodixNativeUi.java tick(). */",
        "    static void onReceiveValue(String v) {",
        "/*BODY*/",
        "    }",
        "}",
        "");
}
