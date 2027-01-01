//! The keyboard's shortcuts, which the user may change. Kept as words ("Ctrl+Shift+S"; empty: none).

use eframe::egui::{Key, Modifiers};

/** What can be done from the keyboard, in the order of `Settings::keys`: what it is, and its first shortcut. */
pub const ACTIONS: [(&str, &str); 10] = [
    ("Lecture ou pause", "Space"), ("Titre suivant", "Ctrl+Right"), ("Titre précédent", "Ctrl+Left"),
    ("Monter le volume", "Ctrl+Up"), ("Baisser le volume", "Ctrl+Down"), ("Lecture aléatoire", "Ctrl+S"),
    ("Répétition", "Ctrl+R"), ("Rechercher", "Ctrl+F"), ("Couper le son", "Ctrl+M"), ("Plein écran", "F11"),
];

pub fn defaults() -> Vec<String> { ACTIONS.iter().map(|a| a.1.to_string()).collect() }

pub fn words(modifiers: Modifiers, key: Key) -> String {
    let mut out = String::new();
    if modifiers.command || modifiers.ctrl { out.push_str("Ctrl+"); }
    if modifiers.alt { out.push_str("Alt+"); }
    if modifiers.shift { out.push_str("Shift+"); }
    out.push_str(key.name());
    out
}

/** The keys of [words]: Ctrl, Alt, Shift held, and the one pressed. None when nothing is assigned. */
pub fn read(words: &str) -> Option<((bool, bool, bool), Key)> {
    let mut held = (false, false, false);
    let mut rest = words;
    loop {
        if let Some(r) = rest.strip_prefix("Ctrl+") { (held.0, rest) = (true, r); }
        else if let Some(r) = rest.strip_prefix("Alt+") { (held.1, rest) = (true, r); }
        else if let Some(r) = rest.strip_prefix("Shift+") { (held.2, rest) = (true, r); }
        else { break; }
    }
    Some((held, Key::from_name(rest)?))
}

/** As shown to the user. */
pub fn shown(words: &str) -> String {
    if words.is_empty() { return "Aucun".to_string(); }
    words.split('+').map(|part| match part {
        "Space" => "Espace", "Right" => "→", "Left" => "←", "Up" => "↑", "Down" => "↓", "Shift" => "Maj",
        "Enter" => "Entrée", "Home" => "Origine", "End" => "Fin", "PageUp" => "Page ↑", "PageDown" => "Page ↓", "Insert" => "Inser",
        other => other,
    }).collect::<Vec<_>>().join(" + ")
}

#[cfg(test)]
mod tests {
    use eframe::egui::{Key, Modifiers};

    #[test]
    fn a_shortcut_is_written_and_read_back() {
        let ctrl_shift = Modifiers { ctrl: true, command: true, shift: true, ..Default::default() };
        for key in [Key::ArrowRight, Key::Space, Key::S, Key::F11, Key::Num1, Key::Plus] {
            assert_eq!(super::read(&super::words(ctrl_shift, key)), Some(((true, false, true), key)));
        }
        assert!(super::defaults().iter().all(|d| super::read(d).is_some()));
        assert_eq!((super::read(""), super::shown("Ctrl+Right")), (None, "Ctrl + →".to_string()));
    }
}
