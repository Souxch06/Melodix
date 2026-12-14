package com.melodix.nativeui;

import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Prefs as written by older / newer versions, read back by the real pure restore functions (run by test_native.sh). */
public final class PersistenceTest {
    private static int failures;
    private static void check(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAIL: " + what); } else System.out.println("ok: " + what); }

    public static void main(String[] a) throws Exception {
        long now = 1_700_000_000_000L, six = 6L * 3600 * 1000;
        // v(N-3): first histories (title/artist/cover only, cap 20), saved page without total/complete, plain recents.
        Map<String, Object> v3 = new HashMap<String, Object>();
        v3.put("played", new JSONArray().put(new JSONObject().put("t", "Old").put("s", "A").put("i", "")).toString());
        v3.put("details", new JSONObject().put("/playlist/p1", new JSONObject().put("name", "P").put("items", new JSONArray().put(new JSONObject().put("h", "/track/1").put("t", "x")))).toString());
        v3.put("recent", new JSONArray().put("daft punk").toString());
        Map<String, Object> m = new HashMap<String, Object>(v3);
        // v(N-2): + total, complete, search results, library.
        m.put("details", new JSONObject().put("/playlist/p1", new JSONObject().put("total", 51).put("complete", true).put("items", new JSONArray().put(new JSONObject().put("h", "/track/1")))).put("/album/a1", new JSONObject().put("items", new JSONArray())).toString());
        m.put("sres", new JSONObject().put("daft punk", new JSONArray().put(new JSONObject().put("t", "One More Time"))).toString());
        m.put("library", new JSONArray().put(new JSONObject().put("t", "L").put("h", "/playlist/z")).toString());
        MelodixNativeUi.Restored r = MelodixNativeUi.restore(m);
        check(r.details.size() == 2 && r.details.get("/playlist/p1").optInt("total") == 51 && r.library.length() == 1 && r.recent.length() == 1 && r.sres.optJSONArray("daft punk") != null && r.bad == 0, "v(N-2) cache restored whole");
        check(MelodixNativeUi.PlayLog.parse((String) v3.get("played")).optJSONObject(0).optString("th").isEmpty() && !MelodixNativeUi.PlayLog.resumable(MelodixNativeUi.PlayLog.parse((String) v3.get("played")).optJSONObject(0)), "v(N-3) played entry (no links) read, not resumable, no crash");
        check(MelodixNativeUi.restore(v3).details.get("/playlist/p1").optInt("total", 0) == 0, "v(N-3) saved page without total/complete restored with defaults");
        // v(N-1)/newer: unknown fields and unknown keys are ignored, nothing lost.
        Map<String, Object> n = new HashMap<String, Object>(m);
        n.put("details", new JSONObject().put("/playlist/p1", new JSONObject().put("total", 9).put("future", new JSONObject().put("z", 1)).put("items", new JSONArray())).toString());
        n.put("future_key", "x"); n.put("schema", 7);
        r = MelodixNativeUi.restore(n);
        check(r.details.get("/playlist/p1").has("future") && r.library.length() == 1 && r.bad == 0, "newer unknown fields kept, unknown keys ignored");
        check(MelodixNativeUi.migrate(0) == MelodixNativeUi.SCHEMA && MelodixNativeUi.migrate(7) == 7, "migrate stamps old files, never lowers a newer schema");
        // Damage: each bad value costs only itself.
        Map<String, Object> bad = new HashMap<String, Object>(m);
        bad.put("library", "{not json"); bad.put("recent", 42); bad.put("sres", "[1]");
        r = MelodixNativeUi.restore(bad);
        check(r.library == null && r.recent == null && r.sres == null && r.details.size() == 2 && r.bad == 2, "bad library/sres do not wipe details (wrong-type value counts as absent)");
        JSONObject mixed = new JSONObject().put("/a", new JSONObject().put("items", new JSONArray())).put("/b", "oops").put("/c", new JSONArray()).put("/d", new JSONObject());
        bad.put("details", mixed.toString()); r = MelodixNativeUi.restore(bad);
        check(r.details.size() == 2 && r.details.containsKey("/a") && r.details.containsKey("/d") && r.bad == 4, "one damaged page dropped alone, the others kept");
        bad.put("details", "garbage"); check(MelodixNativeUi.restore(bad).details.isEmpty(), "unparseable details: empty, no exception");
        check(MelodixNativeUi.restore(new HashMap<String, Object>()).bad == 0, "empty prefs: nothing restored, nothing reported damaged");
        // nav_state: v1 shape, damaged, future, expired.
        String ok = MelodixNativeUi.encodeNav("library", "/playlist/z", 120, now);
        check(MelodixNativeUi.decodeNav(ok, now + 1000, six)[1].equals("/playlist/z"), "nav_state current shape restored");
        check(MelodixNativeUi.decodeNav("{\"tab\":\"search\",\"at\":" + now + ",\"newer\":[1]}", now, six)[0].equals("search"), "nav_state with unknown field restored");
        check(MelodixNativeUi.decodeNav("{\"tab\":\"podcasts\",\"at\":" + now + "}", now, six) == null && MelodixNativeUi.decodeNav("[1", now, six) == null && MelodixNativeUi.decodeNav(ok, now + 7 * 3600 * 1000, six) == null && MelodixNativeUi.decodeNav("{\"tab\":\"home\",\"at\":" + now + ",\"href\":\"http://x\"}", now, six)[1].isEmpty(), "nav_state unknown tab / damaged / expired ignored, foreign href dropped");
        // home_order / hidden: older shapes (only some keys, unknown keys, non-strings) keep the user's order.
        java.util.List<String> avail = java.util.Arrays.asList("resume", "recent", "viewed", "artists", "s:Mix");
        check(MelodixNativeUi.orderKeys(avail, new JSONArray("[\"viewed\",\"gone\",\"viewed\",\"resume\"]")).toString().equals("[viewed, resume, recent, artists, s:Mix]"), "home_order older/partial: order kept, unknown dropped, new sections appended");
        check(MelodixNativeUi.orderKeys(avail, new JSONArray("[1,null,{}]")).equals(avail), "home_order with junk entries falls back to defaults without loss");
        System.out.println(failures == 0 ? "PersistenceTest: all ok" : "PersistenceTest: " + failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
