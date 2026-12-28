//! Window of the update, drawn by Husk like the launcher. It only opens when there is something to say.

use crate::husk::{self, *};
use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{channel, Receiver, Sender};
use std::sync::{Arc, Mutex, OnceLock};

const WIDTH: c_int = 420;
const HEIGHT: c_int = 320;
const DETAIL: usize = 150;

macro_rules! shared {
    ($path:literal) => {
        ($path, include_bytes!(concat!("../../assets/", $path)))
    };
}

macro_rules! languages {
    ($($code:literal),*) => {
        const LANGUAGES: &[&str] = &[$($code),*];
        const TRANSLATIONS: &[(&str, &[u8])] = &[$((concat!("lang/", $code, ".json"), include_bytes!(concat!("../assets/lang/", $code, ".json")))),*];
    };
}

languages!(
    "cs-cz", "de-de", "en-us", "es-es", "fr-fr", "hu-hu", "id-id", "it-it", "ja-jp", "ko-kr", "nl-nl",
    "pl-pl", "pt-br", "ro-ro", "ru-ru", "sv-se", "tr-tr", "uk-ua", "vi-vn", "zh-cn"
);
const FILES: &[(&str, &[u8])] = &[
    shared!("ui/theme.xml"),
    shared!("ui/fonts/PlusJakartaSans-SemiBold.ttf"),
    shared!("ui/fonts/PlusJakartaSans-ExtraBold.ttf"),
    shared!("ui/icons/minus.svg"),
    shared!("ui/icons/close.svg"),
    ("window.xml", include_bytes!("../assets/window.xml")),
];
const PICTURES: [(&str, &[u8]); 3] = [
    ("logo-tint", include_bytes!("../../assets/ui/img/logo-tint-mask.png")),
    ("logo-shade", include_bytes!("../../assets/ui/img/logo-shade.png")),
    ("logo-highlight", include_bytes!("../../assets/ui/img/logo-highlight.png")),
];

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Choice {
    Retry,
    Skip,
    Without,
    Install,
    Quit,
}

/// What the main thread, the only one allowed to have a window, is asked to do.
pub enum Order {
    Show,
    Finish(i32),
}

#[derive(Clone, Copy)]
struct Handle(*mut Husk);
// The functions of Husk can be called from any thread, and the window is never destroyed.
unsafe impl Send for Handle {}
unsafe impl Sync for Handle {}

#[derive(Default)]
struct State {
    step: String,
    done: u64,
    total: u64,
    problem: Option<Problem>,
}

#[derive(Clone)]
pub struct Problem {
    pub title: &'static str,
    pub text: &'static str,
    pub detail: String,
    pub choices: Vec<Choice>,
}

/// Shared by the thread that works and the one of the window.
pub struct View {
    husk: OnceLock<Option<Handle>>,
    state: Mutex<State>,
    orders: Mutex<Sender<Order>>,
    choose: Sender<Choice>,
    choices: Mutex<Receiver<Choice>>,
    closed: AtomicBool,
    finished: AtomicBool,
}

impl View {
    pub fn new(orders: Sender<Order>) -> Arc<View> {
        let (choose, choices) = channel();
        Arc::new(View {
            husk: OnceLock::new(),
            state: Mutex::new(State { step: "step.check".into(), ..State::default() }),
            orders: Mutex::new(orders),
            choose,
            choices: Mutex::new(choices),
            closed: AtomicBool::new(false),
            finished: AtomicBool::new(false),
        })
    }

    fn order(&self, order: Order) {
        let _ = self.orders.lock().unwrap().send(order);
    }

    pub fn show(&self) {
        self.order(Order::Show);
    }

    /// The player closed the window: nothing more is started.
    pub fn is_closed(&self) -> bool {
        self.closed.load(Ordering::Relaxed)
    }

    pub fn step(&self, key: &str) {
        let mut state = self.state.lock().unwrap();
        state.step = key.into();
        state.done = 0;
        state.total = 0;
        state.problem = None;
        self.draw(&state);
    }

    pub fn progress(&self, done: u64, total: u64) {
        let mut state = self.state.lock().unwrap();
        state.done = done;
        state.total = total;
        self.draw_progress(&state);
    }

    /// Waits for the answer. None without window.
    pub fn ask(&self, problem: Problem) -> Option<Choice> {
        {
            let mut state = self.state.lock().unwrap();
            state.problem = Some(problem);
            self.draw(&state);
        }
        self.show();
        (*self.husk.wait())?;
        self.choices.lock().unwrap().recv().ok()
    }

    pub fn finish(&self, code: i32) {
        self.finished.store(true, Ordering::SeqCst);
        self.order(Order::Finish(code));
        if let Some(Some(husk)) = self.husk.get() {
            unsafe { husk_quit(husk.0) };
        }
    }

    fn set(&self, id: &str, name: &str, value: &str) {
        if let Some(Some(husk)) = self.husk.get() {
            let (id, name, value) = (c_string(id), c_string(name), c_string(value));
            unsafe { husk_set(husk.0, id.as_ptr(), name.as_ptr(), value.as_ptr()) };
        }
    }

    fn hide(&self, id: &str, hidden: bool) {
        self.set(id, "hidden", if hidden { "true" } else { "false" });
    }

    fn draw(&self, state: &State) {
        self.hide("work", state.problem.is_some());
        self.hide("problem", state.problem.is_none());
        self.hide("actions", state.problem.is_none());
        self.set("step", "tr", &state.step);
        self.draw_progress(state);
        if let Some(problem) = &state.problem {
            self.set("problem-title", "tr", problem.title);
            self.set("problem-text", "tr", problem.text);
            // Three lines at most: the log has the rest.
            let mut detail: String = problem.detail.chars().take(DETAIL).collect();
            if detail.len() < problem.detail.len() {
                detail.push('…');
            }
            self.set("problem-detail", "text", &detail);
            self.hide("problem-detail", problem.detail.is_empty());
            for (id, choice) in BUTTONS {
                self.hide(id, !problem.choices.contains(&choice));
            }
        }
    }

    fn draw_progress(&self, state: &State) {
        let known = state.total > 0;
        let part = if known { (state.done as f64 / state.total as f64).min(1.0) } else { 0.0 };
        self.set("bar", "value", &format!("{part:.4}"));
        self.set("percent", "text", &if known { format!("{:.0} %", part * 100.0) } else { String::new() });
        let decimal = self.translate("decimal");
        let megabytes = |bytes: u64| format!("{:.1}", bytes as f64 / 1_048_576.0).replace('.', &decimal);
        let size = if known { self.translate("size") } else { String::new() };
        self.set("size", "text", &size.replace("{done}", &megabytes(state.done)).replace("{total}", &megabytes(state.total)));
    }

    fn translate(&self, key: &str) -> String {
        let mut text: Vec<u8> = Vec::new();
        if let Some(Some(husk)) = self.husk.get() {
            unsafe { husk_translate(husk.0, c_string(key).as_ptr(), take, &mut text as *mut Vec<u8> as *mut c_void) };
        }
        String::from_utf8_lossy(&text).into_owned()
    }

    /// On the main thread, until the end of the update.
    pub fn run(self: &Arc<View>, folder: &Path) {
        let opened = unsafe { open(Arc::as_ptr(self) as *mut c_void, folder) };
        let _ = self.husk.set(opened);
        let Some(husk) = opened else { return };
        self.draw(&self.state.lock().unwrap());
        // finish() may have come before the window.
        if !self.finished.load(Ordering::SeqCst) {
            unsafe { husk_run(husk.0) };
        }
        if !self.finished.load(Ordering::SeqCst) {
            // The window broke: nobody can answer any more.
            let _ = self.choose.send(Choice::Skip);
        }
    }

    fn event(&self, kind: &str, id: &str) {
        let Some(Some(husk)) = self.husk.get() else { return };
        if kind == "click" && id == "minimize" {
            unsafe { husk_minimize(husk.0) };
        } else if kind == "close" || kind == "click" && (id == "close" || id == "quit") {
            // A file being written is finished first.
            self.closed.store(true, Ordering::Relaxed);
            unsafe { husk_hide(husk.0) };
            let _ = self.choose.send(Choice::Quit);
        } else if kind == "click" {
            let waiting = self.state.lock().unwrap().problem.is_some();
            if let Some((_, choice)) = BUTTONS.iter().find(|(button, _)| waiting && *button == id) {
                let _ = self.choose.send(*choice);
            }
        }
    }
}

const BUTTONS: [(&str, Choice); 5] =
    [("retry", Choice::Retry), ("skip", Choice::Skip), ("without", Choice::Without), ("install", Choice::Install), ("quit", Choice::Quit)];

fn c_string(text: &str) -> CString {
    CString::new(text.replace('\0', "")).unwrap_or_default()
}

unsafe fn text<'a>(pointer: *const c_char) -> &'a str {
    CStr::from_ptr(pointer).to_str().unwrap_or("")
}

unsafe extern "C" fn take(target: *mut c_void, data: *const u8, size: usize) {
    (*(target as *mut Vec<u8>)).extend_from_slice(std::slice::from_raw_parts(data, size));
}

unsafe extern "C" fn read(_: *mut c_void, path: *const c_char, give: Give, target: *mut c_void) -> c_int {
    let Some((_, content)) = FILES.iter().chain(TRANSLATIONS).find(|(name, _)| *name == text(path)) else { return 0 };
    give(target, content.as_ptr(), content.len());
    1
}

unsafe extern "C" fn event(user: *mut c_void, kind: *const c_char, id: *const c_char, _: *const c_char) {
    (*(user as *const View)).event(text(kind), text(id));
}

unsafe extern "C" fn log(_: *mut c_void, message: *const c_char) {
    eprintln!("  [husk] {}", text(message));
}

unsafe fn open(view: *mut c_void, folder: &Path) -> Option<Handle> {
    if let Err(e) = husk::load() {
        eprintln!("  [husk] {e}");
        return None;
    }
    let host = HuskHost { user: view, read, event, log };
    let husk = husk_create(&host, c_string("CeroClient").as_ptr(), WIDTH, HEIGHT);
    if husk.is_null() {
        return None;
    }
    for code in LANGUAGES {
        husk_add_language(husk, c_string(code).as_ptr(), c_string(&format!("lang/{code}.json")).as_ptr());
    }
    // The choices of the player in the launcher, if it is already installed.
    let settings = std::fs::read_to_string(folder.join("settings.json")).unwrap_or_default();
    let settings: serde_json::Value = serde_json::from_str(&settings).unwrap_or_default();
    husk_set_language(husk, c_string(settings["lang"].as_str().unwrap_or("")).as_ptr());
    if husk_load_theme(husk, c_string("ui/theme.xml").as_ptr()) == 0 || husk_load(husk, c_string("window.xml").as_ptr()) == 0 {
        return None;
    }
    if let Some(accent) = settings["accentColor"].as_str() {
        husk_set_color(husk, c_string("accent").as_ptr(), c_string(accent).as_ptr());
    }
    for (name, png) in PICTURES {
        husk_set_picture(husk, c_string(name).as_ptr(), png.as_ptr(), png.len(), 0);
    }
    Some(Handle(husk))
}
