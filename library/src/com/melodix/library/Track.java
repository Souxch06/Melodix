package com.melodix.library;

/**
 * One track as Melodix already knows it. Unknown values stay unknown: empty text, -1 numbers.
 * Nothing is filled in from elsewhere.
 */
public final class Track {
    public final String uri;        // stable id, e.g. spotify:track:...
    public final String title;
    public final String artist;     // display name of the first artist
    public final String album;
    public final String imageUrl;
    public final long durationMs;   // -1 when unknown
    public final long addedAtMs;    // -1 when unknown

    public Track(String uri, String title, String artist, String album, String imageUrl, long durationMs, long addedAtMs) {
        this.uri = nz(uri);
        this.title = nz(title).trim();
        this.artist = nz(artist).trim();
        this.album = nz(album).trim();
        this.imageUrl = nz(imageUrl);
        this.durationMs = durationMs < 0 ? -1 : durationMs;
        this.addedAtMs = addedAtMs < 0 ? -1 : addedAtMs;
    }

    /** True when the title or the artist is missing. */
    public boolean incomplete() {
        return title.isEmpty() || artist.isEmpty();
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
