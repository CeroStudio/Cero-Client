//! A small window above all the others, in the corner of the screen. It is as high as its content.

use crate::ffi::Shared;
use crate::window::Message;
use std::sync::Arc;
use winit::event_loop::{ActiveEventLoop, EventLoopProxy};
use winit::window::WindowId;

/// Between the popup and the edges of the screen.
pub const MARGIN: f32 = 16.0;

#[cfg_attr(not(all(unix, not(target_vendor = "apple"))), allow(dead_code))]
pub enum Event {
    /// The system is ready to show it.
    Ready,
    Scale(f32),
    Redraw,
    /// In real pixels.
    Moved(f32, f32),
    Left,
    Pressed,
    Released,
    /// Proves to the system that the player clicked: the main window may come to the front.
    Token(String),
    Closed,
}

/// The window, made differently by each system.
pub trait Surface {
    /// In units of the interface. Returns false if it must not be drawn before `Event::Ready`.
    fn resize(&mut self, width: f32, height: f32, scale: f32) -> bool;
    /// Red, green, blue and alpha.
    fn present(&mut self, width: u32, height: u32, pixels: &[u8]) -> Result<(), String>;
    fn point(&self, _over_a_button: bool) {}
    /// When winit gives its events.
    fn window(&self) -> Option<WindowId> {
        None
    }
}

/// Sends the events of a popup to the main thread. They have its number: the previous one may still send some.
#[derive(Clone)]
#[cfg_attr(not(all(unix, not(target_vendor = "apple"))), allow(dead_code))]
pub struct Sender {
    pub proxy: EventLoopProxy<Message>,
    pub number: u32,
}

#[cfg_attr(not(all(unix, not(target_vendor = "apple"))), allow(dead_code))]
impl Sender {
    pub fn send(&self, event: Event) {
        let _ = self.proxy.send_event(Message::Popup(self.number, event));
    }
}

#[cfg(all(unix, not(target_vendor = "apple")))]
fn first_scale(_: &ActiveEventLoop) -> f32 {
    1.0
}

#[cfg(all(unix, not(target_vendor = "apple")))]
fn open(_: &ActiveEventLoop, sender: Sender, _: (f32, f32)) -> Result<Box<dyn Surface>, String> {
    // GNOME has no layers, but shows the popups of X11 above its windows.
    match crate::layer::Layer::open(sender.clone()) {
        Ok(layer) => Ok(Box::new(layer)),
        Err(wayland) => match crate::x11::Popup::open(sender) {
            Ok(popup) => Ok(Box::new(popup)),
            Err(x11) => Err(format!("no popup: {wayland}, {x11}")),
        },
    }
}

#[cfg(not(all(unix, not(target_vendor = "apple"))))]
use crate::native::{first_scale, open};

/// Colors for the system: alpha, red, green, blue.
pub fn copy_pixels(from: &[u8], to: &mut [u32]) {
    for (target, pixel) in to.iter_mut().zip(from.chunks_exact(4)) {
        *target = u32::from_be_bytes([pixel[3], pixel[0], pixel[1], pixel[2]]);
    }
}

pub struct Popup {
    pub shared: Arc<Shared>,
    pub number: u32,
    surface: Box<dyn Surface>,
    width: f32,
    scale: f32,
    /// In real pixels.
    size: (u32, u32),
    ready: bool,
    /// The mouse is on it.
    pointed: bool,
}

impl Popup {
    pub fn open(shared: Arc<Shared>, width: f32, events: &ActiveEventLoop, sender: Sender) -> Result<Popup, String> {
        let (number, scale) = (sender.number, first_scale(events));
        let height = {
            let mut ui = shared.ui();
            ui.resize(1, 1, scale);
            ui.mouse_moved(None); // it was on the previous one
            ui.content_height(width).ceil()
        };
        let surface = open(events, sender, (width, height))?;
        Ok(Popup { shared, number, surface, width, scale, size: (0, 0), ready: true, pointed: false })
    }

    pub fn window(&self) -> Option<WindowId> {
        self.surface.window()
    }

    pub fn handle(&mut self, event: Event) {
        match event {
            Event::Ready => {
                self.ready = true;
                self.shared.ui().repaint_all();
            }
            Event::Scale(scale) => {
                if self.scale != scale {
                    self.scale = scale;
                    self.size = (0, 0);
                }
            }
            Event::Redraw => self.shared.ui().repaint_all(),
            Event::Moved(x, y) => {
                self.shared.ui().mouse_moved(Some((x, y)));
                self.surface.point(self.shared.ui().is_pointing());
                if !std::mem::replace(&mut self.pointed, true) {
                    self.shared.emit("enter", "", "");
                }
            }
            Event::Left => {
                self.pointed = false;
                self.shared.ui().mouse_moved(None);
                self.shared.emit("leave", "", "");
            }
            Event::Pressed => self.shared.ui().mouse_pressed(),
            Event::Released => self.shared.ui().mouse_released(),
            Event::Token(_) | Event::Closed => {}
        }
    }

    /// Follows the size of the content, then draws what changed.
    pub fn update(&mut self) -> Result<(), String> {
        let mut ui = self.shared.ui();
        if ui.needs_layout() || self.size == (0, 0) {
            let real = |length: f32| ((length * self.scale).round() as u32).max(1);
            let before = real(ui.size.1);
            ui.resize(real(self.width), before, self.scale);
            let height = ui.content_height(self.width).ceil();
            if height < 1.0 {
                return Ok(());
            }
            let size = (real(self.width), real(height));
            ui.cut_corners = !crate::output::SYSTEM_CORNERS;
            ui.resize(size.0, size.1, self.scale);
            if size != self.size {
                self.size = size;
                self.ready = self.surface.resize(self.width, height, self.scale);
            }
        }
        if !self.ready || !ui.needs_frame() {
            return Ok(());
        }
        let Some((frame, _)) = ui.frame() else { return Ok(()) };
        self.surface.present(frame.width(), frame.height(), frame.data())
    }

    /// Returns the time before the next frame, or None if nothing moves.
    pub fn tick(&mut self, seconds: f32) -> Option<f32> {
        self.shared.ui().tick(seconds, true)
    }
}
