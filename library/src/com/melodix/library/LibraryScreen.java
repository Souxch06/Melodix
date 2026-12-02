package com.melodix.library;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What the library screen shows, computed from the Library only (no Android, no invented rows).
 * The activity calls rows() off the main thread and renders the result.
 */
public final class LibraryScreen {
    public enum Tab { LIKED, PLAYLISTS, TRACKS, ARTISTS, ALBUMS }

    /** One line on screen. key: track uri, playlist uri, or the artist/album name. */
    public static final class Row {
        public final String title, subtitle, key, imageUrl;
        public final boolean opensPlaylist;

        Row(String title, String subtitle, String key, String imageUrl, boolean opensPlaylist) {
            this.title = title; this.subtitle = subtitle; this.key = key; this.imageUrl = imageUrl; this.opensPlaylist = opensPlaylist;
        }
    }

    private final Library library;

    public LibraryScreen(Library library) { this.library = library; }

    /** Rows for a tab, filtered by query (accents and case ignored) and optionally sorted A-Z. */
    public List<Row> rows(Tab tab, String query, boolean alphabetical) {
        String q = Library.fold(query).trim();
        List<Row> out = new ArrayList<Row>();
        switch (tab) {
            case LIKED: addTracks(out, library.likedTracks(), q, alphabetical); break;
            case TRACKS: addTracks(out, library.tracks(), q, alphabetical); break;
            case PLAYLISTS:
                for (Playlist p : library.playlists()) {
                    String name = p.name.isEmpty() ? "Playlist" : p.name;
                    if (matches(q, name)) out.add(new Row(name, count(p.trackUris.size()), p.uri, "", true));
                }
                if (alphabetical) sortRows(out);
                break;
            case ARTISTS:
                for (String a : library.artists()) if (matches(q, a)) out.add(new Row(a, "", a, "", false));
                break;
            case ALBUMS:
                for (String a : library.albums()) if (matches(q, a)) out.add(new Row(a, "", a, "", false));
                break;
        }
        return out;
    }

    /** Tracks of one playlist, in received order, filtered by query. Empty for an unknown playlist. */
    public List<Row> playlistRows(String playlistUri, String query) {
        String q = Library.fold(query).trim();
        List<Row> out = new ArrayList<Row>();
        for (Playlist p : library.playlists()) {
            if (!p.uri.equals(playlistUri)) continue;
            for (String u : p.trackUris) {
                Track t = library.track(u);
                if (t != null && matches(q, t.title + " " + t.artist + " " + t.album)) out.add(trackRow(t));
            }
        }
        return out;
    }

    /** Message for an empty result, or null when there are rows. Never pretends data exists. */
    public static String emptyMessage(Tab tab, String query, Library library) {
        if (library.tracks().isEmpty() && library.playlists().isEmpty())
            return "Rien reçu pour l'instant. Ouvrez une playlist ou vos titres likés dans Melodix, ils apparaîtront ici.";
        if (query != null && !query.trim().isEmpty()) return "Aucun résultat pour « " + query.trim() + " ».";
        if (tab == Tab.LIKED) return "Ouvrez « Titres likés » dans Melodix pour les voir ici.";
        if (tab == Tab.ALBUMS) return "Les listes reçues n'indiquent pas d'album.";
        return "Rien à afficher.";
    }

    static String count(int n) { return n + (n > 1 ? " titres" : " titre"); }

    private void addTracks(List<Row> out, List<Track> tracks, String q, boolean alphabetical) {
        List<Track> list = alphabetical ? Library.sort(tracks, Library.Sort.TITLE) : tracks;
        for (Track t : list) if (matches(q, t.title + " " + t.artist + " " + t.album)) out.add(trackRow(t));
    }

    private static Row trackRow(Track t) {
        String title = t.title.isEmpty() ? "Titre inconnu" : t.title;
        String sub = t.artist.isEmpty() ? "Artiste inconnu" : t.artist;
        if (!t.album.isEmpty()) sub = sub + " · " + t.album;
        return new Row(title, sub, t.uri, t.imageUrl, false);
    }

    private static boolean matches(String foldedQuery, String text) {
        if (foldedQuery.isEmpty()) return true;
        String hay = Library.fold(text);
        for (String w : foldedQuery.split("\\s+")) if (!hay.contains(w)) return false;
        return true;
    }

    private static void sortRows(List<Row> rows) {
        Collections.sort(rows, new java.util.Comparator<Row>() {
            public int compare(Row a, Row b) { return Library.fold(a.title).compareTo(Library.fold(b.title)); }
        });
    }
}
