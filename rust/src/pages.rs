//! The screens, measured on the phone's: `ImmersiveTheme.kt` (32 / 22 / 20 / 16 / 14 / 12, gutters of 20),
//! the shelf cards of 150, the rows of 52 px covers, and the two looks of assets/screenshots/.

use crate::cdp::{Command, Fetch};
use crate::detail::{self, Track};
use crate::home::{self, Card};
use crate::look::{self, raised, bold, chip, line, lines, plain, Icon, faded, ink};
use crate::settings::{self, ACCENTS, THEMES};
use crate::{App, Page, State};
use eframe::egui::{self, pos2, vec2, Align2, Color32, Rect, RichText, Sense, Stroke, StrokeKind, Ui};
use serde_json::json;

pub const GUTTER: f32 = 20.0;
/** The widths of the pages: the shelves' and the lists'. */
const COLUMN: f32 = 2200.0;
/** What a page leaves free at its end, under the bars. */
const ROOM: f32 = 20.0;
/** A shelf's cover. */
const COVER: f32 = 172.0;
const FILTERS: [(&str, &str); 4] = [("", "Tout"), ("music-chip", "Musique"), ("podcasts-chip", "Podcasts"), ("audiobooks-chip", "Livres audio")];

pub fn clock(ms: f64) -> String { let s = (ms / 1000.0).max(0.0) as u64; format!("{}:{:02}", s / 60, s % 60) }

pub fn title(ui: &mut Ui, text: &str, size: f32) { ui.label(RichText::new(text).font(bold(size)).color(ink())); }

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

fn is_podcast(uri: &str) -> bool { uri.contains(":show:") || uri.contains(":episode:") }

fn shown_at_home(c: &Card, no_podcasts: bool, no_audiobooks: bool, no_dj: bool) -> bool {
    let audiobook = c.subtitle == home::AUDIOBOOK;
    !(no_podcasts && is_podcast(&c.uri) && !audiobook) && !(no_audiobooks && audiobook) && !(no_dj && c.uri == home::DJ)
}

/** Whether [context], what plays now, is the thing at [uri]; the liked songs have two spellings. */
pub fn plays(context: &str, uri: &str) -> bool {
    !context.is_empty() && (context == uri || (context.ends_with(":collection") && uri.contains(":collection")))
}

/** [text] on two lines at most, centred on [at]'s height. */
fn wrapped(ui: &Ui, at: egui::Pos2, width: f32, text: &str, font: egui::FontId, color: Color32) {
    let mut job = egui::text::LayoutJob::simple(text.into(), font, color, width);
    job.wrap.max_rows = 2;
    let galley = ui.fonts(|f| f.layout_job(job));
    ui.painter().galley(pos2(at.x, at.y - galley.size().y / 2.0), galley, color);
}

/** A colour fading down the page from the top of the window, edge to edge; to its foot when [foot] is none. */
pub fn wash(ui: &Ui, top: Color32, foot: Option<f32>, low: Color32) {
    let screen = ui.ctx().screen_rect();
    let foot = foot.unwrap_or(screen.bottom());
    let mut painter = ui.painter().clone();
    painter.set_clip_rect(screen);
    let mut mesh = egui::Mesh::default();
    for (x, y, color) in [(screen.left(), screen.top(), top), (screen.right(), screen.top(), top), (screen.right(), foot, low), (screen.left(), foot, low)] {
        mesh.colored_vertex(pos2(x, y), color);
    }
    mesh.add_triangle(0, 1, 2);
    mesh.add_triangle(0, 2, 3);
    painter.add(mesh);
}

/** How wide a page is in [room]: all of it but a margin. */
pub fn page_width(room: f32) -> f32 { (room - 32.0).min(COLUMN).max(room.min(320.0)) }

/** From this width, the settings show their list and the open page side by side. */
pub const TWO_PANES: f32 = 1100.0;

/** How many columns of rows or cards fit in [width]. */
pub fn columns_of(width: f32) -> usize { ((width / 540.0) as usize).clamp(1, 3) }

/** The liked songs' cover: a slanting gradient under a white heart. */
fn liked_sleeve(ui: &Ui, at: Rect) {
    let id = egui::Id::new("liked-sleeve");
    let gradient: egui::TextureHandle = ui.data(|d| d.get_temp(id)).unwrap_or_else(|| {
        let pixels = [0x450AF5u32, 0x7A63EA, 0x7A63EA, 0xC4EFD9].map(|c| Color32::from_rgb((c >> 16) as u8, (c >> 8) as u8, c as u8)).to_vec();
        let gradient = ui.ctx().load_texture("liked", egui::ColorImage { size: [2, 2], pixels }, egui::TextureOptions::LINEAR);
        ui.data_mut(|d| d.insert_temp(id, gradient.clone()));
        gradient
    });
    let within = Rect::from_min_max(pos2(0.25, 0.25), pos2(0.75, 0.75));
    egui::Image::new((gradient.id(), vec2(2.0, 2.0))).uv(within).corner_radius(12.0).paint_at(ui, at);
    look::draw(ui, Icon::HeartFull, at.center(), at.width() * 0.42, Color32::WHITE);
}

/** Whether a library row answers the chip picked; "me": a playlist one made. */
pub fn of_kind(card: &Card, kind: &str, me: &str) -> bool {
    if kind == "me" { card.uri.contains(":playlist:") && !me.is_empty() && card.subtitle.ends_with(me) } else { card.uri.contains(kind) }
}

/** The entries that stay on top of the library, when [shown]: liked songs (under "Playlists" only when the
    account lists them), local files and radio (only when everything is shown). */
pub fn library_fixed(shown: bool, kind: &str, liked_listed: bool) -> Vec<Card> {
    if !shown { return Vec::new(); }
    let card = |uri: &str, title: &str, subtitle: &str, image: &str| Card { play: serde_json::json!({ "contextUri": uri }), uri: uri.into(), title: title.into(), subtitle: subtitle.into(), image: image.into() };
    let mut fixed = Vec::new();
    if kind.is_empty() || liked_listed { fixed.push(card("spotify:collection:tracks", "Titres likés", "Playlist", "melodix:liked")); }
    if kind.is_empty() {
        fixed.push(card("melodix:local", "Fichiers locaux", "La musique de ce PC", "melodix:local"));
        fixed.push(card("melodix:radio", "Radio en direct", "Les stations du monde", "melodix:radio"));
    }
    fixed
}

/** From the listens: the last songs heard (each once, the latest first) and the artists heard the most. */
pub fn heard(listens: &[crate::history::Listen]) -> (Vec<Card>, Vec<Card>) {
    let card = |uri: &str, title: &str, subtitle: String, image: &str| Card { play: serde_json::json!({ "contextUri": uri }), uri: uri.into(), title: title.into(), subtitle, image: image.into() };
    let mut latest: Vec<_> = listens.iter().collect();
    latest.sort_by_key(|l| std::cmp::Reverse(l.at));
    let mut seen = std::collections::HashSet::new();
    let recent = latest.iter().filter(|l| seen.insert(l.uri.as_str())).take(12).map(|l| card(&l.uri, &l.title, l.artists.join(", "), &l.cover)).collect();
    // shortcut: the cover of their latest song stands for an artist: the history holds no portrait.
    let mut count = std::collections::HashMap::<&str, (usize, &crate::history::Listen)>::new();
    for l in latest.iter().filter(|l| !l.artist_uri.is_empty()) { count.entry(&l.artist_uri).or_insert((0, l)).0 += 1; }
    let mut top: Vec<_> = count.into_iter().collect();
    top.sort_by(|a, b| (b.1.0, b.1.1.at).cmp(&(a.1.0, a.1.1.at)));
    let artists = top.into_iter().take(12).map(|(uri, (_, l))| card(uri, l.artists.first().map_or("", |a| a), "Artiste".into(), &l.cover)).collect();
    (recent, artists)
}

/** The id of the "Sélection rapide" row among the sections. */
const PICKS: usize = usize::MAX;

/** The width near [wanted] at which a whole number of cards, [gap] apart, fills [room]. */
pub fn fitted(room: f32, wanted: f32, gap: f32) -> f32 {
    let across = ((room + gap) / (wanted + gap)).round().max(1.0);
    (room - gap * (across - 1.0)) / across
}

/** The part of a picture of [size] that fills a frame of [shape] without stretching. */
pub fn crop(size: egui::Vec2, shape: egui::Vec2) -> Rect {
    let (picture, frame) = (size.x / size.y.max(1.0), shape.x / shape.y.max(1.0));
    let kept = if frame > picture { vec2(1.0, picture / frame) } else { vec2(frame / picture, 1.0) };
    Rect::from_center_size(pos2(0.5, 0.5), kept)
}

/** A shade growing towards the foot of a card, following its round corners: one picture of a gradient,
    painted once (48 layers laid over each other cost the graphics card dearly while scrolling). */
fn shade(ui: &Ui, card: Rect, height: f32, radius: f32) {
    let id = egui::Id::new("shade");
    let gradient: egui::TextureHandle = ui.data(|d| d.get_temp(id)).unwrap_or_else(|| {
        let pixels = (0..64u32).map(|y| Color32::from_black_alpha((y * 195 / 63) as u8)).collect();
        let gradient = ui.ctx().load_texture("shade", egui::ColorImage { size: [1, 64], pixels }, egui::TextureOptions::LINEAR);
        ui.data_mut(|d| d.insert_temp(id, gradient.clone()));
        gradient
    });
    let bottom = egui::CornerRadius { nw: 0, ne: 0, sw: radius as u8, se: radius as u8 };
    let at = Rect::from_min_max(pos2(card.left(), card.bottom() - height), card.max);
    egui::Image::new((gradient.id(), vec2(1.0, 64.0))).corner_radius(bottom).paint_at(ui, at);
}

/** A tap on a tile's picture when its list is already the one in the player; None: start the list. */
fn picture_tap(context: &str, paused: bool, uri: &str) -> Option<&'static str> {
    (!context.is_empty() && plays(context, uri)).then_some(if paused { "player.resume" } else { "player.pause" })
}

/** Spotify's own grid does not always carry the liked songs: put first when missing, eight tiles kept. */
pub fn liked_first(mut cards: Vec<Card>) -> Vec<Card> {
    if !cards.iter().any(|c| c.uri.contains(":collection")) {
        let uri = "spotify:collection:tracks".to_string();
        cards.insert(0, Card { play: serde_json::json!({ "contextUri": uri }), uri, title: "Titres likés".into(), subtitle: String::new(), image: "https://misc.scdn.co/liked-songs/liked-songs-640.png".into() });
    }
    cards.truncate(8);
    cards
}

/** The songs most heard on this PC, the latest first among equals, one an artist. */
pub fn picks(listens: &[crate::history::Listen]) -> Vec<Card> {
    let mut songs: std::collections::HashMap<&str, (usize, &crate::history::Listen)> = Default::default();
    for l in listens {
        let song = songs.entry(&l.uri).or_insert((0, l));
        song.0 += 1;
        if l.at >= song.1.at { song.1 = l; }
    }
    let mut songs: Vec<_> = songs.into_values().collect();
    songs.sort_by(|a, b| (b.0, b.1.at).cmp(&(a.0, a.1.at)));
    let mut heard = std::collections::HashSet::new();
    songs.into_iter().filter(|(_, l)| heard.insert(l.artists.first().cloned().unwrap_or_default())).take(12).map(|(_, l)| Card {
        play: serde_json::json!({ "contextUri": l.uri }), uri: l.uri.clone(), title: l.title.clone(), subtitle: l.artists.join(", "), image: l.cover.clone(),
    }).collect()
}

/** The side of a page's large picture: about a third of the window's height, [full] at most. */
pub fn header_art(height: f32, full: f32) -> f32 { (height * 0.3).clamp(120.0, full) }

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
        if let Some(colour) = self.cover_accent.filter(|_| self.settings.dynamic_accent) { return colour; }
        if let Some(typed) = settings::hex(&self.settings.custom) { return look::rgb(typed); }
        if self.settings.preset != 0 && self.settings.accent == 0 { return look::rgb(self.settings.colours()[0]); }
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
            None if self.settings.preset != 0 => look::rgb(self.settings.colours()[1]),
            None => Color32::from_gray(if self.settings.classic { 18 } else { 0 }),
        }
    }

    pub fn apply_look(&mut self, ctx: &egui::Context) {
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
        let [_, _, cards, text, faded] = self.settings.colours();
        look::set_style(text, faded, cards, self.settings.shape);
        // The fonts are only set again when they change: reading them is slow.
        let wanted = (self.settings.classic, self.settings.font);
        if self.fonts != Some(wanted) { self.fonts = Some(wanted); look::fonts(ctx, wanted.0, wanted.1); }
    }

    pub fn call(&self, method: &'static str, args: serde_json::Value) { let _ = self.commands.send(Command::Call(method, args)); }

    pub fn open(&mut self, page: Page) {
        self.page = page;
        self.full = false;
        // Read again at each visit.
        if page == Page::Library { self.enter_folder("", ""); }
        if page == Page::Settings { self.sub = None; self.query.clear(); }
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
        let name = if s.title.is_empty() { "Rien en lecture".to_string() } else { s.title.clone() };
        let below = if s.asleep { "En veille : lecture pour réveiller".to_string() } else { String::new() };
        // Orders given meanwhile wait for the player, and then go.
        let below = if below.is_empty() && !s.ready && !s.title.is_empty() && !s.status.starts_with("Erreur") { format!("{} · préparation du lecteur…", s.artists) } else { below };
        let below = if !below.is_empty() { below } else if s.title.is_empty() { s.status.clone() } else { s.artists.clone() };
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

    /** The mini player and the tab bar. Immersive: bubbles floating over the page, nothing painted around them;
        side by side on a wide window. Classic: its flat bars docked under the page. */
    pub fn bars(&mut self, ctx: &egui::Context, s: &State) {
        let screen = ctx.screen_rect().width();
        if self.settings.classic {
            let frame = egui::Frame::new().fill(self.page_fill());
            egui::TopBottomPanel::bottom("bars").frame(frame).show_separator_line(false).show(ctx, |ui| {
                ui.spacing_mut().item_spacing.y = 0.0;
                self.mini_player(ui, s, screen);
                self.tab_bar(ui, screen);
            });
            return;
        }
        let wide = screen >= 900.0;
        let width = if wide { page_width(screen - 40.0) } else { screen - 24.0 };
        egui::Area::new("bars".into()).anchor(Align2::CENTER_BOTTOM, vec2(0.0, -14.0)).show(ctx, |ui| {
            ui.set_width(width);
            ui.spacing_mut().item_spacing.y = 0.0;
            if wide {
                ui.horizontal(|ui| {
                    self.tab_bar(ui, 360.0);
                    self.mini_player(ui, s, width - 370.0);
                });
            } else {
                self.mini_player(ui, s, width);
                ui.add_space(8.0);
                self.tab_bar(ui, width);
            }
        });
    }

    /** What was just done, in a bubble above the bars. */
    pub fn toast(&self, ctx: &egui::Context, s: &State) {
        let Some((words, at)) = &s.notice else { return };
        if at.elapsed().as_secs() >= 4 { return; }
        ctx.request_repaint_after(std::time::Duration::from_millis(500));
        let lift = if self.settings.classic { -130.0 } else if ctx.screen_rect().width() >= 900.0 { -86.0 } else { -146.0 };
        egui::Area::new("toast".into()).anchor(Align2::CENTER_BOTTOM, vec2(0.0, lift)).order(egui::Order::Tooltip).interactable(false).show(ctx, |ui| {
            egui::Frame::new().fill(ink()).corner_radius(look::corner(22.0)).inner_margin(egui::Margin::symmetric(20, 10)).show(ui, |ui| {
                ui.add(egui::Label::new(RichText::new(words).font(bold(14.0)).color(Color32::BLACK)).extend());
            });
        });
    }

    fn capsule(&self, ui: &Ui, rect: Rect) {
        let radius = if self.settings.classic { look::corner(8.0) } else { look::corner(rect.height() / 2.0) };
        let base = raised().gamma_multiply(1.25);
        let (fill, edge) = match self.settings.bars {
            1 => (raised(), Color32::TRANSPARENT),
            2 => (Color32::TRANSPARENT, self.accent()),
            _ => (Color32::from_rgba_unmultiplied(base.r().max(30), base.g().max(30), base.b().max(36), 250), Color32::from_white_alpha(30)),
        };
        if self.settings.bars != 2 { ui.painter().rect_filled(rect.translate(vec2(0.0, 6.0)).expand(2.0), radius, Color32::from_black_alpha(70)); }
        ui.painter().rect(rect, radius, fill, Stroke::new(1.0_f32, edge), StrokeKind::Inside);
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
        line(ui, cover.right_top() + vec2(10.0, 3.0), room, &name, bold(14.0), ink());
        line(ui, cover.right_top() + vec2(10.0, 21.0), room, &below, plain(13.0), if classic { faded() } else { self.accent() });
        let mut at = rect.right() - 30.0;
        let mut spot = || {
            let spot = Rect::from_center_size(pos2(at, rect.center().y), vec2(36.0, 36.0));
            at -= 42.0;
            spot
        };
        if look::button_at(ui, spot(), Icon::Next, 20.0, ink()) { self.skip(true); }
        if look::button_at(ui, spot(), if paused { Icon::Play } else { Icon::Pause }, 22.0, ink()) { self.play_or_stop(s); }
        if !s.uri.is_empty() && self.playing_item.is_none() {
            let liked = s.liked.contains(&s.uri);
            if look::button_at(ui, spot(), if liked { Icon::HeartFull } else { Icon::Heart }, 19.0, if liked { self.accent() } else { faded() }) { self.like(&s.uri); }
        }
        // The thin progress line along the foot.
        let bar = Rect::from_min_max(pos2(rect.left() + 24.0, rect.bottom() - 2.5), pos2(rect.right() - 24.0, rect.bottom() - 0.5));
        let done = (s.position_now() / s.duration.max(1.0)) as f32;
        ui.painter().rect_filled(bar, 1.0, Color32::from_white_alpha(36));
        ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(bar.width() * done.clamp(0.0, 1.0), bar.height())), 1.0, ink());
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
            if look::button_at(ui, circle, Icon::Search, 22.0, if self.page == Page::Search { self.accent() } else { faded() }) { self.open(Page::Search); }
            (pill.shrink(4.0), &[(Page::Home, Icon::Home, "Accueil"), (Page::Library, Icon::Library, "Bibliothèque"), (Page::Settings, Icon::Settings, "Paramètres")])
        };
        let each: f32 = pill.width() / tabs.len() as f32;
        for (i, &(page, icon, label)) in tabs.iter().enumerate() {
            let cell = Rect::from_min_size(pos2(pill.left() + each * i as f32, pill.top()), vec2(each, pill.height()));
            let touch = ui.interact(cell, ui.id().with(label), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
            let chosen = self.page == page;
            if chosen && !classic { ui.painter().rect_filled(cell.shrink2(vec2(2.0, 0.0)), cell.height() / 2.0, Color32::from_white_alpha(14)); }
            let color = if !chosen { faded() } else if classic { ink() } else { self.accent() };
            if self.settings.tab_labels {
                look::draw(ui, icon, cell.center() - vec2(0.0, 7.0), 21.0, color);
                ui.painter().text(cell.center() + vec2(0.0, 13.0), Align2::CENTER_CENTER, label, plain(10.5), color);
            } else { look::draw(ui, icon, cell.center(), 25.0, color); }
            if touch.clicked() { self.open(page); }
        }
    }

    pub fn central(&mut self, ctx: &egui::Context, s: &State) {
        let frame = egui::Frame::new().fill(self.page_fill()).inner_margin(egui::Margin { left: GUTTER as i8, right: 8, top: 12, bottom: 0 });
        egui::CentralPanel::default().frame(frame).show(ctx, |ui| {
            if !self.settings.wallpaper.is_empty() {
                let key = format!("wall:{}", self.settings.wallpaper);
                if let Some(picture) = self.covers.get(ui.ctx(), &key) {
                    let screen = ui.ctx().screen_rect();
                    let size = picture.size_vec2();
                    // Filling the window, the overflow cut off.
                    let scale = (screen.width() / size.x).max(screen.height() / size.y);
                    let at = Rect::from_center_size(screen.center(), size * scale);
                    egui::Image::new(picture).tint(Color32::from_gray([150, 90, 45][self.settings.dim.min(2)])).paint_at(ui, at);
                }
            }
            self.playing = if s.paused { String::new() } else { s.context.clone() };
            let fixed = self.page == Page::Home && !self.settings.classic && s.home.is_some();
            let scrolled_id = egui::Id::new("home-scrolled");
            if fixed {
                let room = ui.available_width() - 12.0;
                let width = page_width(room);
                let scrolled: f32 = ui.data(|d| d.get_temp(scrolled_id)).unwrap_or(0.0);
                ui.horizontal(|ui| {
                    ui.add_space((room - width) / 2.0);
                    ui.vertical(|ui| {
                        ui.set_width(width);
                        self.home_header(ui, s, (scrolled / 48.0).clamp(0.0, 1.0));
                    });
                });
                ui.add_space(6.0);
            }
            let shown = egui::ScrollArea::vertical().id_salt(self.page as u8).auto_shrink(false).show(ui, |ui| {
                let room = ui.available_width() - 12.0;
                let width = page_width(room);
                ui.horizontal_top(|ui| {
                ui.add_space((room - width) / 2.0);
                ui.vertical(|ui| {
                ui.set_width(width);
                let root = matches!(self.page, Page::Home | Page::Library | Page::Search) || (self.page == Page::Settings && (self.sub.is_none() || width >= TWO_PANES)) || (self.page == Page::Stats && width >= TWO_PANES);
                if self.page == Page::Lyrics && self.settings.lyrics_tint {
                    if let Some((id, size)) = self.covers.get(ui.ctx(), &crate::covers::backdrop(&s.image)).map(|p| (p.id(), p.size_vec2())) {
                        let screen = ui.ctx().screen_rect();
                        let mut full = ui.new_child(egui::UiBuilder::new().max_rect(screen));
                        full.set_clip_rect(screen);
                        egui::Image::new((id, size)).uv(crop(size, screen.size())).tint(Color32::from_gray(170)).paint_at(&full, screen);
                    }
                }
                if !root {
                    if look::round(ui, Icon::Left, "Retour (Échap)", ink()) { self.go_back(); }
                    ui.add_space(6.0);
                }
                match self.page {
                    Page::Home => self.home(ui, s),
                    Page::Search => self.search(ui, s),
                    Page::Library => self.library(ui, s),
                    Page::Settings => self.settings_page(ui, s),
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
                    Page::Section => self.section_page(ui),
                    Page::Discography => self.discography_page(ui, s),
                }
                // Two-pane settings scroll on their own and already stop above the bars.
                if !(matches!(self.page, Page::Settings | Page::Stats | Page::Queue | Page::Lyrics) && width >= TWO_PANES) { ui.add_space(if self.settings.classic { ROOM } else if ctx.screen_rect().width() >= 900.0 { ROOM + 80.0 } else { ROOM + 140.0 }); }
                });
                });
            });
            if fixed {
                let before: f32 = ui.data(|d| d.get_temp(scrolled_id)).unwrap_or(0.0);
                if before != shown.state.offset.y {
                    ui.data_mut(|d| d.insert_temp(scrolled_id, shown.state.offset.y));
                    if before < 48.0 || shown.state.offset.y < 48.0 { ui.ctx().request_repaint(); }
                }
            }
        });
    }

    /** The greeting, the bell and the profile; [collapsed] from 0 (at the top) to 1. */
    fn home_header(&mut self, ui: &mut Ui, s: &State, collapsed: f32) {
        let greeting = s.home.as_ref().map(|h| h.greeting.clone()).unwrap_or_default();
        ui.horizontal(|ui| {
            title(ui, if greeting.is_empty() { "Accueil" } else { &greeting }, 32.0 - 10.0 * collapsed);
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| { ui.add_space(8.0); self.avatar(ui, s); self.bell(ui); });
        });
    }

    /** Out of a settings page, else to the page before. */
    pub fn go_back(&mut self) {
        if self.page == Page::Settings && self.sub.is_some() { self.sub = None; return; }
        let page = self.history.pop().unwrap_or(Page::Home);
        (self.page, self.shown) = (page, page);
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
    pub fn choose(&mut self, card: &Card) {
        if card.uri == "melodix:local" { return self.open_local(); }
        if card.uri == "melodix:radio" { self.page = Page::Radio; return self.search_stations(); }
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
                if let Some(answer) = crate::kept::load(&crate::kept::folder(), &card.uri) {
                    let page = crate::detail::parse(&card.uri, 0, &answer);
                    if card.uri.contains(":playlist:") { s.about = Some((card.uri.clone(), crate::detail::about(&answer))); }
                    if !page.tracks.is_empty() { s.tracks = Some(std::sync::Arc::new(page.tracks)); }
                }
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

    pub fn ask_lyrics(&self, s: &State) {
        let (uri, title, artists, state) = (s.uri.clone(), s.title.clone(), s.artists.clone(), self.state.clone());
        if uri.is_empty() { return; }
        std::thread::spawn(move || {
            let words = detail::fetch_lyrics(&title, &artists);
            state.lock().unwrap().lyrics = Some((uri, words));
        });
    }

    /** What follows the song: its heart, and whichever of the queue and the words is on screen. */
    pub fn song_changed(&mut self, s: &State) {
        self.heard = None;
        if !s.uri.is_empty() { self.ask_liked(vec![s.uri.clone()]); }
        if self.page == Page::Queue { let _ = self.commands.send(Command::Fetch(Fetch::Queue, json!({}))); }
        if self.page == Page::Lyrics { self.ask_lyrics(s); }
    }

    pub fn picture(&mut self, ui: &mut Ui, at: Rect, url: &str, radius: f32) {
        if !ui.is_rect_visible(at) { return; }
        if let Some(kind) = url.strip_prefix("melodix:") {
            if kind == "liked" { return liked_sleeve(ui, at); }
            let (icon, back) = if kind == "local" { (Icon::Disk, Color32::from_rgb(20, 110, 90)) } else { (Icon::Volume, Color32::from_rgb(178, 62, 46)) };
            ui.painter().rect_filled(at, radius, back);
            return look::draw(ui, icon, at.center(), at.width() * 0.46, Color32::WHITE);
        }
        ui.painter().rect_filled(at, radius, Color32::from_gray(36));
        // Drawn large, the sharp picture; the small one stands in while it comes.
        if at.width() > crate::covers::SMALL {
            if let Some(picture) = self.covers.get(ui.ctx(), &crate::covers::big(url)) { egui::Image::new(picture).corner_radius(radius).paint_at(ui, at); return; }
        }
        if let Some(picture) = self.covers.get(ui.ctx(), url) { egui::Image::new(picture).corner_radius(radius).paint_at(ui, at); }
        else { look::draw(ui, Icon::Note, at.center(), (at.width() * 0.36).min(40.0), Color32::from_white_alpha(70)); }
    }

    /** Play, pin, copy the link: the right click of a playlist, an album or an artist. */
    fn card_menu(&mut self, response: &egui::Response, card: &Card) {
        if card.uri.starts_with("melodix:") { return; }
        response.context_menu(|ui| self.card_actions(ui, card));
    }

    fn card_actions(&mut self, ui: &mut Ui, card: &Card) {
            if !card.uri.contains(":folder:") && ui.button("Lire").clicked() { self.play(card); ui.close_menu(); }
            if card.uri.contains(":folder:") && ui.button("Ouvrir").clicked() { self.choose(card); ui.close_menu(); }
            let pinned = self.settings.pinned.contains(&card.uri);
            if detail::opens(&card.uri) && ui.button(if pinned { "Désépingler" } else { "Épingler dans la bibliothèque" }).clicked() {
                if pinned { self.settings.pinned.retain(|u| u != &card.uri); } else { self.settings.pinned.push(card.uri.clone()); }
                self.settings.save(&self.settings_file);
                ui.close_menu();
            }
            if let Some(link) = link(&card.uri) { if ui.button("Copier le lien").clicked() { ui.ctx().copy_text(link); ui.close_menu(); } }
    }

    /** A shelf card as the phone draws it: a square cover, its title, two lines below. */
    fn card(&mut self, ui: &mut Ui, card: &Card, side: f32) {
        let classic = self.settings.classic;
        let artist = card.uri.contains(":artist:");
        let (space, response) = ui.allocate_exact_size(vec2(side, side + 52.0), Sense::click());
        if ui.is_rect_visible(space) {
            let cover = Rect::from_min_size(space.min, vec2(side, side));
            self.picture(ui, cover, &card.image, if artist { side / 2.0 } else { look::corner(if classic { 4.0 } else { 10.0 }) });
            let playing = plays(&self.playing, &card.uri);
            let shift = |ui: &Ui, text: &str, font: egui::FontId| if artist { ((side - ui.fonts(|f| f.layout_no_wrap(text.into(), font, ink()).size().x)) / 2.0).max(0.0) } else { 0.0 };
            let (big, small) = (bold(if classic { 14.0 } else { 15.0 }), plain(if classic { 12.0 } else { 13.0 }));
            let x = shift(ui, &card.title, big.clone());
            line(ui, cover.left_bottom() + vec2(x, 10.0), side - x, &card.title, big, if playing { self.accent() } else { ink() });
            let x = shift(ui, &card.subtitle, small.clone());
            line(ui, cover.left_bottom() + vec2(x, 31.0), side - x, &card.subtitle, small, faded());
            if playing { self.playing_bars(ui, cover.center()); }
            if response.hovered() {
                let c = cover.right_bottom() - vec2(26.0, 26.0);
                ui.painter().circle_filled(c, 19.0, self.accent());
                look::draw(ui, Icon::Play, c, 17.0, Color32::BLACK);
            }
        }
        let disc = Rect::from_center_size(space.min + vec2(side - 26.0, side - 26.0), vec2(38.0, 38.0));
        let on_disc = response.interact_pointer_pos().is_some_and(|p| disc.contains(p));
        self.card_menu(&response, card);
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
            if on_disc { self.play(card); } else { self.choose(card); }
        }
    }

    /** Covers side by side, as many across as the page holds. */
    fn grid(&mut self, ui: &mut Ui, cards: &[&Card]) {
        let side = fitted(ui.available_width(), [138.0, COVER, 212.0][self.settings.card_size.min(2)], 14.0);
        let across = (((ui.available_width() + 14.0) / (side + 14.0)).round() as usize).max(1);
        for chunk in cards.chunks(across) {
            ui.horizontal_top(|ui| {
                ui.spacing_mut().item_spacing.x = 14.0;
                for card in chunk { self.card(ui, card, side); }
            });
            ui.add_space(8.0);
        }
    }

    fn rows(&mut self, ui: &mut Ui, cards: &[&Card]) {
        let n = columns_of(ui.available_width());
        let width = (ui.available_width() - 12.0 * (n - 1) as f32) / n as f32;
        for chunk in cards.chunks(n) {
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = 12.0;
                for card in chunk { ui.vertical(|ui| { ui.set_width(width); self.row(ui, card); }); }
            });
        }
    }

    /** One row of a list: a 52 cover, the title at 16, the rest at 14. */
    fn row(&mut self, ui: &mut Ui, card: &Card) {
        let compact = self.settings.compact;
        let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), if compact { 48.0 } else { 60.0 }), Sense::click());
        if ui.is_rect_visible(space) {
            if response.hovered() { ui.painter().rect_filled(space, 10.0, Color32::from_white_alpha(14)); }
            let side = if compact { 40.0 } else { 52.0 };
            let cover = Rect::from_min_size(space.min + vec2(0.0, 4.0), vec2(side, side));
            self.picture(ui, cover, &card.image, if card.uri.contains(":artist:") { side / 2.0 } else { 6.0 });
            let room = space.width() - 116.0;
            line(ui, cover.right_top() + vec2(12.0, if compact { 2.0 } else { 7.0 }), room, &card.title, plain(16.0), ink());
            let below = if self.settings.pinned.contains(&card.uri) { format!("Épinglé · {}", card.subtitle) } else { card.subtitle.clone() };
            line(ui, cover.right_top() + vec2(12.0, if compact { 22.0 } else { 29.0 }), room, &below, plain(if compact { 12.0 } else { 14.0 }), faded());
        }
        self.card_menu(&response, card);
        let mut on_dots = false;
        if matches!(self.page, Page::Library | Page::Search) && !card.uri.starts_with("melodix:") && ui.is_rect_visible(space) {
            let dots = Rect::from_center_size(space.right_center() - vec2(22.0, 0.0), vec2(34.0, 34.0));
            let mut child = ui.new_child(egui::UiBuilder::new().max_rect(dots).id_salt(("card-dots", &card.uri)).layout(egui::Layout::centered_and_justified(egui::Direction::LeftToRight)));
            child.visuals_mut().widgets.inactive.weak_bg_fill = Color32::TRANSPARENT;
            on_dots = child.menu_button("       ", |ui| self.card_actions(ui, card)).response.clicked();
            for x in [-6.0, 0.0, 6.0] { ui.painter().circle_filled(dots.center() + vec2(x, 0.0), 2.0, faded()); }
        }
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() && !on_dots { self.choose(card); }
    }

    /** The shortcut tiles at the top of the home page: 56 high, two across on a phone. */
    fn tiles(&mut self, ui: &mut Ui, cards: &[Card]) {
        let across = ((ui.available_width() / 280.0) as usize).clamp(2, 4);
        let width = (ui.available_width() - 8.0 * (across - 1) as f32) / across as f32;
        let round = look::corner(if self.settings.classic { 4.0 } else { 10.0 });
        for chunk in cards.chunks(across).take(8 / across) {
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = 8.0;
                for card in chunk {
                    let (space, response) = ui.allocate_exact_size(vec2(width, 56.0), Sense::click());
                    ui.painter().rect_filled(space, round, if response.hovered() { Color32::from_rgb(48, 48, 52) } else { raised() });
                    self.picture(ui, Rect::from_min_size(space.min, vec2(56.0, 56.0)), &card.image, round);
                    let playing = plays(&self.playing, &card.uri);
                    // The picture plays, its sign shown under the pointer; the rest of the tile opens.
                    let picture = Rect::from_min_size(space.min, vec2(56.0, 56.0));
                    let on_picture = detail::opens(&card.uri) && response.hover_pos().is_some_and(|p| picture.contains(p));
                    if on_picture {
                        ui.painter().rect_filled(picture, round, Color32::from_black_alpha(140));
                        look::draw(ui, if playing { Icon::Pause } else { Icon::Play }, picture.center(), 24.0, Color32::WHITE);
                    }
                    wrapped(ui, pos2(space.left() + 66.0, space.center().y), width - 74.0, &card.title, bold(13.5), if playing { self.accent() } else { ink() });
                    if playing && !on_picture { self.playing_bars(ui, space.min + vec2(28.0, 28.0)); }
                    self.card_menu(&response, card);
                    let response = response.on_hover_cursor(egui::CursorIcon::PointingHand);
                    if response.clicked() {
                        let there = response.interact_pointer_pos().is_some_and(|p| picture.contains(p)) && detail::opens(&card.uri);
                        if !there { self.choose(card); } else {
                            let (context, paused) = { let s = self.state.lock().unwrap(); (s.context.clone(), s.paused) };
                            match picture_tap(&context, paused, &card.uri) { Some(order) => self.call(order, json!({})), None => self.play(card) }
                        }
                    }
                }
            });
            ui.add_space(4.0);
        }
    }

    pub fn shelf(&mut self, ui: &mut Ui, n: usize, shelf: &home::Shelf) { self.section_row(ui, n, shelf, false); }

    /** A section as the phone's: its title, "Tout afficher", and its cards in one row moved by the arrows
        (or dragged). [lead]: the first one, in large cards. */
    fn section_row(&mut self, ui: &mut Ui, n: usize, shelf: &home::Shelf, lead: bool) {
        let accent = self.accent();
        let id = egui::Id::new(("shelf-place", n, &shelf.title));
        let (mut at, most): (f32, f32) = ui.data(|d| d.get_temp(id)).unwrap_or((0.0, f32::MAX));
        let room = ui.available_width();
        // A whole number of cards across the row: none is left cut at its edge.
        let picks = n == PICKS;
        let hero = !picks && lead && !self.settings.classic && !shelf.cards.iter().any(|c| c.uri.contains(":artist:"));
        let gap = if picks { 10.0 } else { 14.0 };
        let size = self.settings.card_size.min(2);
        let width = fitted(room, if picks { 440.0 } else if hero { [250.0, 310.0, 360.0][size] } else { [138.0, COVER, 212.0][size] }, gap);
        let step = room + gap;
        let mut wanted = None;
        ui.add_space(20.0);
        ui.horizontal(|ui| {
            title(ui, &shelf.title, if self.settings.classic { 20.0 } else { 22.0 });
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                ui.spacing_mut().item_spacing.x = 6.0;
                if most > 1.0 {
                    if look::button(ui, Icon::Chevron, 18.0, if at < most - 1.0 { ink() } else { faded() }) { wanted = Some((at + step).min(most)); }
                    if look::button(ui, Icon::Back, 18.0, if at > 1.0 { ink() } else { faded() }) { wanted = Some((at - step).max(0.0)); }
                }
                if !picks && shelf.cards.len() > 4 && ui.add(egui::Button::new(RichText::new("Tout afficher").font(bold(13.0)).color(accent)).frame(false)).on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
                    self.section = Some((shelf.title.clone(), shelf.cards.clone()));
                    self.page = Page::Section;
                }
            });
        });
        ui.add_space(8.0);
        let mut row = egui::ScrollArea::horizontal().id_salt(("shelf", n)).scroll_bar_visibility(egui::scroll_area::ScrollBarVisibility::AlwaysHidden);
        let glide_id = id.with("glide");
        if let Some(to) = wanted { ui.data_mut(|d| d.insert_temp(glide_id, (at, to, ui.input(|i| i.time)))); }
        if let Some((from, to, since)) = ui.data(|d| d.get_temp::<(f32, f32, f64)>(glide_id)) {
            let done = ((ui.input(|i| i.time) - since) / 0.28).clamp(0.0, 1.0) as f32;
            row = row.horizontal_scroll_offset(from + (to - from) * (1.0 - (1.0 - done).powi(3)));
            if done < 1.0 { ui.ctx().request_repaint(); } else { ui.data_mut(|d| d.remove::<(f32, f32, f64)>(glide_id)); }
        }
        let shown = row.show(ui, |ui| {
            ui.horizontal_top(|ui| {
                ui.spacing_mut().item_spacing.x = gap;
                for card in &shelf.cards { if picks { self.pick(ui, card, width) } else if hero { self.hero(ui, card, width) } else { self.card(ui, card, width) } }
            });
        });
        at = shown.state.offset.x;
        ui.data_mut(|d| d.insert_temp(id, (at, (shown.content_size.x - shown.inner_rect.width()).max(0.0))));
    }

    /** The phone's large card: the cover, and its words over a shade at its foot. */
    fn hero(&mut self, ui: &mut Ui, card: &Card, width: f32) {
        let (space, response) = ui.allocate_exact_size(vec2(width, width / 0.92), Sense::click());
        if ui.is_rect_visible(space) {
            let round = 18.0;
            self.cover_fill(ui, space, &card.image, round);
            shade(ui, space, space.height() * 0.45, round);
            let playing = plays(&self.playing, &card.uri);
            line(ui, pos2(space.left() + 16.0, space.bottom() - 68.0), width - 32.0, &card.title, bold(19.0), if playing { self.accent() } else { Color32::WHITE });
            if playing { self.playing_bars(ui, space.center()); }
            lines(ui, pos2(space.left() + 16.0, space.bottom() - 41.0), width - 32.0, &card.subtitle, plain(13.0), Color32::from_white_alpha(185));
            ui.painter().rect_stroke(space, round, Stroke::new(1.0_f32, Color32::from_white_alpha(if response.hovered() { 90 } else { 28 })), StrokeKind::Inside);
            if response.hovered() {
                let c = space.right_top() + vec2(-34.0, 34.0);
                ui.painter().circle_filled(c, 24.0, self.accent());
                look::draw(ui, Icon::Play, c, 22.0, Color32::BLACK);
            }
        }
        self.card_menu(&response, card);
        let disc = Rect::from_center_size(space.right_top() + vec2(-34.0, 34.0), vec2(48.0, 48.0));
        let on_disc = response.interact_pointer_pos().is_some_and(|p| disc.contains(p));
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
            if on_disc { self.play(card); } else { self.choose(card); }
        }
    }

    /** A cover filling [at] whatever its shape: cut to it, never stretched. */
    fn cover_fill(&mut self, ui: &mut Ui, at: Rect, url: &str, radius: f32) {
        ui.painter().rect_filled(at, radius, Color32::from_gray(36));
        let sharp = self.covers.get(ui.ctx(), &crate::covers::big(url)).map(|p| (p.id(), p.size_vec2()));
        let Some((id, size)) = sharp.or_else(|| self.covers.get(ui.ctx(), url).map(|p| (p.id(), p.size_vec2()))) else { return };
        egui::Image::new((id, size)).uv(crop(size, at.size())).corner_radius(radius).paint_at(ui, at);
    }

    /** The phone's "Sélection rapide": large cards of songs to start again, here the ones most heard on this PC. */
    fn quick_picks(&mut self, ui: &mut Ui) {
        if self.picks.is_none() {
            self.picks = Some(picks(&crate::history::read(&crate::cdp::home().join("listens.jsonl"))));
        }
        let cards = self.picks.clone().unwrap_or_default();
        if !cards.is_empty() { self.section_row(ui, PICKS, &home::Shelf { title: "Sélection rapide".into(), cards }, false); }
    }

    fn pick(&mut self, ui: &mut Ui, card: &Card, width: f32) {
        let (space, response) = ui.allocate_exact_size(vec2(width, 340.0), Sense::click());
        if ui.is_rect_visible(space) {
            self.cover_fill(ui, space, &card.image, 28.0);
            shade(ui, space, 170.0, 28.0);
            line(ui, pos2(space.left() + 20.0, space.bottom() - 76.0), width - 120.0, &card.title, bold(23.0), Color32::WHITE);
            line(ui, pos2(space.left() + 20.0, space.bottom() - 44.0), width - 120.0, &card.subtitle, plain(14.5), Color32::from_white_alpha(200));
            let c = space.right_bottom() - vec2(48.0, 48.0);
            ui.painter().circle_filled(c, if response.hovered() { 34.0 } else { 32.0 }, self.accent());
            look::draw(ui, Icon::Play, c, 28.0, Color32::WHITE);
        }
        self.card_menu(&response, card);
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.play(card); }
    }

    /** "Tout afficher": every card of a section, side by side. */
    fn section_page(&mut self, ui: &mut Ui) {
        let Some((name, cards)) = self.section.clone() else { return };
        title(ui, &name, 30.0);
        ui.add_space(12.0);
        self.grid(ui, &cards.iter().collect::<Vec<_>>());
    }

    /** The round that opens the settings, where the phone shows the account. */
    fn avatar(&mut self, ui: &mut Ui, s: &State) {
        if s.ready && !self.profile_asked {
            self.profile_asked = true;
            let _ = self.commands.send(Command::Fetch(Fetch::Profile, home::query("profileAttributes", serde_json::json!({}))));
        }
        let (name, image) = s.profile.clone().unwrap_or_default();
        let (space, response) = ui.allocate_exact_size(vec2(34.0, 34.0), Sense::click());
        ui.painter().circle_filled(space.center(), 17.0, self.accent());
        let initial = name.chars().next().map_or("M".to_string(), |c| c.to_uppercase().to_string());
        ui.painter().text(space.center(), Align2::CENTER_CENTER, initial, bold(14.0), Color32::BLACK);
        if !image.is_empty() {
            if let Some(picture) = self.covers.get(ui.ctx(), &image) { egui::Image::new(picture).corner_radius(17.0).paint_at(ui, space); }
        }
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
            self.profile_panel = match self.profile_panel {
                Some(_) => None,
                None => Some(crate::history::stats(&crate::history::read(&crate::cdp::home().join("listens.jsonl")), 30, crate::screens::now_ms())),
            };
        }
    }

    /** The panel under the account's picture: who, how much was heard, and the ways to everything. */
    pub fn profile_sheet(&mut self, ctx: &egui::Context, s: &State) {
        let Some(stats) = self.profile_panel.clone() else { return };
        let accent = self.accent();
        let screen = ctx.screen_rect();
        let (name, image) = s.profile.clone().unwrap_or_default();
        let width = 380.0_f32.min(screen.width() - 24.0);
        let mut go = None::<usize>;
        let shown = egui::Area::new("profile-panel".into()).anchor(Align2::RIGHT_TOP, vec2(-16.0, 62.0)).order(egui::Order::Foreground).show(ctx, |ui| {
            egui::Frame::new().fill(Color32::from_rgb(24, 24, 27)).corner_radius(22.0).inner_margin(16.0)
                .stroke(Stroke::new(1.0_f32, Color32::from_white_alpha(28)))
                .shadow(egui::Shadow { offset: [0, 10], blur: 36, spread: 0, color: Color32::from_black_alpha(170) })
                .show(ui, |ui| {
                    ui.set_width(width - 32.0);
                    let tall = screen.height() - 130.0;
                    // Without a least height the panel would keep the one it first had, and hide its foot.
                    egui::ScrollArea::vertical().max_height(tall).min_scrolled_height(tall).show(ui, |ui| {
                        ui.set_width(width - 40.0);
                        ui.horizontal(|ui| {
                            let (face, _) = ui.allocate_exact_size(vec2(64.0, 64.0), Sense::hover());
                            ui.painter().circle_filled(face.center(), 32.0, accent);
                            let initial = name.chars().next().map_or("M".to_string(), |c| c.to_uppercase().to_string());
                            ui.painter().text(face.center(), Align2::CENTER_CENTER, initial, bold(26.0), Color32::BLACK);
                            if !image.is_empty() {
                                if let Some(picture) = self.covers.get(ui.ctx(), &image) { egui::Image::new(picture).corner_radius(32.0).paint_at(ui, face); }
                            }
                            ui.add_space(8.0);
                            ui.vertical(|ui| {
                                ui.add_space(8.0);
                                title(ui, if name.is_empty() { "Mon compte" } else { &name }, 22.0);
                                if ui.add(egui::Button::new(RichText::new("Gérer le compte").font(bold(13.0)).color(accent)).frame(false)).on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { go = Some(0); }
                            });
                        });
                        ui.add_space(12.0);
                        // The last thirty days, in three figures.
                        let (row, figures) = ui.allocate_exact_size(vec2(ui.available_width(), 72.0), Sense::click());
                        let each = (row.width() - 16.0) / 3.0;
                        for (i, (value, label)) in [(stats.minutes.to_string(), "minutes"), (stats.count.to_string(), "écoutes"), (stats.streak.to_string(), "jours de suite")].into_iter().enumerate() {
                            let tile = Rect::from_min_size(row.min + vec2(i as f32 * (each + 8.0), 0.0), vec2(each, 72.0));
                            ui.painter().rect_filled(tile, 14.0, accent.gamma_multiply(if figures.hovered() { 0.28 } else { 0.18 }));
                            ui.painter().text(tile.center() - vec2(0.0, 9.0), Align2::CENTER_CENTER, value, bold(22.0), ink());
                            ui.painter().text(tile.center() + vec2(0.0, 18.0), Align2::CENTER_CENTER, label, plain(11.0), faded());
                        }
                        if figures.on_hover_cursor(egui::CursorIcon::PointingHand).on_hover_text("Ces 30 derniers jours").clicked() { go = Some(1); }
                        ui.add_space(10.0);
                        let rows = [
                            (1, Icon::Stats, "Ton récap", "Artistes, titres et minutes"),
                            (2, Icon::Note, "Écoutés récemment", "Tes derniers titres"),
                            (3, Icon::HeartFull, "Titres likés", "Ta collection"),
                            (4, Icon::Bell, "Nouveautés", "Les sorties de tes artistes"),
                            (5, Icon::Disk, "Fichiers locaux", "La musique de ce PC"),
                            (6, Icon::Volume, "Radio en direct", "Les stations du monde"),
                            (7, Icon::Devices, "Appareils", "Choisir où jouer"),
                            (8, Icon::Settings, "Paramètres", "Apparence, lecture, mémoire"),
                            (9, Icon::Keyboard, "Raccourcis clavier", "Commander au clavier"),
                        ];
                        for (n, icon, label, about) in rows {
                            if n == 5 || n == 8 { ui.separator(); }
                            let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 46.0), Sense::click());
                            if response.hovered() { ui.painter().rect_filled(space, 12.0, Color32::from_white_alpha(16)); }
                            let disc = pos2(space.left() + 24.0, space.center().y);
                            ui.painter().circle_filled(disc, 17.0, accent.gamma_multiply(0.18));
                            look::draw(ui, icon, disc, 18.0, accent);
                            line(ui, pos2(space.left() + 52.0, space.top() + 6.0), space.width() - 70.0, label, bold(14.0), ink());
                            line(ui, pos2(space.left() + 52.0, space.top() + 26.0), space.width() - 70.0, about, plain(12.0), faded());
                            look::draw(ui, Icon::Chevron, pos2(space.right() - 12.0, space.center().y), 14.0, faded());
                            if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { go = Some(n); }
                        }
                        ui.separator();
                        ui.label(RichText::new("Minuterie de sommeil").font(bold(13.0)).color(faded()));
                        ui.horizontal_wrapped(|ui| {
                            for (minutes, label) in [(0, "Non"), (15, "15 min"), (30, "30 min"), (60, "1 h")] {
                                let on = minutes == 0 && self.sleep.is_none() && !self.stop_after;
                                if chip(ui, label, on, accent) { self.sleep_in(minutes); }
                            }
                            if chip(ui, "Fin du titre", self.stop_after, accent) { (self.sleep, self.stop_after) = (None, true); }
                        });
                    });
                });
        });
        // A click elsewhere closes it; the picture that opened it does so itself.
        let elsewhere = ctx.input(|i| i.pointer.any_pressed() && i.pointer.interact_pos().is_some_and(|p| !shown.response.rect.contains(p) && p.y > 60.0));
        if elsewhere { self.profile_panel = None; }
        let Some(go) = go else { return };
        self.profile_panel = None;
        self.full = false;
        match go {
            0 => { self.open(Page::Settings); self.sub = Some(crate::options::Sub::Account); }
            1 => { self.page = Page::Stats; self.stats = None; }
            2 => {
                let (recent, _) = heard(&crate::history::read(&crate::cdp::home().join("listens.jsonl")));
                self.section = Some(("Écoutés récemment".into(), recent));
                self.page = Page::Section;
            }
            3 => {
                let liked = library_fixed(true, "", false).remove(0);
                self.choose(&liked);
            }
            4 => self.open_news(),
            5 => self.open_local(),
            6 => { self.page = Page::Radio; self.search_stations(); }
            7 => self.open_devices(),
            8 => self.open(Page::Settings),
            _ => { self.open(Page::Settings); self.sub = Some(crate::options::Sub::Shortcuts); }
        }
    }

    fn open_news(&mut self) {
        self.page = Page::News;
        let _ = self.commands.send(Command::Fetch(Fetch::News, home::news_request()));
    }

    /** The bars dancing over the cover of what plays, as on the phone; still behind a game. */
    fn playing_bars(&self, ui: &Ui, center: egui::Pos2) {
        let moving = ui.input(|i| i.viewport().focused != Some(false));
        let time = if moving { ui.input(|i| i.time) as f32 } else { 0.0 };
        ui.painter().rect_filled(Rect::from_center_size(center, vec2(26.0, 26.0)), 6.0, Color32::from_black_alpha(150));
        for n in 0..3 {
            let tall = 4.0 + 10.0 * (0.5 + 0.5 * (time * (7.0 + 2.0 * n as f32) + 2.0 * n as f32).sin());
            let left = center.x - 7.0 + 5.0 * n as f32;
            ui.painter().rect_filled(Rect::from_min_max(pos2(left, center.y + 7.0 - tall), pos2(left + 3.0, center.y + 7.0)), 1.0, self.accent());
        }
        if moving { ui.ctx().request_repaint_after(std::time::Duration::from_millis(120)); }
    }

    fn bell(&mut self, ui: &mut Ui) {
        if look::button(ui, Icon::Bell, 20.0, ink()) { self.open_news(); }
    }

    fn news_page(&mut self, ui: &mut Ui, s: &State) {
        title(ui, "Nouveautés", 32.0);
        let Some(news) = &s.news else { ui.label(RichText::new("Chargement…").color(faded())); return };
        if news.is_empty() { ui.label(RichText::new("Rien de neuf chez les artistes suivis.").color(faded())); }
        self.grid(ui, &news.iter().collect::<Vec<_>>());
    }

    fn discography_page(&mut self, ui: &mut Ui, s: &State) {
        title(ui, "Discographie", 32.0);
        let Some(all) = &s.discography else { ui.label(RichText::new("Chargement…").color(faded())); return };
        if all.is_empty() { ui.label(RichText::new("Rien à afficher ici.").color(faded())); }
        self.grid(ui, &all.iter().collect::<Vec<_>>());
    }

    fn filters(&mut self, ui: &mut Ui) {
        for (facet, label) in FILTERS {
            if (self.settings.hide_podcasts && facet == "podcasts-chip") || (self.settings.hide_audiobooks && facet == "audiobooks-chip") { continue; }
            let on = self.facet == facet;
            // Immersive picks in white, Classic in its accent.
            let fill = if self.settings.classic { self.accent() } else { ink() };
            if chip(ui, label, on, fill) && !on {
                self.facet = facet;
                let _ = self.commands.send(Command::Fetch(Fetch::Home, home::home_request(facet)));
            }
        }
    }

    fn home(&mut self, ui: &mut Ui, s: &State) {
        let Some(home) = &s.home else { ui.add_space(40.0); ui.label(RichText::new(&s.status).color(faded())); return };
        if self.settings.classic {
            ui.horizontal(|ui| { self.avatar(ui, s); ui.add_space(6.0); self.filters(ui); self.bell(ui); });
        } else {
            ui.horizontal(|ui| self.filters(ui));
        }
        ui.add_space(12.0);
        // The first shelf, untitled by Spotify, is the grid of shortcuts.
        let grid = home.shelves.first().is_some_and(|f| f.title.is_empty());
        if grid && self.settings.tiles {
            let st = &self.settings;
            let cards: Vec<Card> = home.shelves[0].cards.iter().filter(|c| shown_at_home(c, st.hide_podcasts, st.hide_audiobooks, st.hide_dj)).cloned().collect();
            let cards = liked_first(cards);
            self.tiles(ui, &cards);
        }
        if !self.settings.classic { self.quick_picks(ui); }
        for (n, shelf) in home.shelves.iter().enumerate().skip(grid as usize) {
            let st = &self.settings;
            let lead = n == grid as usize;
            if !(st.hide_podcasts || st.hide_audiobooks || st.hide_dj) { self.section_row(ui, n, shelf, lead); continue; }
            let cards: Vec<Card> = shelf.cards.iter().filter(|c| shown_at_home(c, st.hide_podcasts, st.hide_audiobooks, st.hide_dj)).cloned().collect();
            if !cards.is_empty() { self.section_row(ui, n, &home::Shelf { title: shelf.title.clone(), cards }, lead); }
        }
    }

    fn search(&mut self, ui: &mut Ui, s: &State) {
        title(ui, if self.settings.classic { "Rechercher" } else { "Recherche" }, 32.0);
        ui.add_space(8.0);
        // Classic's field is white, Immersive's a raised grey.
        let classic = self.settings.classic;
        // The field as the phone's: a glass in it, and a cross once something is typed.
        let (frame, _) = ui.allocate_exact_size(vec2(ui.available_width(), 48.0), Sense::hover());
        ui.painter().rect_filled(frame, look::corner(12.0), if classic { ink() } else { raised() });
        let text = if classic { Color32::BLACK } else { ink() };
        look::draw(ui, Icon::Search, pos2(frame.left() + 22.0, frame.center().y), 20.0, if classic { Color32::BLACK } else { faded() });
        let inner = Rect::from_min_max(pos2(frame.left() + 44.0, frame.top() + 2.0), pos2(frame.right() - 46.0, frame.bottom() - 2.0));
        let field = ui.put(inner, egui::TextEdit::singleline(&mut self.term).hint_text("Que souhaitez-vous écouter ?")
            .font(plain(16.0)).text_color(text).frame(false).vertical_align(egui::Align::Center));
        if !self.term.is_empty() {
            let cross = Rect::from_center_size(pos2(frame.right() - 24.0, frame.center().y), vec2(32.0, 32.0));
            if look::button_at(ui, cross, Icon::Close, 18.0, text) { self.term.clear(); self.focus_search = true; }
        }
        if self.focus_search { field.request_focus(); self.focus_search = false; }
        if field.changed() { self.typed_at = Some(std::time::Instant::now()); }
        if field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) && !self.term.trim().is_empty() {
            self.typed_at = None;
            self.run_search();
        }
        // Searched while typing, once the hand pauses; only Enter keeps the words.
        if let Some(at) = self.typed_at {
            let wait = std::time::Duration::from_millis(500);
            if at.elapsed() < wait { ui.ctx().request_repaint_after(wait - at.elapsed()); } else {
                self.typed_at = None;
                let words = self.term.trim();
                if words.len() > 1 { let _ = self.commands.send(Command::Fetch(Fetch::Search, home::search_request(words))); }
            }
        }
        if self.term.trim().is_empty() {
            self.recent_searches(ui);
            return self.idle_search(ui, s);
        }
        let Some(found) = &s.found else { return };
        if found.is_empty() { return crate::screens::empty(ui, Icon::Search, "Aucun résultat."); }
        let accent = self.accent();
        ui.add_space(10.0);
        ui.horizontal_wrapped(|ui| for (kind, label) in [("", "Tout"), ("Titres", "Titres"), ("Artistes", "Artistes"), ("Albums", "Albums"), ("Playlists", "Playlists")] {
            if chip(ui, label, self.search_kind == kind, accent) { self.search_kind = kind; }
        });
        let only = self.search_kind;
        if !only.is_empty() {
            self.rows(ui, &found.iter().filter(|f| f.title == only).flat_map(|f| &f.cards).collect::<Vec<_>>());
            return;
        }
        let songs = found.iter().find(|f| f.title == "Titres").map(|f| f.cards.as_slice()).unwrap_or_default();
        if let Some(best) = songs.first().or_else(|| found.first().and_then(|f| f.cards.first())) {
            // The best answer large, the other songs beside it when the window is wide.
            let others = songs.get(1..).unwrap_or_default();
            let others = &others[..others.len().min(5)];
            ui.add_space(12.0);
            if ui.available_width() >= 900.0 {
                ui.horizontal_top(|ui| {
                    ui.vertical(|ui| { ui.set_width(420.0); self.best_result(ui, best); });
                    ui.add_space(24.0);
                    ui.vertical(|ui| {
                        if !others.is_empty() { title(ui, "Titres", 22.0); ui.add_space(8.0); }
                        for card in others { self.row(ui, card); }
                    });
                });
            } else {
                self.best_result(ui, best);
                if !others.is_empty() { ui.add_space(14.0); title(ui, "Titres", 22.0); }
                for card in others { self.row(ui, card); }
            }
        }
        for (n, shelf) in found.iter().enumerate() {
            if shelf.title != "Titres" { self.shelf(ui, 100 + n, shelf); }
        }
    }

    /** "Meilleur résultat", as on the phone: the cover, the names and a button to play it. */
    fn best_result(&mut self, ui: &mut Ui, card: &Card) {
        title(ui, "Meilleur résultat", 22.0);
        ui.add_space(8.0);
        let accent = self.accent();
        let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 196.0), Sense::click());
        ui.painter().rect_filled(space, look::corner(18.0), if response.hovered() { raised().gamma_multiply(1.4) } else { raised() });
        let cover = Rect::from_min_size(space.min + vec2(18.0, 18.0), vec2(96.0, 96.0));
        self.picture(ui, cover, &card.image, if card.uri.contains(":artist:") { 48.0 } else { 10.0 });
        let room = space.width() - 36.0;
        line(ui, pos2(space.left() + 18.0, cover.bottom() + 12.0), room, &card.title, bold(24.0), ink());
        line(ui, pos2(space.left() + 18.0, cover.bottom() + 46.0), room - 60.0, &card.subtitle, plain(14.0), faded());
        let play = space.right_bottom() - vec2(38.0, 38.0);
        ui.painter().circle_filled(play, 26.0, accent);
        look::draw(ui, Icon::Play, play, 24.0, Color32::BLACK);
        self.card_menu(&response, card);
        let on_play = response.interact_pointer_pos().is_some_and(|p| p.distance(play) <= 28.0);
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
            if on_play { self.play(card); } else { self.choose(card); }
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
        ui.horizontal(|ui| {
            title(ui, "Recherches récentes", 20.0);
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                if ui.add(egui::Button::new(RichText::new("Effacer").font(bold(13.0)).color(accent)).frame(false)).clicked() {
                    self.settings.searches.clear();
                    self.settings.save(&self.settings_file);
                }
            });
        });
        ui.add_space(4.0);
        for words in self.settings.searches.clone().into_iter().take(5) {
            let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 40.0), Sense::click());
            if response.hovered() { ui.painter().rect_filled(space, 10.0, Color32::from_white_alpha(14)); }
            look::draw(ui, Icon::Search, pos2(space.left() + 20.0, space.center().y), 18.0, faded());
            line(ui, pos2(space.left() + 44.0, space.center().y - 10.0), space.width() - 90.0, &words, plain(16.0), ink());
            let cross = Rect::from_center_size(pos2(space.right() - 22.0, space.center().y), vec2(30.0, 30.0));
            if look::button_at(ui, cross, Icon::Close, 16.0, faded()) {
                self.settings.searches.retain(|w| *w != words);
                self.settings.save(&self.settings_file);
            } else if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.term = words; self.run_search(); }
        }
    }

    /** What the search page shows before anything is typed: what was last and most heard here, the
        categories, and what the followed artists just put out. */
    fn idle_search(&mut self, ui: &mut Ui, s: &State) {
        if self.heard.is_none() { self.heard = Some(heard(&crate::history::read(&crate::cdp::home().join("listens.jsonl")))); }
        let (recent, artists) = self.heard.clone().unwrap_or_default();
        if !recent.is_empty() { self.section_row(ui, 400, &home::Shelf { title: "Écoutés récemment".into(), cards: recent }, false); }
        if !artists.is_empty() { self.section_row(ui, 401, &home::Shelf { title: "Tes artistes".into(), cards: artists }, false); }
        self.browse(ui, s);
        if s.ready && s.news.is_none() && !self.news_asked {
            self.news_asked = true;
            let _ = self.commands.send(Command::Fetch(Fetch::News, home::news_request()));
        }
        if let Some(news) = s.news.as_ref().filter(|n| !n.is_empty()) {
            self.section_row(ui, 402, &home::Shelf { title: "Nouveautés de tes artistes".into(), cards: news.to_vec() }, false);
        }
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
        let across = ((ui.available_width() / 250.0) as usize).clamp(2, 7);
        let width = (ui.available_width() - 10.0 * (across - 1) as f32) / across as f32;
        for chunk in all.chunks(across) {
            ui.horizontal(|ui| {
                for card in chunk {
                    let (space, response) = ui.allocate_exact_size(vec2(width, width / 1.72), Sense::click());
                    if ui.is_rect_visible(space) {
                        let colour = Color32::from_hex(&card.subtitle).unwrap_or(raised());
                        let round = look::corner(14.0);
                        ui.painter().rect_filled(space, round, colour);
                        let art = Rect::from_min_max(pos2(space.left() + space.width() * 0.3, space.top()), space.max);
                        if let Some(picture) = self.covers.get(ui.ctx(), &card.image).map(|p| (p.id(), p.size_vec2())) {
                            // Multiplied by a light shade of the colour: every card reads as one tinted sleeve.
                            let light = Color32::from_rgb(colour.r() / 2 + 127, colour.g() / 2 + 127, colour.b() / 2 + 127);
                            let right = egui::CornerRadius { nw: 0, sw: 0, ne: round as u8, se: round as u8 };
                            egui::Image::new(picture).uv(crop(picture.1, art.size())).tint(light).corner_radius(right).paint_at(ui, art);
                        }
                        shade(ui, space, space.height() * 0.7, round);
                        lines(ui, pos2(space.left() + 14.0, space.bottom() - 52.0), width - 28.0, &card.title, bold(18.0), Color32::WHITE);
                        if response.hovered() { ui.painter().rect_stroke(space, round, Stroke::new(1.5_f32, Color32::from_white_alpha(120)), StrokeKind::Inside); }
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
        let Some(page) = &s.category else { ui.label(RichText::new("Chargement…").color(faded())); return };
        title(ui, &page.greeting, 32.0);
        if page.shelves.is_empty() { ui.label(RichText::new("Rien à afficher ici.").color(faded())); }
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
        let accent = self.accent();
        ui.horizontal(|ui| {
            title(ui, "Bibliothèque", if self.settings.classic { 24.0 } else { 32.0 });
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                self.avatar(ui, s);
                if look::round(ui, Icon::Search, "Rechercher dans la bibliothèque", if self.library_searching { accent } else { ink() }) {
                    self.library_searching = !self.library_searching;
                    self.library_find.clear();
                }
                if look::round(ui, if self.creating { Icon::Close } else { Icon::Plus }, "Nouvelle playlist", ink()) { self.creating = !self.creating; }
            });
        });
        ui.add_space(8.0);
        self.new_playlist_field(ui);
        ui.horizontal(|ui| {
            let order = if self.library_az { "Ordre alphabétique" } else { "Récents" };
            let (mark, _) = ui.allocate_exact_size(vec2(18.0, 18.0), Sense::hover());
            look::draw(ui, Icon::Sort, mark.center(), 18.0, ink());
            if ui.add(egui::Button::new(RichText::new(order).font(bold(14.0)).color(ink())).frame(false)).on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.library_az = !self.library_az; }
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                if look::button(ui, if self.settings.library_grid { Icon::Queue } else { Icon::Grid }, 20.0, ink()) {
                    self.settings.library_grid = !self.settings.library_grid;
                    self.settings.save(&self.settings_file);
                }
            });
        });
        if self.library_searching {
            ui.add_space(4.0);
            ui.add(egui::TextEdit::singleline(&mut self.library_find).hint_text("Rechercher dans la bibliothèque").margin(vec2(14.0, 10.0)).desired_width(ui.available_width() - 28.0)).request_focus();
        }
        ui.add_space(8.0);
        ui.horizontal_wrapped(|ui| {
            for (kind, label) in [(":playlist:", "Playlists"), ("me", "Par moi"), (":artist:", "Artistes"), (":album:", "Albums"), (":show:", "Podcasts")] {
                // Picked again, a chip shows everything once more, as on the phone.
                if chip(ui, label, self.filter == kind, accent) { self.filter = if self.filter == kind { "" } else { kind }; }
            }
        });
        ui.add_space(8.0);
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
        let (kind, words) = (self.filter, self.library_find.trim().to_lowercase());
        let me = s.profile.as_ref().map(|p| p.0.clone()).unwrap_or_default();
        let mut shown: Vec<&Card> = rows.iter().filter(|c| of_kind(c, kind, &me) && c.title.to_lowercase().contains(&words)).collect();
        if self.library_az { shown.sort_by_cached_key(|c| c.title.to_lowercase()); }
        // A stable sort: the pinned come first, each group keeping its order.
        shown.sort_by_key(|c| !self.settings.pinned.contains(&c.uri));
        // Liked songs, the computer's files and the radio stay on top, as on the phone.
        let fixed = library_fixed(s.folder.is_empty() && words.is_empty() && matches!(kind, "" | ":playlist:"), kind, rows.iter().any(|c| c.uri.contains(":collection")));
        shown.retain(|c| !(c.uri.contains(":collection") && !fixed.is_empty()));
        for (i, card) in fixed.iter().enumerate() { shown.insert(i, card); }
        if shown.is_empty() { crate::screens::empty(ui, Icon::Library, "Rien à afficher ici."); }
        if self.settings.library_grid { self.grid(ui, &shown); } else { self.rows(ui, &shown); }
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
        let sounding = playing && !self.playing.is_empty();
        let left = match number {
            Some(n) => {
                let at = pos2(space.left() + 14.0, space.center().y);
                if sounding { self.playing_bars(ui, at); }
                else if response.hovered() { look::draw(ui, Icon::Play, at, 16.0, ink()); }
                else { ui.painter().text(at, Align2::CENTER_CENTER, n.to_string(), plain(16.0), if playing { self.accent() } else { faded() }); }
                space.left() + 36.0
            }
            None if self.settings.row_cover => {
                let cover = Rect::from_min_size(space.min + vec2(0.0, 4.0), vec2(52.0, 52.0));
                self.picture(ui, cover, &t.image, 6.0);
                if sounding { self.playing_bars(ui, cover.center()); }
                else if response.hovered() {
                    ui.painter().rect_filled(cover, 6.0, Color32::from_black_alpha(120));
                    look::draw(ui, Icon::Play, cover.center(), 20.0, Color32::WHITE);
                }
                space.left() + 64.0
            }
            None => space.left() + 8.0,
        };
        let album_at = (space.width() >= 1100.0).then(|| space.left() + space.width() * 0.5);
        if let Some(at) = album_at { line(ui, pos2(at, space.center().y - 9.0), space.right() - at - 180.0, &t.album, plain(14.0), faded()); }
        let room = album_at.map_or(space.right() - 170.0, |at| at - 24.0) - left;
        line(ui, pos2(left, space.top() + 11.0), room, &t.title, plain(16.0), if playing { self.accent() } else { ink() });
        let mut under = left;
        if t.explicit {
            let badge = Rect::from_min_size(pos2(left, space.top() + 34.0), vec2(15.0, 15.0));
            ui.painter().rect_filled(badge, 3.0, faded());
            ui.painter().text(badge.center(), Align2::CENTER_CENTER, "E", bold(10.0), Color32::BLACK);
            under += 21.0;
        }
        line(ui, pos2(under, space.top() + 33.0), room - (under - left), &t.artists, plain(14.0), faded());
        ui.painter().hline(left..=space.right() - 8.0, space.bottom() + 1.0, Stroke::new(1.0_f32, Color32::from_white_alpha(10)));
        if self.settings.row_length { ui.painter().text(space.right_center() - vec2(8.0, 0.0), Align2::RIGHT_CENTER, clock(t.ms as f64), plain(12.0), faded()); }
        let heart = Rect::from_center_size(space.right_center() - vec2(112.0, 0.0), vec2(34.0, 34.0));
        let touch = ui.interact(heart, ui.id().with(("heart", &t.uri, &t.uid)), if self.settings.row_heart { Sense::click() } else { Sense::hover() }).on_hover_cursor(egui::CursorIcon::PointingHand);
        if self.settings.row_heart { look::draw(ui, if liked { Icon::HeartFull } else { Icon::Heart }, heart.center(), 18.0, if liked { self.accent() } else { faded() }); }
        if touch.clicked() { self.like(&t.uri); }
        if self.settings.hidden.contains(&t.uri) { ui.painter().rect_filled(space, 10.0, self.page_fill().gamma_multiply(0.65)); }
        let mut go = None;
        response.context_menu(|ui| self.song_menu(ui, t, &mut go));
        let dots = Rect::from_center_size(space.right_center() - vec2(66.0, 0.0), vec2(34.0, 34.0));
        let mut child = ui.new_child(egui::UiBuilder::new().max_rect(dots).id_salt((&t.uri, &t.uid, space.top() as i32)).layout(egui::Layout::centered_and_justified(egui::Direction::LeftToRight)));
        child.visuals_mut().widgets.inactive.weak_bg_fill = Color32::TRANSPARENT;
        let menu = child.menu_button("       ", |ui| self.song_menu(ui, t, &mut go));
        for x in [-6.0, 0.0, 6.0] { ui.painter().circle_filled(dots.center() + vec2(x, 0.0), 2.0, faded()); }
        let clicked = response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() && !touch.clicked() && !menu.response.clicked();
        if let Some((uri, name)) = go {
            self.choose(&Card { play: json!({ "contextUri": uri }), uri, title: name, subtitle: t.artists.clone(), image: t.image.clone() });
        }
        clicked
    }

    fn song_menu(&mut self, ui: &mut Ui, t: &Track, go: &mut Option<(String, String)>) {
        let hidden = self.settings.hidden.contains(&t.uri);
        let open = self.list.as_ref().map(|c| c.uri.clone()).filter(|u| self.page == Page::List && u.contains(":playlist:") && !t.uid.is_empty());
            let playlists: Vec<(String, String)> = self.state.lock().unwrap().library.as_deref().into_iter().flatten()
                .filter(|c| c.uri.contains(":playlist:")).map(|c| (c.uri.clone(), c.title.clone())).collect();
            if !t.artist_uri.is_empty() && ui.button("Aller à l’artiste").clicked() { *go = Some((t.artist_uri.clone(), t.artists.clone())); ui.close_menu(); }
            if !t.album_uri.is_empty() && ui.button("Aller à l’album").clicked() { *go = Some((t.album_uri.clone(), t.album.clone())); ui.close_menu(); }
            if ui.button(if hidden { "Ne plus masquer" } else { "Masquer ce titre" }).clicked() {
                self.settings.hide(&t.uri, (!hidden).then(|| format!("{} — {}", t.title, t.artists)).as_deref());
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
    }

    /** A playlist or an album, as on the phone: the cover's colour, the sleeve and its words, the two large
        buttons, a row of round ones, then the songs. */
    fn list_page(&mut self, ui: &mut Ui, s: &State) {
        let Some(card) = self.list.clone() else { return };
        let album = card.uri.contains(":album:");
        let playlist = card.uri.contains(":playlist:");
        let liked_songs = card.uri.contains(":collection");
        if let Some(tint) = if liked_songs { Some(Color32::from_rgb(92, 72, 214)) } else { self.covers.tint(&card.image) } {
            wash(ui, tint.gamma_multiply(0.8), Some(ui.min_rect().top() + 460.0), Color32::TRANSPARENT);
        }
        let about = s.about.as_ref().filter(|a| a.0 == card.uri).map(|a| a.1.clone()).unwrap_or_default();
        // One's own playlist can be renamed and deleted, another's kept; unknown names count as one's own.
        let mine = playlist && (about.owner.is_empty() || s.profile.as_ref().is_none_or(|p| p.0 == about.owner));
        let this = plays(&s.context, &card.uri);
        let mut actions_foot = f32::MAX;
        let wide = ui.available_width() >= 900.0;
        let side = header_art(ui.ctx().screen_rect().height(), 260.0);
        let art = |app: &mut Self, ui: &mut Ui| {
            let (space, _) = ui.allocate_exact_size(vec2(side, side), Sense::hover());
            ui.painter().rect_filled(space.translate(vec2(0.0, 10.0)).expand(4.0), 16.0, Color32::from_black_alpha(80));
            if liked_songs { liked_sleeve(ui, space); } else { app.picture(ui, space, &card.image, 12.0); }
        };
        if wide {
            ui.horizontal_top(|ui| {
                art(self, ui);
                ui.add_space(24.0);
                ui.vertical(|ui| actions_foot = self.list_info(ui, s, &card, &about, mine, this, wide));
            });
        } else {
            ui.vertical_centered(|ui| {
                art(self, ui);
                ui.add_space(18.0);
                actions_foot = self.list_info(ui, s, &card, &about, mine, this, wide);
            });
        }
        ui.add_space(18.0);
        let Some(tracks) = &s.tracks else { ui.label(RichText::new("Chargement…").color(faded())); return };
        if tracks.is_empty() { ui.label(RichText::new("Rien à afficher ici.").color(faded())); return; }
        let new: Vec<String> = tracks.iter().filter(|t| !self.checked.contains(&t.uri)).take(50).map(|t| t.uri.clone()).collect();
        self.ask_liked(new);
        ui.horizontal(|ui| {
            if tracks.len() > 8 {
                ui.add(egui::TextEdit::singleline(&mut self.find).hint_text("Rechercher dans la liste").margin(vec2(14.0, 9.0)).desired_width((ui.available_width() - 190.0).max(160.0)));
            }
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                let button = ui.add(egui::Button::new(RichText::new(format!("Trier : {}", ORDERS[self.order.min(ORDERS.len() - 1)])).font(plain(13.0)).color(ink())).fill(raised()).corner_radius(18.0).min_size(vec2(0.0, 36.0)));
                let menu = egui::Id::new("sort-menu");
                if button.clicked() { ui.memory_mut(|m| m.toggle_popup(menu)); }
                egui::popup_below_widget(ui, menu, &button, egui::PopupCloseBehavior::CloseOnClick, |ui| {
                    ui.set_min_width(180.0);
                    for (i, name) in ORDERS.iter().enumerate() { if ui.button(*name).clicked() { self.order = i; } }
                });
            });
        });
        ui.add_space(8.0);
        if ui.available_width() >= 1100.0 {
            let (head, _) = ui.allocate_exact_size(vec2(ui.available_width(), 26.0), Sense::hover());
            let small = |ui: &Ui, at: egui::Pos2, align, words: &str| { ui.painter().text(at, align, words, bold(12.0), faded()); };
            if album { small(ui, pos2(head.left() + 14.0, head.center().y), Align2::CENTER_CENTER, "#"); }
            small(ui, pos2(head.left() + if album { 36.0 } else { 64.0 }, head.center().y), Align2::LEFT_CENTER, "Titre");
            small(ui, pos2(head.left() + head.width() * 0.5, head.center().y), Align2::LEFT_CENTER, "Album");
            if self.settings.row_length { small(ui, head.right_center() - vec2(8.0, 0.0), Align2::RIGHT_CENTER, "Durée"); }
            ui.painter().hline(head.x_range(), head.bottom(), Stroke::new(1.0_f32, Color32::from_white_alpha(28)));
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
        if mine && s.more.is_none() && words.is_empty() { self.suggestions(ui, s, &card.uri); }
        if actions_foot < ui.clip_rect().top() { self.list_bar(ui.ctx(), s, &card); }
    }

    /** A list's name, maker, figures and buttons; returns where the last buttons end. */
    #[allow(clippy::too_many_arguments)]
    fn list_info(&mut self, ui: &mut Ui, s: &State, card: &Card, about: &detail::About, mine: bool, this: bool, wide: bool) -> f32 {
        let accent = self.accent();
        let album = card.uri.contains(":album:");
        let playlist = card.uri.contains(":playlist:");
        let side = header_art(ui.ctx().screen_rect().height(), 260.0);
        let foot;
            title(ui, &card.title, if wide { 44.0 } else if side < 200.0 { 24.0 } else { 30.0 });
            if !about.description.is_empty() {
                ui.add(egui::Label::new(RichText::new(&about.description).font(plain(14.0)).color(faded())).wrap());
            }
            if !about.owner.is_empty() {
                let words = ui.fonts(|f| f.layout_no_wrap(about.owner.clone(), plain(17.0), accent));
                let face = if about.image.is_empty() { 0.0 } else { 32.0 };
                let (row, _) = ui.allocate_exact_size(vec2(words.size().x + face, 26.0), Sense::hover());
                if face > 0.0 { self.picture(ui, Rect::from_min_size(row.min + vec2(0.0, 1.0), vec2(24.0, 24.0)), &about.image, 12.0); }
                ui.painter().galley(pos2(row.left() + face, row.center().y - words.size().y / 2.0), words, accent);
            } else if !card.subtitle.is_empty() { ui.label(RichText::new(&card.subtitle).font(plain(17.0)).color(accent)); }
            let kind = if album { "Album" } else if card.uri.contains(":show:") { "Podcast" } else { "Playlist" };
            let about = match &s.tracks {
                Some(tracks) if !tracks.is_empty() => {
                    let more = if s.more.is_some() { " et plus" } else { "" };
                    format!("{kind} · {} titres{more} · {}", tracks.len(), long(tracks.iter().map(|t| t.ms).sum()))
                }
                _ => kind.to_string(),
            };
            ui.label(RichText::new(about).font(plain(13.0)).color(faded()));
            ui.add_space(16.0);
            let save = album || card.uri.contains(":show:") || (playlist && !mine);
            let link = link(&card.uri);
            let circles = (1 + save as usize + link.is_some() as usize + if mine { 2 } else { 0 }) as f32 * 58.0 - 14.0;
            let (row, _) = ui.allocate_exact_size(vec2(if wide { 416.0 + circles } else { 392.0 }, 46.0), Sense::hover());
            for (i, (icon, label, shuffle)) in [(Icon::Play, "Lire", false), (Icon::Shuffle, "Aléatoire", true)].into_iter().enumerate() {
                let spot = Rect::from_min_size(row.min + vec2(i as f32 * 202.0, 0.0), vec2(190.0, 46.0));
                let pausing = !shuffle && this && !s.paused;
                let (icon, label) = if pausing { (Icon::Pause, "Pause") } else { (icon, label) };
                if look::wide_button(ui, spot, icon, label, accent, shuffle && this && s.shuffle) {
                    if pausing { self.call("player.pause", json!({})); }
                    else if !shuffle && this { self.call("player.resume", json!({})); }
                    else {
                        self.call("player.setShuffle", json!({ "on": shuffle }));
                        self.call("player.play", json!({ "contextUri": card.uri }));
                    }
                }
            }
            let row = if wide { Rect::from_min_size(row.min + vec2(416.0, 1.0), vec2(circles, 44.0)) } else {
                ui.add_space(14.0);
                ui.allocate_exact_size(vec2(circles, 44.0), Sense::hover()).0
            };
            let mut line_of = ui.new_child(egui::UiBuilder::new().max_rect(row).layout(egui::Layout::left_to_right(egui::Align::Center)));
            line_of.spacing_mut().item_spacing.x = 14.0;
            let ui_row = &mut line_of;
            if save {
                if !self.checked.contains(&card.uri) { self.ask_liked(vec![card.uri.clone()]); }
                let on = s.liked.contains(&card.uri);
                if look::round(ui_row, if on { Icon::HeartFull } else { Icon::Heart }, if on { "Retirer de la bibliothèque" } else { "Ajouter à la bibliothèque" }, if on { accent } else { ink() }) { self.like(&card.uri); }
            }
            if look::round(ui_row, Icon::Queue, "Ajouter à la file d’attente", ink()) {
                // shortcut: the first hundred only, what one request takes.
                let uris: Vec<&str> = s.tracks.iter().flat_map(|t| t.iter()).take(100).map(|t| t.uri.as_str()).collect();
                if !uris.is_empty() { self.call("queue.add", json!({ "uris": uris })); self.say("Ajouté à la file d’attente"); }
            }
            if let Some(link) = link { if look::round(ui_row, Icon::Link, "Copier le lien", ink()) { ui_row.ctx().copy_text(link); self.say("Lien copié"); } }
            if mine {
                if look::round(ui_row, Icon::Edit, "Renommer", ink()) { self.renaming = if self.renaming.is_some() { None } else { Some(card.title.clone()) }; }
                // Asked twice: there is no way back from here.
                let sure = self.deleting.as_deref() == Some(card.uri.as_str());
                if look::round(ui_row, Icon::Close, if sure { "Cliquer encore pour supprimer" } else { "Supprimer de la bibliothèque" }, if sure { Color32::from_rgb(255, 69, 58) } else { ink() }) {
                    if sure {
                        let _ = self.commands.send(Command::Change(crate::extra::leave_playlist(&card.uri), "service.call", "Playlist retirée de la bibliothèque"));
                        (self.deleting, self.library_asked, self.page) = (None, None, Page::Library);
                    } else { self.deleting = Some(card.uri.clone()); }
                }
            }
            foot = row.bottom();
            if self.deleting.as_deref() == Some(card.uri.as_str()) { ui.label(RichText::new("Cliquez encore sur la croix pour supprimer la playlist.").color(faded())); }
            if let Some(mut name) = self.renaming.take() {
                ui.add_space(8.0);
                let field = ui.add(egui::TextEdit::singleline(&mut name).margin(vec2(14.0, 9.0)).desired_width(320.0));
                let enter = field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
                if (chip(ui, "Enregistrer le nom", true, accent) || enter) && !name.trim().is_empty() {
                    let request = crate::extra::service("PlaylistAPI", "updateDetails", json!([card.uri, { "name": name.trim() }]));
                    let _ = self.commands.send(Command::Change(request, "service.call", "Playlist renommée"));
                    if let Some(list) = &mut self.list { list.title = name.trim().to_string(); }
                    self.library_asked = None;
                } else { self.renaming = Some(name); }
            }
        foot
    }

    /** "Titres recommandés" under one's own playlist, each with its "Ajouter", as on the phone. */
    fn suggestions(&mut self, ui: &mut Ui, s: &State, uri: &str) {
        if self.suggested != uri {
            self.suggested = uri.to_string();
            self.ask_suggestions(s, uri);
        }
        let Some((_, songs)) = s.recommended.as_ref().filter(|r| r.0 == uri && !r.1.is_empty()) else { return };
        let accent = self.accent();
        ui.add_space(24.0);
        ui.horizontal(|ui| {
            title(ui, "Titres recommandés", 20.0);
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                if chip(ui, "Actualiser", false, accent) { self.ask_suggestions(s, uri); }
            });
        });
        ui.add_space(6.0);
        for t in songs.iter() {
            ui.horizontal(|ui| {
                let width = ui.available_width() - 100.0;
                ui.vertical(|ui| {
                    ui.set_width(width);
                    if self.song_row(ui, t, None, s.liked.contains(&t.uri), t.uri == s.uri) {
                        self.call("player.play", json!({ "contextUri": t.uri }));
                    }
                });
                if chip(ui, "Ajouter", false, accent) {
                    let _ = self.commands.send(Command::Change(crate::extra::add_to_playlist(uri, &t.uri), "gql.query", "Titre ajouté"));
                }
            });
        }
    }

    /** Suggestions other than those the playlist holds or that were just shown. */
    fn ask_suggestions(&mut self, s: &State, uri: &str) {
        let shown = s.recommended.as_ref().filter(|r| r.0 == uri).map(|r| r.1.clone()).unwrap_or_default();
        let skip: Vec<&str> = s.tracks.iter().flat_map(|t| t.iter()).chain(shown.iter()).filter_map(|t| t.uri.strip_prefix("spotify:track:")).take(200).collect();
        let _ = self.commands.send(Command::Fetch(Fetch::Recommended(uri.to_string()), json!({ "uri": uri, "skip": skip })));
    }

    /** Once the header has scrolled away: the way back, the list's name and its play button stay in sight. */
    fn list_bar(&mut self, ctx: &egui::Context, s: &State, card: &Card) {
        let screen = ctx.screen_rect();
        egui::Area::new("list-bar".into()).fixed_pos(screen.left_top()).order(egui::Order::Foreground).show(ctx, |ui| {
            let (bar, _) = ui.allocate_exact_size(vec2(screen.width(), 60.0), Sense::click());
            ui.painter().rect_filled(bar, 0.0, self.page_fill());
            let width = page_width(screen.width() - 40.0);
            let left = screen.center().x - width / 2.0;
            let spot = |x: f32| Rect::from_center_size(pos2(x, bar.center().y), vec2(40.0, 40.0));
            if look::button_at(ui, spot(left + 20.0), Icon::Left, 22.0, ink()) { self.go_back(); }
            line(ui, pos2(left + 56.0, bar.center().y - 12.0), width - 120.0, &card.title, bold(18.0), ink());
            let pausing = plays(&s.context, &card.uri) && !s.paused;
            let at = pos2(left + width - 20.0, bar.center().y);
            ui.painter().circle_filled(at, 20.0, self.accent());
            if look::button_at(ui, spot(at.x), if pausing { Icon::Pause } else { Icon::Play }, 20.0, Color32::BLACK) {
                if pausing { self.call("player.pause", json!({})); }
                else if plays(&s.context, &card.uri) { self.call("player.resume", json!({})); }
                else { self.call("player.play", json!({ "contextUri": card.uri })); }
            }
        });
    }

    /** The song playing, large, with what drives it: the left side of the lyrics and of the queue. */
    fn now_panel(&mut self, ui: &mut Ui, s: &State, side: f32) {
        let (space, _) = ui.allocate_exact_size(vec2(side, side), Sense::hover());
        ui.painter().rect_filled(space.translate(vec2(0.0, 10.0)).expand(4.0), 20.0, Color32::from_black_alpha(80));
        self.picture(ui, space, &s.image, 16.0);
        ui.add_space(18.0);
        let (name, below, paused) = self.now(s);
        let (words, _) = ui.allocate_exact_size(vec2(side, 58.0), Sense::hover());
        line(ui, words.left_top(), side, &name, bold(24.0), ink());
        line(ui, words.left_top() + vec2(0.0, 34.0), side, &below, plain(16.0), Color32::from_white_alpha(180));
        ui.add_space(8.0);
        let (row, _) = ui.allocate_exact_size(vec2(side, 56.0), Sense::hover());
        let at = |x: f32, size: f32| Rect::from_center_size(pos2(row.left() + side * x, row.center().y), vec2(size, size));
        if look::button_at(ui, at(0.08, 40.0), Icon::Shuffle, 20.0, if s.shuffle { self.accent() } else { ink() }) { self.call("player.setShuffle", json!({ "on": !s.shuffle })); }
        if look::button_at(ui, at(0.3, 50.0), Icon::Rewind, 30.0, ink()) { self.skip(false); }
        if look::button_at(ui, at(0.5, 56.0), if paused { Icon::Play } else { Icon::Pause }, 40.0, ink()) { self.play_or_stop(s); }
        if look::button_at(ui, at(0.7, 50.0), Icon::Forward, 30.0, ink()) { self.skip(true); }
        if look::button_at(ui, at(0.92, 40.0), Icon::Repeat, 20.0, if s.repeat > 0 { self.accent() } else { ink() }) { self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 })); }
    }

    /** On a wide window the song stands still at the left while [right] scrolls beside it; above it otherwise. */
    fn beside_the_song(&mut self, ui: &mut Ui, s: &State, id: &str, right: impl FnOnce(&mut Self, &mut Ui)) {
        if ui.available_width() < TWO_PANES { return right(self, ui); }
        let tall = (ui.clip_rect().bottom() - ui.cursor().top() - if self.settings.classic { 16.0 } else { 100.0 }).max(240.0);
        ui.horizontal_top(|ui| {
            let side = (tall - 150.0).clamp(160.0, 420.0);
            ui.vertical(|ui| { ui.set_width(side); ui.add_space(((tall - side - 140.0) / 2.0).max(0.0)); self.now_panel(ui, s, side); });
            ui.add_space(56.0);
            ui.vertical(|ui| {
                egui::ScrollArea::vertical().id_salt(id).max_height(tall).auto_shrink(false).show(ui, |ui| {
                    ui.set_width(ui.available_width() - 12.0);
                    right(self, ui);
                });
            });
        });
    }

    fn queue_page(&mut self, ui: &mut Ui, s: &State) {
        title(ui, "File d’attente", 32.0);
        ui.add_space(8.0);
        let Some(queue) = &s.queue else { return crate::screens::empty(ui, Icon::Queue, "Chargement…") };
        self.beside_the_song(ui, s, "queue", |app, ui| {
            if let Some(now) = &queue.current {
                title(ui, "En cours", 20.0);
                app.song_row(ui, now, None, s.liked.contains(&now.uri), true);
                ui.add_space(14.0);
            }
            let accent = app.accent();
            ui.horizontal(|ui| {
                title(ui, "À suivre", 20.0);
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    if !queue.next.is_empty() && chip(ui, "Vider la file", false, accent) {
                        app.call("queue.clear", json!({}));
                        let _ = app.commands.send(Command::Fetch(Fetch::Queue, json!({})));
                    }
                });
            });
            ui.add_space(6.0);
            if queue.next.is_empty() { crate::screens::empty(ui, Icon::Queue, "Rien à la suite."); }
            for t in &queue.next {
                ui.horizontal(|ui| {
                    let width = ui.available_width() - 44.0;
                    ui.vertical(|ui| {
                        ui.set_width(width);
                        if app.song_row(ui, t, None, s.liked.contains(&t.uri), false) { app.call("queue.skipTo", json!({ "uri": t.uri, "uid": t.uid })); }
                    });
                    let (cross, _) = ui.allocate_exact_size(vec2(34.0, 60.0), Sense::hover());
                    if look::button_at(ui, Rect::from_center_size(cross.center(), vec2(32.0, 32.0)), Icon::Close, 16.0, faded()) {
                        app.call("queue.remove", json!({ "items": [{ "uri": t.uri, "uid": t.uid }] }));
                        let _ = app.commands.send(Command::Fetch(Fetch::Queue, json!({})));
                        app.say("Retiré de la file");
                    }
                });
            }
        });
    }

    fn lyrics_page(&mut self, ui: &mut Ui, s: &State) {
        if ui.available_width() < TWO_PANES {
            let (head, _) = ui.allocate_exact_size(vec2(ui.available_width(), 72.0), Sense::hover());
            let cover = Rect::from_min_size(head.min, vec2(72.0, 72.0));
            self.picture(ui, cover, &s.image, look::corner(10.0));
            line(ui, cover.right_top() + vec2(14.0, 12.0), head.width() - 90.0, if s.title.is_empty() { "Paroles" } else { &s.title }, bold(22.0), ink());
            line(ui, cover.right_top() + vec2(14.0, 44.0), head.width() - 90.0, &s.artists, plain(14.0), Color32::from_white_alpha(180));
            ui.add_space(20.0);
        }
        self.beside_the_song(ui, s, "lyrics", |app, ui| app.words(ui, s));
    }

    /** The song's words, large: the line being sung bright and followed, the others dim. */
    fn words(&mut self, ui: &mut Ui, s: &State) {
        let Some((uri, words)) = s.lyrics.as_ref().filter(|(uri, _)| *uri == s.uri) else {
            return crate::screens::empty(ui, Icon::Note, if s.uri.is_empty() { "Rien en lecture" } else { "Recherche des paroles…" });
        };
        if words.lines.is_empty() { return crate::screens::empty(ui, Icon::Note, "Pas de paroles pour ce titre."); }
        let now = (s.position_now() + self.settings.lyrics_offset as f64).max(0.0) as u64;
        let current = if words.synced { words.lines.iter().rposition(|(at, _)| *at <= now) } else { None };
        let accent = self.accent();
        let size = [24.0, 32.0, 42.0][self.settings.lyrics_size.min(2)];
        ui.spacing_mut().item_spacing.y = 18.0;
        ui.add_space(8.0);
        for (i, (at, text)) in words.lines.iter().enumerate() {
            let sung = words.synced && current == Some(i);
            // Faded by the distance to the line being sung.
            let away = current.map_or(1, |c| c.abs_diff(i));
            let color = if sung && self.settings.lyrics_accent { accent } else if !words.synced || sung { ink() } else { ink().gamma_multiply(if away == 1 { 0.45 } else { 0.3 }) };
            let font = bold(if sung || !words.synced { size } else { size * 0.9 });
            let shown = ui.add(egui::Label::new(RichText::new(if text.is_empty() { "♪" } else { text }).font(font).color(color)).sense(Sense::click()).wrap().halign(if self.settings.lyrics_center { egui::Align::Center } else { egui::Align::LEFT }));
            if words.synced && shown.clicked() { self.call("player.seek", json!({ "positionMs": at })); }
            // Followed as the song goes: the line being sung is brought to the middle once.
            if sung && self.lyrics_line != Some((uri.clone(), i)) {
                self.lyrics_line = Some((uri.clone(), i));
                shown.scroll_to_me(Some(egui::Align::Center));
            }
        }
        ui.horizontal(|ui| {
            if chip(ui, "Copier les paroles", false, accent) { ui.ctx().copy_text(words.lines.iter().map(|(_, l)| l.as_str()).collect::<Vec<_>>().join("\n")); }
            ui.label(RichText::new("Paroles : LRCLIB").size(11.0).color(Color32::from_white_alpha(150)));
        });
    }

    pub fn shortcuts(&mut self, ctx: &egui::Context, s: &State) {
        // While one is being changed, none acts; leaving its page gives up the change.
        if self.capturing.is_some() {
            if self.page != Page::Settings || self.sub != Some(crate::options::Sub::Shortcuts) { self.capturing = None; }
            return;
        }
        // Not while a field is typed in.
        if ctx.wants_keyboard_input() { return; }
        let done = |action: usize| {
            let Some(((ctrl, alt, shift), key)) = self.settings.keys.get(action).and_then(|k| crate::keys::read(k)) else { return false };
            ctx.input(|i| i.key_pressed(key) && i.modifiers.command == ctrl && i.modifiers.alt == alt && i.modifiers.shift == shift)
        };
        let pressed: Vec<usize> = (0..crate::keys::ACTIONS.len()).filter(|&a| done(a)).collect();
        let step = settings::STEPS[self.settings.step] as f32 / 100.0;
        for action in pressed {
            match action {
                0 => self.play_or_stop(s),
                1 => self.skip(true),
                2 => self.skip(false),
                3 => self.set_volume(self.volume + step),
                4 => self.set_volume(self.volume - step),
                5 => self.call("player.setShuffle", json!({ "on": !s.shuffle })),
                6 => self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 })),
                7 => self.open(Page::Search),
                8 => self.mute(),
                _ => {
                    let full = ctx.input(|i| i.viewport().fullscreen == Some(true));
                    ctx.send_viewport_cmd(egui::ViewportCommand::Fullscreen(!full));
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_tile_picture_resumes_its_paused_list() {
        let tap = super::picture_tap;
        assert_eq!(tap("spotify:playlist:a", true, "spotify:playlist:a"), Some("player.resume"));
        assert_eq!(tap("spotify:playlist:a", false, "spotify:playlist:a"), Some("player.pause"));
        assert_eq!(tap("spotify:playlist:a", false, "spotify:playlist:b"), None);
        assert_eq!(tap("", true, "spotify:playlist:a"), None);
    }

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
    fn the_home_page_leaves_out_what_is_asked() {
        let card = |uri: &str, subtitle: &str| crate::home::Card { uri: uri.into(), title: String::new(), subtitle: subtitle.into(), image: String::new(), play: serde_json::json!({}) };
        let (show, book, dj) = (card("spotify:show:1", "Ed"), card("spotify:show:2", crate::home::AUDIOBOOK), card(crate::home::DJ, ""));
        assert!(!super::shown_at_home(&show, true, false, false) && super::shown_at_home(&book, true, false, false));
        assert!(!super::shown_at_home(&book, false, true, false) && !super::shown_at_home(&dj, false, false, true) && super::shown_at_home(&dj, true, true, false));
    }

    #[test]
    fn home_cards_are_chosen_and_cut() {
        use crate::history::Listen;
        let l = |at, uri: &str, artist: &str| Listen { at, uri: uri.into(), title: uri.into(), artists: vec![artist.into()], ..Default::default() };
        let picks = super::picks(&[l(1, "a", "X"), l(2, "b", "Y"), l(3, "b", "Y"), l(4, "c", "X")]);
        assert_eq!(picks.iter().map(|c| c.uri.as_str()).collect::<Vec<_>>(), ["b", "c"]);
        let first = super::liked_first(picks.clone());
        assert_eq!((first.len(), first[0].uri.as_str()), (3, "spotify:collection:tracks"));
        assert_eq!(super::liked_first(first).len(), 3);
        assert_eq!((super::fitted(1360.0, 440.0, 10.0), super::fitted(300.0, 440.0, 10.0)), ((1360.0 - 20.0) / 3.0, 300.0));
        assert!(super::plays("spotify:album:a", "spotify:album:a") && super::plays("spotify:user:u:collection", "spotify:collection:tracks"));
        assert!(!super::plays("", "") && !super::plays("spotify:album:a", "spotify:album:b"));
        let mine = crate::home::Card { uri: "spotify:playlist:1".into(), title: "t".into(), subtitle: "Playlist · Lucas".into(), image: String::new(), play: serde_json::json!({}) };
        assert!(super::of_kind(&mine, "me", "Lucas") && !super::of_kind(&mine, "me", "Ana") && !super::of_kind(&mine, "me", "") && super::of_kind(&mine, "", ""));
        assert_eq!((super::library_fixed(true, "", false).len(), super::library_fixed(true, ":playlist:", false).len(), super::library_fixed(false, "", true).len()), (3, 0, 0));
        let h = |at, uri: &str, artist: &str| crate::history::Listen { at, uri: uri.into(), title: uri.into(), artists: vec![artist.into()], artist_uri: format!("spotify:artist:{artist}"), ..Default::default() };
        let (recent, artists) = super::heard(&[h(1, "a", "X"), h(3, "b", "Y"), h(2, "a", "X")]);
        assert_eq!(recent.iter().map(|c| c.uri.as_str()).collect::<Vec<_>>(), ["b", "a"]);
        assert_eq!(artists.iter().map(|c| c.title.as_str()).collect::<Vec<_>>(), ["X", "Y"]);
        let cut = super::crop(eframe::egui::vec2(100.0, 100.0), eframe::egui::vec2(200.0, 100.0));
        assert_eq!((cut.width(), cut.height()), (1.0, 0.5));
    }

    #[test]
    fn large_pictures_leave_room_under_them() {
        assert_eq!((super::header_art(620.0, 260.0), super::header_art(1010.0, 260.0), super::header_art(200.0, 260.0)), (186.0, 260.0, 120.0));
    }

    #[test]
    fn a_list_is_searched_by_title_artist_and_album() {
        let t = crate::detail::Track { uri: String::new(), uid: String::new(), title: "Borderline".into(), artists: "Tame Impala".into(), album: "The Slow Rush".into(), image: String::new(), ms: 0, ..Default::default() };
        for words in ["", "border", "impala", "slow"] { assert!(super::matches(&t, words), "{words}"); }
        assert!(!super::matches(&t, "nirvana"));
    }
}
