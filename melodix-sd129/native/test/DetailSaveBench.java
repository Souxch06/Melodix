package com.melodix.nativeui;

import java.util.LinkedHashMap;
import org.json.JSONArray;
import org.json.JSONObject;

/** Cost of the saved-copy serialisation (detailsJson: what saveDetailsNow does on the main thread). Not part of test_native.sh; prints ms.
 *  Run: java -cp OUT:android-all.jar com.melodix.nativeui.DetailSaveBench (OUT = the test_native.sh class dir). Rows as TRACK_SCROLL_JS returns them. */
public final class DetailSaveBench {
    static JSONArray rows(int n, int page) throws Exception {
        JSONArray a = new JSONArray();
        for (int i = 0; i < n; i++)
            a.put(new JSONObject().put("h", "/track/4uLU6hMCjMI75M1A2tKUQC" + page + i).put("k", i).put("r", i + 2).put("t", "Titre numéro " + i + " (feat. Artiste)").put("s", "Artiste " + i % 9)
                    .put("i", "https://i.scdn.co/image/ab67616d00004851b8d2c1f3a6e5d4c3b2a19087" + i % 40).put("u", 0));
        return a;
    }
    static long ms(int rowsPerPage, int pages) throws Exception {
        LinkedHashMap<String, JSONObject> cache = new LinkedHashMap<String, JSONObject>();
        for (int p = 0; p < pages; p++) cache.put("/playlist/p" + p, new JSONObject().put("name", "Liste " + p).put("owner", "Zoé").put("total", rowsPerPage).put("complete", true).put("items", rows(rowsPerPage, p)));
        for (int w = 0; w < 30; w++) MelodixNativeUi.detailsJson(cache.entrySet(), 30); // JIT warm-up
        long best = Long.MAX_VALUE; int chars = 0;
        for (int r = 0; r < 7; r++) { long t = System.nanoTime(); chars = MelodixNativeUi.detailsJson(cache.entrySet(), 30).length(); best = Math.min(best, System.nanoTime() - t); }
        System.out.printf("%5d rows x %2d pages: %8.2f ms  (%d KB json)%n", rowsPerPage, pages, best / 1e6, chars / 1024);
        return best;
    }
    public static void main(String[] a) throws Exception {
        System.out.println("-- before: whole saved copy serialised on the main thread (detailsJson)");
        for (int n : new int[] { 51, 500, 2500 }) for (int p : new int[] { 1, 10, 30 }) ms(n, p);
        System.out.println("-- after: main thread = JSON text of the ONE changed page; worker = concatenation of the 30 cached texts");
        for (int n : new int[] { 51, 500, 2500 }) {
            JSONObject page = new JSONObject().put("name", "L").put("total", n).put("complete", true).put("items", rows(n, 0));
            java.util.List<String[]> l = new java.util.ArrayList<String[]>();
            for (int p = 0; p < 30; p++) l.add(new String[] { "/playlist/p" + p, page.toString() });
            for (int w = 0; w < 30; w++) { page.toString(); MelodixNativeUi.assembleDetails(l); }
            long one = Long.MAX_VALUE, cat = Long.MAX_VALUE;
            for (int r = 0; r < 7; r++) { long t = System.nanoTime(); page.toString(); one = Math.min(one, System.nanoTime() - t); t = System.nanoTime(); MelodixNativeUi.assembleDetails(l); cat = Math.min(cat, System.nanoTime() - t); }
            System.out.printf("%5d rows: main one page %7.2f ms | worker assemble 30 pages %7.2f ms%n", n, one / 1e6, cat / 1e6);
        }
    }
}
