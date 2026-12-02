package com.melodix.library;

import java.util.List;

/** Plain-Java checks for the library screen logic. Run by scripts/test_library.sh. */
public final class LibraryScreenTest {
    private static int failures = 0;

    private static void check(boolean ok, String name) {
        if (!ok) { failures++; System.out.println("FAIL: " + name); }
        else System.out.println("ok: " + name);
    }

    public static void main(String[] args) {
        Library empty = new Library();
        LibraryScreen es = new LibraryScreen(empty);
        check(es.rows(LibraryScreen.Tab.TRACKS, "", false).isEmpty(), "empty library shows no rows");
        check(LibraryScreen.emptyMessage(LibraryScreen.Tab.TRACKS, "", empty).startsWith("Rien reçu"), "empty library explains where data comes from");

        Library lib = new Library();
        lib.loadPlaylistCache("spotify:playlist:P1", "Zen", "[{\"uri\":\"spotify:track:A1\",\"title\":\"Zebra\",\"subtitle\":\"Écho\"},{\"uri\":\"spotify:track:B2\",\"title\":\"Alpha\",\"subtitle\":\"Bravo\",\"album\":\"Disque\"},{\"uri\":\"spotify:track:C3\",\"title\":\"\",\"subtitle\":\"\"}]");
        lib.loadPlaylistCache("spotify:playlist:P2", "Apéro", "[{\"uri\":\"spotify:track:B2\",\"title\":\"Alpha\",\"subtitle\":\"Bravo\"}]");
        lib.loadPlaylistCache("spotify:collection:tracks", "Titres likés", "[{\"uri\":\"spotify:track:A1\",\"title\":\"Zebra\",\"subtitle\":\"Écho\"}]");
        lib.markLikedFromPlaylist("spotify:collection:tracks");
        LibraryScreen s = new LibraryScreen(lib);

        List<LibraryScreen.Row> tracks = s.rows(LibraryScreen.Tab.TRACKS, "", true);
        check(tracks.size() == 3, "tracks tab lists every received track once");
        check(tracks.get(0).title.equals("Alpha") && tracks.get(1).title.equals("Zebra"), "tracks sorted A-Z on request");
        check(tracks.get(2).title.equals("Titre inconnu") && tracks.get(2).subtitle.equals("Artiste inconnu"), "missing title and artist are labelled, not invented");
        check(s.rows(LibraryScreen.Tab.TRACKS, "", false).get(0).title.equals("Zebra"), "unsorted keeps the received order");
        check(s.rows(LibraryScreen.Tab.TRACKS, "echo", false).size() == 1, "search ignores accents (Écho)");
        check(s.rows(LibraryScreen.Tab.TRACKS, "disque", false).size() == 1, "search covers the album");
        check(s.rows(LibraryScreen.Tab.LIKED, "", false).size() == 1 && s.rows(LibraryScreen.Tab.LIKED, "", false).get(0).key.equals("spotify:track:A1"), "liked tab shows liked tracks");

        List<LibraryScreen.Row> pls = s.rows(LibraryScreen.Tab.PLAYLISTS, "", true);
        check(pls.size() == 3 && pls.get(0).title.equals("Apéro") && pls.get(0).opensPlaylist, "playlists sorted A-Z and openable");
        check(pls.get(0).subtitle.equals("1 titre") && s.rows(LibraryScreen.Tab.PLAYLISTS, "zen", false).get(0).subtitle.equals("3 titres"), "playlist rows show the track count");
        check(s.playlistRows("spotify:playlist:P1", "").size() == 3, "opening a playlist lists its tracks");
        check(s.playlistRows("spotify:playlist:P1", "alpha").size() == 1, "search inside an open playlist");
        check(s.playlistRows("spotify:playlist:NONE", "").isEmpty(), "unknown playlist opens empty");

        check(s.rows(LibraryScreen.Tab.ARTISTS, "", false).size() == 2, "artists tab lists distinct names");
        check(s.rows(LibraryScreen.Tab.ALBUMS, "", false).size() == 1, "albums tab only lists albums present in the data");
        check(LibraryScreen.emptyMessage(LibraryScreen.Tab.TRACKS, "xyz", lib).contains("xyz"), "empty search names the query");

        // Several hundred tracks stay fast enough for a background search.
        Library big = new Library();
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 300; i++) { if (i > 0) sb.append(','); sb.append("{\"uri\":\"spotify:track:T").append(i).append("\",\"title\":\"Titre ").append(i).append("\",\"subtitle\":\"Artiste ").append(i % 20).append("\"}"); }
        big.loadPlaylistCache("spotify:playlist:BIG", "Grosse", sb.append(']').toString());
        LibraryScreen bs = new LibraryScreen(big);
        long t0 = System.nanoTime();
        for (int i = 0; i < 50; i++) bs.rows(LibraryScreen.Tab.TRACKS, "artiste " + (i % 20), true);
        long ms = (System.nanoTime() - t0) / 1000000;
        int expected = 0;
        for (Track t : big.tracks()) { String h = Library.fold(t.title + " " + t.artist + " " + t.album); if (h.contains("artiste") && h.contains("3")) expected++; }
        check(expected > 0 && bs.rows(LibraryScreen.Tab.TRACKS, "artiste 3", false).size() == expected, "search over 300 tracks matches a brute-force count (" + expected + ")");
        System.out.println("info: 50 sorted searches over 300 tracks took " + ms + " ms on this machine");

        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("library screen tests: all passed");
    }
}
