package com.melodix.settings.ui;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.melodix.bridge.NativeHooks;
import com.melodix.library.Library;
import com.melodix.library.LibraryScreen;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Library screen. Shows only what Melodix has received (NativeHooks.library()); search runs off the main thread.
 * Opening a playlist shows its tracks here; Back returns to the playlists list, then closes the screen.
 */
public final class LibraryActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile int generation;
    private LibraryScreen screen;
    private Library library;
    private GlassStyle style;
    private LibraryScreen.Tab tab = LibraryScreen.Tab.TRACKS;
    private String openPlaylist, openPlaylistName;
    private boolean alphabetical = true;
    private EditText search;
    private TextView status, header;
    private final List<LibraryScreen.Row> rows = new ArrayList<LibraryScreen.Row>();
    private final List<Button> tabButtons = new ArrayList<Button>();
    private Adapter adapter;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        style = new GlassStyle(this);
        library = NativeHooks.library();
        screen = new LibraryScreen(library);
        if (state != null) {
            tab = LibraryScreen.Tab.valueOf(state.getString("tab", tab.name()));
            openPlaylist = state.getString("playlist");
            openPlaylistName = state.getString("playlistName");
            alphabetical = state.getBoolean("alpha", true);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(style.background);
        int pad = dp(12);
        root.setPadding(pad, pad, pad, pad);

        header = new TextView(this);
        header.setTextSize(22);
        header.setTextColor(style.text);
        root.addView(header);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"Likés", "Playlists", "Titres", "Artistes", "Albums"};
        final LibraryScreen.Tab[] values = LibraryScreen.Tab.values();
        for (int i = 0; i < names.length; i++) {
            final LibraryScreen.Tab t = values[i];
            Button b = new Button(this);
            b.setText(names[i]);
            b.setTextSize(12);
            b.setAllCaps(false);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { tab = t; openPlaylist = null; refresh(); }
            });
            tabs.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            tabButtons.add(b);
        }
        root.addView(tabs);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        search = new EditText(this);
        search.setHint("Rechercher");
        search.setSingleLine(true);
        search.setTextColor(style.text);
        search.setHintTextColor(style.subtext);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { refresh(); }
        });
        bar.addView(search, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Button sort = new Button(this);
        sort.setAllCaps(false);
        sort.setText(alphabetical ? "A→Z" : "Ordre reçu");
        sort.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { alphabetical = !alphabetical; sort.setText(alphabetical ? "A→Z" : "Ordre reçu"); refresh(); }
        });
        bar.addView(sort);
        root.addView(bar);

        status = new TextView(this);
        status.setTextColor(style.subtext);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);

        ListView list = new ListView(this);
        list.setDividerHeight(dp(6));
        list.setDivider(null);
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos >= rows.size()) return;
                LibraryScreen.Row r = rows.get(pos);
                if (r.opensPlaylist) { openPlaylist = r.key; openPlaylistName = r.title; search.setText(""); refresh(); }
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        refresh();
    }

    @Override
    public void onBackPressed() {
        if (openPlaylist != null) { openPlaylist = null; refresh(); return; }
        super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("tab", tab.name());
        out.putString("playlist", openPlaylist);
        out.putString("playlistName", openPlaylistName);
        out.putBoolean("alpha", alphabetical);
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private void refresh() {
        final int gen = ++generation;
        final String query = search == null ? "" : search.getText().toString();
        final LibraryScreen.Tab t = tab;
        final String playlist = openPlaylist;
        final boolean alpha = alphabetical;
        header.setText(playlist != null ? openPlaylistName : "Bibliothèque");
        for (int i = 0; i < tabButtons.size(); i++) tabButtons.get(i).setTextColor(LibraryScreen.Tab.values()[i] == t && playlist == null ? style.accent : style.subtext);
        status.setText("Chargement…");
        worker.execute(new Runnable() {
            @Override public void run() {
                List<LibraryScreen.Row> result;
                String message;
                try {
                    result = playlist != null ? screen.playlistRows(playlist, query) : screen.rows(t, query, alpha);
                    message = result.isEmpty() ? LibraryScreen.emptyMessage(t, query, library) : (result.size() + " élément" + (result.size() > 1 ? "s" : ""));
                } catch (RuntimeException e) {
                    result = new ArrayList<LibraryScreen.Row>();
                    message = "La bibliothèque n'a pas pu être lue. Réessayez après avoir rouvert une playlist.";
                }
                final List<LibraryScreen.Row> r = result;
                final String m = message;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (gen != generation || isFinishing()) return; // a newer search replaced this one
                        rows.clear();
                        rows.addAll(r);
                        status.setText(m);
                        adapter.notifyDataSetChanged();
                    }
                });
            }
        });
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View convert, ViewGroup parent) {
            LinearLayout row = (LinearLayout) convert;
            if (row == null) {
                row = new LinearLayout(LibraryActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackgroundDrawable(style.panelDrawable(dp(14)));
                ImageView cover = new ImageView(LibraryActivity.this);
                row.addView(cover, new LinearLayout.LayoutParams(dp(44), dp(44)));
                LinearLayout texts = new LinearLayout(LibraryActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(10), 0, 0, 0);
                TextView title = new TextView(LibraryActivity.this);
                title.setTextColor(style.text);
                title.setTextSize(15);
                title.setSingleLine(true);
                TextView sub = new TextView(LibraryActivity.this);
                sub.setTextColor(style.subtext);
                sub.setTextSize(12);
                sub.setSingleLine(true);
                texts.addView(title);
                texts.addView(sub);
                row.addView(texts);
            }
            LibraryScreen.Row r = rows.get(i);
            ImageView cover = (ImageView) row.getChildAt(0);
            LinearLayout texts = (LinearLayout) row.getChildAt(1);
            ((TextView) texts.getChildAt(0)).setText(r.title);
            ((TextView) texts.getChildAt(1)).setText(r.subtitle);
            cover.setImageDrawable(null);
            cover.setVisibility(r.imageUrl.isEmpty() ? View.GONE : View.VISIBLE);
            if (!r.imageUrl.isEmpty()) loadCover(cover, r.imageUrl);
            return row;
        }
    }

    /** Uses the app's own image loader; without it the row simply has no cover. */
    private static void loadCover(ImageView view, String url) {
        try {
            Class.forName("com.melodix.music.NativeImageLoader")
                 .getMethod("load", ImageView.class, String.class, int.class)
                 .invoke(null, view, url, android.R.color.transparent);
        } catch (Throwable ignored) {
            view.setVisibility(View.GONE);
        }
    }
}
