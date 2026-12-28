#![cfg_attr(all(not(debug_assertions), target_os = "windows"), windows_subsystem = "windows")]

mod archive;
mod deps;
mod http;
mod husk;
mod log;
mod platform;
mod update;
mod window;

use log::Log;
use std::path::Path;
use std::process::Command;
use std::sync::mpsc::{channel, RecvTimeoutError};
use std::sync::Arc;
use std::time::Duration;
use update::Failure;
use window::{Choice, Order, Problem, View};

/// The window does not appear for a search that is quick.
const PATIENCE: Duration = Duration::from_millis(1500);

fn main() {
    let bin = platform::bin_dir();
    let (send, orders) = channel();
    let view = View::new(send);

    let worker = (view.clone(), bin.clone());
    std::thread::spawn(move || {
        let (view, bin) = worker;
        let work = std::panic::AssertUnwindSafe(|| work(&view, &bin, &Log::new()));
        view.finish(std::panic::catch_unwind(work).unwrap_or(1));
    });

    // The systems only accept a window on the main thread.
    let mut shown = false;
    let code = loop {
        let order = if shown { orders.recv().map_err(|_| RecvTimeoutError::Disconnected) } else { orders.recv_timeout(PATIENCE) };
        match order {
            Ok(Order::Finish(code)) => break code,
            Err(RecvTimeoutError::Disconnected) => break 1,
            Ok(Order::Show) | Err(RecvTimeoutError::Timeout) if !shown => {
                shown = true;
                view.run(&bin);
            }
            _ => {}
        }
    };
    std::process::exit(code);
}

/// Returns the code of the program.
fn work(view: &Arc<View>, bin: &Path, log: &Log) -> i32 {
    log.banner();
    update::clean(bin);

    log.section("Update");
    let agent = http::agent();
    while let Err(failure) = update::run(&agent, bin, view, log) {
        let installed = update::is_installed(bin);
        let (text, detail) = match failure {
            Failure::Closed => return 0,
            // Without Internet, the game can still be played alone.
            Failure::Network(detail) if installed => {
                log.warn(&format!("{detail} (going on)"));
                break;
            }
            Failure::Network(detail) => ("problem.network", detail),
            Failure::Damaged(detail) => ("problem.damaged", detail),
            Failure::Files(detail) => ("problem.files", detail),
        };
        log.err(&detail);
        let title = if installed { "title.update" } else { "title.first" };
        let other = if installed { Choice::Skip } else { Choice::Quit };
        match view.ask(Problem { title, text, detail, choices: vec![other, Choice::Retry] }) {
            Some(Choice::Retry) => {}
            Some(Choice::Skip) => break,
            None if installed => break,
            Some(_) => return 0,
            None => return 1,
        }
    }

    let launcher = bin.join(platform::LAUNCHER_NAME);
    log.section("Dependencies");
    while let Some(missing) = deps::check(&launcher) {
        let list = missing.libraries.join(", ");
        log.err(&list);
        if let Some(command) = &missing.command {
            log.info(&command.join(" "));
        }
        // pkexec asks for the password in a window.
        let command = missing.command.filter(|_| platform::has("pkexec"));
        let (text, action) = match command {
            Some(_) => ("problem.libraries", Choice::Install),
            None => ("problem.libraries-manual", Choice::Retry),
        };
        match view.ask(Problem { title: "title.libraries", text, detail: list, choices: vec![Choice::Quit, action] }) {
            Some(Choice::Install) => {
                view.step("step.install");
                let command = command.unwrap_or_default();
                if let Err(e) = Command::new("pkexec").args(command).status() {
                    log.err(&e.to_string());
                }
            }
            Some(Choice::Retry) => {}
            Some(_) => return 0,
            None => return 2,
        }
    }

    // Asked once, and only if it can be installed from here: the launcher works without it.
    let refused = bin.join("no-file-picker");
    if !refused.exists() && platform::has("pkexec") {
        if let Some(deps::Missing { libraries, command: Some(command) }) = deps::check_picker() {
            let detail = libraries.join(", ");
            log.warn(&detail);
            log.info(&command.join(" "));
            let problem = Problem { title: "title.libraries", text: "problem.picker", detail, choices: vec![Choice::Without, Choice::Install] };
            match view.ask(problem) {
                Some(Choice::Install) => {
                    view.step("step.install");
                    if let Err(e) = Command::new("pkexec").args(command).status() {
                        log.err(&e.to_string());
                    }
                }
                Some(Choice::Without) => {
                    let _ = std::fs::write(&refused, "");
                }
                Some(_) => return 0,
                None => {}
            }
        }
    }

    if view.is_closed() {
        return 0;
    }
    log.section("Launch");
    view.step("step.start");
    while let Err(detail) = platform::spawn_detached(&launcher, bin) {
        log.err(&detail);
        let problem = Problem { title: "title.update", text: "problem.start", detail, choices: vec![Choice::Quit, Choice::Retry] };
        if view.ask(problem) != Some(Choice::Retry) {
            return 1;
        }
    }
    log.done("Launcher started!");
    0
}
