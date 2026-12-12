import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Regression P1-4 : Accueil -> artiste -> album -> Retour.
 * Lit openDetail() et handleBack() dans MelodixNativeUi.java (texte réel, accolades appariées),
 * vérifie les instructions attendues, puis rejoue la séquence sur un modèle de visibilité
 * qui suit ces instructions.
 * Usage : java BackOriginTest.java [chemin/vers/MelodixNativeUi.java]
 * Attendu : ECHEC sur le code actuel, SUCCES une fois patches/p1/retour.diff appliqué.
 */
public class BackOriginTest {
    static String src;

    static String method(String signature) {
        int s = src.indexOf(signature);
        if (s < 0) throw new AssertionError("méthode absente : " + signature);
        int depth = 0;
        for (int i = src.indexOf('{', s); i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return src.substring(s, i + 1);
        }
        throw new AssertionError("accolade non fermée : " + signature);
    }

    // Vrai si les calculs d'origine ne s'exécutent qu'à la première ouverture (détail non encore ouvert).
    static boolean originOnlyOnFirstOpen(String open) {
        String guard = "if (!detailOpen)";
        int g = open.indexOf(guard);
        if (g < 0) return false;
        int setTrue = open.indexOf("detailOpen = true;");
        return g < setTrue && open.indexOf("detailFromHome =", g) > g && open.indexOf("detailFromHome =", g) < open.indexOf('}', open.indexOf("detailFromHome =", g));
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("instruction attendue absente : " + what);
    }

    // Modèle d'état : onglet, visibilité des vues et drapeaux, comme dans le code lu.
    static String tab = "home";
    static boolean pageAreaVisible = true, searchVisible = false, libraryVisible = false;
    static boolean detailOpen, fromHome, fromSearch;
    static String screen = "home";
    static boolean firstOnly;

    static void openDetail(String target) {
        boolean compute = !firstOnly || !detailOpen;
        if (compute) {
            fromSearch = "search".equals(tab) && searchVisible;
            fromHome = "home".equals(tab) && pageAreaVisible;
        }
        detailOpen = true;
        pageAreaVisible = false;
        searchVisible = false;
        libraryVisible = true;
        screen = target;
    }

    static void handleBack() {
        if (!detailOpen) return;
        detailOpen = false;
        if (fromSearch) {
            fromSearch = false; libraryVisible = false; searchVisible = true; screen = "search";
        } else if (fromHome) {
            fromHome = false; libraryVisible = false; pageAreaVisible = true; screen = "home";
        } else {
            screen = "library";
        }
    }

    static void expectScreen(String expected, String label, int failures[]) {
        System.out.println(label + " -> écran = " + screen + " (attendu " + expected + ")");
        if (!expected.equals(screen)) failures[0]++;
    }

    public static void main(String[] args) throws Exception {
        String path = args.length > 0 ? args[0]
                : "/home/user/Melodix/melodix-sd129/native/src/com/melodix/nativeui/MelodixNativeUi.java";
        src = new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
        String open = method("private void openDetail(");
        String back = method("private boolean handleBack(");

        check(open.contains("detailFromSearch = TAB_SEARCH.equals(tab) && searchPane.getVisibility() == View.VISIBLE;"), "calcul detailFromSearch");
        check(open.contains("detailFromHome = TAB_HOME.equals(tab) && pageArea.getVisibility() == View.VISIBLE;"), "calcul detailFromHome");
        check(back.contains("} else if (detailFromHome) {"), "branche detailFromHome de handleBack");
        firstOnly = originOnlyOnFirstOpen(open);
        System.out.println("calcul d'origine limité à la première ouverture : " + firstOnly);

        int[] failures = {0};

        // Séquence 1 : Accueil -> artiste -> album -> Retour (attendu : accueil)
        tab = "home"; pageAreaVisible = true; searchVisible = false; libraryVisible = false;
        detailOpen = false; fromHome = false; fromSearch = false; screen = "home";
        openDetail("artist");
        openDetail("album");
        handleBack();
        expectScreen("home", "Accueil -> artiste -> album -> Retour", failures);

        // Séquence 2 : Recherche -> artiste -> album -> Retour (attendu : recherche)
        tab = "search"; pageAreaVisible = false; searchVisible = true; libraryVisible = false;
        detailOpen = false; fromHome = false; fromSearch = false; screen = "search";
        openDetail("artist");
        openDetail("album");
        handleBack();
        expectScreen("search", "Recherche -> artiste -> album -> Retour", failures);

        // Séquence 3 : Accueil -> artiste -> Retour (attendu : accueil, déjà correct)
        tab = "home"; pageAreaVisible = true; searchVisible = false; libraryVisible = false;
        detailOpen = false; fromHome = false; fromSearch = false; screen = "home";
        openDetail("artist");
        handleBack();
        expectScreen("home", "Accueil -> artiste -> Retour", failures);

        if (failures[0] > 0) throw new AssertionError(failures[0] + " séquence(s) en échec");
        System.out.println("OK");
    }
}
