import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Static checks of MelodixNativeUi.java, read from disk (never a copy).
 * (a) each poller is bounded in attempts and in duration;
 * (b) each poller reschedules itself only with an advancing counter and a bound;
 * (c) informational only: Runnables posted without an isDestroyed guard are listed as NOT VERIFIED and never fail.
 * Lexical heuristics, not a proof: comments and string literals are blanked first, then a window of 8 lines is read.
 * Usage: java PollerStabilityTest [path to MelodixNativeUi.java]
 */
public class PollerStabilityTest {
    static String raw;   // file as written
    static String src;   // same length as raw: comments and literal contents blanked, newlines kept
    static String[] L;   // sanitized lines (1-based access through sl)
    static String[] R;   // raw lines
    static int failures;
    static final Map<String, String> CONST = new LinkedHashMap<String, String>();
    static final Pattern DECL = Pattern.compile("^    (?:(?:private|public|protected|static|final)\\s+)+[\\w<>\\[\\],. ]+?\\s+(\\w+)\\s*\\(");
    static String[] declAt;   // enclosing member name per line (1-based index into declAt)

    public static void main(String[] args) throws Exception {
        String path = args.length > 0 ? args[0] : "../../src/com/melodix/nativeui/MelodixNativeUi.java";
        raw = new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
        src = sanitize(raw);
        L = src.split("\n", -1);
        R = raw.split("\n", -1);
        declAt = new String[L.length + 2];
        for (int i = 0; i < L.length; i++) {
            Matcher d = DECL.matcher(L[i]);
            if (d.find()) declAt[i + 1] = d.group(1);
        }
        System.out.println("SOURCE " + Paths.get(path).toAbsolutePath().normalize() + " (" + R.length + " lines)");
        Matcher cm = Pattern.compile("static\\s+final\\s+int\\s+(\\w+)\\s*=\\s*(\\d+)\\s*;").matcher(src);
        while (cm.find()) CONST.put(cm.group(1), cm.group(2));
        System.out.println("CONST DETAIL_TRIES = " + CONST.get("DETAIL_TRIES"));
        System.out.println();

        System.out.println("== (a) (b) pollers requis ==");
        checkPoller("pollDetail", "n", true);
        checkPoller("pollLibrary", "n", true);
        checkPoller("pollSearch", "n", true);
        checkPoller("collectTracks", "tries", true);
        checkOneShot("typedSearch");
        System.out.println();

        System.out.println("== informatif, hors liste (n'échoue pas) ==");
        checkPoller("fillSearch", "n", false);
        checkPoller("clickPlay", "n", false);
        System.out.println();

        System.out.println("== (c) Runnable postés sans garde isDestroyed : NOT VERIFIED (n'échoue pas) ==");
        checkDestroyGuards();
        System.out.println();

        System.out.println(failures == 0 ? "RESULT (a)(b): PASS" : "RESULT (a)(b): FAIL, " + failures + " check(s) failed");
        System.exit(failures == 0 ? 0 : 1);
    }

    /** Blanks comments and the contents of string and char literals; keeps every newline so line numbers match the file. */
    static String sanitize(String s) {
        StringBuilder o = new StringBuilder(s.length());
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                while (i < n && s.charAt(i) != '\n') { o.append(' '); i++; }
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                o.append("  "); i += 2;
                while (i < n && !(s.charAt(i) == '*' && i + 1 < n && s.charAt(i + 1) == '/')) { o.append(s.charAt(i) == '\n' ? '\n' : ' '); i++; }
                if (i < n) { o.append("  "); i += 2; }
            } else if (c == '"' || c == '\'') {
                o.append(c); i++;
                while (i < n && s.charAt(i) != c) {
                    if (s.charAt(i) == '\\') { o.append(' '); i++; if (i < n) { o.append(' '); i++; } continue; }
                    o.append(s.charAt(i) == '\n' ? '\n' : ' '); i++;
                }
                if (i < n) { o.append(c); i++; }
            } else { o.append(c); i++; }
        }
        return o.toString();
    }

    static int lineOf(int idx) {
        int l = 1;
        for (int i = 0; i < idx; i++) if (src.charAt(i) == '\n') l++;
        return l;
    }

    static String sl(int n) { return n >= 1 && n <= L.length ? L[n - 1] : ""; }

    static String join(int a, int b) {
        StringBuilder s = new StringBuilder();
        for (int i = Math.max(1, a); i <= Math.min(b, L.length); i++) s.append(L[i - 1]).append('\n');
        return s.toString();
    }

    static boolean isPost(String t) { return t.contains("postDelayed(") || t.contains("post("); }

    static long num(String s) {
        if (s == null) return -1;
        String v = s.matches("\\d+") ? s : CONST.get(s);
        return v != null && v.matches("\\d+") ? Long.parseLong(v) : -1;
    }

    static int matchClose(int open, char o, char c) {
        int d = 0;
        for (int i = open; i < src.length(); i++) {
            char ch = src.charAt(i);
            if (ch == o) d++;
            else if (ch == c) { d--; if (d == 0) return i; }
        }
        return -1;
    }

    /** Body of a 4-space-indented method: {openBrace, closeBrace} in src, or null. */
    static int[] methodBody(String name) {
        Matcher m = Pattern.compile("(?m)^    (?:private|public|protected|static|final)\\s+[\\w<>\\[\\],. ]+?\\s+" + name + "\\s*\\(").matcher(src);
        if (!m.find()) return null;
        int p = matchClose(m.end() - 1, '(', ')');
        int b = src.indexOf('{', p);
        return new int[] { b, matchClose(b, '{', '}') };
    }

    /** Body of a Runnable field: private ... name = new Runnable() { ... }. */
    static int[] runnableBody(String name) {
        Matcher m = Pattern.compile("(?m)^\\s*(?:private|public|protected|static|final)[^=\\n]*\\b" + name + "\\s*=\\s*new\\s+Runnable\\s*\\(\\)\\s*\\{").matcher(src);
        if (!m.find()) return null;
        int b = m.end() - 1;
        return new int[] { b, matchClose(b, '{', '}') };
    }

    static void checkPoller(String name, String c, boolean strict) {
        System.out.println("POLLER " + name + " (compteur " + c + ")" + (strict ? "" : " [informatif]"));
        int[] body = methodBody(name);
        if (body == null) { System.out.println("  FAIL déclaration introuvable"); if (strict) failures++; return; }
        int from = lineOf(body[0]), to = lineOf(body[1]);
        Pattern call = Pattern.compile("\\b" + name + "\\s*\\(");
        Pattern adv = Pattern.compile("\\b" + c + "\\s*\\+\\s*1\\b");
        int sites = 0, badA = 0, badB = 0;
        long maxMs = 0;
        for (int ln = from; ln <= to; ln++) {
            if (!call.matcher(sl(ln)).find()) continue;
            if (!(isPost(sl(ln)) || isPost(sl(ln - 1)))) continue;   // direct call, not a reprogramming
            sites++;
            boolean advances = adv.matcher(sl(ln) + "\n" + sl(ln + 1)).find();
            String bound = null, bval = null;
            Matcher bm = Pattern.compile("\\b" + c + "\\s*(<=|>=|<|>)\\s*([A-Za-z_]\\w*|\\d+)").matcher(join(ln - 8, ln));
            while (bm.find()) { bound = bm.group(0); bval = bm.group(2); }
            long bv = num(bval);
            long dl = -1;
            Matcher dm = Pattern.compile("\\}\\s*,\\s*(\\d+)\\s*\\)").matcher(sl(ln) + "\n" + sl(ln + 1));
            if (dm.find()) dl = Long.parseLong(dm.group(1));
            long ms = bv >= 0 && dl >= 0 ? bv * dl : -1;
            if (ms < 0) badA++;
            if (!advances) badB++;
            if (ms > maxMs) maxMs = ms;
            String text = R[ln - 1].trim();
            if (text.length() > 110) text = text.substring(0, 110) + "...";
            System.out.println("  site L" + ln + " : " + text);
            System.out.println("      borne=" + (bound == null ? "AUCUNE (8 lignes avant)" : "\"" + bound + "\" (" + bv + ")")
                    + " delai=" + (dl >= 0 ? dl + " ms" : "inconnu")
                    + " -> duree max " + (ms >= 0 ? ms + " ms" : "ILLIMITEE")
                    + " ; compteur avance=" + (advances ? "oui" : "NON"));
        }
        if (sites == 0) { System.out.println("  aucune reprogrammation (one-shot)"); System.out.println(); return; }
        String tagA = strict ? "" : "INFO ";
        System.out.println("  " + tagA + "(a) bornage essais + duree : " + (badA == 0 ? "PASS, duree max " + maxMs + " ms" : "FAIL, " + badA + " site(s) sans borne"));
        System.out.println("  " + tagA + "(b) compteur avance a chaque reprogrammation : " + (badB == 0 ? "PASS" : "FAIL, " + badB + " site(s) rejoue avec le meme compteur"));
        if (strict) { if (badA > 0) failures++; if (badB > 0) failures++; }
        System.out.println();
    }

    static void checkOneShot(String name) {
        System.out.println("POLLER " + name + " (Runnable champ, one-shot)");
        int[] rb = runnableBody(name);
        if (rb == null) { System.out.println("  FAIL champ introuvable"); failures++; return; }
        String b = src.substring(rb[0], rb[1] + 1);
        Matcher self = Pattern.compile("\\b" + name + "\\b").matcher(b);
        int selfRefs = 0;
        while (self.find()) selfRefs++;
        System.out.println("  auto-reference dans le corps : " + selfRefs + (selfRefs == 0 ? " -> PASS (pas de reprogrammation)" : " -> FAIL"));
        if (selfRefs > 0) failures++;
        Matcher ext = Pattern.compile("\\b(postDelayed|removeCallbacks|post)\\s*\\(\\s*" + name + "\\b").matcher(src);
        List<String> at = new ArrayList<String>();
        while (ext.find()) at.add("L" + lineOf(ext.start()));
        System.out.println("  appels depuis l'exterieur (debounce, une fois par saisie) : " + at);
        System.out.println();
    }

    static void checkDestroyGuards() {
        Matcher m = Pattern.compile("\\b(postDelayed|post|execute|runOnUiThread|withEndAction)\\s*\\(").matcher(src);
        int total = 0, guarded = 0;
        Map<String, int[]> perMethod = new LinkedHashMap<String, int[]>();   // name -> {posts, unguarded}
        List<String> unverified = new ArrayList<String>();
        Pattern firstArg = Pattern.compile("^\\(\\s*(\\w+)\\s*[,)]");
        while (m.find()) {
            int open = m.end() - 1;
            int close = matchClose(open, '(', ')');
            if (close < 0) continue;
            String arg = src.substring(open, close + 1);
            int ln = lineOf(m.start());
            total++;
            boolean ok;
            String note = "";
            Matcher id = firstArg.matcher(arg);
            if (arg.contains("isDestroyed")) ok = true;
            else if (id.find() && id.group(1).equals("this")) ok = join(ln - 6, ln).contains("isDestroyed"); // this = the enclosing Runnable
            else if (id.find() && !arg.contains("new Runnable")) {
                int[] rb = runnableBody(id.group(1));
                ok = rb != null && src.substring(rb[0], rb[1] + 1).contains("isDestroyed");
                if (rb == null) note = " (variable " + id.group(1) + " non resolue)";
            } else ok = false;
            String encl = "?";
            for (int i = ln; i >= 1; i--) if (declAt[i] != null) { encl = declAt[i]; break; }
            int[] pm = perMethod.get(encl);
            if (pm == null) { pm = new int[2]; perMethod.put(encl, pm); }
            pm[0]++;
            if (ok) { guarded++; continue; }
            pm[1]++;
            String text = R[ln - 1].trim();
            if (text.length() > 100) text = text.substring(0, 100) + "...";
            unverified.add("NOT VERIFIED L" + ln + " " + encl + note + " : " + text);
        }
        for (String u : unverified) System.out.println(u);
        System.out.println("  total appels post-like : " + total + ", avec isDestroyed : " + guarded + ", NOT VERIFIED : " + unverified.size());
        System.out.println();
        System.out.println("POLLERS NON GARDES (Runnable poste sans isDestroyed, par methode) :");
        String[] pollers = { "pollDetail", "pollLibrary", "pollSearch", "collectTracks", "fillSearch", "clickPlay" };
        for (String p : pollers) {
            int[] pm = perMethod.get(p);
            if (pm == null) System.out.println("  " + p + " : aucun post");
            else System.out.println("  " + p + " : " + pm[1] + " / " + pm[0] + " post(s) sans isDestroyed");
        }
        int[] tsRb = runnableBody("typedSearch");
        boolean tsGuard = tsRb != null && src.substring(tsRb[0], tsRb[1] + 1).contains("isDestroyed");
        System.out.println("  typedSearch (champ Runnable) : " + (tsGuard ? "garde presente" : "sans isDestroyed"));
    }
}
