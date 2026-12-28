use super::Missing;
use crate::platform;
use std::path::Path;
use std::process::Command;
use std::fs;

#[allow(dead_code)]
#[derive(Clone, Copy, PartialEq)]
enum Pm {
    Apt,
    Dnf,
    Pacman,
    Zypper,
    Emerge,
    Pkg,
    Unknown,
}

impl Pm {
    fn install_cmd(self) -> Option<(&'static str, Vec<&'static str>)> {
        match self {
            Pm::Apt => Some(("apt-get", vec!["install", "-y"])),
            Pm::Dnf => Some(("dnf", vec!["install", "-y"])),
            Pm::Pacman => Some(("pacman", vec!["-S", "--needed", "--noconfirm"])),
            Pm::Zypper => Some(("zypper", vec!["install", "-y"])),
            Pm::Emerge => Some(("emerge", vec!["--noreplace"])),
            Pm::Pkg => Some(("pkg", vec!["install", "-y"])),
            Pm::Unknown => None,
        }
    }
}

fn have(cmd: &str) -> bool {
    Command::new(cmd)
        .arg("--version")
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .status()
        .map(|s| s.success())
        .unwrap_or(false)
}

#[cfg(target_os = "freebsd")]
fn detect_pm() -> Pm {
    if have("pkg") {
        Pm::Pkg
    } else {
        Pm::Unknown
    }
}

#[cfg(target_os = "linux")]
fn detect_pm() -> Pm {
    let id = fs::read_to_string("/etc/os-release")
        .map(|c| c.to_lowercase())
        .unwrap_or_default();

    if (id.contains("id=arch") || id.contains("id_like=arch")) && have("pacman") {
        return Pm::Pacman;
    }
    if (id.contains("gentoo") || id.contains("id_like=gentoo")) && have("emerge") {
        return Pm::Emerge;
    }
    if (id.contains("fedora")
        || id.contains("rhel")
        || id.contains("centos")
        || id.contains("id_like=fedora"))
        && have("dnf")
    {
        return Pm::Dnf;
    }
    if (id.contains("suse") || id.contains("opensuse")) && have("zypper") {
        return Pm::Zypper;
    }
    if id.contains("debian")
        || id.contains("ubuntu")
        || id.contains("mint")
        || id.contains("id_like=debian")
    {
        if have("apt-get") {
            return Pm::Apt;
        }
    }

    for (cmd, pm) in [
        ("apt-get", Pm::Apt),
        ("dnf", Pm::Dnf),
        ("pacman", Pm::Pacman),
        ("zypper", Pm::Zypper),
        ("emerge", Pm::Emerge),
    ] {
        if have(cmd) {
            return pm;
        }
    }
    Pm::Unknown
}

fn pkg_for(lib: &str) -> Option<(&'static str, [&'static str; 6])> {
    let table: &[(&str, (&str, [&str; 6]))] = &[
        (
            "libglib-2.0.so",
            (
                "GLib",
                [
                    "libglib2.0-0",
                    "glib2",
                    "glib2",
                    "glib2",
                    "dev-libs/glib",
                    "glib",
                ],
            ),
        ),
        (
            "libgio-2.0.so",
            (
                "GIO",
                [
                    "libglib2.0-0",
                    "glib2",
                    "glib2",
                    "glib2",
                    "dev-libs/glib",
                    "glib",
                ],
            ),
        ),
        (
            "libssl.so",
            (
                "OpenSSL",
                [
                    "libssl3",
                    "openssl-libs",
                    "openssl",
                    "libopenssl3",
                    "dev-libs/openssl",
                    "openssl",
                ],
            ),
        ),
        (
            "libcrypto.so",
            (
                "OpenSSL crypto",
                [
                    "libssl3",
                    "openssl-libs",
                    "openssl",
                    "libopenssl3",
                    "dev-libs/openssl",
                    "openssl",
                ],
            ),
        ),
        (
            "libcurl.so",
            (
                "cURL",
                ["libcurl4", "libcurl", "curl", "libcurl4", "net-misc/curl", "curl"],
            ),
        ),
        (
            "libX11.so",
            (
                "libX11",
                ["libx11-6", "libX11", "libx11", "libX11-6", "x11-libs/libX11", "libX11"],
            ),
        ),
        (
            "libxdo.so",
            (
                "libxdo",
                ["libxdo3", "libxdo", "xdotool", "libxdo3", "x11-misc/xdotool", "xdotool"],
            ),
        ),
    ];
    for (key, v) in table {
        if lib.starts_with(key) {
            return Some(*v);
        }
    }
    None
}

fn pkg_index(pm: Pm) -> usize {
    match pm {
        Pm::Apt => 0,
        Pm::Dnf => 1,
        Pm::Pacman => 2,
        Pm::Zypper => 3,
        Pm::Emerge => 4,
        Pm::Pkg => 5,
        Pm::Unknown => 0,
    }
}

fn missing_libs(binary: &Path) -> Vec<String> {
    let Ok(out) = Command::new("ldd").arg(binary).output() else {
        return vec![];
    };
    let text = String::from_utf8_lossy(&out.stdout);
    text.lines()
        .filter(|l| l.contains("not found") || l.contains("=> not found"))
        .filter_map(|l| l.split_whitespace().next().map(String::from))
        .collect()
}

pub fn check(binary: &Path) -> Option<Missing> {
    let libraries = missing_libs(binary);
    if libraries.is_empty() {
        return None;
    }
    let pm = detect_pm();
    let mut packages: Vec<String> = Vec::new();
    for lib in &libraries {
        packages.extend(pkg_for(lib).map(|(_, names)| names[pkg_index(pm)].to_string()));
    }
    packages.sort();
    packages.dedup();
    Some(Missing { libraries, command: install(pm, packages) })
}

fn install(pm: Pm, packages: Vec<String>) -> Option<Vec<String>> {
    let (program, fixed) = pm.install_cmd().filter(|_| !packages.is_empty())?;
    Some(std::iter::once(program).chain(fixed).map(String::from).chain(packages).collect())
}

/// Something of the system that lets the player choose a file: the portal with one of its backends, or the
/// programs that the launcher uses without it.
fn has_picker() -> bool {
    let folders = std::env::var("XDG_DATA_DIRS").ok().filter(|folders| !folders.is_empty());
    let folders = folders.unwrap_or_else(|| "/usr/local/share:/usr/share".into());
    let folders: Vec<&Path> = folders.split(':').map(Path::new).collect();
    let portal = folders.iter().any(|folder| folder.join("dbus-1/services/org.freedesktop.portal.Desktop.service").exists());
    let backend = || {
        folders.iter().filter_map(|folder| fs::read_dir(folder.join("xdg-desktop-portal/portals")).ok()).flatten().flatten()
            .any(|file| fs::read_to_string(file.path()).is_ok_and(|text| text.contains("org.freedesktop.impl.portal.FileChooser")))
    };
    portal && backend() || platform::has("kdialog") || platform::has("zenity")
}

/// The launcher starts without it, but its buttons that open a file do nothing useful.
pub fn check_picker() -> Option<Missing> {
    if has_picker() {
        return None;
    }
    let pm = detect_pm();
    let kde = std::env::var("XDG_CURRENT_DESKTOP").is_ok_and(|name| name.contains("KDE"));
    let (portal, backend) = match pm {
        Pm::Emerge => ("sys-apps/xdg-desktop-portal", "sys-apps/xdg-desktop-portal-gtk"),
        Pm::Apt | Pm::Dnf | Pm::Pacman if kde => ("xdg-desktop-portal", "xdg-desktop-portal-kde"),
        _ => ("xdg-desktop-portal", "xdg-desktop-portal-gtk"),
    };
    let packages = vec![portal.to_string(), backend.to_string()];
    Some(Missing { libraries: vec![portal.to_string()], command: install(pm, packages) })
}
