//! Window of the system, for all the platforms.

use crate::clipboard::Clipboard;
use crate::ffi::Shared;
use crate::output::{Output, SYSTEM_CORNERS};
use crate::paint::Area;
use crate::popup::{self, Popup};
use crate::ui::Key;
use std::collections::VecDeque;
use std::num::NonZeroU32;
use std::rc::Rc;
use std::sync::Arc;
use std::time::{Duration, Instant};
use winit::application::ApplicationHandler;
use winit::dpi::LogicalSize;
use winit::event::{ElementState, Ime, MouseButton, MouseScrollDelta, StartCause, WindowEvent};
use winit::event_loop::{ActiveEventLoop, ControlFlow, EventLoop, EventLoopProxy};
use winit::keyboard::{Key as Pressed, ModifiersState, NamedKey};
use winit::window::{CursorIcon, Icon, Window, WindowId};

const KEPT_DAMAGES: usize = 4;
const PIXELS_PER_NOTCH: f64 = 60.0;

pub enum Message {
    Wake,
    Show,
    Hide,
    Minimize,
    Quit,
    /// With its width.
    ShowPopup(Arc<Shared>, f32),
    HidePopup,
    /// The number of the popup, and what happens to it.
    Popup(u32, popup::Event),
    Copy(String),
    Call(Box<dyn FnOnce() + Send>),
}

pub struct Settings {
    pub title: String,
    pub width: f64,
    pub height: f64,
}

struct Screen {
    /// Before the window: it is closed first.
    output: Output,
    window: Rc<Window>,
}

pub struct Host {
    pub shared: Arc<Shared>,
    pub settings: Settings,
    pub icon: Option<Icon>,
    screen: Option<Screen>,
    proxy: EventLoopProxy<Message>,
    popup: Option<Popup>,
    popups: u32,
    /// Given by Wayland after a click on the popup.
    token: Option<String>,
    last_tick: Instant,
    focused: bool,
    covered: bool,
    hidden: bool,
    mouse: (f64, f64),
    writing: bool,
    modifiers: ModifiersState,
    clipboard: Option<Clipboard>,
    /// Last areas painted, the newest first.
    damages: VecDeque<Area>,
}

impl Host {
    pub fn new(shared: Arc<Shared>, proxy: EventLoopProxy<Message>, settings: Settings) -> Host {
        Host {
            shared,
            settings,
            icon: None,
            screen: None,
            proxy,
            popup: None,
            popups: 0,
            token: None,
            last_tick: Instant::now(),
            focused: true,
            covered: false,
            hidden: false,
            mouse: (0.0, 0.0),
            writing: false,
            modifiers: ModifiersState::empty(),
            clipboard: None,
            damages: VecDeque::new(),
        }
    }

    pub fn run(mut self, events: EventLoop<Message>) -> Result<(), String> {
        events.run_app(&mut self).map_err(|e| e.to_string())
    }

    fn open(&mut self, events: &ActiveEventLoop) -> Result<(), String> {
        let size = LogicalSize::new(self.settings.width, self.settings.height);
        let mut attributes = Window::default_attributes()
            .with_title(&self.settings.title)
            .with_inner_size(size)
            .with_resizable(false)
            .with_window_icon(self.icon.clone())
            .with_decorations(false)
            .with_transparent(!cfg!(windows));
        if let Some(monitor) = events.primary_monitor() {
            let (screen, wanted) = (monitor.size(), size.to_physical::<u32>(monitor.scale_factor()));
            let middle = |all: u32, used: u32| (all.saturating_sub(used) / 2) as i32;
            let position = monitor.position();
            attributes = attributes.with_position(winit::dpi::PhysicalPosition::new(
                position.x + middle(screen.width, wanted.width),
                position.y + middle(screen.height, wanted.height),
            ));
        }
        #[cfg(windows)]
        {
            use winit::platform::windows::{CornerPreference, WindowAttributesExtWindows};
            attributes = attributes.with_corner_preference(CornerPreference::Round).with_undecorated_shadow(true);
        }
        #[cfg(all(unix, not(target_vendor = "apple")))]
        if let Some(token) = self.token.take() {
            use winit::platform::startup_notify::WindowAttributesExtStartupNotify;
            attributes = attributes.with_activation_token(winit::window::ActivationToken::from_raw(token));
        }
        let window = Rc::new(events.create_window(attributes).map_err(|e| e.to_string())?);
        let output = Output::new(&window)?;
        self.screen = Some(Screen { output, window });
        self.resized();
        Ok(())
    }

    fn resized(&mut self) {
        self.damages.clear();
        let Some(screen) = &self.screen else { return };
        let size = screen.window.inner_size();
        let whole_screen = screen.window.is_maximized() || screen.window.fullscreen().is_some();
        let mut ui = self.shared.ui();
        ui.cut_corners = !SYSTEM_CORNERS && !whole_screen;
        #[cfg(target_os = "macos")]
        crate::output::round_corners(&screen.window, if whole_screen { 0.0 } else { ui.window_radius()[0] });
        ui.resize(size.width, size.height, screen.window.scale_factor() as f32);
        screen.window.request_redraw();
    }

    fn draw(&mut self) -> Result<(), String> {
        let Some(screen) = &mut self.screen else { return Ok(()) };
        let mut ui = self.shared.ui();
        let Some((frame, area)) = ui.frame() else { return Ok(()) };
        let (Some(width), Some(height)) = (NonZeroU32::new(frame.width()), NonZeroU32::new(frame.height())) else { return Ok(()) };
        let whole = Area { x0: 0, y0: 0, x1: frame.width() as i32, y1: frame.height() as i32 };
        self.damages.push_front(area);
        self.damages.truncate(KEPT_DAMAGES);
        let damages = &self.damages;
        screen.window.pre_present_notify();
        screen.output.present(width, height, area, |buffer, age| {
            // The buffers of the window are used in turn: this one also misses the previous changes.
            let stale = if (1..=damages.len()).contains(&age) {
                damages.iter().take(age).fold(area, |all, damage| all.union(*damage)).intersect(whole)
            } else {
                whole
            };
            let width = frame.width() as usize;
            for y in stale.y0 as usize..stale.y1 as usize {
                let line = y * width + stale.x0 as usize..y * width + stale.x1 as usize;
                let source = &frame.data()[line.start * 4..line.end * 4];
                for (target, pixel) in buffer[line].iter_mut().zip(source.chunks_exact(4)) {
                    let alpha = if SYSTEM_CORNERS { 0 } else { pixel[3] };
                    *target = u32::from_be_bytes([alpha, pixel[0], pixel[1], pixel[2]]);
                }
            }
        })
    }

    /// Gives the events to the application, without holding the lock: it calls Husk back.
    fn dispatch(&mut self) {
        for shared in std::iter::once(&self.shared).chain(self.popup.as_ref().map(|popup| &popup.shared)) {
            let (events, messages) = {
                let mut ui = shared.ui();
                (std::mem::take(&mut ui.events), std::mem::take(&mut ui.stage.messages))
            };
            messages.iter().for_each(|message| shared.log(message));
            for event in events {
                shared.emit(event.kind, &event.id, &event.value);
            }
        }
        let ui = self.shared.ui();
        let Some(screen) = &self.screen else { return };
        if ui.is_writing() != self.writing {
            self.writing = !self.writing;
            screen.window.set_ime_allowed(self.writing);
        }
        if ui.needs_frame() {
            screen.window.request_redraw();
        }
    }

    fn show(&mut self, events: &ActiveEventLoop) {
        self.hidden = false;
        match &self.screen {
            Some(screen) => {
                screen.window.set_visible(true);
                screen.window.set_minimized(false);
                screen.window.focus_window();
                #[cfg(all(unix, not(target_vendor = "apple")))]
                if let Some(token) = self.token.take() {
                    if let Err(error) = crate::wayland::activate(&screen.window, &token) {
                        self.shared.log(&error);
                    }
                }
            }
            None => {
                if let Err(error) = self.open(events) {
                    self.shared.log(&error);
                }
            }
        }
    }

    fn hide(&mut self) {
        self.hidden = true;
        // Wayland cannot hide a window: it is closed, then opened again.
        if self.is_wayland() {
            self.screen = None;
        } else if let Some(screen) = &self.screen {
            screen.window.set_visible(false);
        }
    }

    fn show_popup(&mut self, shared: Arc<Shared>, width: f32, events: &ActiveEventLoop) {
        if self.popup.as_ref().is_some_and(|popup| Arc::ptr_eq(&popup.shared, &shared)) {
            return;
        }
        self.popup = None;
        self.popups += 1;
        let sender = popup::Sender { proxy: self.proxy.clone(), number: self.popups };
        match Popup::open(shared, width, events, sender) {
            Ok(popup) => self.popup = Some(popup),
            Err(error) => self.shared.log(&error),
        }
    }

    fn popup_event(&mut self, number: u32, event: popup::Event) {
        let Some(popup) = self.popup.as_mut().filter(|popup| popup.number == number) else { return };
        match event {
            popup::Event::Token(token) => self.token = Some(token),
            popup::Event::Closed => self.popup = None,
            event => popup.handle(event),
        }
    }

    /// The popup of the systems where winit makes it.
    fn popup_window_event(&mut self, event: WindowEvent) {
        let Some(popup) = &mut self.popup else { return };
        popup.handle(match event {
            WindowEvent::RedrawRequested => popup::Event::Redraw,
            WindowEvent::ScaleFactorChanged { scale_factor, .. } => popup::Event::Scale(scale_factor as f32),
            WindowEvent::CursorMoved { position, .. } => popup::Event::Moved(position.x as f32, position.y as f32),
            WindowEvent::CursorLeft { .. } => popup::Event::Left,
            WindowEvent::MouseInput { state: ElementState::Pressed, button: MouseButton::Left, .. } => popup::Event::Pressed,
            WindowEvent::MouseInput { state: ElementState::Released, button: MouseButton::Left, .. } => popup::Event::Released,
            _ => return,
        });
    }

    fn clipboard(&mut self, events: &ActiveEventLoop) -> &mut Clipboard {
        self.clipboard.get_or_insert_with(|| Clipboard::new(events))
    }

    /// Copy, cut, paste and select everything. Returns false for another key.
    fn shortcut(&mut self, events: &ActiveEventLoop, key: &Pressed) -> bool {
        // AltGr is Ctrl + Alt on Windows, and writes letters.
        let command = if cfg!(target_os = "macos") { self.modifiers.super_key() } else { self.modifiers.control_key() && !self.modifiers.alt_key() };
        let Pressed::Character(letter) = key else { return false };
        if !command || !self.shared.ui().is_writing() {
            return false;
        }
        match letter.to_lowercase().as_str() {
            "a" => self.shared.ui().select_all(),
            letter @ ("c" | "x") => {
                let text = self.shared.ui().copied(letter == "x");
                if let Some(text) = text {
                    self.clipboard(events).write(text);
                }
            }
            "v" => {
                let text = self.clipboard(events).read();
                self.shared.ui().typed(&text);
            }
            _ => {}
        }
        true
    }

    fn is_wayland(&self) -> bool {
        use winit::raw_window_handle::{HasWindowHandle, RawWindowHandle};
        let handle = self.screen.as_ref().and_then(|screen| screen.window.window_handle().ok().map(|handle| handle.as_raw()));
        matches!(handle, Some(RawWindowHandle::Wayland(_)))
    }

    fn pointed(&mut self) {
        let Some(screen) = &self.screen else { return };
        let cursor = if self.shared.ui().is_pointing() { CursorIcon::Pointer } else { CursorIcon::Default };
        screen.window.set_cursor(cursor);
    }

    fn clicked(&mut self, state: ElementState, button: MouseButton) {
        let Some(screen) = &self.screen else { return };
        match (button, state) {
            (MouseButton::Left, ElementState::Pressed) => {
                if self.shared.ui().is_handle() {
                    self.shared.ui().mouse_pressed(); // leaves the fields
                    let _ = screen.window.drag_window();
                } else {
                    self.shared.ui().mouse_pressed();
                }
            }
            (MouseButton::Left, ElementState::Released) => self.shared.ui().mouse_released(),
            (MouseButton::Right, ElementState::Pressed) => self.shared.ui().right_clicked(),
            _ => {}
        }
    }
}

impl ApplicationHandler<Message> for Host {
    fn resumed(&mut self, events: &ActiveEventLoop) {
        if self.screen.is_none() && !self.hidden {
            #[cfg(target_os = "macos")]
            if let Some(png) = self.shared.read("logo.png") {
                crate::output::set_dock_icon(&png);
            }
            if let Err(error) = self.open(events) {
                self.shared.log(&error);
                events.exit();
            }
        }
    }

    fn new_events(&mut self, _: &ActiveEventLoop, cause: StartCause) {
        if matches!(cause, StartCause::Init) {
            self.last_tick = Instant::now();
        }
    }

    fn user_event(&mut self, events: &ActiveEventLoop, message: Message) {
        match message {
            Message::Wake => {}
            Message::Show => self.show(events),
            Message::Hide => self.hide(),
            Message::Minimize => {
                if let Some(screen) = &self.screen {
                    screen.window.set_minimized(true);
                }
            }
            Message::Quit => events.exit(),
            Message::ShowPopup(shared, width) => self.show_popup(shared, width, events),
            Message::HidePopup => self.popup = None,
            Message::Popup(number, event) => self.popup_event(number, event),
            Message::Copy(text) => self.clipboard(events).write(text),
            Message::Call(call) => call(),
        }
        self.dispatch();
    }

    fn window_event(&mut self, events: &ActiveEventLoop, window: WindowId, event: WindowEvent) {
        if self.popup.as_ref().and_then(Popup::window) == Some(window) {
            self.popup_window_event(event);
            return self.dispatch();
        }
        // The events of a popup that is already closed can still come.
        if self.screen.as_ref().is_some_and(|screen| screen.window.id() != window) {
            return;
        }
        match event {
            WindowEvent::CloseRequested => self.shared.emit("close", "", ""),
            WindowEvent::RedrawRequested => {
                if let Err(error) = self.draw() {
                    self.shared.log(&error);
                }
            }
            WindowEvent::Resized(_) | WindowEvent::ScaleFactorChanged { .. } => self.resized(),
            WindowEvent::Focused(focused) => {
                self.focused = focused;
                self.shared.emit("focus", "", if focused { "true" } else { "false" });
            }
            WindowEvent::Occluded(covered) => self.covered = covered,
            WindowEvent::CursorMoved { position, .. } => {
                self.mouse = (position.x, position.y);
                self.shared.ui().mouse_moved(Some((position.x as f32, position.y as f32)));
                self.pointed();
            }
            WindowEvent::CursorLeft { .. } => self.shared.ui().mouse_moved(None),
            WindowEvent::MouseInput { state, button, .. } => self.clicked(state, button),
            WindowEvent::MouseWheel { delta, .. } => {
                let notches = match delta {
                    MouseScrollDelta::LineDelta(_, y) => y,
                    MouseScrollDelta::PixelDelta(pixels) => (pixels.y / PIXELS_PER_NOTCH) as f32,
                };
                self.shared.ui().wheel(notches);
            }
            WindowEvent::Ime(Ime::Commit(text)) => self.shared.ui().typed(&text),
            WindowEvent::ModifiersChanged(modifiers) => self.modifiers = modifiers.state(),
            WindowEvent::KeyboardInput { event, .. } if event.state == ElementState::Pressed => {
                let key = match event.logical_key {
                    Pressed::Named(NamedKey::Enter) => Some(Key::Enter),
                    Pressed::Named(NamedKey::Escape) => Some(Key::Escape),
                    Pressed::Named(NamedKey::Backspace) => Some(Key::Backspace),
                    Pressed::Named(NamedKey::Delete) => Some(Key::Delete),
                    Pressed::Named(NamedKey::ArrowLeft) => Some(Key::Left),
                    Pressed::Named(NamedKey::ArrowRight) => Some(Key::Right),
                    Pressed::Named(NamedKey::Home) => Some(Key::Home),
                    Pressed::Named(NamedKey::End) => Some(Key::End),
                    _ => None,
                };
                match (key, event.text) {
                    (Some(key), _) => self.shared.ui().key(key, self.modifiers.shift_key()),
                    (None, _) if self.shortcut(events, &event.logical_key) => {}
                    (None, Some(text)) => self.shared.ui().typed(&text),
                    _ => {}
                }
            }
            _ => {}
        }
        self.dispatch();
    }

    fn exiting(&mut self, _: &ActiveEventLoop) {
        self.clipboard = None;
        self.popup = None;
    }

    fn about_to_wait(&mut self, events: &ActiveEventLoop) {
        let now = Instant::now();
        let seconds = (now - self.last_tick).as_secs_f32();
        self.last_tick = now;
        // After a long wait, the animations start from the beginning.
        let seconds = seconds.min(0.05);
        let visible = self.screen.is_some() && !self.hidden && !self.covered;
        let main = if visible { self.shared.ui().tick(seconds, self.focused) } else { None };
        let popup = self.popup.as_mut().and_then(|popup| popup.tick(seconds));
        self.dispatch();
        if let Some(Err(error)) = self.popup.as_mut().map(Popup::update) {
            self.shared.log(&error);
            self.popup = None;
        }
        let next = main.into_iter().chain(popup).reduce(f32::min);
        events.set_control_flow(match next {
            Some(next) => ControlFlow::WaitUntil(now + Duration::from_secs_f32(next)),
            None => ControlFlow::Wait,
        });
    }
}
