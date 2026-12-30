//! The screens, measured on the phone's: `ImmersiveTheme.kt` (32 / 22 / 20 / 16 / 14 / 12, gutters of 20),
//! the shelf cards of 150, the rows of 52 px covers, and the two looks of assets/screenshots/.

use crate::cdp::{Command, Fetch};
use crate::detail::{self, Track};
use crate::home::{self, Card};
use crate::look::{self, bold, chip, line, lines, plain, Icon, MUTED, TEXT};
use crate::settings::{self, ACCENTS, QUALITIES, THEMES};
use crate::{App, Page, State};
use eframe::egui::{self, pos2, vec2, Align2, Color32, Rect, RichText, Sense, Stroke, StrokeKind, Ui};
use serde_json::json;

pub const GUTTER: f32 = 20.0;
const COLUMN: f32 = 2600.0;
pub const RAISED: Color32 = Color32::from_rgb(28, 28, 30);
/** What a page leaves free at its end, under the bars. */
const ROOM: f32 = 20.0;
/** A shelf's cover. */
const COVER: f32 = 172.0;
const FILTERS: [(&str, &str); 4] = [("", "Tout"), ("music-chip", "Musique"), ("podcasts-chip", "Podcasts"), ("audiobooks-chip", "Livres audio")];

pub fn clock(ms: f64) -> String { let s = (ms / 1000.0).max(0.0) as u64; format!("{}:{:02}", s / 60, s % 60) }

pub fn title(ui: &mut Ui, text: &str, size: f32) { ui.label(RichText::new(text).font(bold(size)).color(TEXT)); }

/** The address a track, playlist, album or artist has on the web; none for local files and the liked songs. */
fn link(uri: &str) -> Option<String> {
    let (kind, id) = uri.strip_prefix("spotify:")?.split_once(':')?;
    (["track", "playlist", "album", "artist", "show", "episode"].contains(&kind) && !id.is_empty()).then(|| format!("https://open.spotify.com/{kind}/{id}"))
}

/** "1 h 05 min", or "42 min". */
fn long(ms: u64) -> String {
    let minutes = ms / 60_000;
    if minutes < 60 { format!("{minutes} min") } else { format!("{} h {:02} min", minutes / 60, minutes % 60) }
}

/** The words typed, found in the title, the artists or the album. */
fn matches(t: &Track, words: &str) -> bool {
    words.is_empty() || [&t.title, &t.artists, &t.album].iter().any(|f| f.to_lowercase().contains(words))
}

const ORDERS: [&str; 5] = ["Ordre d’origine", "Titre", "Artiste", "Album", "Durée"];

/** The rows of a list in one of [ORDERS]. */
fn ordered(tracks: &[Track], order: usize) -> Vec<usize> {
    let mut rows: Vec<usize> = (0..tracks.len()).collect();
    match order {
        1 => rows.sort_by_cached_key(|&i| tracks[i].title.to_lowercase()),
        2 => rows.sort_by_cached_key(|&i| tracks[i].artists.to_lowercase()),
        3 => rows.sort_by_cached_key(|&i| tracks[i].album.to_lowercase()),
        4 => rows.sort_by_key(|&i| tracks[i].ms),
        _ => {}
    }
    rows
}

impl App {
    pub fn accent(&self) -> Color32 {
        match ACCENTS[self.settings.accent].1 {
            Some([r, g, b]) => Color32::from_rgb(r, g, b),
            // The phone's own: green in Classic, pink in Immersive.
            None if self.settings.classic => Color32::from_rgb(30, 215, 96),
            None => Color32::from_rgb(255, 79, 123),
        }
    }

    pub fn page_fill(&self) -> Color32 {
        match THEMES[self.settings.theme].1 {
            Some(grey) => Color32::from_gray(grey),
            None => Color32::from_gray(if self.settings.classic { 18 } else { 0 }),
        }
    }

    pub fn apply_look(&self, ctx: &egui::Context) {
        let mut look = egui::Visuals::dark();
        look.panel_fill = self.page_fill();
        look.selection.bg_fill = self.accent().gamma_multiply(0.6);
        look.hyperlink_color = self.accent();
        look.widgets.inactive.corner_radius = 8.0.into();
        ctx.set_visuals(look);
        ctx.set_zoom_factor(self.settings.zoom);
        ctx.style_mut(|s| {
            s.spacing.item_spacing = vec2(10.0, 4.0);
            s.text_styles.insert(egui::TextStyle::Body, plain(14.0));
            s.text_styles.insert(egui::TextStyle::Button, plain(14.0));
            s.text_styles.insert(egui::TextStyle::Small, plain(12.0));
        });
        look::fonts(ctx, self.settings.classic);
    }

    pub fn call(&self, method: &'static str, args: serde_json::Value) { let _ = self.commands.send(Command::Call(method, args)); }

    pub fn open(&mut self, page: Page) {
        self.page = page;
        self.full = false;
        // Read again at each visit.
        if page == Page::Library { self.enter_folder("", ""); }
        if page == Page::Settings { self.autostart = settings::starts_with_windows(); }
        if page == Page::Search { self.focus_search = true; }
    }

    pub fn set_volume(&mut self, level: f32) {
        self.volume = level.clamp(0.0, 1.0);
        self.settings.volume = self.volume;
        self.call("volume.set", json!({ "level": self.volume }));
    }

    pub fn mute(&mut self) {
        match self.muted.take() {
            Some(level) => self.set_volume(level),
            None => { self.muted = Some(self.volume); self.set_volume(0.0); }
        }
    }

    pub fn toggle_play(&self, s: &State) {
        self.call(if s.paused { "player.resume" } else { "player.pause" }, json!({}));
    }

    /** What the players show: the local song or station when one plays, else Spotify's. */
    pub fn now(&self, s: &State) -> (String, String, bool) {
        if let Some(item) = self.playing_item.as_ref().and_then(|(l, i)| l.get(*i)) { return (item.title.clone(), item.detail.clone(), false); }
        let notice = s.notice.as_ref().filter(|n| n.1.elapsed().as_secs() < 5).map(|n| n.0.clone());
        let name = if s.title.is_empty() { "Rien en lecture".to_string() } else { s.title.clone() };
        let below = if s.asleep { "En veille : lecture pour réveiller".to_string() } else { String::new() };
        // Orders given meanwhile wait for the player, and then go.
        let below = if below.is_empty() && !s.ready && !s.title.is_empty() && !s.status.starts_with("Erreur") { format!("{} · préparation du lecteur…", s.artists) } else { below };
        let below = if !below.is_empty() { below } else { notice.unwrap_or_else(|| if s.title.is_empty() { s.status.clone() } else { s.artists.clone() }) };
        (name, below, s.paused)
    }

    pub fn skip(&mut self, forward: bool) {
        match self.playing_item.clone() {
            Some((l, i)) => self.play_item(l, if forward { i + 1 } else { i.saturating_sub(1) }),
            None => self.call(if forward { "player.next" } else { "player.previous" }, json!({})),
        }
    }

    pub fn play_or_stop(&mut self, s: &State) {
        if self.playing_item.is_some() { self.stop_item(); } else { self.toggle_play(s); }
    }

    /** The mini player and the tab bar, docked under the page: side by side on a wide window. */
    pub fn bars(&mut self, ctx: &egui::Context, s: &State) {
        let classic = self.settings.classic;
        let screen = ctx.screen_rect().width();
        let margin = if classic { egui::Margin::ZERO } else { egui::Margin::symmetric(12, 8) };
        let frame = egui::Frame::new().fill(self.page_fill()).inner_margin(margin);
        egui::TopBottomPanel::bottom("bars").frame(frame).show_separator_line(false).show(ctx, |ui| {
            ui.spacing_mut().item_spacing.y = 0.0;
            if classic {
                self.mini_player(ui, s, screen);
                self.tab_bar(ui, screen);
            } else if screen >= 900.0 {
                let total = (screen - 24.0).min(COLUMN);
                ui.horizontal(|ui| {
                    ui.add_space((screen - 24.0 - total) / 2.0);
                    self.tab_bar(ui, 360.0);
                    self.mini_player(ui, s, total - 370.0);
                });
            } else {
                self.mini_player(ui, s, screen - 24.0);
                ui.add_space(8.0);
                self.tab_bar(ui, screen - 24.0);
            }
        });
    }

    fn capsule(&self, ui: &Ui, rect: Rect) {
        if self.settings.classic { ui.painter().rect_filled(rect, 8.0, Color32::from_rgb(38, 38, 40)); return; }
        ui.painter().rect(rect, rect.height() / 2.0, Color32::from_rgba_unmultiplied(44, 44, 52, 232), Stroke::new(1.0_f32, Color32::from_white_alpha(30)), StrokeKind::Inside);
    }

    fn mini_player(&mut self, ui: &mut Ui, s: &State, width: f32) {
        let classic = self.settings.classic;
        let (rect, whole) = ui.allocate_exact_size(vec2(width, 56.0), Sense::click());
        let rect = if classic { rect.shrink2(vec2(8.0, 0.0)) } else { rect };
        self.capsule(ui, rect);
        let round = if classic { 4.0 } else { 20.0 };
        let cover = Rect::from_min_size(rect.min + vec2(8.0, 8.0), vec2(40.0, 40.0));
        self.picture(ui, cover, &s.image, round);
        let (name, below, paused) = self.now(s);
        let room = rect.width() - 200.0;
        line(ui, cover.right_top() + vec2(10.0, 3.0), room, &name, bold(14.0), TEXT);
        line(ui, cover.right_top() + vec2(10.0, 21.0), room, &below, plain(13.0), if classic { MUTED } else { self.accent() });
        let mut at = rect.right() - 30.0;
        let mut spot = || {
            let spot = Rect::from_center_size(pos2(at, rect.center().y), vec2(36.0, 36.0));
            at -= 42.0;
            spot
        };
        if look::button_at(ui, spot(), Icon::Next, 20.0, TEXT) { self.skip(true); }
        if look::button_at(ui, spot(), if paused { Icon::Play } else { Icon::Pause }, 22.0, TEXT) { self.play_or_stop(s); }
        if !s.uri.is_empty() && self.playing_item.is_none() {
            let liked = s.liked.contains(&s.uri);
            if look::button_at(ui, spot(), if liked { Icon::HeartFull } else { Icon::Heart }, 19.0, if liked { self.accent() } else { MUTED }) { self.like(&s.uri); }
        }
        // The thin progress line along the foot.
        let bar = Rect::from_min_max(pos2(rect.left() + 24.0, rect.bottom() - 2.5), pos2(rect.right() - 24.0, rect.bottom() - 0.5));
        let done = (s.position_now() / s.duration.max(1.0)) as f32;
        ui.painter().rect_filled(bar, 1.0, Color32::from_white_alpha(36));
        ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(bar.width() * done.clamp(0.0, 1.0), bar.height())), 1.0, TEXT);
        // The rest of the capsule opens the full player.
        if whole.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.full = true; }
    }

    fn tab_bar(&mut self, ui: &mut Ui, width: f32) {
        let classic = self.settings.classic;
        let (rect, _) = ui.allocate_exact_size(vec2(width, 56.0), Sense::hover());
        let (pill, tabs): (Rect, &[(Page, Icon, &str)]) = if classic {
            ui.painter().rect_filled(rect, 0.0, self.page_fill());
            (Rect::from_center_size(rect.center(), vec2(width.min(560.0), 56.0)),
                &[(Page::Home, Icon::Home, "Accueil"), (Page::Search, Icon::Search, "Rechercher"), (Page::Library, Icon::Library, "Bibliothèque")])
        } else {
            let pill = Rect::from_min_size(rect.min, vec2(width - 64.0, 56.0));
            self.capsule(ui, pill);
            let circle = Rect::from_min_size(pos2(rect.right() - 56.0, rect.top()), vec2(56.0, 56.0));
            self.capsule(ui, circle);
            if look::button_at(ui, circle, Icon::Search, 22.0, if self.page == Page::Search { self.accent() } else { MUTED }) { self.open(Page::Search); }
            (pill.shrink(4.0), &[(Page::Home, Icon::Home, "Accueil"), (Page::Library, Icon::Library, "Bibliothèque"), (Page::Settings, Icon::Settings, "Paramètres")])
        };
        let each: f32 = pill.width() / tabs.len() as f32;
        for (i, &(page, icon, label)) in tabs.iter().enumerate() {
            let cell = Rect::from_min_size(pos2(pill.left() + each * i as f32, pill.top()), vec2(each, pill.height()));
            let touch = ui.interact(cell, ui.id().with(label), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
            let chosen = self.page == page;
            if chosen && !classic { ui.painter().rect_filled(cell.shrink2(vec2(2.0, 0.0)), cell.height() / 2.0, Color32::from_white_alpha(14)); }
            let color = if !chosen { MUTED } else if classic { TEXT } else { self.accent() };
            look::draw(ui, icon, cell.center() - vec2(0.0, 7.0), 21.0, color);
            ui.painter().text(cell.center() + vec2(0.0, 13.0), Align2::CENTER_CENTER, label, plain(10.5), color);
            if touch.clicked() { self.open(page); }
        }
    }

    pub fn central(&mut self, ctx: &egui::Context, s: &State) {
        let frame = egui::Frame::new().fill(self.page_fill()).inner_margin(egui::Margin { left: GUTTER as i8, right: 8, top: 12, bottom: 0 });
        egui::CentralPanel::default().frame(frame).show(ctx, |ui| {
            egui::ScrollArea::vertical().id_salt(self.page as u8).auto_shrink(false).show(ui, |ui| {
                let room = ui.available_width() - 12.0;
                // Settings are read, not browsed: a narrower column.
                let width = room.min(if self.page == Page::Settings { 760.0 } else { COLUMN });
                ui.horizontal_top(|ui| {
                ui.add_space((room - width) / 2.0);
                ui.vertical(|ui| {
                ui.set_width(width);
                match self.page {
                    Page::Home => self.home(ui, s),
                    Page::Search => self.search(ui, s),
                    Page::Library => self.library(ui, s),
                    Page::Settings => self.settings_page(ui),
                    Page::List => self.list_page(ui, s),
                    Page::Queue => self.queue_page(ui, s),
                    Page::Lyrics => self.lyrics_page(ui, s),
                    Page::Artist => self.artist_page(ui, s),
                    Page::Stats => self.stats_page(ui),
                    Page::Local => self.local_page(ui),
                    Page::Radio => self.radio_page(ui),
                    Page::Devices => self.devices_page(ui, s),
                    Page::Category => self.category_page(ui, s),
                    Page::News => self.news_page(ui, s),
                    Page::Discography => self.discography_page(ui, s),
                }
                ui.add_space(ROOM);
                });
                });
            });
        });
    }

    fn play(&self, card: &Card) { self.call("player.play", card.play.clone()); }

    /** The library's root ("") or one of its folders: its rows are read again. */
    pub fn enter_folder(&mut self, uri: &str, name: &str) {
        let mut s = self.state.lock().unwrap();
        if s.folder != uri { (s.folder, s.library, s.library_more) = (uri.to_string(), None, None); }
        drop(s);
        (self.folder_name, self.library_asked, self.library_paged) = (name.to_string(), None, 0);
    }

    /** A playlist, an album, a podcast and the liked songs open; an artist has a page; the rest plays. */
    fn choose(&mut self, card: &Card) {
        if card.uri.contains(":artist:") { return self.open_artist(&card.uri); }
        if card.uri.contains(":folder:") {
            self.page = Page::Library;
            return self.enter_folder(&card.uri, &card.title);
        }
        if !detail::opens(&card.uri) { return self.play(card); }
        {
            let mut s = self.state.lock().unwrap();
            if s.opened != card.uri {
                (s.opened, s.tracks, s.more) = (card.uri.clone(), None, None);
                (self.order, self.renaming) = (0, None);
                self.find.clear();
            }
        }
        self.list = Some(card.clone());
        if self.page != Page::List { self.back = self.page; }
        self.page = Page::List;
        self.asked_more = None;
        self.ask_tracks(0);
    }

    fn ask_tracks(&mut self, offset: usize) {
        let Some(list) = &self.list else { return };
        self.asked_more = Some(offset);
        let _ = self.commands.send(Command::Fetch(Fetch::Tracks(list.uri.clone(), offset), detail::request(&list.uri, offset)));
    }

    fn ask_liked(&mut self, uris: Vec<String>) {
        if uris.is_empty() { return; }
        self.checked.extend(uris.iter().cloned());
        let _ = self.commands.send(Command::Fetch(Fetch::Liked(uris.clone()), json!({ "uris": uris })));
    }

    pub fn like(&mut self, uri: &str) {
        let mut s = self.state.lock().unwrap();
        let liked = std::sync::Arc::make_mut(&mut s.liked);
        let on = !liked.remove(uri);
        if on { liked.insert(uri.to_string()); }
        drop(s);
        self.call(if on { "library.add" } else { "library.remove" }, json!({ "uris": [uri] }));
    }

    pub fn show_queue(&mut self) {
        (self.page, self.full) = (Page::Queue, false);
        let _ = self.commands.send(Command::Fetch(Fetch::Queue, json!({})));
    }

    pub fn show_lyrics(&mut self, s: &State) {
        (self.page, self.full, self.lyrics_line) = (Page::Lyrics, false, None);
        self.ask_lyrics(s);
    }

    fn ask_lyrics(&self, s: &State) {
        let (uri, title, artists, state) = (s.uri.clone(), s.title.clone(), s.artists.clone(), self.state.clone());
        if uri.is_empty() { return; }
        std::thread::spawn(move || {
            let words = detail::fetch_lyrics(&title, &artists);
            state.lock().unwrap().lyrics = Some((uri, words));
        });
    }

    /** What follows the song: its heart, and whichever of the queue and the words is on screen. */
    pub fn song_changed(&mut self, s: &State) {
        if !s.uri.is_empty() { self.ask_liked(vec![s.uri.clone()]); }
        if self.page == Page::Queue { let _ = self.commands.send(Command::Fetch(Fetch::Queue, json!({}))); }
        if self.page == Page::Lyrics { self.ask_lyrics(s); }
    }

    pub fn picture(&mut self, ui: &mut Ui, at: Rect, url: &str, radius: f32) {
        if !ui.is_rect_visible(at) { return; }
        ui.painter().rect_filled(at, radius, Color32::from_gray(36));
        if let Some(picture) = self.covers.get(ui.ctx(), url) { egui::Image::new(picture).corner_radius(radius).paint_at(ui, at); }
        else { look::draw(ui, Icon::Note, at.center(), (at.width() * 0.36).min(40.0), Color32::from_white_alpha(70)); }
    }

    /** Play, pin, copy the link: the right click of a playlist, an album or an artist. */
    fn card_menu(&mut self, response: &egui::Response, card: &Card) {
        response.context_menu(|ui| {
            if !card.uri.contains(":folder:") && ui.button("Lire").clicked() { self.play(card); ui.close_menu(); }
            if card.uri.contains(":folder:") && ui.button("Ouvrir").clicked() { self.choose(card); ui.close_menu(); }
            let pinned = self.settings.pinned.contains(&card.uri);
            if detail::opens(&card.uri) && ui.button(if pinned { "Désépingler" } else { "Épingler dans la bibliothèque" }).clicked() {
                if pinned { self.settings.pinned.retain(|u| u != &card.uri); } else { self.settings.pinned.push(card.uri.clone()); }
                self.settings.save(&self.settings_file);
                ui.close_menu();
            }
            if let Some(link) = link(&card.uri) { if ui.button("Copier le lien").clicked() { ui.ctx().copy_text(link); ui.close_menu(); } }
        });
    }

    /** A shelf card as the phone draws it: a square cover, its title, two lines below. */
    fn card(&mut self, ui: &mut Ui, card: &Card) {
        let classic = self.settings.classic;
        let artist = card.uri.contains(":artist:");
        let (space, response) = ui.allocate_exact_size(vec2(COVER, COVER + 64.0), Sense::click());
        if ui.is_rect_visible(space) {
            let cover = Rect::from_min_size(space.min, vec2(COVER, COVER));
            self.picture(ui, cover, &card.image, if artist { COVER / 2.0 } else if classic { 4.0 } else { 10.0 });
            line(ui, cover.left_bottom() + vec2(0.0, 10.0), COVER, &card.title, bold(if classic { 14.0 } else { 15.0 }), TEXT);
            lines(ui, cover.left_bottom() + vec2(0.0, 31.0), COVER, &card.subtitle, plain(if classic { 12.0 } else { 13.0 }), MUTED);
            if response.hovered() {
                let c = cover.right_bottom() - vec2(26.0, 26.0);
                ui.painter().circle_filled(c, 19.0, self.accent());
                look::draw(ui, Icon::Play, c, 17.0, Color32::BLACK);
            }
        }
        let disc = Rect::from_center_size(space.min + vec2(COVER - 26.0, COVER - 26.0), vec2(38.0, 38.0));
        let on_disc = response.interact_pointer_pos().is_some_and(|p| disc.contains(p));
        self.card_menu(&response, card);
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
            if on_disc { self.play(card); } else { self.choose(card); }
        }
    }

    /** One row of a list: a 52 cover, the title at 16, the rest at 14. */
    fn row(&mut self, ui: &mut Ui, card: &Card) {
        let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 60.0), Sense::click());
        if ui.is_rect_visible(space) {
            if response.hovered() { ui.painter().rect_filled(space, 10.0, Color32::from_white_alpha(14)); }
            let cover = Rect::from_min_size(space.min + vec2(0.0, 4.0), vec2(52.0, 52.0));
            self.picture(ui, cover, &card.image, if card.uri.contains(":artist:") { 26.0 } else { 6.0 });
            let room = space.width() - 70.0;
            line(ui, cover.right_top() + vec2(12.0, 7.0), room, &card.title, plain(16.0), TEXT);
            let below = if self.settings.pinned.contains(&card.uri) { format!("Épinglé · {}", card.subtitle) } else { card.subtitle.clone() };
            line(ui, cover.right_top() + vec2(12.0, 29.0), room, &below, plain(14.0), MUTED);
        }
        self.card_menu(&response, card);
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.choose(card); }
    }

    /** The shortcut tiles at the top of the home page: 56 high, two across on a phone. */
    fn tiles(&mut self, ui: &mut Ui, cards: &[Card]) {
        let across = ((ui.available_width() / 280.0) as usize).clamp(2, 4);
        let width = (ui.available_width() - 8.0 * (across - 1) as f32) / across as f32;
        let round = if self.settings.classic { 4.0 } else { 10.0 };
        for chunk in cards.chunks(across).take(8 / across) {
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = 8.0;
                for card in chunk {
                    let (space, response) = ui.allocate_exact_size(vec2(width, 56.0), Sense::click());
                    ui.painter().rect_filled(space, round, if response.hovered() { Color32::from_rgb(48, 48, 52) } else { RAISED });
                    self.picture(ui, Rect::from_min_size(space.min, vec2(56.0, 56.0)), &card.image, round);
                    line(ui, space.min + vec2(66.0, 19.0), width - 74.0, &card.title, bold(13.5), TEXT);
                    self.card_menu(&response, card);
                    if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.choose(card); }
                }
            });
            ui.add_space(4.0);
        }
    }

    pub fn shelf(&mut self, ui: &mut Ui, n: usize, shelf: &home::Shelf) {
        ui.add_space(16.0);
        title(ui, &shelf.title, if self.settings.classic { 20.0 } else { 22.0 });
        ui.add_space(8.0);
        egui::ScrollArea::horizontal().id_salt(("shelf", n)).scroll_bar_visibility(egui::scroll_area::ScrollBarVisibility::VisibleWhenNeeded).show(ui, |ui| {
            ui.horizontal_top(|ui| {
                ui.spacing_mut().item_spacing.x = 14.0;
                for card in &shelf.cards { self.card(ui, card); }
            });
        });
    }

    /** The round that opens the settings, where the phone shows the account. */
    fn avatar(&mut self, ui: &mut Ui) {
        let (space, response) = ui.allocate_exact_size(vec2(34.0, 34.0), Sense::click());
        ui.painter().circle_filled(space.center(), 17.0, self.accent());
        ui.painter().text(space.center(), Align2::CENTER_CENTER, "M", bold(14.0), Color32::BLACK);
        if response.on_hover_text("Paramètres").on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.open(Page::Settings); }
    }

    fn bell(&mut self, ui: &mut Ui) {
        if look::button(ui, Icon::Bell, 20.0, TEXT) {
            self.page = Page::News;
            let _ = self.commands.send(Command::Fetch(Fetch::News, home::news_request()));
        }
    }

    fn news_page(&mut self, ui: &mut Ui, s: &State) {
        title(ui, "Nouveautés", 32.0);
        let Some(news) = &s.news else { ui.label(RichText::new("Chargement…").color(MUTED)); return };
        if news.is_empty() { ui.label(RichText::new("Rien de neuf chez les artistes suivis.").color(MUTED)); }
        for card in news.iter() { self.row(ui, card); }
    }

    fn discography_page(&mut self, ui: &mut Ui, s: &State) {
        let accent = self.accent();
        if chip(ui, "‹ Retour", false, accent) { self.page = Page::Artist; }
        title(ui, "Discographie", 32.0);
        let Some(all) = &s.discography else { ui.label(RichText::new("Chargement…").color(MUTED)); return };
        if all.is_empty() { ui.label(RichText::new("Rien à afficher ici.").color(MUTED)); }
        for card in all.iter() { self.row(ui, card); }
    }

    fn filters(&mut self, ui: &mut Ui) {
        for (facet, label) in FILTERS {
            let on = self.facet == facet;
            // Immersive picks in white, Classic in its accent.
            let fill = if self.settings.classic { self.accent() } else { TEXT };
            if chip(ui, label, on, fill) && !on {
                self.facet = facet;
                let _ = self.commands.send(Command::Fetch(Fetch::Home, home::home_request(facet)));
            }
        }
    }

    fn home(&mut self, ui: &mut Ui, s: &State) {
        let Some(home) = &s.home else { ui.add_space(40.0); ui.label(RichText::new(&s.status).color(MUTED)); return };
        if self.settings.classic {
            ui.horizontal(|ui| { self.avatar(ui); ui.add_space(6.0); self.filters(ui); self.bell(ui); });
        } else {
            ui.horizontal(|ui| {
                title(ui, if home.greeting.is_empty() { "Accueil" } else { &home.greeting }, 32.0);
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| { ui.add_space(8.0); self.avatar(ui); self.bell(ui); });
            });
            ui.add_space(4.0);
            ui.horizontal(|ui| self.filters(ui));
        }
        ui.add_space(12.0);
        // The first shelf, untitled by Spotify, is the grid of shortcuts.
        let grid = home.shelves.first().is_some_and(|f| f.title.is_empty());
        if grid { self.tiles(ui, &home.shelves[0].cards); }
        for (n, shelf) in home.shelves.iter().enumerate().skip(grid as usize) { self.shelf(ui, n, shelf); }
    }

    fn search(&mut self, ui: &mut Ui, s: &State) {
        title(ui, if self.settings.classic { "Rechercher" } else { "Recherche" }, 32.0);
        ui.add_space(8.0);
        // Classic's field is white, Immersive's a raised grey.
        let classic = self.settings.classic;
        let field = ui.scope(|ui| {
            let visuals = ui.visuals_mut();
            visuals.extreme_bg_color = if classic { TEXT } else { RAISED };
            if classic { visuals.override_text_color = Some(Color32::BLACK); }
            ui.add(egui::TextEdit::singleline(&mut self.term).hint_text("Que souhaitez-vous écouter ?")
                .font(plain(16.0)).margin(vec2(14.0, 11.0)).desired_width(ui.available_width().min(560.0)))
        }).inner;
        if self.focus_search { field.request_focus(); self.focus_search = false; }
        if field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) && !self.term.trim().is_empty() {
            self.run_search();
        }
        if self.term.trim().is_empty() {
            self.recent_searches(ui);
            return self.browse(ui, s);
        }
        let Some(found) = &s.found else { return };
        if found.is_empty() { ui.label("Aucun résultat."); }
        let accent = self.accent();
        ui.add_space(8.0);
        ui.horizontal_wrapped(|ui| for (kind, label) in [("", "Tout"), ("Titres", "Titres"), ("Artistes", "Artistes"), ("Albums", "Albums"), ("Playlists", "Playlists")] {
            if chip(ui, label, self.search_kind == kind, accent) { self.search_kind = kind; }
        });
        let only = self.search_kind;
        if !only.is_empty() {
            for card in found.iter().filter(|f| f.title == only).flat_map(|f| &f.cards) { self.row(ui, card); }
            return;
        }
        for (n, shelf) in found.iter().enumerate() {
            if shelf.title != "Titres" { self.shelf(ui, 100 + n, shelf); continue; }
            ui.add_space(16.0);
            title(ui, &shelf.title, 22.0);
            for card in shelf.cards.iter().take(6) { self.row(ui, card); }
        }
    }

    fn run_search(&mut self) {
        let words = self.term.trim().to_string();
        settings::remember(&mut self.settings.searches, &words);
        self.settings.save(&self.settings_file);
        let _ = self.commands.send(Command::Fetch(Fetch::Search, home::search_request(&words)));
    }

    fn recent_searches(&mut self, ui: &mut Ui) {
        if self.settings.searches.is_empty() { return; }
        let accent = self.accent();
        ui.add_space(16.0);
        title(ui, "Recherches récentes", 20.0);
        ui.horizontal_wrapped(|ui| {
            for words in self.settings.searches.clone() {
                if chip(ui, &words, false, accent) { self.term = words; self.run_search(); }
            }
            if ui.add(egui::Button::new(RichText::new("Effacer").color(MUTED)).frame(false)).clicked() {
                self.settings.searches.clear();
                self.settings.save(&self.settings_file);
            }
        });
    }

    fn browse(&mut self, ui: &mut Ui, s: &State) {
        // Asked once the player is there, and again while nothing came.
        if s.ready && s.categories.as_ref().is_none_or(|c| c.is_empty()) && self.browse_asked.is_none_or(|t| t.elapsed().as_secs() > 15) {
            self.browse_asked = Some(std::time::Instant::now());
            let _ = self.commands.send(Command::Fetch(Fetch::Categories, home::categories_request()));
        }
        let Some(all) = &s.categories else { return };
        if all.is_empty() { return; }
        ui.add_space(16.0);
        title(ui, "Parcourir tout", 20.0);
        ui.add_space(8.0);
        let across = ((ui.available_width() / 230.0) as usize).clamp(2, 4);
        let width = (ui.available_width() - 10.0 * (across - 1) as f32) / across as f32;
        for chunk in all.chunks(across) {
            ui.horizontal(|ui| {
                for card in chunk {
                    let (space, response) = ui.allocate_exact_size(vec2(width, 100.0), Sense::click());
                    if ui.is_rect_visible(space) {
                        let colour = Color32::from_hex(&card.subtitle).unwrap_or(RAISED);
                        ui.painter().rect_filled(space, 8.0, colour);
                        self.picture(ui, Rect::from_min_size(space.right_bottom() - vec2(78.0, 78.0), vec2(72.0, 72.0)), &card.image, 4.0);
                        lines(ui, space.min + vec2(12.0, 12.0), width - 96.0, &card.title, bold(17.0), TEXT);
                    }
                    if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
                        self.state.lock().unwrap().category = None;
                        let _ = self.commands.send(Command::Fetch(Fetch::Category, home::category_request(&card.uri)));
                        self.page = Page::Category;
                    }
                }
            });
            ui.add_space(6.0);
        }
    }

    fn category_page(&mut self, ui: &mut Ui, s: &State) {
        let accent = self.accent();
        if chip(ui, "‹ Retour", false, accent) { self.page = Page::Search; }
        let Some(page) = &s.category else { ui.label(RichText::new("Chargement…").color(MUTED)); return };
        title(ui, &page.greeting, 32.0);
        if page.shelves.is_empty() { ui.label(RichText::new("Rien à afficher ici.").color(MUTED)); }
        for (n, shelf) in page.shelves.iter().enumerate() { self.shelf(ui, 300 + n, shelf); }
    }

    /** "Follow" an artist, "Save" an album or a podcast: the same list as the likes. */
    pub fn save_chip(&mut self, ui: &mut Ui, s: &State, uri: &str, no: &str, yes: &str) {
        if !self.checked.contains(uri) { self.ask_liked(vec![uri.to_string()]); }
        let on = s.liked.contains(uri);
        let accent = self.accent();
        if chip(ui, if on { yes } else { no }, on, accent) { self.like(uri); }
    }

    fn library(&mut self, ui: &mut Ui, s: &State) {
        ui.horizontal(|ui| {
            self.avatar(ui);
            title(ui, if self.settings.classic { "Bibliothèque" } else { "Votre bibliothèque" }, if self.settings.classic { 22.0 } else { 28.0 });
        });
        ui.add_space(8.0);
        let accent = self.accent();
        ui.horizontal_wrapped(|ui| {
            for (kind, label) in [("", "Tout"), (":playlist:", "Playlists"), (":artist:", "Artistes"), (":album:", "Albums"), (":show:", "Podcasts")] {
                if chip(ui, label, self.filter == kind, accent) { self.filter = kind; }
            }
        });
        ui.add_space(10.0);
        self.library_links(ui);
        ui.add_space(6.0);
        // Asked once the player is there, and again while no answer came.
        if s.ready && self.library_asked.is_none_or(|t| s.library.is_none() && t.elapsed().as_secs() > 15) {
            self.library_asked = Some(std::time::Instant::now());
            let folder = s.folder.clone();
            let _ = self.commands.send(Command::Fetch(Fetch::Library(folder.clone(), 0), home::library_request(&folder, 0)));
        }
        if !s.folder.is_empty() {
            ui.horizontal(|ui| {
                if chip(ui, "‹ Bibliothèque", false, accent) { self.enter_folder("", ""); }
                title(ui, &self.folder_name, 20.0);
            });
        }
        let Some(rows) = &s.library else { ui.label(if s.ready { "Chargement…" } else { &s.status }); return };
        ui.horizontal(|ui| {
            ui.add(egui::TextEdit::singleline(&mut self.library_find).hint_text("Rechercher dans la bibliothèque").margin(vec2(12.0, 7.0)).desired_width(280.0));
            if chip(ui, if self.library_az { "A → Z" } else { "Récents" }, false, accent) { self.library_az = !self.library_az; }
        });
        ui.add_space(6.0);
        let (kind, words) = (self.filter, self.library_find.trim().to_lowercase());
        let mut shown: Vec<&Card> = rows.iter().filter(|c| c.uri.contains(kind) && c.title.to_lowercase().contains(&words)).collect();
        if self.library_az { shown.sort_by_cached_key(|c| c.title.to_lowercase()); }
        // A stable sort: the pinned come first, each group keeping its order.
        shown.sort_by_key(|c| !self.settings.pinned.contains(&c.uri));
        for card in shown { self.row(ui, card); }
        // The next page, once the last one is in.
        if let Some(next) = s.library_more {
            if self.library_paged != next {
                self.library_paged = next;
                let folder = s.folder.clone();
                let _ = self.commands.send(Command::Fetch(Fetch::Library(folder.clone(), next), home::library_request(&folder, next)));
            }
        }
    }

    /** One song of a list: cover (or its number), names, heart, length. True when clicked. */
    pub fn song_row(&mut self, ui: &mut Ui, t: &Track, number: Option<usize>, liked: bool, playing: bool) -> bool {
        let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 60.0), Sense::click());
        if !ui.is_rect_visible(space) { return false; }
        if response.hovered() { ui.painter().rect_filled(space, 10.0, Color32::from_white_alpha(14)); }
        let left = match number {
            Some(n) => {
                ui.painter().text(pos2(space.left() + 12.0, space.center().y), Align2::CENTER_CENTER, n.to_string(), plain(16.0), if playing { self.accent() } else { MUTED });
                space.left() + 36.0
            }
            None => {
                self.picture(ui, Rect::from_min_size(space.min + vec2(0.0, 4.0), vec2(52.0, 52.0)), &t.image, 6.0);
                space.left() + 64.0
            }
        };
        let room = space.right() - left - 120.0;
        line(ui, pos2(left, space.top() + 11.0), room, &t.title, plain(16.0), if playing { self.accent() } else { TEXT });
        line(ui, pos2(left, space.top() + 33.0), room, &t.artists, plain(14.0), MUTED);
        ui.painter().text(space.right_center() - vec2(8.0, 0.0), Align2::RIGHT_CENTER, clock(t.ms as f64), plain(12.0), MUTED);
        let heart = Rect::from_center_size(space.right_center() - vec2(72.0, 0.0), vec2(34.0, 34.0));
        let touch = ui.interact(heart, ui.id().with(("heart", &t.uri, &t.uid)), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
        look::draw(ui, if liked { Icon::HeartFull } else { Icon::Heart }, heart.center(), 18.0, if liked { self.accent() } else { MUTED });
        if touch.clicked() { self.like(&t.uri); }
        let open = self.list.as_ref().map(|c| c.uri.clone()).filter(|u| self.page == Page::List && u.contains(":playlist:") && !t.uid.is_empty());
        let hidden = self.settings.hidden.contains(&t.uri);
        if hidden { ui.painter().rect_filled(space, 10.0, self.page_fill().gamma_multiply(0.65)); }
        let mut go = None;
        response.context_menu(|ui| {
            let playlists: Vec<(String, String)> = self.state.lock().unwrap().library.as_deref().into_iter().flatten()
                .filter(|c| c.uri.contains(":playlist:")).map(|c| (c.uri.clone(), c.title.clone())).collect();
            if !t.artist_uri.is_empty() && ui.button("Aller à l’artiste").clicked() { go = Some((t.artist_uri.clone(), t.artists.clone())); ui.close_menu(); }
            if !t.album_uri.is_empty() && ui.button("Aller à l’album").clicked() { go = Some((t.album_uri.clone(), t.album.clone())); ui.close_menu(); }
            if ui.button(if hidden { "Ne plus masquer" } else { "Masquer ce titre" }).clicked() {
                if hidden { self.settings.hidden.retain(|u| u != &t.uri); } else { self.settings.hidden.push(t.uri.clone()); }
                self.settings.save(&self.settings_file);
                ui.close_menu();
            }
            if self.page == Page::Queue && ui.button("Retirer de la file").clicked() {
                self.call("queue.remove", json!({ "items": [{ "uri": t.uri, "uid": t.uid }] }));
                let _ = self.commands.send(Command::Fetch(Fetch::Queue, json!({})));
                ui.close_menu();
            }
            if let Some(link) = link(&t.uri) { if ui.button("Copier le lien").clicked() { ui.ctx().copy_text(link); ui.close_menu(); } }
            if ui.button("Ajouter à la file d’attente").clicked() { self.call("queue.add", json!({ "uris": [t.uri] })); ui.close_menu(); }
            ui.menu_button("Ajouter à une playlist", |ui| {
                if playlists.is_empty() { ui.label("Ouvre d’abord la Bibliothèque"); }
                for (uri, name) in &playlists {
                    if ui.button(name).clicked() {
                        let _ = self.commands.send(Command::Change(crate::extra::add_to_playlist(uri, &t.uri), "gql.query", "Titre ajouté"));
                        ui.close_menu();
                    }
                }
            });
            if let Some(playlist) = &open {
                if ui.button("Retirer de cette playlist").clicked() {
                    let _ = self.commands.send(Command::Change(crate::extra::remove_from_playlist(playlist, &t.uid), "gql.query", "Titre retiré"));
                    let mut s = self.state.lock().unwrap();
                    if let Some(tracks) = s.tracks.as_mut() { std::sync::Arc::make_mut(tracks).retain(|x| x.uid != t.uid); }
                    ui.close_menu();
                }
            }
        });
        let clicked = response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() && !touch.clicked();
        if let Some((uri, name)) = go {
            self.choose(&Card { play: json!({ "contextUri": uri }), uri, title: name, subtitle: t.artists.clone(), image: t.image.clone() });
        }
        clicked
    }

    /** A playlist or an album: the sleeve and its words centred, the two large buttons, then the songs. */
    fn list_page(&mut self, ui: &mut Ui, s: &State) {
        let Some(card) = self.list.clone() else { return };
        let accent = self.accent();
        if chip(ui, "‹ Retour", false, accent) { self.page = self.back; }
        let album = card.uri.contains(":album:");
        ui.vertical_centered(|ui| {
            let (space, _) = ui.allocate_exact_size(vec2(230.0, 230.0), Sense::hover());
            self.picture(ui, space, &card.image, 12.0);
            ui.add_space(16.0);
            title(ui, &card.title, 26.0);
            if !card.subtitle.is_empty() { ui.label(RichText::new(&card.subtitle).font(plain(16.0)).color(accent)); }
            ui.add_space(14.0);
            let (row, _) = ui.allocate_exact_size(vec2(374.0, 44.0), Sense::hover());
            for (i, (icon, label, shuffle)) in [(Icon::Play, "Lire", false), (Icon::Shuffle, "Aléatoire", true)].into_iter().enumerate() {
                let spot = Rect::from_min_size(row.min + vec2(i as f32 * 192.0, 0.0), vec2(182.0, 44.0));
                if look::wide_button(ui, spot, icon, label, accent) {
                    self.call("player.setShuffle", json!({ "on": shuffle }));
                    self.call("player.play", json!({ "contextUri": card.uri }));
                }
            }
            if let Some(tracks) = s.tracks.as_ref().filter(|t| !t.is_empty()) {
                ui.add_space(8.0);
                if chip(ui, "Ajouter à la file d’attente", false, accent) {
                    // shortcut: the first hundred only, what one request takes.
                    let uris: Vec<&str> = tracks.iter().take(100).map(|t| t.uri.as_str()).collect();
                    self.call("queue.add", json!({ "uris": uris }));
                }
            }
            if album || card.uri.contains(":show:") {
                ui.add_space(8.0);
                self.save_chip(ui, s, &card.uri, "Ajouter à la bibliothèque", "Dans la bibliothèque");
            }
            if card.uri.contains(":playlist:") {
                ui.add_space(8.0);
                match self.renaming.take() {
                    None => if chip(ui, "Renommer", false, accent) { self.renaming = Some(card.title.clone()); },
                    Some(mut name) => {
                        let field = ui.add(egui::TextEdit::singleline(&mut name).margin(vec2(12.0, 7.0)).desired_width(280.0));
                        let enter = field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
                        let ok = chip(ui, "Enregistrer le nom", false, accent) || enter;
                        if ok && !name.trim().is_empty() {
                            let request = crate::extra::service("PlaylistAPI", "updateDetails", json!([card.uri, { "name": name.trim() }]));
                            let _ = self.commands.send(Command::Change(request, "service.call", "Playlist renommée"));
                            if let Some(list) = &mut self.list { list.title = name.trim().to_string(); }
                            self.library_asked = None;
                        } else if !chip(ui, "Annuler", false, accent) { self.renaming = Some(name); }
                    }
                }
            }
            // Asked twice: there is no way back from here.
            if card.uri.contains(":playlist:") {
                ui.add_space(8.0);
                let sure = self.deleting.as_deref() == Some(card.uri.as_str());
                let label = if sure { "Confirmer la suppression" } else { "Supprimer de la bibliothèque" };
                if ui.add(egui::Button::new(RichText::new(label).size(12.0).color(MUTED)).frame(false)).clicked() {
                    if sure {
                        let _ = self.commands.send(Command::Change(crate::extra::leave_playlist(&card.uri), "service.call", "Playlist retirée de la bibliothèque"));
                        (self.deleting, self.library_asked, self.page) = (None, None, Page::Library);
                    } else { self.deleting = Some(card.uri.clone()); }
                }
            }
        });
        ui.add_space(12.0);
        let Some(tracks) = &s.tracks else { ui.label(RichText::new("Chargement…").color(MUTED)); return };
        if tracks.is_empty() { ui.label(RichText::new("Rien à afficher ici.").color(MUTED)); }
        let new: Vec<String> = tracks.iter().filter(|t| !self.checked.contains(&t.uri)).take(50).map(|t| t.uri.clone()).collect();
        self.ask_liked(new);
        if !tracks.is_empty() {
            let more = if s.more.is_some() { " et plus" } else { "" };
            ui.label(RichText::new(format!("{} titres{more} · {}", tracks.len(), long(tracks.iter().map(|t| t.ms).sum()))).color(MUTED));
            ui.add_space(4.0);
        }
        if tracks.len() > 8 {
            ui.add(egui::TextEdit::singleline(&mut self.find).hint_text("Rechercher dans la liste").margin(vec2(12.0, 7.0)).desired_width(280.0));
            ui.add_space(6.0);
        }
        if tracks.len() > 1 {
            ui.horizontal_wrapped(|ui| for (i, name) in ORDERS.iter().enumerate() {
                if chip(ui, name, self.order == i, accent) { self.order = i; }
            });
            ui.add_space(6.0);
        }
        let words = self.find.trim().to_lowercase();
        // shortcut: the order is the screen's only; Spotify still goes on in the list's own order.
        for i in ordered(tracks, self.order) {
            let t = &tracks[i];
            if !matches(t, &words) { continue; }
            if self.song_row(ui, t, album.then_some(i + 1), s.liked.contains(&t.uri), t.uri == s.uri) {
                self.call("player.play", json!({ "contextUri": card.uri, "trackUri": t.uri }));
            }
        }
        // The next page, once the last one is in.
        if let Some(next) = s.more { if self.asked_more != Some(next) { self.ask_tracks(next); } }
    }

    fn queue_page(&mut self, ui: &mut Ui, s: &State) {
        title(ui, "File d’attente", 32.0);
        let Some(queue) = &s.queue else { ui.label(RichText::new("Chargement…").color(MUTED)); return };
        if let Some(now) = &queue.current {
            ui.add_space(10.0);
            title(ui, "En cours", 20.0);
            self.song_row(ui, now, None, s.liked.contains(&now.uri), true);
        }
        ui.add_space(10.0);
        title(ui, "À suivre", 20.0);
        let accent = self.accent();
        if !queue.next.is_empty() && chip(ui, "Vider la file", false, accent) {
            self.call("queue.clear", json!({}));
            let _ = self.commands.send(Command::Fetch(Fetch::Queue, json!({})));
        }
        for t in &queue.next {
            if self.song_row(ui, t, None, s.liked.contains(&t.uri), false) { self.call("queue.skipTo", json!({ "uri": t.uri, "uid": t.uid })); }
        }
    }

    fn lyrics_page(&mut self, ui: &mut Ui, s: &State) {
        title(ui, if s.title.is_empty() { "Paroles" } else { &s.title }, 22.0);
        ui.label(RichText::new(&s.artists).color(MUTED));
        ui.add_space(16.0);
        let Some((uri, words)) = s.lyrics.as_ref().filter(|(uri, _)| *uri == s.uri) else {
            ui.label(RichText::new(if s.uri.is_empty() { "Rien en lecture" } else { "Recherche des paroles…" }).color(MUTED));
            return;
        };
        if words.lines.is_empty() { ui.label(RichText::new("Pas de paroles pour ce titre.").color(MUTED)); return; }
        let now = s.position_now() as u64;
        let current = if words.synced { words.lines.iter().rposition(|(at, _)| *at <= now) } else { None };
        let accent = self.accent();
        if chip(ui, "Copier les paroles", false, accent) { ui.ctx().copy_text(words.lines.iter().map(|(_, l)| l.as_str()).collect::<Vec<_>>().join("\n")); }
        ui.spacing_mut().item_spacing.y = 14.0;
        for (i, (at, text)) in words.lines.iter().enumerate() {
            let color = if !words.synced || current == Some(i) { TEXT } else { Color32::from_white_alpha(90) };
            let shown = ui.add(egui::Label::new(RichText::new(if text.is_empty() { "♪" } else { text }).font(bold(26.0)).color(color)).sense(Sense::click()).wrap());
            if words.synced && shown.clicked() { self.call("player.seek", json!({ "positionMs": at })); }
            // Followed as the song goes: the line being sung is brought to the middle once.
            if current == Some(i) && self.lyrics_line != Some((uri.clone(), i)) {
                self.lyrics_line = Some((uri.clone(), i));
                shown.scroll_to_me(Some(egui::Align::Center));
            }
        }
        ui.label(RichText::new("Paroles : LRCLIB").size(11.0).color(MUTED));
    }

    /** A titled card of settings, as the phone groups them. */
    fn group(ui: &mut Ui, name: &str, inside: impl FnOnce(&mut Ui)) {
        ui.add_space(14.0);
        ui.label(RichText::new(name).font(bold(14.0)).color(MUTED));
        ui.add_space(4.0);
        egui::Frame::new().fill(RAISED).corner_radius(14.0).inner_margin(14.0).show(ui, |ui| {
            ui.set_width(ui.available_width());
            ui.spacing_mut().item_spacing = vec2(8.0, 10.0);
            inside(ui);
        });
    }

    fn settings_page(&mut self, ui: &mut Ui) {
        let before = self.settings.clone();
        let accent = self.accent();
        title(ui, "Paramètres", 32.0);
        Self::group(ui, "Apparence", |ui| {
            look::switch(ui, &mut self.settings.classic, "Affichage Classique", "Les barres, la police et les couleurs du mode Classique", accent);
            ui.label(RichText::new("Fond").font(plain(16.0)));
            ui.horizontal_wrapped(|ui| for (i, (name, _)) in THEMES.iter().enumerate() { if chip(ui, name, self.settings.theme == i, accent) { self.settings.theme = i; } });
            ui.label(RichText::new("Couleur d’accentuation").font(plain(16.0)));
            ui.horizontal_wrapped(|ui| for (i, (name, _)) in ACCENTS.iter().enumerate() { if chip(ui, name, self.settings.accent == i, accent) { self.settings.accent = i; } });
            ui.label(RichText::new("Taille de l’affichage").font(plain(16.0)));
            ui.horizontal_wrapped(|ui| for (zoom, name) in [(0.8, "Très petite"), (0.9, "Petite"), (1.0, "Normale"), (1.2, "Grande")] {
                if chip(ui, name, self.settings.zoom == zoom, accent) { self.settings.zoom = zoom; }
            });
        });
        Self::group(ui, "Lecture", |ui| {
            look::switch(ui, &mut self.settings.keep_volume, "Retenir le volume", "Le même à la prochaine ouverture", accent);
            look::switch(ui, &mut self.settings.resume, "Reprendre la lecture", "Le titre laissé repart à l’ouverture", accent);
            if look::switch(ui, &mut self.autostart, "Lancer au démarrage", "Avec Windows", accent) {
                settings::set_start_with_windows(self.autostart);
                self.autostart = settings::starts_with_windows();
            }
            ui.label(RichText::new("Qualité du streaming").font(plain(16.0)));
            ui.horizontal_wrapped(|ui| for (i, (name, level)) in QUALITIES.iter().enumerate() {
                if chip(ui, name, self.settings.quality == i, accent) { self.settings.quality = i; self.call("player.setAudioQuality", json!({ "level": level })); }
            });
        });
        Self::group(ui, "Mémoire", |ui| {
            look::switch(ui, &mut self.settings.trim, "Alléger la mémoire en pause", "Windows reprend ce que Chrome n’utilise pas", accent);
            ui.label(RichText::new("Limite de mémoire du lecteur").font(plain(16.0)));
            ui.horizontal_wrapped(|ui| for cap in settings::CAPS {
                let name = if cap == 0 { "Aucune".to_string() } else { format!("{cap} Mo") };
                if chip(ui, &name, self.settings.cap == cap, accent) { self.settings.cap = cap; }
            });
            ui.label(RichText::new("Plus la limite est basse, plus le processeur et le disque travaillent. Si le son accroche, remonte-la.").color(MUTED));
            if self.settings.trim { look::switch(ui, &mut self.settings.trim_playing, "Aussi pendant la musique", "Chiffre plus bas mais instable, plus de processeur et de disque", accent); }
            look::switch(ui, &mut self.settings.keep_ready, "Garder le lecteur prêt", "La croix réduit Melodix : il reste prêt, et garde sa mémoire", accent);
            if self.settings.keep_ready && chip(ui, "Quitter Melodix", false, accent) {
                self.quitting = true;
                ui.ctx().send_viewport_cmd(egui::ViewportCommand::Close);
            }
            look::switch(ui, &mut self.settings.free_memory, "Mettre le lecteur en veille", "Après 10 minutes sans musique, Chrome est fermé", accent);
            let s = self.state.lock().unwrap();
            let (asleep, idle) = (s.asleep, s.ready && s.paused);
            drop(s);
            if asleep { ui.label(RichText::new("Le lecteur est en veille : lance un titre pour le réveiller.").color(MUTED)); }
            else if idle && chip(ui, "Libérer la mémoire maintenant", false, accent) { let _ = self.commands.send(Command::Sleep); }
        });
        Self::group(ui, "Minuterie de sommeil", |ui| {
            ui.horizontal_wrapped(|ui| for (minutes, name) in [(0, "Désactivée"), (15, "15 min"), (30, "30 min"), (60, "1 h")] {
                if chip(ui, name, minutes == 0 && self.sleep.is_none() && !self.stop_after, accent) { self.sleep_in(minutes); }
            });
            if chip(ui, "À la fin du titre", self.stop_after, accent) { self.sleep = None; self.stop_after = !self.stop_after; }
            if let Some(at) = self.sleep {
                let left = at.saturating_duration_since(std::time::Instant::now()).as_secs();
                ui.label(format!("La musique s’arrêtera dans {} min {:02} s", left / 60, left % 60));
            }
        });
        Self::group(ui, "Raccourcis", |ui| {
            for (keys, what) in [("Espace", "Lecture ou pause"), ("Ctrl + Gauche / Droite", "Titre précédent ou suivant"), ("Ctrl + Haut / Bas", "Volume"),
                ("Ctrl + S", "Aléatoire"), ("Ctrl + R", "Répétition"), ("Ctrl + F", "Rechercher"), ("Ctrl + M", "Couper le son"), ("F11", "Plein écran sans barre de titre"), ("Alt + Gauche, Échap", "Page précédente")] {
                ui.horizontal(|ui| { ui.label(RichText::new(keys).color(accent)); ui.label(what); });
            }
        });
        Self::group(ui, "Diagnostic", |ui| {
            if chip(ui, "Copier le rapport", false, accent) {
                let log = std::fs::read_to_string(crate::cdp::home().join("rust.log")).unwrap_or_default();
                let lines: Vec<&str> = log.lines().rev().take(100).collect();
                ui.ctx().copy_text(format!("Melodix (Rust) {}\n{}", env!("CARGO_PKG_VERSION"), lines.into_iter().rev().collect::<Vec<_>>().join("\n")));
            }
            ui.label(RichText::new("Les derniers refus de Spotify et erreurs, à coller dans un message.").color(MUTED));
        });
        Self::group(ui, "Sauvegarde", |ui| {
            if chip(ui, "Copier mes réglages", false, accent) { ui.ctx().copy_text(self.settings.text()); }
            ui.add(egui::TextEdit::singleline(&mut self.backup).hint_text("Colle ici une sauvegarde").margin(vec2(12.0, 7.0)).desired_width(320.0));
            if let Some(found) = settings::Settings::restore(&self.backup) {
                // The window stays where it is on this computer.
                if chip(ui, "Restaurer", true, accent) { self.settings = settings::Settings { window: self.settings.window, ..found }; self.backup.clear(); }
            } else if !self.backup.is_empty() { ui.label(RichText::new("Ce texte n’est pas une sauvegarde de Melodix.").color(MUTED)); }
        });
        Self::group(ui, "Compte", |ui| {
            if chip(ui, "Se déconnecter de Spotify", false, accent) { let _ = self.commands.send(Command::SignOut); }
        });
        Self::group(ui, "À propos", |ui| {
            ui.label(format!("Melodix (Rust) {} · GPL-3.0, d’après Myspoti", env!("CARGO_PKG_VERSION")));
            ui.hyperlink_to("Code source", "https://github.com/Souxch06/Melodix");
        });
        if self.settings != before {
            self.apply_look(ui.ctx());
            self.settings.save(&self.settings_file);
        }
    }

    pub fn shortcuts(&mut self, ctx: &egui::Context, s: &State) {
        // Not while a field is typed in.
        if ctx.wants_keyboard_input() { return; }
        let pressed = |key| ctx.input(|i| i.key_pressed(key) && i.modifiers.command);
        if ctx.input(|i| i.key_pressed(egui::Key::Space) && !i.modifiers.command) { self.play_or_stop(s); }
        if pressed(egui::Key::ArrowRight) { self.skip(true); }
        if pressed(egui::Key::ArrowLeft) { self.skip(false); }
        // Alt+Left goes back a page: see navigate().
        if pressed(egui::Key::ArrowUp) { self.set_volume(self.volume + 0.05); }
        if pressed(egui::Key::ArrowDown) { self.set_volume(self.volume - 0.05); }
        if pressed(egui::Key::S) { self.call("player.setShuffle", json!({ "on": !s.shuffle })); }
        if pressed(egui::Key::R) { self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 })); }
        if pressed(egui::Key::F) { self.open(Page::Search); }
        if pressed(egui::Key::M) { self.mute(); }
        if ctx.input(|i| i.key_pressed(egui::Key::F11)) {
            let full = ctx.input(|i| i.viewport().fullscreen == Some(true));
            ctx.send_viewport_cmd(egui::ViewportCommand::Fullscreen(!full));
        }
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_list_is_put_in_order() {
        let t = |title: &str, ms| crate::detail::Track { title: title.into(), ms, ..Default::default() };
        let tracks = [t("b", 1), t("C", 3), t("a", 2)];
        assert_eq!((super::ordered(&tracks, 0), super::ordered(&tracks, 1), super::ordered(&tracks, 4)), (vec![0, 1, 2], vec![2, 0, 1], vec![0, 2, 1]));
    }

    #[test]
    fn links_and_lengths_are_written() {
        assert_eq!(super::link("spotify:album:1").as_deref(), Some("https://open.spotify.com/album/1"));
        assert!(super::link("spotify:local:x").is_none() && super::link("spotify:collection:tracks").is_none());
        assert_eq!((super::long(2_520_000).as_str(), super::long(3_900_000).as_str()), ("42 min", "1 h 05 min"));
    }

    #[test]
    fn a_list_is_searched_by_title_artist_and_album() {
        let t = crate::detail::Track { uri: String::new(), uid: String::new(), title: "Borderline".into(), artists: "Tame Impala".into(), album: "The Slow Rush".into(), image: String::new(), ms: 0, ..Default::default() };
        for words in ["", "border", "impala", "slow"] { assert!(super::matches(&t, words), "{words}"); }
        assert!(!super::matches(&t, "nirvana"));
    }
}
