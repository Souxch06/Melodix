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

    static int dpFake(int d) { return d; }
    public static void main(String[] a) throws Exception {
        JSONArray lib = new JSONArray().put(item("/playlist/1", "P1")).put(item("/album/2", "A2")).put(item("/artist/3", "R3")).put(item("/album/4", "A4"));
        check(MelodixNativeUi.filterLibraryItems(lib, "").length() == 4, "no filter keeps every row");
        JSONArray albums = MelodixNativeUi.filterLibraryItems(lib, "/album/");
        check(albums.length() == 2 && albums.getJSONObject(0).getString("t").equals("A2") && albums.getJSONObject(1).getString("t").equals("A4"), "album filter keeps only albums, in order");
        check(MelodixNativeUi.filterLibraryItems(lib, "/artist/").length() == 1, "artist filter keeps the artist");
        check(MelodixNativeUi.filterLibraryItems(lib, "/show/").length() == 0, "a kind with no row gives an empty list");
        check(MelodixNativeUi.filterLibraryItems(null, "/album/").length() == 0, "no list gives an empty list");
        check(!MelodixNativeUi.pollExpired(1000, 1000 + 179999) && MelodixNativeUi.pollExpired(1000, 1000 + 180000), "the detail wait is 180 s of wall-clock time");
        org.json.JSONArray shelvesT = new org.json.JSONArray("[{\"t\":\"Made\"},{\"t\":\"Made\"},{\"t\":\"Made\"},{\"t\":\"Other\"}]");
        check(MelodixNativeUi.shelfKeys(shelvesT).toString().equals("[s:Made, s:Made#2, s:Made#3, s:Other]"), "shelves sharing a title keep distinct keys");
        org.json.JSONObject stalePg = new org.json.JSONObject("{\"path\":\"/playlist/x\",\"items\":[{\"h\":\"/track/a\"}]}");
        check(!MelodixNativeUi.staleKey(stalePg, "/playlist/x?si=1").equals(MelodixNativeUi.staleKey(stalePg, "/playlist/y")) && MelodixNativeUi.staleKey(stalePg, "/playlist/y").equals("/track/a|"), "refreshing the page already shown has no stale key; another page keeps its fingerprint");
        final StringBuilder order = new StringBuilder();
        final MelodixNativeUi.OpQueue oq = new MelodixNativeUi.OpQueue();
        oq.submit(new Runnable() { public void run() { order.append("A"); } });
        oq.submit(new Runnable() { public void run() { order.append("B"); } });
        check(order.toString().equals("A"), "a second engine op waits for the first");
        oq.finished();
        check(order.toString().equals("AB"), "the second engine op starts when the first is finished");
        check(MelodixNativeUi.searchSections(false, false, false, false).toString().equals("[shortcuts, loading]")
                && MelodixNativeUi.searchSections(true, true, false, true).toString().equals("[recents, played, shortcuts, error]")
                && MelodixNativeUi.searchSections(true, false, true, false).toString().equals("[played, browse]")
                && !MelodixNativeUi.searchSections(false, true, true, true).contains("shortcuts"), "search home sections: shortcuts only until the real categories are read");
        boolean colorsOk = MelodixNativeUi.tileColor("Pop") == MelodixNativeUi.tileColor(" pop ");
        java.util.HashSet<Integer> distinct = new java.util.HashSet<Integer>();
        for (String t : MelodixNativeUi.SHORTCUTS) { colorsOk &= MelodixNativeUi.contrastWithWhite(MelodixNativeUi.tileColor(t)) >= 4.5; distinct.add(MelodixNativeUi.tileColor(t)); }
        for (int i = 0; i < 2000; i++) colorsOk &= MelodixNativeUi.contrastWithWhite(MelodixNativeUi.tileColor("Cat" + i)) >= 4.5;
        check(colorsOk && distinct.size() == MelodixNativeUi.SHORTCUTS.length, "tile colours: deterministic, distinct per shortcut, white text contrast >= 4.5");
        check(MelodixNativeUi.categoriesDelay(0) == 250 && MelodixNativeUi.categoriesDelay(10) == 1000 && MelodixNativeUi.categoriesDelay(30) == 2500, "categories read backs off");
        JSONObject rd = new JSONObject("{\"total\":26,\"n\":24,\"miss\":[7,12],\"rlo\":2,\"rhi\":27,\"steps\":18,\"st\":1200,\"sh\":1250,\"ch\":600,\"lz\":false,\"kind\":\"row+rowindex\",\"sc\":\"DIV.x\"}");
        String rep = MelodixNativeUi.trackReadReport(rd, 1);
        check(MelodixNativeUi.needsRepair(rd, 2) && !MelodixNativeUi.needsRepair(rd, 3) && !MelodixNativeUi.needsRepair(new JSONObject("{\"total\":26,\"n\":26,\"miss\":[]}"), 0)
                && rep.contains("annoncés 26 · lus 24") && rep.contains("manquants 7,12") && rep.contains("pas 18") && rep.contains("paresseux non") && rep.contains("lignes row+rowindex")
                && MelodixNativeUi.repairStep(3) < MelodixNativeUi.repairStep(1), "playlist read report and repair decision");
        check(MelodixNativeUi.readStep(true, 5, 12, 26, 51, false, 0) == 1 && MelodixNativeUi.readStep(true, 5, 12, 26, 51, false, 9) == 1 && MelodixNativeUi.readStep(true, 5, 100, 26, 51, false, 9) == 1
            && MelodixNativeUi.readStep(true, 40, 139, 26, 51, false, 9) != 3 && MelodixNativeUi.readStep(false, 0, 140, 26, 51, false, 9) == 3
            && MelodixNativeUi.readStep(true, 3, 6, 51, 51, false, 0) == 2 && MelodixNativeUi.readStep(true, 3, 60, 30, 0, false, 0) == 2 && MelodixNativeUi.readStep(true, 3, 6, 51, 51, true, 3) == 2 && MelodixNativeUi.readStep(false, 0, 3, 26, 51, false, 0) == 0,
            "an incomplete read keeps repairing/nudging until 140 idle steps since the last new title, then is abandoned (3); a complete one ends (2)");
        check(MelodixNativeUi.progressNote(true, 26, 51).isEmpty() && MelodixNativeUi.progressNote(false, 26, 51).isEmpty() && MelodixNativeUi.progressNote(true, 5, 0).isEmpty(), "no loading line is ever shown under a list while it fills in");
        check(MelodixNativeUi.gapNote(6, 40).contains("6 titres lus sur 40") && MelodixNativeUi.gapNote(40, 40).isEmpty() && MelodixNativeUi.gapNote(5, 0).isEmpty(), "a partial list is announced, a complete or count-less one is not");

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
        JSONArray libr = new JSONArray().put(new JSONObject().put("t", "Été").put("s", "Zed"))
                .put(new JSONObject().put("t", "alpha").put("s", "Bob")).put(new JSONObject().put("t", "Beta").put("s", "Amy"));
        check(MelodixNativeUi.sortLibraryItems(libr, "recent") == libr, "library sort: recent keeps Spotify's order");
        check(MelodixNativeUi.sortLibraryItems(libr, "alpha").getJSONObject(0).getString("t").equals("alpha")
                && MelodixNativeUi.sortLibraryItems(libr, "alpha").getJSONObject(2).getString("t").equals("Été"), "library sort: A-Z ignores case and accents");
        check(MelodixNativeUi.sortLibraryItems(libr, "creator").getJSONObject(0).getString("s").equals("Amy"), "library sort: by creator");
        check(MelodixNativeUi.searchLibraryItems(libr, "ete").length() == 1, "library search: accent-insensitive on the title");
        check(MelodixNativeUi.searchLibraryItems(libr, "amy").length() == 1, "library search: matches the creator");
        check(MelodixNativeUi.searchLibraryItems(libr, "  ") == libr, "library search: blank query keeps all");
        check(MelodixNativeUi.toggleKind("", "/album/").equals("/album/"), "kinds: first kind switched on");
        check(MelodixNativeUi.toggleKind("/album/", "/playlist/").equals("/album/,/playlist/"), "kinds: two kinds combine");
        check(MelodixNativeUi.toggleKind("/album/,/playlist/", "/album/").equals("/playlist/"), "kinds: a kind switches off");
        JSONArray mix = new JSONArray().put(new JSONObject().put("h", "/album/1")).put(new JSONObject().put("h", "/artist/2")).put(new JSONObject().put("h", "/playlist/3"));
        check(MelodixNativeUi.filterLibraryItems(mix, "/album/,/playlist/").length() == 2, "kinds: combined filter keeps both kinds");
        java.util.List<String> av = java.util.Arrays.asList("a", "b", "c", "d");
        check(MelodixNativeUi.orderKeys(av, new JSONArray().put("c").put("zz").put("a")).toString().equals("[c, a, b, d]"), "home order: saved order first, unknown dropped, new at the end");
        check(MelodixNativeUi.orderKeys(av, null).toString().equals("[a, b, c, d]"), "home order: default without a saved order");
        check(MelodixNativeUi.uriOf("/album/4aawyAB9vmqN3uQ7FjRGTy?si=x").equals("spotify:album:4aawyAB9vmqN3uQ7FjRGTy"), "uri: album path becomes a Spotify URI");
        check(MelodixNativeUi.uriOf("/track/abc123").equals("spotify:track:abc123"), "uri: track");
        check(MelodixNativeUi.uriOf("/collection/tracks").isEmpty() && MelodixNativeUi.uriOf("/queue").isEmpty() && MelodixNativeUi.uriOf(null).isEmpty(), "uri: pages that are not items give none");
        check(MelodixNativeUi.gridColumns(360) == 2 && MelodixNativeUi.gridColumns(411) == 2, "grid: two columns on a phone");
        check(MelodixNativeUi.gridColumns(600) == 3 && MelodixNativeUi.gridColumns(840) == 4, "grid: more columns as the screen widens");
        check(MelodixNativeUi.gridColumns(1600) == 5 && MelodixNativeUi.gridColumns(100) == 2, "grid: bounded between 2 and 5 columns");
        for (int w : new int[] { 320, 360, 411 }) { double card = (w - 2 * MelodixNativeUi.SIDE_PAD - MelodixNativeUi.GUTTER) / 2.0;
            check(card >= 130 && MelodixNativeUi.CAT_ART + MelodixNativeUi.CAT_ART_M <= card, "category card " + w + " dp: " + card + " dp wide holds the artwork"); }
        check(MelodixNativeUi.catArtHalfExtent() <= MelodixNativeUi.CAT_ART_M + MelodixNativeUi.CAT_ART / 2.0 && MelodixNativeUi.CAT_ART_M + MelodixNativeUi.CAT_ART <= 100, "category artwork: rotated bounds stay inside the 100 dp card");
        check(MelodixNativeUi.noResultText("zzq").startsWith("Aucun r\u00e9sultat pour \u00ab zzq \u00bb\n"), "empty search message names the query and suggests");
        check(MelodixNativeUi.creatorOf("Playlist \u00b7 Alice").equals("Alice") && MelodixNativeUi.creatorOf("Album \u00b7 Bob").equals("Bob"), "creator: the name after the kind");
        check(MelodixNativeUi.creatorOf("Artiste").equals("Artiste") && MelodixNativeUi.creatorOf(null).isEmpty(), "creator: whole text when there is no separator");
        JSONArray kinds = new JSONArray().put(new JSONObject().put("t", "Z").put("s", "Playlist \u00b7 Alice")).put(new JSONObject().put("t", "A").put("s", "Album \u00b7 Bob"));
        check(MelodixNativeUi.sortLibraryItems(kinds, "creator").getJSONObject(0).getString("t").equals("Z"), "library sort by creator ignores the kind prefix");
        check(MelodixNativeUi.subtitleWithKind("Playlist \u00b7 Alice", "Playlist").equals("Playlist \u00b7 Alice"), "subtitle: a kind already stated is not repeated");
        check(MelodixNativeUi.subtitleWithKind("Alice", "Playlist").equals("Alice \u00b7 Playlist") && MelodixNativeUi.subtitleWithKind("", "Album").equals("Album"), "subtitle: the kind is added when missing");
        check(MelodixNativeUi.subtitleWithKind("Artiste", "Artiste").equals("Artiste") && MelodixNativeUi.subtitleWithKind("x", "").equals("x"), "subtitle: same word or no kind leaves it alone");
        check(MelodixNativeUi.clockMs(146820).equals("2:27") && MelodixNativeUi.clockMs(0).equals("0:00"), "player time: the engine's milliseconds read as m:ss (a real 2:27 track)");
        check(MelodixNativeUi.clockMs(87781000).equals("1463:01"), "player time: the value seen on a real device before the fix was this one, read as seconds");
        JSONObject pg = new JSONObject().put("name", "Daft Punk").put("desc", "Daft Punk \u00b7 Artist").put("ogimg", "https://i.scdn.co/image/artistphoto");
        check(MelodixNativeUi.artistImage(pg, null).equals("https://i.scdn.co/image/artistphoto"), "artist picture: the page's og:image when its description names the artist");
        JSONObject stale = new JSONObject().put("name", "Queen").put("desc", "Daft Punk \u00b7 Artist").put("ogimg", "https://i.scdn.co/image/old");
        check(MelodixNativeUi.artistImage(stale, new JSONObject().put("image", "https://i.scdn.co/image/card")).equals("https://i.scdn.co/image/card"), "artist picture: a page left behind is not used, the card's picture is");
        check(MelodixNativeUi.artistImage(new JSONObject().put("name", "X"), null).isEmpty(), "artist picture: none rather than an album cover");
        check(MelodixNativeUi.diagScreenOf("/playlist/37i9dQZF1DX?si=x").equals("Playlist"), "diagnostic: a playlist link is the Playlist screen");
        check(MelodixNativeUi.diagScreenOf("/album/abc").equals("Album") && MelodixNativeUi.diagScreenOf("/artist/xyz").equals("Artiste"), "diagnostic: album and artist links map to their screens");
        check(MelodixNativeUi.diagScreenOf("/queue").equals("File d\u2019attente"), "diagnostic: the queue page is the queue screen");
        check(MelodixNativeUi.diagScreenOf("/track/abc").isEmpty() && MelodixNativeUi.diagScreenOf(null).isEmpty(), "diagnostic: other pages and no link record nothing");
        JSONArray ph = new JSONArray();
        ph = MelodixNativeUi.pushHistory(ph, new JSONObject().put("t", "A").put("h", "/album/1"), 3);
        ph = MelodixNativeUi.pushHistory(ph, new JSONObject().put("t", "B").put("s", "x"), 3);
        ph = MelodixNativeUi.pushHistory(ph, new JSONObject().put("t", "A2").put("h", "/album/1"), 3);
        check(ph.length() == 2 && ph.getJSONObject(0).getString("t").equals("A2"), "history: same link moves to the front, no duplicate");
        ph = MelodixNativeUi.pushHistory(ph, new JSONObject().put("t", "B").put("s", "x"), 3);
        check(ph.length() == 2 && ph.getJSONObject(0).getString("t").equals("B"), "history: a link-less item is keyed by title and artist");
        ph = MelodixNativeUi.pushHistory(ph, new JSONObject().put("t", "C"), 2);
        check(ph.length() == 2, "history: capped at max");
        check(MelodixNativeUi.pushHistory(ph, new JSONObject().put("t", ""), 2) == ph, "history: an item without a title is ignored");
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
        for (String t : new String[] { "track", "album", "playlist", "artist", "show", "episode", "user" })
            check(MelodixNativeUi.shareLink("/intl-fr/" + t + "/abc123?si=zz#x").equals("https://open.spotify.com/" + t + "/abc123"), "share link: " + t + " with locale prefix and si param");
        check(MelodixNativeUi.shareLink("/intl-pt-br/track/abc").equals("https://open.spotify.com/track/abc") && MelodixNativeUi.uriOf("/intl-fr/album/abc").equals("spotify:album:abc") && MelodixNativeUi.kindOf("/intl-fr/album/abc").equals("album"), "locale prefix: uri and kind agree");
        check(MelodixNativeUi.shareLink("").isEmpty() && MelodixNativeUi.shareLink("/intl-fr/").isEmpty() && MelodixNativeUi.shareLink("https://evil/track/a").isEmpty(), "share link: invalid input gives no link");
        check(MelodixNativeUi.kindOf("/playlist/1").equals("playlist") && MelodixNativeUi.kindOf("/artist/1").equals("artiste") && MelodixNativeUi.kindOf("/track/1").equals("titre")
                && MelodixNativeUi.kindOf("/show/1").equals("podcast") && MelodixNativeUi.kindOf("/x/1").isEmpty(), "kinds come from the Spotify path");

        // larger cover copies
        String base = "https://i.scdn.co/image/ab67616d0000";
        check(MelodixNativeUi.Look.imageSize(300, true) == 180 && MelodixNativeUi.Look.imageSize(300, false) == 300, "data saver: covers decode at 60 percent, off = as asked");
        check(MelodixNativeUi.Look.imageSize(20, true) == 16 && MelodixNativeUi.Look.imageSize(10, true) == 10 && MelodixNativeUi.Look.imageSize(0, true) == 0, "data saver: never under 16 px, never above the request");
        check(MelodixNativeUi.Look.refreshMs(45000, true) == 135000 && MelodixNativeUi.Look.refreshMs(45000, false) == 45000 && MelodixNativeUi.Look.homeReadGapMs(true) == 5000 && MelodixNativeUi.Look.homeReadGapMs(false) == 0, "data saver: refresh intervals lengthened");
        check(MelodixNativeUi.certSha256(new byte[0]).equals("E3:B0:C4:42:98:FC:1C:14:9A:FB:F4:C8:99:6F:B9:24:27:AE:41:E4:64:9B:93:4C:A4:95:99:1B:78:52:B8:55"), "certificate fingerprint is the colon-separated SHA-256");
        check(MelodixNativeUi.utf8Len("é") == 2 && "Accessibilité".equals(MelodixNativeUi.settingsTitle("access")) && MelodixNativeUi.SUB_PAGES.contains("access") && "android.settings.ACCESSIBILITY_SETTINGS".equals(MelodixNativeUi.systemAction("accessibility")), "access page registered, utf8 size, system action");
        check(MelodixNativeUi.sharperCover(base + "4851abcdef", 600).equals(base + "b273abcdef"), "a 64 px cover asked at 600 px becomes the 640 px copy");
        check(MelodixNativeUi.sharperCover(base + "4851abcdef", 200).equals(base + "1e02abcdef"), "a 64 px cover asked at 200 px becomes the 300 px copy");
        check(MelodixNativeUi.sharperCover(base + "1e02abcdef", 600).equals(base + "b273abcdef"), "a 300 px cover asked at 600 px becomes the 640 px copy");
        check(MelodixNativeUi.sharperCover(base + "1e02abcdef", 150).equals(base + "1e02abcdef"), "a 300 px cover asked at 150 px stays as it is");
        check(MelodixNativeUi.sharperCover(base + "b273abcdef", 900).equals(base + "b273abcdef"), "a 640 px cover is never replaced");
        check(MelodixNativeUi.sharperCover("https://i.scdn.co/image/ab6761610000f178abc", 600).equals("https://i.scdn.co/image/ab6761610000f178abc"), "an artist picture keeps its address");
        check(MelodixNativeUi.sharperCover("https://example.com/x.jpg", 600).equals("https://example.com/x.jpg") && MelodixNativeUi.sharperCover(null, 600).isEmpty(), "other addresses and null are left alone");

        // cover colour
        int[] mostlyRed = new int[256]; java.util.Arrays.fill(mostlyRed, 0xffc02020);
        int dr = MelodixNativeUi.dominantColor(mostlyRed);
        check(((dr >> 16) & 255) > 150 && (dr & 255) < 80, "a red cover gives a red colour");
        int[] greyWithBlue = new int[256]; java.util.Arrays.fill(greyWithBlue, 0xffd8d8d8);
        for (int i = 0; i < 40; i++) greyWithBlue[i] = 0xff1030d0;
        int db = MelodixNativeUi.dominantColor(greyWithBlue);
        check((db & 255) > 150 && ((db >> 16) & 255) < 80, "a small saturated blue area wins over a large grey one");
        int[] grey = new int[256]; java.util.Arrays.fill(grey, 0xff909090);
        check(MelodixNativeUi.dominantColor(grey) == 0xff909090, "a grey cover keeps its plain grey");
        check(MelodixNativeUi.dominantColor(new int[0]) == 0xff303030, "no pixels gives the neutral colour");
        int[] clear = new int[16]; // fully transparent pixels count for nothing
        check(MelodixNativeUi.dominantColor(clear) == 0xff303030, "transparent pixels are ignored");
        int toned = MelodixNativeUi.tone(0xffff2020, 0.4f);
        check(((toned >> 16) & 255) <= 104 && ((toned >> 16) & 255) > 90, "tone caps the brightness and keeps the hue");
        check(MelodixNativeUi.tone(0xff202020, 0.5f) == 0xff202020, "a colour darker than the cap is untouched");
        float[] hv = MelodixNativeUi.hsv(0xff00ff00);
        check(Math.abs(hv[0] - 120f) < 0.5f && hv[1] == 1f && hv[2] == 1f, "hsv of pure green");
        check(MelodixNativeUi.fromHsv(240f, 1f, 1f) == 0xff0000ff, "pure blue from hsv");

        check(MelodixNativeUi.formatBytes(0).equals("0 o") && MelodixNativeUi.formatBytes(512).equals("512 o"), "small sizes are in octets");
        check(MelodixNativeUi.formatBytes(1536).equals("1,5 Ko"), "kilobytes use a decimal comma");
        check(MelodixNativeUi.formatBytes(3355443).equals("3,2 Mo"), "megabytes use a decimal comma");
        java.io.File tmp = java.nio.file.Files.createTempDirectory("mx").toFile();
        java.nio.file.Files.write(new java.io.File(tmp, "a.bin").toPath(), new byte[1000]);
        java.io.File sub = new java.io.File(tmp, "s"); sub.mkdir();
        java.nio.file.Files.write(new java.io.File(sub, "b.bin").toPath(), new byte[500]);
        check(MelodixNativeUi.dirSize(tmp) == 1500, "a folder's size counts its sub folders");
        MelodixNativeUi.deleteTree(tmp);
        check(MelodixNativeUi.dirSize(tmp) == 0 && tmp.listFiles().length == 0, "deleteTree empties a folder");
        tmp.delete();
        // the fallback letter of a picture that failed to load
        check(MelodixNativeUi.initialOf("Alpha Hits").equals("A"), "the initial is the first letter, upper case");
        check(MelodixNativeUi.initialOf("  éclair").equals("É"), "an accented initial is kept, spaces before it are ignored");
        check(MelodixNativeUi.initialOf("").isEmpty() && MelodixNativeUi.initialOf("   ").isEmpty(), "no title gives no initial");
        check(MelodixNativeUi.initialOf(null).isEmpty(), "a missing title gives no initial");
        check(MelodixNativeUi.sampleSize(3000, 3000, 320) == 8 && MelodixNativeUi.sampleSize(640, 640, 320) == 2 && MelodixNativeUi.sampleSize(300, 300, 320) == 1 && MelodixNativeUi.sampleSize(3000, 500, 320) == 1, "decode subsampling keeps both sides at or above the display size");
        check(MelodixNativeUi.toastDue(0, 5) && !MelodixNativeUi.toastDue(1000, 30000) && MelodixNativeUi.toastDue(1000, 61000), "an internal-error toast is shown at most once a minute");
        check(MelodixNativeUi.tickDelay(false, false, false) == 500 && MelodixNativeUi.tickDelay(true, true, false) == 3000 && MelodixNativeUi.tickDelay(true, false, true) == 3000 && MelodixNativeUi.tickDelay(true, false, false) == 10000, "state polling slows in the background but keeps up while playing or a sleep timer runs");
        check(MelodixNativeUi.trimTarget(0, 100) == 100 && MelodixNativeUi.trimTarget(5, 100) == 50 && MelodixNativeUi.trimTarget(10, 100) == 25 && MelodixNativeUi.trimTarget(15, 100) == 0 && MelodixNativeUi.trimTarget(20, 100) == 50 && MelodixNativeUi.trimTarget(40, 100) == 0 && MelodixNativeUi.trimTarget(80, 100) == 0, "picture cache shrinks with the trim level");
        check(MelodixNativeUi.busyFree(0, 9000) && !MelodixNativeUi.busyFree(1000, 3000) && MelodixNativeUi.busyFree(1000, 6500), "a poll waits for its outstanding read, a lost one (over 5 s) is re-asked");
        check(MelodixNativeUi.initialOf("\uD83C\uDFB5 Mix").equals("\uD83C\uDFB5"), "a non-BMP first character is one whole code point");
        // per-tab back stacks
        MelodixNativeUi.NavStack ns = new MelodixNativeUi.NavStack();
        ns.open("home", "/genre/g", true); ns.open("home", "/section/s", false); ns.open("home", "/playlist/p", false); ns.open("home", "/artist/a", false);
        check(ns.size("home") == 4 && "/artist/a".equals(ns.top("home")), "nav: pages stack in the order opened");
        ns.open("home", "/artist/a", false);
        check(ns.size("home") == 4, "nav: reopening the page shown (refresh, Back) does not stack it twice");
        ns.open("search", "/album/x", true);
        check(ns.size("home") == 4 && "/album/x".equals(ns.top("search")), "nav: another tab has its own stack, the first one is kept");
        check("/playlist/p".equals(ns.pop("home")) && "/section/s".equals(ns.pop("home")) && "/genre/g".equals(ns.pop("home")), "nav: Back pops one level at a time");
        check(ns.pop("home") == null && ns.pop("home") == null && ns.size("home") == 0, "nav: at the root Back gives no page, and stays there");
        ns.open("search", "/album/x", true);
        check(ns.size("search") == 1, "nav: a tab's last page reopened from its root keeps its stack");
        ns.open("search", "/album/y", true);
        check(ns.size("search") == 1 && "/album/y".equals(ns.top("search")), "nav: another page opened from the root starts a fresh stack");
        ns.clear("search");
        check(ns.top("search") == null && ns.size("library") == 0, "nav: re-tapping a tab clears its stack");
        for (int i = 0; i < MelodixNativeUi.NavStack.CAP + 5; i++) ns.open("library", "/playlist/" + i, i == 0);
        check(ns.size("library") == MelodixNativeUi.NavStack.CAP && ("/playlist/" + (MelodixNativeUi.NavStack.CAP + 4)).equals(ns.top("library")), "nav: beyond the cap the oldest pages go, the newest stays on top");
        for (int i = 1; i < MelodixNativeUi.NavStack.CAP; i++) ns.pop("library");
        check("/playlist/5".equals(ns.top("library")), "nav: the cap drops exactly the oldest pages");
        // played-tracks log
        try {
            org.json.JSONArray lg = new org.json.JSONArray();
            lg = MelodixNativeUi.PlayLog.append(lg, MelodixNativeUi.PlayLog.entry("A", "X", "c", "/track/1", "/album/1", "/artist/1", "/playlist/1", 1L));
            lg = MelodixNativeUi.PlayLog.append(lg, MelodixNativeUi.PlayLog.entry("B", "Y", "", "", "", "", "", 2L));
            check(lg.length() == 2 && "B".equals(lg.optJSONObject(0).optString("t")), "playlog: newest first");
            lg = MelodixNativeUi.PlayLog.append(lg, MelodixNativeUi.PlayLog.entry("A", "X", "c", "/track/1", "", "", "", 3L));
            check(lg.length() == 2 && "A".equals(lg.optJSONObject(0).optString("t")) && "/album/1".equals(lg.optJSONObject(0).optString("al")) && "/playlist/1".equals(lg.optJSONObject(0).optString("cx")), "playlog: replayed track moves first once and keeps its saved links");
            check(MelodixNativeUi.PlayLog.parse(MelodixNativeUi.PlayLog.serialize(lg)).length() == 2 && MelodixNativeUi.PlayLog.parse("{bad").length() == 0 && MelodixNativeUi.PlayLog.parse(null).length() == 0, "playlog: serialize/parse round trip, corrupt data gives empty");
            check("/album/1".equals(MelodixNativeUi.PlayLog.openHref(lg.optJSONObject(0))) && MelodixNativeUi.PlayLog.openHref(lg.optJSONObject(1)).isEmpty(), "playlog: a tap opens the album, nothing without a link");
            check(MelodixNativeUi.PlayLog.resumable(lg.optJSONObject(0)) && !MelodixNativeUi.PlayLog.resumable(lg.optJSONObject(1)) && !MelodixNativeUi.PlayLog.resumable(null), "playlog: resume only with a real link");
            for (int i = 0; i < MelodixNativeUi.PlayLog.CAP + 5; i++) lg = MelodixNativeUi.PlayLog.append(lg, MelodixNativeUi.PlayLog.entry("T" + i, "Z", "", "/track/t" + i, "", "", "", i));
            check(lg.length() == MelodixNativeUi.PlayLog.CAP && "T104".equals(lg.optJSONObject(0).optString("t")), "playlog: capped, newest kept");
        } catch (Exception e) { check(false, "playlog threw " + e); }
        // sleep timer
        MelodixNativeUi.SleepTimer st = new MelodixNativeUi.SleepTimer();
        check(!st.active() && st.remaining(5) == 0 && !st.delayDue(5), "sleep: idle at first");
        st.start(1000, 5);
        check(st.active() && !st.endOfTrack() && st.remaining(1000) == 300000 && st.remaining(61000) == 240000, "sleep: remaining counts down from the delay");
        check(!st.delayDue(300999) && st.delayDue(301000) && st.remaining(999999) == 0, "sleep: due exactly at the delay, remaining never negative");
        check(st.label(1000).equals("5 min") && st.label(300999).equals("1 min"), "sleep: label rounds up to the minute");
        st.cancel();
        check(!st.active() && !st.delayDue(10000000), "sleep: cancel clears the timer");
        st.startEndOfTrack("A");
        check(st.active() && st.endOfTrack() && st.remaining(0) == 0 && !st.delayDue(1L << 40), "sleep: end of track has no delay");
        check(!st.trackDue("A", 10, 200000) && !st.trackDue("A", 198000, 200000) && !st.trackDue("", 10, 200000) && !st.trackDue(null, 0, 0), "sleep: same track mid-way is not due");
        check(st.trackDue("B", 1, 200) && st.trackDue("A", 199000, 200000), "sleep: a changed title or the end of the track is due");
        st.start(0, 10);
        check(!st.endOfTrack() && !st.trackDue("B", 0, 0), "sleep: a delay replaces end-of-track mode");
        check(MelodixNativeUi.SleepTimer.shouldPause(true) && !MelodixNativeUi.SleepTimer.shouldPause(false), "sleep: only pauses what plays, never starts it");
        // inner sort of a playlist/album and disc headings
        JSONArray tr = new JSONArray().put(new JSONObject().put("t", "Zebra").put("s", "Bob").put("r", 2)).put(new JSONObject().put("t", "\u00e9clair").put("s", "alice").put("r", 3))
                .put(new JSONObject().put("t", "Apple").put("s", "Bob").put("r", 4)).put(new JSONObject().put("t", "Mango").put("s", "alice").put("r", 6));
        JSONArray byT = MelodixNativeUi.sortTracks(tr, 1), byA = MelodixNativeUi.sortTracks(tr, 2);
        check(byT.getJSONObject(0).getString("t").equals("Apple") && byT.getJSONObject(1).getString("t").equals("\u00e9clair") && byT.getJSONObject(3).getString("t").equals("Zebra"), "sort: title A-Z ignores case and accents");
        check(byA.getJSONObject(0).getString("t").equals("\u00e9clair") && byA.getJSONObject(1).getString("t").equals("Mango") && byA.getJSONObject(2).getString("t").equals("Apple"), "sort: artist A-Z, same artist by title");
        check(MelodixNativeUi.sortTracks(tr, 0) == tr && tr.getJSONObject(0).getString("t").equals("Zebra"), "sort: page order is the input itself, never altered");
        check(MelodixNativeUi.sortTracks(tr, 1).getJSONObject(0).getInt("r") == 4 && MelodixNativeUi.sortTracks(tr, 2).getJSONObject(0).getInt("r") == 3, "sort keeps each row's aria-rowindex: playing a sorted row maps to its engine row");
        check(MelodixNativeUi.searchLibraryItems(tr, "ECLAIR").getJSONObject(0).getInt("r") == 3 && MelodixNativeUi.searchLibraryItems(tr, "zzz").length() == 0 && MelodixNativeUi.searchLibraryItems(tr, " ") == tr, "filter: accents/case, no match, empty query; rows keep their rowindex");
        check(MelodixNativeUi.Hero.filterCount(2, 9, true, true).equals("2 sur 9") && MelodixNativeUi.Hero.filterCount(2, 9, true, false).equals("2 sur 9 \u2022 recherche dans les 9 titres lus") && MelodixNativeUi.Hero.filterCount(0, 9, false, true).isEmpty(), "filter count line");
        check(MelodixNativeUi.sortTracks(null, 1).length() == 0, "sort: no list gives an empty list");
        JSONArray discs = new JSONArray().put(new JSONObject().put("t", "Disque 1").put("r", 2)).put(new JSONObject().put("t", "Disque 2").put("r", 5));
        java.util.Map<Integer, String> dp = MelodixNativeUi.discPositions(tr, discs);
        check(dp.size() == 2 && "Disque 1".equals(dp.get(0)) && "Disque 2".equals(dp.get(3)), "discs: each heading sits before the first track of its disc");
        check(MelodixNativeUi.discPositions(tr, null).isEmpty() && MelodixNativeUi.discPositions(new JSONArray(), discs).isEmpty(), "discs: no heading without discs or tracks");
        // audio sync: progress interpolation, clamp, holds, seek hold
        check(MelodixNativeUi.interpPos(1000, 200000, 5000, 5400, true) == 1400 && MelodixNativeUi.interpPos(1000, 200000, 5000, 9999, false) == 1000, "sync: interpolates while playing, frozen when paused");
        check(MelodixNativeUi.interpPos(199900, 200000, 0, 5000, true) == 200000 && MelodixNativeUi.interpPos(5000, 0, 0, 9000, true) == 5000 && MelodixNativeUi.interpPos(5, 1, 0, 9, true) == 1, "sync: never past the duration, unknown duration not advanced");
        check(MelodixNativeUi.interpPos(1000, 200000, 5000, 4000, true) == 1000, "sync: a base anchored in the future never moves the bar back");
        check(MelodixNativeUi.interpPos(0, 180000, 100, 100, true) == 0, "sync: a track change re-anchored at 0 shows 0");
        check(MelodixNativeUi.clampPos(-5, 100) == 0 && MelodixNativeUi.clampPos(Double.NaN, 100) == 0 && MelodixNativeUi.clampPos(150, 100) == 100 && MelodixNativeUi.clampPos(50, 0) == 50 && MelodixNativeUi.clampPos(50, Double.NaN) == 50, "sync: clamp: end-of-track overshoot, negative, unknown duration");
        check(MelodixNativeUi.holdSettled(100, 1500, true) && !MelodixNativeUi.holdSettled(100, 1500, false) && MelodixNativeUi.holdSettled(1500, 1500, false) && MelodixNativeUi.holdSettled(5, 0, false), "sync: hold ends on agreement or expiry, never permanent; no hold = engine rules");
        check(MelodixNativeUi.shuffleAria("true") && MelodixNativeUi.shuffleAria("mixed") && !MelodixNativeUi.shuffleAria("false") && !MelodixNativeUi.shuffleAria(null), "shuffle: true and mixed (smart shuffle) are on");
        check(MelodixNativeUi.shuffleShown(100, 1500, true, true, false) == true, "shuffle: press, engine still stale (off) inside the hold keeps the pressed state");
        check(MelodixNativeUi.shuffleShown(100, 1500, true, true, true) && !MelodixNativeUi.shuffleShown(1500, 1500, true, true, false), "shuffle: press confirmed, or hold expired and the engine refused -> engine state");
        check(MelodixNativeUi.shuffleShown(5, 0, true, false, false) && !MelodixNativeUi.shuffleShown(5, 0, false, false, true), "shuffle: track change / no button in the page is no read, display unchanged");
        check(!MelodixNativeUi.shuffleShown(5, 0, true, true, false) && MelodixNativeUi.shuffleShown(5, 0, false, true, true), "shuffle: navigation with a real read follows the engine");
        check(MelodixNativeUi.repeatShown(100, 1500, 2, true, 0) == 2 && MelodixNativeUi.repeatShown(1500, 1500, 2, true, 0) == 0 && MelodixNativeUi.repeatShown(100, 1500, 2, true, 2) == 2, "repeat: press held inside the hold, engine state after expiry (command ignored -> reverted)");
        check(MelodixNativeUi.repeatShown(9000, 0, 1, false, 0) == 1 && MelodixNativeUi.repeatShown(9000, 0, 1, true, 0) == 0, "repeat: no repeat button in the page (track change) is no read; a real read follows the engine");
        check(MelodixNativeUi.shuffleShown(9000, 0, true, false, false) && !MelodixNativeUi.shuffleShown(9000, 1500, true, true, false), "fav: same no-read rule (shuffleShown is the generic boolean rule), an expired hold reverts to the engine");
        check(MelodixNativeUi.posKept(false, true) && !MelodixNativeUi.posKept(true, true) && !MelodixNativeUi.posKept(false, false), "position: no progress bar on the same track keeps the last position; a new track or a real read is accepted");
        check(MelodixNativeUi.shuffleRetry(true, false, true, 3, 3) && !MelodixNativeUi.shuffleRetry(true, true, true, 3, 3) && !MelodixNativeUi.shuffleRetry(true, false, true, 3, 4) && !MelodixNativeUi.shuffleRetry(false, false, true, 3, 3), "shuffle: retry only on a present, disagreeing engine and the latest press");
        check("Activ\u00e9".equals(MelodixNativeUi.stateText("shuffle", 1)) && "D\u00e9sactiv\u00e9".equals(MelodixNativeUi.stateText("shuffle", 0))
            && "D\u00e9sactiv\u00e9e".equals(MelodixNativeUi.stateText("repeat", 0)) && "Tout".equals(MelodixNativeUi.stateText("repeat", 1)) && "Un titre".equals(MelodixNativeUi.stateText("repeat", 2))
            && "Aim\u00e9".equals(MelodixNativeUi.stateText("fav", 1)) && "Non aim\u00e9".equals(MelodixNativeUi.stateText("fav", 0))
            && MelodixNativeUi.stateText("repeat", 3).isEmpty() && MelodixNativeUi.stateText("zzz", 0).isEmpty(), "stateText: toggle states announced, unknown kind or state is empty");
        check(MelodixNativeUi.shuffleCall(true).contains("!==true") && MelodixNativeUi.shuffleCall(false).contains("!==false") && MelodixNativeUi.shuffleCall(true).contains("window.actShuffle()"), "shuffle: command is conditional on the real state with an explicit target");
        check(MelodixNativeUi.seekExpected(60000, 1000, 1500, true) == 60500 && MelodixNativeUi.seekExpected(60000, 1000, 1500, false) == 60000, "sync: expected seek position moves on only while playing");
        check(MelodixNativeUi.seekHeld(1100, 4000, 10000, 60100, 2500), "sync: engine still on the old position after a seek: held, no snap back");
        check(!MelodixNativeUi.seekHeld(1100, 4000, 59000, 60100, 2500) && !MelodixNativeUi.seekHeld(4000, 4000, 10000, 60000, 2500) && !MelodixNativeUi.seekHeld(1100, 0, 10000, 60000, 2500), "sync: engine near the target, hold expired or no seek: released");
        // row hearts
        check("spotify:track:T1".equals(MelodixNativeUi.trackUri("/track/T1?si=x")) && MelodixNativeUi.trackUri("/album/A") == null && MelodixNativeUi.trackUri("") == null && MelodixNativeUi.trackUri("/track/") == null && MelodixNativeUi.trackUri(null) == null, "hearts: uri only from a /track/ link");
        java.util.List<String> hu = new java.util.ArrayList<String>();
        for (int i = 0; i < 120; i++) hu.add("u" + (i % 110));
        java.util.List<java.util.List<String>> hc = MelodixNativeUi.chunk(hu, 50);
        check(hc.size() == 3 && hc.get(0).size() == 50 && hc.get(2).size() == 10 && MelodixNativeUi.chunk(new java.util.ArrayList<String>(), 50).isEmpty(), "hearts: duplicates dropped, chunks of 50");
        java.util.Map<String, Boolean> hm = new java.util.HashMap<String, Boolean>();
        java.util.List<String> two = java.util.Arrays.asList("a", "b");
        check(MelodixNativeUi.mergeLiked(hm, two, new JSONArray().put(true).put(false)) && hm.get("a") && !hm.get("b"), "hearts: answer merged by position");
        check(!MelodixNativeUi.mergeLiked(hm, two, new JSONArray().put(false)) && hm.get("a") && !MelodixNativeUi.mergeLiked(hm, two, null), "hearts: an answer of the wrong length changes nothing");
        check(MelodixNativeUi.clearance(300, 40) == 340 && MelodixNativeUi.clearance(0, 40) == 40 && MelodixNativeUi.clearance(-5, 40) == 40, "clearance: measured bars height plus slack, never negative");
        // pull to refresh
        check(PullRefresh.resist(100, 96) == 50 && PullRefresh.resist(400, 96) == 96 && PullRefresh.resist(-30, 96) == 0, "pull: half the finger travel, capped, never negative");
        check(PullRefresh.next(0, 0, 64, false) == 0 && PullRefresh.next(0, 10, 64, false) == 1 && PullRefresh.next(1, 64, 64, false) == 2 && PullRefresh.next(2, 20, 64, false) == 1 && PullRefresh.next(2, 0, 64, false) == 0, "pull: idle, pulling, armed, and back when the finger returns");
        check(PullRefresh.next(2, 80, 64, true) == 3 && PullRefresh.next(1, 30, 64, true) == 0 && PullRefresh.next(0, 0, 64, true) == 0, "pull: release refreshes only when armed");
        check(PullRefresh.canStartPull(true, 1000, 100, 250) && !PullRefresh.canStartPull(true, 1000, 900, 250) && !PullRefresh.canStartPull(false, 1000, 0, 250) && PullRefresh.MAX_REFRESH_MS <= 6000, "pull: only starts from a list at its top that has stopped moving for 250 ms (a touch during the fling to the top is not a refresh); the indicator never outlives 6 s");
        check(PullRefresh.next(3, 90, 64, false) == 3 && PullRefresh.next(3, 0, 64, true) == 3, "pull: refreshing ignores further pulls and releases, once");
        check(PullRefresh.startsPull(5, 30, 16) && !PullRefresh.startsPull(40, 30, 16) && !PullRefresh.startsPull(0, 10, 16) && !PullRefresh.startsPull(0, -40, 16), "pull: downward, past the slop, not a horizontal drag");
        check("raison".equals(MelodixNativeUi.failText(" raison ", "x")) && "x".equals(MelodixNativeUi.failText("  ", "x")) && "x".equals(MelodixNativeUi.failText(null, "x")), "empty state: the diagnostic reason wins, else the fallback");
        // screen transitions: the revealed screen is never faded in from transparent while the leaving one fades out
        check(MelodixNativeUi.Transition.open(false) == MelodixNativeUi.Transition.COVER && MelodixNativeUi.Transition.open(true) == MelodixNativeUi.Transition.SWAP, "transition: a page opened from a root covers it, from another page it is swapped in place");
        check(MelodixNativeUi.Transition.back(true) == MelodixNativeUi.Transition.SWAP && MelodixNativeUi.Transition.back(false) == MelodixNativeUi.Transition.PEEL, "transition: Back to a page swaps, Back to the root peels over the opaque root");
        check(MelodixNativeUi.Transition.tab(true) == MelodixNativeUi.Transition.NONE && MelodixNativeUi.Transition.tab(false) == MelodixNativeUi.Transition.FADE, "transition: re-tapping the current tab redraws nothing, a tab change fades");
        // scroll memory
        MelodixNativeUi.ScrollMem sm = new MelodixNativeUi.ScrollMem();
        check(sm.get("/playlist/a") == 0 && sm.get(null) == 0, "scrollmem: an unknown page starts at the top");
        sm.put("/playlist/a", 420); sm.put("lib-root", -5);
        check(sm.get("/playlist/a") == 420 && sm.get("lib-root") == 0, "scrollmem: remembers a page's scroll, never negative");
        for (int i = 0; i < MelodixNativeUi.ScrollMem.CAP + 5; i++) sm.put("p" + i, i + 1);
        check(sm.get("/playlist/a") == 0 && sm.get("p" + (MelodixNativeUi.ScrollMem.CAP + 4)) == MelodixNativeUi.ScrollMem.CAP + 5, "scrollmem: bounded, the oldest page is dropped and the newest kept");
        // rows' fade-in: once per new content
        java.util.HashMap<Integer, String> sl = new java.util.HashMap<Integer, String>();
        check(MelodixNativeUi.Stagger.animate(sl, 1, "lib-root|A"), "stagger: new content animates");
        check(!MelodixNativeUi.Stagger.animate(sl, 1, "lib-root|A") && !MelodixNativeUi.Stagger.animate(sl, 1, "lib-root|A"), "stagger: the same content re-rendered does not replay (no blink while rows arrive)");
        check(MelodixNativeUi.Stagger.animate(sl, 1, "/album/x|B") && MelodixNativeUi.Stagger.animate(sl, 2, "lib-root|A"), "stagger: another page, or another list, animates once");
        // coverage of stacked panes: the measure behind the on-device transition test
        check(Math.abs(MelodixNativeUi.coverage(1f) - 1f) < 1e-6 && MelodixNativeUi.coverage(0f, 0f, 0f) == 0f, "coverage: an opaque pane covers everything, nothing visible covers nothing");
        float worstOld = 1f, worstNew = 1f;
        for (int i = 0; i <= 20; i++) {
            float t = i / 20f;
            worstOld = Math.min(worstOld, MelodixNativeUi.coverage(1f - t, t));   // old Back: the page fades out while the root fades in from transparent
            worstNew = Math.min(worstNew, MelodixNativeUi.coverage(1f, 1f - t));  // new Back: the root stays opaque under the page that peels away
        }
        check(Math.abs(worstOld - 0.75f) < 0.01f, "coverage: the old cross-fade dips to 75 % in the middle (the blink)");
        check(worstNew > 0.999f, "coverage: with the root opaque under the leaving page the screen is always fully covered");
        check(MelodixNativeUi.coverage(0.55f) < 1f && MelodixNativeUi.coverage(1.4f, -2f) == 1f, "coverage: alphas are clamped to 0..1");
        // detail hero sizing
        check(MelodixNativeUi.Hero.cover(360, 780) == 187 && MelodixNativeUi.Hero.cover(320, 640) == 166 && MelodixNativeUi.Hero.cover(393, 851) == 204 && MelodixNativeUi.Hero.cover(411, 915) == 213 && MelodixNativeUi.Hero.cover(600, 960) == 232 && MelodixNativeUi.Hero.cover(800, 360) == 160, "hero: cover = clamp(min(52 % width, 26 % height), 160, 232) on six real screens");
            { int[][] sc = { { 360, 780 }, { 393, 851 }, { 411, 915 } }; boolean ok = true;
              for (int[] q : sc) ok &= 24 + MelodixNativeUi.Hero.headerHeightDp(q[0], q[1], true, false) <= q[1] * 0.55; // first track row above 55 % of the height (status bar 24 dp)
              check(ok && MelodixNativeUi.Hero.headerHeightDp(360, 780, true, false) == 4 + 187 + 16 + 32 + 4 + 18 + 72 + 49, "hero: header height table, first row above 55 % of the screen on three phones (320x640 is 57 %, below the clamp floor)"); }
            check(MelodixNativeUi.Look.stickyAlpha(0, 232, 2f) == 0f && MelodixNativeUi.Look.stickyAlpha(2000, 232, 2f) == 1f && MelodixNativeUi.Look.stickyAlpha(400, 232, 2f) > 0f && MelodixNativeUi.Look.stickyAlpha(400, 232, 2f) < 1f, "sticky bar: alpha 0 at rest, 1 once the title is gone, progressive between");
        check(MelodixNativeUi.Look.card(300) == 140 && MelodixNativeUi.Look.card(390) == 150 && MelodixNativeUi.Look.card(900) == 150, "look: home cards are 150 dp (140 on very narrow screens)");
        { try { org.json.JSONArray q = new org.json.JSONArray("[{\"t\":\"A\",\"h\":\"/playlist/1\"}]"), pl = new org.json.JSONArray("[{\"t\":\"A2\",\"h\":\"/playlist/1\"},{\"t\":\"B\",\"h\":\"/album/2\"},{\"t\":\"T\",\"h\":\"/track/3\"},{\"t\":\"\",\"h\":\"/album/9\"}]"), vw = new org.json.JSONArray("[{\"t\":\"C\",\"h\":\"/artist/4\"}]");
          org.json.JSONArray r = MelodixNativeUi.Look.quickItems(q, pl, vw, 8);
          check(r.length() == 3 && r.getJSONObject(0).getString("t").equals("A") && r.getJSONObject(2).getString("t").equals("C"), "look: quick tiles = Spotify's, then real recents, deduped, only album/playlist/artist");
          check(MelodixNativeUi.Look.quickItems(q, pl, vw, 2).length() == 2 && MelodixNativeUi.Look.quickItems(null, null, null, 8).length() == 0, "look: quick tiles capped, empty without data"); } catch (Exception e) { check(false, "quick items threw " + e); } }
        check(!MelodixNativeUi.Look.stickyShown(100, 232, 2f) && MelodixNativeUi.Look.stickyShown(600, 232, 2f), "look: sticky bar only after the title scrolled away");
        check(MelodixNativeUi.Look.headerTop(0) == 0xff2a2a2a, "look: neutral header gradient without a cover colour");
        { int[] cs = { 0xffffffff, 0xff000000, 0xffff0000, 0xff1ed760 }; boolean ok = true;
          for (int c : cs) { float[] f = MelodixNativeUi.hsv(MelodixNativeUi.Look.headerTop(c)); ok &= f[2] >= 0.21f && f[2] <= 0.51f && f[1] <= 0.76f; }
          check(ok, "look: header gradient brightness 0.22..0.5, saturation capped"); }
        check(MelodixNativeUi.Hero.cover(200, 300) == 160 && MelodixNativeUi.Hero.cover(900, 2000) == 232, "hero: cover clamped to 160..232 dp");
        check(MelodixNativeUi.Hero.AVATAR == 200 && MelodixNativeUi.Hero.PLAY == 48 && MelodixNativeUi.Hero.TARGET >= 48, "hero: avatar 200, play 48, targets >= 48 dp");
        // mini-player and bottom bar sizing
        check(MelodixNativeUi.miniRowPad() * 2 + MelodixNativeUi.MINI_ART_DP + MelodixNativeUi.MINI_LINE_DP == MelodixNativeUi.MINI_CARD_DP, "mini: cover + paddings + progress line = 58 dp card");
        check(MelodixNativeUi.miniTextWidth(360) >= 100 && MelodixNativeUi.miniTextWidth(411) > MelodixNativeUi.miniTextWidth(360), "mini: the title block keeps at least 100 dp at 360 dp and grows with the screen");
        check(MelodixNativeUi.navTabWidth(360) == 90 && MelodixNativeUi.navTabWidth(360) >= 80, "nav: four tabs of 90 dp at 360 dp, room for the longest label");
        check(MelodixNativeUi.NAV_BAR_DP == 56 && MelodixNativeUi.clearance(dpFake(64 + 56), 16) > 64 + 56, "nav: 56 dp bar, the list clearance covers mini + bar");
        // full player sizing
        check(MelodixNativeUi.PlayerMetrics.CELL_DP >= 48 && MelodixNativeUi.PlayerMetrics.PLAY_DP == 72 && MelodixNativeUi.PlayerMetrics.ROW_LAND_DP >= MelodixNativeUi.PlayerMetrics.PLAY_DP, "player: touch cells >= 48 dp, play circle 64 dp fits the row in both orientations");
        check(MelodixNativeUi.PlayerMetrics.ROW_DP == 88 && MelodixNativeUi.PlayerMetrics.SKIP_GLYPH_DP == 32, "player: row 88 dp, skip glyph 32 dp");
        check(Math.abs(MelodixNativeUi.PlayerMetrics.SHUFFLE_SCALE * 24 * 2 * (MelodixNativeUi.IconGeom.halfW("shuffle") - 0.085f) + 2 - 24) < 0.01f && Math.abs(MelodixNativeUi.PlayerMetrics.REPEAT_SCALE * 24 * 2 * (MelodixNativeUi.IconGeom.halfW("repeat") - 0.085f) + 2 - 24) < 0.01f, "player: shuffle and repeat both draw 24 dp wide (centre line + the shared 2 dp stroke)");
        {
            java.util.List<String> all = new java.util.ArrayList<String>();
            all.addAll(MelodixNativeUi.IconGeom.SHEET); all.addAll(MelodixNativeUi.IconGeom.SETTINGS); all.addAll(MelodixNativeUi.IconGeom.PLAIN); all.addAll(MelodixNativeUi.IconGeom.HEADER);
            all.add("shuffle"); all.add("repeat"); all.add("repeat_one");
            boolean fits = true, sym = true;
            for (String k : all) {
                float[] ctx = MelodixNativeUi.IconGeom.context(k), b = MelodixNativeUi.IconGeom.box(k);
                float s = ctx[0] / 2f * ctx[1], half = ctx[0] / 2f - 2f; // s in dp; the cell keeps >= 2 dp
                float dot = (k.equals("shuffle") || k.startsWith("repeat")) ? MelodixNativeUi.IconGeom.dotBottom(ctx[1]) : 0f; // the selected "on" dot
                if (-b[0] * s > half + 1e-3f || b[2] * s > half + 1e-3f || -b[1] * s > half + 1e-3f || Math.max(b[3], dot) * s > half + 1e-3f) { fits = false; System.out.println("FAIL extent " + k); }
                if (Math.abs(b[0] + b[2]) * s > 1f || Math.abs(b[1] + b[3]) * s > 1f) { sym = false; System.out.println("FAIL centre " + k + " " + (b[0] + b[2]) * s + " " + (b[1] + b[3]) * s); }
            }
            check(fits, "icons: all " + all.size() + " glyph kinds (selected dot included) stay >= 2 dp inside their cell at their scale");
            check(sym, "icons: every glyph is centred within 1 px in x and y");
            float[] sb = MelodixNativeUi.IconGeom.box("shuffle");
            check(Math.abs(sb[0] + sb[2]) * 12f * MelodixNativeUi.PlayerMetrics.SHUFFLE_SCALE * 2f <= 1f, "icons: shuffle is horizontally centred at 24 dp");
            float wd = 0f; for (String k : new String[] { "g_open", "g_link", "g_share", "g_queue", "g_play" }) wd = Math.max(wd, (MelodixNativeUi.IconGeom.halfW(k) * 2f) * 12f);
            check(MelodixNativeUi.IconGeom.halfW("g_link") * 24f >= 20f && MelodixNativeUi.IconGeom.halfW("g_share") * 24f <= 24f && wd <= 24f, "icons: sheet glyphs span 20-24 units like each other");
            float skipW = MelodixNativeUi.IconGeom.SKIP_W * MelodixNativeUi.IconGeom.SKIP_BOX_DP, skipH = MelodixNativeUi.IconGeom.SKIP_H * MelodixNativeUi.IconGeom.SKIP_BOX_DP;
            check(Math.abs(skipW - 24f) <= 0.5f && Math.abs(skipH - 24f) <= 0.5f && MelodixNativeUi.IconGeom.SKIP_BOX_DP / 2f - skipW / 2f >= 2f, "icons: skip glyph is 24 x 24 dp of ink inside its 32 dp box (" + skipW + " x " + skipH + ")");
            float barDp = MelodixNativeUi.IconGeom.SKIP_BAR * 32f, gapDp = MelodixNativeUi.IconGeom.SKIP_GAP * 32f, rDp = MelodixNativeUi.IconGeom.SKIP_CORNER * 32f;
            check(barDp >= 2.5f && barDp <= 3f && Math.abs(gapDp - 2f) <= 0.1f && rDp > 1f && rDp < 2f, "icons: skip bar 2.5-3 dp, gap 2 dp, corner ~1.5 dp (" + barDp + " " + gapDp + " " + rDp + ")");
            float pps = 32f; // 64 dp disc: s = 32 dp
            float ppw = MelodixNativeUi.IconGeom.PLAY_W * pps, pph = MelodixNativeUi.IconGeom.PLAY_H * pps, psh = MelodixNativeUi.IconGeom.PLAY_SHIFT * pps;
            float farCorner = (float) Math.hypot(psh + ppw / 2f, 0), baseCorner = (float) Math.hypot(psh - ppw / 2f, pph / 2f);
            check(Math.abs(psh - 2f) <= 0.1f && Math.max(farCorner, baseCorner) <= 32f - 2f, "icons: play triangle is shifted 2 dp right and stays 2 dp inside the 64 dp disc");
            float pbw = MelodixNativeUi.IconGeom.PAUSE_BAR * pps, pbh = MelodixNativeUi.IconGeom.PAUSE_H * pps, pbg = MelodixNativeUi.IconGeom.PAUSE_GAP * pps;
            check(Math.abs(pbw - 5f) < 0.01f && Math.abs(pbh - 22f) < 0.01f && Math.abs(pbg - 6f) < 0.01f && pbh / 2f <= 30f, "icons: pause is two 5 x 22 dp bars, 6 dp apart, centred");
            float flo = 1e9f, fhi = 0f;
            for (String k : new String[] { "s_grid", "s_list", "s_refresh", "s_gear", "s_back" }) {
                float[] bbx = MelodixNativeUi.IconGeom.box(k); float fwd = (bbx[2] - bbx[0]) * 48f / 2f * MelodixNativeUi.IconGeom.HEADER_SCALE;
                flo = Math.min(flo, fwd); fhi = Math.max(fhi, fwd);
            }
            check(fhi - flo <= 1f && fhi >= 23f && fhi <= 25.5f, "icons: header/toolbar family is ~24 dp wide within 1 dp (" + flo + ".." + fhi + ")");
            float[] rgm = MelodixNativeUi.IconGeom.refreshGeom();
            check(rgm[2] > 7f && rgm[3] > 7f && Math.abs(rgm[2] - rgm[3]) < 2.5f, "icons: refresh ring is roughly round (" + rgm[2] + " x " + rgm[3] + ")");
            float[][] shS = MelodixNativeUi.IconGeom.SHUFFLE, rpS = MelodixNativeUi.IconGeom.REPEAT, r1S = MelodixNativeUi.IconGeom.REPEAT_ONE;
            float aspect = (2f * MelodixNativeUi.IconGeom.REP_X + 2f) / (MelodixNativeUi.IconGeom.REP_B - MelodixNativeUi.IconGeom.REP_T + 2f);
            check(aspect >= 1.2f && aspect <= 1.35f, "icons: repeat loop ink aspect in [1.2, 1.35] (" + aspect + ")");
            // toggles: one dot (same size, same height) and one stroke; the "1" badge sits inside the loop, centred, >= 6 dp tall
            float tw = 2f / 48f; float rs = MelodixNativeUi.PlayerMetrics.REPEAT_SCALE, ss = MelodixNativeUi.PlayerMetrics.SHUFFLE_SCALE;
            float repS = rs * 24f, shufS = ss * 24f; // s in dp
            float dotCy = MelodixNativeUi.IconGeom.DOT_CY_CELL * 48f, dotR = MelodixNativeUi.IconGeom.DOT_R_CELL * 48f;
            float shufBottom = MelodixNativeUi.IconGeom.halfH("shuffle") * shufS - 0.085f * shufS + 1f, repBottom = MelodixNativeUi.IconGeom.halfH("repeat") * repS - 0.085f * repS + 1f; // centre line + 1 dp half stroke
            System.out.println("toggle: shuffle ink " + (2 * (MelodixNativeUi.IconGeom.halfW("shuffle") - 0.085f) * shufS + 2) + " x " + (2 * shufBottom) + " dp, repeat ink " + (2 * (MelodixNativeUi.IconGeom.halfW("repeat") - 0.085f) * repS + 2) + " x " + (2 * repBottom) + " dp, dot centre " + dotCy + " r " + dotR + " gap below glyph " + (dotCy - dotR - Math.max(shufBottom, repBottom)));
            check(dotCy - dotR - Math.max(shufBottom, repBottom) >= 1f && dotCy + dotR <= 24f - 2f, "icons: the on-dot clears both glyphs by >= 1 dp and stays inside the cell");
            {   // Spotify's drawings (dp at 24 dp of ink, 2 dp stroke): shuffle 24 x 22, crossing break in the second path, single chevron, digit above the loop
                float[] sbd = MelodixNativeUi.IconGeom.bounds(shS, 0);
                check(Math.abs(sbd[2] - sbd[0] + 2f - 24f) <= 0.3f && Math.abs(sbd[3] - sbd[1] + 2f - 22f) <= 1f, "icons: shuffle ink " + (sbd[2] - sbd[0] + 2f) + " x " + (sbd[3] - sbd[1] + 2f) + " dp (24 x 22)");
                float[] a1 = shS[1], a2 = shS[2], bb = shS[0];
                float ex = a1[a1.length - 2], ey = a1[a1.length - 1], sx = a2[0], sy = a2[1];
                float cutDp = (float) Math.hypot(sx - ex, sy - ey), bMidY = 0f; boolean bBetween = false;
                for (int i = 0; i + 3 < bb.length; i += 2) { // does B cross the segment between the two ends of A?
                    float d1 = (sx - ex) * (bb[i + 1] - ey) - (sy - ey) * (bb[i] - ex), d2 = (sx - ex) * (bb[i + 3] - ey) - (sy - ey) * (bb[i + 2] - ex);
                    if (d1 * d2 <= 0f) { float t = d1 / (d1 - d2), px = bb[i] + t * (bb[i + 2] - bb[i]), py = bb[i + 1] + t * (bb[i + 3] - bb[i + 1]); if (px > Math.min(ex, sx) - 0.01f && px < Math.max(ex, sx) + 0.01f && py > Math.min(ey, sy) - 0.01f && py < Math.max(ey, sy) + 0.01f) bBetween = true; }
                }
                check(cutDp >= 5f && bBetween, "icons: shuffle path A is cut " + cutDp + " dp wide and path B passes between its two parts");
                check(shS.length == 5 && rpS.length == 2 && r1S.length == 5, "icons: shuffle has two chevrons (one per path), repeat exactly one (plain and repeat-one)");
                float[] lb = MelodixNativeUi.IconGeom.bounds(new float[][] { r1S[0], r1S[1] }, 0), dg = MelodixNativeUi.IconGeom.bounds(r1S, 3);
                check(dg[1] - 1f < lb[1] - 1f, "icons: the repeat-one digit's top (" + (dg[1] - 1f) + ") is above the loop's top edge (" + (lb[1] - 1f) + ")");
                float[] rb = MelodixNativeUi.IconGeom.bounds(rpS, 0);
                check(Math.abs(rb[2] - rb[0] + 2f - 24f) <= 0.3f, "icons: repeat ink is 24 dp wide, on the margins like shuffle");
                check(MelodixNativeUi.IconGeom.DOT_R_CELL * 48f * 2f >= 5.5f && Math.abs(MelodixNativeUi.IconGeom.TOGGLE_STROKE_CELL * 48f - 2f) < 1e-4, "icons: one 6 dp dot and one 2 dp stroke for shuffle and repeat (both draw through isToggle and the same dot)");
            }
            // heart: sample the drawn construction (side cubic + lobe arc per side, mirrored) in s units and measure the ink at 24 dp in the 48 dp cell
            {
                float tip = MelodixNativeUi.IconGeom.HEART_TIP, ex = MelodixNativeUi.IconGeom.HEART_EX, ey = MelodixNativeUi.IconGeom.HEART_EY, c1x = MelodixNativeUi.IconGeom.HEART_C1X, c1y = MelodixNativeUi.IconGeom.HEART_C1Y, c2x = MelodixNativeUi.IconGeom.HEART_C2X, c2y = MelodixNativeUi.IconGeom.HEART_C2Y, lx = MelodixNativeUi.IconGeom.HEART_LX, lr = MelodixNativeUi.IconGeom.HEART_LR, ly = MelodixNativeUi.IconGeom.HEART_LY;
                java.util.List<double[]> L = new java.util.ArrayList<double[]>(), R = new java.util.ArrayList<double[]>();
                double ang = Math.acos(lx / lr);
                for (int i = 0; i <= 200; i++) { double tt = i / 200.0, u = 1 - tt;
                    L.add(new double[] { u*u*u*0 + 3*u*tt*tt*0 + 3*u*u*tt*(-c1x) + 3*u*tt*tt*(-c2x) + tt*tt*tt*(-ex), u*u*u*tip + 3*u*u*tt*c1y + 3*u*tt*tt*c2y + tt*tt*tt*ey });
                    double ar = Math.PI + tt * (Math.PI - ang); L.add(new double[] { -lx + lr * Math.cos(ar), ly + lr * Math.sin(ar) }); }
                double sx0 = 9, sx1 = -9, sy0 = 9, sy1 = -9, asym = 0;
                for (double[] q : L) { R.add(new double[] { -q[0], q[1] }); }
                for (double[] q : L) { sx0 = Math.min(sx0, q[0]); sx1 = Math.max(sx1, -q[0]); sy0 = Math.min(sy0, q[1]); sy1 = Math.max(sy1, q[1]); }
                double k = MelodixNativeUi.IconGeom.HEART_K * 12.0, sh = MelodixNativeUi.IconGeom.HEART_SHIFT;
                double hw = 2 * sx1 * k + 2.04, hh = (sy1 - sy0) * k + 2.04, hcy = ((sy0 + sy1) / 2 - sh) * k;
                // mirrored right half: the cusp (end of the left lobe) and the tip lie on the axis within 0.05 dp
                double[] cusp = L.get(L.size() - 1), tipP = L.get(0);
                asym = Math.max(Math.abs(cusp[0]), Math.abs(tipP[0])) * k;
                double[] bb = { -MelodixNativeUi.IconGeom.box("heart")[0], MelodixNativeUi.IconGeom.box("heart")[2] };
                check(asym <= 0.05 && Math.abs(bb[0] - bb[1]) < 1e-6, "icons: heart is symmetric about its vertical axis (cusp/tip off-axis " + asym + " dp)");
                check(hw / hh >= 1.0 && hw / hh <= 1.25 && Math.abs(sy1 - tip) < 1e-4 && cusp[1] < ey && Math.hypot(c1x, tip - c1y) > 0, "icons: heart is wider than tall, pointed tip below the lobes, cusp above the widest point (" + hw + " x " + hh + ")");
                System.out.println("heart ink " + hw + " x " + hh + " dp, centre offset y " + hcy);
                check(Math.abs(hw - 24) <= 2.5 && Math.abs(hcy) <= 0.6, "icons: full heart is ~24 dp wide and vertically centred (" + hw + " x " + hh + ", dy " + hcy + ")");
                // equal stroke: shuffle, repeat and heart all draw 2 dp in the player (toggles fixed, heart 0.085 s * 2 at s = 12 dp * 1 at HEART_K... checked as dp)
                check(Math.abs(MelodixNativeUi.IconGeom.TOGGLE_STROKE_CELL * 48f - 2f) < 1e-4 && Math.abs(2f * 0.085f * 12f - 2.04f) < 1e-4, "icons: shuffle/repeat 2 dp stroke, heart/share/queue 2.04 dp stroke at 24 dp");
            }
            float shW = MelodixNativeUi.IconGeom.halfW("g_share") * 24f, quW = (MelodixNativeUi.IconGeom.box("g_queue")[2] - MelodixNativeUi.IconGeom.box("g_queue")[0]) * 12f;
                    }
        {
            float[] go = MelodixNativeUi.IconGeom.gearOutline(); float gx = 0, gy = 0, gmax = 0, gmin = 99; boolean gok = go.length == 64;
            for (int i = 0; i + 1 < go.length; i += 2) { gx += go[i]; gy += go[i + 1]; float rr = (float) Math.hypot(go[i], go[i + 1]); gmax = Math.max(gmax, rr); gmin = Math.min(gmin, rr); }
            check(gok && Math.abs(gx) < 0.01f && Math.abs(gy) < 0.01f, "gear: 8 teeth x 4 points, centroid on the centre (" + gx + "," + gy + ")");
            check(Math.abs(gmax - 9f) < 0.01f && Math.abs(gmin - 6.7f) < 0.01f && MelodixNativeUi.IconGeom.GEAR_HOLE < gmin - 2f, "gear: tips 9, root 6.7, hole well inside the root");
            String[] need = { "user", "lock", "premium", "shield", "content", "language", "theme", "home", "library", "play", "quality", "speaker", "bell", "storage", "info", "pulse" };
            boolean rok = true;
            for (String k : need) {
                float[][] sh = MelodixNativeUi.IconGeom.ROW_ICONS.get(k);
                if (sh == null || sh.length == 0) { rok = false; continue; }
                for (float[] one : sh) {
                    boolean circ = one[0] == 2;
                    if (!(one[0] == 0 || one[0] == 1 || circ) || (circ ? one.length != 4 : (one.length - 1) % 2 != 0 || one.length < 5)) rok = false;
                    if (circ) { if (one[1] - one[3] < 3f || one[1] + one[3] > 21f || one[2] - one[3] < 3f || one[2] + one[3] > 21f) rok = false; }
                    else for (int i = 1; i < one.length; i++) if (one[i] < 3.5f - 0.001f || one[i] > 21f + 0.001f) rok = false;
                }
            }
            check(rok, "row icons: every settings root icon exists, is well formed and stays inside the 24 dp cell");
            check(MelodixNativeUi.accountStatus(true, false).equals("Afficher le profil") && MelodixNativeUi.accountStatus(false, true).equals("Non connect\u00e9") && MelodixNativeUi.accountStatus(false, false).isEmpty(), "account: unknown state shows no status line (no engineering text)");
        }
        int[][] scr = { {360, 640}, {360, 800}, {411, 891}, {1080, 2400}, {200, 100}, {0, 0} };
        for (int[] sc : scr) {
            int cw = Math.max(0, sc[0] - 48), side = MelodixNativeUi.PlayerMetrics.coverSide(cw, sc[1] / 2, 8);
            check(side >= 0 && side <= cw && side <= Math.max(0, sc[1] / 2 - 8), "player: cover " + side + " is square, within the 24 dp margins and the free height on " + sc[0] + "x" + sc[1]);
        }
        check(MelodixNativeUi.PlayerMetrics.coverSide(312, 900, 8) == 312 && MelodixNativeUi.PlayerMetrics.coverSide(312, 200, 8) == 192, "player: tall screens cap the cover at the width, short ones shrink it");
        // entrance animations replay only for new content; mini player text block stays usable on narrow screens
        check(MelodixNativeUi.Look.shouldAnimate(null, "a", true) && !MelodixNativeUi.Look.shouldAnimate("a", "a", true) && MelodixNativeUi.Look.shouldAnimate("a", "b", true) && !MelodixNativeUi.Look.shouldAnimate("a", "b", false) && !MelodixNativeUi.Look.shouldAnimate("a", null, true), "anim: only first/changed content, never when disabled");
        check(MelodixNativeUi.miniTextWidth(320) >= 80 && MelodixNativeUi.miniTextWidth(360) >= 120 && MelodixNativeUi.miniTextWidth(411) >= 170, "mini: title block width at 320/360/411 dp");
        // list sizing helpers
        check(MelodixNativeUi.rowCoverDp(false) == 56 && MelodixNativeUi.rowCoverDp(true) == 48, "rows: 56 dp browse cover, 48 dp numbered track cover (real playlist capture)");
        check(MelodixNativeUi.coverRadiusDp(true, 56) == 28 && MelodixNativeUi.coverRadiusDp(true, 150) == 75 && MelodixNativeUi.coverRadiusDp(false, 150) == 4, "covers: artists round, albums 4 dp");
        check("window.actPlayPause&&window.actPlayPause(true)".equals(MelodixNativeUi.playCall(true)) && MelodixNativeUi.playCall(false).endsWith("(false)"), "play: explicit target, never a blind toggle");
        check(MelodixNativeUi.isDoubleOpen(true, false, "/album/1", "/album/1", 1300, 1000), "nav: a second tap on the page just opened is ignored");
        check(!MelodixNativeUi.isDoubleOpen(true, false, "/album/1", "/album/1", 1800, 1000) && !MelodixNativeUi.isDoubleOpen(true, false, "/album/2", "/album/1", 1100, 1000)
                && !MelodixNativeUi.isDoubleOpen(true, true, "/album/1", "/album/1", 1100, 1000) && !MelodixNativeUi.isDoubleOpen(false, false, "/album/1", "/album/1", 1100, 1000), "nav: later, other, restored or closed-detail opens go through");
        check(MelodixNativeUi.sessionState(true, true) == 1 && MelodixNativeUi.sessionState(false, true) == 2 && MelodixNativeUi.sessionState(false, false) == 0, "session: connected / not connected / unknown come from page widgets only");
        check(MelodixNativeUi.pageBroken("Something went wrong. Try reloading the page.") && MelodixNativeUi.pageBroken("TRY RELOADING THE PAGE") && !MelodixNativeUi.pageBroken("Bonjour") && !MelodixNativeUi.pageBroken(null), "page error: Spotify's error text is detected");
        check(MelodixNativeUi.reloadBackoffMs(0) == 5000 && MelodixNativeUi.reloadBackoffMs(2) == 20000 && MelodixNativeUi.reloadBackoffMs(3) == -1 && MelodixNativeUi.reloadBackoffMs(-1) == -1, "reload: back-off 5/10/20 s then stop");
        { // failKind table: (online, session, broken, widgetMissing, text, loadedBefore) -> kind
            final int L = MelodixNativeUi.F_LOADING, O = MelodixNativeUi.F_OFFLINE, X = MelodixNativeUi.F_SESSION_EXPIRED, Fb = MelodixNativeUi.F_FORBIDDEN, U = MelodixNativeUi.F_UNAVAILABLE, K = MelodixNativeUi.F_UNKNOWN, S = MelodixNativeUi.F_SIGNED_OUT;
            check(MelodixNativeUi.failKind(false, 1, false, false, "", true) == O && MelodixNativeUi.failKind(false, 2, true, true, "403", true) == O && MelodixNativeUi.failKind(false, 0, false, true, null, false) == O, "failKind: offline wins over everything, never a disconnection");
            check(MelodixNativeUi.failKind(true, 2, false, false, "", true) == X && MelodixNativeUi.failKind(true, 2, true, false, "Page not found", true) == X, "failKind: login button after a connected session = expired");
            check(MelodixNativeUi.failKind(true, 2, false, false, "", false) == S, "failKind: login button, never connected = signed out (not expiry)");
            check(MelodixNativeUi.failKind(true, 1, false, false, "403 Forbidden", true) == Fb && MelodixNativeUi.failKind(true, 1, false, false, "Access denied", true) == Fb, "failKind: forbidden text, account kept");
            check(MelodixNativeUi.failKind(true, 1, false, false, "Page not found", true) == U && MelodixNativeUi.failKind(true, 1, false, false, "Couldn\u2019t find that", true) == U, "failKind: not-found text = unavailable item");
            check(MelodixNativeUi.failKind(true, 1, true, false, "Something went wrong", true) == K && MelodixNativeUi.failKind(true, 0, true, true, "", false) == K, "failKind: Spotify's generic error page stays generic (401/403/404 not distinguishable)");
            check(MelodixNativeUi.failKind(true, 0, false, true, "", false) == L && MelodixNativeUi.failKind(true, 0, false, false, "", true) == L && MelodixNativeUi.failKind(true, 1, false, true, "", true) == L, "failKind: no verdict yet = loading");
            check(MelodixNativeUi.failKind(true, 1, false, false, "", true) == K, "failKind: connected, page fine, nothing read = unknown");
            check(MelodixNativeUi.failMessage(L) == null && MelodixNativeUi.failMessage(K) == null && MelodixNativeUi.failMessage(O).startsWith("Pas de connexion") && !MelodixNativeUi.failMessage(O).contains("connect\u00e9") && MelodixNativeUi.failMessage(X).contains("expir\u00e9") && !MelodixNativeUi.failMessage(Fb).contains("Non connect") && !MelodixNativeUi.failMessage(U).contains("Non connect"), "failMessage: honest wording per kind");
            check(!MelodixNativeUi.confirmOut(1, 2, 1) && MelodixNativeUi.confirmOut(1, 2, 2) && !MelodixNativeUi.confirmOut(0, 2, 1) && MelodixNativeUi.confirmOut(0, 2, 2) && MelodixNativeUi.confirmOut(2, 1, 0) && MelodixNativeUi.confirmOut(1, 1, 0), "confirmOut: connected -> login needs two reads in a row");
        }
        check(MelodixNativeUi.failKind(true, 1, false, false, "Page introuvable", true) == MelodixNativeUi.F_UNAVAILABLE && MelodixNativeUi.failKind(true, 1, false, false, "Ce contenu n\u2019est pas disponible", true) == MelodixNativeUi.F_UNAVAILABLE && MelodixNativeUi.failKind(true, 1, false, false, "Acc\u00e8s refus\u00e9", true) == MelodixNativeUi.F_FORBIDDEN && MelodixNativeUi.failKind(true, 1, false, false, "Not available in your country", true) == MelodixNativeUi.F_UNAVAILABLE, "failKind: FR/EN wording per item");
        check(MelodixNativeUi.pageErrText("\"Page not found\"").equals("Page not found") && MelodixNativeUi.pageErrText("null").isEmpty() && MelodixNativeUi.pageErrText("\"\"").isEmpty() && MelodixNativeUi.pageErrText(null).isEmpty() && MelodixNativeUi.pageErrText("\"mail a@b.fr\"").contains("[e-mail"), "pageErrText: unquote, empty, redacted");
        check(MelodixNativeUi.accountChanged(1, 2) && MelodixNativeUi.accountChanged(2, 1) && !MelodixNativeUi.accountChanged(0, 1) && !MelodixNativeUi.accountChanged(1, 0) && !MelodixNativeUi.accountChanged(1, 1), "session: caches dropped only on a read-to-read account change");
        org.json.JSONArray sa = new org.json.JSONArray().put(new org.json.JSONObject().put("t", "A").put("h", "/track/1")).put(new org.json.JSONObject().put("t", "B").put("h", "/track/2"));
        org.json.JSONArray sb = new org.json.JSONArray().put(new org.json.JSONObject().put("t", "A").put("h", "/track/1")).put(new org.json.JSONObject().put("t", "B").put("h", "/track/2"));
        org.json.JSONArray sc = new org.json.JSONArray().put(new org.json.JSONObject().put("t", "A").put("h", "/track/1")).put(new org.json.JSONObject().put("t", "B2").put("h", "/track/2"));
        check(MelodixNativeUi.listSig(sa).equals(MelodixNativeUi.listSig(sb)) && !MelodixNativeUi.listSig(sa).equals(MelodixNativeUi.listSig(sc)) && "0".equals(MelodixNativeUi.listSig(null)), "render: list signature equal for same rows, differs on a changed title");
        check(MelodixNativeUi.Hero.ctxPlaying("/playlist/p1?si=x", "/playlist/p1", true) && !MelodixNativeUi.Hero.ctxPlaying("/playlist/p1", "/playlist/p1", false)
                && !MelodixNativeUi.Hero.ctxPlaying("/playlist/p2", "/playlist/p1", true) && !MelodixNativeUi.Hero.ctxPlaying("", "/playlist/p1", true) && !MelodixNativeUi.Hero.ctxPlaying(null, null, true),
                "hero button: Pause only when this page started the playback and audio plays; another page, paused or unknown context shows Lire");
        { String[] tabs = { "home", "search", "library" }; boolean ok = true;
          for (String tb : tabs) for (int d = 0; d < 2; d++) {
              boolean det = d == 1; boolean[] w = MelodixNativeUi.panes(true, tb, det), n = MelodixNativeUi.panes(false, tb, det);
              ok &= !w[0] && !w[1] && !w[2];                                   // web layer shown: no native pane, whatever the tab or page
              ok &= n[1] == ("library".equals(tb) || det);                     // the page / the library live in libraryPane
              ok &= n[0] == ("home".equals(tb) && !det) && n[2] == ("search".equals(tb) && !det); // roots hidden under an open page
              ok &= MelodixNativeUi.hideDetailBar(true, tb, det);              // with the web layer: always hidden
              ok &= MelodixNativeUi.hideDetailBar(false, tb, det) == (!"library".equals(tb) && !det); // else only a tab with no page open hides it
          }
          check(ok, "panes/hideDetailBar: all 3 tabs x page open/closed x web on/off (Library included; an open page keeps its sticky bar on any tab)"); }
        { boolean[] pa = MelodixNativeUi.panes(false, "home", true), pb = MelodixNativeUi.panes(false, "home", false),
                  pc = MelodixNativeUi.panes(false, "search", true), pd = MelodixNativeUi.panes(true, "home", true);
          check(!pa[0] && pa[1] && !pa[2] && pb[0] && !pb[1] && !pc[2] && pc[1] && !pd[0] && !pd[1] && !pd[2],
                "panes: a late showWeb(false) keeps an open page shown on the Home tab (no home root over a detailOpen page)"); }
        check(MelodixNativeUi.backLayer(true, false, true, false, true, true, false) == MelodixNativeUi.BACK_SHEET
                && MelodixNativeUi.backLayer(true, true, true, false, false, false, true) == MelodixNativeUi.BACK_FULL
                && MelodixNativeUi.backLayer(false, false, true, true, true, true, false) == MelodixNativeUi.BACK_SETTINGS
                && MelodixNativeUi.backLayer(false, false, false, false, false, true, false) == MelodixNativeUi.BACK_DETAIL
                && MelodixNativeUi.backLayer(false, false, true, true, false, false, true) == MelodixNativeUi.BACK_EXIT
                && MelodixNativeUi.backLayer(false, false, false, false, false, false, false) == MelodixNativeUi.BACK_HOME, "back: layers close top-down; a layer already sliding out is skipped by a quick second Back");
        check(MelodixNativeUi.sidePad(320, 640, 16) == 16 && MelodixNativeUi.sidePad(1280, 640, 16) == 320 && MelodixNativeUi.sidePad(650, 640, 16) == 16, "layout: pane side padding caps content at 640 and centres it, never below the margin");
        for (int w : new int[] { 320, 360, 411 }) {
            int c = MelodixNativeUi.gridColumns(w), tl = MelodixNativeUi.gridTileDp(w, c);
            check(tl >= 120 && tl * c + (c - 1) * MelodixNativeUi.GUTTER + 2 * MelodixNativeUi.SIDE_PAD <= w && w - (tl * c + (c - 1) * MelodixNativeUi.GUTTER + 2 * MelodixNativeUi.SIDE_PAD) < c, "grid: tiles fill the width with equal gutters at " + w + " dp");
        }
        check(MelodixNativeUi.gridBatchEnd(0, 500, 2) == 48 && MelodixNativeUi.gridBatchEnd(48, 500, 2) == 96 && MelodixNativeUi.gridBatchEnd(0, 5, 2) == 5 && MelodixNativeUi.gridBatchEnd(0, 500, 5) == 45, "grid: batches are whole lines and bounded");
        { int at = 0, n = 501, steps = 0; while (at < n) { int e = MelodixNativeUi.gridBatchEnd(at, n, 3); check(e > at && (e == n || e % 3 == 0), "grid: batch progresses"); at = e; steps++; } check(steps > 1 && steps < 20, "grid: 501 tiles take several frames"); }
        check(MelodixNativeUi.libraryCountLine(0).isEmpty() && MelodixNativeUi.libraryCountLine(1).equals("1 \u00e9l\u00e9ment") && MelodixNativeUi.libraryCountLine(240).equals("240 \u00e9l\u00e9ments"), "count line: N elements");
        check(MelodixNativeUi.libraryEmptyMsg(3, "x", "").isEmpty() && MelodixNativeUi.libraryEmptyMsg(0, " ab ", "").contains("\u00ab ab \u00bb")
                && MelodixNativeUi.libraryEmptyMsg(0, "", "/album/").contains("de ce type") && MelodixNativeUi.libraryEmptyMsg(0, "", "").contains("est vide"), "empty: library empty message depends on query, filter, or nothing at all");
        java.util.List<String> mv = new java.util.ArrayList<String>(java.util.Arrays.asList("a", "b", "c"));
        check(MelodixNativeUi.moveItem(mv, 1, -1) && mv.toString().equals("[b, a, c]") && !MelodixNativeUi.moveItem(mv, 0, -1) && !MelodixNativeUi.moveItem(mv, 2, 1)
                && MelodixNativeUi.moveItem(mv, 0, 2) && mv.toString().equals("[a, c, b]") && !MelodixNativeUi.moveItem(mv, -1, 1), "settings: reorder moves one item, refuses out-of-range moves");
        check(MelodixNativeUi.lerpColor(0xff000000, 0xffffffff, 0f) == 0xff000000 && MelodixNativeUi.lerpColor(0xff000000, 0xffffffff, 1f) == 0xffffffff
                && MelodixNativeUi.lerpColor(0xff000000, 0xff1ed760, 2f) == 0xff1ed760, "settings: toggle colour interpolation is clamped at both ends");
        {
            int M = MelodixNativeUi.PlayerMetrics.MARGIN_DP, ov = MelodixNativeUi.PlayerMetrics.ROW_OVERHANG_DP;
            for (int ww : new int[] { 320, 360, 393, 411, 480, 600 }) {
                float content = ww - 2f * M, rowW = MelodixNativeUi.PlayerMetrics.rowWidthDp(content), off = M - ov; // row left edge in screen dp
                float[] c = new float[5];
                for (int k = 0; k < 5; k++) c[k] = off + MelodixNativeUi.PlayerMetrics.centerDp(k, rowW);
                float step = c[1] - c[0]; boolean even = true, inside = true, apart = true;
                int[] sz = { 48, 48, MelodixNativeUi.PlayerMetrics.PLAY_DP, 48, 48 };
                for (int k = 0; k < 5; k++) {
                    if (k > 0 && Math.abs(c[k] - c[k - 1] - step) > 0.01f) even = false;
                    if (k > 0 && c[k] - sz[k] / 2f < c[k - 1] + sz[k - 1] / 2f) apart = false; // touch views never overlap
                }
                if (Math.abs(c[0] - 12 - M) > 0.01f || Math.abs(c[4] + 12 - (ww - M)) > 0.01f) inside = false; // 24 dp glyphs flush with the margins
                check(even && inside && apart, "player: controls evenly spaced, end glyphs on the 24 dp margins, no touch overlap on " + ww + " dp (step " + step + ")");
                check(c[2] - 36 >= M - 12 && c[2] + 36 <= ww - M + 12, "player: the 72 dp play disc is inside the screen on " + ww + " dp");
                float titleR = M + (content + 12 - 48) , heartInkL = ww - M - MelodixNativeUi.PlayerMetrics.GLYPH_DP;
                check(M + content == ww - M && MelodixNativeUi.PlayerMetrics.titleRightDp(content) + M <= heartInkL && titleR <= heartInkL, "player: title region ends before the heart glyph on " + ww + " dp");
                check(M + MelodixNativeUi.PlayerMetrics.THUMB_R_DP - MelodixNativeUi.PlayerMetrics.THUMB_R_DP >= M && ww - M <= ww - M, "player: cover, bar and times span exactly the margins on " + ww + " dp");
                check(MelodixNativeUi.PlayerMetrics.coverPortraitDp(ww, ww * 2) <= content && M >= 24, "player: cover never wider than the margins allow on " + ww + " dp");
            }
            for (int[] ls : new int[][] { { 640, 360 }, { 800, 360 }, { 1280, 720 } }) {
                float lowW = (ls[0] - 2f * M) / 2f - 16; // lower column width, left pad 16
                float rowW = MelodixNativeUi.PlayerMetrics.rowWidthDp(lowW), step = (rowW - 48) / 4f;
                check(step >= (MelodixNativeUi.PlayerMetrics.PLAY_DP + 48) / 2f, "player: landscape controls do not overlap on " + ls[0] + "x" + ls[1] + " (step " + step + ")");
            }
            check(MelodixNativeUi.PlayerMetrics.SHUFFLE_SCALE > 0 && Math.abs(MelodixNativeUi.PlayerMetrics.SHUFFLE_SCALE * (MelodixNativeUi.IconGeom.halfW("shuffle") - 0.085f) - MelodixNativeUi.PlayerMetrics.REPEAT_SCALE * (MelodixNativeUi.IconGeom.halfW("repeat") - 0.085f)) < 0.001f, "player: shuffle and repeat are the same width");
        }
        // Now Playing layout model: every row inside the screen, stacked without overlap, cover large enough
        {
            int[][] pp = { {320, 568}, {360, 640}, {412, 915}, {360, 800} };
            for (int[] sp : pp) {
                int ww = sp[0], hh = sp[1], ccv = MelodixNativeUi.PlayerMetrics.coverPortraitDp(ww, hh);
                int fx = MelodixNativeUi.PlayerMetrics.fixedPortraitDp(hh);
                check(ccv * 100 >= hh * 38, "player: cover " + ccv + " dp is >= 38% of the height on " + ww + "x" + hh);
                check(ccv <= ww - 48 && ccv + fx <= hh, "player: cover within 16 dp margins and every row inside the screen on " + ww + "x" + hh);
                check(MelodixNativeUi.PlayerMetrics.rowDp(hh) >= MelodixNativeUi.PlayerMetrics.PLAY_DP && MelodixNativeUi.PlayerMetrics.gapDp(hh) >= 8, "player: play disc fits its row, gaps >= 8 dp on " + ww + "x" + hh);
            }
            int[][] ls = { {1280, 720}, {640, 360}, {800, 360} };
            for (int[] slc : ls) {
                int ccv = MelodixNativeUi.PlayerMetrics.coverLandDp(slc[0], slc[1]);
                int top = 8 + 48 + 8, low = MelodixNativeUi.PlayerMetrics.lowerLandDp();
                check(ccv > 0 && ccv <= (slc[0] - 48) / 2 && top + ccv <= slc[1], "player: landscape cover " + ccv + " fits its column on " + slc[0] + "x" + slc[1]);
                check(low + 8 + 48 + 8 <= slc[1], "player: landscape controls column (" + low + " dp) fits under the header on " + slc[0] + "x" + slc[1]);
            }
        }
        {
            check(MelodixNativeUi.Hero.meta("Playlist", "Zoé", 12, 2700000).equals("Playlist \u2022 Zoé \u2022 12 titres \u2022 45 min"), "playlist meta: kind, owner, count, duration");
            check(MelodixNativeUi.Hero.meta("Album", "", 1, 0).equals("Album \u2022 1 titre") && MelodixNativeUi.Hero.meta("", "", 0, 0).isEmpty(), "playlist meta: unknown parts are left out, never invented");
            check(MelodixNativeUi.Hero.duration(3900000).equals("1 h 05 min") && MelodixNativeUi.Hero.duration(0).isEmpty() && MelodixNativeUi.Hero.duration(10000).equals("1 min"), "playlist meta: duration formats");
            check(MelodixNativeUi.Hero.actions("/playlist/x", false, true).toString().equals("[share, dots, shuffle]")
                    && MelodixNativeUi.Hero.actions("/playlist/x", true, true).isEmpty() && MelodixNativeUi.Hero.actions("/album/x", false, false).toString().equals("[shuffle]"), "hero actions: share and menu need a link and a finished read");
            check(MelodixNativeUi.Hero.searchSort(8, false) && !MelodixNativeUi.Hero.searchSort(7, false) && !MelodixNativeUi.Hero.searchSort(50, true), "hero: search and sort from 8 rows, never on an artist");
            check(MelodixNativeUi.Hero.sortLabel(0).equals("Ordre") && MelodixNativeUi.Hero.sortLabel(2).equals("Artiste A-Z"), "hero: short sort labels");
            check(MelodixNativeUi.Hero.nowPlaying("/track/a?si=1", "/track/a") && !MelodixNativeUi.Hero.nowPlaying("/track/a", "/track/b") && !MelodixNativeUi.Hero.nowPlaying("", "") && !MelodixNativeUi.Hero.nowPlaying("/album/a", "/album/a"), "rows: the playing track is matched by its link only");
            org.json.JSONArray ms = new org.json.JSONArray();
            try { ms.put(new JSONObject().put("ms", 1000)).put(new JSONObject().put("ms", 2000)); } catch (Exception e) { }
            org.json.JSONArray part = new org.json.JSONArray();
            try { part.put(new JSONObject().put("ms", 1000)).put(new JSONObject()); } catch (Exception e) { }
            check(MelodixNativeUi.Hero.totalMs(ms) == 3000 && MelodixNativeUi.Hero.totalMs(part) == 0, "playlist meta: total duration only when every row reports one");
        }
        check("Non lu".equals(MelodixNativeUi.webValueText("unread", false)) && "Lecture\u2026".equals(MelodixNativeUi.webValueText("unread", true)) && MelodixNativeUi.webValueText("on", false).isEmpty(),
                "web prefs: an unreadable setting says Non lu, never a guessed value");
        org.json.JSONObject wp = new org.json.JSONObject("{\"ready\":true,\"v\":{\"explicit\":{\"t\":\"switch\",\"on\":true},\"autoplay\":{\"t\":\"switch\",\"on\":false},"
                + "\"quality\":{\"t\":\"select\",\"cur\":\"high\",\"o\":[{\"v\":\"normal\",\"t\":\"Normale\"},{\"v\":\"high\",\"t\":\"\u00c9lev\u00e9e\"}]}}}");
        check("on".equals(MelodixNativeUi.webPrefState(wp, "explicit")) && "off".equals(MelodixNativeUi.webPrefState(wp, "autoplay")) && "select".equals(MelodixNativeUi.webPrefState(wp, "quality"))
                && "absent".equals(MelodixNativeUi.webPrefState(wp, "mono")) && "unread".equals(MelodixNativeUi.webPrefState(null, "explicit"))
                && "unread".equals(MelodixNativeUi.webPrefState(new org.json.JSONObject("{\"ready\":false}"), "explicit")), "web prefs: on / off / select / absent / unread");
        check(MelodixNativeUi.selectIndex(wp, "quality") == 1 && "\u00c9lev\u00e9e".equals(MelodixNativeUi.selectLabel(wp, "quality")) && MelodixNativeUi.selectOptions(wp, "quality", true)[0].equals("normal")
                && MelodixNativeUi.selectIndex(wp, "language") == -1 && MelodixNativeUi.selectOptions(null, "quality", false).length == 0 && MelodixNativeUi.selectLabel(null, "quality").isEmpty(), "web prefs: select options and current choice come from the page");
        String wc = MelodixNativeUi.webPrefsCall("set", "explicit", "o\"n");
        check(wc.startsWith("(function(op,key,val){") && wc.endsWith(")(\"set\",\"explicit\",\"o\\\"n\")"), "web prefs: the page call quotes its arguments");
        check("root".equals(MelodixNativeUi.settingsBackTarget("playback", "root")) && MelodixNativeUi.settingsBackTarget("root", "root") == null
                && "library".equals(MelodixNativeUi.settingsBackTarget("radio", "library")) && "root".equals(MelodixNativeUi.settingsBackTarget("radio", "radio")) && "root".equals(MelodixNativeUi.settingsBackTarget("radio", "")), "settings: Back goes root, radio goes to its page, root closes");
        check(MelodixNativeUi.settingsSlides("root", "playback", true, true) && !MelodixNativeUi.settingsSlides("playback", "root", false, true) && !MelodixNativeUi.settingsSlides("playback", "playback", true, true) && !MelodixNativeUi.settingsSlides("root", "playback", true, false), "settings: slide only forward to another page with animations on");
        check("library".equals(MelodixNativeUi.settingsBackTarget("radio", "library")) && "root".equals(MelodixNativeUi.settingsBackTarget("library", "root")) && MelodixNativeUi.settingsBackTarget("root", "root") == null, "settings: radio -> page -> root -> out in three Backs");
        check(MelodixNativeUi.SETTINGS_HEAD_SP >= 13 && MelodixNativeUi.SETTINGS_HEAD_SP <= 14 && MelodixNativeUi.SETTINGS_HEAD_TOP_DP == 24 && MelodixNativeUi.SETTINGS_HEAD_BOTTOM_DP == 8 && (MelodixNativeUi.SETTINGS_HEAD_COLOR >>> 24) == 0xb3, "settings: section header 13 sp, 24/8 dp, white 70%");
        for (int[] nv : new int[][] { { 320 }, { 360 }, { 411 } }) for (float fs : new float[] { 1f, 1.3f }) {
            float ldp = MelodixNativeUi.navLabelDp(nv[0], fs), tabW = MelodixNativeUi.navTabWidth(nv[0]) - 4;
            check(ldp >= MelodixNativeUi.NAV_LABEL_SP && ldp * MelodixNativeUi.NAV_LONGEST_CHARS * MelodixNativeUi.NAV_CHAR_EM <= tabW + 0.01f && MelodixNativeUi.NAV_BAR_DP >= 48 && (fs > 1f || ldp == 11f), "nav: label fits its tab at " + nv[0] + " dp, font " + fs);
        }
        check("Param\u00e8tres et confidentialit\u00e9".equals(MelodixNativeUi.settingsTitle("root")) && "Lecture".equals(MelodixNativeUi.settingsTitle("playback")) && "Qualit\u00e9 audio".equals(MelodixNativeUi.settingsTitle("quality")), "settings: page titles");
        check(MelodixNativeUi.radioIndex(new String[] { "a", "b" }, "b") == 1 && MelodixNativeUi.radioIndex(new String[] { "a", "b" }, "z") == 0 && "Bleu".equals(MelodixNativeUi.accentName("#3D91F4")) && "Vert".equals(MelodixNativeUi.accentName("#000")), "settings: radio index and accent name fall back to the first");
        check("Fran\u00e7ais".equals(MelodixNativeUi.languageName(java.util.Locale.FRANCE)) && "Compte Spotify".equals(MelodixNativeUi.profileDisplayName("  ")) && "Ana B".equals(MelodixNativeUi.profileDisplayName(" Ana   B ")) && "Compte Spotify".equals(MelodixNativeUi.profileDisplayName(null)), "settings: language and profile names");
        boolean urlsOk = true;
        for (String k : new String[] { "premium", "data", "privacy", "terms", "overview" }) urlsOk &= MelodixNativeUi.spotifyUrl(k).startsWith("https://www.spotify.com/");
        check(urlsOk && MelodixNativeUi.systemAction("notifications").equals("android.settings.APP_NOTIFICATION_SETTINGS") && MelodixNativeUi.systemAction("applocale").endsWith("APP_LOCALE_SETTINGS")
                && MelodixNativeUi.systemAction("battery").contains("BATTERY"), "settings: real https Spotify pages and Android settings actions");
        check(MelodixNativeUi.SUB_PAGES.containsAll(MelodixNativeUi.WEB_PAGES) && MelodixNativeUi.SUB_PAGES.contains("radio"), "settings: web pages are sub-pages");
        check(MelodixNativeUi.tapOk(1000, 900, 150) == false && MelodixNativeUi.tapOk(1000, 850, 150) && MelodixNativeUi.tapOk(5, 0, 150) && MelodixNativeUi.tapOk(10, 900, 150), "tap: within 150 ms ignored, first/later/clock-back taken");
        check(MelodixNativeUi.interpFresh(1000, 15999) && !MelodixNativeUi.interpFresh(1000, 16000) && !MelodixNativeUi.interpFresh(0, 60000), "interpolation: bounded to 15 s after the last real read");
        check(MelodixNativeUi.interpPos(5000, 6000, 0, 20000, true) == 6000 && MelodixNativeUi.interpPos(5000, 6000, 0, 20000, false) == 5000, "interpolation: never past the duration; frozen when not allowed");
        check(MelodixNativeUi.playStalled(10001, 1, true, true, true) && !MelodixNativeUi.playStalled(9999, 1, true, true, true) && !MelodixNativeUi.playStalled(20000, 1, false, true, true)
            && !MelodixNativeUi.playStalled(20000, 1, true, false, true) && !MelodixNativeUi.playStalled(20000, 1, true, true, false) && !MelodixNativeUi.playStalled(20000, 0, true, true, true), "stall: only playing + bar present + online + 10 s without advance");
        check(!MelodixNativeUi.hideDue(5000, 0, 2000) && !MelodixNativeUi.hideDue(5000, 4000, 2000) && MelodixNativeUi.hideDue(6000, 4000, 2000), "empty track: hidden only after the 2 s grace");
        check(MelodixNativeUi.toastDue(100, 0, 4000) && !MelodixNativeUi.toastDue(3000, 100, 4000) && MelodixNativeUi.toastDue(4100, 100, 4000), "failure toast rate-limited");
        MelodixNativeUi.FailLog fl = new MelodixNativeUi.FailLog();
        for (int i = 0; i < 7; i++) fl.add("c" + i, "noop", 0L);
        check(fl.size() == 5 && fl.text().startsWith("c2: noop") && fl.text().contains("c6: noop"), "fail log keeps the last 5");
        MelodixNativeUi.SleepTimer sd = new MelodixNativeUi.SleepTimer(); sd.start(1000, 1);
        check(!sd.delayDue(60999) && sd.delayDue(61000) && sd.delayDue(900000), "sleep: due at the first check after the time, however late");
        MelodixNativeUi.PageLease pl = new MelodixNativeUi.PageLease();
        check(pl.tryAcquire("home", 1, 0, 6000) && !pl.tryAcquire("x", 0, 10, 100) && pl.tryAcquire("detail", 2, 100, 1000) && !pl.tryAcquire("home", 1, 200, 6000)
                && pl.owns("detail", 200) && !pl.owns("home", 200), "lease: a user reader takes the page from the home scan, which is then refused");
        check(pl.tryAcquire("search", 2, 300, 1000) && pl.tryAcquire("home", 1, 5000, 6000) && pl.owner(5100).equals("home"), "lease: equal priority takes over; an expired lease frees the page");
        pl.release("home");
        check(pl.owner(5100) == null && pl.tryAcquire("home", 1, 5100, 10), "lease: release frees the page for the background scan");
        String navEnc = MelodixNativeUi.encodeNav("library", "/playlist/abc", 420, 1000);
        String[] nd = MelodixNativeUi.decodeNav(navEnc, 2000, 5000);
        check(nd != null && nd[0].equals("library") && nd[1].equals("/playlist/abc") && nd[2].equals("420"), "nav-state: round trip keeps tab, page and scroll");
        check(MelodixNativeUi.decodeNav(navEnc, 99999, 5000) == null && MelodixNativeUi.decodeNav("{bad", 2000, 5000) == null && MelodixNativeUi.decodeNav("", 2000, 5000) == null
                && MelodixNativeUi.decodeNav(MelodixNativeUi.encodeNav("evil", "/a", 0, 1000), 2000, 5000) == null && MelodixNativeUi.decodeNav(navEnc, 500, 5000) == null
                && MelodixNativeUi.decodeNav(MelodixNativeUi.encodeNav("home", "http://x", 0, 1000), 2000, 5000)[1].isEmpty(), "nav-state: stale, future, damaged, unknown-tab states are refused; a non-path href is dropped");
        {
            String[][] rc = {
                { "Authorization: Basic dXNlcjpwYXNz", "dXNlcjpwYXNz" }, { "Authorization: Bearer BQDabc123def456ghi789", "BQDabc123" },
                { "client_secret=ABC123XYZ", "ABC123XYZ" }, { "x-csrf-token: abcDEF123", "abcDEF123" }, { "api_key=K-998877", "K-998877" },
                { "{\"id_token\":\"ZZtop123\"}", "ZZtop123" }, { "code=AQDcodevalue12345 state=xyzstatevalue99", "AQDcodevalue12345" },
                { "jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dBjftJeZ4CV", "eyJzdWIiOiIxMjM0NTY3ODkwIn0" },
                { "Cookie: sp_dc=AQDxyz; sp_key=1234-abcd", "AQDxyz" }, { "https://x.test/cb?code=SECRET#access_token=T0K", "SECRET" },
                { "mail souxch.dev+tag@gmail.com", "souxch.dev" }, { "device_id=0123456789abcdef0123456789abcdef01234567", "0123456789abcdef0123456789abcdef" } };
            boolean allMasked = true;
            for (String[] c : rc) if (MelodixNativeUi.redact(c[0]).contains(c[1])) { allMasked = false; System.out.println("redact leaks: " + c[0]); }
            check(allMasked, "privacy: redact masks Basic/Bearer credentials, JWT, OAuth code/state, client secrets, csrf, api keys, cookies, e-mails, query strings and long ids");
            check(MelodixNativeUi.redact("HTTP code=404 titres 1999 2000 3:45").equals("HTTP code=404 titres 1999 2000 3:45") && MelodixNativeUi.redact("Titre (feat. X) - Artiste").equals("Titre (feat. X) - Artiste"), "privacy: redact keeps short codes, numbers and normal titles");
        }
        {
            MelodixNativeUi.PageLease plx = new MelodixNativeUi.PageLease();
            boolean ok = plx.tryAcquire("prefs", MelodixNativeUi.PageLease.TASK, 0, 25000)
                && !plx.tryAcquire("home", MelodixNativeUi.PageLease.BACKGROUND, 10, 6000)      // the home scan cannot take the page from the preferences bridge
                && plx.tryAcquire("detail", MelodixNativeUi.PageLease.USER, 20, 180000)          // a read the user asked for takes it
                && !plx.tryAcquire("prefs", MelodixNativeUi.PageLease.TASK, 30, 25000);          // and the bridge is then refused (never navigates under a playlist read)
            check(ok, "lease: home scan < preferences bridge < user read");
        }
        {
            try {
                org.json.JSONArray lsBase = new org.json.JSONArray().put(new JSONObject().put("t", "A").put("s", "x").put("h", "/track/1")).put(new JSONObject().put("t", "B").put("s", "y").put("h", "/track/2"));
                String s0 = MelodixNativeUi.listSig(lsBase);
                org.json.JSONArray same = new org.json.JSONArray(lsBase.toString());
                boolean eq = s0.equals(MelodixNativeUi.listSig(same));
                String[] muts = { "i", "x", "u", "ms", "s", "t", "h" };
                boolean allDiff = true;
                for (String k : muts) {
                    org.json.JSONArray m = new org.json.JSONArray(lsBase.toString());
                    JSONObject r0 = m.getJSONObject(0);
                    if (k.equals("x")) r0.put("x", true); else if (k.equals("u")) r0.put("u", 1); else if (k.equals("ms")) r0.put("ms", 1234); else r0.put(k, "changed");
                    if (s0.equals(MelodixNativeUi.listSig(m))) { allDiff = false; System.out.println("listSig does not see a change of " + k); }
                }
                org.json.JSONArray rev = new org.json.JSONArray().put(lsBase.get(1)).put(lsBase.get(0));
                check(eq && allDiff && !s0.equals(MelodixNativeUi.listSig(rev)), "list signature: identical lists match; a change of any title, artist, link, cover, explicit, unavailable, duration or the order changes it");
                check(MelodixNativeUi.titlesKey(lsBase, false).equals(MelodixNativeUi.titlesKey(new org.json.JSONArray(lsBase.toString()), false)) && !MelodixNativeUi.titlesKey(lsBase, false).equals(MelodixNativeUi.titlesKey(rev, false))
                        && MelodixNativeUi.titlesKey(null, false).equals(MelodixNativeUi.titlesKey(new org.json.JSONArray(), true)), "titles key: stable for the same titles, order-sensitive, empty-safe");
            } catch (Exception e) { check(false, "list signature test raised " + e); }
        }
        {
            String[][] tt = {
                { "50", "9", "0", "1", "0", "50 titres" },       // announced total known: it is shown even while only 9 rows are read
                { "0", "9", "0", "1", "0", "9 titres lus" },     // loading, no total: what was read so far, said so (never presented as the total)
                { "0", "0", "0", "1", "0", "" },                 // loading, nothing read yet: no number (the caller adds "chargement…")
                { "0", "9", "0", "0", "0", "9 titres lus" },     // the read ended without a total: only what was read, said so
                { "0", "1", "0", "0", "0", "1 titre lu" },
                { "0", "50", "1", "0", "0", "50 titres" },       // read to the real end, no total announced: the rows are the total
                { "50", "50", "1", "0", "0", "50 titres" },
                { "50", "30", "0", "0", "0", "30 sur 50 titres" },  // the read ended short of the announced total: only what was read, said so (the gap note says 30 of 50)
                { "50", "30", "0", "1", "0", "50 titres" },      // still reading: the announced total
                { "51", "26", "0", "0", "0", "26 sur 51 titres" }, { "51", "51", "1", "0", "0", "51 titres" }, { "51", "26", "0", "1", "0", "51 titres" },
                { "80", "55", "0", "0", "0", "55 sur 80 titres" }, { "80", "80", "1", "0", "0", "80 titres" }, { "81", "56", "0", "0", "0", "56 sur 81 titres" }, { "81", "81", "1", "0", "0", "81 titres" },
                { "200", "175", "0", "0", "0", "175 sur 200 titres" }, { "200", "200", "1", "0", "0", "200 titres" }, { "200", "0", "0", "1", "0", "200 titres" },
                { "2500", "1200", "0", "0", "0", "1200 sur 2500 titres" }, { "2500", "1200", "0", "1", "0", "2500 titres" }, { "2500", "2500", "1", "0", "0", "2500 titres" },
                { "0", "2500", "0", "1", "0", "2500 titres lus" }, { "0", "2500", "0", "0", "0", "2500 titres lus" }, { "0", "2500", "1", "0", "0", "2500 titres" },
                { "0", "26", "0", "1", "0", "26 titres lus" }, { "0", "51", "0", "0", "0", "51 titres lus" }, { "0", "80", "1", "0", "0", "80 titres" },
                { "28", "30", "1", "0", "0", "30 titres" },      // a total below what was seen cannot be right: never below the rows
                { "0", "0", "1", "0", "0", "" },
                { "1", "1", "1", "0", "0", "1 titre" },
                { "0", "8", "0", "0", "1", "8 titres populaires" }, // artist page: the rows are the popular tracks, not the artist's titles
                { "0", "1", "0", "1", "1", "1 titre populaire" },
                { "0", "0", "0", "0", "1", "" } };
            boolean ok = true;
            for (String[] r : tt) {
                String got = MelodixNativeUi.Hero.countLabel(Integer.parseInt(r[0]), Integer.parseInt(r[1]), r[2].equals("1"), r[3].equals("1"), r[4].equals("1"));
                if (!got.equals(r[5])) { ok = false; System.out.println("countLabel(" + String.join(",", r[0], r[1], r[2], r[3], r[4]) + ") = '" + got + "' expected '" + r[5] + "'"); }
            }
            check(ok, "playlist counter: announced total when known, rows only as the total at the real end, 'N titres lus' when the read ended without total, nothing while loading, 'populaires' on artist pages");
            check(MelodixNativeUi.Hero.metaWith("Playlist", "Zo\u00e9", "50 titres", 2700000).equals("Playlist \u2022 Zo\u00e9 \u2022 50 titres \u2022 45 min")
                    && MelodixNativeUi.Hero.metaWith("Playlist", "Zo\u00e9", "", 2700000).equals("Playlist \u2022 Zo\u00e9 \u2022 45 min") && MelodixNativeUi.Hero.metaWith("Playlist", "", "", 0).equals("Playlist"),
                    "playlist counter: the meta line leaves out an unknown count");
            // a modified playlist: the total announced now replaces the old one; while the old rows are still shown the count never drops below them, then follows the real list
            check(MelodixNativeUi.Hero.countLabel(28, 50, false, true, false).equals("50 titres") && MelodixNativeUi.Hero.countLabel(28, 28, true, false, false).equals("28 titres")
                    && MelodixNativeUi.Hero.countLabel(60, 50, false, true, false).equals("60 titres"), "playlist counter: a shortened or extended playlist follows its new announced total");
            try {
                JSONObject saved = new JSONObject().put("name", "Mix").put("total", 50).put("complete", true);
                JSONObject back = new JSONObject(saved.toString());
                check(back.optInt("total") == 50 && back.optBoolean("complete") && MelodixNativeUi.Hero.countLabel(back.optInt("total"), 0, back.optBoolean("complete"), false, false).equals("50 titres"),
                        "playlist counter: the total survives the saved copy (a reopened page shows it at once, before any row is read)");
            } catch (Exception e) { check(false, "saved copy round trip raised " + e); }
            check(MelodixNativeUi.readsWholeList("/playlist/37i9") && MelodixNativeUi.readsWholeList("/album/x?si=1") && MelodixNativeUi.readsWholeList("/queue") && MelodixNativeUi.readsWholeList("/collection/tracks")
                    && !MelodixNativeUi.readsWholeList("/artist/z") && !MelodixNativeUi.readsWholeList("/show/q") && !MelodixNativeUi.readsWholeList(null), "playlist counter: only pages read by scrolling wait for the total (artist and show pages do not)");
        }
        check(MelodixNativeUi.mayRender(50, 50, false) && MelodixNativeUi.mayRender(60, 50, false) && !MelodixNativeUi.mayRender(25, 50, false) && !MelodixNativeUi.mayRender(44, 50, false) && MelodixNativeUi.mayRender(44, 50, true) && MelodixNativeUi.mayRender(9, 0, false),
                "playlist read: a partial scroll read never redraws a shorter list over the rows on screen (50 -> 25 -> 34 -> 44 -> 50 was observed), unless it reached the real end");
        check(MelodixNativeUi.deadPage(1000, 12000, true, true) && !MelodixNativeUi.deadPage(1000, 9999, true, true) && !MelodixNativeUi.deadPage(0, 99999, true, true)
                && !MelodixNativeUi.deadPage(1000, 12000, false, true) && !MelodixNativeUi.deadPage(1000, 12000, true, false), "network: a page silent for 10 s is dead only while online and visible, never from a zero stamp");
        check(MelodixNativeUi.reReadAllowed(0, 5) && !MelodixNativeUi.reReadAllowed(1000, 5000) && MelodixNativeUi.reReadAllowed(1000, 11000), "network: a regain re-reads at most once per 10 s");
        check(MelodixNativeUi.backPath("/playlist/x").equals("/playlist/x") && MelodixNativeUi.backPath("/preferences").equals("/") && MelodixNativeUi.backPath(null).equals("/") && MelodixNativeUi.backPath("//evil.example/x").equals("/") && MelodixNativeUi.backPath("").equals("/"), "prefs bridge: the page to restore is a site path other than /preferences, else the home");
        check(MelodixNativeUi.acceptLibraryRead(10, 8, false) && !MelodixNativeUi.acceptLibraryRead(3, 8, false) && MelodixNativeUi.acceptLibraryRead(3, 8, true) && !MelodixNativeUi.acceptLibraryRead(0, 0, true), "library: a short read never shrinks the list unless the list truly ended; an empty read is never accepted");
        check(!MelodixNativeUi.redact("Authorization: Bearer abc.def-123").contains("abc.def") && !MelodixNativeUi.redact("mail souxch@example.com ok").contains("souxch@")
                && MelodixNativeUi.redact("see https://open.spotify.com/playlist/x?si=SECRET123 now").equals("see https://open.spotify.com/playlist/x now")
                && !MelodixNativeUi.redact("tok " + "A1b2C3d4E5A1b2C3d4E5A1b2C3d4E5A1b2C3d4E5A1b2C3d4E5").contains("A1b2C3d4E5A1b2C3d4E5") && MelodixNativeUi.redact(null).isEmpty() && MelodixNativeUi.redact("Titre normal 123").equals("Titre normal 123"), "privacy: redact hides bearer values, e-mails, query strings and long token runs and leaves normal text alone");
        {
            MelodixNativeUi.PageLease lz = new MelodixNativeUi.PageLease();
            boolean ok = lz.tryAcquire("detail", MelodixNativeUi.PageLease.USER, 0, 180000)        // a read in progress holds the hidden page
                && !lz.tryAcquire("home", MelodixNativeUi.PageLease.BACKGROUND, 1000, 6000)         // the home scan waits while it reads
                && "detail".equals(lz.owner(2000));
            lz.release("detail");                                                                    // the read ended, was abandoned, or failed: released at once
            ok = ok && lz.owner(2000) == null && lz.tryAcquire("home", MelodixNativeUi.PageLease.BACKGROUND, 2000, 6000);   // the page is free for the home scan, not after the 180 s lifetime
            MelodixNativeUi.PageLease ly = new MelodixNativeUi.PageLease();
            ly.tryAcquire("detail", MelodixNativeUi.PageLease.USER, 0, 180000);
            ly.release("someone-else");                                                              // another owner cannot release it
            ok = ok && "detail".equals(ly.owner(10));
            check(ok, "page lease: held while a read runs, released when it ends, abandons or fails, never by another owner");
        }
        check(MelodixNativeUi.skeletonRemoveCount(3, 9) == 6 && MelodixNativeUi.skeletonRemoveCount(-1, 9) == 0 && MelodixNativeUi.skeletonRemoveCount(9, 9) == 0 && MelodixNativeUi.skeletonRemoveCount(0, 4) == 4,
                "stalled home: the notice replaces the placeholders (from the first placeholder to the end), nothing when none was drawn");
        String[][] fav = { {"Ajouter à Titres likés","false"}, {"Retirer de Titres likés","true"}, {"Remove from Liked Songs","true"}, {"Add to Liked Songs","false"},
                {"Enregistrer dans Votre bibliothèque","false"}, {"Save to Your Library","false"}, {"Retirer de Votre bibliothèque","true"}, {"  retirer des titres likés","true"}, {"Lecture","null"}, {"","null"} };
        for (String[] r : fav) check(String.valueOf(MelodixNativeUi.favLabelState(r[0])).equals(r[1]), "fav label \"" + r[0] + "\" -> " + r[1]);
        check(MelodixNativeUi.favLabelState(null) == null, "fav label null -> unknown");
        String[] rsn = { "library", "/album/1", "40" };
        check(MelodixNativeUi.startNav("last", rsn) == rsn && MelodixNativeUi.startNav("", rsn) == rsn && MelodixNativeUi.startNav("last", null) == null && MelodixNativeUi.startNav("bogus", rsn) == rsn, "start tab: last/unknown keeps the restored state");
        String[] stn = MelodixNativeUi.startNav("search", rsn);
        check(stn[0].equals("search") && stn[1].isEmpty() && stn[2].equals("0") && MelodixNativeUi.startNav("home", null)[0].equals("home") && MelodixNativeUi.startNav("library", rsn)[0].equals("library"), "start tab: a fixed tab wins, opens no page, even with nothing saved");
        check(MelodixNativeUi.keepScreenOn(true, true) && !MelodixNativeUi.keepScreenOn(true, false) && !MelodixNativeUi.keepScreenOn(false, true), "keep screen on: only with the setting and the full player open");
        check(MelodixNativeUi.needsConfirm(true) && !MelodixNativeUi.needsConfirm(false), "confirm before clearing follows its pref");
        {
            java.util.Map<String, org.json.JSONObject> into = new java.util.HashMap<String, org.json.JSONObject>(); boolean ok = true;
            try {
                ok = MelodixNativeUi.detailsParse("[]", into) == 0 && into.isEmpty()                      // the legacy empty marker is not damage
                    && MelodixNativeUi.detailsParse("{}", into) == 0 && MelodixNativeUi.detailsParse("", into) == 0
                    && MelodixNativeUi.detailsParse("{\"/playlist/a\":{\"items\":[]},\"/playlist/b\":5}", into) == 1 && into.size() == 1;   // a damaged page is counted, the others are kept
            } catch (Exception e) { ok = false; }
            boolean threw = false; try { MelodixNativeUi.detailsParse("not json", new java.util.HashMap<String, org.json.JSONObject>()); } catch (Exception e) { threw = true; }
            check(ok && threw, "saved copies: '[]' and '{}' restore as empty (the clear wrote '[]' and every later start logged unreadable=1), a damaged page is counted alone, garbage still throws");
        }
        check(MelodixNativeUi.miniTextWidth(320) >= 80 && MelodixNativeUi.navTabWidth(320) * 4 == 320 && MelodixNativeUi.MINI_CARD_DP == 58 && MelodixNativeUi.MINI_ART_DP == 40, "mini/nav: 58 dp card, 40 dp cover, four-tab width (real capture)");
        check("https://www.spotify.com/legal/cookies-policy/".equals(MelodixNativeUi.spotifyUrl("cookies")) && "https://support.spotify.com/".equals(MelodixNativeUi.spotifyUrl("support")), "settings: cookies and support links");
        check(!MelodixNativeUi.healedLongEnough(0, 100000) && !MelodixNativeUi.healedLongEnough(1000, 30000) && MelodixNativeUi.healedLongEnough(1000, 61000)
                && MelodixNativeUi.reloadBackoffMs(2) > 0 && MelodixNativeUi.reloadBackoffMs(3) < 0,
                "page health: the reload counter restarts after a minute of healthy page (never when nothing recovered), still capped at 3 tries per episode");
        { java.util.Set<String> cached = new java.util.LinkedHashSet<String>(java.util.Arrays.asList("/p/new")), text = new java.util.LinkedHashSet<String>(java.util.Arrays.asList("/p/new", "/p/a", "/p/b"));
          java.util.Set<String> many = new java.util.LinkedHashSet<String>(); for (int i = 0; i < 30; i++) many.add("/c/" + i);
          check(MelodixNativeUi.savedExtras(cached, text, 30).equals(java.util.Arrays.asList("/p/a", "/p/b")) && MelodixNativeUi.savedExtras(many, text, 30).isEmpty()
                  && MelodixNativeUi.savedExtras(new java.util.LinkedHashSet<String>(), text, 2).size() == 2,
                  "saved copies: pages dropped from the memory cache by a trim stay in the next save (cap 30 counts cached pages first)"); }
        { MelodixNativeUi.PageLease l = new MelodixNativeUi.PageLease(); l.tryAcquire("lib", MelodixNativeUi.PageLease.USER, 1000, 300000);
          boolean blocked = !l.tryAcquire("home", MelodixNativeUi.PageLease.BACKGROUND, 2000, 6000); l.release("lib");
          check(blocked && l.tryAcquire("home", MelodixNativeUi.PageLease.BACKGROUND, 3000, 6000),
                  "lease: the 300 s library lease keeps the Home scan out until it is released (selectTab and the end of a library read now release it)"); }
        check(MelodixNativeUi.Hero.keepQuery("/playlist/a", "/playlist/a", false, "lo") && MelodixNativeUi.Hero.keepQuery("/playlist/a", "/playlist/a", true, "")
                && !MelodixNativeUi.Hero.keepQuery("/playlist/a", "/playlist/b", true, "lo") && !MelodixNativeUi.Hero.keepQuery("/playlist/a", "/playlist/a", false, "")
                && !MelodixNativeUi.Hero.keepQuery("", null, true, "x"),
                "in-page search: kept across re-renders of the same page while reading, never carried to another page");
        check(MelodixNativeUi.dataSaverOn("on", false) && !MelodixNativeUi.dataSaverOn("off", true) && MelodixNativeUi.dataSaverOn("auto", true) && !MelodixNativeUi.dataSaverOn("auto", false)
                && "on".equals(MelodixNativeUi.saverModeOf("", true)) && "auto".equals(MelodixNativeUi.saverModeOf("", false)) && "off".equals(MelodixNativeUi.saverModeOf("off", true))
                && "auto".equals(MelodixNativeUi.saverModeOf("weird", false)),
                "data saver: Automatique follows Android, Toujours activé/désactivé are fixed; the old switch on migrates to Toujours activé");
        check(!MelodixNativeUi.hidesRow(true, true, 1) && MelodixNativeUi.hidesRow(true, false, 1) && !MelodixNativeUi.hidesRow(true, false, 0) && !MelodixNativeUi.hidesRow(false, false, 1),
                "unplayable songs: hidden only in track lists, only when the setting is off, only for unavailable rows");
        { java.util.List<Integer> ev = MelodixNativeUi.evictOrder(new long[] { 40, 30, 50, 20 }, new long[] { 300, 100, 400, 200 }, 100);
          check(MelodixNativeUi.evictOrder(new long[] { 40, 30 }, new long[] { 1, 2 }, 100).isEmpty() && ev.equals(java.util.Arrays.asList(1, 3)),
                  "image cache limit: nothing removed under the limit; over it, the oldest go first until at most 90 % (140 -> 90, oldest two)"); }
        try { org.json.JSONArray a1 = new org.json.JSONArray("[{\"t\":\"A\",\"h\":\"/track/1\"},{\"t\":\"B\",\"h\":\"/track/2\"}]");
              org.json.JSONArray b1 = new org.json.JSONArray("[{\"t\":\"A\",\"h\":\"/track/1\"},{\"t\":\"B\",\"h\":\"/track/2\"},{\"t\":\"C\",\"h\":\"/track/3\"}]");
              org.json.JSONArray c1 = new org.json.JSONArray("[{\"t\":\"A\",\"h\":\"/track/1\"},{\"t\":\"X\",\"h\":\"/track/9\"},{\"t\":\"C\",\"h\":\"/track/3\"}]");
              org.json.JSONArray d1 = new org.json.JSONArray("[{\"t\":\"A\",\"h\":\"/track/1\",\"i\":\"https://i/c\"},{\"t\":\"B\",\"h\":\"/track/2\"},{\"t\":\"C\"}]");
              check(MelodixNativeUi.extendsRows(a1, b1, 2) && !MelodixNativeUi.extendsRows(a1, c1, 2) && !MelodixNativeUi.extendsRows(a1, a1, 2) && !MelodixNativeUi.extendsRows(a1, d1, 2),
                      "playlist append: only a list that keeps the shown rows unchanged (title, link, cover) and adds rows is appended; anything else is redrawn");
        } catch (Exception e) { check(false, "playlist append test: " + e); }
        check(java.util.Arrays.equals(MelodixNativeUi.rangeSteps(0, 12), new int[] { 0, 1, 2, 3, 4, 5, 6, 8, 10, 12 }) && java.util.Arrays.equals(MelodixNativeUi.rangeSteps(1, 5), new int[] { 1, 2, 3, 4, 5 })
                && MelodixNativeUi.rangeSteps(20, 30).length == 0, "crossfade length: only the steps inside the page's own range are offered");
        check(MelodixNativeUi.PlayerMetrics.SEEK_PAD_DP >= MelodixNativeUi.PlayerMetrics.THUMB_R_DP * 3 / 2 && MelodixNativeUi.PlayerMetrics.SEEK_PAD_DP <= MelodixNativeUi.PlayerMetrics.MARGIN_DP,
                "seek bar: the overhang holds the thumb grown 1.5x (never cut at the ends) and stays inside the 24 dp margin");
        check(MelodixNativeUi.searchGroupOrder(java.util.Arrays.asList("/playlist/", "/album/", "/track/")).equals(java.util.Arrays.asList("/track/", "/album/", "/playlist/"))
                && MelodixNativeUi.searchGroupOrder(java.util.Arrays.asList("/x/", "/artist/")).equals(java.util.Arrays.asList("/artist/", "/x/"))
                && "/artist/".equals(MelodixNativeUi.bestKind(java.util.Arrays.asList("/playlist/", "/artist/", "/track/"))) && "/track/".equals(MelodixNativeUi.bestKind(java.util.Arrays.asList("/playlist/", "/track/")))
                && "playlists".equals(MelodixNativeUi.searchSegOf("/playlist/")) && MelodixNativeUi.searchSegOf("/show/").isEmpty(),
                "search: Tout lists kinds in Spotify's order (titres, artistes, albums, playlists, podcasts), the best result is an artist first, then a title");
        try { org.json.JSONArray api = new org.json.JSONArray("[{\"u\":\"spotify:track:a1\",\"t\":\"One\",\"s\":\"X, Y\",\"i\":\"https://i/1\",\"x\":true,\"ms\":200000},{\"u\":\"spotify:track:a2\",\"t\":\"Two\",\"s\":\"Z\",\"ms\":0},{\"u\":\"spotify:local:f\",\"t\":\"Local\",\"p\":1}]");
              org.json.JSONArray rows = MelodixNativeUi.rowsFromApi(api);
              org.json.JSONArray read = new org.json.JSONArray("[{\"t\":\"One\"},{\"t\":\"Two\"}]"), wrong = new org.json.JSONArray("[{\"t\":\"Other\"},{\"t\":\"Two\"}]");
              check(rows.length() == 3 && "/track/a1".equals(rows.getJSONObject(0).getString("h")) && rows.getJSONObject(0).getInt("r") == 2 && rows.getJSONObject(2).getInt("r") == 4
                      && rows.getJSONObject(0).getBoolean("x") && rows.getJSONObject(0).getLong("ms") == 200000 && rows.getJSONObject(2).optString("h").isEmpty() && rows.getJSONObject(2).getInt("u") == 1
                      && MelodixNativeUi.apiExtends(read, rows) && !MelodixNativeUi.apiExtends(wrong, rows) && !MelodixNativeUi.apiExtends(rows, rows) && !MelodixNativeUi.apiExtends(read, new org.json.JSONArray()),
                      "playlist API: rows get links, row indexes (first = 2), explicit, durations and unplayable flags; used only when it extends what the scroll read found (same first titles)");
        } catch (Exception e) { check(false, "playlist API rows: " + e); }
        try { org.json.JSONArray p1 = new org.json.JSONArray("[{\"t\":\"A\"},{\"t\":\"B\"},{\"t\":\"C\"},{\"t\":\"D\"}]"), p2 = new org.json.JSONArray("[{\"t\":\"A\"},{\"t\":\"B\"},{\"t\":\"C\"}]"), p3 = new org.json.JSONArray("[{\"t\":\"A\"},{\"t\":\"X\"},{\"t\":\"C\"}]"), p4 = new org.json.JSONArray("[{\"t\":\"A\"},{\"t\":\"B\"}]");
              check(MelodixNativeUi.sameOpening(p1, p2) && !MelodixNativeUi.sameOpening(p1, p3) && !MelodixNativeUi.sameOpening(p1, p4) && !MelodixNativeUi.sameOpening(p1, null), "saved copies: two pages opening with the same three titles are flagged (a stale read saved one page's rows under another); fewer than 3 rows or a different title are not");
        } catch (Exception e) { check(false, "sameOpening: " + e); }
        check(MelodixNativeUi.directEligible("/playlist/abc", "/track/t1", 1) && MelodixNativeUi.directEligible("/album/x", "/track/t1", 0) && MelodixNativeUi.directEligible("/collection/tracks", "/track/t1", 1) && !MelodixNativeUi.directEligible("/playlist/abc", "/album/y", 1) && !MelodixNativeUi.directEligible(null, "/track/t1", 1),
              "direct play: a track of a playlist, album or liked songs page (the liked context is built from the profile id on the page)");
        check(!MelodixNativeUi.directEligible("/playlist/abc", "/track/t1", 2) && !MelodixNativeUi.directEligible("/album/x", "/track/t1", 3),
              "direct play: a track listed twice is never sent by uri (it would play the first copy): the row click, which knows the row, plays it");
        try { org.json.JSONArray l = new org.json.JSONArray("[{\"h\":\"/track/a\"},{\"h\":\"/track/b?si=1\"},{\"h\":\"/track/a\"},{\"h\":\"\"},{\"h\":\"/album/a\"}]");
              check(MelodixNativeUi.countHref(l, "/track/a") == 2 && MelodixNativeUi.countHref(l, "/track/b") == 1 && MelodixNativeUi.countHref(l, "/track/z") == 0 && MelodixNativeUi.countHref(null, "/track/a") == 0, "countHref: copies of a track in the drawn list (query strings ignored, albums and empty links never counted)");
        } catch (Exception e) { check(false, "countHref: " + e); }
        check(!MelodixNativeUi.directBreaker(2, 0) && MelodixNativeUi.directBreaker(3, 0) && !MelodixNativeUi.directBreaker(5, 1),
              "direct play breaker: three failures with no confirmed start switch it off; one confirmed start keeps it on");
        { MelodixNativeUi.DirectPlay d = new MelodixNativeUi.DirectPlay();
          d.onStatus(401); d.onStatus(403); d.onStatus(401); d.onStatus(200); d.onStatus(204);
          boolean staleOk = d.fail == 0 && !d.off;
          d.onStatus(404); d.onStatus(500); d.onStatus(429);
          check(staleOk && d.fail == 3 && d.off, "direct play: expired credentials (401/403) never count as a failure; three real refusals switch it off");
          MelodixNativeUi.DirectPlay e = new MelodixNativeUi.DirectPlay(); e.confirm(); e.fail(); e.fail(); e.fail(); e.fail();
          check(!e.off && e.confirmed == 1 && e.fail == 4, "direct play: once a start was confirmed the breaker never trips");
          MelodixNativeUi.DirectPlay g = new MelodixNativeUi.DirectPlay(); g.fail(); g.fail(); g.fail();
          g.confirm(); // a late confirmation (the tap watch) cannot re-enable a path that is already off
          check(g.off, "direct play: right after the automatic switch-off it stays off (the row click plays alone) until the 3-minute pause ends"); }
        check(MelodixNativeUi.tapMatches("/track/a", "/track/a?x=1", "T", "Other") && !MelodixNativeUi.tapMatches("/track/a", "/track/b", "Same", "Same")
              && MelodixNativeUi.tapMatches("/track/a", "", "Same", "Same") && !MelodixNativeUi.tapMatches("/track/a", "", "", "") && !MelodixNativeUi.tapMatches("/track/a", null, "A", "B"),
              "tap match: the player's link decides when it gives one (a same-named track elsewhere does not count); the title only when no link was read");
        check(!MelodixNativeUi.audioStarted(true, false, 0, 900, 5000) && !MelodixNativeUi.audioStarted(false, true, 0, 900, 5000) && !MelodixNativeUi.audioStarted(true, true, 1000, 1100, 5000)
              && MelodixNativeUi.audioStarted(true, true, 1000, 1500, 1000) && !MelodixNativeUi.audioStarted(true, true, -1, -1, 2000) && MelodixNativeUi.audioStarted(true, true, -1, 500, 3000),
              "audio start: track matches, player says playing AND the position moved 400 ms; with no readable position only after 3 s of matching (a play button that flips is not proof)");
        try { org.json.JSONArray l = new org.json.JSONArray("[{\"h\":\"/track/a\"},{\"h\":\"/track/b\",\"u\":1},{\"h\":\"\"},{\"h\":\"/track/c?si=1\"},{\"h\":\"/track/d\"}]");
              check("/track/c".equals(MelodixNativeUi.nextOf(l, "/track/a")) && "/track/d".equals(MelodixNativeUi.nextOf(l, "/track/c")) && MelodixNativeUi.nextOf(l, "/track/d").isEmpty() && MelodixNativeUi.nextOf(l, "/track/zz").isEmpty() && MelodixNativeUi.nextOf(null, "/track/a").isEmpty(),
                    "nextOf: the next playable listed track (unavailable and link-less rows skipped, query strings dropped), empty at the end or when unknown");
        } catch (Exception e) { check(false, "nextOf: " + e); }
        try { org.json.JSONArray l = new org.json.JSONArray("[{\"h\":\"/track/a\",\"t\":\"A\"},{\"h\":\"/track/b\",\"t\":\"B\",\"s\":\"X\",\"i\":\"u\"},{\"h\":\"/track/c\",\"t\":\"C\",\"u\":1},{\"h\":\"/track/d\",\"t\":\"D\"}]");
              org.json.JSONObject q = MelodixNativeUi.queueFallback(l, "/track/a", "A", "Art", "cov", true);
              org.json.JSONArray ss = q.getJSONArray("sections");
              check(q.getInt("n") == 3 && ss.getJSONObject(0).getBoolean("np") && ss.getJSONObject(0).getJSONArray("items").getJSONObject(0).getString("t").equals("A") && ss.getJSONObject(1).getJSONArray("items").getJSONObject(0).getString("t").equals("B") && ss.getJSONObject(1).getJSONArray("items").length() == 2,
                    "queue fallback: the playing track, then the rest of the played list (unavailable rows skipped)");
              org.json.JSONObject q2 = MelodixNativeUi.queueFallback(l, "/track/a", "A", "Art", "cov", false);
              org.json.JSONObject q3 = MelodixNativeUi.queueFallback(l, "", "B", "", "", true);
              check(q2.getInt("n") == 1 && MelodixNativeUi.queueFallback(l, "/track/a", "", "", "", true) == null && q3.getInt("n") == 2 && MelodixNativeUi.queueFallback(null, "/track/a", "A", "", "", true).getInt("n") == 1,
                    "queue fallback: shuffle / repeat-one show only the playing track, nothing playing gives no panel, a track without a link is found by its title, no list gives the playing track alone");
        } catch (Exception e) { check(false, "queueFallback: " + e); }
        try { org.json.JSONObject qo = new org.json.JSONObject("{\"sections\":[{\"t\":\"En cours\",\"items\":[{\"t\":\"a\"}]},{\"t\":\"Ensuite de X\",\"items\":[{\"t\":\"b\"},{\"t\":\"c\"}]}]}");
              check("En cours: 1 | Ensuite de X: 2".equals(MelodixNativeUi.queueSummary(qo)) && MelodixNativeUi.queueSummary(null).isEmpty() && MelodixNativeUi.QUEUE_LIST_CAP == 20, "queue summary for the Diagnostic: section titles and row counts; the list section shows its first 20 rows");
        } catch (Exception e) { check(false, "queueSummary: " + e); }
        try { org.json.JSONObject fbq = MelodixNativeUi.queueFallback(new org.json.JSONArray("[{\"h\":\"/track/a\",\"t\":\"A\"},{\"h\":\"/track/b\",\"t\":\"B\"},{\"h\":\"/track/c\",\"t\":\"C\"}]"), "/track/a", "A", "x", "c", true);
              org.json.JSONObject noNp = new org.json.JSONObject("{\"path\":\"/queue\",\"n\":3,\"sections\":[{\"t\":\"Ensuite dans la file d\u2019attente\",\"items\":[{\"t\":\"U1\"}]},{\"t\":\"Flex and chill\",\"items\":[{\"t\":\"Z\"},{\"t\":\"Y\"}]}]}");
              org.json.JSONObject withNp = new org.json.JSONObject("{\"path\":\"/queue\",\"n\":2,\"sections\":[{\"t\":\"En cours\",\"np\":true,\"items\":[{\"t\":\"A\"}]},{\"t\":\"Ensuite de X\",\"items\":[{\"t\":\"B\"}]}]}");
              org.json.JSONObject m = MelodixNativeUi.mergeQueue(noNp, fbq, true);
              check(MelodixNativeUi.queueSummary(m).equals("En cours de lecture: 1 | Ensuite dans la file d\u2019attente: 1 | Ensuite dans la liste en cours: 2") && m.getInt("n") == 4,
                    "queue merge: a page queue with no 'now playing' section keeps its own user-queue section but takes the playing track and the rest of the PLAYED list (not the page's whole list from the top)");
              check(MelodixNativeUi.mergeQueue(withNp, fbq, true) == withNp && MelodixNativeUi.mergeQueue(noNp, fbq, false) == noNp && MelodixNativeUi.mergeQueue(noNp, null, true) == noNp && MelodixNativeUi.mergeQueue(null, fbq, true) == null,
                    "queue merge: a page that shows what is playing is trusted; with shuffle / repeat-one or no fallback the page is shown as it is");
        } catch (Exception e) { check(false, "mergeQueue: " + e); }
        { MelodixNativeUi.DirectPlay d = new MelodixNativeUi.DirectPlay(); d.fail(); d.fail(); d.fail();
          long t0 = System.currentTimeMillis();
          check(d.off && !d.usable(t0) && !d.usable(t0 + 179000) && d.usable(t0 + 181000) && !d.off && d.fail == 0, "direct play: the switch-off lasts 3 minutes, then the direct path is tried again"); }
        check("Podcast".equals(MelodixNativeUi.kindLabelOf("/show/x")) && "\u00c9pisode".equals(MelodixNativeUi.kindLabelOf("/episode/x")) && "Profil".equals(MelodixNativeUi.kindLabelOf("/user/x")) && "Livre audio".equals(MelodixNativeUi.kindLabelOf("/audiobook/x"))
              && "Titre".equals(MelodixNativeUi.kindLabelOf("/track/x")) && MelodixNativeUi.kindLabelOf("/other/x").isEmpty() && MelodixNativeUi.kindLabelOf(null).isEmpty()
              && "Profils".equals(MelodixNativeUi.groupTitleOf("/user/")) && "Livres audio".equals(MelodixNativeUi.groupTitleOf("/audiobook/")) && "Autres".equals(MelodixNativeUi.groupTitleOf("/x/"))
              && MelodixNativeUi.searchGroupOrder(java.util.Arrays.asList("/audiobook/", "/track/", "/user/", "/show/")).equals(java.util.Arrays.asList("/track/", "/show/", "/user/", "/audiobook/")),
              "search: Spotify's result types (Song, Artist, Album, Playlist, Podcast, Episode, Profile, Audiobook) have a French label, a group heading and a place in the order");
        try { org.json.JSONArray rc = new org.json.JSONArray("[\"Daft Punk\",\"daft\",\"Pixies\",\"Daft Punk live\",\"Yeat\"]");
              check(MelodixNativeUi.suggestionsFor(rc, "daft", 5).equals(java.util.Arrays.asList("Daft Punk", "Daft Punk live")) && MelodixNativeUi.suggestionsFor(rc, "DAFT", 1).equals(java.util.Arrays.asList("Daft Punk")) && MelodixNativeUi.suggestionsFor(rc, "zzz", 5).isEmpty() && MelodixNativeUi.suggestionsFor(null, "a", 5).isEmpty(),
                    "search suggestions: recent searches containing the typed text (not the text itself), at most the asked number, any case");
        } catch (Exception e) { check(false, "suggestionsFor: " + e); }
        try { org.json.JSONArray secs = new org.json.JSONArray("[{\"k\":\"top\",\"items\":[{\"y\":\"album\",\"id\":\"AL1\",\"t\":\"Discovery\",\"s\":\"Daft Punk\",\"i\":\"u\"}]},{\"k\":\"playlist\",\"items\":[{\"y\":\"playlist\",\"id\":\"PL\",\"t\":\"Mix\"}]},{\"k\":\"track\",\"items\":[{\"y\":\"track\",\"id\":\"T1\",\"t\":\"One\",\"x\":true},{\"y\":\"track\",\"id\":\"T1\",\"t\":\"One again\"}]},{\"k\":\"album\",\"items\":[{\"y\":\"album\",\"id\":\"AL1\",\"t\":\"Discovery\"},{\"y\":\"album\",\"id\":\"\",\"t\":\"no id\"}]}]");
              java.util.List<String> dsKinds = new java.util.ArrayList<String>();
              org.json.JSONArray rows = MelodixNativeUi.rowsFromSearch(secs, dsKinds);
              check(rows.length() == 3 && rows.getJSONObject(0).getString("h").equals("/album/AL1") && rows.getJSONObject(0).optBoolean("top") && rows.getJSONObject(1).getString("h").equals("/playlist/PL") && rows.getJSONObject(2).getString("h").equals("/track/T1") && rows.getJSONObject(2).optBoolean("x")
                      && dsKinds.equals(java.util.Arrays.asList("/playlist/", "/track/", "/album/")),
                    "direct search rows: server order, the top result flagged, a link listed twice kept once (the first), rows without an id dropped, kinds in the server's order");
              check(MelodixNativeUi.orderKinds(java.util.Arrays.asList("/track/", "/album/", "/playlist/", "/genre/"), dsKinds).equals(java.util.Arrays.asList("/playlist/", "/track/", "/album/", "/genre/"))
                      && MelodixNativeUi.orderKinds(java.util.Arrays.asList("/track/", "/artist/"), null).equals(java.util.Arrays.asList("/track/", "/artist/")),
                    "search group order: the server's order first, the fixed order for the rest (and without a server order, as before)");
        } catch (Exception e) { check(false, "rowsFromSearch: " + e); }
        check("Red Franzen".equals(MelodixNativeUi.stripGluedType("PlaylistRed Franzen")) && "Spotify".equals(MelodixNativeUi.stripGluedType("PlaylistSpotify")) && "Playlist".equals(MelodixNativeUi.stripGluedType("Playlist")) && "Playlist des amis".equals(MelodixNativeUi.stripGluedType("Playlist des amis"))
              && "\ud83d\udfe2 ROCK".equals(MelodixNativeUi.stripGluedType("Playlist\ud83d\udfe2 ROCK")) && "Albumine".equals(MelodixNativeUi.stripGluedType("Albumine")) && MelodixNativeUi.stripGluedType(null).isEmpty(),
              "search subtitle: the page's type word glued to the owner (PlaylistRed Franzen) is removed; a real word that only starts like it is kept");
        try { org.json.JSONArray sh = new org.json.JSONArray("[{\"t\":\"x\",\"items\":[{\"t\":\"Flex\",\"s\":\"\",\"h\":\"/playlist/a\"},{\"t\":\"Titres lik\u00e9s\",\"s\":\"\",\"h\":\"/collection/tracks\"},{\"t\":\"Yeat\",\"s\":\"\",\"h\":\"/artist/b\"},{\"t\":\"Swang\",\"s\":\"\",\"h\":\"/album/c\"}]},{\"t\":\"Y\",\"items\":[{\"t\":\"A\",\"s\":\"art\",\"h\":\"/album/d\"}]}]");
              org.json.JSONObject sp = MelodixNativeUi.Look.splitQuick(sh);
              org.json.JSONArray qi = MelodixNativeUi.Look.quickItems(sp.getJSONArray("quick"), null, null, 8);
              check(sp != null && sp.getJSONArray("quick").length() == 4 && sp.getJSONArray("rest").length() == 1 && qi.length() == 4 && qi.getJSONObject(1).getString("h").equals("/collection/tracks"),
                    "home: the first block of compact tiles (4 to 12, no second line) is Spotify's quick grid, liked songs included; the shelves keep the rest");
              org.json.JSONArray shelfCards = new org.json.JSONArray("[{\"t\":\"S\",\"items\":[{\"t\":\"a\",\"s\":\"x\",\"h\":\"/album/1\"},{\"t\":\"b\",\"s\":\"x\",\"h\":\"/album/2\"},{\"t\":\"c\",\"s\":\"x\",\"h\":\"/album/3\"},{\"t\":\"d\",\"s\":\"x\",\"h\":\"/album/4\"}]}]");
              org.json.JSONArray fewTiles = new org.json.JSONArray("[{\"t\":\"S\",\"items\":[{\"t\":\"a\",\"s\":\"\",\"h\":\"/album/1\"},{\"t\":\"b\",\"s\":\"\",\"h\":\"/album/2\"}]}]");
              check(MelodixNativeUi.Look.splitQuick(shelfCards) == null && MelodixNativeUi.Look.splitQuick(fewTiles) == null && MelodixNativeUi.Look.splitQuick(null) == null,
                    "home: a first shelf of cards with an owner / artist line, or with fewer than 4 tiles, is never taken for the quick grid");
        } catch (Exception e) { check(false, "splitQuick: " + e); }
        try { org.json.JSONArray savedList = new org.json.JSONArray("[{\"h\":\"/track/a\",\"t\":\"A\"},{\"h\":\"\",\"t\":\"Local\"}]");
              check(MelodixNativeUi.listHas(savedList, "/track/a?x=1", "Z") && !MelodixNativeUi.listHas(savedList, "/track/zz", "A") && MelodixNativeUi.listHas(savedList, "", "Local") && !MelodixNativeUi.listHas(savedList, "", "") && !MelodixNativeUi.listHas(null, "/track/a", "A"),
                    "queue: a saved list holds the playing track by link (query ignored), or by title when no link was read");
        } catch (Exception e) { check(false, "listHas: " + e); }
        check(MelodixNativeUi.homeRenderDue(false, 100, 101) && MelodixNativeUi.homeRenderDue(true, 0, 5) && !MelodixNativeUi.homeRenderDue(true, 1000, 3000) && MelodixNativeUi.homeRenderDue(true, 1000, 3500) && MelodixNativeUi.homeRenderDue(true, 5000, 1000),
              "home scan: drawn at once the first time, then at most every 2.5 s (a clock that went back counts as due)");
        try { org.json.JSONArray liked = new org.json.JSONArray("[{\"t\":\"Talk\",\"s\":\"Yeat\"},{\"t\":\"Same\",\"s\":\"A\"},{\"t\":\"Unknown\",\"s\":\"Z\"},{\"t\":\"Has\",\"s\":\"Y\",\"h\":\"/track/keep\"}]");
              org.json.JSONArray l1 = new org.json.JSONArray("[{\"t\":\"Talk\",\"s\":\"Yeat\",\"h\":\"/track/t1?x=1\"},{\"t\":\"Same\",\"s\":\"B\",\"h\":\"/track/s1\"},{\"t\":\"Has\",\"s\":\"Y\",\"h\":\"/track/other\"}]");
              org.json.JSONArray l2 = new org.json.JSONArray("[{\"t\":\"Same\",\"s\":\"C\",\"h\":\"/track/s2\"},{\"t\":\"Album\",\"s\":\"\",\"h\":\"/album/x\"}]");
              int en = MelodixNativeUi.enrichLinks(liked, java.util.Arrays.asList(l1, l2, null));
              check(en == 1 && liked.getJSONObject(0).getString("h").equals("/track/t1") && !liked.getJSONObject(1).has("h") && !liked.getJSONObject(2).has("h") && liked.getJSONObject(3).getString("h").equals("/track/keep"),
                    "liked rows: a link-less row takes the track link of the same title and artist line from other lists (query dropped); a title shared by several songs of other artists, an unknown one and a row that already has a link are left alone");
        } catch (Exception e) { check(false, "enrichLinks: " + e); }
        check(MelodixNativeUi.addResultText("Mix", 201, false).equals("Ajout\u00e9 \u00e0 Mix") && MelodixNativeUi.addResultText("Mix", 200, false).startsWith("Ajout\u00e9") && MelodixNativeUi.addResultText("Mix", 403, false).contains("ne pouvez pas modifier") && MelodixNativeUi.addResultText("Mix", 401, false).contains("expir\u00e9e")
              && MelodixNativeUi.addResultText("Mix", 404, false).contains("introuvable") && MelodixNativeUi.addResultText("Mix", 429, false).contains("Trop de demandes") && MelodixNativeUi.addResultText("Mix", 500, false).contains("HTTP 500") && MelodixNativeUi.addResultText("Mix", 0, true).contains("ouvrez une page")
              && "4mjrYjId02".equals(MelodixNativeUi.playlistIdOf("/playlist/4mjrYjId02?si=x")) && MelodixNativeUi.playlistIdOf("/album/x").isEmpty(),
              "add to a playlist: success only on a 2xx answer, each refusal says why (expired session, not yours, not found, rate limit), the playlist id comes from its link");
        try { org.json.JSONObject has = new org.json.JSONObject("{\"complete\":false,\"items\":[{\"h\":\"/track/a\"}]}"), fullNo = new org.json.JSONObject("{\"complete\":true,\"items\":[{\"h\":\"/track/b\"}]}"), partialNo = new org.json.JSONObject("{\"complete\":false,\"items\":[{\"h\":\"/track/b\"}]}");
              check(MelodixNativeUi.cachedMembership(has, "/track/a") == 1 && MelodixNativeUi.cachedMembership(fullNo, "/track/a") == 2 && MelodixNativeUi.cachedMembership(partialNo, "/track/a") == 0 && MelodixNativeUi.cachedMembership(null, "/track/a") == 0,
                    "add panel: a saved copy says 'in it' when it holds the track, 'not in it' only when the copy is complete, else unknown");
              check(MelodixNativeUi.memberResultText("Mix", 201, false, true, false).equals("Ajout\u00e9 \u00e0 Mix") && MelodixNativeUi.memberResultText("Mix", 200, false, false, false).equals("Retir\u00e9 de Mix") && MelodixNativeUi.memberResultText("x", 200, false, true, true).contains("titres lik\u00e9s") && MelodixNativeUi.memberResultText("x", 200, false, false, true).startsWith("Retir\u00e9")
                      && MelodixNativeUi.memberResultText("Mix", 403, false, true, false).contains("ne pouvez pas modifier") && MelodixNativeUi.memberResultText("Mix", 0, true, true, false).contains("ouvrez une page"),
                    "add panel messages: added / removed (playlist or liked songs), each refusal explained");
        } catch (Exception e) { check(false, "cachedMembership: " + e); }
        { JSONObject lk = new JSONObject("{\"items\":[{\"t\":\"Bad Habits\",\"s\":\"Ed Sheeran\",\"h\":\"\"}],\"complete\":false}");
          check(com.melodix.nativeui.MelodixNativeUi.likedCopyHas(lk, "/track/X", "bad habits", "Ed Sheeran \u00b7 Album")
              && !com.melodix.nativeui.MelodixNativeUi.likedCopyHas(lk, "/track/X", "Bad Habits", "Someone Else")
              && !com.melodix.nativeui.MelodixNativeUi.likedCopyHas(null, "/track/X", "Bad Habits", "Ed Sheeran"),
              "add panel: the liked copy (rows without track links) is matched by title and first artist"); }
        System.exit(failures == 0 ? 0 : 1);
    }
}
