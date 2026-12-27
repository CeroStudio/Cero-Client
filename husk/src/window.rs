//! Window of the system, for all the platforms.

use crate::clipboard::Clipboard;
use crate::ffi::Shared;
use crate::output::{Output, SYSTEM_CORNERS};
use crate::paint::Area;
use crate::ui::Key;
use std::collections::VecDeque;
use std::num::NonZeroU32;
use std::rc::Rc;
use std::sync::Arc;
use std::time::{Duration, Instant};
use winit::application::ApplicationHandler;
use winit::dpi::LogicalSize;
use winit::event::{ElementState, Ime, MouseButton, MouseScrollDelta, StartCause, WindowEvent};
use winit::event_loop::{ActiveEventLoop, ControlFlow, EventLoop};
use winit::keyboard::{Key as Pressed, ModifiersState, NamedKey};
use winit::window::{CursorIcon, Icon, ResizeDirection, Window, WindowId};

const EDGE: f64 = 5.0; // to resize a window without border
const KEPT_DAMAGES: usize = 4;
const PIXELS_PER_NOTCH: f64 = 60.0;

pub enum Message {
    Wake,
    Show,
    Hide,
    Minimize,
    Quit,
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
    pub fn new(shared: Arc<Shared>, settings: Settings) -> Host {
        Host {
            shared,
            settings,
            icon: None,
            screen: None,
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
            .with_min_inner_size(size)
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
        let (events, messages) = {
            let mut ui = self.shared.ui();
            (std::mem::take(&mut ui.events), std::mem::take(&mut ui.stage.messages))
        };
        messages.iter().for_each(|message| self.shared.log(message));
        for event in events {
            self.shared.emit(event.kind, &event.id, &event.value);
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

    fn edge(&self) -> Option<ResizeDirection> {
        let screen = self.screen.as_ref()?;
        let size = screen.window.inner_size();
        let edge = EDGE * screen.window.scale_factor();
        let (left, top) = (self.mouse.0 < edge, self.mouse.1 < edge);
        let (right, bottom) = (self.mouse.0 >= size.width as f64 - edge, self.mouse.1 >= size.height as f64 - edge);
        Some(match (left, right, top, bottom) {
            (true, _, true, _) => ResizeDirection::NorthWest,
            (_, true, true, _) => ResizeDirection::NorthEast,
            (true, _, _, true) => ResizeDirection::SouthWest,
            (_, true, _, true) => ResizeDirection::SouthEast,
            (true, ..) => ResizeDirection::West,
            (_, true, ..) => ResizeDirection::East,
            (_, _, true, _) => ResizeDirection::North,
            (_, _, _, true) => ResizeDirection::South,
            _ => return None,
        })
    }

    fn pointed(&mut self) {
        let Some(screen) = &self.screen else { return };
        let cursor = match self.edge() {
            Some(edge) => CursorIcon::from(edge),
            None if self.shared.ui().is_pointing() => CursorIcon::Pointer,
            None => CursorIcon::Default,
        };
        screen.window.set_cursor(cursor);
    }

    fn clicked(&mut self, state: ElementState, button: MouseButton) {
        let Some(screen) = &self.screen else { return };
        match (button, state) {
            (MouseButton::Left, ElementState::Pressed) => {
                if let Some(edge) = self.edge() {
                    let _ = screen.window.drag_resize_window(edge);
                } else if self.shared.ui().is_handle() {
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
            Message::Copy(text) => self.clipboard(events).write(text),
            Message::Call(call) => call(),
        }
        self.dispatch();
    }

    fn window_event(&mut self, events: &ActiveEventLoop, _: WindowId, event: WindowEvent) {
        match event {
            WindowEvent::CloseRequested => self.shared.emit("close", "", ""),
            WindowEvent::RedrawRequested => {
                if let Err(error) = self.draw() {
                    self.shared.log(&error);
                }
            }
            WindowEvent::Resized(_) | WindowEvent::ScaleFactorChanged { .. } => self.resized(),
            WindowEvent::Focused(focused) => self.focused = focused,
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
    }

    fn about_to_wait(&mut self, events: &ActiveEventLoop) {
        let now = Instant::now();
        let seconds = (now - self.last_tick).as_secs_f32();
        let visible = self.screen.is_some() && !self.hidden && !self.covered;
        if !visible {
            self.last_tick = now;
            return events.set_control_flow(ControlFlow::Wait);
        }
        self.last_tick = now;
        // After a long wait, the animations start from the beginning.
        let next = self.shared.ui().tick(seconds.min(0.05), self.focused);
        self.dispatch();
        events.set_control_flow(match next {
            Some(next) => ControlFlow::WaitUntil(now + Duration::from_secs_f32(next)),
            None => ControlFlow::Wait,
        });
    }
}
