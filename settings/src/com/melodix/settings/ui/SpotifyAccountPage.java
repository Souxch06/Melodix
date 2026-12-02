package com.melodix.settings.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;

import android.webkit.ValueCallback;

import com.melodix.bridge.SpotifyPrefsMirror;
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
        /** The mirror of Spotify's own preferences page (null when this build does not carry the asset). */
        private final String mirrorJs;
        private LinearLayout mirrorBox;
        private SpotifyPrefsMirror.Snapshot mirror;
        private String notice;
        private static final String OPEN_KEY = "open_preferences";

        Renderer(SettingsKit kit, LinearLayout list, SpotifySettingsBridge.Page page) {
            this.kit = kit;
            this.list = list;
            this.page = page;
            this.mirrorJs = SpotifyPrefsMirror.load(kit.context());
        }

        void loading() {
            mirrorBox = null;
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
            // The settings that Spotify itself shows on its preferences page, read from that page.
            mirrorBox = new LinearLayout(kit.context());
            mirrorBox.setOrientation(LinearLayout.VERTICAL);
            list.addView(mirrorBox, new LinearLayout.LayoutParams(-1, -2));
            renderMirror();
            readMirror();
        }

        /** Reads the controls of Spotify's preferences page when it is the page shown, then shows them. */
        private void readMirror() {
            if (mirrorJs == null || page == null) return;
            page.run(SpotifyPrefsMirror.rowsScript(mirrorJs), new ValueCallback<String>() {
                @Override public void onReceiveValue(String raw) {
                    mirror = SpotifyPrefsMirror.parse(raw);
                    renderMirror();
                    notice = null;   // a message is shown once, with the list it concerns
                }
            });
        }

        private void renderMirror() {
            if (mirrorBox == null || page == null) return;
            mirrorBox.removeAllViews();
            if (mirrorJs == null) {
                kit.note(mirrorBox, "Les réglages détaillés de Spotify ne sont pas disponibles dans cette version.");
                return;
            }
            if (notice != null) kit.note(mirrorBox, notice);
            if (mirror == null) {
                kit.note(mirrorBox, "Lecture des réglages Spotify…");
                return;
            }
            kit.section(mirrorBox, "Réglages Spotify");
            if (mirror.error != null) {
                kit.note(mirrorBox, mirror.error);
                kit.actionRow(mirrorBox, "Réessayer", "", refreshTap());
            } else if (!mirror.onPage) {
                kit.valueRow(mirrorBox, "Charger les réglages Spotify",
                        "Ouvre la page de réglages de Spotify dans le lecteur, puis revenez ici pour les lire. "
                                + "Rien n’est envoyé à Spotify hors de vos propres appuis.",
                        "Charger", openTap());
            } else if (mirror.rows.isEmpty()) {
                kit.note(mirrorBox, "La page de réglages de Spotify est ouverte, mais aucun interrupteur ni liste n’a été trouvé "
                        + "(chargement en cours, ou page non reconnue).");
                kit.actionRow(mirrorBox, "Actualiser", "", refreshTap());
            } else {
                String section = null;
                for (SpotifyPrefsMirror.Row row : mirror.rows) {
                    if (!row.section.equals(section)) {
                        section = row.section;
                        if (!section.isEmpty()) kit.section(mirrorBox, section);
                    }
                    renderMirrorRow(row);
                }
                kit.actionRow(mirrorBox, "Actualiser les réglages Spotify", "", refreshTap());
            }
        }

        private void renderMirrorRow(SpotifyPrefsMirror.Row row) {
            if (row.locked) {
                kit.lockedRow(mirrorBox, row.title, row.subtitle, row.value);
            } else if (row.isSwitch()) {
                kit.toggleRow(mirrorBox, row.title, row.subtitle, row.isOn(), mirrorTap(row.key));
            } else {
                kit.valueRow(mirrorBox, row.title, row.subtitle, row.value, mirrorTap(row.key));
            }
        }

        private View.OnClickListener refreshTap() {
            return new View.OnClickListener() {
                @Override public void onClick(View v) { readMirror(); }
            };
        }

        /** Opens Spotify's preferences page in the player. The page reloads, so the answer is a notice, not new rows. */
        private View.OnClickListener openTap() {
            return new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (mirrorJs == null || page == null || busy.contains(OPEN_KEY)) return;
                    busy.add(OPEN_KEY);
                    page.run(SpotifyPrefsMirror.openScript(), new ValueCallback<String>() {
                        @Override public void onReceiveValue(String raw) {
                            busy.remove(OPEN_KEY);
                            String outcome = SpotifyPrefsMirror.outcome(raw);
                            notice = "ok".equals(outcome)
                                    ? "Page de réglages Spotify ouverte dans le lecteur. Revenez ici dans quelques secondes, puis actualisez."
                                    : "Impossible d’ouvrir la page de réglages de Spotify (" + outcome + ").";
                            renderMirror();
                        }
                    });
                }
            };
        }

        /** One tap operates one control of Spotify's page, then the list is read again to show its real state. */
        private View.OnClickListener mirrorTap(final String key) {
            return new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (mirrorJs == null || page == null || busy.contains(key)) return;
                    busy.add(key);
                    page.run(SpotifyPrefsMirror.applyScript(mirrorJs, key), new ValueCallback<String>() {
                        @Override public void onReceiveValue(String raw) {
                            busy.remove(key);
                            String outcome = SpotifyPrefsMirror.outcome(raw);
                            if (!"ok".equals(outcome)) {
                                notice = "refused".equals(outcome)
                                        ? "Ce réglage a changé sur la page de Spotify : la liste est actualisée."
                                        : "Action impossible pour le moment (" + outcome + ").";
                            }
                            // Spotify's page applies the change asynchronously: read again shortly after.
                            main.postDelayed(new Runnable() {
                                @Override public void run() { readMirror(); }
                            }, 400);
                        }
                    });
                }
            };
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
