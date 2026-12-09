package com.melodix.nativeui;

import org.json.JSONArray;
import org.json.JSONObject;

/** Plain JVM checks of the native UI's pure filter logic (run by melodix-sd129/native/test_native.sh). */
public final class FilterTest {
    private static int failures;

    private static void check(boolean ok, String what) {
        if (!ok) { failures++; System.out.println("FAIL: " + what); } else System.out.println("ok: " + what);
    }

    private static JSONObject item(String h, String t) throws Exception { return new JSONObject().put("h", h).put("t", t); }

    public static void main(String[] a) throws Exception {
        JSONArray lib = new JSONArray().put(item("/playlist/1", "P1")).put(item("/album/2", "A2")).put(item("/artist/3", "R3")).put(item("/album/4", "A4"));
        check(MelodixNativeUi.filterLibraryItems(lib, "").length() == 4, "no filter keeps every row");
        JSONArray albums = MelodixNativeUi.filterLibraryItems(lib, "/album/");
        check(albums.length() == 2 && albums.getJSONObject(0).getString("t").equals("A2") && albums.getJSONObject(1).getString("t").equals("A4"), "album filter keeps only albums, in order");
        check(MelodixNativeUi.filterLibraryItems(lib, "/artist/").length() == 1, "artist filter keeps the artist");
        check(MelodixNativeUi.filterLibraryItems(lib, "/show/").length() == 0, "a kind with no row gives an empty list");
        check(MelodixNativeUi.filterLibraryItems(null, "/album/").length() == 0, "no list gives an empty list");

        JSONObject shelf = new JSONObject().put("t", "Shelf").put("items", new JSONArray()
                .put(item("/album/9", "Album")).put(item("/show/8", "Show")).put(item("/episode/7", "Episode")).put(item("/artist/6", "Artist")));
        check(MelodixNativeUi.filterShelf(shelf, "") == shelf, "empty home filter returns the shelf as is");
        JSONArray music = MelodixNativeUi.filterShelf(shelf, "music").getJSONArray("items");
        check(music.length() == 2 && music.getJSONObject(0).getString("t").equals("Album") && music.getJSONObject(1).getString("t").equals("Artist"), "Musique keeps albums and artists");
        JSONArray pods = MelodixNativeUi.filterShelf(shelf, "podcast").getJSONArray("items");
        check(pods.length() == 2 && pods.getJSONObject(0).getString("t").equals("Show") && pods.getJSONObject(1).getString("t").equals("Episode"), "Podcasts keeps shows and episodes");
        JSONObject onlyMusic = new JSONObject().put("t", "M").put("items", new JSONArray().put(item("/album/1", "A")));
        check(MelodixNativeUi.filterShelf(onlyMusic, "podcast") == null, "a shelf with nothing of the kind disappears");
        check(shelf.getJSONArray("items").length() == 4, "the filter does not modify the original shelf");

        // search history
        JSONArray h = new JSONArray().put("daft punk").put("queen").put("Abba");
        JSONArray h2 = MelodixNativeUi.pushRecent(h, "Queen", 8);
        check(h2.length() == 3 && h2.getString(0).equals("Queen") && h2.getString(1).equals("daft punk") && h2.getString(2).equals("Abba"), "a repeated query (any case) moves to the front without a duplicate");
        check(MelodixNativeUi.pushRecent(h, "  ", 8) == h, "a blank query leaves the history untouched");
        JSONArray full = new JSONArray();
        for (int i = 0; i < 10; i++) full.put("q" + i);
        JSONArray cut = MelodixNativeUi.pushRecent(full, "new", 8);
        check(cut.length() == 8 && cut.getString(0).equals("new") && cut.getString(7).equals("q6"), "the history is cut to its maximum, oldest dropped");
        check(MelodixNativeUi.pushRecent(null, "x", 8).length() == 1, "no history yet gives a one entry history");
        check(h.length() == 3, "pushRecent does not modify its input");

        // links and kinds
        check(MelodixNativeUi.shareLink("/album/4aawyAB9vmqN3uQ7FjRGTy").equals("https://open.spotify.com/album/4aawyAB9vmqN3uQ7FjRGTy"), "an album page gives its public link");
        check(MelodixNativeUi.shareLink("/track/abc123?si=zz").equals("https://open.spotify.com/track/abc123"), "the query string is dropped from a shared link");
        check(MelodixNativeUi.shareLink("/search/queen").isEmpty() && MelodixNativeUi.shareLink("/collection/tracks").isEmpty() && MelodixNativeUi.shareLink(null).isEmpty(), "pages that are not an item give no link");
        check(MelodixNativeUi.shareLink("/album/x\"><script>").isEmpty(), "a malformed path gives no link");
        check(MelodixNativeUi.kindOf("/playlist/1").equals("playlist") && MelodixNativeUi.kindOf("/artist/1").equals("artiste") && MelodixNativeUi.kindOf("/track/1").equals("titre")
                && MelodixNativeUi.kindOf("/show/1").equals("podcast") && MelodixNativeUi.kindOf("/x/1").isEmpty(), "kinds come from the Spotify path");
        System.exit(failures == 0 ? 0 : 1);
    }
}
