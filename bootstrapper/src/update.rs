use crate::archive::extract_zip;
use crate::http;
use crate::log::Log;
use crate::platform::{self, BOOTSTRAPPER_NAME, LAUNCHER_NAME, RELEASES};
use crate::window::View;
use std::fs;
use std::path::{Path, PathBuf};

/// Added to the name of a file that is being replaced: on Windows, a program that runs cannot be deleted.
pub const OLD: &str = ".cero-old";

#[derive(Debug)]
pub enum Failure {
    Network(String),
    Damaged(String),
    Files(String),
    /// The player closed the window.
    Closed,
}

struct Package {
    zip: String,
    folder: PathBuf,
    /// Its program: installed again if it is missing.
    program: Option<&'static str>,
}

impl Package {
    fn stamp(&self) -> PathBuf {
        self.folder.join(format!("{}.sha256", self.zip))
    }

    fn is_current(&self, wanted: &str) -> bool {
        if self.program.is_some_and(|name| !self.folder.join(name).is_file()) {
            return false;
        }
        if fs::read_to_string(self.stamp()).is_ok_and(|hash| hash.trim().eq_ignore_ascii_case(wanted)) {
            return true;
        }
        // Older versions kept the whole archive for that.
        let archive = self.folder.join(&self.zip);
        let same = http::sha256_file(&archive).is_some_and(|hash| hash.eq_ignore_ascii_case(wanted));
        if same && fs::write(self.stamp(), wanted).is_ok() {
            let _ = fs::remove_file(archive);
        }
        same
    }
}

fn packages(bin: &Path) -> Vec<Package> {
    let mut all = Vec::new();
    // First, so that the next start has the fixes even if the rest fails.
    if let Some(own) = std::env::current_exe().ok().and_then(|exe| exe.parent().map(Path::to_path_buf)) {
        if own.join(BOOTSTRAPPER_NAME).is_file() {
            all.push(Package { zip: platform::bootstrapper_zip_name(), folder: own, program: Some(BOOTSTRAPPER_NAME) });
        }
    }
    all.push(Package { zip: platform::client_zip_name(), folder: bin.into(), program: Some(LAUNCHER_NAME) });
    if cfg!(windows) {
        all.push(Package { zip: "CeroClient_windows_dll.zip".into(), folder: bin.into(), program: None });
    }
    all
}

pub fn is_installed(bin: &Path) -> bool {
    bin.join(LAUNCHER_NAME).is_file()
}

/// Installs what changed. The window opens if there is something to download.
pub fn run(agent: &ureq::Agent, bin: &Path, view: &View, log: &Log) -> Result<(), Failure> {
    view.step("step.check");
    let checksums = http::get_text(agent, &format!("{RELEASES}/checksums.txt")).map_err(Failure::Network)?;
    let mut wanted = Vec::new();
    for package in packages(bin) {
        let hash = http::lookup_checksum(&checksums, &package.zip)
            .ok_or_else(|| Failure::Damaged(format!("checksums.txt: {}", package.zip)))?;
        if package.is_current(&hash) {
            log.ok(&format!("{} already up to date", package.zip));
        } else {
            wanted.push((package, hash));
        }
    }
    if wanted.is_empty() {
        return Ok(());
    }

    view.step("step.download");
    view.show();
    let sizes: Vec<u64> = wanted.iter().map(|(package, _)| http::size(agent, &format!("{RELEASES}/{}", package.zip))).collect();
    let total = if sizes.contains(&0) { 0 } else { sizes.iter().sum() };
    let mut before = 0;
    for ((package, hash), size) in wanted.iter().zip(&sizes) {
        log.info(&format!("↓ {}", package.zip));
        let archive = package.folder.join(format!("{}.part", package.zip));
        let result = http::download(agent, &format!("{RELEASES}/{}", package.zip), &archive, |done| {
            view.progress(before + done, total);
            !view.is_closed()
        });
        let result = result.and_then(|()| match http::sha256_file(&archive) {
            Some(found) if found.eq_ignore_ascii_case(hash) => Ok(()),
            _ => Err(Failure::Damaged(package.zip.clone())),
        });
        if result.is_err() {
            for (package, _) in &wanted {
                let _ = fs::remove_file(package.folder.join(format!("{}.part", package.zip)));
            }
            return result;
        }
        before += size;
    }

    // Everything is here: the connection is no longer needed.
    view.step("step.install");
    for (package, hash) in &wanted {
        let archive = package.folder.join(format!("{}.part", package.zip));
        let result = install(package, &archive);
        let _ = fs::remove_file(&archive);
        result.map_err(Failure::Files)?;
        fs::write(package.stamp(), hash).map_err(|e| Failure::Files(e.to_string()))?;
        log.ok(&format!("{} updated", package.zip));
    }
    Ok(())
}

fn install(package: &Package, archive: &Path) -> Result<(), String> {
    let new = package.folder.join(format!("{}.new", package.zip));
    let result = extract_zip(archive, &new).and_then(|files| {
        if let Some(program) = package.program {
            if !files.iter().any(|file| file == Path::new(program)) {
                return Err(format!("{}: {program}", package.zip));
            }
            platform::make_executable(&new.join(program));
        }
        replace(&new, &package.folder, &files)
    });
    let _ = fs::remove_dir_all(&new);
    result
}

fn beside(path: &Path) -> PathBuf {
    let mut name = path.as_os_str().to_owned();
    name.push(OLD);
    name.into()
}

/// All the files, or none: after an error, those already replaced come back.
fn replace(from: &Path, to: &Path, files: &[PathBuf]) -> Result<(), String> {
    let mut done: Vec<(PathBuf, bool)> = Vec::new();
    let mut error = None;
    for file in files {
        let (source, target) = (from.join(file), to.join(file));
        if let Some(parent) = target.parent() {
            let _ = fs::create_dir_all(parent);
        }
        let _ = fs::remove_file(beside(&target));
        let existed = target.exists();
        let result = if existed { fs::rename(&target, beside(&target)) } else { Ok(()) };
        if let Err(e) = result.and_then(|()| {
            done.push((target.clone(), existed));
            fs::rename(&source, &target)
        }) {
            error = Some(format!("{}: {e}", target.display()));
            break;
        }
    }
    for (target, existed) in done.iter().rev() {
        if error.is_none() {
            let _ = fs::remove_file(beside(target));
        } else {
            let _ = fs::remove_file(target);
            if *existed {
                let _ = fs::rename(beside(target), target);
            }
        }
    }
    error.map_or(Ok(()), Err)
}

/// What a previous update could not delete, because it was still running.
pub fn clean(folder: &Path) {
    for entry in fs::read_dir(folder).into_iter().flatten().flatten() {
        let name = entry.file_name();
        let name = name.to_string_lossy();
        if name.ends_with(OLD) || name == "bootstrapper_old" || name == "bootstrapper_old.exe" {
            let _ = fs::remove_file(entry.path());
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn folder(name: &str) -> PathBuf {
        let path = std::env::temp_dir().join(format!("cero-update-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&path);
        fs::create_dir_all(path.join("new")).unwrap();
        path
    }

    #[test]
    fn replaces_everything() {
        let dir = folder("all");
        fs::write(dir.join("a"), "old").unwrap();
        fs::write(dir.join("new/a"), "new").unwrap();
        fs::write(dir.join("new/b"), "new").unwrap();
        replace(&dir.join("new"), &dir, &["a".into(), "b".into()]).unwrap();
        assert_eq!(fs::read_to_string(dir.join("a")).unwrap(), "new");
        assert_eq!(fs::read_to_string(dir.join("b")).unwrap(), "new");
        assert!(!beside(&dir.join("a")).exists());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn or_nothing() {
        let dir = folder("none");
        fs::write(dir.join("a"), "old").unwrap();
        fs::write(dir.join("new/a"), "new").unwrap();
        fs::write(dir.join("new/b"), "new").unwrap();
        // "missing" cannot be moved.
        assert!(replace(&dir.join("new"), &dir, &["a".into(), "b".into(), "missing".into()]).is_err());
        assert_eq!(fs::read_to_string(dir.join("a")).unwrap(), "old");
        assert!(!dir.join("b").exists());
        fs::remove_dir_all(dir).unwrap();
    }
}
