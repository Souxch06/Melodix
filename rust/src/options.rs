//! The settings, laid out as the phone's: the account, four large "Essentiel" tiles, grouped rows that
//! open their own page, and a search over all of them. Only what has an effect on a computer is here.

use crate::cdp::{Command, Fetch};
use crate::keys;
use crate::look::{self, bold, line, lines, plain, Icon, faded, ink};
use crate::pages::title;
use crate::look::raised;
use crate::settings::{self, ACCENTS, CAPS, ICONS, PRESETS, QUALITIES, SPEEDS, STEPS, THEMES, WIDGET_ALPHAS};
use crate::{App, Page, State};
use eframe::egui::{self, pos2, vec2, Align2, Color32, Rect, RichText, Sense, Ui};
use serde_json::json;

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Sub { Window, Appearance, Playback, Lyrics, Account, Library, Storage, Memory, Behaviour, Backup, Shortcuts, About }

/** The pages: its group on the hub ("" for the tiles), icon, name and what it holds. */
const PAGES: [(Sub, &str, Icon, &str, &str); 12] = [
    (Sub::Window, "Personnalisation", Icon::Shrink, "Fenêtre et démarrage", "Page d’ouverture, barre des tâches et clavier"),
    (Sub::Appearance, "", Icon::Palette, "Apparence", "Thèmes, couleurs, disposition et lecteur"),
    (Sub::Playback, "", Icon::Note, "Lecture", "Qualité, volume, démarrage et minuterie"),
    (Sub::Lyrics, "", Icon::Lyrics, "Paroles", "Taille, alignement et synchronisation"),
    (Sub::Account, "Compte et bibliothèque", Icon::Person, "Compte", "Connexion à Spotify"),
    (Sub::Library, "Compte et bibliothèque", Icon::Library, "Bibliothèque", "Dossiers de musique et titres masqués"),
    (Sub::Memory, "Données et performances", Icon::Gauge, "Mémoire", "Limite, veille et arrière-plan"),
    (Sub::Storage, "Données et performances", Icon::Disk, "Stockage", "Pochettes gardées sur ce PC"),
    (Sub::Behaviour, "Données et performances", Icon::Sliders, "Comportement", "Historique, recherches et diagnostic"),
    (Sub::Backup, "Application", Icon::Backup, "Sauvegarde et restauration", "Copier et remettre vos réglages"),
    (Sub::Shortcuts, "Application", Icon::Keyboard, "Raccourcis clavier", "Les voir et les changer"),
    (Sub::About, "Application", Icon::Info, "À propos", "Version, licence et code source"),
];

const APPEARANCE: [&str; 4] = ["Thèmes", "Couleurs", "Disposition", "Lecteur"];

/** The tab of the looks that holds the setting the search found. */
fn tab_of(words: &str) -> usize {
    let w = words.to_lowercase();
    let has = |list: &[&str]| list.iter().any(|x| w.contains(x));
    if has(&["accentuation", "dynamique", "personnalisée"]) { 1 }
    else if has(&["couleur des boutons", "barre de lecture", "pochette du lecteur", "poignée", "volume", "boutons du bas"]) { 3 }
    else if has(&["thème", "affichage immersif", "classique", "fond"]) && !has(&["taille"]) { 0 }
    else { 2 }
}

/** What the search finds: a setting's words and the page that holds it. */
const INDEX: [(&str, Sub); 58] = [
    ("Couleur des boutons du lecteur", Sub::Appearance),
    ("Mémoire en arrière-plan", Sub::Memory),
    ("Fondu entre les titres", Sub::Playback), ("Aléatoire et répétition à l’ouverture", Sub::Playback), ("Démarrer en mini-lecteur", Sub::Window),
    ("Masquer les livres audio", Sub::Appearance), ("Masquer le DJ", Sub::Appearance), ("Pochettes, cœurs et durées des listes", Sub::Appearance),
    ("Exporter l’historique", Sub::Behaviour),
    ("Page ouverte au lancement", Sub::Window), ("Titre dans la barre des tâches", Sub::Window), ("Toujours au premier plan", Sub::Window),
    ("Pas du volume au clavier", Sub::Window), ("Vitesse des podcasts", Sub::Playback), ("Couleur des paroles", Sub::Lyrics),
    ("Mon thème et couleurs", Sub::Appearance), ("Importer un thème", Sub::Appearance), ("Taille des pochettes d’accueil", Sub::Appearance),
    ("Listes compactes et onglets", Sub::Appearance), ("Icône de l’application", Sub::Appearance), ("Réinitialiser l’apparence", Sub::Appearance),
    ("Thèmes Catppuccin, Dracula, Nord", Sub::Appearance), ("Forme des boutons", Sub::Appearance), ("Style des barres", Sub::Appearance),
    ("Police d’écriture", Sub::Appearance), ("Couleur personnalisée", Sub::Appearance), ("Fond d’écran", Sub::Appearance),
    ("Couleurs dynamiques", Sub::Appearance), ("Style de la barre de lecture", Sub::Appearance), ("Taille de la pochette", Sub::Appearance),
    ("Barre de volume et boutons du lecteur", Sub::Appearance), ("Masquer les podcasts", Sub::Appearance),
    ("Affichage Immersif ou Classique", Sub::Appearance), ("Fond noir ou gris", Sub::Appearance), ("Couleur d’accentuation", Sub::Appearance),
    ("Taille de l’affichage", Sub::Appearance), ("Qualité du streaming", Sub::Playback), ("Retenir le volume", Sub::Playback),
    ("Reprendre la lecture à l’ouverture", Sub::Playback), ("Lancer au démarrage de Windows", Sub::Playback), ("Minuterie de sommeil", Sub::Playback),
    ("Taille des paroles", Sub::Lyrics), ("Paroles centrées", Sub::Lyrics), ("Synchronisation des paroles", Sub::Lyrics),
    ("Se déconnecter", Sub::Account), ("Dossiers de musique", Sub::Library), ("Titres masqués", Sub::Library),
    ("Limite de mémoire", Sub::Memory), ("Alléger la mémoire", Sub::Memory), ("Garder le lecteur prêt", Sub::Memory),
    ("Mettre le lecteur en veille", Sub::Memory), ("Effacer les pochettes", Sub::Storage), ("Historique d’écoute", Sub::Behaviour),
    ("Recherches récentes", Sub::Behaviour), ("Rapport de diagnostic", Sub::Behaviour), ("Sauvegarder les réglages", Sub::Backup),
    ("Raccourcis clavier", Sub::Shortcuts), ("Version et code source", Sub::About),
];


/** What stands at a row's right. */
enum End { Open, Switch(bool), Radio(bool), Value(String), Nothing }

/** One line of a group. True when clicked. */
fn row(ui: &mut Ui, first: bool, icon: Option<Icon>, name: &str, detail: &str, end: End, accent: Color32) -> bool {
    let height = if detail.is_empty() { 52.0 } else { 68.0 };
    let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), height), Sense::click());
    if !first { ui.painter().hline(space.left() + 16.0..=space.right() - 16.0, space.top(), egui::Stroke::new(1.0_f32, Color32::from_white_alpha(20))); }
    if response.hovered() { ui.painter().rect_filled(space.shrink2(vec2(4.0, 3.0)), 14.0, Color32::from_white_alpha(10)); }
    let mut left = space.left() + 16.0;
    if let Some(icon) = icon {
        let centre = pos2(left + 20.0, space.center().y);
        ui.painter().circle_filled(centre, 20.0, accent.gamma_multiply(0.18));
        look::draw(ui, icon, centre, 20.0, accent);
        left += 56.0;
    }
    let tail = match &end { End::Value(v) => 40.0 + v.chars().count() as f32 * 8.0, _ => 72.0 };
    let room = space.right() - left - tail;
    if detail.is_empty() { line(ui, pos2(left, space.center().y - 11.0), room, name, plain(16.0), ink()); }
    else {
        line(ui, pos2(left, space.top() + 14.0), room, name, plain(16.0), ink());
        line(ui, pos2(left, space.top() + 38.0), room, detail, plain(13.0), faded());
    }
    let at = pos2(space.right() - 30.0, space.center().y);
    match end {
        End::Open => look::draw(ui, Icon::Chevron, at, 18.0, faded()),
        End::Switch(on) => {
            let pill = Rect::from_center_size(pos2(space.right() - 38.0, at.y), vec2(44.0, 26.0));
            ui.painter().rect_filled(pill, 13.0, if on { accent } else { Color32::from_rgb(68, 68, 72) });
            ui.painter().circle_filled(pos2(if on { pill.right() - 13.0 } else { pill.left() + 13.0 }, at.y), 10.0, ink());
        }
        End::Radio(on) => {
            ui.painter().circle_stroke(at, 10.0, egui::Stroke::new(2.0_f32, if on { accent } else { faded() }));
            if on { ui.painter().circle_filled(at, 5.0, accent); }
        }
        End::Value(value) => { ui.painter().text(pos2(space.right() - 16.0, at.y), Align2::RIGHT_CENTER, value, plain(14.0), faded()); }
        End::Nothing => {}
    }
    response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked()
}

fn switch(ui: &mut Ui, first: bool, on: &mut bool, name: &str, detail: &str, accent: Color32) -> bool {
    let flipped = row(ui, first, None, name, detail, End::Switch(*on), accent);
    if flipped { *on = !*on; }
    flipped
}

/** A titled, rounded card of rows, as the phone groups them. */
fn group(ui: &mut Ui, header: &str, footer: &str, inside: impl FnOnce(&mut Ui)) {
    ui.add_space(18.0);
    if !header.is_empty() { ui.label(RichText::new(header).font(bold(14.0)).color(faded())); ui.add_space(4.0); }
    egui::Frame::new().fill(raised()).corner_radius(20.0).show(ui, |ui| {
        ui.set_width(ui.available_width());
        ui.spacing_mut().item_spacing.y = 0.0;
        inside(ui);
    });
    if !footer.is_empty() { ui.add_space(4.0); ui.label(RichText::new(footer).font(plain(12.0)).color(faded())); }
}

fn megabytes(bytes: u64) -> String { format!("{:.1} Mo", bytes as f64 / 1_048_576.0).replace('.', ",") }

/** A page of Melodix in small, in the five colours of the user's theme. */
fn theme_preview(ui: &Ui, space: Rect, colours: [u32; 5]) {
    let [accent, background, cards, words, quiet] = colours.map(look::rgb);
    let p = ui.painter();
    let at = |x: f32, y: f32, w: f32, h: f32| Rect::from_min_size(space.min + vec2(x, y), vec2(w, h));
    p.rect_filled(space, 16.0, background);
    p.text(space.min + vec2(16.0, 14.0), Align2::LEFT_TOP, "Bonsoir", bold(17.0), words);
    for i in 0..3 {
        let x = 16.0 + 92.0 * i as f32;
        p.rect_filled(at(x, 46.0, 84.0, 84.0), 10.0, cards);
        p.circle_filled(space.min + vec2(x + 42.0, 82.0), 20.0, accent.gamma_multiply(if i == 0 { 1.0 } else { 0.4 }));
        p.rect_filled(at(x + 10.0, 110.0, 48.0, 5.0), 2.5, words);
        p.rect_filled(at(x + 10.0, 119.0, 34.0, 4.0), 2.0, quiet);
    }
    p.rect_filled(at(12.0, 140.0, 276.0, 38.0), 19.0, cards);
    p.circle_filled(space.min + vec2(32.0, 159.0), 12.0, accent);
    p.rect_filled(at(52.0, 151.0, 100.0, 5.0), 2.5, words);
    p.rect_filled(at(52.0, 162.0, 66.0, 4.0), 2.0, accent);
    look::draw(ui, Icon::Play, space.min + vec2(266.0, 159.0), 16.0, words);
    p.rect_stroke(space, 16.0, egui::Stroke::new(1.0_f32, Color32::from_white_alpha(50)), egui::StrokeKind::Inside);
}

impl App {
    pub fn settings_page(&mut self, ui: &mut Ui, s: &State) {
        let before = self.settings.clone();
        if ui.available_width() >= crate::pages::TWO_PANES {
            let tall = (ui.clip_rect().height() - if self.settings.classic { 16.0 } else { 100.0 }).max(200.0);
            ui.horizontal_top(|ui| {
                ui.vertical(|ui| {
                    ui.set_width(340.0);
                    egui::ScrollArea::vertical().id_salt("settings-list").max_height(tall).auto_shrink(false).show(ui, |ui| { ui.set_width(328.0); self.hub(ui, s, Some(self.sub.unwrap_or(Sub::Appearance))); });
                });
                ui.add_space(20.0);
                ui.vertical(|ui| {
                    let sub = self.sub.unwrap_or(Sub::Appearance);
                    egui::ScrollArea::vertical().id_salt(("settings-page", sub as u8)).max_height(tall).auto_shrink(false).show(ui, |ui| {
                        ui.set_width(ui.available_width() - 12.0);
                        self.sub_page(ui, s, sub);
                    });
                });
            });
        } else {
            match self.sub { None => self.hub(ui, s, None), Some(sub) => self.sub_page(ui, s, sub) }
        }
        if self.settings != before {
            self.apply_look(ui.ctx());
            self.settings.save(&self.settings_file);
        }
    }

    fn open_sub(&mut self, sub: Sub) {
        self.sub = Some(sub);
        self.query.clear();
        self.confirm = false;
        if sub == Sub::Storage { self.storage = Some(crate::covers::size()); }
        if sub == Sub::Playback { self.autostart = settings::starts_with_windows(); }
    }

    /// `open`: the page shown beside the list, marked in it.
    fn hub(&mut self, ui: &mut Ui, s: &State, open: Option<Sub>) {
        let accent = self.accent();
        title(ui, "Paramètres", 32.0);
        ui.add_space(8.0);
        ui.scope(|ui| {
            ui.visuals_mut().extreme_bg_color = raised();
            ui.add(egui::TextEdit::singleline(&mut self.query).hint_text("Rechercher un paramètre").margin(vec2(16.0, 12.0)).desired_width(f32::INFINITY));
        });
        let words = self.query.trim().to_lowercase();
        if !words.is_empty() {
            let found: Vec<(&str, Sub)> = INDEX.iter().filter(|(name, _)| name.to_lowercase().contains(&words)).copied().collect();
            if found.is_empty() { ui.add_space(12.0); ui.label(RichText::new("Aucun paramètre trouvé.").color(faded())); return; }
            group(ui, "", "", |ui| for (i, (name, sub)) in found.iter().enumerate() {
                let page = PAGES.iter().find(|p| p.0 == *sub).map_or("", |p| p.3);
                if row(ui, i == 0, None, name, page, End::Open, accent) { self.appearance_tab = tab_of(name); self.open_sub(*sub); }
            });
            return;
        }
        self.profile_card(ui, s);
        ui.add_space(18.0);
        ui.label(RichText::new("Essentiel").font(bold(14.0)).color(faded()));
        ui.add_space(4.0);
        // The three first pages and the listening figures, as large tiles.
        let across = if ui.available_width() > 600.0 { 4 } else { 2 };
        let width = (ui.available_width() - 10.0 * (across - 1) as f32) / across as f32;
        let tiles = [(Icon::Palette, "Apparence", "Thèmes et affichage", Some(Sub::Appearance)), (Icon::Note, "Lecture", "Audio et démarrage", Some(Sub::Playback)),
            (Icon::Lyrics, "Paroles", "Affichage et calage", Some(Sub::Lyrics)), (Icon::Stats, "Statistiques", "Votre récap d’écoute", None)];
        for chunk in tiles.chunks(across) {
            ui.horizontal(|ui| {
                for &(icon, name, detail, sub) in chunk {
                    let (space, response) = ui.allocate_exact_size(vec2(width, 148.0), Sense::click());
                    ui.painter().rect_filled(space, 20.0, if response.hovered() { Color32::from_rgb(44, 44, 48) } else { raised() });
                    if sub.is_some() && sub == open { ui.painter().rect_stroke(space, 20.0, egui::Stroke::new(2.0_f32, accent), egui::StrokeKind::Inside); }
                    let glyph = space.min + vec2(40.0, 42.0);
                    ui.painter().circle_filled(glyph, 26.0, accent.gamma_multiply(0.18));
                    look::draw(ui, icon, glyph, 26.0, accent);
                    line(ui, space.min + vec2(14.0, 88.0), width - 28.0, name, bold(16.0), ink());
                    lines(ui, space.min + vec2(14.0, 112.0), width - 28.0, detail, plain(12.0), faded());
                    if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
                        match sub { Some(sub) => self.open_sub(sub), None => { self.page = Page::Stats; self.stats = None; } }
                    }
                }
            });
            ui.add_space(6.0);
        }
        let mut header = "";
        for chunk in PAGES.chunk_by(|a, b| a.1 == b.1) {
            if chunk[0].1.is_empty() || chunk[0].1 == header { continue; }
            header = chunk[0].1;
            group(ui, header, "", |ui| for (i, &(sub, _, icon, name, detail)) in chunk.iter().enumerate() {
                let top = ui.cursor().top();
                if row(ui, i == 0, Some(icon), name, detail, End::Open, accent) { self.open_sub(sub); }
                if open == Some(sub) {
                    let mark = egui::Rect::from_min_max(egui::pos2(ui.min_rect().left() + 2.0, top + 10.0), egui::pos2(ui.min_rect().left() + 6.0, ui.min_rect().bottom() - 10.0));
                    ui.painter().rect_filled(mark, 2.0, accent);
                }
            });
        }
    }

    /** The signed-in account at the top, as on the phone. */
    fn profile_card(&mut self, ui: &mut Ui, s: &State) {
        if s.ready && !self.profile_asked {
            self.profile_asked = true;
            let _ = self.commands.send(Command::Fetch(Fetch::Profile, crate::home::query("profileAttributes", json!({}))));
        }
        ui.add_space(14.0);
        let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 116.0), Sense::click());
        let accent = self.accent();
        ui.painter().rect_filled(space, 20.0, accent.gamma_multiply(0.22));
        let face = Rect::from_min_size(space.min + vec2(18.0, 14.0), vec2(88.0, 88.0));
        let (name, image) = s.profile.clone().unwrap_or_default();
        ui.painter().circle_filled(face.center(), 48.0, accent);
        if image.is_empty() { look::draw(ui, Icon::Person, face.center(), 40.0, Color32::BLACK); }
        else { self.picture(ui, face, &image, 44.0); }
        line(ui, pos2(face.right() + 18.0, space.top() + 36.0), space.width() - 150.0, if name.is_empty() { "Compte Spotify" } else { &name }, bold(22.0), ink());
        line(ui, pos2(face.right() + 18.0, space.top() + 68.0), space.width() - 150.0, "Gérer le compte", plain(13.0), faded());
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.open_sub(Sub::Account); }
    }

    fn sub_page(&mut self, ui: &mut Ui, s: &State, sub: Sub) {
        let accent = self.accent();
        let name = PAGES.iter().find(|p| p.0 == sub).map_or("", |p| p.3);
        title(ui, name, 28.0);
        match sub {
            Sub::Appearance => self.appearance(ui, accent),
            Sub::Window => {
                group(ui, "Page ouverte au lancement", "", |ui| for (i, name) in ["Accueil", "Bibliothèque", "Recherche"].into_iter().enumerate() {
                    if row(ui, i == 0, None, name, "", End::Radio(self.settings.start_page == i), accent) { self.settings.start_page = i; }
                });
                group(ui, "Fenêtre", "", |ui| {
                    switch(ui, true, &mut self.settings.title_song, "Titre dans la barre des tâches", "La fenêtre porte le nom du titre en cours", accent);
                    switch(ui, false, &mut self.settings.on_top, "Toujours au premier plan", "Melodix reste au-dessus des autres fenêtres", accent);
                    switch(ui, false, &mut self.settings.start_mini, "Démarrer en mini-lecteur", "Une petite fenêtre dès que le lecteur est prêt", accent);
                });
                group(ui, "Widget de jeu", "Ctrl + Alt + M l’ouvre et le ferme, même pendant un jeu en fenêtre ou plein écran fenêtré. Il se déplace à la souris.", |ui| {
                    if row(ui, true, None, "Ouvrir le widget", "Une petite fenêtre au-dessus des autres", End::Open, accent) { crate::widget::ASKED.store(true, std::sync::atomic::Ordering::Relaxed); }
                    switch(ui, false, &mut self.settings.widget_line, "Widget sur une ligne", "Une barre fine au lieu de la carte", accent);
                    switch(ui, false, &mut self.settings.widget_cover, "Pochette", "L’image du titre", accent);
                    switch(ui, false, &mut self.settings.widget_artist, "Artiste", "Sous le titre, ou à côté sur une ligne", accent);
                    switch(ui, false, &mut self.settings.widget_skip, "Précédent et suivant", "Autour du bouton de lecture", accent);
                    switch(ui, false, &mut self.settings.widget_like, "Cœur", "Pour aimer le titre", accent);
                    switch(ui, false, &mut self.settings.widget_volume, "Volume", "La barre et le bouton muet", accent);
                    switch(ui, false, &mut self.settings.widget_progress, "Barre de progression", "Le trait en bas du widget, cliquez dessus pour avancer", accent);
                    switch(ui, false, &mut self.settings.widget_time, "Temps", "Écoulé et durée du titre", accent);
                    switch(ui, false, &mut self.settings.widget_modes, "Aléatoire et répétition", "Deux boutons de plus", accent);
                    switch(ui, false, &mut self.settings.widget_lyrics, "Paroles", "La ligne chantée sous le widget", accent);
                    if row(ui, false, None, "Replacer le widget", "En haut à droite de l’écran", End::Open, accent) { self.settings.widget_at = None; }
                });
                group(ui, "Transparence du widget", "Quand la souris n’est pas dessus. La molette sur le widget règle le volume, un double-clic rouvre Melodix.", |ui| for (i, alpha) in WIDGET_ALPHAS.iter().enumerate() {
                    let name = if *alpha == 100 { "Aucune".to_string() } else { format!("{} %", 100 - alpha) };
                    if row(ui, i == 0, None, &name, "", End::Radio(self.settings.widget_fade == i), accent) { self.settings.widget_fade = i; }
                });
                group(ui, "Pas du volume au clavier", "Avec Ctrl + Haut ou Bas.", |ui| for (i, step) in STEPS.iter().enumerate() {
                    if row(ui, i == 0, None, &format!("{step} %"), "", End::Radio(self.settings.step == i), accent) { self.settings.step = i; }
                });
            }
            Sub::Playback => self.playback(ui, accent),
            Sub::Lyrics => {
                group(ui, "Taille du texte", "", |ui| for (i, label) in ["Petite", "Moyenne", "Grande"].iter().enumerate() {
                    if row(ui, i == 0, None, label, "", End::Radio(self.settings.lyrics_size == i), accent) { self.settings.lyrics_size = i; }
                });
                group(ui, "Affichage", "", |ui| {
                    switch(ui, true, &mut self.settings.lyrics_center, "Paroles centrées", "Au milieu de la page plutôt qu’à gauche", accent);
                    switch(ui, false, &mut self.settings.lyrics_tint, "Fond à la couleur de la pochette", "Derrière les paroles", accent);
                    switch(ui, false, &mut self.settings.lyrics_accent, "Ligne chantée en couleur", "Avec la couleur d’accentuation", accent);
                });
                group(ui, "Synchronisation", "Si les paroles sont en avance, choisissez une valeur négative ; en retard, positive. Source : LRCLIB.", |ui| {
                    for (i, ms) in [-1000, -500, -250, 0, 250, 500, 1000].into_iter().enumerate() {
                        let label = if ms == 0 { "Aucun décalage".to_string() } else { format!("{ms:+} ms") };
                        if row(ui, i == 0, None, &label, "", End::Radio(self.settings.lyrics_offset == ms), accent) { self.settings.lyrics_offset = ms; }
                    }
                });
            }
            Sub::Account => {
                self.profile_card(ui, s);
                group(ui, "", "La déconnexion efface aussi l’accueil, les pochettes et le dernier titre gardés sur ce PC.", |ui| {
                    let label = if self.confirm { "Confirmer la déconnexion" } else { "Se déconnecter de Spotify" };
                    if row(ui, true, Some(Icon::Person), label, "Melodix devra être relancé pour vous reconnecter", End::Nothing, accent) {
                        if self.confirm { let _ = self.commands.send(Command::SignOut); } else { self.confirm = true; }
                    }
                });
            }
            Sub::Library => self.library_settings(ui, accent),
            Sub::Memory => self.memory_settings(ui, s, accent),
            Sub::Storage => {
                let (bytes, files) = self.storage.unwrap_or_default();
                group(ui, "Pochettes", "Gardées pour s’afficher sans être retéléchargées. Au-delà de 800, les plus anciennes partent d’elles-mêmes.", |ui| {
                    row(ui, true, Some(Icon::Disk), "Place utilisée", &format!("{files} pochettes"), End::Value(megabytes(bytes)), accent);
                    if row(ui, false, None, "Effacer les pochettes", "Elles seront retéléchargées au besoin", End::Nothing, accent) {
                        let _ = std::fs::remove_dir_all(crate::covers::folder());
                        self.covers.clear();
                        self.storage = Some(crate::covers::size());
                    }
                });
            }
            Sub::Behaviour => self.behaviour(ui, accent),
            Sub::Backup => {
                group(ui, "Sauvegarde", "Le texte copié contient vos réglages, pas votre connexion Spotify.", |ui| {
                    if row(ui, true, Some(Icon::Backup), "Copier mes réglages", "Collez-les dans un fichier ou un message", End::Nothing, accent) {
                        ui.ctx().copy_text(self.settings.text());
                        self.say("Réglages copiés");
                    }
                });
                group(ui, "Restauration", "", |ui| {
                    ui.add_space(12.0);
                    ui.horizontal(|ui| {
                        ui.add_space(14.0);
                        ui.add(egui::TextEdit::singleline(&mut self.backup).hint_text("Collez ici une sauvegarde").margin(vec2(12.0, 9.0)).desired_width(ui.available_width() - 28.0));
                    });
                    ui.add_space(12.0);
                    match settings::Settings::restore(&self.backup) {
                        Some(found) => if row(ui, false, None, "Restaurer ces réglages", "Ils remplacent les réglages actuels", End::Open, accent) {
                            self.settings = settings::Settings { window: self.settings.window, ..found };
                            self.backup.clear();
                            self.say("Réglages restaurés");
                        },
                        None => if !self.backup.is_empty() { row(ui, false, None, "Ce texte n’est pas une sauvegarde de Melodix", "", End::Nothing, accent); }
                    }
                });
            }
            Sub::Shortcuts => self.shortcuts_settings(ui, accent),
            Sub::About => {
                group(ui, "", "Melodix est un logiciel libre sous licence GPL-3.0, d’après Myspoti (github.com/kota-zo/myspoti). Sans lien avec Spotify.", |ui| {
                    row(ui, true, Some(Icon::Info), "Version", "Melodix pour Windows", End::Value(env!("CARGO_PKG_VERSION").to_string()), accent);
                    if row(ui, false, None, "Code source", "github.com/Souxch06/Melodix", End::Open, accent) {
                        ui.ctx().open_url(egui::OpenUrl::new_tab("https://github.com/Souxch06/Melodix"));
                    }
                    if row(ui, false, None, "Origine du projet", "github.com/kota-zo/myspoti", End::Open, accent) {
                        ui.ctx().open_url(egui::OpenUrl::new_tab("https://github.com/kota-zo/myspoti"));
                    }
                });
            }
        }
    }

    /** Each shortcut, changed by clicking it and pressing the new keys. */
    fn shortcuts_settings(&mut self, ui: &mut Ui, accent: Color32) {
        if let Some(action) = self.capturing {
            let pressed = ui.input(|i| i.events.iter().find_map(|e| match e { egui::Event::Key { key, pressed: true, repeat: false, modifiers, .. } => Some((*key, *modifiers)), _ => None }));
            match pressed {
                Some((egui::Key::Escape, _)) => self.capturing = None,
                Some((egui::Key::Backspace | egui::Key::Delete, m)) if m.is_none() => { self.settings.keys[action].clear(); self.capturing = None; }
                // Alt + ← goes back a page.
                Some((egui::Key::ArrowLeft, m)) if m.alt => self.say("Alt + ← sert au retour"),
                Some((key, modifiers)) => {
                    let words = keys::words(modifiers, key);
                    // One shortcut, one action: the former one loses it.
                    if let Some(other) = self.settings.keys.iter().position(|k| *k == words).filter(|&o| o != action) {
                        self.settings.keys[other].clear();
                        self.say(&format!("Retiré de « {} »", keys::ACTIONS[other].0));
                    }
                    self.settings.keys[action] = words;
                    self.capturing = None;
                }
                None => {}
            }
        }
        group(ui, "", "Cliquez sur une ligne puis appuyez sur les touches. Échap annule, Suppr retire le raccourci.", |ui| {
            for (i, (what, _)) in keys::ACTIONS.iter().enumerate() {
                let waiting = self.capturing == Some(i);
                let value = if waiting { "Appuyez sur les touches…".to_string() } else { keys::shown(&self.settings.keys[i]) };
                if row(ui, i == 0, None, what, "", End::Value(value), accent) { self.capturing = if waiting { None } else { Some(i) }; }
            }
        });
        group(ui, "Toujours les mêmes", "", |ui| {
            row(ui, true, None, "Retour à la page précédente", "", End::Value("Alt + ← ou Échap".to_string()), accent);
            row(ui, false, None, "Widget de jeu, même pendant un jeu", "", End::Value("Ctrl + Alt + M".to_string()), accent);
        });
        group(ui, "", "", |ui| {
            if row(ui, true, None, "Rétablir les raccourcis d’origine", "", End::Nothing, accent) { self.settings.keys = keys::defaults(); self.capturing = None; }
        });
    }

    /** A word said under the song for a few seconds. */
    pub fn say(&self, words: &str) { self.state.lock().unwrap().notice = Some((words.to_string(), std::time::Instant::now())); }

    /** The looks as at the first start; what is not about looks stays. */
    fn reset_look(&mut self) {
        let d = settings::Settings::default();
        let s = &mut self.settings;
        (s.classic, s.accent, s.theme, s.zoom, s.preset, s.shape, s.bars, s.font, s.custom, s.wallpaper) = (d.classic, d.accent, d.theme, d.zoom, d.preset, d.shape, d.bars, d.font, d.custom, d.wallpaper);
        (s.slider, s.cover_scale, s.handle, s.volume_bar, s.player_actions, s.dynamic_accent) = (d.slider, d.cover_scale, d.handle, d.volume_bar, d.player_actions, d.dynamic_accent);
        s.buttons = d.buttons;
        (s.mine, s.card_size, s.compact, s.tab_labels, s.tiles, s.dim, s.icon) = (d.mine, d.card_size, d.compact, d.tab_labels, d.tiles, d.dim, d.icon);
    }

    /** The themes as cards in their own colours. */
    fn theme_grid(&mut self, ui: &mut Ui) {
        let across = ((ui.available_width() + 10.0) / 190.0).floor().max(2.0) as usize;
        let width = (ui.available_width() - 10.0 * (across - 1) as f32) / across as f32;
        for (row, chunk) in PRESETS.chunks(across).enumerate() {
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = 10.0;
                for (k, &(name, [a, background, cards, words, _])) in chunk.iter().enumerate() {
                    let i = row * across + k;
                    let (space, response) = ui.allocate_exact_size(vec2(width, 92.0), Sense::click());
                    // Melodix's own has no colours in the list: the mode's, never those of the theme in use.
                    let mine = if self.settings.classic { (Color32::from_rgb(30, 215, 96), Color32::from_gray(18)) } else { (Color32::from_rgb(255, 79, 123), Color32::BLACK) };
                    let (a, background, cards, words) = if i == 0 { (mine.0, mine.1, Color32::from_rgb(28, 28, 30), Color32::WHITE) } else { (look::rgb(a), look::rgb(background), look::rgb(cards), look::rgb(words)) };
                    ui.painter().rect_filled(space, 16.0, background);
                    ui.painter().rect_filled(Rect::from_min_size(space.min + vec2(12.0, 12.0), vec2(width - 24.0, 34.0)), 9.0, cards);
                    ui.painter().circle_filled(space.min + vec2(29.0, 29.0), 9.0, a);
                    ui.painter().rect_filled(Rect::from_min_size(space.min + vec2(46.0, 26.0), vec2((width - 72.0).max(10.0), 6.0)), 3.0, words.gamma_multiply(0.5));
                    line(ui, space.min + vec2(12.0, 60.0), width - 24.0, name, bold(13.0), words);
                    let chosen = self.settings.preset == i;
                    let edge = if chosen { egui::Stroke::new(2.5_f32, a) } else { egui::Stroke::new(1.0_f32, Color32::from_white_alpha(if response.hovered() { 110 } else { 40 })) };
                    ui.painter().rect_stroke(space, 16.0, edge, egui::StrokeKind::Inside);
                    if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
                        self.settings.preset = i;
                        (self.settings.accent, self.settings.theme, self.settings.dynamic_accent) = (0, 0, false);
                        self.settings.custom.clear();
                    }
                }
            });
            ui.add_space(6.0);
        }
    }

    /** The user's own theme: a small Melodix in its colours, and the five colours to pick. */
    fn my_theme(&mut self, ui: &mut Ui, accent: Color32) {
        let mine = PRESETS.len();
        // What is composed shows in the small page only; the app changes with "Appliquer".
        let mut colours = self.draft.unwrap_or(self.settings.mine);
        let on = self.settings.preset == mine && colours == self.settings.mine;
        let mut apply = false;
        egui::Frame::new().fill(raised()).corner_radius(20.0).inner_margin(18.0).show(ui, |ui| {
            ui.set_width(ui.available_width());
            ui.horizontal_wrapped(|ui| {
                ui.spacing_mut().item_spacing = vec2(22.0, 16.0);
                let (space, _) = ui.allocate_exact_size(vec2(300.0, 190.0), Sense::hover());
                theme_preview(ui, space, colours);
                if on { ui.painter().rect_stroke(space, 16.0, egui::Stroke::new(2.5_f32, accent), egui::StrokeKind::Outside); }
                ui.vertical(|ui| {
                    ui.set_width(ui.available_width().max(300.0));
                    ui.label(RichText::new(if on { "Mon thème est appliqué" } else { "Composez vos couleurs" }).font(bold(18.0)).color(ink()));
                    ui.label(RichText::new("Le rendu se voit à gauche ; rien ne change avant d’appliquer.").font(plain(13.0)).color(faded()));
                    ui.add_space(10.0);
                    ui.horizontal_wrapped(|ui| {
                        for (i, name) in ["Accent", "Fond", "Cartes", "Texte", "Discret"].into_iter().enumerate() {
                            ui.vertical(|ui| {
                                ui.set_width(82.0);
                                let c = colours[i];
                                let mut rgb = [(c >> 16) as u8, (c >> 8) as u8, c as u8];
                                // The picker's button, made large.
                                ui.spacing_mut().interact_size = vec2(82.0, 46.0);
                                if ui.color_edit_button_srgb(&mut rgb).changed() {
                                    colours[i] = (rgb[0] as u32) << 16 | (rgb[1] as u32) << 8 | rgb[2] as u32;
                                    self.draft = Some(colours);
                                }
                                ui.label(RichText::new(name).font(bold(13.0)).color(ink()));
                                ui.label(RichText::new(format!("#{c:06X}")).font(plain(11.0)).color(faded()));
                            });
                        }
                    });
                    ui.add_space(12.0);
                    ui.horizontal_wrapped(|ui| {
                        if !on && look::chip(ui, "Appliquer mon thème", true, accent) { apply = true; }
                        if self.draft.is_some_and(|d| d != self.settings.mine) && look::chip(ui, "Annuler", false, accent) { (self.draft, colours) = (None, self.settings.mine); }
                        if look::chip(ui, "Partir du thème actuel", false, accent) {
                            let of = |c: Color32| (c.r() as u32) << 16 | (c.g() as u32) << 8 | c.b() as u32;
                            colours = [accent, self.page_fill(), raised(), ink(), faded()].map(of);
                            self.draft = Some(colours);
                        }
                    });
                });
            });
            ui.add_space(14.0);
            ui.horizontal(|ui| {
                let room = ui.available_width() - if self.theme_file.is_empty() { 0.0 } else { 130.0 };
                ui.add(egui::TextEdit::singleline(&mut self.theme_file).hint_text("Ou collez ici un thème du téléphone (.json)").margin(vec2(12.0, 10.0)).desired_width(room - 24.0));
                if !self.theme_file.is_empty() && look::chip(ui, "Importer", true, accent) {
                    let mut read = self.settings.clone();
                    if read.import_theme(&self.theme_file) { self.theme_file.clear(); self.draft = Some(read.mine); self.say("Thème lu : appliquez-le pour l’utiliser"); }
                    else { self.say("Ce texte n’est pas un thème"); }
                }
            });
        });
        if apply {
            self.settings.mine = colours;
            self.draft = None;
            (self.settings.preset, self.settings.accent, self.settings.theme, self.settings.dynamic_accent) = (mine, 0, 0, false);
            self.settings.custom.clear();
        }
    }

    /** Each icon shown as it is, and the restart that puts the chosen one everywhere. */
    fn icon_choice(&mut self, ui: &mut Ui, accent: Color32) {
        // Made once: the six pictures.
        if self.icons.is_empty() {
            self.icons = (0..ICONS.len()).filter_map(|i| {
                let icon = crate::app_icon(i)?;
                let picture = egui::ColorImage::from_rgba_unmultiplied([icon.width as usize, icon.height as usize], &icon.rgba);
                Some(ui.ctx().load_texture(format!("icon-{i}"), picture, egui::TextureOptions::LINEAR))
            }).collect();
        }
        ui.horizontal_wrapped(|ui| {
            ui.spacing_mut().item_spacing = vec2(10.0, 10.0);
            for (i, &(name, _)) in ICONS.iter().enumerate() {
                let (space, response) = ui.allocate_exact_size(vec2(112.0, 124.0), Sense::click());
                let chosen = self.settings.icon == i;
                ui.painter().rect_filled(space, 18.0, if response.hovered() { Color32::from_white_alpha(20) } else { raised() });
                if chosen { ui.painter().rect_stroke(space, 18.0, egui::Stroke::new(2.5_f32, accent), egui::StrokeKind::Inside); }
                if let Some(picture) = self.icons.get(i) { egui::Image::new(picture).corner_radius(14.0).paint_at(ui, Rect::from_center_size(pos2(space.center().x, space.top() + 52.0), vec2(72.0, 72.0))); }
                ui.painter().text(pos2(space.center().x, space.bottom() - 18.0), Align2::CENTER_CENTER, name, if chosen { bold(13.0) } else { plain(13.0) }, ink());
                if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.settings.icon = i; }
            }
        });
        ui.add_space(12.0);
        if look::chip(ui, "Redémarrer Melodix", true, accent) {
            self.settings.save(&self.settings_file);
            crate::RESTART.store(true, std::sync::atomic::Ordering::Relaxed);
            self.quitting = true;
            ui.ctx().send_viewport_cmd(egui::ViewportCommand::Close);
        }
        ui.label(RichText::new("La musique s’arrête le temps du redémarrage. Le raccourci du bureau garde l’icône d’origine.").font(plain(12.0)).color(faded()));
    }

    /** Everything about the looks, as on the phone, in four tabs. */
    fn appearance(&mut self, ui: &mut Ui, accent: Color32) {
        ui.add_space(8.0);
        if let Some(tab) = look::segmented(ui, &APPEARANCE, self.appearance_tab, accent) { self.appearance_tab = tab; self.confirm = false; }
        match self.appearance_tab {
        0 => {
            group(ui, "Affichage", "", |ui| for (i, (classic, name, detail)) in [(false, "Immersif", "Barres flottantes, noir profond"), (true, "Classique", "Barres fixes, gris et vert")].into_iter().enumerate() {
                if row(ui, i == 0, None, name, detail, End::Radio(self.settings.classic == classic), accent) { self.settings.classic = classic; }
            });
            ui.add_space(18.0);
            ui.label(RichText::new("Thème").font(bold(14.0)).color(faded()));
            ui.add_space(6.0);
            self.theme_grid(ui);
            ui.add_space(18.0);
            ui.label(RichText::new("Mon thème").font(bold(14.0)).color(faded()));
            ui.add_space(6.0);
            self.my_theme(ui, accent);
            group(ui, "Fond", "", |ui| for (i, (name, _)) in THEMES.iter().enumerate() {
                if row(ui, i == 0, None, name, "", End::Radio(self.settings.theme == i), accent) { self.settings.theme = i; }
            });
            group(ui, "Fond d’écran", "Une image de votre PC derrière les pages, assombrie pour que le texte reste lisible.", |ui| {
                ui.add_space(12.0);
                ui.horizontal(|ui| {
                    ui.add_space(14.0);
                    let field = ui.add(egui::TextEdit::singleline(&mut self.folder_input).hint_text("Chemin d’une image (JPG, PNG), puis Entrée").margin(vec2(12.0, 9.0)).desired_width(ui.available_width() - 28.0));
                    if field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) {
                        let path = self.folder_input.trim().trim_matches('"').to_string();
                        if std::path::Path::new(&path).is_file() { self.settings.wallpaper = path; self.folder_input.clear(); self.say("Fond d’écran choisi"); }
                        else { self.say("Cette image n’existe pas"); }
                    }
                });
                ui.add_space(12.0);
                for (i, name) in ["Fond d’écran visible", "Assombri", "Très assombri"].into_iter().enumerate() {
                    if row(ui, false, None, name, "", End::Radio(self.settings.dim == i), accent) { self.settings.dim = i; }
                }
                if !self.settings.wallpaper.is_empty() && row(ui, false, None, "Retirer le fond d’écran", &self.settings.wallpaper.clone(), End::Nothing, accent) { self.settings.wallpaper.clear(); }
            });
        }
        1 => {
            group(ui, "Couleur d’accentuation", "", |ui| {
                ui.add_space(14.0);
                ui.horizontal(|ui| {
                    ui.add_space(16.0);
                    for (i, (name, colour)) in ACCENTS.iter().enumerate() {
                        let shown = colour.map_or(if self.settings.classic { Color32::from_rgb(30, 215, 96) } else { Color32::from_rgb(255, 79, 123) }, |[r, g, b]| Color32::from_rgb(r, g, b));
                        let (space, response) = ui.allocate_exact_size(vec2(44.0, 44.0), Sense::click());
                        ui.painter().circle_filled(space.center(), 17.0, shown);
                        if i == 0 { ui.painter().text(space.center(), Align2::CENTER_CENTER, "A", bold(14.0), Color32::BLACK); }
                        if self.settings.accent == i { ui.painter().circle_stroke(space.center(), 21.0, egui::Stroke::new(2.0_f32, ink())); }
                        if response.on_hover_text(*name).on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.settings.accent = i; }
                    }
                });
                ui.add_space(14.0);
            });
            group(ui, "Couleurs dynamiques", "", |ui| { switch(ui, true, &mut self.settings.dynamic_accent, "Suivre la pochette", "La couleur d’accentuation vient du titre en cours", accent); });
            group(ui, "Couleur personnalisée", "Un code comme #ff8800. Vide : la couleur du thème.", |ui| {
                ui.add_space(12.0);
                ui.horizontal(|ui| {
                    ui.add_space(14.0);
                    ui.add(egui::TextEdit::singleline(&mut self.settings.custom).hint_text("#rrggbb").margin(vec2(12.0, 9.0)).desired_width(200.0));
                    if let Some(colour) = settings::hex(&self.settings.custom) {
                        let (space, _) = ui.allocate_exact_size(vec2(34.0, 34.0), Sense::hover());
                        ui.painter().circle_filled(space.center(), 14.0, look::rgb(colour));
                    }
                });
                ui.add_space(12.0);
            });
        }
        2 => {
            group(ui, "Forme des boutons et des cartes", "", |ui| for (i, name) in ["Rondes", "Arrondies", "Carrées"].into_iter().enumerate() {
                if row(ui, i == 0, None, name, "", End::Radio(self.settings.shape == i), accent) { self.settings.shape = i; }
            });
            group(ui, "Style des barres", "", |ui| for (i, name) in ["Verre", "Pleines", "Contour"].into_iter().enumerate() {
                if row(ui, i == 0, None, name, "", End::Radio(self.settings.bars == i), accent) { self.settings.bars = i; }
            });
            group(ui, "Police d’écriture", "", |ui| for (i, name) in ["Celle de l’affichage", "Inter", "Manrope", "Police de Windows"].into_iter().enumerate() {
                if row(ui, i == 0, None, name, "", End::Radio(self.settings.font == i), accent) { self.settings.font = i; }
            });
            group(ui, "Taille de l’affichage", "", |ui| for (i, (zoom, name)) in [(0.8, "Très petite"), (0.9, "Petite"), (1.0, "Normale"), (1.2, "Grande")].into_iter().enumerate() {
                if row(ui, i == 0, None, name, "", End::Radio(self.settings.zoom == zoom), accent) { self.settings.zoom = zoom; }
            });
            group(ui, "Accueil et listes", "", |ui| {
                for (i, name) in ["Petites pochettes", "Pochettes moyennes", "Grandes pochettes"].into_iter().enumerate() {
                    if row(ui, i == 0, None, name, "", End::Radio(self.settings.card_size == i), accent) { self.settings.card_size = i; }
                }
                switch(ui, false, &mut self.settings.tiles, "Raccourcis en haut de l’accueil", "Les petites tuiles sous la salutation", accent);
                switch(ui, false, &mut self.settings.compact, "Listes compactes", "Plus de lignes à l’écran dans la bibliothèque", accent);
                switch(ui, false, &mut self.settings.tab_labels, "Noms sous les onglets", "Accueil, Bibliothèque, Paramètres", accent);
            });
            group(ui, "Accueil", "", |ui| { switch(ui, true, &mut self.settings.hide_podcasts, "Masquer les podcasts", "Retire les émissions et épisodes de l’accueil", accent);
                switch(ui, false, &mut self.settings.hide_audiobooks, "Masquer les livres audio", "Sur l’accueil", accent);
                switch(ui, false, &mut self.settings.hide_dj, "Masquer le DJ", "Retire le DJ de Spotify de l’accueil", accent);
            });
            group(ui, "Listes de titres", "", |ui| {
                switch(ui, true, &mut self.settings.row_cover, "Pochettes", "Devant chaque titre", accent);
                switch(ui, false, &mut self.settings.row_heart, "Cœurs", "Pour aimer un titre depuis la liste", accent);
                switch(ui, false, &mut self.settings.row_length, "Durées", "Au bout de chaque ligne", accent); });
            ui.add_space(18.0);
            ui.label(RichText::new("Icône de l’application").font(bold(14.0)).color(faded()));
            ui.add_space(6.0);
            self.icon_choice(ui, accent);
            group(ui, "", "", |ui| {
                let label = if self.confirm { "Confirmer la réinitialisation" } else { "Réinitialiser l’apparence" };
                if row(ui, true, None, label, "Thèmes, couleurs et disposition comme au premier lancement", End::Nothing, accent) {
                    if self.confirm { self.confirm = false; self.reset_look(); self.say("Apparence réinitialisée"); }
                    else { self.confirm = true; }
                }
            });
        }
        _ => {
            group(ui, "Couleur des boutons", "Boutons et barres du lecteur plein écran. Les textes restent blancs.", |ui| {
                ui.add_space(12.0);
                ui.horizontal_wrapped(|ui| {
                    ui.add_space(16.0);
                    let theme = ("Accent du thème", settings::BUTTONS_ACCENT);
                    for (name, colour) in settings::BUTTONS.into_iter().chain([theme]) {
                        let shown = if colour == settings::BUTTONS_ACCENT { accent } else { look::rgb(colour) };
                        let (space, response) = ui.allocate_exact_size(vec2(44.0, 44.0), Sense::click());
                        ui.painter().circle_filled(space.center(), 17.0, shown);
                        if colour == settings::BUTTONS_ACCENT { ui.painter().text(space.center(), Align2::CENTER_CENTER, "A", bold(14.0), Color32::BLACK); }
                        if self.settings.buttons == colour { ui.painter().circle_stroke(space.center(), 21.0, egui::Stroke::new(2.0_f32, ink())); }
                        if response.on_hover_text(name).on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.settings.buttons = colour; }
                    }
                    // Any other colour, picked by hand.
                    let c = if self.settings.buttons == settings::BUTTONS_ACCENT { 0xFFFFFF } else { self.settings.buttons };
                    let mut rgb = [(c >> 16) as u8, (c >> 8) as u8, c as u8];
                    ui.add_space(8.0);
                    if ui.color_edit_button_srgb(&mut rgb).on_hover_text("Une autre couleur").changed() {
                        self.settings.buttons = (rgb[0] as u32) << 16 | (rgb[1] as u32) << 8 | rgb[2] as u32;
                    }
                });
                ui.add_space(12.0);
            });
            group(ui, "Style de la barre de lecture", "", |ui| for (i, name) in ["Melodix", "Standard", "Ondulée", "Épaisse"].into_iter().enumerate() {
                if row(ui, i == 0, None, name, "", End::Radio(self.settings.slider == i), accent) { self.settings.slider = i; }
            });
            group(ui, "Taille de la pochette du lecteur", "", |ui| for (i, (percent, name)) in [(100, "Grande"), (85, "Moyenne"), (70, "Petite")].into_iter().enumerate() {
                if row(ui, i == 0, None, name, "", End::Radio(self.settings.cover_scale == percent), accent) { self.settings.cover_scale = percent; }
            });
            group(ui, "Lecteur", "", |ui| {
                switch(ui, true, &mut self.settings.handle, "Afficher la poignée", "En haut du lecteur, en affichage Immersif", accent);
                switch(ui, false, &mut self.settings.volume_bar, "Barre de volume", "Sous les commandes du lecteur", accent);
                switch(ui, false, &mut self.settings.player_actions, "Boutons du bas", "Paroles, appareils, file d’attente et mini-lecteur", accent);
            });
        }
        }
    }

    fn playback(&mut self, ui: &mut Ui, accent: Color32) {
        group(ui, "Qualité du streaming", "La qualité maximale dépend de votre compte Spotify.", |ui| for (i, (name, level)) in QUALITIES.iter().enumerate() {
            if row(ui, i == 0, None, name, "", End::Radio(self.settings.quality == i), accent) {
                self.settings.quality = i;
                self.call("player.setAudioQuality", json!({ "level": level }));
            }
        });
        group(ui, "Volume et reprise", "", |ui| {
            switch(ui, true, &mut self.settings.keep_volume, "Retenir le volume", "Le même à la prochaine ouverture", accent);
            switch(ui, false, &mut self.settings.resume, "Reprendre la lecture", "Le titre laissé repart à l’ouverture", accent);
            if switch(ui, false, &mut self.autostart, "Lancer au démarrage", "Melodix s’ouvre avec Windows", accent) {
                if !settings::set_start_with_windows(self.autostart) { self.say("Windows a refusé"); }
                self.autostart = settings::starts_with_windows();
            }
        });
        group(ui, "Vitesse des podcasts", "La musique reste à sa vitesse normale.", |ui| for (i, speed) in SPEEDS.iter().enumerate() {
            let name = if *speed == 1.0 { "Normale".to_string() } else { format!("{speed} ×") };
            if row(ui, i == 0, None, &name, "", End::Radio(self.settings.speed == i), accent) {
                self.settings.speed = i;
                self.call("player.setSpeed", json!({ "speed": speed }));
            }
        });
        group(ui, "Fondu entre les titres", "Le son baisse à la fin d’un titre et remonte au suivant ; les deux ne se superposent pas.", |ui| {
            for (i, (seconds, name)) in [(0, "Désactivé"), (3, "3 secondes"), (6, "6 secondes"), (10, "10 secondes")].into_iter().enumerate() {
                if row(ui, i == 0, None, name, "", End::Radio(self.settings.fade == seconds), accent) { self.settings.fade = seconds; }
            }
        });
        group(ui, "À chaque ouverture", "", |ui| {
            switch(ui, true, &mut self.settings.start_shuffle, "Activer l’aléatoire", "", accent);
            for (i, name) in ["Répétition : comme laissée", "Répéter la liste", "Répéter le titre"].into_iter().enumerate() {
                if row(ui, false, None, name, "", End::Radio(self.settings.start_repeat == i), accent) { self.settings.start_repeat = i; }
            }
        });
        group(ui, "Fin de la minuterie", "", |ui| { switch(ui, true, &mut self.settings.fade_sleep, "Baisser le son en douceur", "Pendant les 20 dernières secondes", accent); });
        let left = self.sleep.map(|at| at.saturating_duration_since(std::time::Instant::now()).as_secs());
        let footer = left.map(|s| format!("La musique s’arrêtera dans {} min {:02} s.", s / 60, s % 60)).unwrap_or_default();
        group(ui, "Minuterie de sommeil", &footer, |ui| {
            for (i, (minutes, name)) in [(0, "Désactivée"), (15, "15 minutes"), (30, "30 minutes"), (45, "45 minutes"), (60, "1 heure")].into_iter().enumerate() {
                let on = minutes == 0 && self.sleep.is_none() && !self.stop_after;
                if row(ui, i == 0, None, name, "", End::Radio(on), accent) { self.sleep_in(minutes); }
            }
            if row(ui, false, None, "À la fin du titre", "", End::Radio(self.stop_after), accent) { self.sleep = None; self.stop_after = !self.stop_after; }
        });
    }

    fn library_settings(&mut self, ui: &mut Ui, accent: Color32) {
        let mut removed = None;
        group(ui, "Dossiers de musique", "Sans dossier ajouté, Melodix lit le dossier Musique. Vous pouvez aussi déposer un dossier sur la fenêtre.", |ui| {
            for (i, folder) in self.settings.folders.iter().enumerate() {
                if row(ui, i == 0, Some(Icon::Library), folder, "Cliquer pour retirer", End::Nothing, accent) { removed = Some(i); }
            }
            ui.add_space(12.0);
            ui.horizontal(|ui| {
                ui.add_space(14.0);
                let field = ui.add(egui::TextEdit::singleline(&mut self.folder_input).hint_text("Chemin d’un dossier, puis Entrée").margin(vec2(12.0, 9.0)).desired_width(ui.available_width() - 28.0));
                if field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) {
                    let path = self.folder_input.trim().trim_matches('"').to_string();
                    if !std::path::Path::new(&path).is_dir() { self.say("Ce dossier n’existe pas"); }
                    else if !self.settings.folders.contains(&path) { self.settings.folders.push(path); self.folder_input.clear(); self.say("Dossier ajouté"); }
                }
            });
            ui.add_space(12.0);
            if row(ui, false, None, "Voir les fichiers locaux", "", End::Open, accent) { self.open_local(); }
        });
        if let Some(i) = removed { self.settings.folders.remove(i); }
        let mut back = None;
        group(ui, "Titres masqués", "Un titre masqué est passé automatiquement. Clic droit sur un titre pour le masquer.", |ui| {
            if self.settings.hidden.is_empty() { row(ui, true, None, "Aucun titre masqué", "", End::Nothing, accent); }
            for (i, uri) in self.settings.hidden.iter().enumerate() {
                let name = self.settings.hidden_names.iter().find_map(|n| n.strip_prefix(uri.as_str())?.strip_prefix('\t')).unwrap_or(uri);
                if row(ui, i == 0, None, name, "Cliquer pour ne plus masquer", End::Nothing, accent) { back = Some(uri.clone()); }
            }
        });
        if let Some(uri) = back { self.settings.hide(&uri, None); }
    }

    fn memory_settings(&mut self, ui: &mut Ui, s: &State, accent: Color32) {
        group(ui, "Limite de mémoire du lecteur", "Appliquée une minute après le lancement, et levée quelques secondes à chaque changement de titre. Plus elle est basse, plus le processeur et le disque travaillent. Si le son accroche, remontez-la.", |ui| {
            for (i, cap) in CAPS.into_iter().enumerate() {
                let label = if cap == 0 { "Aucune".to_string() } else { format!("{cap} Mo") };
                if row(ui, i == 0, None, &label, "", End::Radio(self.settings.cap == cap), accent) { self.settings.cap = cap; }
            }
        });
        group(ui, "En arrière-plan", "Réduit ou derrière une autre fenêtre : 120 Mo au plus en lecture, 60 en pause. Si le son accroche en jeu, désactivez.", |ui| {
            switch(ui, true, &mut self.settings.light_behind, "Consommer moins", "La limite baisse tant que Melodix n’est pas devant", accent);
        });
        group(ui, "Allègement", "", |ui| {
            switch(ui, true, &mut self.settings.trim, "Alléger la mémoire en pause", "Windows reprend ce que Chrome n’utilise pas", accent);
            if self.settings.trim { switch(ui, false, &mut self.settings.trim_playing, "Aussi pendant la musique", "Plus bas mais instable, et plus de processeur", accent); }
        });
        group(ui, "Lecteur", "", |ui| {
            switch(ui, true, &mut self.settings.background, "Continuer en arrière-plan", "La croix range Melodix près de l’horloge ; la musique continue", accent);
            switch(ui, false, &mut self.settings.free_memory, "Mettre le lecteur en veille", "Après 10 minutes sans musique, Chrome est fermé", accent);
            if s.asleep { row(ui, false, None, "Le lecteur est en veille", "Lancez un titre pour le réveiller", End::Nothing, accent); }
            else if s.ready && s.paused && row(ui, false, None, "Libérer la mémoire maintenant", "Ferme Chrome jusqu’au prochain titre", End::Nothing, accent) {
                let _ = self.commands.send(Command::Sleep);
            }
            if self.settings.background && row(ui, false, None, "Quitter Melodix", "Ferme vraiment l’application", End::Nothing, accent) {
                self.quitting = true;
                ui.ctx().send_viewport_cmd(egui::ViewportCommand::Close);
            }
        });
    }

    fn behaviour(&mut self, ui: &mut Ui, accent: Color32) {
        group(ui, "Historique d’écoute", "Il sert aux statistiques et reste sur ce PC.", |ui| {
            switch(ui, true, &mut self.settings.pause_history, "Mettre l’historique en pause", "Les écoutes ne sont plus comptées", accent);
            let label = if self.confirm { "Confirmer : tout effacer" } else { "Effacer l’historique" };
            if row(ui, false, None, label, "Définitif : les statistiques repartent de zéro", End::Nothing, accent) {
                if self.confirm {
                    let _ = std::fs::remove_file(crate::cdp::home().join("listens.jsonl"));
                    (self.confirm, self.stats) = (false, None);
                    self.say("Historique effacé");
                } else { self.confirm = true; }
            }
        });
        group(ui, "Export", "Un tableau CSV dans votre dossier Documents.", |ui| {
            if row(ui, true, Some(Icon::Backup), "Exporter l’historique d’écoute", "Titres, artistes, albums et durées", End::Nothing, accent) {
                let listens = crate::history::read(&crate::cdp::home().join("listens.jsonl"));
                let folder = std::env::var_os("USERPROFILE").or_else(|| std::env::var_os("HOME")).map(std::path::PathBuf::from).unwrap_or_default().join("Documents");
                let file = folder.join("melodix-historique.csv");
                let _ = std::fs::create_dir_all(&folder);
                match std::fs::write(&file, crate::history::csv(&listens)) {
                    Ok(()) => self.say("Historique exporté dans Documents"),
                    Err(_) => self.say("Impossible d’écrire dans Documents"),
                }
            }
        });
        group(ui, "Recherche", "", |ui| {
            if row(ui, true, None, "Effacer les recherches récentes", &format!("{} gardées", self.settings.searches.len()), End::Nothing, accent) {
                self.settings.searches.clear();
                self.say("Recherches effacées");
            }
        });
        group(ui, "Diagnostic", "", |ui| {
            if row(ui, true, Some(Icon::Info), "Copier le rapport", "Erreurs, temps de démarrage et consommation", End::Nothing, accent) {
                let log = std::fs::read_to_string(crate::cdp::home().join("rust.log")).unwrap_or_default();
                let last: Vec<&str> = log.lines().rev().take(150).collect();
                ui.ctx().copy_text(format!("Melodix (Rust) {}\n{}", env!("CARGO_PKG_VERSION"), last.into_iter().rev().collect::<Vec<_>>().join("\n")));
                self.say("Rapport copié");
            }
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_page_can_be_reached() {
        for (sub, ..) in PAGES { assert!(INDEX.iter().any(|(_, s)| *s == sub), "{sub:?} is found by no search"); }
        assert_eq!(megabytes(1_572_864), "1,5 Mo");
    }
}
