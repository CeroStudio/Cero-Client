//! Sends the picture to the window. Its transparent parts show what is behind the window.

use std::num::NonZeroU32;
use std::rc::Rc;
use crate::paint::Area;
use winit::window::Window;

/// The system cuts the corners of the window itself.
pub const SYSTEM_CORNERS: bool = cfg!(any(windows, target_os = "macos"));

type Software = softbuffer::Surface<Rc<Window>, Rc<Window>>;

pub enum Output {
    Software(Software),
    /// softbuffer has no transparency on Wayland.
    #[cfg(all(unix, not(target_vendor = "apple")))]
    Wayland(crate::wayland::Output),
}

impl Output {
    pub fn new(window: &Rc<Window>) -> Result<Output, String> {
        #[cfg(all(unix, not(target_vendor = "apple")))]
        if let Some(output) = crate::wayland::Output::new(window)? {
            return Ok(Output::Wayland(output));
        }
        let context = softbuffer::Context::new(window.clone()).map_err(|e| e.to_string())?;
        softbuffer::Surface::new(&context, window.clone()).map(Output::Software).map_err(|e| e.to_string())
    }

    /// `draw` receives the pixels (alpha, red, green, blue) and the number of images since they were
    /// shown, 0 if they were not. `area` is what changed since the last image.
    pub fn present(&mut self, width: NonZeroU32, height: NonZeroU32, area: Area, draw: impl FnOnce(&mut [u32], usize)) -> Result<(), String> {
        match self {
            Output::Software(surface) => {
                surface.resize(width, height).map_err(|e| e.to_string())?;
                let mut buffer = surface.buffer_mut().map_err(|e| e.to_string())?;
                let age = buffer.age() as usize;
                draw(&mut buffer, age);
                let side = |value: i32| NonZeroU32::new(value as u32).unwrap_or(NonZeroU32::MIN);
                let damage = softbuffer::Rect { x: area.x0 as u32, y: area.y0 as u32, width: side(area.width()), height: side(area.height()) };
                buffer.present_with_damage(&[damage]).map_err(|e| e.to_string())
            }
            #[cfg(all(unix, not(target_vendor = "apple")))]
            Output::Wayland(output) => output.present(width.get() as i32, height.get() as i32, area, draw),
        }
    }
}

/// macOS cuts the content of the window, and its shadow follows. The radius is in points.
#[cfg(target_os = "macos")]
pub fn round_corners(window: &Window, radius: f32) {
    use objc2::msg_send;
    use objc2::runtime::{AnyObject, Bool};
    use winit::raw_window_handle::{HasWindowHandle, RawWindowHandle};
    let Ok(RawWindowHandle::AppKit(handle)) = window.window_handle().map(|handle| handle.as_raw()) else { return };
    // The view belongs to the window, and this is the main thread: winit gives the handle only there.
    unsafe {
        let view: &AnyObject = handle.ns_view.cast().as_ref();
        let layer: Option<&AnyObject> = msg_send![view, layer];
        if let Some(layer) = layer {
            let _: () = msg_send![layer, setCornerRadius: radius as f64];
            let _: () = msg_send![layer, setMasksToBounds: Bool::YES];
        }
    }
}

/// The programs of macOS have their icon in their bundle, but the launcher is a file alone.
#[cfg(target_os = "macos")]
pub fn set_dock_icon(png: &[u8]) {
    use objc2::runtime::AnyObject;
    use objc2::{class, msg_send};
    // On the main thread, once the application is started. The application keeps the picture.
    unsafe {
        let data: *mut AnyObject = msg_send![class!(NSData), dataWithBytes: png.as_ptr().cast::<std::ffi::c_void>(), length: png.len()];
        let picture: *mut AnyObject = msg_send![class!(NSImage), alloc];
        let picture: *mut AnyObject = msg_send![picture, initWithData: data];
        if !picture.is_null() {
            let application: *mut AnyObject = msg_send![class!(NSApplication), sharedApplication];
            let _: () = msg_send![application, setApplicationIconImage: picture];
            let _: () = msg_send![picture, release];
        }
    }
}

/// The icon of the program (resource 1 of its .exe), in the task bar and in Alt+Tab.
#[cfg(windows)]
pub fn set_icon(window: &Window) {
    use std::ffi::c_void;
    use winit::raw_window_handle::{HasWindowHandle, RawWindowHandle};
    #[link(name = "user32")]
    extern "system" {
        fn GetSystemMetrics(index: i32) -> i32;
        fn LoadImageW(module: *mut c_void, name: *const u16, kind: u32, width: i32, height: i32, flags: u32) -> *mut c_void;
        fn SendMessageW(window: *mut c_void, message: u32, first: usize, second: isize) -> isize;
    }
    #[link(name = "kernel32")]
    extern "system" {
        fn GetModuleHandleW(name: *const u16) -> *mut c_void;
    }
    const ICON: u32 = 1;
    const SHARED: u32 = 0x8000;
    const SET_ICON: u32 = 0x80;
    let Ok(RawWindowHandle::Win32(handle)) = window.window_handle().map(|handle| handle.as_raw()) else { return };
    // Which icon (small, big), and the metric with its width: the height is the next one.
    for (which, metric) in [(0, 49), (1, 11)] {
        unsafe {
            let (width, height) = (GetSystemMetrics(metric), GetSystemMetrics(metric + 1));
            // The program, not husk.dll. Shared: Windows frees it.
            let icon = LoadImageW(GetModuleHandleW(std::ptr::null()), 1 as *const u16, ICON, width, height, SHARED);
            if !icon.is_null() {
                SendMessageW(handle.hwnd.get() as *mut c_void, SET_ICON, which, icon as isize);
            }
        }
    }
}
