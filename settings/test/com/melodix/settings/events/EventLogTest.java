package com.melodix.settings.events;

import com.melodix.settings.prefs.MemoryPrefStore;
import com.melodix.settings.prefs.PrefStore;

import java.util.List;

/** Plain-Java checks (no framework). Run by scripts/test_settings_prefs.sh. */
public final class EventLogTest {
    private static int failures = 0;

    private static void check(boolean ok, String name) {
        if (!ok) { failures++; System.out.println("FAIL: " + name); }
        else System.out.println("ok: " + name);
    }

    static final class FakeClock implements EventLog.Clock {
        long t = 1000000;
        public long now() { return t; }
    }

    static final class FailingStore implements PrefStore {
        boolean failWrites = true;
        String value;
        public String readRaw(String id) { return value; }
        public void writeRaw(String id, String raw) { if (failWrites) throw new IllegalStateException("disk full"); value = raw; }
        public void remove(String id) { value = null; }
    }

    public static void main(String[] args) {
        // Creation and ordering
        MemoryPrefStore store = new MemoryPrefStore();
        FakeClock clock = new FakeClock();
        EventLog log = new EventLog(store, clock);
        check(log.list().isEmpty(), "empty store gives an empty history");
        log.add(EventCategory.LIBRARY, "Bibliothèque synchronisée", false, null);
        clock.t += 60000;
        log.add(EventCategory.PLAYLIST, "Playlist créée", false, null);
        clock.t += 60000;
        log.add(EventCategory.ERROR, "Erreur réseau", true, null);
        List<Event> all = log.list();
        check(all.size() == 3, "three events created");
        check(all.get(0).category == EventCategory.ERROR && all.get(2).category == EventCategory.LIBRARY, "history is newest first");
        check(all.get(0).id > all.get(1).id, "ids increase");
        check(log.list(EventCategory.PLAYLIST).size() == 1, "filter by category");
        check(log.list(EventCategory.WARNING).isEmpty(), "empty category returns nothing");

        // Persistence across a restart
        EventLog reloaded = new EventLog(store, clock);
        check(reloaded.list().size() == 3, "history survives a reload");
        check(reloaded.list().get(0).message.equals("Erreur réseau"), "message survives a reload");
        check(reloaded.list().get(0).important, "important flag survives a reload");
        Event next = reloaded.add(EventCategory.INFO, "après redémarrage", false, null);
        check(next.id == 4, "ids continue after a reload");

        // Special characters survive
        reloaded.add(EventCategory.SETTINGS, "tab\there\nnew line \\ slash", false, null);
        EventLog again = new EventLog(store, clock);
        check(again.list().get(0).message.equals("tab\there\nnew line \\ slash"), "tabs, newlines and backslashes survive");

        // Duplicates
        MemoryPrefStore s2 = new MemoryPrefStore();
        FakeClock c2 = new FakeClock();
        EventLog dup = new EventLog(s2, c2);
        dup.add(EventCategory.WARNING, "Connexion lente", false, "slow-net");
        c2.t += 3000;
        Event merged = dup.add(EventCategory.WARNING, "Connexion lente", false, "slow-net");
        check(dup.list().size() == 1 && merged.count == 2, "same key inside the window merges");
        c2.t += EventLog.DEDUPE_WINDOW_MS + 1;
        dup.add(EventCategory.WARNING, "Connexion lente", false, "slow-net");
        check(dup.list().size() == 2, "same key after the window is a new event");
        dup.add(EventCategory.INFO, "Connexion lente", false, "slow-net");
        check(dup.list().size() == 3, "same key in another category is not merged");
        dup.add(EventCategory.INFO, "sans clé", false, null);
        dup.add(EventCategory.INFO, "sans clé", false, null);
        check(dup.list().size() == 5, "events without a key are never merged");

        // Deletion
        log.clear(false);
        check(log.list().size() == 1 && log.list().get(0).important, "clear keeps important events");
        log.clear(true);
        check(log.list().isEmpty(), "clear all removes everything");
        check(new EventLog(store, clock).list().isEmpty(), "clear is persisted");

        // Missing data
        Event blank = log.add(null, null, false, null);
        check(blank.category == EventCategory.INFO && blank.message.equals(""), "missing category and message get safe values");

        // Corrupted data
        MemoryPrefStore bad = new MemoryPrefStore();
        bad.writeRaw(EventLog.KEY, "garbage line\n7\t2000\tunknowncat\t0\t1\t\tfuture category\n8\tnotanumber\tinfo\t0\t1\t\tbad time\n9\t3000\tinfo\t1\t1\t\tgood one\n");
        EventLog tolerant = new EventLog(bad, new FakeClock());
        check(tolerant.list().size() == 1 && tolerant.list().get(0).message.equals("good one"), "corrupted lines are skipped, valid ones kept");
        check(tolerant.skippedOnLoad() == 3, "skipped lines are counted");
        check(tolerant.add(EventCategory.INFO, "x", false, null).id == 10, "ids continue after the highest valid id");

        // Storage errors
        FailingStore failing = new FailingStore();
        EventLog fragile = new EventLog(failing, new FakeClock());
        fragile.add(EventCategory.ERROR, "écriture impossible", true, null);
        check(fragile.lastSaveFailed(), "a failed write is reported");
        check(fragile.list().size() == 1, "a failed write keeps the event in memory");
        failing.failWrites = false;
        fragile.add(EventCategory.INFO, "disque revenu", false, null);
        check(!fragile.lastSaveFailed() && new EventLog(failing, new FakeClock()).list().size() == 2, "next successful write saves everything");

        // Capacity: ordinary events go first, important ones stay
        MemoryPrefStore s3 = new MemoryPrefStore();
        FakeClock c3 = new FakeClock();
        EventLog big = new EventLog(s3, c3);
        big.add(EventCategory.ERROR, "à garder", true, null);
        for (int i = 0; i < EventLog.CAPACITY + 50; i++) { c3.t += 1; big.add(EventCategory.INFO, "n" + i, false, null); }
        check(big.list().size() == EventLog.CAPACITY, "history is capped");
        check(big.list(EventCategory.ERROR).size() == 1, "important event survives the cap");

        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("event log tests: all passed");
    }
}
