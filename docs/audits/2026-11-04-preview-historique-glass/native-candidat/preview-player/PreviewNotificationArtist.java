package com.melodix.music;

// Notification artist (Preview only). The protected bridge reads the artist from one page selector and sends
// "No Artist" when it is absent; the Glass player reads the same page with wider selectors. The Glass artist
// fills the notification only for the same title, and never replaces a real artist.
// Installed by apply_preview_player.py together with its two callers: AndBridge.recMediaStatus calls sent()
// right after storing WebService.v/u (its own zi1.b(false) republishes), the controller calls glass() for each
// player payload and, when it returns true, PreviewNotificationRefresh.run() (smali only: zi1.b(false); zi1 is
// in the default package, out of reach of Java source).
// Both run under this class's lock and write WebService.u themselves, so a Glass payload on the main thread
// cannot interleave with the bridge thread's own write of the same field.
// shortcut: identity is the title (the bridge payload has no track URI): two consecutive tracks with the same
// title and no bridge artist would share the Glass artist; upgrade if the bridge payload gains a URI.
public final class PreviewNotificationArtist {
    static String sentTitle = "", sentArtist = "", glassTitle = "", glassArtist = "";

    private PreviewNotificationArtist() {}

    // Same exclusions as PreviewPlayerController.realMetadata.
    static boolean real(String s) {
        return s != null && !s.trim().isEmpty() && !s.equalsIgnoreCase("No Track") &&
            !s.equalsIgnoreCase("No Artist") && !s.equalsIgnoreCase("Aucun titre") &&
            !s.equalsIgnoreCase("Lecture arrêtée") && !s.equalsIgnoreCase("Aucune lecture en cours");
    }

    // Bridge thread. Stores the artist the notification shows for the bridge's title and artist.
    public static synchronized void sent(String title, String artist) {
        sentTitle = title; sentArtist = artist;
        WebService.u = !real(artist) && real(title) && title.equals(glassTitle) ? glassArtist : artist;
    }

    // Player payload. True when it just gave the notification its missing artist (republish needed).
    public static synchronized boolean glass(String title, String artist) {
        if (!real(title) || !real(artist) || (title.equals(glassTitle) && artist.equals(glassArtist))) return false;
        glassTitle = title; glassArtist = artist;
        if (real(sentArtist) || !title.equals(sentTitle) || !title.equals(WebService.v)) return false;
        WebService.u = artist;
        return true;
    }
}
