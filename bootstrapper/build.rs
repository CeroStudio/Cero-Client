//! The icon of the .exe on Windows. windres comes with the gcc that builds the launcher.

use std::path::Path;
use std::process::Command;

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-changed=icon.rc");
    println!("cargo:rerun-if-changed=../assets/favicon.ico");
    let system = |name: &str| std::env::var(format!("CARGO_CFG_TARGET_{name}")).unwrap_or_default();
    if system("OS") != "windows" {
        return;
    }
    // The linker of Microsoft reads .res files, the one of GNU only objects.
    let (format, file) = if system("ENV") == "msvc" { ("res", "icon.res") } else { ("coff", "icon.o") };
    let output = Path::new(&std::env::var("OUT_DIR").unwrap()).join(file);
    let windres = if cfg!(windows) { "windres" } else { "x86_64-w64-mingw32-windres" };
    let built = Command::new(windres).args(["-I../assets", "-O", format, "icon.rc", "-o"]).arg(&output).status();
    assert!(built.is_ok_and(|status| status.success()), "{windres} could not build icon.rc");
    println!("cargo:rustc-link-arg-bins={}", output.display());
}
