package com.melodix.library;

import java.util.List;

/** Plain-Java checks (no framework). Run by scripts/test_library.sh. Rows mirror the real melodix_pl_ / melodix_liked caches. */
public final class LibraryTest {
    private static int failures = 0;

    private static void check(boolean ok, String name) {
        if (!ok) { failures++; System.out.println("FAIL: " + name); }
        else System.out.println("ok: " + name);
    }

    private static final String PL_A = "[" +
        "{\"uri\":\"spotify:track:AAA111\",\"title\":\"Everyday Normal Guy 2\",\"subtitle\":\"Jon Lajoie\",\"image\":\"https://i.scdn.co/a\",\"addedAt\":3000}," +
        "{\"uri\":\"spotify:track:BBB222\",\"title\":\"Élan\",\"subtitle\":\"♥ Céline\",\"album\":\"Été\",\"addedAt\":1000}," +
        "{\"id\":\"spotify:track:CCC333\",\"title\":\"misery.\",\"subtitle\":\"\"}," +
        "{\"title\":\"Copie enregistrée\",\"subtitle\":\"info row\"}," +
        "{\"uri\":\"spotify:track:AAA111\",\"title\":\"Everyday Normal Guy 2\",\"subtitle\":\"Jon Lajoie\"}" +
        "]";
    private static final String PL_B = "[" +
        "{\"uri\":\"spotify:track:DDD444\",\"title\":\"everyday normal guy 2\",\"artists\":[[\"JON LAJOIE\"]],\"addedAt\":2000}," +
        "{\"uri\":\"spotify:track:AAA111\",\"title\":\"Everyday Normal Guy 2\",\"subtitle\":\"Jon Lajoie\"}" +
        "]";

    public static void main(String[] args) {
        // JSON reader
        check(Json.parse("{\"a\":[1,2,{\"b\":\"x\\u00e9\\n\"}],\"c\":true,\"d\":null}") instanceof java.util.Map, "JSON reader parses nested values");
        boolean threw = false;
        try { Json.parse("[1,2"); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "JSON reader rejects truncated input");
        threw = false;
        try { Json.parse("{\"a\":1} trailing"); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "JSON reader rejects trailing data");

        Library lib = new Library();
        Library.LoadResult a = lib.loadPlaylistCache("spotify:playlist:PA", "Playlist A", PL_A);
        check(a.error == null && a.added == 4 && a.skipped == 1, "playlist cache: 4 rows kept (repeat included), info row skipped");
        Library.LoadResult b = lib.loadPlaylistCache("spotify:playlist:PB", "Playlist B", PL_B);
        check(b.added == 2 && b.skipped == 0, "second playlist read");

        // Models
        check(lib.tracks().size() == 4, "one Track per uri across playlists");
        Track liked = lib.track("spotify:track:BBB222");
        check(liked.artist.equals("Céline"), "liked heart marker is removed from the artist name");
        check(lib.track("spotify:track:CCC333").uri.equals("spotify:track:CCC333"), "id field is accepted when uri is missing");
        check(lib.track("spotify:track:DDD444").artist.equals("JON LAJOIE"), "artists array is read");
        check(lib.track("spotify:track:CCC333").durationMs == -1 && lib.track("spotify:track:CCC333").addedAtMs == -1, "unknown numbers stay -1");
        check(lib.track("spotify:track:CCC333").album.isEmpty(), "missing album stays empty (nothing invented)");

        // Liked
        Library.LoadResult l = lib.loadLikedCache("{\"spotify:track:BBB222\":1,\"spotify:track:ZZZ999\":1,\"not-a-uri\":1}");
        check(l.added == 2 && l.skipped == 1, "liked cache: track ids kept, invalid id skipped");
        check(lib.likedTracks().size() == 1 && lib.likedTracks().get(0).uri.equals("spotify:track:BBB222"), "liked tracks only list tracks with known metadata");
        check(lib.isLiked("spotify:track:ZZZ999"), "a liked id without rows is still remembered");

        // Search
        check(lib.search(Library.Field.TITLE, "elan").size() == 1, "title search ignores accents");
        check(lib.search(Library.Field.ARTIST, "jon lajoie").size() == 2, "artist search ignores case");
        check(lib.search(Library.Field.ALBUM, "ete").size() == 1, "album search");
        check(lib.search(Library.Field.ANY, "normal celine").isEmpty(), "every word must match the same track");
        check(lib.search(Library.Field.TITLE, "").isEmpty(), "empty query returns nothing");

        // Sort
        List<Track> byTitle = Library.sort(lib.tracks(), Library.Sort.TITLE);
        check(byTitle.get(0).title.equals("Élan"), "title sort ignores accents (Élan first)");
        List<Track> byArtist = Library.sort(lib.tracks(), Library.Sort.ARTIST);
        check(byArtist.get(byArtist.size() - 1).artist.isEmpty(), "tracks without artist sort last");
        List<Track> byAdded = Library.sort(lib.tracks(), Library.Sort.ADDED_NEWEST);
        check(byAdded.get(0).addedAtMs == 3000 && byAdded.get(1).addedAtMs == 2000 && byAdded.get(2).addedAtMs == 1000, "added sort is newest first");
        check(byAdded.get(3).addedAtMs == -1, "unknown added date sorts last");

        // Filters
        check(lib.filter(true, false, null).size() == 1, "filter: liked only");
        check(lib.filter(false, true, null).size() == 1 && lib.incomplete().get(0).uri.equals("spotify:track:CCC333"), "filter: incomplete only");
        check(lib.filter(false, false, "spotify:playlist:PB").size() == 2, "filter: one playlist");
        check(lib.filter(false, false, "spotify:playlist:UNKNOWN").isEmpty(), "filter: unknown playlist gives nothing");

        // Artists and albums
        check(lib.artists().size() == 2, "artist names grouped without case duplicates");
        check(lib.albums().size() == 1, "only albums that exist in the rows");

        // Duplicates
        List<List<Track>> dups = lib.duplicateGroups();
        check(dups.size() == 1 && dups.get(0).size() == 2, "same song under two uris is one duplicate group");
        check(lib.repeatedInPlaylist("spotify:playlist:PA").size() == 1, "repeat inside a playlist is detected");
        check(lib.repeatedInPlaylist("spotify:playlist:PB").isEmpty(), "same uri across playlists is not a repeat");

        // Corrupted and missing data
        Library.LoadResult bad = lib.loadPlaylistCache("spotify:playlist:PC", "Bad", "[{\"uri\":");
        check(bad.error != null && lib.tracks().size() == 4, "corrupted playlist cache changes nothing");
        check(lib.loadPlaylistCache("spotify:playlist:PD", "Obj", "{}").error != null, "non-list playlist cache is rejected");
        check(lib.loadPlaylistCache("spotify:playlist:PE", "Null", null).error != null, "missing playlist cache is rejected");
        check(lib.loadLikedCache("not json").error != null && lib.isLiked("spotify:track:BBB222"), "corrupted liked cache keeps the liked set");
        Library.LoadResult mixed = lib.loadPlaylistCache("spotify:playlist:PF", "Mixed", "[1,\"x\",null,{\"uri\":\"spotify:track:EEE555\",\"title\":\"ok\",\"subtitle\":\"Art\"}]");
        check(mixed.added == 1 && mixed.skipped == 3, "non-object rows are skipped one by one");

        // Restore after restart: rebuilding from the same caches gives the same library
        Library restored = new Library();
        restored.loadPlaylistCache("spotify:playlist:PA", "Playlist A", PL_A);
        restored.loadPlaylistCache("spotify:playlist:PB", "Playlist B", PL_B);
        restored.loadLikedCache("{\"spotify:track:BBB222\":1}");
        check(restored.tracks().size() == 4 && restored.likedTracks().size() == 1, "rebuilding from the caches restores the library");

        Library likedLib = new Library();
        likedLib.loadPlaylistCache("spotify:collection:tracks", "Titres likés", PL_B);
        check(likedLib.markLikedFromPlaylist("spotify:collection:tracks") == 2 && likedLib.isLiked("spotify:track:DDD444"), "liked songs list marks its tracks as liked");
        check(likedLib.markLikedFromPlaylist("spotify:collection:tracks") == 0, "marking again adds nothing");
        check(likedLib.markLikedFromPlaylist("spotify:playlist:NONE") == 0, "unknown list marks nothing");

        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("library tests: all passed");
    }
}
