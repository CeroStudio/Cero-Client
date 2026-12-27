use super::Missing;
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
            "libgtk-3.so",
            (
                "GTK 3",
                ["libgtk-3-0", "gtk3", "gtk3", "gtk3", "x11-libs/gtk+:3", "gtk3"],
            ),
        ),
        (
            "libgtk-4.so",
            (
                "GTK 4",
                ["libgtk-4-1", "gtk4", "gtk4", "gtk4", "gui-libs/gtk:4", "gtk4"],
            ),
        ),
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
        (
            "libayatana-appindicator3.so",
            (
                "AppIndicator",
                [
                    "libayatana-appindicator3-1",
                    "libayatana-appindicator-gtk3",
                    "libayatana-appindicator",
                    "libayatana-appindicator3-1",
                    "dev-libs/libayatana-appindicator",
                    "libayatana-appindicator",
                ],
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
    let known = !packages.is_empty();
    let command = pm.install_cmd().filter(|_| known).map(|(program, fixed)| {
        std::iter::once(program).chain(fixed).map(String::from).chain(packages).collect()
    });
    Some(Missing { libraries, command })
}
