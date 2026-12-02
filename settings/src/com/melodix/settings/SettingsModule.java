package com.melodix.settings;

/**
 * Entry point of the Melodix settings module. Stage 1 is an integration probe only:
 * no screen, no preference, no Android dependency. It proves that Java code built by
 * the CI lands in its own DEX file (classes3.dex) and is loadable by the app.
 */
public final class SettingsModule {
    public static final String MODULE_ID = "melodix-settings-stage1";
    public static final int STAGE = 1;

    private SettingsModule() { }

    public static String describe() {
        return MODULE_ID + ":" + STAGE;
    }
}
