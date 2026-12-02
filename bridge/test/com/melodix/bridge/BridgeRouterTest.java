package com.melodix.bridge;

import com.melodix.library.Json;
import com.melodix.library.Library;
import com.melodix.settings.events.EventCategory;
import com.melodix.settings.events.EventLog;
import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.MemoryPrefStore;
import com.melodix.settings.prefs.PrefStore;
import com.melodix.settings.prefs.Preferences;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** Plain-Java checks (no framework). Run by scripts/test_bridge.sh. */
public final class BridgeRouterTest {
    private static int failures = 0;

    private static void check(boolean ok, String name) {
        if (!ok) { failures++; System.out.println("FAIL: " + name); }
        else System.out.println("ok: " + name);
    }

    private static Map<?, ?> reply(String s) { return (Map<?, ?>) Json.parse(s); }
    private static boolean ok(String s) { return Boolean.TRUE.equals(reply(s).get("ok")); }
    private static String err(String s) { return String.valueOf(reply(s).get("error")); }

    private static String msg(int id, String op, String data) {
        return "{\"v\":1,\"id\":" + id + ",\"op\":\"" + op + "\"" + (data == null ? "" : ",\"data\":" + data) + "}";
    }

    public static void main(String[] args) throws Exception {
        MemoryPrefStore store = new MemoryPrefStore();
        final long[] now = {1000000};
        EventLog events = new EventLog(store, new EventLog.Clock() { public long now() { return now[0]; } });
        Preferences prefs = new Preferences(store);
        Library library = new Library();
        final BridgeRouter r = new BridgeRouter(library, prefs, events);

        // Library data
        String rows = "[{\"uri\":\"spotify:track:AAA111\",\"title\":\"T\",\"subtitle\":\"A\"},{\"title\":\"info row\"}]";
        String res = r.handle(msg(1, "library.playlist", "{\"uri\":\"spotify:playlist:P1\",\"name\":\"Mix\",\"rows\":" + JsonOut.str(rows) + "}"));
        check(ok(res) && ((Double) reply(res).get("added")) == 1 && ((Double) reply(res).get("skipped")) == 1, "playlist rows reach the library");
        check(((Double) reply(res).get("id")) == 1, "reply carries the request id");
        check(ok(r.handle(msg(2, "library.liked", "{\"ids\":" + JsonOut.str("{\"spotify:track:AAA111\":1}") + "}"))) && library.isLiked("spotify:track:AAA111"), "liked ids reach the library");
        String count = r.handle(msg(3, "library.count", null));
        check(ok(count) && ((Double) reply(count).get("tracks")) == 1, "library count is returned");
        check(err(r.handle(msg(4, "library.playlist", "{\"uri\":\"javascript:alert(1)\",\"rows\":\"[]\"}"))).equals("bad-uri"), "non-Spotify uri is refused");
        check(err(r.handle(msg(5, "library.playlist", "{\"uri\":\"spotify:playlist:P2\",\"rows\":\"[{\"}"))).equals("unreadable-rows"), "corrupted rows are refused");
        check(err(r.handle(msg(6, "library.liked", "{\"ids\":42}"))).equals("bad-ids"), "wrong type for ids is refused");

        // Preferences (read only)
        prefs.set(Appearance.THEME, "dark");
        Map<?, ?> values = (Map<?, ?>) reply(r.handle(msg(7, "prefs.appearance", null))).get("values");
        check("dark".equals(values.get(Appearance.THEME.id)) && values.size() == Appearance.ALL.size(), "appearance preferences are returned");
        check(err(r.handle(msg(8, "prefs.set", "{\"id\":\"appearance.theme\",\"value\":\"light\"}"))).equals("unknown-op"), "the page cannot change preferences");
        check(prefs.get(Appearance.THEME).equals("dark"), "preferences unchanged after a refused write");

        // Events
        check(ok(r.handle(msg(9, "events.add", "{\"category\":\"error\",\"message\":\"Réseau indisponible\",\"key\":\"net\"}"))), "an error event is recorded");
        check(err(r.handle(msg(10, "events.add", "{\"category\":\"settings\",\"message\":\"x\"}"))).equals("bad-category"), "the page cannot post settings events");
        check(err(r.handle(msg(11, "events.add", "{\"category\":\"confirm\",\"message\":\"x\"}"))).equals("bad-category"), "the page cannot post confirmations");
        check(err(r.handle(msg(12, "events.add", "{\"category\":\"info\",\"message\":\"\"}"))).equals("bad-message"), "empty event message is refused");
        StringBuilder longMsg = new StringBuilder(); for (int i = 0; i < 301; i++) longMsg.append('x');
        check(err(r.handle(msg(13, "events.add", "{\"category\":\"info\",\"message\":\"" + longMsg + "\"}"))).equals("bad-message"), "overlong event message is refused");
        Map<?, ?> recent = reply(r.handle(msg(14, "events.recent", null)));
        check(((java.util.List<?>) recent.get("events")).size() == 1, "recent events are returned");
        check(events.list(EventCategory.ERROR).size() == 1, "event stored in the event log");

        // Invalid and empty messages
        check(err(r.handle(null)).equals("empty"), "null message");
        check(err(r.handle("")).equals("empty"), "empty message");
        check(err(r.handle("not json")).equals("bad-json"), "invalid JSON");
        check(err(r.handle("[1,2]")).equals("not-an-object"), "JSON array instead of object");
        check(err(r.handle("{\"v\":2,\"id\":1,\"op\":\"library.count\"}")).equals("bad-version"), "unknown protocol version");
        check(err(r.handle("{\"v\":1,\"id\":1}")).equals("no-op"), "missing operation");
        check(err(r.handle("{\"v\":1,\"id\":1,\"op\":\"library.count\",\"data\":[1]}")).equals("bad-data"), "data must be an object");
        check(err(r.handle(msg(15, "nativeLogout", null))).equals("unknown-op"), "sign-in operations are not reachable");
        StringBuilder huge = new StringBuilder("{\"v\":1,\"op\":\"x\",\"pad\":\""); while (huge.length() <= BridgeRouter.MAX_MESSAGE_CHARS) huge.append("aaaaaaaaaa"); huge.append("\"}");
        check(err(r.handle(huge.toString())).equals("too-large"), "oversized message refused before parsing");

        // Communication errors: a storage failure is reported, not thrown
        PrefStore failing = new PrefStore() {
            public String readRaw(String id) { return null; }
            public void writeRaw(String id, String raw) { throw new IllegalStateException("disk"); }
            public void remove(String id) { }
        };
        BridgeRouter fr = new BridgeRouter(new Library(), new Preferences(failing), new EventLog(failing, new EventLog.Clock() { public long now() { return 1; } }));
        String saved = fr.handle(msg(16, "events.add", "{\"category\":\"warn\",\"message\":\"x\"}"));
        check(ok(saved) && Boolean.FALSE.equals(reply(saved).get("saved")), "a storage failure is reported in the reply");

        // Reply script is safe JavaScript and round-trips the reply
        String tricky = "{\"v\":1,\"id\":1,\"ok\":false,\"error\":\"</script>\\u2028\"}";
        String script = BridgeRouter.replyScript(tricky);
        check(!script.contains("</script>") && !script.contains(" "), "reply script cannot close a script tag or break a JS line");
        String literal = script.substring(script.indexOf('(', script.indexOf("__melodixBridgeReply(")) + 1, script.lastIndexOf(')'));
        check(tricky.equals(Json.parse(literal)), "reply script carries the exact reply");

        // Concurrent calls from several threads
        final int threads = 8, perThread = 50;
        final CountDownLatch go = new CountDownLatch(1), done = new CountDownLatch(threads);
        final AtomicInteger bad = new AtomicInteger();
        for (int t = 0; t < threads; t++) {
            final int tt = t;
            new Thread(new Runnable() { public void run() {
                try {
                    go.await();
                    for (int i = 0; i < perThread; i++) {
                        String id = "spotify:track:T" + tt + "X" + i;
                        String rr = "[{\"uri\":\"" + id + "\",\"title\":\"t\",\"subtitle\":\"a\"}]";
                        String out = r.handle(msg(1000 + i, "library.playlist", "{\"uri\":\"spotify:playlist:C" + tt + "\",\"rows\":" + JsonOut.str(rr) + "}"));
                        if (!ok(out)) bad.incrementAndGet();
                        if (!ok(r.handle(msg(2000 + i, "events.add", "{\"category\":\"info\",\"message\":\"m" + tt + "\"}")))) bad.incrementAndGet();
                    }
                } catch (Throwable e) { bad.incrementAndGet(); }
                finally { done.countDown(); }
            } }).start();
        }
        go.countDown();
        done.await();
        check(bad.get() == 0, "no failure under concurrent calls");
        check(library.tracks().size() == 1 + threads * perThread, "every concurrent track is kept");
        check(events.list().size() == EventLog.CAPACITY, "event log stays bounded under load");

        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("bridge tests: all passed");
    }
}
