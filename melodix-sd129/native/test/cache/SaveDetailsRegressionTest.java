import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * Regression test for MelodixNativeUi.saveDetails().
 *
 * The real method body is read from MelodixNativeUi.java (not copied by hand), injected into a harness that
 * provides detailCache (LinkedHashMap in access order, same capacity as the app) and saveCache(), then run.
 *
 * Stub: org.json.JSONObject is replaced by a minimal in-test class (put / toString, insertion order kept).
 * Only the top-level keys of the saved JSON are inspected, through a regex on the serialized output.
 *
 * Usage: javac -d OUT SaveDetailsRegressionTest.java && java -cp OUT SaveDetailsRegressionTest [path/to/MelodixNativeUi.java]
 * Exit code 0 = all PASS, 1 = at least one FAIL.
 */
public class SaveDetailsRegressionTest {

    static final String DEFAULT_SOURCE =
            "/home/user/Melodix/melodix-sd129/native/src/com/melodix/nativeui/MelodixNativeUi.java";
    static final String SIGNATURE = "private void saveDetails()";

    static final String STUB_JSON =
            "package org.json;\n"
            + "public class JSONObject {\n"
            + "    private final java.util.LinkedHashMap<String, Object> m = new java.util.LinkedHashMap<String, Object>();\n"
            + "    public JSONObject put(String k, Object v) { m.put(k, v); return this; }\n"
            + "    public String toString() {\n"
            + "        StringBuilder sb = new StringBuilder(\"{\");\n"
            + "        boolean first = true;\n"
            + "        for (java.util.Map.Entry<String, Object> e : m.entrySet()) {\n"
            + "            if (!first) sb.append(',');\n"
            + "            first = false;\n"
            + "            sb.append('\"').append(e.getKey()).append(\"\\\":\");\n"
            + "            Object v = e.getValue();\n"
            + "            if (v instanceof JSONObject) sb.append(v); else sb.append('\"').append(v).append('\"');\n"
            + "        }\n"
            + "        return sb.append('}').toString();\n"
            + "    }\n"
            + "}\n";

    static final String HARNESS =
            "import java.util.*;\n"
            + "import org.json.JSONObject;\n"
            + "public class Harness {\n"
            + "    static final int CAP = @CAP@;\n"
            + "    final LinkedHashMap<String, JSONObject> detailCache = new LinkedHashMap<String, JSONObject>(16, 0.75f, true) {\n"
            + "        @Override protected boolean removeEldestEntry(Map.Entry<String, JSONObject> eldest) { return size() > CAP; }\n"
            + "    };\n"
            + "    String saved;\n"
            + "    void saveCache(String key, String value) { if (\"details\".equals(key)) saved = value; }\n"
            + "    public void add(String k) { detailCache.put(k, new JSONObject().put(\"id\", k)); }\n"
            + "    public void read(String k) { detailCache.get(k); }\n"
            + "    public List<String> order() { return new ArrayList<String>(detailCache.keySet()); }\n"
            + "    public String savedJson() { return saved; }\n"
            + "    public void saveDetails() {\n"
            + "@BODY@"
            + "    }\n"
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

    static Class<?> compileHarness(String body, String cap, Path dir) throws Exception {
        Path out = dir.resolve("out");
        Files.createDirectories(out);
        Path stub = dir.resolve("org/json/JSONObject.java");
        Files.createDirectories(stub.getParent());
        Files.write(stub, STUB_JSON.getBytes(StandardCharsets.UTF_8));
        Path harness = dir.resolve("Harness.java");
        Files.write(harness, HARNESS.replace("@CAP@", cap).replace("@BODY@", body).getBytes(StandardCharsets.UTF_8));
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler();
        if (jc == null) throw new IllegalStateException("no system Java compiler (run with a JDK)");
        int rc = jc.run(null, null, null, "-d", out.toString(), stub.toString(), harness.toString());
        if (rc != 0) throw new IllegalStateException("harness does not compile (rc=" + rc + ")");
        URLClassLoader cl = new URLClassLoader(new URL[] {out.toUri().toURL()}, SaveDetailsRegressionTest.class.getClassLoader());
        return cl.loadClass("Harness");
    }

    /** Top-level keys of the saved JSON, in serialized order. */
    static List<String> keysOf(String json) {
        List<String> keys = new ArrayList<String>();
        Matcher m = Pattern.compile("\"([^\"]+)\":\\{\"id\"").matcher(json);
        while (m.find()) keys.add(m.group(1));
        return keys;
    }

    static List<String> pages(int from, int to) {
        List<String> l = new ArrayList<String>();
        for (int i = from; i < to; i++) l.add("p" + i);
        return l;
    }

    static Object call(Object target, String name, Object... args) throws Exception {
        for (Method m : target.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) return m.invoke(target, args);
        }
        throw new NoSuchMethodException(name);
    }

    static Object newHarness(Class<?> cls) throws Exception { return cls.getDeclaredConstructor().newInstance(); }

    static void addAll(Object h, List<String> keys) throws Exception { for (String k : keys) call(h, "add", k); }

    static int failures = 0;

    static void check(String name, boolean ok, String detail) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name + ": " + detail); }
    }

    public static void main(String[] args) throws Exception {
        String source = args.length > 0 ? args[0] : DEFAULT_SOURCE;
        String src = new String(Files.readAllBytes(Paths.get(source)), StandardCharsets.UTF_8);
        String body = extractBody(src, SIGNATURE);
        // Capacity is read from the detailCache declaration (removeEldestEntry), not from any other size() check.
        int decl = src.indexOf("detailCache = new java.util.LinkedHashMap");
        Matcher capM = Pattern.compile("size\\(\\) > (\\d+)").matcher(src);
        if (decl < 0 || !capM.find(decl)) throw new IllegalStateException("detailCache capacity not found");
        String cap = capM.group(1);
        System.out.println("source: " + source);
        System.out.println("extracted saveDetails body: " + body.trim().split("\n").length + " lines, cache capacity " + cap);

        Path dir = Files.createTempDirectory("savedetails-test");
        Class<?> cls = compileHarness(body, cap, dir);

        // Case 1: 40 pages, the oldest one is read => it becomes the most recent and must be kept.
        Object h = newHarness(cls);
        addAll(h, pages(0, 40));
        call(h, "read", "p0");
        call(h, "saveDetails");
        List<String> k1 = keysOf((String) call(h, "savedJson"));
        check("40 pages, oldest read is kept", k1.contains("p0") && k1.size() == 30 && k1.contains("p39"),
                "kept=" + k1);

        // Case 2: 40 pages, nothing read => the 10 oldest are dropped, the 30 most recent are kept.
        h = newHarness(cls);
        addAll(h, pages(0, 40));
        call(h, "saveDetails");
        List<String> k2 = keysOf((String) call(h, "savedJson"));
        check("40 pages, no read keeps the 30 most recent", k2.equals(pages(10, 40)), "kept=" + k2);

        // Case 3: 10 pages => all kept.
        h = newHarness(cls);
        addAll(h, pages(0, 10));
        call(h, "saveDetails");
        List<String> k3 = keysOf((String) call(h, "savedJson"));
        check("10 pages are all kept", k3.equals(pages(0, 10)), "kept=" + k3);

        // Case 4: 0 pages => empty object.
        h = newHarness(cls);
        call(h, "saveDetails");
        String s4 = (String) call(h, "savedJson");
        check("0 pages gives an empty object", "{}".equals(s4), "saved=" + s4);

        // Case 5: saveDetails does not change the access order (it only reads the cache).
        h = newHarness(cls);
        addAll(h, pages(0, 40));
        call(h, "read", "p5");
        List<String> before = (List<String>) call(h, "order");
        call(h, "saveDetails");
        List<String> after = (List<String>) call(h, "order");
        String first = (String) call(h, "savedJson");
        call(h, "saveDetails");
        String second = (String) call(h, "savedJson");
        check("saveDetails keeps the access order and is repeatable",
                before.equals(after) && first.equals(second),
                "orderChanged=" + !before.equals(after) + " repeatable=" + first.equals(second));

        System.out.println(failures == 0 ? "RESULT: PASS (5 cases)" : "RESULT: FAIL (" + failures + " failing case(s))");
        System.exit(failures == 0 ? 0 : 1);
    }
}
