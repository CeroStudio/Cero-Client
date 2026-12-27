use crate::update::Failure;
use sha2::{Digest, Sha256};
use std::fs;
use std::io::{Read, Write};
use std::path::Path;
use std::time::{Duration, Instant};

pub fn agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(10))
        // Between two pieces, not for the whole file: a slow connection must be able to finish.
        .timeout_read(Duration::from_secs(20))
        .user_agent(concat!("CeroClient-Bootstrapper/", env!("CARGO_PKG_VERSION")))
        .build()
}

pub fn get_text(agent: &ureq::Agent, url: &str) -> Result<String, String> {
    let resp = agent
        .get(url)
        .call()
        .map_err(|e| format!("GET {url}: {e}"))?;
    Ok(resp
        .into_string()
        .map_err(|e| format!("text: {e}"))?
        .trim()
        .to_string())
}

/// In bytes, or 0 if the server does not say it.
pub fn size(agent: &ureq::Agent, url: &str) -> u64 {
    let answer = agent.head(url).call().ok();
    answer.and_then(|r| r.header("content-length")?.parse().ok()).unwrap_or(0)
}

/// `progress` receives the bytes already here, and returns false to stop.
pub fn download(agent: &ureq::Agent, url: &str, dest: &Path, mut progress: impl FnMut(u64) -> bool) -> Result<(), Failure> {
    let answer = agent.get(url).call().map_err(|e| Failure::Network(e.to_string()))?;
    let written = |e: std::io::Error| Failure::Files(format!("{}: {e}", dest.display()));
    let mut file = fs::File::create(dest).map_err(written)?;
    let mut reader = answer.into_reader();
    let mut buffer = [0u8; 64 * 1024];
    let mut done = 0;
    let mut last = Instant::now();
    loop {
        let count = reader.read(&mut buffer).map_err(|e| Failure::Network(e.to_string()))?;
        if count > 0 {
            file.write_all(&buffer[..count]).map_err(written)?;
            done += count as u64;
        }
        if count == 0 || last.elapsed() >= Duration::from_millis(50) {
            last = Instant::now();
            if !progress(done) {
                return Err(Failure::Closed);
            }
        }
        if count == 0 {
            return file.sync_all().map_err(written);
        }
    }
}

pub fn sha256_file(path: &Path) -> Option<String> {
    let mut file = fs::File::open(path).ok()?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 8192];
    loop {
        let n = file.read(&mut buf).ok()?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Some(format!("{:x}", hasher.finalize()))
}

pub fn lookup_checksum(checksums_txt: &str, filename: &str) -> Option<String> {
    checksums_txt.lines().find_map(|line| {
        let mut parts = line.split_whitespace();
        let hash = parts.next()?;
        let name = parts.next()?.trim_start_matches('*');
        if name == filename {
            Some(hash.to_lowercase())
        } else {
            None
        }
    })
}
