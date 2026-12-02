package com.melodix.library;

import java.util.Collections;
import java.util.List;

/** A playlist and its track uris, in the order Melodix received them (repeats kept). */
public final class Playlist {
    public final String uri;
    public final String name;
    public final List<String> trackUris;

    public Playlist(String uri, String name, List<String> trackUris) {
        this.uri = uri == null ? "" : uri;
        this.name = name == null ? "" : name;
        this.trackUris = Collections.unmodifiableList(trackUris);
    }
}
