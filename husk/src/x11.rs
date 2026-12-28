//! Popup of X11, that the window manager does not touch.

use crate::popup::{copy_pixels, Event, Sender, Surface, MARGIN};
use std::sync::Arc;
use x11rb::connection::{Connection, RequestConnection};
use x11rb::protocol::randr::ConnectionExt as _;
use x11rb::protocol::xproto::*;
use x11rb::protocol::Event as Received;
use x11rb::rust_connection::RustConnection;
use x11rb::wrapper::ConnectionExt as _;

const LEFT_BUTTON: u8 = 1;
const DOTS_AT_NORMAL_SCALE: f32 = 96.0;
const HEADER: usize = 64; // of a request, with some room

struct Zone {
    x: i32,
    y: i32,
    right: i32,
    bottom: i32,
}

impl Zone {
    fn new(x: i32, y: i32, width: i32, height: i32) -> Zone {
        Zone { x, y, right: x + width, bottom: y + height }
    }
}

pub struct Popup {
    connection: Arc<RustConnection>,
    root: Window,
    window: Window,
    context: Gcontext,
}

/// The main monitor, without the panels.
fn free_zone(connection: &RustConnection, root: Window) -> Result<Zone, Box<dyn std::error::Error>> {
    let size = connection.get_geometry(root)?.reply()?;
    let mut zone = Zone::new(0, 0, size.width.into(), size.height.into());
    if let Ok(answer) = connection.randr_get_monitors(root, true)?.reply() {
        if let Some(monitor) = answer.monitors.iter().find(|monitor| monitor.primary).or(answer.monitors.first()) {
            zone = Zone::new(monitor.x.into(), monitor.y.into(), monitor.width.into(), monitor.height.into());
        }
    }
    let name = connection.intern_atom(false, b"_NET_WORKAREA")?.reply()?.atom;
    let area = connection.get_property(false, root, name, AtomEnum::CARDINAL, 0, 4)?.reply()?;
    let area: Vec<i32> = area.value32().into_iter().flatten().map(|value| value as i32).collect();
    if let [x, y, width, height] = area[..] {
        let free = Zone::new(x, y, width, height);
        let common = Zone { x: zone.x.max(free.x), y: zone.y.max(free.y), right: zone.right.min(free.right), bottom: zone.bottom.min(free.bottom) };
        if common.x < common.right && common.y < common.bottom {
            zone = common;
        }
    }
    Ok(zone)
}

impl Popup {
    pub fn open(sender: Sender) -> Result<Popup, String> {
        Popup::create(sender).map_err(|e| e.to_string())
    }

    fn create(sender: Sender) -> Result<Popup, Box<dyn std::error::Error>> {
        let (connection, number) = x11rb::connect(None)?;
        let screen = &connection.setup().roots[number];
        let root = screen.root;
        let visual = screen.allowed_depths.iter().filter(|depth| depth.depth == 32).flat_map(|depth| &depth.visuals);
        let visual = visual.into_iter().find(|visual| visual.class == VisualClass::TRUE_COLOR && visual.red_mask == 0xFF0000);
        let visual = visual.ok_or("no transparent windows")?.visual_id;
        let (window, context, colors) = (connection.generate_id()?, connection.generate_id()?, connection.generate_id()?);
        connection.create_colormap(ColormapAlloc::NONE, colors, root, visual)?;
        let events = EventMask::EXPOSURE
            | EventMask::BUTTON_PRESS
            | EventMask::BUTTON_RELEASE
            | EventMask::POINTER_MOTION
            | EventMask::ENTER_WINDOW
            | EventMask::LEAVE_WINDOW
            | EventMask::STRUCTURE_NOTIFY;
        let values = CreateWindowAux::new().override_redirect(1).border_pixel(0).background_pixel(0).colormap(colors).event_mask(events);
        connection.create_window(32, window, root, 0, 0, 1, 1, 0, WindowClass::INPUT_OUTPUT, visual, &values)?.check()?;
        let kind = connection.intern_atom(false, b"_NET_WM_WINDOW_TYPE")?.reply()?.atom;
        let notification = connection.intern_atom(false, b"_NET_WM_WINDOW_TYPE_NOTIFICATION")?.reply()?.atom;
        connection.change_property32(PropMode::REPLACE, window, kind, AtomEnum::ATOM, &[notification])?;
        connection.create_gc(context, window, &CreateGCAux::new())?;
        let dots = x11rb::resource_manager::new_from_default(&connection).ok().and_then(|all| all.get_value::<f32>("Xft.dpi", "").ok().flatten());
        if let Some(dots) = dots.filter(|dots| *dots > DOTS_AT_NORMAL_SCALE) {
            sender.send(Event::Scale(dots / DOTS_AT_NORMAL_SCALE));
        }
        let connection = Arc::new(connection);
        let received = connection.clone();
        std::thread::spawn(move || loop {
            let event = match received.wait_for_event() {
                Ok(Received::Expose(_)) => Event::Redraw,
                Ok(Received::EnterNotify(event)) => Event::Moved(event.event_x.into(), event.event_y.into()),
                Ok(Received::MotionNotify(event)) => Event::Moved(event.event_x.into(), event.event_y.into()),
                Ok(Received::LeaveNotify(event)) if event.mode == NotifyMode::NORMAL => Event::Left,
                Ok(Received::ButtonPress(event)) if event.detail == LEFT_BUTTON => Event::Pressed,
                Ok(Received::ButtonRelease(event)) if event.detail == LEFT_BUTTON => Event::Released,
                Ok(Received::DestroyNotify(_)) => break,
                Ok(_) => continue,
                Err(_) => {
                    sender.send(Event::Closed);
                    break;
                }
            };
            sender.send(event);
        });
        Ok(Popup { connection, root, window, context })
    }

    fn place(&self, width: f32, height: f32, scale: f32) -> Result<(), Box<dyn std::error::Error>> {
        let zone = free_zone(&self.connection, self.root)?;
        let real = |length: f32| (length * scale).round() as i32;
        let values = ConfigureWindowAux::new()
            .x(zone.right - real(width + MARGIN))
            .y(zone.bottom - real(height + MARGIN))
            .width(real(width) as u32)
            .height(real(height) as u32)
            .stack_mode(StackMode::ABOVE);
        self.connection.configure_window(self.window, &values)?;
        self.connection.map_window(self.window)?;
        self.connection.flush()?;
        Ok(())
    }

    fn draw(&self, width: u32, height: u32, pixels: &[u8]) -> Result<(), Box<dyn std::error::Error>> {
        let mut colors = vec![0u32; (width * height) as usize];
        copy_pixels(pixels, &mut colors);
        let line = width as usize;
        // A request has a maximum size.
        let lines = (self.connection.maximum_request_bytes().saturating_sub(HEADER) / (line * 4)).max(1);
        for (part, colors) in colors.chunks(line * lines).enumerate() {
            let bytes: Vec<u8> = colors.iter().flat_map(|color| color.to_ne_bytes()).collect();
            let (count, y) = ((colors.len() / line) as u16, (part * lines) as i16);
            self.connection.put_image(ImageFormat::Z_PIXMAP, self.window, self.context, width as u16, count, 0, y, 0, 32, &bytes)?;
        }
        self.connection.flush()?;
        Ok(())
    }
}

impl Surface for Popup {
    fn resize(&mut self, width: f32, height: f32, scale: f32) -> bool {
        self.place(width, height, scale).is_ok()
    }

    fn present(&mut self, width: u32, height: u32, pixels: &[u8]) -> Result<(), String> {
        self.draw(width, height, pixels).map_err(|e| e.to_string())
    }
}

impl Drop for Popup {
    fn drop(&mut self) {
        // The thread ends with the window.
        let _ = self.connection.destroy_window(self.window);
        let _ = self.connection.flush();
    }
}
