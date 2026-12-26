//! Text shared with the other applications.

use winit::event_loop::ActiveEventLoop;

pub enum Clipboard {
    #[cfg(all(unix, not(target_vendor = "apple")))]
    Wayland(smithay_clipboard::Clipboard),
    Other(Option<arboard::Clipboard>),
}

impl Clipboard {
    /// It must be dropped before the event loop, which owns the connection to the screen.
    pub fn new(events: &ActiveEventLoop) -> Clipboard {
        #[cfg(all(unix, not(target_vendor = "apple")))]
        {
            use winit::raw_window_handle::{HasDisplayHandle, RawDisplayHandle};
            if let Ok(RawDisplayHandle::Wayland(display)) = events.display_handle().map(|handle| handle.as_raw()) {
                return Clipboard::Wayland(unsafe { smithay_clipboard::Clipboard::new(display.display.as_ptr()) });
            }
        }
        let _ = events;
        Clipboard::Other(arboard::Clipboard::new().ok())
    }

    pub fn read(&mut self) -> String {
        match self {
            #[cfg(all(unix, not(target_vendor = "apple")))]
            Clipboard::Wayland(clipboard) => clipboard.load().unwrap_or_default(),
            Clipboard::Other(clipboard) => clipboard.as_mut().and_then(|c| c.get_text().ok()).unwrap_or_default(),
        }
    }

    pub fn write(&mut self, text: String) {
        match self {
            #[cfg(all(unix, not(target_vendor = "apple")))]
            Clipboard::Wayland(clipboard) => clipboard.store(text),
            Clipboard::Other(clipboard) => {
                if let Some(clipboard) = clipboard {
                    let _ = clipboard.set_text(text);
                }
            }
        }
    }
}
