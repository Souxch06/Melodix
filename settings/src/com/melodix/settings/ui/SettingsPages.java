package com.melodix.settings.ui;

/** Maps each settings page to the code that builds it, so the same page can be shown in an activity or in the panel. */
final class SettingsPages {
    private SettingsPages() { }

    static void build(Class<?> page, SettingsKit kit) {
        if (page == SettingsHubActivity.class) SettingsHubActivity.build(kit);
        else if (page == AppearanceActivity.class) AppearanceActivity.build(kit);
        else if (page == BehaviourActivity.class) BehaviourActivity.build(kit);
        else if (page == PlaybackSettingsActivity.class) PlaybackSettingsActivity.build(kit);
        else if (page == LibrarySettingsActivity.class) LibrarySettingsActivity.build(kit);
        else if (page == NotificationsSettingsActivity.class) NotificationsSettingsActivity.build(kit);
        else if (page == SystemInfoActivity.class) SystemInfoActivity.build(kit);
        else if (page == SpotifyAccountActivity.class) SpotifyAccountPage.build(kit);
        else throw new IllegalArgumentException("not a settings page: " + page.getName());
    }
}
