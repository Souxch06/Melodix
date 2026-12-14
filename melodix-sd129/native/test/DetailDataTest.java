package com.melodix.nativeui;

import java.util.LinkedHashMap;
import org.json.JSONArray;
import org.json.JSONObject;

/** Rows read -> rows saved -> rows restored -> rows rendered: no step may shorten the list (run by test_native.sh). */
public final class DetailDataTest {
    private static int failures;
    private static void check(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAIL: " + what); } else System.out.println("ok: " + what); }

    static JSONArray rows(int n) throws Exception {
        JSONArray a = new JSONArray();
        for (int i = 0; i < n; i++) {
            String t = i % 5 == 0 ? "Titre éè 🎵🔥 " + i : i % 7 == 0 ? "Long " + i + " " + new String(new char[3000]).replace('\0', 'x') : "Track \"q\" \\ \n " + i;
            a.put(new JSONObject().put("h", "/track/" + i).put("k", i).put("r", i + 2).put("t", t).put("s", "Artïste " + i % 9)
                    .put("i", i % 3 == 0 ? "https://i.scdn.co/image/ab67616d" + i : "").put("x", i % 4 == 0).put("u", i % 11 == 0 ? 1 : 0).put("ms", 180000L + i));
        }
        return a;
    }

    static void roundTrip(int n) throws Exception {
        JSONArray src = rows(n);
        LinkedHashMap<String, JSONObject> cache = new LinkedHashMap<String, JSONObject>();
        for (int p = 0; p < 31; p++) cache.put("/playlist/old" + p, new JSONObject().put("items", rows(2)));
        cache.put("/playlist/x", new JSONObject().put("name", "Flex and chill").put("total", n).put("complete", true).put("items", src));
        String json = MelodixNativeUi.detailsJson(cache.entrySet(), 30);
        LinkedHashMap<String, JSONObject> back = new LinkedHashMap<String, JSONObject>();
        try { MelodixNativeUi.detailsParse(json, back); } catch (Exception e) { check(false, "parse " + n + ": " + e); return; }
        JSONArray got = back.get("/playlist/x").optJSONArray("items");
        boolean same = got != null && got.length() == n;
        for (int i = 0; same && i < n; i++) same = got.getJSONObject(i).toString().equals(src.getJSONObject(i).toString());
        check(same, "saved copy round trip keeps " + n + " rows exactly, in order (json " + json.length() + " chars)");
        check(back.size() == 30 && !back.containsKey("/playlist/old0"), "only the 30 newest pages are kept, the open playlist among them");
    }

    public static void main(String[] a) throws Exception {
        for (int n : new int[] { 1, 26, 51, 500, 2500 }) roundTrip(n);
        for (int n : new int[] { 0, 1, 26, 51, 79, 80, 81, 200, 201, 500, 2500 })
            check(MelodixNativeUi.rowsBuilt(n, false) == n && MelodixNativeUi.rowsBuilt(n, true) == n, "rendered rows == read rows for " + n);
        JSONArray s51 = rows(51), s26 = rows(26), s60 = rows(60);
        check(MelodixNativeUi.rowsToShow(s26, s51) == s51, "a stalled read of 26 never replaces the 51 saved rows on screen");
        check(MelodixNativeUi.rowsToShow(s60, s51) == s60 && MelodixNativeUi.rowsToShow(s51, s51) == s51 && MelodixNativeUi.rowsToShow(s26, null) == s26, "a longer or equal read is shown");
        check(MelodixNativeUi.mayRender(26, 51, false) == false && MelodixNativeUi.mayRender(26, 51, true), "shorter read renders only at the real end");
        check(MelodixNativeUi.gapNote(51, 51).isEmpty() && !MelodixNativeUi.gapNote(26, 51).isEmpty(), "gap note only when fewer rows than announced");
        // Saved copy written off the main thread: assembled from per-page texts, same text as detailsJson; writes are stamped, the newest snapshot wins whichever thread runs it
        {
            LinkedHashMap<String, JSONObject> cache = new LinkedHashMap<String, JSONObject>();
            for (int p = 0; p < 33; p++) cache.put("/playlist/p" + p + "?si=a/b", new JSONObject().put("name", "L\u00e9 \"" + p).put("total", 51).put("complete", p % 2 == 0).put("items", rows(p % 5 == 0 ? 51 : 3)));
            java.util.List<java.util.Map.Entry<String, JSONObject>> l = new java.util.ArrayList<java.util.Map.Entry<String, JSONObject>>(cache.entrySet());
            java.util.List<String[]> pages = new java.util.ArrayList<String[]>();
            for (int i = l.size() - 30; i < l.size(); i++) pages.add(new String[] { l.get(i).getKey(), l.get(i).getValue().toString() });
            check(MelodixNativeUi.assembleDetails(pages).equals(MelodixNativeUi.detailsJson(cache.entrySet(), 30)), "assembled saved copy is the same text as detailsJson (30 newest, in order, keys escaped)");
            check(MelodixNativeUi.assembleDetails(new java.util.ArrayList<String[]>()).equals("{}"), "assembled empty saved copy is {}");
            final java.util.List<String> sunk = new java.util.ArrayList<String>();
            MelodixNativeUi.SeqWriter.Sink sink = new MelodixNativeUi.SeqWriter.Sink() { @Override public void put(String j) { sunk.add(j); } };
            MelodixNativeUi.SeqWriter w = new MelodixNativeUi.SeqWriter();
            check(w.write(2, "two", sink) && !w.write(1, "one", sink) && !w.write(2, "again", sink) && w.write(3, "three", sink) && sunk.toString().equals("[two, three]"), "a write older than (or equal to) the newest one already done is dropped");
            // two threads race 1000 snapshots each, numbered in order: whatever the interleaving the last sink value is the highest number and values never go down
            final MelodixNativeUi.SeqWriter rw = new MelodixNativeUi.SeqWriter();
            final long[] seen = { 0 }; final boolean[] down = { false };
            final MelodixNativeUi.SeqWriter.Sink rs = new MelodixNativeUi.SeqWriter.Sink() { @Override public void put(String j) { long v = Long.parseLong(j); if (v < seen[0]) down[0] = true; seen[0] = v; } };
            Thread[] th = new Thread[2];
            for (int t = 0; t < 2; t++) { final int off = t; th[t] = new Thread(new Runnable() { @Override public void run() { for (long q = 1 + off; q <= 2000; q += 2) rw.write(q, String.valueOf(q), rs); } }); th[t].start(); }
            for (Thread t : th) t.join();
            check(seen[0] == 2000 && !down[0], "two threads writing numbered snapshots: the newest ends last, nothing older is ever written after a newer one");
            JSONObject o = new JSONObject().put("a", 1).put("b", new JSONArray().put(1)).put("c", "x");
            JSONObject cp = new JSONObject(o, MelodixNativeUi.jsonNames(o)); cp.put("b", new JSONArray());
            check(cp.length() == 3 && cp.optInt("a") == 1 && o.optJSONArray("b").length() == 1 && MelodixNativeUi.jsonNames(new JSONObject()).length == 0, "shallow copy of a page keeps every key and leaves the original alone");
        }
        System.out.println(failures == 0 ? "DetailDataTest: all ok" : "DetailDataTest: " + failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
