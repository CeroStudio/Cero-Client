//! Functions called from C and C++. Described in include/husk.h.
//!
//! A panic never crosses the border: it is caught and logged.

use crate::image::decode;
use crate::ui::Ui;
use crate::window::{Host, Message, Settings};
use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Arc, Mutex, MutexGuard};
use winit::event_loop::{EventLoop, EventLoopProxy};

/// Changes when a function of this file changes: the application refuses another version.
const ABI: u32 = 2;

type Give = unsafe extern "C" fn(*mut c_void, *const u8, usize);

#[repr(C)]
#[derive(Clone, Copy)]
pub struct HuskHost {
    user: *mut c_void,
    /// Gives the content of a file of the application.
    read: unsafe extern "C" fn(*mut c_void, *const c_char, Give, *mut c_void) -> c_int,
    event: unsafe extern "C" fn(*mut c_void, *const c_char, *const c_char, *const c_char),
    log: unsafe extern "C" fn(*mut c_void, *const c_char),
}

// The application promises that its functions can be called from any thread.
unsafe impl Send for HuskHost {}
unsafe impl Sync for HuskHost {}

pub struct Shared {
    ui: Mutex<Lock>,
    host: HuskHost,
}

/// The interface holds shared pointers that never leave it: with the lock, one thread at a time uses them.
struct Lock(Ui);
unsafe impl Send for Lock {}

pub struct Guard<'a>(MutexGuard<'a, Lock>);

impl std::ops::Deref for Guard<'_> {
    type Target = Ui;
    fn deref(&self) -> &Ui {
        &self.0 .0
    }
}

impl std::ops::DerefMut for Guard<'_> {
    fn deref_mut(&mut self) -> &mut Ui {
        &mut self.0 .0
    }
}

fn c_string(text: &str) -> CString {
    CString::new(text.replace('\0', "")).unwrap_or_default()
}

impl Shared {
    pub fn ui(&self) -> Guard<'_> {
        Guard(self.ui.lock().unwrap_or_else(|poisoned| poisoned.into_inner()))
    }

    pub fn emit(&self, kind: &str, id: &str, value: &str) {
        let (kind, id, value) = (c_string(kind), c_string(id), c_string(value));
        unsafe { (self.host.event)(self.host.user, kind.as_ptr(), id.as_ptr(), value.as_ptr()) }
    }

    pub fn log(&self, message: &str) {
        unsafe { (self.host.log)(self.host.user, c_string(message).as_ptr()) }
    }

    pub fn read(&self, path: &str) -> Option<Vec<u8>> {
        unsafe extern "C" fn give(target: *mut c_void, data: *const u8, size: usize) {
            if !data.is_null() {
                (*(target as *mut Vec<u8>)).extend_from_slice(std::slice::from_raw_parts(data, size));
            }
        }
        let mut content: Vec<u8> = Vec::new();
        let target = &mut content as *mut Vec<u8> as *mut c_void;
        let found = unsafe { (self.host.read)(self.host.user, c_string(path).as_ptr(), give, target) };
        (found != 0).then_some(content)
    }
}

pub struct Husk {
    shared: Arc<Shared>,
    proxy: EventLoopProxy<Message>,
    /// Width of a popup. None for the main window.
    popup: Option<f32>,
    /// Taken by husk_run, on the main thread.
    start: Mutex<Option<Start>>,
}

struct Start {
    events: EventLoop<Message>,
    settings: Settings,
}
unsafe impl Send for Start {}

unsafe fn text<'a>(pointer: *const c_char) -> &'a str {
    if pointer.is_null() {
        return "";
    }
    CStr::from_ptr(pointer).to_str().unwrap_or("")
}

/// Returns 1, or 0 with the error in the log.
unsafe fn run(husk: *const Husk, action: impl FnOnce(&Husk) -> Result<(), String>) -> c_int {
    let Some(husk) = husk.as_ref() else { return 0 };
    let error = match catch_unwind(AssertUnwindSafe(|| action(husk))) {
        Ok(Ok(())) => return 1,
        Ok(Err(error)) => error,
        Err(_) => "internal error".to_string(),
    };
    husk.shared.log(&error);
    0
}

/// Changes the interface, then draws it.
unsafe fn change(husk: *const Husk, action: impl FnOnce(&Shared, &mut Ui) -> Result<(), String>) -> c_int {
    run(husk, |husk| {
        action(&husk.shared, &mut husk.shared.ui())?;
        husk.proxy.send_event(Message::Wake).map_err(|e| e.to_string())
    })
}

unsafe fn send(husk: *const Husk, message: Message) {
    run(husk, |husk| husk.proxy.send_event(message).map_err(|e| e.to_string()));
}

#[no_mangle]
pub extern "C" fn husk_abi() -> u32 {
    ABI
}

#[no_mangle]
pub unsafe extern "C" fn husk_create(host: *const HuskHost, title: *const c_char, width: c_int, height: c_int) -> *mut Husk {
    let Some(host) = host.as_ref().copied() else { return std::ptr::null_mut() };
    let settings = Settings { title: text(title).into(), width: width as f64, height: height as f64 };
    let shared = Arc::new(Shared { ui: Mutex::new(Lock(Ui::new())), host });
    match catch_unwind(AssertUnwindSafe(|| EventLoop::<Message>::with_user_event().build())) {
        Ok(Ok(events)) => {
            let proxy = events.create_proxy();
            Box::into_raw(Box::new(Husk { shared, proxy, popup: None, start: Mutex::new(Some(Start { events, settings })) }))
        }
        Ok(Err(error)) => {
            shared.log(&error.to_string());
            std::ptr::null_mut()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

/// A small window above all the others, in the corner of the screen. The main window runs its events.
#[no_mangle]
pub unsafe extern "C" fn husk_popup(husk: *const Husk, host: *const HuskHost, width: c_int) -> *mut Husk {
    let (Some(husk), Some(host)) = (husk.as_ref(), host.as_ref().copied()) else { return std::ptr::null_mut() };
    let ui = catch_unwind(AssertUnwindSafe(Ui::new));
    let Ok(ui) = ui else { return std::ptr::null_mut() };
    let shared = Arc::new(Shared { ui: Mutex::new(Lock(ui)), host });
    Box::into_raw(Box::new(Husk { shared, proxy: husk.proxy.clone(), popup: Some(width.max(1) as f32), start: Mutex::new(None) }))
}

/// Every thread that uses it must be finished.
#[no_mangle]
pub unsafe extern "C" fn husk_destroy(husk: *mut Husk) {
    if !husk.is_null() {
        let _ = catch_unwind(AssertUnwindSafe(|| drop(Box::from_raw(husk))));
    }
}

#[no_mangle]
pub unsafe extern "C" fn husk_run(husk: *const Husk) -> c_int {
    run(husk, |husk| {
        let start = husk.start.lock().unwrap_or_else(|p| p.into_inner()).take().ok_or("already running")?;
        Host::new(husk.shared.clone(), husk.proxy.clone(), start.settings).run(start.events)
    })
}

#[no_mangle]
pub unsafe extern "C" fn husk_quit(husk: *const Husk) {
    send(husk, Message::Quit);
}

#[no_mangle]
pub unsafe extern "C" fn husk_show(husk: *const Husk) {
    match husk.as_ref().and_then(|husk| Some((husk, husk.popup?))) {
        Some((popup, width)) => send(husk, Message::ShowPopup(popup.shared.clone(), width)),
        None => send(husk, Message::Show),
    }
}

#[no_mangle]
pub unsafe extern "C" fn husk_hide(husk: *const Husk) {
    match husk.as_ref().and_then(|husk| husk.popup) {
        Some(_) => send(husk, Message::HidePopup),
        None => send(husk, Message::Hide),
    }
}

#[no_mangle]
pub unsafe extern "C" fn husk_minimize(husk: *const Husk) {
    send(husk, Message::Minimize);
}

/// Calls the function on the thread of the interface.
#[no_mangle]
pub unsafe extern "C" fn husk_post(husk: *const Husk, call: unsafe extern "C" fn(*mut c_void), user: *mut c_void) {
    struct User(*mut c_void);
    unsafe impl Send for User {}
    let user = User(user);
    send(husk, Message::Call(Box::new(move || {
        let user = user;
        unsafe { call(user.0) }
    })));
}

#[no_mangle]
pub unsafe extern "C" fn husk_load_theme(husk: *const Husk, path: *const c_char) -> c_int {
    change(husk, |shared, ui| ui.load_theme(text(path), &|path| shared.read(path)))
}

#[no_mangle]
pub unsafe extern "C" fn husk_set_color(husk: *const Husk, name: *const c_char, value: *const c_char) -> c_int {
    change(husk, |_, ui| ui.set_color(text(name), text(value)))
}

#[no_mangle]
pub unsafe extern "C" fn husk_load(husk: *const Husk, path: *const c_char) -> c_int {
    change(husk, |shared, ui| ui.load(text(path), &|path| shared.read(path)))
}

#[no_mangle]
pub unsafe extern "C" fn husk_add(husk: *const Husk, parent: *const c_char, template: *const c_char, key: *const c_char) -> c_int {
    change(husk, |_, ui| ui.add(text(parent), text(template), text(key)))
}

#[no_mangle]
pub unsafe extern "C" fn husk_remove(husk: *const Husk, id: *const c_char) -> c_int {
    change(husk, |_, ui| ui.remove(text(id)))
}

#[no_mangle]
pub unsafe extern "C" fn husk_clear(husk: *const Husk, id: *const c_char) -> c_int {
    change(husk, |_, ui| ui.clear(text(id)))
}

#[no_mangle]
pub unsafe extern "C" fn husk_set(husk: *const Husk, id: *const c_char, name: *const c_char, value: *const c_char) -> c_int {
    change(husk, |shared, ui| {
        if text(name) == "name" {
            ui.load_icon(text(value), &|path| shared.read(path))?;
        }
        if text(name) == "src" && ui.is_model(text(id)) {
            ui.load_model(text(value), &|path| shared.read(path))?;
        }
        ui.set(text(id), text(name), text(value))
    })
}

#[no_mangle]
pub unsafe extern "C" fn husk_value(husk: *const Husk, id: *const c_char, give: Give, target: *mut c_void) -> c_int {
    run(husk, |husk| {
        let ui = husk.shared.ui();
        let value = ui.value(text(id))?;
        give(target, value.as_ptr(), value.len());
        Ok(())
    })
}

#[no_mangle]
pub unsafe extern "C" fn husk_set_picture(husk: *const Husk, name: *const c_char, data: *const u8, size: usize, max_side: u32) -> c_int {
    let data = if data.is_null() { &[] } else { std::slice::from_raw_parts(data, size) };
    run(husk, |husk| {
        // A big picture takes time: the interface does not wait for it.
        let pixels = if data.is_empty() { None } else { Some(decode(data, max_side)?) };
        husk.shared.ui().set_picture(text(name), pixels);
        husk.proxy.send_event(Message::Wake).map_err(|e| e.to_string())
    })
}

#[no_mangle]
pub unsafe extern "C" fn husk_set_model(husk: *const Husk, name: *const c_char, data: *const u8, size: usize) -> c_int {
    let data = if data.is_null() { &[] } else { std::slice::from_raw_parts(data, size) };
    run(husk, |husk| {
        let pieces = if data.is_empty() { None } else { Some(crate::model::read(data).map_err(|e| format!("{}: {e}", text(name)))?) };
        husk.shared.ui().set_model(text(name), pieces);
        husk.proxy.send_event(Message::Wake).map_err(|e| e.to_string())
    })
}

/// Puts the text in the clipboard.
#[no_mangle]
pub unsafe extern "C" fn husk_copy(husk: *const Husk, content: *const c_char) {
    send(husk, Message::Copy(text(content).into()));
}

#[no_mangle]
pub unsafe extern "C" fn husk_add_language(husk: *const Husk, code: *const c_char, path: *const c_char) -> c_int {
    change(husk, |shared, ui| {
        let content = shared.read(text(path)).ok_or_else(|| format!("{}: missing file", text(path)))?;
        ui.languages.add(text(code), &String::from_utf8_lossy(&content))
    })
}

/// An empty code follows the system.
#[no_mangle]
pub unsafe extern "C" fn husk_set_language(husk: *const Husk, code: *const c_char) -> c_int {
    change(husk, |_, ui| {
        let system = sys_locale::get_locale().unwrap_or_default();
        ui.set_language(if text(code).is_empty() { &system } else { text(code) });
        Ok(())
    })
}

#[no_mangle]
pub unsafe extern "C" fn husk_language(husk: *const Husk, give: Give, target: *mut c_void) -> c_int {
    run(husk, |husk| {
        let ui = husk.shared.ui();
        let code = ui.languages.current();
        give(target, code.as_ptr(), code.len());
        Ok(())
    })
}

/// One call per language: its code, a line break, then its name.
#[no_mangle]
pub unsafe extern "C" fn husk_languages(husk: *const Husk, give: Give, target: *mut c_void) -> c_int {
    run(husk, |husk| {
        let all: Vec<String> = husk.shared.ui().languages.list().map(|(code, name)| format!("{code}\n{name}")).collect();
        for language in all {
            give(target, language.as_ptr(), language.len());
        }
        Ok(())
    })
}

#[no_mangle]
pub unsafe extern "C" fn husk_translate(husk: *const Husk, key: *const c_char, give: Give, target: *mut c_void) -> c_int {
    run(husk, |husk| {
        let ui = husk.shared.ui();
        let translated = ui.languages.get(text(key));
        give(target, translated.as_ptr(), translated.len());
        Ok(())
    })
}

/// Gives a picture again as a PNG whose longest side is at most `max`: for programs that read fewer formats.
#[no_mangle]
pub unsafe extern "C" fn husk_shrink(data: *const u8, size: usize, max: c_int, give: Give, target: *mut c_void) -> c_int {
    if data.is_null() {
        return 0;
    }
    let data = std::slice::from_raw_parts(data, size);
    let made = catch_unwind(|| crate::image::decode(data, max.max(1) as u32)?.encode_png().map_err(|e| e.to_string()));
    let Ok(Ok(png)) = made else { return 0 };
    give(target, png.as_ptr(), png.len());
    1
}

/// Like a click of the mouse: for the tests.
#[no_mangle]
pub unsafe extern "C" fn husk_click(husk: *const Husk, id: *const c_char) -> c_int {
    change(husk, |_, ui| ui.click(text(id)))
}

/// Draws the interface in a PNG file, without window: for the tests.
#[no_mangle]
pub unsafe extern "C" fn husk_snapshot(husk: *const Husk, path: *const c_char, width: c_int, height: c_int, scale: f32) -> c_int {
    run(husk, |husk| {
        let mut ui = husk.shared.ui();
        ui.resize(width.clamp(1, 8192) as u32, height.clamp(1, 8192) as u32, scale.clamp(0.5, 4.0));
        let (frame, _) = ui.frame().ok_or("nothing to draw")?;
        let saved = frame.save_png(text(path)).map_err(|e| e.to_string());
        let messages = std::mem::take(&mut ui.stage.messages);
        drop(ui);
        messages.iter().for_each(|message| husk.shared.log(message));
        saved
    })
}
