package com.melodix.settings.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;

import com.melodix.bridge.SpotifySettingsBridge;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * "Compte Spotify": the account and the Spotify playback settings of the shell.
 *
 * The rows come from the shell (window.__sfRequestSpotifySettings), and every tap runs the shell's own handler
 * (window.__sfToggleSpotifySetting). This page does not hold any Spotify logic of its own. Each tap is sent once: the row
 * is busy until the shell answers. Logout and cache clearing ask for confirmation first.
 */
final class SpotifyAccountPage {
    static final String ACCOUNT = "spotify:settings:account_info";
    static final String LOGOUT = "spotify:settings:logout";
    static final String CLEAR_CACHE = "spotify:settings:clear_cache";
    static final String RESYNC = "spotify:settings:resync";
    static final String UNAVAILABLE = "Disponible une fois les réglages Spotify chargés";

    private SpotifyAccountPage() { }

    /** Shows the page in the activity's WebView (the main screen). */
    static void build(SettingsKit kit) {
        Activity activity = (Activity) kit.context();
        show(kit, SpotifySettingsBridge.pageOf(activity));
    }

    /** Shows the page with the given shell page (used by tests and by callers that already hold the page). */
    static void show(SettingsKit kit, SpotifySettingsBridge.Page page) {
        LinearLayout body = kit.open("Compte Spotify", true);
        LinearLayout list = new LinearLayout(kit.context());
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list, new LinearLayout.LayoutParams(-1, -2));

        Renderer renderer = new Renderer(kit, list, page);
        list.setTag(renderer);   // the view keeps the renderer alive while the page is shown; the bridge holds it weakly
        renderer.loading();
        SpotifySettingsBridge.listen(renderer);
        SpotifySettingsBridge.request(page, renderer);
    }

    private static final class Renderer implements SpotifySettingsBridge.Listener {
        private final SettingsKit kit;
        private final LinearLayout list;
        private final SpotifySettingsBridge.Page page;
        private final Set<String> busy = new HashSet<String>();
        private final Handler main = new Handler(Looper.getMainLooper());

        Renderer(SettingsKit kit, LinearLayout list, SpotifySettingsBridge.Page page) {
            this.kit = kit;
            this.list = list;
            this.page = page;
        }

        void loading() {
            list.removeAllViews();
            kit.note(list, "Chargement des réglages Spotify…");
        }

        @Override public void onRows(List<SpotifySettingsBridge.Row> rows) {
            busy.clear();
            list.removeAllViews();
            String section = null;
            for (SpotifySettingsBridge.Row row : rows) {
                if (!row.section.equals(section)) {
                    section = row.section;
                    if (!section.isEmpty()) kit.section(list, section);
                }
                render(row);
            }
        }

        @Override public void onError(String message) {
            busy.clear();
            kit.note(list, "Erreur : " + message);
        }

        private void render(SpotifySettingsBridge.Row row) {
            String uri = row.uri;
            if (uri.isEmpty()) {
                // The shell has no action for this row yet (for example before the Spotify settings are loaded).
                kit.lockedRow(list, row.title, row.subtitle.isEmpty() ? UNAVAILABLE : row.subtitle, row.value);
            } else if (ACCOUNT.equals(uri)) {
                kit.infoRow(list, row.title, row.value);
                kit.note(list, row.subtitle);
            } else if (LOGOUT.equals(uri)) {
                kit.actionRow(list, row.title, row.subtitle, confirm(uri,
                        "Se déconnecter de Spotify ?", "Votre session Spotify sera fermée sur cet appareil.", "Déconnecter"));
            } else if (CLEAR_CACHE.equals(uri)) {
                kit.actionRow(list, row.title, row.subtitle, confirm(uri,
                        "Vider le cache ?", "Efface le cache des recherches, playlists et pochettes. Vos réglages sont conservés.", "Vider"));
            } else if (row.isSwitch()) {
                kit.toggleRow(list, row.title, row.subtitle, row.isOn(), tap(uri));
            } else {
                kit.valueRow(list, row.title, row.subtitle, row.value, tap(uri));
            }
        }

        /** One tap, one call: a row that is waiting for the shell ignores further taps. */
        private View.OnClickListener tap(final String uri) {
            return new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (busy.contains(uri)) return;
                    busy.add(uri);
                    SpotifySettingsBridge.act(page, uri, Renderer.this);
                    main.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (busy.remove(uri)) kit.note(list, "Aucune réponse de Spotify pour cette action. Réessayez.");
                        }
                    }, SpotifySettingsBridge.TIMEOUT_MS);
                }
            };
        }

        private View.OnClickListener confirm(final String uri, final String title, final String message, final String ok) {
            return new View.OnClickListener() {
                @Override public void onClick(final View v) {
                    new AlertDialog.Builder(kit.context())
                            .setTitle(title)
                            .setMessage(message)
                            .setNegativeButton("Annuler", null)
                            .setPositiveButton(ok, new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int which) { tap(uri).onClick(v); }
                            })
                            .show();
                }
            };
        }
    }
}
