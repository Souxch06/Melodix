//! The icon inside melodix.exe (shortcuts, taskbar, Explorer).
fn main() {
    println!("cargo:rerun-if-changed=assets/melodix.ico");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") {
        let mut resource = winresource::WindowsResource::new();
        resource.set_icon("assets/melodix.ico");
        resource.compile().expect("the icon could not be added to the program");
    }
}
