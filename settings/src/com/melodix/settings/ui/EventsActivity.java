package com.melodix.settings.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.melodix.bridge.NativeHooks;
import com.melodix.settings.events.Event;
import com.melodix.settings.events.EventCategory;
import com.melodix.settings.events.EventLog;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/** Notification history, read from the one EventLog the app writes to. */
public final class EventsActivity extends Activity {
    private EventLog log;
    private GlassStyle style;
    private EventCategory filter; // null = all
    private LinearLayout list;
    private TextView status;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        NativeHooks.init(this);
        log = NativeHooks.events();
        style = new GlassStyle(this);
        if (state != null && state.getString("filter") != null) filter = EventCategory.fromCode(state.getString("filter"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(style.background);
        int pad = dp(12);
        root.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("Historique");
        title.setTextSize(22);
        title.setTextColor(style.text);
        root.addView(title);

        LinearLayout filters = new LinearLayout(this);
        String[] names = {"Tout", "Erreurs", "Avertissements", "Infos", "Bibliothèque"};
        final EventCategory[] cats = {null, EventCategory.ERROR, EventCategory.WARNING, EventCategory.INFO, EventCategory.LIBRARY};
        for (int i = 0; i < names.length; i++) {
            final EventCategory c = cats[i];
            Button b = new Button(this);
            b.setText(names[i]);
            b.setTextSize(11);
            b.setAllCaps(false);
            b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { filter = c; render(); } });
            filters.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(filters);

        Button clear = new Button(this);
        clear.setText("Effacer l'historique");
        clear.setAllCaps(false);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (log == null) return;
                new AlertDialog.Builder(EventsActivity.this)
                    .setMessage("Effacer l'historique ? Les événements importants sont conservés.")
                    .setPositiveButton("Effacer", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) { log.clear(false); render(); }
                    })
                    .setNegativeButton("Annuler", null)
                    .show();
            }
        });
        root.addView(clear);

        status = new TextView(this);
        status.setTextColor(style.subtext);
        root.addView(status);

        ScrollView scroll = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("filter", filter == null ? null : filter.code);
    }

    private void render() {
        list.removeAllViews();
        if (log == null) { status.setText("L'historique n'est pas disponible pour le moment."); return; }
        List<Event> events = filter == null ? log.list() : log.list(filter);
        status.setText(events.isEmpty() ? "Aucun événement." : events.size() + " événement" + (events.size() > 1 ? "s" : ""));
        DateFormat fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        for (Event e : events) {
            TextView t = new TextView(this);
            t.setTextColor(e.category == EventCategory.ERROR ? style.accent : style.text);
            t.setBackgroundDrawable(style.panelDrawable(dp(12)));
            t.setPadding(dp(10), dp(8), dp(10), dp(8));
            String head = (e.important ? "★ " : "") + label(e.category) + " · " + fmt.format(new Date(e.timeMs)) + (e.count > 1 ? " · ×" + e.count : "");
            t.setText(head + "\n" + e.message);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(6), 0, 0);
            list.addView(t, lp);
        }
    }

    static String label(EventCategory c) {
        switch (c) {
            case ERROR: return "Erreur";
            case WARNING: return "Avertissement";
            case CONFIRMATION: return "Confirmation";
            case LIBRARY: return "Bibliothèque";
            case PLAYLIST: return "Playlist";
            case SETTINGS: return "Paramètres";
            default: return "Info";
        }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
