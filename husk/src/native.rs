//! Popup of Windows and macOS.

use crate::output::Output;
use crate::paint::Area;
use crate::popup::{copy_pixels, Sender, Surface, MARGIN};
use std::num::NonZeroU32;
use std::rc::Rc;
use winit::dpi::{LogicalPosition, LogicalSize};
use winit::event_loop::ActiveEventLoop;
use winit::window::{CursorIcon, Window, WindowId, WindowLevel};

pub fn first_scale(events: &ActiveEventLoop) -> f32 {
    events.primary_monitor().map_or(1.0, |monitor| monitor.scale_factor() as f32)
}

struct Native {
    /// Before the window: it is closed first.
    output: Output,
    window: Rc<Window>,
}

/// Right and bottom of the main screen without the task bar, in units of the interface.
#[cfg(windows)]
fn corner(scale: f32) -> Option<(f32, f32)> {
    #[link(name = "user32")]
    extern "system" {
        fn SystemParametersInfoW(action: u32, number: u32, target: *mut i32, change: u32) -> i32;
    }
    const GET_WORK_AREA: u32 = 0x30;
    let mut area = [0i32; 4]; // left, top, right, bottom
    let found = unsafe { SystemParametersInfoW(GET_WORK_AREA, 0, area.as_mut_ptr(), 0) };
    (found != 0).then(|| (area[2] as f32 / scale, area[3] as f32 / scale))
}

/// Right and bottom of the main screen without the Dock.
#[cfg(target_os = "macos")]
fn corner(_: f32) -> Option<(f32, f32)> {
    use objc2::encode::{Encode, Encoding};
    use objc2::runtime::AnyObject;
    use objc2::{class, msg_send};
    #[repr(C)]
    struct Pair(f64, f64);
    #[repr(C)]
    struct Zone(Pair, Pair);
    const PAIR: [Encoding; 2] = [Encoding::Double, Encoding::Double];
    unsafe impl Encode for Zone {
        const ENCODING: Encoding = Encoding::Struct("CGRect", &[Encoding::Struct("CGPoint", &PAIR), Encoding::Struct("CGSize", &PAIR)]);
    }
    // On the main thread. The first screen has the origin, and the heights go up from its bottom.
    unsafe {
        let screens: *mut AnyObject = msg_send![class!(NSScreen), screens];
        let screen: *mut AnyObject = msg_send![screens, firstObject];
        if screen.is_null() {
            return None;
        }
        let (whole, free): (Zone, Zone) = (msg_send![screen, frame], msg_send![screen, visibleFrame]);
        Some(((free.0 .0 + free.1 .0) as f32, (whole.1 .1 - free.0 .1) as f32))
    }
}

fn position(events: Option<&ActiveEventLoop>, window: Option<&Window>, (width, height): (f32, f32), scale: f32) -> LogicalPosition<f32> {
    let monitor = events.and_then(|events| events.primary_monitor()).or_else(|| window.and_then(|window| window.primary_monitor()));
    let (right, bottom) = corner(scale).or_else(|| {
        let size = monitor?.size();
        Some((size.width as f32 / scale, size.height as f32 / scale))
    }).unwrap_or_default();
    LogicalPosition::new(right - width - MARGIN, bottom - height - MARGIN)
}

/// Above the applications in full screen too, on all the desktops.
#[cfg(target_os = "macos")]
fn put_above(window: &Window) {
    use objc2::msg_send;
    use objc2::runtime::AnyObject;
    use winit::raw_window_handle::{HasWindowHandle, RawWindowHandle};
    const STATUS_LEVEL: isize = 25;
    const EVERYWHERE: usize = 1 | 1 << 4 | 1 << 8; // all the desktops, still, next to the full screen
    let Ok(RawWindowHandle::AppKit(handle)) = window.window_handle().map(|handle| handle.as_raw()) else { return };
    unsafe {
        let view: &AnyObject = handle.ns_view.cast().as_ref();
        let window: Option<&AnyObject> = msg_send![view, window];
        if let Some(window) = window {
            let _: () = msg_send![window, setLevel: STATUS_LEVEL];
            let _: () = msg_send![window, setCollectionBehavior: EVERYWHERE];
        }
    }
}

pub fn open(events: &ActiveEventLoop, _: Sender, size: (f32, f32)) -> Result<Box<dyn Surface>, String> {
    #[cfg_attr(not(windows), allow(unused_mut))]
    let mut attributes = Window::default_attributes()
        .with_inner_size(LogicalSize::new(size.0, size.1))
        .with_position(position(Some(events), None, size, first_scale(events)))
        .with_resizable(false)
        .with_decorations(false)
        .with_transparent(!cfg!(windows))
        .with_window_level(WindowLevel::AlwaysOnTop)
        .with_active(false);
    #[cfg(windows)]
    {
        use winit::platform::windows::{CornerPreference, WindowAttributesExtWindows};
        attributes = attributes.with_corner_preference(CornerPreference::Round).with_undecorated_shadow(true).with_skip_taskbar(true);
    }
    let window = Rc::new(events.create_window(attributes).map_err(|e| e.to_string())?);
    #[cfg(target_os = "macos")]
    put_above(&window);
    let output = Output::new(&window)?;
    Ok(Box::new(Native { output, window }))
}

impl Surface for Native {
    fn resize(&mut self, width: f32, height: f32, scale: f32) -> bool {
        let _ = self.window.request_inner_size(LogicalSize::new(width, height));
        self.window.set_outer_position(position(None, Some(&self.window), (width, height), scale));
        true
    }

    fn present(&mut self, width: u32, height: u32, pixels: &[u8]) -> Result<(), String> {
        let (Some(w), Some(h)) = (NonZeroU32::new(width), NonZeroU32::new(height)) else { return Ok(()) };
        self.output.present(w, h, Area { x0: 0, y0: 0, x1: width as i32, y1: height as i32 }, |buffer, _| {
            copy_pixels(pixels, buffer);
            // The system cuts the corners.
            buffer.iter_mut().for_each(|pixel| *pixel &= 0xFFFFFF);
        })
    }

    fn point(&self, over_a_button: bool) {
        self.window.set_cursor(if over_a_button { CursorIcon::Pointer } else { CursorIcon::Default });
    }

    fn window(&self) -> Option<WindowId> {
        Some(self.window.id())
    }
}
