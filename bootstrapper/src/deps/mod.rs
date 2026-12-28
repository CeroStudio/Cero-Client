#[cfg(any(target_os = "linux", target_os = "freebsd"))]
mod linux;

#[cfg(any(target_os = "linux", target_os = "freebsd"))]
pub use linux::{check, check_picker};

/// What the launcher needs and that the system does not have.
#[cfg_attr(not(any(target_os = "linux", target_os = "freebsd")), allow(dead_code))]
pub struct Missing {
    pub libraries: Vec<String>,
    /// Program and arguments that install them as root, if we know their packages.
    pub command: Option<Vec<String>>,
}

#[cfg(not(any(target_os = "linux", target_os = "freebsd")))]
pub fn check(_: &std::path::Path) -> Option<Missing> {
    None
}

#[cfg(not(any(target_os = "linux", target_os = "freebsd")))]
pub fn check_picker() -> Option<Missing> {
    None
}
