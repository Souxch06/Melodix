//! The screens, laid out as the phone's: floating bars in Immersive, docked ones in Classic.

use crate::cdp::{Command, Fetch};
use crate::detail::{self, Track};
use crate::home::{self, Card};
use crate::look::{self, bold, chip, line, plain, Icon, MUTED, TEXT};
use crate::settings::{self, ACCENTS, QUALITIES, THEMES};
use crate::{App, Page, State};
use eframe::egui::{self, pos2, vec2, Align2, Color32, Rect, RichText, Sense, Stroke, StrokeKind, Ui};
use serde_json::json;

const CARD: f32 = 188.0;
const SURFACE: Color32 = Color32::from_rgb(32, 32, 36);
/** What a page leaves free at its end, under the floating bars. */
const ROOM: f32 = 170.0;
const TABS: [(Page, Icon, &str); 3] = [(Page::Home, Icon::Home, "Accueil"), (Page::Library, Icon::Library, "Bibliothèque"), (Page::Settings, Icon::Settings, "Paramètres")];

fn clock(ms: f64) -> String { let s = (ms / 1000.0).max(0.0) as u64; format!("{}:{:02}", s / 60, s % 60) }

fn title(ui: &mut Ui, text: &str, size: f32) { ui.label(RichText::new(text).font(bold(size)).color(TEXT)); }

impl App {
    pub fn accent(&self) -> Color32 { let [r, g, b] = ACCENTS[self.settings.accent].1; Color32::from_rgb(r, g, b) }

    pub fn apply_look(&self, ctx: &egui::Context) {
        let mut look = egui::Visuals::dark();
        look.panel_fill = Color32::from_gray(THEMES[self.settings.theme].1);
        look.selection.bg_fill = self.accent().gamma_multiply(0.6);
        look.hyperlink_color = self.accent();
        look.widgets.inactive.corner_radius = 8.0.into();
        ctx.set_visuals(look);
        ctx.set_zoom_factor(self.settings.zoom);
        ctx.style_mut(|s| s.spacing.item_spacing = vec2(10.0, 6.0));
        look::fonts(ctx, self.settings.classic);
    }

    pub fn call(&self, method: &'static str, args: serde_json::Value) { let _ = self.commands.send(Command::Call(method, args)); }

    pub fn open(&mut self, page: Page) {
        self.page = page;
        // Read again at each visit.
        if page == Page::Library { self.library_asked = None; }
        if page == Page::Settings { self.autostart = settings::starts_with_windows(); }
        if page == Page::Search { self.focus_search = true; }
    }

    pub fn set_volume(&mut self, level: f32) {
        self.volume = level.clamp(0.0, 1.0);
        self.settings.volume = self.volume;
        self.call("volume.set", json!({ "level": self.volume }));
    }

    pub fn toggle_play(&self, s: &State) { self.call(if s.paused { "player.resume" } else { "player.pause" }, json!({})); }

    /** The mini player and the tab bar, over the page. */
    pub fn bars(&mut self, ctx: &egui::Context, s: &State) {
        let classic = self.settings.classic;
        let screen = ctx.screen_rect().width();
        let width = if classic { screen } else { (screen - 24.0).min(760.0) };
        egui::Area::new("bars".into()).anchor(Align2::CENTER_BOTTOM, vec2(0.0, if classic { 0.0 } else { -12.0 })).show(ctx, |ui| {
            ui.set_width(width);
            self.mini_player(ui, s, width);
            ui.add_space(8.0);
            self.tab_bar(ui, width);
        });
    }

    fn capsule(&self, ui: &Ui, rect: Rect) {
        if self.settings.classic { ui.painter().rect_filled(rect, 8.0, Color32::from_rgb(42, 42, 42)); return; }
        ui.painter().rect(rect, rect.height().min(56.0_f32) / 2.0, Color32::from_rgba_unmultiplied(44, 44, 52, 238), Stroke::new(1.0_f32, Color32::from_white_alpha(30)), StrokeKind::Inside);
    }

    fn mini_player(&mut self, ui: &mut Ui, s: &State, width: f32) {
        let (rect, _) = ui.allocate_exact_size(vec2(width, 76.0), Sense::hover());
        let rect = if self.settings.classic { rect.shrink2(vec2(8.0, 0.0)) } else { rect };
        self.capsule(ui, rect);
        let cover = Rect::from_min_size(rect.min + vec2(14.0, 11.0), vec2(46.0, 46.0));
        ui.painter().rect_filled(cover, 8.0, Color32::from_gray(60));
        if let Some(picture) = self.covers.get(ui.ctx(), &s.image) { egui::Image::new(picture).corner_radius(8.0).paint_at(ui, cover); }
        // A local song or a station takes the capsule; a change just made is said there for a moment.
        let local = self.playing_item.as_ref().and_then(|(l, i)| l.get(*i)).map(|i| (i.title.clone(), i.detail.clone()));
        let notice = s.notice.as_ref().filter(|n| n.1.elapsed().as_secs() < 5).map(|n| n.0.clone());
        let name = local.as_ref().map_or(if s.title.is_empty() { "Rien en lecture" } else { &s.title }, |l| &l.0);
        let below = notice.as_deref().unwrap_or_else(|| local.as_ref().map_or(if s.title.is_empty() { &s.status } else { &s.artists }, |l| &l.1));
        let room = (rect.width() - 590.0).max(100.0);
        line(ui, cover.right_top() + vec2(12.0, 4.0), room, name, bold(15.0), TEXT);
        line(ui, cover.right_top() + vec2(12.0, 26.0), room, below, plain(13.0), MUTED);
        let controls = Rect::from_min_max(pos2(rect.right() - 500.0, rect.top() + 8.0), pos2(rect.right() - 8.0, rect.top() + 60.0));
        ui.allocate_new_ui(egui::UiBuilder::new().max_rect(controls).layout(egui::Layout::right_to_left(egui::Align::Center)), |ui| {
            ui.spacing_mut().item_spacing.x = 4.0;
            let accent = self.accent();
            let shade = |on: bool| if on { accent } else { MUTED };
            if ui.add(egui::Button::new(RichText::new("Mini").size(12.0).color(MUTED)).frame(false)).on_hover_text("Mini-lecteur").clicked() { self.set_mini(ui.ctx(), true); }
            if look::button(ui, Icon::Lyrics, 18.0, shade(self.page == Page::Lyrics), false).on_hover_text("Paroles").clicked() {
                self.page = Page::Lyrics;
                self.lyrics_line = None;
                self.ask_lyrics(s);
            }
            if look::button(ui, Icon::Queue, 18.0, shade(self.page == Page::Queue), false).on_hover_text("File d’attente").clicked() {
                self.page = Page::Queue;
                self.ask_queue();
            }
            let liked = s.liked.contains(&s.uri);
            if !s.uri.is_empty() && look::button(ui, if liked { Icon::HeartFull } else { Icon::Heart }, 18.0, shade(liked), false).on_hover_text("J’aime").clicked() {
                self.like(&s.uri);
            }
            if look::button(ui, Icon::Repeat, 18.0, shade(s.repeat > 0), s.repeat > 0).on_hover_text(["Répétition", "Tout répéter", "Ce titre en boucle"][s.repeat.min(2)]).clicked() {
                self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 }));
            }
            if look::button(ui, Icon::Next, 22.0, TEXT, false).clicked() {
                match self.playing_item.clone() { Some((l, i)) => self.play_item(l, i + 1), None => self.call("player.next", json!({})) }
            }
            // While a local song plays, this button stops it.
            let stop = self.playing_item.is_some();
            if look::button(ui, if stop || !s.paused { Icon::Pause } else { Icon::Play }, 26.0, TEXT, false).clicked() {
                if stop { self.stop_item(); } else { self.toggle_play(s); }
            }
            if look::button(ui, Icon::Previous, 22.0, TEXT, false).clicked() {
                match self.playing_item.clone() { Some((l, i)) => self.play_item(l, i.saturating_sub(1)), None => self.call("player.previous", json!({})) }
            }
            if look::button(ui, Icon::Shuffle, 18.0, shade(s.shuffle), s.shuffle).on_hover_text("Aléatoire").clicked() { self.call("player.setShuffle", json!({ "on": !s.shuffle })); }
            if width > 700.0 {
                ui.spacing_mut().slider_width = 70.0;
                let mut level = self.volume;
                if ui.add(egui::Slider::new(&mut level, 0.0..=1.0).show_value(false)).on_hover_text("Volume").changed() { self.set_volume(level); }
            }
        });
        // The thin progress line along the bottom of the capsule; a click or a drag seeks.
        let bar = Rect::from_min_max(pos2(rect.left() + 26.0, rect.bottom() - 12.0), pos2(rect.right() - 26.0, rect.bottom() - 9.0));
        let touch = ui.interact(bar.expand2(vec2(0.0, 6.0)), ui.id().with("seek"), Sense::click_and_drag());
        let length = s.duration.max(1.0);
        if let Some(p) = touch.interact_pointer_pos() { self.seeking = Some(((p.x - bar.left()) / bar.width()).clamp(0.0, 1.0) as f64 * length); }
        if let Some(at) = self.seeking {
            if touch.drag_stopped() || touch.clicked() { self.seeking = None; self.call("player.seek", json!({ "positionMs": at as u64 })); }
        }
        let at = self.seeking.unwrap_or_else(|| s.position_now());
        ui.painter().rect_filled(bar, 2.0, Color32::from_white_alpha(40));
        ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(bar.width() * (at / length) as f32, bar.height())), 2.0, TEXT);
        if touch.hovered() { touch.on_hover_text(format!("{} / {}", clock(at), clock(s.duration))); }
    }

    fn tab_bar(&mut self, ui: &mut Ui, width: f32) {
        let classic = self.settings.classic;
        let (rect, _) = ui.allocate_exact_size(vec2(width, 62.0), Sense::hover());
        let mut tabs: Vec<(Page, Icon, &str)> = TABS.to_vec();
        // Classic docks every tab, search among them; Immersive keeps search in its own circle.
        if classic { tabs.insert(1, (Page::Search, Icon::Search, "Rechercher")); }
        let pill = if classic {
            ui.painter().rect_filled(rect, 0.0, ui.visuals().panel_fill);
            Rect::from_center_size(rect.center(), vec2(width.min(600.0), 62.0))
        } else {
            let pill = Rect::from_min_size(pos2(rect.center().x - 260.0, rect.top()), vec2(448.0, 62.0));
            self.capsule(ui, pill);
            let circle = Rect::from_min_size(pill.right_top() + vec2(10.0, 0.0), vec2(62.0, 62.0));
            self.capsule(ui, circle);
            let touch = ui.interact(circle, ui.id().with("search"), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
            look::draw(ui, Icon::Search, circle.center(), 24.0, if self.page == Page::Search { self.accent() } else { MUTED });
            if touch.clicked() { self.open(Page::Search); }
            pill.shrink(6.0)
        };
        let each: f32 = pill.width() / tabs.len() as f32;
        for (i, (page, icon, label)) in tabs.into_iter().enumerate() {
            let cell = Rect::from_min_size(pos2(pill.left() + each * i as f32, pill.top()), vec2(each, pill.height()));
            let touch = ui.interact(cell, ui.id().with(label), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
            let chosen = self.page == page;
            if chosen && !classic { ui.painter().rect_filled(cell, cell.height() / 2.0, Color32::from_white_alpha(16)); }
            let color = if !chosen { MUTED } else if classic { TEXT } else { self.accent() };
            look::draw(ui, icon, cell.center() - vec2(0.0, 8.0), 22.0, color);
            ui.painter().text(cell.center() + vec2(0.0, 15.0), Align2::CENTER_CENTER, label, plain(11.0), color);
            if touch.clicked() { self.open(page); }
        }
    }

    pub fn central(&mut self, ctx: &egui::Context, s: &State) {
        let frame = egui::Frame::new().fill(ctx.style().visuals.panel_fill).inner_margin(egui::Margin { left: 24, right: 24, top: 14, bottom: 0 });
        egui::CentralPanel::default().frame(frame).show(ctx, |ui| {
            egui::ScrollArea::vertical().id_salt(self.page as u8).auto_shrink(false).show(ui, |ui| {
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
                }
                ui.add_space(ROOM);
            });
        });
    }

    fn play(&self, card: &Card) { self.call("player.play", card.play.clone()); }

    /** A playlist, an album and the liked songs open; the rest plays. */
    fn choose(&mut self, card: &Card) {
        if card.uri.contains(":artist:") { return self.open_artist(&card.uri); }
        if !detail::opens(&card.uri) { return self.play(card); }
        {
            let mut s = self.state.lock().unwrap();
            if s.opened != card.uri { (s.opened, s.tracks, s.more) = (card.uri.clone(), None, None); }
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

    fn like(&mut self, uri: &str) {
        let mut s = self.state.lock().unwrap();
        let liked = std::sync::Arc::make_mut(&mut s.liked);
        let on = !liked.remove(uri);
        if on { liked.insert(uri.to_string()); }
        drop(s);
        self.call(if on { "library.add" } else { "library.remove" }, json!({ "uris": [uri] }));
    }

    fn ask_queue(&self) { let _ = self.commands.send(Command::Fetch(Fetch::Queue, json!({}))); }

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
        if self.page == Page::Queue { self.ask_queue(); }
        if self.page == Page::Lyrics { self.ask_lyrics(s); }
    }

    /** One song of a list: cover, names, heart, length. True when clicked. */
    pub fn song_row(&mut self, ui: &mut Ui, t: &Track, liked: bool, playing: bool) -> bool {
        let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 56.0), Sense::click());
        if !ui.is_rect_visible(space) { return false; }
        if playing { ui.painter().rect_filled(space, 10.0, self.accent().gamma_multiply(0.15)); }
        else if response.hovered() { ui.painter().rect_filled(space, 10.0, Color32::from_white_alpha(14)); }
        let cover = Rect::from_min_size(space.min + vec2(8.0, 6.0), vec2(44.0, 44.0));
        self.picture(ui, cover, &t.image, 6.0);
        let room = space.width() - 190.0;
        line(ui, cover.right_top() + vec2(14.0, 3.0), room, &t.title, bold(15.0), if playing { self.accent() } else { TEXT });
        line(ui, cover.right_top() + vec2(14.0, 24.0), room, &t.artists, plain(13.0), MUTED);
        ui.painter().text(space.right_center() - vec2(16.0, 0.0), Align2::RIGHT_CENTER, clock(t.ms as f64), plain(13.0), MUTED);
        let heart = Rect::from_center_size(space.right_center() - vec2(80.0, 0.0), vec2(34.0, 34.0));
        let touch = ui.interact(heart, ui.id().with(("heart", &t.uri, &t.uid)), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
        look::draw(ui, if liked { Icon::HeartFull } else { Icon::Heart }, heart.center(), 18.0, if liked { self.accent() } else { MUTED });
        if touch.clicked() { self.like(&t.uri); }
        let playlists: Vec<(String, String)> = self.state.lock().unwrap().library.as_deref().into_iter().flatten()
            .filter(|c| c.uri.contains(":playlist:")).map(|c| (c.uri.clone(), c.title.clone())).collect();
        let open = self.list.as_ref().map(|c| c.uri.clone()).filter(|u| self.page == Page::List && u.contains(":playlist:") && !t.uid.is_empty());
        response.context_menu(|ui| {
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
        response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() && !touch.clicked()
    }

    fn list_page(&mut self, ui: &mut Ui, s: &State) {
        let Some(card) = self.list.clone() else { return };
        let accent = self.accent();
        if chip(ui, "‹ Retour", false, accent) { self.page = self.back; }
        ui.add_space(8.0);
        ui.horizontal(|ui| {
            let (space, _) = ui.allocate_exact_size(vec2(180.0, 180.0), Sense::hover());
            self.picture(ui, space, &card.image, 14.0);
            ui.add_space(10.0);
            ui.vertical(|ui| {
                ui.add_space(40.0);
                title(ui, &card.title, 32.0);
                ui.label(RichText::new(&card.subtitle).color(MUTED));
                ui.add_space(10.0);
                ui.horizontal(|ui| {
                    if chip(ui, "Lire", true, accent) { self.call("player.setShuffle", json!({ "on": false })); self.call("player.play", json!({ "contextUri": card.uri })); }
                    if chip(ui, "Aléatoire", false, accent) { self.call("player.setShuffle", json!({ "on": true })); self.call("player.play", json!({ "contextUri": card.uri })); }
                    // Asked twice: there is no way back from here.
                    if card.uri.contains(":playlist:") {
                        let sure = self.deleting.as_deref() == Some(card.uri.as_str());
                        if chip(ui, if sure { "Confirmer la suppression" } else { "Supprimer de la bibliothèque" }, false, accent) {
                            if sure {
                                let _ = self.commands.send(Command::Change(crate::extra::leave_playlist(&card.uri), "service.call", "Playlist retirée de la bibliothèque"));
                                (self.deleting, self.library_asked, self.page) = (None, None, Page::Library);
                            } else { self.deleting = Some(card.uri.clone()); }
                        }
                    }
                });
            });
        });
        ui.add_space(14.0);
        let Some(tracks) = &s.tracks else { ui.label(RichText::new("Chargement…").color(MUTED)); return };
        if tracks.is_empty() { ui.label(RichText::new("Rien à afficher ici.").color(MUTED)); }
        let new: Vec<String> = tracks.iter().filter(|t| !self.checked.contains(&t.uri)).take(50).map(|t| t.uri.clone()).collect();
        self.ask_liked(new);
        for t in tracks.iter() {
            if self.song_row(ui, t, s.liked.contains(&t.uri), t.uri == s.uri) {
                self.call("player.play", json!({ "contextUri": card.uri, "trackUri": t.uri }));
            }
        }
        // The next page, once the last one is in.
        if let Some(next) = s.more { if self.asked_more != Some(next) { self.ask_tracks(next); } }
    }

    fn queue_page(&mut self, ui: &mut Ui, s: &State) {
        title(ui, "File d’attente", 34.0);
        let Some(queue) = &s.queue else { ui.label(RichText::new("Chargement…").color(MUTED)); return };
        if let Some(now) = &queue.current {
            ui.add_space(10.0);
            title(ui, "En cours", 20.0);
            self.song_row(ui, now, s.liked.contains(&now.uri), true);
        }
        ui.add_space(10.0);
        title(ui, "À suivre", 20.0);
        for t in &queue.next {
            if self.song_row(ui, t, s.liked.contains(&t.uri), false) { self.call("queue.skipTo", json!({ "uri": t.uri, "uid": t.uid })); }
        }
    }

    fn lyrics_page(&mut self, ui: &mut Ui, s: &State) {
        title(ui, if s.title.is_empty() { "Paroles" } else { &s.title }, 30.0);
        ui.label(RichText::new(&s.artists).color(MUTED));
        ui.add_space(16.0);
        let Some((uri, words)) = s.lyrics.as_ref().filter(|(uri, _)| *uri == s.uri) else {
            ui.label(RichText::new(if s.uri.is_empty() { "Rien en lecture" } else { "Recherche des paroles…" }).color(MUTED));
            return;
        };
        if words.lines.is_empty() { ui.label(RichText::new("Pas de paroles pour ce titre.").color(MUTED)); return; }
        let now = s.position_now() as u64;
        let current = if words.synced { words.lines.iter().rposition(|(at, _)| *at <= now) } else { None };
        for (i, (at, text)) in words.lines.iter().enumerate() {
            let color = if !words.synced || current == Some(i) { TEXT } else { Color32::from_white_alpha(90) };
            let shown = ui.add(egui::Label::new(RichText::new(if text.is_empty() { "♪" } else { text }).font(bold(24.0)).color(color)).sense(Sense::click()).wrap());
            if words.synced && shown.clicked() { self.call("player.seek", json!({ "positionMs": at })); }
            // Followed as the song goes: the line being sung is brought to the middle once.
            if current == Some(i) && self.lyrics_line != Some((uri.clone(), i)) {
                self.lyrics_line = Some((uri.clone(), i));
                shown.scroll_to_me(Some(egui::Align::Center));
            }
        }
        ui.label(RichText::new("Paroles : LRCLIB").size(11.0).color(MUTED));
    }

    pub fn picture(&mut self, ui: &mut Ui, at: Rect, url: &str, radius: f32) {
        if !ui.is_rect_visible(at) { return; }
        ui.painter().rect_filled(at, radius, Color32::from_gray(40));
        if let Some(picture) = self.covers.get(ui.ctx(), url) { egui::Image::new(picture).corner_radius(radius).paint_at(ui, at); }
    }

    /** A large cover with its title written over its darkened foot, as the phone's shelves. */
    fn card(&mut self, ui: &mut Ui, card: &Card) {
        let (space, response) = ui.allocate_exact_size(vec2(CARD, CARD), Sense::click());
        if ui.is_rect_visible(space) {
            self.picture(ui, space, &card.image, 14.0);
            // A smooth shade down to the rounded foot, so the title reads on any picture.
            let dark = Color32::from_black_alpha(215);
            let (top, foot) = (space.bottom() - 90.0, space.bottom() - 14.0);
            let mut shade = egui::Mesh::default();
            for (x, y, color) in [(space.left(), top, Color32::TRANSPARENT), (space.right(), top, Color32::TRANSPARENT), (space.right(), foot, dark), (space.left(), foot, dark)] {
                shade.colored_vertex(pos2(x, y), color);
            }
            shade.add_triangle(0, 1, 2);
            shade.add_triangle(0, 2, 3);
            ui.painter().add(shade);
            ui.painter().rect_filled(Rect::from_min_max(pos2(space.left(), foot), space.right_bottom()), egui::CornerRadius { nw: 0, ne: 0, sw: 14, se: 14 }, dark);
            let at = pos2(space.left() + 12.0, space.bottom() - 46.0);
            line(ui, at, CARD - 24.0, &card.title, bold(15.0), TEXT);
            line(ui, at + vec2(0.0, 21.0), CARD - 24.0, &card.subtitle, plain(12.0), MUTED);
            if response.hovered() {
                let c = space.right_top() + vec2(-30.0, 30.0);
                ui.painter().circle_filled(c, 20.0, self.accent());
                look::draw(ui, Icon::Play, c, 20.0, Color32::BLACK);
            }
        }
        let disc = Rect::from_center_size(space.right_top() + vec2(-30.0, 30.0), vec2(40.0, 40.0));
        let on_disc = response.interact_pointer_pos().is_some_and(|p| disc.contains(p));
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
            if on_disc { self.play(card); } else { self.choose(card); }
        }
    }

    /** One row of a list: cover, title, subtitle. */
    fn row(&mut self, ui: &mut Ui, card: &Card) {
        let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 64.0), Sense::click());
        if ui.is_rect_visible(space) {
            if response.hovered() { ui.painter().rect_filled(space, 12.0, Color32::from_white_alpha(14)); }
            let cover = Rect::from_min_size(space.min + vec2(8.0, 6.0), vec2(52.0, 52.0));
            self.picture(ui, cover, &card.image, if card.uri.contains(":artist:") { 26.0 } else { 8.0 });
            let room = space.width() - 90.0;
            line(ui, cover.right_top() + vec2(14.0, 6.0), room, &card.title, bold(15.0), TEXT);
            line(ui, cover.right_top() + vec2(14.0, 29.0), room, &card.subtitle, plain(13.0), MUTED);
        }
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.choose(card); }
    }

    /** The compact tiles at the top of the home page. */
    fn tiles(&mut self, ui: &mut Ui, cards: &[Card]) {
        let across = ((ui.available_width() / 260.0) as usize).clamp(2, 4);
        let width = (ui.available_width() - 10.0 * (across - 1) as f32 - 12.0) / across as f32;
        for chunk in cards.chunks(across).take(8 / across) {
            ui.horizontal(|ui| for card in chunk {
                let (space, response) = ui.allocate_exact_size(vec2(width, 58.0), Sense::click());
                ui.painter().rect_filled(space, 12.0, if response.hovered() { Color32::from_rgb(48, 48, 54) } else { SURFACE });
                self.picture(ui, Rect::from_min_size(space.min, vec2(58.0, 58.0)), &card.image, 12.0);
                line(ui, space.min + vec2(70.0, 20.0), width - 80.0, &card.title, bold(14.0), TEXT);
                if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.choose(card); }
            });
            ui.add_space(4.0);
        }
    }

    pub fn shelf(&mut self, ui: &mut Ui, n: usize, shelf: &home::Shelf) {
        ui.add_space(18.0);
        title(ui, &shelf.title, 22.0);
        ui.add_space(6.0);
        egui::ScrollArea::horizontal().id_salt(("shelf", n)).scroll_bar_visibility(egui::scroll_area::ScrollBarVisibility::VisibleWhenNeeded).show(ui, |ui| {
            ui.horizontal(|ui| for card in &shelf.cards { self.card(ui, card) });
        });
    }

    fn home(&mut self, ui: &mut Ui, s: &State) {
        let Some(home) = &s.home else { ui.add_space(40.0); ui.label(RichText::new(&s.status).color(MUTED)); return };
        title(ui, if home.greeting.is_empty() { "Accueil" } else { &home.greeting }, 34.0);
        ui.add_space(8.0);
        // The first shelf, untitled by Spotify, is the quick grid.
        let grid = home.shelves.first().is_some_and(|f| f.title.is_empty());
        if grid { self.tiles(ui, &home.shelves[0].cards); }
        for (n, shelf) in home.shelves.iter().enumerate().skip(grid as usize) { self.shelf(ui, n, shelf); }
    }

    fn search(&mut self, ui: &mut Ui, s: &State) {
        title(ui, "Recherche", 34.0);
        ui.add_space(8.0);
        let field = ui.add(egui::TextEdit::singleline(&mut self.term).hint_text("Que souhaitez-vous écouter ?")
            .font(plain(16.0)).margin(vec2(16.0, 12.0)).desired_width(ui.available_width().min(720.0)));
        if self.focus_search { field.request_focus(); self.focus_search = false; }
        if field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) && !self.term.trim().is_empty() {
            let _ = self.commands.send(Command::Fetch(Fetch::Search, home::search_request(self.term.trim())));
        }
        let Some(found) = &s.found else { return };
        if found.is_empty() { ui.label("Aucun résultat."); }
        for (n, shelf) in found.iter().enumerate() {
            if shelf.title != "Titres" { self.shelf(ui, 100 + n, shelf); continue; }
            ui.add_space(18.0);
            title(ui, &shelf.title, 22.0);
            for card in shelf.cards.iter().take(8) { self.row(ui, card); }
        }
    }

    fn library(&mut self, ui: &mut Ui, s: &State) {
        title(ui, "Bibliothèque", 34.0);
        ui.add_space(8.0);
        self.library_links(ui);
        ui.add_space(6.0);
        let accent = self.accent();
        ui.horizontal(|ui| {
            for (kind, label) in [("", "Tout"), (":playlist:", "Playlists"), (":artist:", "Artistes"), (":album:", "Albums"), (":show:", "Podcasts")] {
                if chip(ui, label, self.filter == kind, accent) { self.filter = kind; }
            }
        });
        ui.add_space(10.0);
        // Asked once the player is there, and again while no answer came.
        if s.ready && self.library_asked.is_none_or(|t| s.library.is_none() && t.elapsed().as_secs() > 15) {
            self.library_asked = Some(std::time::Instant::now());
            let _ = self.commands.send(Command::Fetch(Fetch::Library, home::library_request()));
        }
        let Some(rows) = &s.library else { ui.label(if s.ready { "Chargement…" } else { &s.status }); return };
        let kind = self.filter;
        for card in rows.iter().filter(|c| c.uri.contains(kind)) { self.row(ui, card); }
    }

    /** A titled card of settings, as the phone groups them. */
    fn group(ui: &mut Ui, name: &str, inside: impl FnOnce(&mut Ui)) {
        ui.add_space(16.0);
        title(ui, name, 20.0);
        ui.add_space(4.0);
        egui::Frame::new().fill(SURFACE).corner_radius(18.0).inner_margin(16.0).show(ui, |ui| {
            ui.set_width(ui.available_width().min(760.0));
            ui.spacing_mut().item_spacing = vec2(8.0, 12.0);
            inside(ui);
        });
    }

    fn settings_page(&mut self, ui: &mut Ui) {
        let before = self.settings.clone();
        let accent = self.accent();
        title(ui, "Paramètres", 34.0);
        Self::group(ui, "Apparence", |ui| {
            ui.checkbox(&mut self.settings.classic, "Affichage Classique (barres collées en bas, police du mode Classique)");
            ui.label(RichText::new("Fond").color(MUTED));
            ui.horizontal(|ui| for (i, (name, _)) in THEMES.iter().enumerate() { if chip(ui, name, self.settings.theme == i, accent) { self.settings.theme = i; } });
            ui.label(RichText::new("Couleur d’accentuation").color(MUTED));
            ui.horizontal(|ui| for (i, (name, _)) in ACCENTS.iter().enumerate() { if chip(ui, name, self.settings.accent == i, accent) { self.settings.accent = i; } });
            ui.label(RichText::new("Taille de l’affichage").color(MUTED));
            ui.horizontal(|ui| for (zoom, name) in [(0.9, "Petite"), (1.0, "Normale"), (1.2, "Grande"), (1.4, "Très grande")] {
                if chip(ui, name, self.settings.zoom == zoom, accent) { self.settings.zoom = zoom; }
            });
        });
        Self::group(ui, "Lecture", |ui| {
            ui.checkbox(&mut self.settings.keep_volume, "Retenir le volume");
            ui.checkbox(&mut self.settings.resume, "Reprendre la lecture à l’ouverture");
            if ui.checkbox(&mut self.autostart, "Lancer au démarrage de Windows").changed() {
                settings::set_start_with_windows(self.autostart);
                self.autostart = settings::starts_with_windows();
            }
            ui.label(RichText::new("Qualité du streaming").color(MUTED));
            ui.horizontal(|ui| for (i, (name, level)) in QUALITIES.iter().enumerate() {
                if chip(ui, name, self.settings.quality == i, accent) { self.settings.quality = i; self.call("player.setAudioQuality", json!({ "level": level })); }
            });
        });
        Self::group(ui, "Minuterie de sommeil", |ui| {
            ui.horizontal(|ui| for (minutes, name) in [(0, "Désactivée"), (15, "15 min"), (30, "30 min"), (60, "1 h")] {
                if chip(ui, name, minutes == 0 && self.sleep.is_none(), accent) { self.sleep_in(minutes); }
            });
            if let Some(at) = self.sleep {
                let left = at.saturating_duration_since(std::time::Instant::now()).as_secs();
                ui.label(format!("La musique s’arrêtera dans {} min {:02} s", left / 60, left % 60));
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
        Self::group(ui, "Compte", |ui| {
            if chip(ui, "Se déconnecter de Spotify", false, accent) { let _ = self.commands.send(Command::SignOut); }
        });
        Self::group(ui, "Raccourcis", |ui| {
            for (keys, what) in [("Espace", "Lecture ou pause"), ("Ctrl + Gauche / Droite", "Titre précédent ou suivant"), ("Ctrl + Haut / Bas", "Volume"),
                ("Ctrl + S", "Aléatoire"), ("Ctrl + R", "Répétition"), ("Ctrl + F", "Rechercher")] {
                ui.horizontal(|ui| { ui.label(RichText::new(keys).color(accent)); ui.label(what); });
            }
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
        if ctx.input(|i| i.key_pressed(egui::Key::Space) && !i.modifiers.command) { self.toggle_play(s); }
        if pressed(egui::Key::ArrowRight) { self.call("player.next", json!({})); }
        if pressed(egui::Key::ArrowLeft) { self.call("player.previous", json!({})); }
        if pressed(egui::Key::ArrowUp) { self.set_volume(self.volume + 0.05); }
        if pressed(egui::Key::ArrowDown) { self.set_volume(self.volume - 0.05); }
        if pressed(egui::Key::S) { self.call("player.setShuffle", json!({ "on": !s.shuffle })); }
        if pressed(egui::Key::R) { self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 })); }
        if pressed(egui::Key::F) { self.open(Page::Search); }
    }
}
