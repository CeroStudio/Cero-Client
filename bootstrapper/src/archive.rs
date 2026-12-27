use std::fs;
use std::path::{Component, Path, PathBuf};

/// Extracts in an empty folder. Returns the files, relative to it.
pub fn extract_zip(zip_path: &Path, dest: &Path) -> Result<Vec<PathBuf>, String> {
    let _ = fs::remove_dir_all(dest);
    fs::create_dir_all(dest).map_err(|e| format!("{}: {e}", dest.display()))?;
    let file = fs::File::open(zip_path).map_err(|e| format!("{}: {e}", zip_path.display()))?;
    let mut archive = zip::ZipArchive::new(file).map_err(|e| format!("zip: {e}"))?;
    let mut files = Vec::new();

    for i in 0..archive.len() {
        let mut entry = archive.by_index(i).map_err(|e| format!("zip: {e}"))?;
        // Reject entries that would be written outside of `dest` (zip slip).
        let name = entry.enclosed_name().ok_or("zip: dangerous path")?;
        // Without the "./" of the zips made with "zip -r . ".
        let name: PathBuf = name.components().filter(|c| matches!(c, Component::Normal(_))).collect();
        let path = dest.join(&name);
        if entry.is_dir() {
            fs::create_dir_all(&path).map_err(|e| format!("{}: {e}", path.display()))?;
            continue;
        }
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent).map_err(|e| format!("{}: {e}", parent.display()))?;
        }
        let mut out = fs::File::create(&path).map_err(|e| format!("{}: {e}", path.display()))?;
        std::io::copy(&mut entry, &mut out).map_err(|e| format!("{}: {e}", path.display()))?;
        files.push(name);
    }
    Ok(files)
}
