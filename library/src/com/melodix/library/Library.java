package com.melodix.library;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Central library built from the caches Melodix already keeps (no second store):
 *  - playlist rows, as stored under "melodix_pl_<uri>" (JSON array of rows)
 *  - liked ids, as stored under "melodix_liked" (JSON object {uri: 1})
 * Rebuilding from those caches is also the restore path after a restart.
 * Artists and albums are grouped by name: the cached rows carry no artist or album id.
 */
public final class Library {
    /** Outcome of reading one cache value. */
    public static final class LoadResult {
        public final int added, skipped;
        public final String error; // null when the value was readable

        LoadResult(int added, int skipped, String error) { this.added = added; this.skipped = skipped; this.error = error; }
    }

    public enum Field { TITLE, ARTIST, ALBUM, ANY }
    public enum Sort { TITLE, ARTIST, ADDED_NEWEST }

    private static final String HEART = "♥";

    private final Map<String, Track> tracks = new LinkedHashMap<String, Track>();
    private final Map<String, Playlist> playlists = new LinkedHashMap<String, Playlist>();
    private final Set<String> liked = new HashSet<String>();

    // ---- adapters for existing Melodix caches ----

    /** Reads one "melodix_pl_<uri>" value. A corrupted value changes nothing. */
    public LoadResult loadPlaylistCache(String playlistUri, String playlistName, String json) {
        Object root;
        try { root = Json.parse(json); } catch (IllegalArgumentException ex) { return new LoadResult(0, 0, "unreadable playlist cache: " + ex.getMessage()); }
        if (!(root instanceof List)) return new LoadResult(0, 0, "playlist cache is not a list");
        List<String> uris = new ArrayList<String>();
        int skipped = 0;
        for (Object o : (List<?>) root) {
            Track t = trackFromRow(o);
            if (t == null) { skipped++; continue; }
            Track known = tracks.get(t.uri);
            tracks.put(t.uri, known == null ? t : merge(known, t));
            uris.add(t.uri);
        }
        playlists.put(playlistUri, new Playlist(playlistUri, playlistName, uris));
        return new LoadResult(uris.size(), skipped, null);
    }

    /** Reads the "melodix_liked" value. A corrupted value keeps the liked set unchanged. */
    public LoadResult loadLikedCache(String json) {
        Object root;
        try { root = Json.parse(json); } catch (IllegalArgumentException ex) { return new LoadResult(0, 0, "unreadable liked cache: " + ex.getMessage()); }
        if (!(root instanceof Map)) return new LoadResult(0, 0, "liked cache is not an object");
        int added = 0, skipped = 0;
        for (Map.Entry<?, ?> e : ((Map<?, ?>) root).entrySet()) {
            String uri = String.valueOf(e.getKey());
            if (isTrackUri(uri)) { if (liked.add(uri)) added++; } else skipped++;
        }
        return new LoadResult(added, skipped, null);
    }

    /** Marks every track of a loaded playlist as liked (used for Spotify's "Liked Songs" list). Returns how many were new. */
    public int markLikedFromPlaylist(String playlistUri) {
        Playlist p = playlists.get(playlistUri);
        if (p == null) return 0;
        int added = 0;
        for (String u : p.trackUris) if (liked.add(u)) added++;
        return added;
    }

    static Track trackFromRow(Object o) {
        if (!(o instanceof Map)) return null;
        Map<?, ?> row = (Map<?, ?>) o;
        String uri = text(row.get("uri"));
        if (uri.isEmpty()) uri = text(row.get("id"));
        if (!isTrackUri(uri)) return null;
        String artist = text(row.get("subtitle"));
        Object artists = row.get("artists");
        if (artists instanceof List && !((List<?>) artists).isEmpty()) {
            Object first = ((List<?>) artists).get(0);
            if (first instanceof List && !((List<?>) first).isEmpty()) first = ((List<?>) first).get(0);
            if (first instanceof String) artist = (String) first;
        }
        if (artist.startsWith(HEART)) artist = artist.substring(1).trim(); // the liked marker is display only
        return new Track(uri, text(row.get("title")), artist, text(row.get("album")), text(row.get("image")),
                number(row.get("duration")), number(row.get("addedAt")));
    }

    // Keep the first known value of each field; fill only what the first copy lacked.
    private static Track merge(Track a, Track b) {
        return new Track(a.uri, pick(a.title, b.title), pick(a.artist, b.artist), pick(a.album, b.album),
                pick(a.imageUrl, b.imageUrl), a.durationMs >= 0 ? a.durationMs : b.durationMs, a.addedAtMs >= 0 ? a.addedAtMs : b.addedAtMs);
    }

    // ---- read access ----

    public List<Track> tracks() { return new ArrayList<Track>(tracks.values()); }

    public Track track(String uri) { return tracks.get(uri); }

    public List<Playlist> playlists() { return new ArrayList<Playlist>(playlists.values()); }

    public boolean isLiked(String uri) { return liked.contains(uri); }

    /** Liked tracks that Melodix actually has rows for (a liked id alone has no metadata to show). */
    public List<Track> likedTracks() {
        List<Track> out = new ArrayList<Track>();
        for (Track t : tracks.values()) if (liked.contains(t.uri)) out.add(t);
        return out;
    }

    /** Artist names, sorted, without duplicates (accents and case ignored). */
    public List<String> artists() { return distinctNames(true); }

    /** Album names, sorted, without duplicates (accents and case ignored). Empty when rows carry no album. */
    public List<String> albums() { return distinctNames(false); }

    // ---- search, sort, filters ----

    /** Every query word must appear in the chosen field(s); accents and case ignored. */
    public List<Track> search(Field field, String query) {
        List<Track> out = new ArrayList<Track>();
        String q = fold(query).trim();
        if (q.isEmpty()) return out;
        String[] words = q.split("\\s+");
        for (Track t : tracks.values()) {
            String hay;
            switch (field) {
                case TITLE: hay = fold(t.title); break;
                case ARTIST: hay = fold(t.artist); break;
                case ALBUM: hay = fold(t.album); break;
                default: hay = fold(t.title + " " + t.artist + " " + t.album);
            }
            boolean all = true;
            for (String w : words) if (!hay.contains(w)) { all = false; break; }
            if (all) out.add(t);
        }
        return out;
    }

    /** Stable sort; tracks missing the sort value go last. */
    public static List<Track> sort(List<Track> in, Sort by) {
        List<Track> out = new ArrayList<Track>(in);
        Comparator<Track> c;
        if (by == Sort.ADDED_NEWEST) {
            c = new Comparator<Track>() { public int compare(Track a, Track b) {
                if (a.addedAtMs < 0 || b.addedAtMs < 0) return (a.addedAtMs < 0 ? 1 : 0) - (b.addedAtMs < 0 ? 1 : 0);
                return Long.compare(b.addedAtMs, a.addedAtMs); } };
        } else {
            final boolean byTitle = by == Sort.TITLE;
            c = new Comparator<Track>() { public int compare(Track a, Track b) {
                String x = fold(byTitle ? a.title : a.artist), y = fold(byTitle ? b.title : b.artist);
                if (x.isEmpty() || y.isEmpty()) return (x.isEmpty() ? 1 : 0) - (y.isEmpty() ? 1 : 0);
                return x.compareTo(y); } };
        }
        Collections.sort(out, c);
        return out;
    }

    public List<Track> filter(boolean likedOnly, boolean incompleteOnly, String playlistUri) {
        Set<String> inPlaylist = null;
        if (playlistUri != null) {
            Playlist p = playlists.get(playlistUri);
            inPlaylist = p == null ? new HashSet<String>() : new HashSet<String>(p.trackUris);
        }
        List<Track> out = new ArrayList<Track>();
        for (Track t : tracks.values()) {
            if (likedOnly && !liked.contains(t.uri)) continue;
            if (incompleteOnly && !t.incomplete()) continue;
            if (inPlaylist != null && !inPlaylist.contains(t.uri)) continue;
            out.add(t);
        }
        return out;
    }

    public List<Track> incomplete() { return filter(false, true, null); }

    /**
     * Groups of different uris that look like the same song (same title and artist, accents and case ignored).
     * The same uri in several playlists is not a duplicate.
     */
    public List<List<Track>> duplicateGroups() {
        Map<String, List<Track>> byKey = new LinkedHashMap<String, List<Track>>();
        for (Track t : tracks.values()) {
            if (t.incomplete()) continue;
            String k = fold(t.title) + "\u0000" + fold(t.artist);
            List<Track> g = byKey.get(k);
            if (g == null) byKey.put(k, g = new ArrayList<Track>());
            g.add(t);
        }
        List<List<Track>> out = new ArrayList<List<Track>>();
        for (List<Track> g : byKey.values()) if (g.size() > 1) out.add(g);
        return out;
    }

    /** Uris that appear more than once inside one playlist. */
    public List<String> repeatedInPlaylist(String playlistUri) {
        Playlist p = playlists.get(playlistUri);
        List<String> out = new ArrayList<String>();
        if (p == null) return out;
        Set<String> seen = new HashSet<String>();
        for (String u : p.trackUris) if (!seen.add(u) && !out.contains(u)) out.add(u);
        return out;
    }

    // ---- helpers ----

    private List<String> distinctNames(boolean artist) {
        Map<String, String> byFold = new LinkedHashMap<String, String>();
        for (Track t : tracks.values()) {
            String n = artist ? t.artist : t.album;
            if (!n.isEmpty() && !byFold.containsKey(fold(n))) byFold.put(fold(n), n);
        }
        List<String> keys = new ArrayList<String>(byFold.keySet());
        Collections.sort(keys);
        List<String> out = new ArrayList<String>();
        for (String k : keys) out.add(byFold.get(k));
        return out;
    }

    static boolean isTrackUri(String uri) {
        return uri != null && uri.matches("(?i)^spotify:(track|episode):[a-z0-9]+$");
    }

    static String fold(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private static String text(Object o) { return o instanceof String ? (String) o : ""; }

    private static long number(Object o) { return o instanceof Double ? ((Double) o).longValue() : -1; }

    private static String pick(String a, String b) { return a.isEmpty() ? b : a; }
}
